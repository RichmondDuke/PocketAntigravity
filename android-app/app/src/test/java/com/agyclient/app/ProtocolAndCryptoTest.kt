package com.agyclient.app

import com.agyclient.app.auth.GoogleAuthManager
import com.agyclient.app.crypto.MeshKeyManager
import com.agyclient.app.data.ApprovalRiskLevel
import com.agyclient.app.data.CascadeRunStatus
import com.agyclient.app.data.CascadeStepItem
import com.agyclient.app.data.DiffLineKind
import com.agyclient.app.data.DurableOutboxStore
import com.agyclient.app.data.ModelCatalogGrouper
import com.agyclient.app.data.ModelFamilyCategory
import com.agyclient.app.data.ModelOption
import com.agyclient.app.data.OrchestratorOptions
import com.agyclient.app.data.PendingInteraction
import com.agyclient.app.data.ProjectUtils
import com.agyclient.app.data.PromptAttachment
import com.agyclient.app.data.QuotaBucketItem
import com.agyclient.app.data.QuotaPoolKind
import com.agyclient.app.data.QuotaWindowKind
import com.agyclient.app.data.RemoteInstance
import com.agyclient.app.data.StepKind
import com.agyclient.app.data.StepStatus
import com.agyclient.app.data.TimelineItem
import com.agyclient.app.data.TimelineProjector
import com.agyclient.app.data.UsageFormatters
import com.agyclient.app.data.UsageSnapshot
import com.agyclient.app.diag.ConnectionLogStore
import com.agyclient.app.i18n.AppI18n
import com.agyclient.app.i18n.AppLanguage
import com.agyclient.app.i18n.AppSettings
import com.agyclient.app.proto.AntigravityProto
import com.agyclient.app.proto.BoqJspbCodec
import com.agyclient.app.proto.WireCodec
import com.agyclient.app.protocol.ApprovalRiskClassifier
import com.agyclient.app.protocol.RelayApiKeyExtractor
import com.agyclient.app.protocol.RelayInstanceMatcher
import com.agyclient.app.remote.AntigravityRpcClient
import com.agyclient.app.remote.BoqApiClient
import com.agyclient.app.remote.DirectCloudClient
import com.agyclient.app.ui.components.AgyMarkdownParser
import com.agyclient.app.ui.components.AgyMdBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.GZIPOutputStream

class ProtocolAndCryptoTest {

    @Test
    fun `boq jspb listInstances and proxyCommand roundtrip matches schema`() {
        val listJson = """[[["inst-uuid-1",["My-Desktop","2.40.0",1],1,["1700000000",500000000]]]]"""
        val instances = BoqJspbCodec.decodeListInstancesResponse(listJson)
        assertEquals(1, instances.size)
        assertEquals("inst-uuid-1", instances[0].uuid)
        assertEquals("My-Desktop", instances[0].name)
        assertEquals("2.40.0", instances[0].version)
        assertTrue(instances[0].supportsChunking)
        assertTrue(instances[0].isOnline)
        assertEquals(1700000000500L, instances[0].statusLastUpdatedMs)

        val encodedProxy = BoqJspbCodec.encodeProxyCommandRequest(
            instanceUuid = "inst-uuid-1",
            rpcPath = "/exa.language_server_pb.LanguageServerService/GetStatus",
            payload = "{}".toByteArray(Charsets.UTF_8),
            headers = mapOf("x-is-streaming" to "false")
        )
        val arr = JSONArray(encodedProxy)
        assertEquals("inst-uuid-1", arr.getString(0))
        assertEquals("/exa.language_server_pb.LanguageServerService/GetStatus", arr.getString(1))
        assertEquals("e30=", arr.getString(2))
        assertEquals("x-is-streaming", arr.getJSONArray(3).getJSONArray(0).getString(0))
        assertEquals("false", arr.getJSONArray(3).getJSONArray(0).getString(1))
    }

    @Test
    fun `boq stream parser decodes split chunked array and trailing status`() {
        val parser = BoqJspbCodec.BoqStreamParser()
        val p1 = WireCodec.b64Encode("hello-1".toByteArray())
        val p2 = WireCodec.b64Encode("hello-2".toByteArray())
        val full = """[[["$p1",[["k","v"]]],["$p2"]], [0,"OK"]]"""

        // Feed fragmented byte slices simulating chunked HTTP/2 packets
        val events = mutableListOf<BoqJspbCodec.BoqStreamParser.Event>()
        var idx = 0
        while (idx < full.length) {
            val end = (idx + 7).coerceAtMost(full.length)
            events.addAll(parser.feed(full.substring(idx, end)))
            idx = end
        }
        assertEquals(3, events.size)
        val m1 = events[0] as BoqJspbCodec.BoqStreamParser.Event.Message
        val m2 = events[1] as BoqJspbCodec.BoqStreamParser.Event.Message
        val st = events[2] as BoqJspbCodec.BoqStreamParser.Event.Status
        assertEquals("hello-1", String(m1.response.payload))
        assertEquals("v", m1.response.headers["k"])
        assertEquals("hello-2", String(m2.response.payload))
        assertEquals(0, st.error.code)
    }

    @Test
    fun `mesh key manager signs channel binding in exact 64 byte IEEE P1363 format`() {
        val km = MeshKeyManager(null)
        val pem = km.getPublicKeyPem()
        assertTrue(pem.startsWith("-----BEGIN PUBLIC KEY-----"))

        val fpA = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        val fpB = "11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00"
        val localSdp = "v=0\r\na=fingerprint:SHA-256 $fpA\r\n"
        val remoteSdp = "v=0\r\na=fingerprint:sha-256 $fpB\r\n"
        val challenge = "random-challenge-32-bytes-123456".toByteArray()

        val sigB64 = km.signChannelBindingChallenge(challenge, localSdp, remoteSdp)
        val rawSig = Base64.getDecoder().decode(sigB64)
        assertEquals(64, rawSig.size)

        // Verify signature verifies against SPKI PEM when reconstructed as ASN.1 DER
        val canonicalPayload = MeshKeyManager.buildCanonicalBindingPayload(
            challengeBytes = challenge,
            localFingerprint = MeshKeyManager.extractDtlsFingerprint(remoteSdp),
            remoteFingerprint = MeshKeyManager.extractDtlsFingerprint(localSdp)
        )
        val spkiB64 = pem.lines().filter { !it.startsWith("-----") }.joinToString("")
        val pubKey = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(spkiB64)))

        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(pubKey)
        verifier.update(canonicalPayload)
        assertTrue(verifier.verify(p1363ToDer(rawSig)))

        assertThrows(IllegalArgumentException::class.java) {
            MeshKeyManager.extractDtlsFingerprint("v=0\r\na=fingerprint:sha-512 $fpA\r\n")
        }
    }

    @Test
    fun `binary protobuf stream agent state update decodes thinking, response, and approval`() {
        val respBytes = WireCodec.ProtoWriter().apply {
            writeMessage(1) { // AgentStateUpdate
                writeString(1, "cascade-123")
                writeString(2, "traj-456")
                writeInt32(3, 2) // RUNNING
                writeMessage(7) { // TrajectoryUpdate
                    writeMessage(1) { // StepsUpdate
                        writeUint32(1, 0)
                        writeUint32(1, 1)
                        writeMessage(2) { // Step 0: PLANNER_RESPONSE
                            writeInt32(1, 15)
                            writeInt32(4, 3) // DONE
                            writeMessage(20) {
                                writeString(3, "internal thoughts")
                                writeString(1, "Here is the answer")
                            }
                        }
                        writeMessage(2) { // Step 1: RUN_COMMAND WAITING
                            writeInt32(1, 21)
                            writeInt32(4, 9) // WAITING
                            writeMessage(28) {
                                writeString(23, "ls -la")
                                writeString(2, "/tmp")
                            }
                            writeMessage(56) {
                                writeMessage(3) {} // run_command interaction
                            }
                        }
                        writeUint32(3, 2)
                    }
                    writeInt32(6, 2)
                }
            }
        }.toByteArray()

        val framed = WireCodec.encodeConnectEnvelope(respBytes, flags = 0)
        val decodedFrames = WireCodec.ConnectStreamDecoder().feed(framed)
        assertEquals(1, decodedFrames.size)

        val ev = AntigravityProto.decodeStreamAgentStateUpdatesResponse(decodedFrames[0].payload)
        assertNotNull(ev)
        assertEquals("cascade-123", ev!!.conversationId)
        assertEquals("traj-456", ev.trajectoryId)
        assertEquals(CascadeRunStatus.RUNNING, ev.status)
        assertEquals(2, ev.totalLength)
        assertEquals(2, ev.updatedSteps.size)

        val step0 = ev.updatedSteps[0]
        assertEquals(StepKind.PLANNER_RESPONSE, step0.kind)
        assertEquals(StepStatus.DONE, step0.status)
        assertEquals("internal thoughts", step0.thinkingText)
        assertEquals("Here is the answer", step0.responseText)

        val step1 = ev.updatedSteps[1]
        assertEquals(StepKind.RUN_COMMAND, step1.kind)
        assertEquals(StepStatus.WAITING, step1.status)
        assertEquals("ls -la", step1.commandLine)
        assertTrue(step1.pendingInteraction is PendingInteraction.RunCommand)
    }

    @Test
    fun `oauth pkce authorize url and sapisid hash match google specs`() {
        val url = GoogleAuthManager.buildAuthorizeUrl(
            clientId = "test-desktop-client.apps.googleusercontent.com",
            redirectUri = "http://127.0.0.1:4242/oauth-callback",
            scopes = GoogleAuthManager.DESKTOP_SCOPES,
            codeChallenge = "challenge123",
            state = "state456",
            loginHint = "user@gmail.com"
        )
        assertTrue(url.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"))
        assertTrue(url.contains("client_id=test-desktop-client.apps.googleusercontent.com"))
        assertTrue(url.contains("login_hint=user%40gmail.com"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("aicode"))

        val ts = 1700000000L
        val secret = "my-sapisid-val"
        val origin = "https://antigravity.google.com"
        val expectedSha = MessageDigest.getInstance("SHA-1")
            .digest("$ts $secret $origin".toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertEquals("SAPISIDHASH ${ts}_$expectedSha", GoogleAuthManager.computeSapisidHash(secret, origin, ts))
    }

    @Test
    fun `connect json negative tail stream request and gzip boq response roundtrip`() {
        val reqFramed = AntigravityProto.encodeStreamAgentStateUpdatesRequestJson(
            conversationId = "cid-99",
            subscriberId = "sub-1",
            startIndex = -50,
            endIndexExclusive = 0
        )
        val reqFrames = WireCodec.ConnectStreamDecoder().feed(reqFramed)
        assertEquals(1, reqFrames.size)
        val reqJson = JSONObject(String(reqFrames[0].payload, Charsets.UTF_8))
        assertEquals("cid-99", reqJson.getString("conversationId"))
        assertEquals(-50, reqJson.getJSONObject("initialStepsPageBounds").getInt("startIndex"))
        assertEquals(0, reqJson.getJSONObject("initialGeneratorMetadatasPageBounds").getInt("endIndexExclusive"))

        val sampleUpdate = """{"update":{"conversationId":"cid-99","trajectoryId":"t-1","status":"CASCADE_RUN_STATUS_IDLE","mainTrajectoryUpdate":{"stepsUpdate":{"indices":[150,151],"totalLength":152,"steps":[{"type":"CORTEX_STEP_TYPE_USER_INPUT","status":"CORTEX_STEP_STATUS_DONE","userInput":{"items":[{"text":"你好"}]}},{"type":"CORTEX_STEP_TYPE_PLANNER_RESPONSE","status":"CORTEX_STEP_STATUS_DONE","plannerResponse":{"thinking":"t","response":"**回答完成**"}}]}}}}}"""
        val ev = AntigravityProto.decodeStreamAgentStateUpdatesJson(sampleUpdate, "cid-99", -50)
        assertNotNull(ev)
        assertEquals(2, ev!!.updatedSteps.size)
        assertEquals(150, ev.updatedSteps[0].index)
        assertEquals("你好", ev.updatedSteps[0].userText)
        assertEquals("**回答完成**", ev.updatedSteps[1].responseText)

        // Verify gzipped ProxyResponse decompression
        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write("gz-payload-ok".toByteArray(Charsets.UTF_8)) }
        val jspb = JSONArray().apply { put(WireCodec.b64Encode(gzOut.toByteArray())) }
        val decoded = BoqJspbCodec.decodeProxyResponseArray(jspb)
        assertEquals("gz-payload-ok", String(decoded.payload, Charsets.UTF_8))
    }

    @Test
    fun `trajectories decoder parses annotations jetbox updates and timeline groups evidence`() {
        val raw = """
            {
              "updates": {
                "c-pinned": {
                  "annotations": {"title": "Pinned Title", "pinned": true},
                  "stepCount": 42,
                  "lastUserInputTime": "2026-12-17T01:00:00Z",
                  "workspaces": [{"workspaceFolderAbsoluteUri": "file:///E:/WorkSpace/Demo"}]
                },
                "c-child": {
                  "parentConversationId": "c-pinned",
                  "summary": "Hidden subagent"
                },
                "c-recent": {
                  "summary": "",
                  "stepCount": 5,
                  "lastModifiedTime": "2026-12-17T02:00:00Z",
                  "firstUserInputStep": {"userInput": {"items": [{"text": "修复超时问题"}]}}
                }
              }
            }
        """.trimIndent()
        val parsed = AntigravityProto.parseTrajectoriesJson(raw)
        assertEquals(2, parsed.size)
        assertEquals("c-pinned", parsed[0].cascadeId) // pinned sorts first
        assertEquals("Pinned Title", parsed[0].title)
        assertTrue(parsed[0].pinned)
        assertEquals("c-recent", parsed[1].cascadeId)
        assertEquals("修复超时问题", parsed[1].title)

        val steps = listOf(
            CascadeStepItem(0, StepKind.USER_INPUT, StepStatus.DONE, userText = "Check build"),
            CascadeStepItem(1, StepKind.PLANNER_RESPONSE, StepStatus.DONE, thinkingText = "First look", responseText = ""),
            CascadeStepItem(2, StepKind.VIEW_FILE, StepStatus.DONE, filePath = "file:///a/b.kt"),
            CascadeStepItem(3, StepKind.RUN_COMMAND, StepStatus.DONE, commandLine = "./gradlew test", exitCode = 0),
            CascadeStepItem(4, StepKind.CODE_ACTION, StepStatus.DONE, filePath = "file:///a/b.kt", additions = 3, deletions = 1),
            CascadeStepItem(5, StepKind.PLANNER_RESPONSE, StepStatus.DONE, thinkingText = "Wrap up", responseText = "All green!")
        )
        val items = TimelineProjector.buildDisplayItems(steps, isCascadeRunning = false)
        assertEquals(3, items.size)
        assertTrue(items[0] is TimelineItem.UserTurn)
        val grp = items[1] as TimelineItem.EvidenceGroup
        assertEquals(3, grp.steps.size)
        assertEquals(1, grp.filesChangedCount)
        val reply = items[2] as TimelineItem.AssistantReply
        assertEquals("All green!", reply.step.responseText)
        assertTrue(reply.absorbedThinkingText.contains("First look"))
        assertTrue(reply.absorbedThinkingText.contains("Wrap up"))

        val mdBlocks = AgyMarkdownParser.parse("# Title\n\n> [!WARNING]\n> Check timeout\n\n| ColA | ColB |\n|---|---|\n| 1 | 2 |\n\n````kotlin\nprintln(1)\n````")
        assertTrue(mdBlocks.any { it is AgyMdBlock.Heading && it.level == 1 })
        assertTrue(mdBlocks.any { it is AgyMdBlock.Blockquote && it.alertKind == "WARNING" })
        assertTrue(mdBlocks.any { it is AgyMdBlock.TableBlock && it.headers == listOf("ColA", "ColB") })
        assertTrue(mdBlocks.any { it is AgyMdBlock.CodeBlock && it.language == "kotlin" })
    }

    @Test
    fun `resilience matcher risk classifier api key extractor and turn diff work accurately`() {
        // 1. UUID rotation family matching
        val instances = listOf(
            RemoteInstance("old-uuid", "mbp01a2b3c-dark-ray", statusCode = 2),
            RemoteInstance("new-uuid", "mbp01a2b3c-bright-sky", statusCode = 1),
            RemoteInstance("other-generic", "MacBook Pro", statusCode = 1)
        )
        val rotated = RelayInstanceMatcher.resolveReachableInstance(instances, "old-uuid", "mbp01a2b3c-dark-ray")
        assertNotNull(rotated)
        assertEquals("new-uuid", rotated!!.uuid)

        val genericInstances = listOf(
            RemoteInstance("mac-1", "MacBook Pro", statusCode = 2),
            RemoteInstance("mac-2", "MacBook Pro", statusCode = 1)
        )
        assertNull(RelayInstanceMatcher.resolveReachableInstance(genericInstances, "mac-1", "MacBook Pro"))

        // 2. ApprovalRiskClassifier
        assertEquals(ApprovalRiskLevel.HIGH, ApprovalRiskClassifier.classifyCommand("git push --force origin main").level)
        assertEquals(ApprovalRiskLevel.LOW, ApprovalRiskClassifier.classifyCommand("./gradlew test").level)
        assertEquals(ApprovalRiskLevel.HIGH, ApprovalRiskClassifier.classifyCommand("git status && rm -rf /tmp/x").level)
        assertEquals(ApprovalRiskLevel.STANDARD, ApprovalRiskClassifier.classifyCommand("python3 build.py").level)

        // 3. RelayApiKeyExtractor
        val html = """
            firebaseConfig = { apiKey: "AIzaSyFirebaseDummyKey12345678901234567", authDomain: "x.firebaseapp.com" };
            ConfigService.API_KEY = "AIzaSyCUicsvglkMf8CM2MPlGjopIcIxu3VJEDU";
        """.trimIndent()
        assertEquals("AIzaSyCUicsvglkMf8CM2MPlGjopIcIxu3VJEDU", RelayApiKeyExtractor.extractBestApiKey(html))
        assertFalse(RelayApiKeyExtractor.isPlausibleGoogleApiKey("SNlM0e_xsrf_token"))

        // 4. Turn Diff & Question presentation
        val diffJson = """{"fileDiffs":{"file:///src/Main.kt":{"originalContents":"val a = 1\nval b = 2","modifiedContents":"val a = 1\nval b = 3\nval c = 4"}}}"""
        val diffs = AntigravityProto.parseTurnDiffJson(diffJson)
        assertEquals(1, diffs.size)
        assertTrue(diffs[0].additions >= 2)
        assertTrue(diffs[0].deletions >= 1)
        assertTrue(diffs[0].lines.any { it.kind == DiffLineKind.ADD && it.text == "val c = 4" })

        val opt = AntigravityProto.parseQuestionOptionPresentation("o1", "Option A — Best for mobile (Recommended)")
        assertTrue(opt.isRecommended)
        assertEquals("Option A", opt.label)
        assertEquals("Best for mobile", opt.subtitle)

        // 5. PbStreamFrameParser + subagent target cascadeId
        val msgBytes = "hello-proto".toByteArray()
        val pbStream = WireCodec.ProtoWriter().apply {
            writeBytes(1, msgBytes)
            writeMessage(2) { writeInt32(1, 0); writeString(2, "OK") }
        }.toByteArray()
        val parser = DirectCloudClient.PbStreamFrameParser()
        val frames = parser.feed(pbStream.copyOfRange(0, 5)) + parser.feed(pbStream.copyOfRange(5, pbStream.size))
        assertEquals(2, frames.size)
        assertEquals("hello-proto", String((frames[0] as DirectCloudClient.PbStreamFrameParser.Frame.Message).payload))
        assertEquals(0, (frames[1] as DirectCloudClient.PbStreamFrameParser.Frame.Status).statusCode)

        val subPi = PendingInteraction.RunCommand(
            trajectoryId = "parent-cid",
            stepIndex = 4,
            proposedCommandLine = "git status",
            sourceTrajectoryId = "subagent-cid",
            sourceStepIndex = 2
        )
        val encoded = JSONObject(AntigravityProto.encodeHandleInteractionWithCascadeJson("parent-cid", subPi, true))
        assertEquals("subagent-cid", encoded.getString("cascadeId"))
        assertEquals(2, encoded.getJSONObject("interaction").getInt("stepIndex"))
    }

    @Test
    fun `connection log store redacts bearer cookies and refresh tokens`() {
        val raw = "Authorization: Bearer ya29.abc123_secret; Cookie: SAPISID=xyz987; refresh=1//04secretRefreshToken; SAPISIDHASH 1700_abcdef"
        val clean = ConnectionLogStore.redactSecrets(raw)
        assertFalse(clean.contains("ya29.abc123_secret"))
        assertFalse(clean.contains("xyz987"))
        assertFalse(clean.contains("04secretRefreshToken"))
        assertFalse(clean.contains("1700_abcdef"))
        assertTrue(clean.contains("[REDACTED]"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `atomic cancel watcher immediately unblocks infinite socket read on timeout`() {
        val server = java.net.ServerSocket(0)
        val accepted = java.util.concurrent.CountDownLatch(1)
        val serverThread = Thread {
            runCatching {
                val sock = server.accept()
                accepted.countDown()
                // Hold connection open silently without closing
                Thread.sleep(10_000L)
                sock.close()
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        val startMs = System.currentTimeMillis()
        runBlocking {
            val clientSock = java.net.Socket("127.0.0.1", server.localPort)
            assertTrue(accepted.await(2, java.util.concurrent.TimeUnit.SECONDS))
            val result = withTimeoutOrNull(250L) {
                coroutineScope {
                    val watcher = launch(Dispatchers.Unconfined, start = CoroutineStart.ATOMIC) {
                        try {
                            awaitCancellation()
                        } finally {
                            runCatching { clientSock.close() }
                        }
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            clientSock.getInputStream().read()
                        }
                    } catch (t: Throwable) {
                        if (!isActive) throw CancellationException("Socket aborted on timeout", t)
                        throw t
                    } finally {
                        watcher.cancel()
                        runCatching { clientSock.close() }
                    }
                }
            }
            assertNull(result)
        }
        val elapsedMs = System.currentTimeMillis() - startMs
        runCatching { server.close() }
        assertTrue("Expected fast timeout abort (<1500ms) but took ${elapsedMs}ms", elapsedMs < 1500L)
    }

    @Test
    fun `artifact snapshots diffs statUri and step markdown links parse accurately`() {
        val snapJson = """
            {
              "artifactSnapshots": [
                {
                  "artifactName": "implementation_plan.md",
                  "artifactAbsoluteUri": "file:///C:/Users/drq/brain/implementation_plan.md",
                  "content": "# Plan\nDetails here",
                  "artifactMetadata": {
                    "artifactType": "ARTIFACT_TYPE_IMPLEMENTATION_PLAN",
                    "summary": "Fix auth and add export"
                  }
                }
              ]
            }
        """.trimIndent()
        val snaps = AntigravityProto.parseArtifactSnapshotsJson(snapJson)
        assertEquals(1, snaps.size)
        assertEquals("implementation_plan.md", snaps[0].name)
        assertEquals("# Plan\nDetails here", snaps[0].contentText)
        assertEquals("Fix auth and add export", snaps[0].summary)

        val diffJson = """
            {
              "fileDiffs": {
                "file:///C:/Users/drq/brain/walkthrough.md": {
                  "isArtifactFile": true,
                  "originalContents": "",
                  "modifiedContents": "# Walkthrough\nDone"
                }
              }
            }
        """.trimIndent()
        assertEquals(0, AntigravityProto.parseTurnDiffJson(diffJson).size)
        val diffArts = AntigravityProto.parseTurnArtifactDiffsJson(diffJson)
        assertEquals(1, diffArts.size)
        assertEquals("walkthrough.md", diffArts[0].name)
        assertEquals("# Walkthrough\nDone", diffArts[0].contentText)

        // Binary PNG magic bytes via StatUri base64 content
        val pngMagic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val b64Png = WireCodec.b64Encode(pngMagic)
        val statJson = """{"normalizedUri":"file:///tmp/screen.png","size":"8","content":"$b64Png"}"""
        val statPayload = AntigravityProto.decodeStatUriResponseJson(statJson, "file:///tmp/screen.png")
        assertArrayEquals(pngMagic, statPayload.rawBytes)
        assertNull(statPayload.textContent)
        assertEquals("screen.png", statPayload.fileName)

        // Step extraction (notifyUser reviewAbsoluteUris + markdown link + image)
        val steps = listOf(
            CascadeStepItem(
                index = 0,
                kind = StepKind.NOTIFY_USER,
                status = StepStatus.DONE,
                responseText = "See [report.md](file:///C:/work/report.md) and ![preview](file:///C:/work/out.png)",
                artifactUris = listOf("file:///C:/work/task.md")
            )
        )
        val extracted = AntigravityProto.extractArtifactsFromSteps(steps)
        assertEquals(3, extracted.size)
        assertEquals("task.md", extracted[0].name)
        assertEquals("report.md", extracted[1].name)
        assertTrue(extracted[2].isImage)
    }

    @Test
    fun `usage context window credits cost summary and quota responses parse accurately`() {
        val streamUsageJson = """
            {
              "update": {
                "conversationId": "cid-u1",
                "trajectoryId": "traj-u1",
                "status": "CASCADE_RUN_STATUS_RUNNING",
                "contextWindowUsage": {
                  "estimatedTokensUsed": 48500,
                  "maxContextTokens": 128000,
                  "estimatedAfterCompaction": true,
                  "tokenGroups": [
                    {"name": "History", "numTokens": 24000},
                    {"name": "Files", "numTokens": 18200}
                  ]
                },
                "creditUsageSummary": {
                  "consumedCredits": [
                    {"credits": [{"creditType": "GOOGLE_ONE_AI", "creditAmount": "3"}]},
                    {"credits": [{"creditType": "GOOGLE_ONE_AI", "creditAmount": 2}]}
                  ]
                },
                "costSummary": {
                  "total": {
                    "cumulativeTotal": {
                      "input": {"tokens": "32000"},
                      "cacheRead": {"tokens": "14000"},
                      "output": {"tokens": "2500"},
                      "thinking": {"tokens": "900"},
                      "generationCount": 4,
                      "estimatedCostUsd": 0.0425,
                      "pricing": {"modelName": "gemini-3-pro"}
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val evJson = AntigravityProto.decodeStreamAgentStateUpdatesJson(streamUsageJson, "cid-u1")
        assertNotNull(evJson)
        val delta = evJson!!.usageUpdate!!
        assertEquals(48500, delta.estimatedTokensUsed)
        assertEquals(128000, delta.maxContextTokens)
        assertTrue(delta.estimatedAfterCompaction)
        assertTrue(delta.tokenBreakdownSummary.contains("History 24K"))
        assertEquals(5L, delta.totalConsumedCredits)
        assertEquals(32000L, delta.inputTokens)
        assertEquals(14000L, delta.cacheReadTokens)
        assertEquals(2500L, delta.outputTokens)
        assertEquals(900L, delta.thinkingTokens)
        assertEquals(4, delta.generationCount)
        assertEquals(0.0425, delta.estimatedCostUsd!!, 0.0001)
        assertEquals("gemini-3-pro", delta.activePricingModelName)

        // Binary protobuf AgentStateUpdate roundtrip with ContextWindowUsage + CreditUsageSummary + CostSummary
        val cwProto = WireCodec.ProtoWriter().apply {
            writeInt32(3, 64000)
            writeInt32(4, 200000)
            writeMessage(5) {
                writeString(1, "Workspace")
                writeInt32(4, 15000)
            }
            writeBool(6, true)
        }.toByteArray()
        val credProto = WireCodec.ProtoWriter().apply {
            writeMessage(1) {
                writeMessage(1) {
                    writeInt64(2, 7L)
                }
            }
        }.toByteArray()
        // Build CostDisplaySection cleanly with raw fixed32
        val cumSectionOut = ByteArrayOutputStream().apply {
            write(WireCodec.ProtoWriter().apply {
                writeMessage(1) { writeInt64(1, 10000L) }
                writeMessage(2) { writeInt64(1, 5000L) }
                writeMessage(3) { writeInt64(1, 2000L) }
                writeMessage(4) { writeInt64(1, 600L) }
                writeInt32(8, 3)
                writeMessage(10) { writeString(4, "claude-opus-4-6") }
            }.toByteArray())
            val tag = (9 shl 3) or WireCodec.WIRE_FIXED32
            write(tag)
            val bits = java.lang.Float.floatToRawIntBits(0.125f)
            write(bits and 0xFF)
            write((bits ushr 8) and 0xFF)
            write((bits ushr 16) and 0xFF)
            write((bits ushr 24) and 0xFF)
        }.toByteArray()
        val fullCostBytes = WireCodec.ProtoWriter().apply {
            writeMessage(2) {
                writeBytes(3, cumSectionOut)
            }
        }.toByteArray()
        val updateBytes = WireCodec.ProtoWriter().apply {
            writeString(1, "cid-pb")
            writeString(2, "traj-pb")
            writeBytes(15, credProto)
            writeBytes(16, fullCostBytes)
            writeBytes(28, cwProto)
        }.toByteArray()
        val respBytes = WireCodec.ProtoWriter().apply {
            writeBytes(1, updateBytes)
        }.toByteArray()
        val evPb = AntigravityProto.decodeStreamAgentStateUpdatesResponse(respBytes)!!
        val pbDelta = evPb.usageUpdate!!
        assertEquals(64000, pbDelta.estimatedTokensUsed)
        assertEquals(200000, pbDelta.maxContextTokens)
        assertTrue(pbDelta.tokenBreakdownSummary.contains("Workspace 15K"))
        assertEquals(7L, pbDelta.totalConsumedCredits)
        assertEquals(10000L, pbDelta.inputTokens)
        assertEquals(5000L, pbDelta.cacheReadTokens)
        assertEquals(2000L, pbDelta.outputTokens)
        assertEquals(600L, pbDelta.thinkingTokens)
        assertEquals(3, pbDelta.generationCount)
        assertEquals(0.125, pbDelta.estimatedCostUsd!!, 0.0001)
        assertEquals("claude-opus-4-6", pbDelta.activePricingModelName)

        // Model config + quota buckets + trajectory lastUserInputStepIndex
        val modelJson = """
            {
              "clientModelConfigs": [
                {
                  "label": "Claude Sonnet 4.6",
                  "modelOrAlias": {"model": "MODEL_CLAUDE_SONNET"},
                  "creditMultiplier": 1.5,
                  "quotaInfo": {"remainingFraction": 0.72, "resetTime": "2099-01-01T00:00:00Z"}
                }
              ]
            }
        """.trimIndent()
        val models = AntigravityProto.parseModelConfigDataJson(modelJson)
        assertEquals(1, models.size)
        assertEquals(0.72, models[0].remainingFraction!!, 0.001)
        assertEquals(1.5, models[0].creditMultiplier!!, 0.001)
        assertEquals("2099-01-01T00:00:00Z", models[0].resetTime)

        val quotaSummary = AntigravityProto.parseUserQuotaSummaryJson(
            """{"summary":{"description":"Pro Plan","buckets":[{"bucketId":"b1","displayName":"Claude","window":"5h","remainingFraction":0.8,"remainingAmount":"80"}]}}"""
        )
        assertEquals(1, quotaSummary.quotaBuckets.size)
        assertEquals("Pro Plan", quotaSummary.quotaSummaryDescription)
        assertEquals(80L, quotaSummary.quotaBuckets[0].remainingAmount)

        val codeAssist = AntigravityProto.parseLoadCodeAssistJson(
            """{"response":{"currentTier":{"id":"pro","name":"Google AI Pro","availableCredits":[{"creditType":"GOOGLE_ONE_AI","creditAmount":"1200"}]}}}"""
        )
        val merged = AntigravityProto.mergeAccountUsageSnapshots(quotaSummary, codeAssist)
        assertEquals("Google AI Pro", merged.planName)
        assertEquals(1200L, merged.availableCredits)
        assertEquals(1, merged.quotaBuckets.size)

        val trajJson = """{"trajectorySummaries":{"c1":{"summary":"Long task","stepCount":120,"lastUserInputStepIndex":92}}}"""
        val trajs = AntigravityProto.parseTrajectoriesJson(trajJson)
        assertEquals(1, trajs.size)
        assertEquals(92, trajs[0].lastUserInputStepIndex)

        assertEquals("48K", UsageFormatters.formatTokenCount(48000L))
        assertEquals("1.50M", UsageFormatters.formatTokenCount(1_500_000L))
        val nowFixed = java.time.Instant.parse("2026-12-17T01:00:00Z").toEpochMilli()
        assertEquals("1h30m后重置", UsageFormatters.formatResetCountdown("2026-12-17T02:30:00Z", nowFixed))
    }

    @Test
    fun `jetbox delta search conversations projects and windows path normalization work accurately`() {
        // Windows percent-encoded drive URI normalizes identically to regular path
        assertEquals(
            "E:/WorkSpace/AgyClient",
            ProjectUtils.normalizeWorkspacePath("file:///e%3A/WorkSpace/AgyClient/")
        )
        assertEquals(
            "E:/WorkSpace/AgyClient",
            ProjectUtils.normalizeWorkspacePath("file:///E:/WorkSpace/AgyClient")
        )

        // Jetbox delta retains historical stopped/killed entries and parses deletes
        val jetboxRaw = """
            {
              "updates": {
                "hist-1": {
                  "summary": "历史项目任务",
                  "status": "CASCADE_RUN_STATUS_UNSPECIFIED",
                  "killed": true,
                  "stepCount": 33,
                  "lastModifiedTime": "2026-12-16T10:00:00Z",
                  "workspaces": [{"workspaceFolderAbsoluteUri": "file:///e%3A/WorkSpace/AgyClient"}]
                },
                "sub-1": {
                  "summary": "Subagent",
                  "trajectoryMetadata": {"parentConversationId": "hist-1"}
                }
              },
              "deletes": ["old-deleted"]
            }
        """.trimIndent()
        val delta = AntigravityProto.parseJetboxSummariesDeltaJson(jetboxRaw)
        assertEquals(1, delta.updates.size)
        assertEquals("hist-1", delta.updates[0].cascadeId)
        assertEquals(listOf("E:/WorkSpace/AgyClient"), delta.updates[0].workspaces)
        assertEquals(listOf("old-deleted"), delta.deletes)

        // SearchConversations recency backfill + ListProjects / ReadProjects enrichment
        val searchJson = """
            {
              "results": [
                {
                  "cascadeId": "search-2",
                  "title": "旧项目调试记录",
                  "workspaceName": "OtherProj",
                  "lastModifiedTime": "2026-12-15T08:00:00Z",
                  "needsAttention": true,
                  "archived": false
                }
              ]
            }
        """.trimIndent()
        val searched = AntigravityProto.parseSearchConversationsJson(searchJson)
        assertEquals(1, searched.size)
        assertEquals("search-2", searched[0].cascadeId)
        assertEquals(1, searched[0].waitingStepCount)
        assertEquals("OtherProj", searched[0].projectName)

        val ids = AntigravityProto.parseListProjectIdsJson("""{"projectIds":["p-agy","p-other"]}""")
        assertEquals(listOf("p-agy", "p-other"), ids)

        val projectsJson = """
            {
              "projects": [
                {
                  "id": "p-agy",
                  "name": "AgyClient App",
                  "projectResources": {"resources": [{"folderUri": "file:///E:/WorkSpace/AgyClient"}]},
                  "projectConversations": {"conversations": [{"conversationId": "hist-1"}]}
                },
                {
                  "id": "p-other",
                  "name": "OtherProj",
                  "environments": [{"id": "env1", "resources": {"resources": [{"gitFolder": {"folderUri": "file:///E:/WorkSpace/OtherProj"}}]}}]
                }
              ]
            }
        """.trimIndent()
        val projects = AntigravityProto.parseReadProjectsJson(projectsJson)
        assertEquals(2, projects.size)
        assertEquals("E:/WorkSpace/AgyClient", projects[0].workspacePath)
        assertEquals("E:/WorkSpace/OtherProj", projects[1].workspacePath)

        val enriched = AntigravityProto.mergeSummariesWithProjects(
            summaries = delta.updates + searched,
            projects = projects,
            activeWorkspaces = listOf("file:///E:/WorkSpace/AgyClient")
        )
        val h1 = enriched.first { it.cascadeId == "hist-1" }
        assertEquals("p-agy", h1.projectId)
        assertEquals("AgyClient App", h1.projectName)
        assertEquals("proj:p-agy", h1.projectGroupKey)
    }

    @Test
    fun `two pool quota aggregation and disconnect error classification work cleanly`() {
        val nowMs = java.time.Instant.parse("2026-12-17T00:00:00Z").toEpochMilli()
        val models = listOf(
            ModelOption(
                id = "m-gem-high",
                label = "Gemini 3.1 Pro (High)",
                modelEnum = "MODEL_PLACEHOLDER_M37",
                remainingFraction = 0.82,
                resetTime = "2026-12-17T03:00:00Z" // +3h -> 5h window
            ),
            ModelOption(
                id = "m-gem-flash",
                label = "Gemini 3 Flash",
                modelEnum = "MODEL_GEMINI_FLASH",
                remainingFraction = 0.85,
                resetTime = "2026-12-17T03:00:00Z"
            ),
            ModelOption(
                id = "m-claude-opus",
                label = "Claude Opus 4.6 (Thinking)",
                modelEnum = "MODEL_CLAUDE_OPUS",
                remainingFraction = 0.45,
                resetTime = "2026-12-21T00:00:00Z" // +4d -> weekly window
            ),
            ModelOption(
                id = "m-codex",
                label = "GPT-OSS 120B (Codex)",
                modelEnum = "MODEL_OPENAI_GPT_OSS",
                remainingFraction = 0.50,
                resetTime = "2026-12-17T04:00:00Z" // +4h -> 5h window
            )
        )

        val fallbackSnapshot = UsageSnapshot()
        val poolsFallback = fallbackSnapshot.summarizeQuotaPools(models, nowMs)
        assertEquals(2, poolsFallback.size)
        assertEquals(QuotaPoolKind.GEMINI, poolsFallback[0].kind)
        assertEquals(0.82, poolsFallback[0].fiveHour?.remainingFraction!!, 0.001)
        assertEquals(null, poolsFallback[0].weekly)
        assertEquals(QuotaPoolKind.CLAUDE_CODEX, poolsFallback[1].kind)
        assertEquals(0.50, poolsFallback[1].fiveHour?.remainingFraction!!, 0.001)
        assertEquals(0.45, poolsFallback[1].weekly?.remainingFraction!!, 0.001)

        // Explicit UserQuotaSummary buckets override inferred model slots cleanly
        val fullSnapshot = UsageSnapshot(
            quotaBuckets = listOf(
                QuotaBucketItem("gem-5h", "Gemini", remainingFraction = 0.90, windowLabel = "5h"),
                QuotaBucketItem("gem-wk", "Gemini", remainingFraction = 0.70, windowLabel = "weekly"),
                QuotaBucketItem("claude-5h", "Claude / Codex", remainingFraction = 0.60, remainingAmount = 60L, windowLabel = "5小时"),
                QuotaBucketItem("claude-wk", "Claude / Codex", remainingFraction = 0.35, remainingAmount = 350L, windowLabel = "7d")
            )
        )
        val poolsExplicit = fullSnapshot.summarizeQuotaPools(models, nowMs)
        assertEquals(2, poolsExplicit.size)
        assertEquals(0.90, poolsExplicit[0].fiveHour?.remainingFraction!!, 0.001)
        assertEquals(0.70, poolsExplicit[0].weekly?.remainingFraction!!, 0.001)
        assertEquals(QuotaWindowKind.WEEKLY, UsageFormatters.classifyQuotaWindow("7d").first)
        assertEquals(0.60, poolsExplicit[1].fiveHour?.remainingFraction!!, 0.001)
        assertEquals(60L, poolsExplicit[1].fiveHour?.remainingAmount)
        assertEquals(0.35, poolsExplicit[1].weekly?.remainingFraction!!, 0.001)
        assertEquals(350L, poolsExplicit[1].weekly?.remainingAmount)
        assertEquals("Claude Opus 4.6", UsageFormatters.conciseModelLabel("Claude Opus 4.6 (Thinking)"))

        // Disconnect / not-found / ambiguous error classification
        val timeoutEx = runCatching {
            runBlocking { withTimeout(1) { delay(50) } }
        }.exceptionOrNull()!!
        assertTrue(AntigravityRpcClient.isDisconnectError(timeoutEx))
        assertTrue(AntigravityRpcClient.isDisconnectError(java.io.IOException("WebRTC mesh-dc not ready")))
        assertTrue(AntigravityRpcClient.isDisconnectError(BoqApiClient.BoqRpcException(503, 14, "UNAVAILABLE")))
        assertFalse(AntigravityRpcClient.isDisconnectError(BoqApiClient.BoqRpcException(400, 3, "invalid argument")))
        assertTrue(AntigravityRpcClient.isNotFoundError(BoqApiClient.BoqRpcException(404, 5, "trajectory not found")))
        assertFalse(DurableOutboxStore.isAmbiguousTransportError(java.io.IOException("WebRTC mesh-dc not ready")))
        assertTrue(DurableOutboxStore.isAmbiguousTransportError(timeoutEx))
    }

    @Test
    fun `grouped model catalog and RetrieveUserQuotaSummary response wrapper parse accurately`() {
        val cfgJson = """
            {
              "clientModelConfigs": [
                {"label":"Gemini 3.1 Pro (High)","modelId":"gem-31-pro-high","modelOrAlias":{"model":"MODEL_M37_H"},"isRecommended":true,"quotaInfo":{"remainingFraction":0.8,"resetTime":"2026-12-17T05:30:00Z"}},
                {"label":"Gemini 3.1 Pro (Low)","modelId":"gem-31-pro-low","modelOrAlias":{"model":"MODEL_M37_L"},"quotaInfo":{"remainingFraction":0.8,"resetTime":"2026-12-17T05:30:00Z"}},
                {"label":"Gemini 3 Flash","modelId":"gem-3-flash","modelOrAlias":{"model":"MODEL_FLASH"},"quotaInfo":{"remainingFraction":0.8,"resetTime":"2026-12-17T05:30:00Z"}},
                {"label":"Claude Sonnet 4.6","modelId":"claude-sonnet","modelOrAlias":{"model":"MODEL_CLAUDE_S"}},
                {"label":"Claude Sonnet 4.6 (Thinking)","modelId":"claude-sonnet-t","modelOrAlias":{"model":"MODEL_CLAUDE_ST"},"creditMultiplier":1.5},
                {"label":"GPT-OSS 120B (Medium)","modelId":"gpt-oss-m","modelOrAlias":{"model":"MODEL_GPT_OSS"}}
              ],
              "clientModelSorts": [
                {"name":"Default","groups":[{"groupName":"Gemini","modelLabels":["Gemini 3.1 Pro (High)","Gemini 3.1 Pro (Low)","Gemini 3 Flash"]}]}
              ],
              "groupedModels": {
                "gem-31-pro": {
                  "displayName": "Gemini 3.1 Pro",
                  "defaultThinkingSuffix": "(High)",
                  "supportedThinkingLevels": [
                    {"thinkingSuffix":"(Low)","thinkingDisplayName":"Low"},
                    {"thinkingSuffix":"(High)","thinkingDisplayName":"High"}
                  ]
                }
              }
            }
        """.trimIndent()
        val parsedModels = AntigravityProto.parseModelConfigDataJson(cfgJson)
        assertEquals(6, parsedModels.size)
        assertEquals("Gemini 3.1 Pro", parsedModels[0].baseModelName)
        assertEquals("High", parsedModels[0].thinkingLevelLabel)
        assertTrue(parsedModels[0].isDefaultThinking)
        assertEquals("Gemini", parsedModels[0].sortGroupName)

        val grouped = ModelCatalogGrouper.groupModels(parsedModels)
        assertEquals(4, grouped.size)
        assertEquals(ModelFamilyCategory.GEMINI, grouped[0].category)
        assertEquals("Gemini 3.1 Pro", grouped[0].baseName)
        assertEquals(2, grouped[0].variants.size)
        assertEquals(ModelFamilyCategory.GEMINI, grouped[1].category)
        assertEquals("Gemini 3 Flash", grouped[1].baseName)
        assertEquals(1, grouped[1].variants.size)
        assertEquals(ModelFamilyCategory.CLAUDE, grouped[2].category)
        assertEquals("Claude Sonnet 4.6", grouped[2].baseName)
        assertEquals(2, grouped[2].variants.size)
        assertEquals(ModelFamilyCategory.CODEX_GPT, grouped[3].category)
        assertEquals("GPT-OSS 120B", grouped[3].baseName)

        val pickedHigh = ModelCatalogGrouper.pickMatchingVariant(grouped[0], preferredTierRank = 4)
        assertEquals("MODEL_M37_H", pickedHigh.modelEnum)

        // RetrieveUserQuotaSummary response wrapper with separate 5h + weekly buckets & exhausted zero fraction
        val retrieveResp = """
            {
              "response": {
                "groups": [
                  {
                    "displayName": "Gemini Models",
                    "buckets": [
                      {"displayName": "5-Hour Limit", "window": "5h", "remainingFraction": 0.65, "resetTime": "2026-12-17T04:00:00Z"},
                      {"displayName": "Weekly Limit", "window": "7d", "resetTime": "2026-12-21T12:00:00+08:00"}
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val parsedQuota = AntigravityProto.parseUserQuotaSummaryJson(retrieveResp)
        assertEquals(2, parsedQuota.quotaBuckets.size)
        val nowMs = java.time.Instant.parse("2026-12-17T01:00:00Z").toEpochMilli()
        val pools = parsedQuota.summarizeQuotaPools(parsedModels, nowMs)
        val gemPool = pools.first { it.kind == QuotaPoolKind.GEMINI }
        assertEquals(0.65, gemPool.fiveHour?.remainingFraction!!, 0.001)
        assertEquals(0.0, gemPool.weekly?.remainingFraction!!, 0.001)
        val resetWithClock = UsageFormatters.formatResetWithClockTime(
            gemPool.fiveHour?.resetTime.orEmpty(),
            nowMs,
            java.time.ZoneOffset.UTC
        )
        assertEquals("3h0m后重置 (04:00)", resetWithClock)

        val ca = AntigravityProto.parseLoadCodeAssistJson(
            """{"response":{"cloudaicompanionProject":"projects/demo-proj/locations/us-central1","currentTier":{"name":"AI Pro"}}}"""
        )
        assertEquals("projects/demo-proj/locations/us-central1", ca.cloudAiCompanionProject)
    }

    @Test
    fun `encodeSendUserCascadeMessageJson supports inline media attachments and orchestrator config without uri`() {
        val orchModel = ModelOption(
            id = "orch-1",
            label = "Antigravity Orchestrator (High)",
            modelEnum = "MODEL_ORCHESTRATOR_V1"
        )
        assertTrue(ModelCatalogGrouper.isOrchestratorModel(orchModel))
        assertEquals(ModelFamilyCategory.ORCHESTRATOR, ModelCatalogGrouper.classifyCategory(orchModel))

        val attachments = listOf(
            PromptAttachment(
                id = "a1",
                fileName = "ui_bug.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 2048L,
                base64Data = "/9j/4AAQSkZJRg==",
                isImage = true
            ),
            PromptAttachment(
                id = "a2",
                fileName = "Config.kt",
                mimeType = "text/plain",
                sizeBytes = 64L,
                base64Data = "",
                isImage = false,
                inlineText = "val debug = true"
            ),
            PromptAttachment(
                id = "a3",
                fileName = "design.pdf",
                mimeType = "application/pdf",
                sizeBytes = 4096L,
                base64Data = "JVBERi0xLjQ=",
                isImage = false
            )
        )
        val orchOpts = OrchestratorOptions(
            executionModelEnum = "MODEL_GEMINI_3_FLASH",
            readOnlyPlanMode = true,
            agenticMode = false,
            autonomous = false,
            useAiCredits = true,
            responseLanguage = "zh-CN"
        )

        val encoded = AntigravityProto.encodeSendUserCascadeMessageJson(
            cascadeId = "cid-orch-1",
            text = "",
            modelEnum = orchModel.modelEnum,
            clientMessageId = "cmsg-1",
            attachments = attachments,
            orchestratorOptions = orchOpts
        )
        val root = JSONObject(encoded)
        val items = root.getJSONArray("items")
        assertEquals(2, items.length())
        assertTrue(items.getJSONObject(0).getString("text").isNotBlank())
        assertTrue(items.getJSONObject(1).getString("text").contains("Config.kt"))
        assertTrue(items.getJSONObject(1).getString("text").contains("val debug = true"))

        val media = root.getJSONArray("media")
        assertEquals(2, media.length())
        val imgMedia = media.getJSONObject(0)
        assertEquals("image/jpeg", imgMedia.getString("mimeType"))
        assertEquals("/9j/4AAQSkZJRg==", imgMedia.getString("inlineData"))
        assertEquals("ui_bug.jpg", imgMedia.getString("description"))
        assertFalse(imgMedia.has("uri"))
        val pdfMedia = media.getJSONObject(1)
        assertEquals("application/pdf", pdfMedia.getString("mimeType"))
        assertEquals("design.pdf", pdfMedia.getString("description"))
        assertFalse(pdfMedia.has("uri"))

        val planner = root.getJSONObject("cascadeConfig").getJSONObject("plannerConfig")
        assertEquals("MODEL_ORCHESTRATOR_V1", planner.getString("planModel"))
        assertEquals("MODEL_GEMINI_3_FLASH", planner.getJSONObject("planExecuteConfig").getString("executionModel"))
        val conv = planner.getJSONObject("conversational")
        assertEquals("CONVERSATIONAL_PLANNER_MODE_READ_ONLY", conv.getString("plannerMode"))
        assertFalse(conv.getBoolean("agenticMode"))
        assertFalse(planner.getBoolean("autonomous"))
        assertTrue(planner.getBoolean("useAiCredits"))
        assertEquals("zh-CN", planner.getString("responseLanguage"))
    }

    @Test
    fun `TimelineProjector folds execution steps task boundaries and thoughts behind final response`() {
        val steps = listOf(
            CascadeStepItem(
                index = 0,
                kind = StepKind.USER_INPUT,
                status = StepStatus.DONE,
                userText = "帮我查一下问题"
            ),
            CascadeStepItem(
                index = 1,
                kind = StepKind.TASK_BOUNDARY,
                status = StepStatus.DONE,
                title = "排查模块",
                detailText = "Checking workspace"
            ),
            CascadeStepItem(
                index = 2,
                kind = StepKind.PLANNER_RESPONSE,
                status = StepStatus.DONE,
                thinkingText = "先读下配置文件",
                thinkingDurationSec = 2,
                toolName = "view_file",
                responseText = "我先看看配置。"
            ),
            CascadeStepItem(
                index = 3,
                kind = StepKind.VIEW_FILE,
                status = StepStatus.DONE,
                title = "查看文件",
                filePath = "file:///app/build.gradle"
            ),
            CascadeStepItem(
                index = 4,
                kind = StepKind.RUN_COMMAND,
                status = StepStatus.ERROR,
                title = "运行测试",
                commandLine = "./gradlew test",
                exitCode = 1
            ),
            CascadeStepItem(
                index = 5,
                kind = StepKind.PLANNER_RESPONSE,
                status = StepStatus.DONE,
                thinkingText = "已经找到根因",
                thinkingDurationSec = 3,
                toolName = "",
                responseText = "问题定位清楚，最终修复如下。"
            )
        )

        val timeline = TimelineProjector.buildDisplayItems(steps, isCascadeRunning = false)
        assertEquals(3, timeline.size)
        assertTrue(timeline[0] is TimelineItem.UserTurn)
        val group = timeline[1] as TimelineItem.EvidenceGroup
        assertEquals(4, group.steps.size)
        assertTrue(group.hasFailed)
        val reply = timeline[2] as TimelineItem.AssistantReply
        assertEquals("问题定位清楚，最终修复如下。", reply.step.responseText)
        assertTrue(reply.absorbedThinkingText.contains("先读下配置文件"))
        assertTrue(reply.absorbedThinkingText.contains("已经找到根因"))
        assertEquals(5, reply.thinkingDurationSec)
    }

    @Test
    fun `AppI18n switches live between English and Simplified Chinese and AppSettings defaults are safe`() {
        val defaults = AppSettings()
        assertEquals(AppLanguage.SYSTEM, defaults.language)
        assertTrue(defaults.defaultCollapseProcess)
        assertFalse(defaults.preferWebRtcP2p)
        assertTrue(defaults.autoRefreshOnResume)
        assertTrue(defaults.keepAliveServiceEnabled)
        assertTrue(defaults.approvalAlertsEnabled)
        assertTrue(defaults.replyAlertsEnabled)

        assertEquals(AppLanguage.EN, AppLanguage.fromCode("en"))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.fromCode("ZH-CN"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromCode("unknown"))

        val nowMs = java.time.Instant.parse("2026-12-17T01:00:00Z").toEpochMilli()
        val sampleReset = "2026-12-17T04:00:00Z"
        try {
            AppI18n.setLanguage(AppLanguage.EN)
            val enStr = AppI18n.current
            assertTrue(enStr.isEn)
            assertEquals("Resets in 3h0m (04:00)", UsageFormatters.formatResetWithClockTime(sampleReset, nowMs, java.time.ZoneOffset.UTC))
            assertEquals("5m ago", AntigravityProto.formatRelativeTime(nowMs - 300_000L, nowMs))
            assertEquals("Read-only or local test command", ApprovalRiskClassifier.classifyCommand("git status").reason)
            assertEquals("Thinking process · 4s (120 chars)", enStr.formatThinkingHeader("4s", 120))
            assertEquals("Executed 3 steps · 2 files changed · 5s", enStr.formatExecutedSummary(3, 2, "5s"))
            assertEquals("Context 40% (40K / 100K) · Compacted", enStr.formatContextBar("40%", "40K", " / 100K", true))
            assertEquals(QuotaPoolKind.GEMINI.localizedTitle, enStr.quotaGeminiPool)
            assertEquals(ModelFamilyCategory.OTHER.localizedTitle, enStr.otherModelsCategory)

            AppI18n.setLanguage(AppLanguage.ZH_CN)
            val zhStr = AppI18n.current
            assertFalse(zhStr.isEn)
            assertEquals("3h0m后重置 (04:00)", UsageFormatters.formatResetWithClockTime(sampleReset, nowMs, java.time.ZoneOffset.UTC))
            assertEquals("5分钟前", AntigravityProto.formatRelativeTime(nowMs - 300_000L, nowMs))
            assertEquals("只读检索或本地测试命令", ApprovalRiskClassifier.classifyCommand("git status").reason)
            assertEquals("思考过程 · 4s (120 字符)", zhStr.formatThinkingHeader("4s", 120))
            assertEquals("已执行 3 步 · 改动 2 个文件 · 5s", zhStr.formatExecutedSummary(3, 2, "5s"))
            assertEquals("上下文 40% (40K / 100K) · 已压缩", zhStr.formatContextBar("40%", "40K", " / 100K", true))
        } finally {
            AppI18n.setLanguage(AppLanguage.SYSTEM)
        }
    }

    @Test
    fun `timeline prepend detection and scroll anchor preserve visible item across merged prepends`() {
        val tailSteps = listOf(
            CascadeStepItem(index = 40, kind = StepKind.RUN_COMMAND, status = StepStatus.DONE, title = "Run test"),
            CascadeStepItem(index = 41, kind = StepKind.PLANNER_RESPONSE, status = StepStatus.DONE, responseText = "All good")
        )
        val initialItems = TimelineProjector.buildDisplayItems(tailSteps, isCascadeRunning = false)
        assertEquals(2, initialItems.size)
        val anchorItem = initialItems[0]
        val anchorKey = anchorItem.key
        val fallbackIdx = TimelineProjector.extractAnchorStepIndex(anchorItem)

        // Prepend earlier steps directly before existing EvidenceGroup (merges group_40_40 -> group_38_40!)
        val expandedSteps = listOf(
            CascadeStepItem(index = 37, kind = StepKind.USER_INPUT, status = StepStatus.DONE, userText = "Earlier prompt"),
            CascadeStepItem(index = 38, kind = StepKind.VIEW_FILE, status = StepStatus.DONE, filePath = "a.kt"),
            CascadeStepItem(index = 39, kind = StepKind.GREP_SEARCH, status = StepStatus.DONE)
        ) + tailSteps
        val afterPrepend = TimelineProjector.buildDisplayItems(expandedSteps, isCascadeRunning = false)

        assertTrue(TimelineProjector.isPrependUpdate(initialItems, afterPrepend))
        assertEquals(3, afterPrepend.size)
        val restoredIdx = TimelineProjector.findAnchorIndex(afterPrepend, anchorKey, fallbackIdx)
        assertEquals(1, restoredIdx)
        assertFalse(TimelineProjector.isPrependUpdate(afterPrepend, afterPrepend + listOf(
            TimelineItem.UserTurn(CascadeStepItem(index = 42, kind = StepKind.USER_INPUT, status = StepStatus.DONE, userText = "Next"))
        )))
    }

    @Test
    fun `userInput media and images decode in both Connect-JSON and binary protobuf and survive timeline projection`() {
        val samplePngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val sampleB64 = Base64.getEncoder().encodeToString(samplePngBytes)
        val thumbBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val thumbB64 = Base64.getEncoder().encodeToString(thumbBytes)

        // 1. Connect-JSON step with media[] (inline + remote uri + thumbnail) & images[]
        val jsonPayload = """
            {
              "steps": [
                {
                  "type": "CORTEX_STEP_TYPE_USER_INPUT",
                  "status": "CORTEX_STEP_STATUS_DONE",
                  "userInput": {
                    "items": [{"text": "Look at screenshot"}],
                    "clientMessageId": "cmid-json-1",
                    "media": [
                      {
                        "mimeType": "image/png",
                        "inlineData": "$sampleB64",
                        "thumbnail": "$thumbB64",
                        "description": "shot.png",
                        "uri": "file:///C:/Users/drq/.gemini/antigravity/brain/cid/.user_uploaded/uploaded_1.jpg"
                      }
                    ],
                    "images": [
                      {
                        "base64Data": "$sampleB64",
                        "mimeType": "image/png",
                        "caption": "legacy.png"
                      }
                    ]
                  }
                },
                {
                  "type": "CORTEX_STEP_TYPE_USER_INPUT",
                  "status": "CORTEX_STEP_STATUS_DONE",
                  "userInput": {
                    "media": [
                      {
                        "mimeType": "image/jpeg",
                        "uri": "file:///tmp/image_only.jpg"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val parsedJsonSteps = AntigravityProto.parseCascadeTrajectoryStepsJson(jsonPayload, "traj-1", offset = 10)
        assertEquals(2, parsedJsonSteps.size)
        val first = parsedJsonSteps[0]
        assertEquals("Look at screenshot", first.userText)
        assertEquals("cmid-json-1", first.clientMessageId)
        assertEquals(2, first.userMedia.size)
        assertEquals("image/png", first.userMedia[0].mimeType)
        assertEquals(sampleB64, first.userMedia[0].inlineBase64)
        assertEquals(thumbB64, first.userMedia[0].thumbnailBase64)
        assertEquals(thumbB64, first.userMedia[0].previewBase64)
        assertEquals(sampleB64, first.userMedia[0].fullBase64)
        assertTrue(first.userMedia[0].isImage)
        assertEquals("shot.png", first.userMedia[0].description)
        assertEquals("legacy.png", first.userMedia[1].resolvedTitle)

        // Even image-only USER_INPUT with empty text projects into TimelineItem.UserTurn
        val timeline = TimelineProjector.buildDisplayItems(parsedJsonSteps, isCascadeRunning = false)
        assertEquals(2, timeline.size)
        val imgOnlyTurn = timeline[1] as TimelineItem.UserTurn
        assertEquals("image_only.jpg", imgOnlyTurn.step.userMedia.first().resolvedTitle)
        assertEquals("file:///tmp/image_only.jpg", imgOnlyTurn.step.userMedia.first().remoteUri)

        // 2. Binary Protobuf CortexStepUserInput (step field 19 -> media 9, images 5, client_message_id 19)
        val stepBytes = WireCodec.ProtoWriter().apply {
            writeInt32(1, 14) // CORTEX_STEP_TYPE_USER_INPUT
            writeInt32(4, 3)  // DONE
            writeMessage(19) {
                writeString(2, "Proto photo")
                writeMessage(9) {
                    writeString(1, "image/jpeg")
                    writeBytes(2, samplePngBytes)
                    writeString(4, "proto_shot.jpg")
                    writeString(5, "file:///tmp/proto_shot.jpg")
                    writeBytes(6, thumbBytes)
                    writeString(9, "proto_shot.jpg")
                    writeString(25, "file:///tmp/src.jpg")
                }
                writeMessage(5) {
                    writeString(1, sampleB64)
                    writeString(2, "image/png")
                    writeString(3, "proto_legacy.png")
                }
                writeString(19, "cmid-proto-9")
            }
        }.toByteArray()
        val decodedProto = AntigravityProto.decodeStepProto(index = 7, trajectoryId = "traj-p", stepBytes = stepBytes)
        assertEquals(StepKind.USER_INPUT, decodedProto.kind)
        assertEquals("Proto photo", decodedProto.userText)
        assertEquals("cmid-proto-9", decodedProto.clientMessageId)
        assertEquals(2, decodedProto.userMedia.size)
        assertEquals(sampleB64, decodedProto.userMedia[0].inlineBase64)
        assertEquals(thumbB64, decodedProto.userMedia[0].thumbnailBase64)
        assertEquals("proto_shot.jpg", decodedProto.userMedia[0].resolvedTitle)
        assertEquals("file:///tmp/proto_shot.jpg", decodedProto.userMedia[0].remoteUri)
        assertEquals("proto_legacy.png", decodedProto.userMedia[1].resolvedTitle)
    }

    @Test
    fun `ipv4 only dns filter, requestAgentStatePageUpdate payload, and enlarged network tiers work accurately`() {
        val v4Addr = java.net.InetAddress.getByName("142.251.40.110")
        val v6Addr = java.net.InetAddress.getByName("2404:6800:4008:c07::8b")
        val filtered = BoqApiClient.Ipv4OnlyDns.filterIpv4Only(listOf(v6Addr, v4Addr))
        assertEquals(listOf(v4Addr), filtered)
        assertTrue(BoqApiClient.Ipv4OnlyDns.filterIpv4Only(listOf(v6Addr)).isEmpty())

        val pageReqJson = AntigravityProto.encodeRequestAgentStatePageUpdateJson(
            conversationId = "cid-42",
            subscriberId = "agy-sub-1",
            startIndex = 20,
            endIndexExclusive = 120
        )
        val obj = JSONObject(pageReqJson)
        assertEquals("cid-42", obj.getString("conversationId"))
        assertEquals("agy-sub-1", obj.getString("subscriberId"))
        assertEquals(20, obj.getJSONObject("stepPageBounds").getInt("startIndex"))
        assertEquals(120, obj.getJSONObject("stepPageBounds").getInt("endIndexExclusive"))
        assertEquals(0, obj.getJSONObject("generatorMetadatasPageBounds").getInt("endIndexExclusive"))
        assertEquals(0, obj.getJSONObject("executorMetadatasPageBounds").getInt("endIndexExclusive"))

        val guard = com.agyclient.app.protocol.AdaptiveNetworkGuard()
        assertEquals(80, guard.recommendedInitialWindow())
        assertEquals(100, guard.recommendedHistoryPageSize())
    }

    @Test
    fun `artifact downloader numbered rename handles extensions, dotfiles, and existing duplicates`() {
        val dl = com.agyclient.app.diag.ArtifactDownloader
        assertEquals("report (1).md", dl.buildNumberedFileName("report.md", 1))
        assertEquals("report (3).md", dl.buildNumberedFileName("report.md", 3))
        assertEquals("Makefile (1)", dl.buildNumberedFileName("Makefile", 1))
        assertEquals(".gitignore (1)", dl.buildNumberedFileName(".gitignore", 1))
        assertEquals("trail. (2)", dl.buildNumberedFileName("trail.", 2))
        assertEquals("app-release.apk", dl.buildNumberedFileName("app-release.apk", 0))

        val occupied = setOf("report.md", "report (1).md", "report (2).md")
        assertEquals("report (3).md", dl.pickUniqueFileName("report.md") { it in occupied })
        assertEquals("fresh.png", dl.pickUniqueFileName("fresh.png") { it in occupied })

        // Preview auto-load policy: <= 5MB images/text/md auto-load; videos/APKs/large files defer
        assertTrue(dl.isPreviewableFileName("shot.png"))
        assertTrue(dl.isPreviewableFileName("notes.md"))
        assertTrue(dl.isPreviewableFileName("MainViewModel.kt"))
        assertFalse(dl.isPreviewableFileName("app-release.apk"))
        assertFalse(dl.isPreviewableFileName("demo.mp4"))
        assertFalse(dl.isPreviewableFileName("archive.zip"))
        assertTrue(dl.shouldAutoLoadPreview("notes.md", 128 * 1024L))
        assertTrue(dl.shouldAutoLoadPreview("photo.jpg", dl.PREVIEW_AUTO_LOAD_MAX_BYTES))
        assertFalse(dl.shouldAutoLoadPreview("photo.jpg", dl.PREVIEW_AUTO_LOAD_MAX_BYTES + 1L))
        assertFalse(dl.shouldAutoLoadPreview("app-release.apk", 1024L))
        assertFalse(dl.shouldAutoLoadPreview("demo.mp4", 2 * 1024L * 1024L))
    }

    private fun p1363ToDer(sig: ByteArray): ByteArray {
        fun encodeInt(raw: ByteArray): ByteArray {
            var start = 0
            while (start < raw.size - 1 && raw[start] == 0.toByte()) start++
            val slice = raw.copyOfRange(start, raw.size)
            val needZero = (slice[0].toInt() and 0x80) != 0
            val out = ByteArrayOutputStream()
            out.write(0x02)
            out.write(slice.size + if (needZero) 1 else 0)
            if (needZero) out.write(0x00)
            out.write(slice)
            return out.toByteArray()
        }
        val rDer = encodeInt(sig.copyOfRange(0, 32))
        val sDer = encodeInt(sig.copyOfRange(32, 64))
        val seq = ByteArrayOutputStream()
        seq.write(0x30)
        seq.write(rDer.size + sDer.size)
        seq.write(rDer)
        seq.write(sDer)
        return seq.toByteArray()
    }
}
