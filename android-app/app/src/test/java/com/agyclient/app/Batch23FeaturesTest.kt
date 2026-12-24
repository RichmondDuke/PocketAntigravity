package com.agyclient.app

import android.content.ContextWrapper
import com.agyclient.app.crypto.MeshKeyManager
import com.agyclient.app.data.AgentPermissionPresetMode
import com.agyclient.app.data.AuthMode
import com.agyclient.app.data.AuthSession
import com.agyclient.app.data.SandboxHttpHeader
import com.agyclient.app.diag.ArtifactDownloader
import com.agyclient.app.proto.AntigravityProto
import com.agyclient.app.proto.WireCodec
import com.agyclient.app.remote.AntigravityRpcClient
import com.agyclient.app.remote.BoqApiClient
import com.agyclient.app.remote.MeshWebRtcClient
import com.agyclient.app.ui.components.VoiceAttempt
import com.agyclient.app.ui.components.VoiceEnginePlanner
import com.agyclient.app.ui.components.VoiceTextJoiner
import com.agyclient.app.ui.components.formatQuotedSelection
import com.agyclient.app.voice.RemoteAudioTranscriptionClient
import com.agyclient.app.voice.RemoteAudioTranscriptionCodec
import okhttp3.OkHttpClient
import okhttp3.Protocol
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.Base64

class Batch23FeaturesTest {

    private fun encodeProxyReply(payloadJson: String): String {
        val b64 = WireCodec.b64Encode(payloadJson.toByteArray(Charsets.UTF_8))
        return JSONArray().put(b64).toString()
    }

    @Test
    fun `stream terminal output decode and ansi stripping work cleanly`() {
        val req = AntigravityProto.encodeStreamTerminalOutputJson("term-123")
        assertTrue(req.size > 5)
        val innerJson = JSONObject(String(req.copyOfRange(5, req.size), Charsets.UTF_8))
        assertEquals("term-123", innerJson.getString("terminalId"))

        val rawText = "\u001B[32mhello\u001B[0m world\r\n"
        val b64 = Base64.getEncoder().encodeToString(rawText.toByteArray(Charsets.UTF_8))
        val chunk = AntigravityProto.decodeStreamTerminalOutputJson(
            """{"output":"$b64","exitCode":0,"title":"pwsh","cwd":"C:\\work","isScrollback":true}"""
        )
        assertNotNull(chunk)
        assertEquals("hello world\n", AntigravityProto.stripAnsiEscapes(chunk!!.text))
        assertEquals(0, chunk.exitCode)
        assertEquals("pwsh", chunk.title)
        assertEquals("C:\\work", chunk.cwd)
        assertTrue(chunk.isScrollback)
    }

    @Test
    fun `fetch sandbox port json roundtrip and html detection`() {
        val reqJson = AntigravityProto.encodeFetchSandboxPortJson(
            conversationId = "cid-7",
            port = 5173,
            method = "GET",
            path = "index.html",
            headers = listOf(SandboxHttpHeader("Accept", "text/html"))
        )
        val reqObj = JSONObject(reqJson)
        assertEquals("cid-7", reqObj.getString("conversationId"))
        assertEquals(5173, reqObj.getInt("port"))
        assertEquals("/index.html", reqObj.getString("path"))
        assertTrue(reqObj.getBoolean("userInitiated"))
        assertFalse(reqObj.getBoolean("backgroundPoll"))

        val htmlBytes = "<!doctype html><html><body>ok</body></html>".toByteArray(Charsets.UTF_8)
        val respJson = JSONObject()
            .put("statusCode", 200)
            .put("headers", JSONArray().put(JSONObject().put("name", "Content-Type").put("value", "text/html; charset=utf-8")))
            .put("body", WireCodec.b64Encode(htmlBytes))
            .put("truncated", false)
            .toString()
        val parsed = AntigravityProto.decodeFetchSandboxPortJson(respJson)
        assertEquals(200, parsed.statusCode)
        assertTrue(parsed.isHtml)
        assertArrayEquals(htmlBytes, parsed.body)
        assertFalse(parsed.truncated)
    }

    @Test
    fun `permission preset encode and decode handle desktop and cloud formats`() {
        assertEquals(
            AgentPermissionPresetMode.TURBO,
            AntigravityProto.decodePermissionSettingsPresetJson("""{"globalPreset":"AGENT_PERMISSION_PRESET_TURBO"}""")
        )
        assertEquals(
            AgentPermissionPresetMode.REQUEST_REVIEW,
            AntigravityProto.decodePermissionSettingsPresetJson("""{"global":{"permissionPreset":"AGENT_PERMISSION_PRESET_REQUEST_REVIEW"}}""")
        )
        assertEquals(
            AgentPermissionPresetMode.AUTO,
            AntigravityProto.decodePermissionSettingsPresetJson("""{"preset":"6"}""")
        )
        val upd = JSONObject(AntigravityProto.encodeUpdatePermissionSettingsJson(AgentPermissionPresetMode.TURBO))
        assertEquals("AGENT_PERMISSION_PRESET_TURBO", upd.getString("preset"))
    }

    @Test
    fun `mockwebserver exercises sandbox port, permissions, and connect+proto fallback`() = runBlocking {
        val server = MockWebServer()
        val seenContentTypes = mutableListOf<String>()
        var updatedPreset = ""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val arr = JSONArray(request.body.readUtf8())
                val rpcPath = arr.getString(1)
                val method = rpcPath.substringAfterLast('/')
                val payload = WireCodec.b64Decode(arr.getString(2))
                return when (method) {
                    "FetchSandboxPort" -> {
                        val reqObj = JSONObject(String(payload, Charsets.UTF_8))
                        assertEquals(3000, reqObj.getInt("port"))
                        val bodyB64 = WireCodec.b64Encode("<html>hi</html>".toByteArray(Charsets.UTF_8))
                        MockResponse().setBody(
                            encodeProxyReply("""{"statusCode":200,"headers":[{"name":"Content-Type","value":"text/html"}],"body":"$bodyB64"}""")
                        )
                    }
                    "GetPermissionSettings" -> MockResponse().setBody(
                        encodeProxyReply("""{"globalPreset":"AGENT_PERMISSION_PRESET_AUTO"}""")
                    )
                    "UpdatePermissionSettings" -> {
                        updatedPreset = JSONObject(String(payload, Charsets.UTF_8)).getString("preset")
                        MockResponse().setBody(encodeProxyReply("{}"))
                    }
                    "StreamAgentStateUpdates" -> {
                        val hdrs = arr.optJSONArray(3)
                        var ct = ""
                        if (hdrs != null) {
                            for (i in 0 until hdrs.length()) {
                                val pair = hdrs.getJSONArray(i)
                                if (pair.getString(0).equals("content-type", true)) ct = pair.getString(1)
                            }
                        }
                        seenContentTypes.add(ct)
                        if (ct == "application/connect+proto") {
                            MockResponse().setResponseCode(415).setBody("""[3,"unsupported media type application/proto"]""")
                        } else {
                            // Return empty stream array so stream completes cleanly
                            MockResponse().setBody("[[],[0,\"OK\"]]")
                        }
                    }
                    else -> MockResponse().setResponseCode(404).setBody("""[5,"unexpected $method"]""")
                }
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val boq = BoqApiClient(
                authManager = null,
                sessionProvider = {
                    AuthSession(email = "t@example.com", mode = AuthMode.OAUTH_PKCE, accessToken = "tok")
                }
            ).apply { baseUrl = server.url("/").toString().trimEnd('/') }
            val rpc = AntigravityRpcClient(
                boq,
                MeshWebRtcClient(ContextWrapper(null), boq, MeshKeyManager(null))
            )

            val sb = rpc.fetchSandboxPort("inst-1", "cid-1", 3000, path = "/")
            assertEquals(200, sb.statusCode)
            assertTrue(sb.isHtml)

            assertEquals(AgentPermissionPresetMode.AUTO, rpc.getPermissionPreset("inst-1"))
            rpc.setPermissionPreset("inst-1", AgentPermissionPresetMode.TURBO)
            assertEquals("AGENT_PERMISSION_PRESET_TURBO", updatedPreset)

            // First call tries connect+proto -> 415 -> automatically falls back to connect+json & caches flag
            rpc.streamAgentStateUpdates("inst-1", "cid-1") {}
            assertEquals(listOf("application/connect+proto", "application/connect+json"), seenContentTypes)
            assertTrue(rpc.hostCapabilities.profile("inst-1").protoStreamUnsupported)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `voice text joiner handles cjk latin spacing and rms clamping`() {
        assertEquals("检查一下刚才的报错", VoiceTextJoiner.join("检查一下", "刚才的报错"))
        assertEquals("check error", VoiceTextJoiner.join("check", "error"))
        assertEquals("修复 WebRTC", VoiceTextJoiner.join("修复", "WebRTC"))
        assertEquals("hello 你好", VoiceTextJoiner.join("hello", "你好"))
        assertEquals("第一句", VoiceTextJoiner.join("", "  第一句  "))
        assertEquals("保留", VoiceTextJoiner.join("保留 ", ""))
        assertEquals(" 保留", VoiceTextJoiner.join(" 保留 ", ""))
        assertEquals(0.06f, VoiceTextJoiner.normalizeRmsLevel(-5f), 0.0001f)
        assertEquals(1f, VoiceTextJoiner.normalizeRmsLevel(10f), 0.0001f)
        assertEquals(0.5f, VoiceTextJoiner.normalizeRmsLevel(4f), 0.0001f)
    }

    @Test
    fun `quoted selection formatter and apk detector behave accurately`() {
        assertEquals("> line1\n> line2\n\n", formatQuotedSelection("  line1\r\nline2  "))
        assertEquals("", formatQuotedSelection("   \n  "))
        assertTrue(ArtifactDownloader.isApkFile("PocketAntigravity-arm64-release.apk"))
        assertTrue(ArtifactDownloader.isApkFile("build.bin", "application/vnd.android.package-archive"))
        assertFalse(ArtifactDownloader.isApkFile("report.pdf", "application/pdf"))
    }

    @Test
    fun `voice engine planner retries offline on network error and orders oem before google`() {
        val raw = listOf("default", "com.google.android.tts/S", "com.xiaomi.mibrain.speech/S", "on-device")
        val ordered = VoiceEnginePlanner.orderCandidateIds(raw, savedPreferredId = null)
        assertEquals(
            listOf("default", "com.xiaomi.mibrain.speech/S", "on-device", "com.google.android.tts/S"),
            ordered
        )
        val pinned = VoiceEnginePlanner.orderCandidateIds(raw, savedPreferredId = "com.google.android.tts/S")
        assertEquals("com.google.android.tts/S", pinned.first())

        val tried = LinkedHashSet<String>()
        val a0 = VoiceAttempt(candidateIndex = 0, preferOffline = false, omitLanguage = false)
        tried.add(a0.key(ordered[0]))
        val a1 = VoiceEnginePlanner.nextAttempt(
            current = a0,
            candidateIds = ordered,
            isOnDeviceCandidate = { ordered[it] == "on-device" },
            errorCode = 2, // ERROR_NETWORK
            gotReady = true,
            hasTranscript = false,
            hasExplicitLanguage = true,
            triedKeys = tried
        )
        assertEquals(VoiceAttempt(0, preferOffline = true, omitLanguage = false), a1)
        tried.add(a1!!.key(ordered[a1.candidateIndex]))

        val a2 = VoiceEnginePlanner.nextAttempt(
            current = a1,
            candidateIds = ordered,
            isOnDeviceCandidate = { ordered[it] == "on-device" },
            errorCode = 2,
            gotReady = true,
            hasTranscript = false,
            hasExplicitLanguage = true,
            triedKeys = tried
        )
        assertEquals(VoiceAttempt(1, preferOffline = false, omitLanguage = false), a2)
        assertEquals("小米语音", VoiceEnginePlanner.friendlyLabel("com.xiaomi.mibrain.speech/S", isEn = false))

        // Service permission rejection (code=9) when app holds RECORD_AUDIO must skip to next engine
        val permTried = LinkedHashSet<String>()
        val p0 = VoiceAttempt(candidateIndex = 1, preferOffline = false, omitLanguage = false) // xiaomi
        permTried.add(p0.key(ordered[1]))
        val pNext = VoiceEnginePlanner.nextAttempt(
            current = p0,
            candidateIds = ordered,
            isOnDeviceCandidate = { ordered[it] == "on-device" },
            errorCode = 9, // ERROR_INSUFFICIENT_PERMISSIONS
            gotReady = false,
            hasTranscript = false,
            hasExplicitLanguage = true,
            appHasMicPermission = true,
            triedKeys = permTried
        )
        assertEquals(VoiceAttempt(2, preferOffline = false, omitLanguage = false), pNext)

        // When app itself lacks RECORD_AUDIO, do not cycle engines
        val pNoPerm = VoiceEnginePlanner.nextAttempt(
            current = p0,
            candidateIds = ordered,
            isOnDeviceCandidate = { ordered[it] == "on-device" },
            errorCode = 9,
            gotReady = false,
            hasTranscript = false,
            hasExplicitLanguage = true,
            appHasMicPermission = false,
            triedKeys = permTried
        )
        assertEquals(null, pNoPerm)

        // Cloud official engine ranks ahead of local default when no verified engine exists yet
        val withCloud = VoiceEnginePlanner.orderCandidateIds(
            listOf("default", "com.xiaomi.mibrain.speech/.asr.AsrService", VoiceEnginePlanner.CLOUD_ENGINE_ID),
            savedPreferredId = null
        )
        assertEquals(VoiceEnginePlanner.CLOUD_ENGINE_ID, withCloud.first())
        assertEquals("官方云端", VoiceEnginePlanner.friendlyLabel(VoiceEnginePlanner.CLOUD_ENGINE_ID, isEn = false))
    }

    @Test
    fun `remote audio transcription proto codec and grpc framing roundtrip cleanly`() {
        val setup = RemoteAudioTranscriptionCodec.encodeSetupRequest(
            mimeType = RemoteAudioTranscriptionCodec.MIME_PCM_16K,
            continuous = false,
            languageCodes = listOf("zh-CN"),
            explicitLanguage = true
        )
        val setupFields = WireCodec.ProtoReader(setup).readAll()
        assertEquals(1, setupFields.size)
        assertEquals(1, setupFields[0].fieldNumber)
        val inner = WireCodec.ProtoReader(setupFields[0].bytes).readAll()
        assertEquals("audio/pcm;rate=16000", inner.first { it.fieldNumber == 1 }.asString())
        assertEquals("zh-CN", inner.first { it.fieldNumber == 4 }.asString())
        assertTrue(inner.first { it.fieldNumber == 6 }.asBool())

        val pcm = byteArrayOf(1, 2, 3, 4)
        val chunkFields = WireCodec.ProtoReader(RemoteAudioTranscriptionCodec.encodeAudioChunkRequest(pcm)).readAll()
        assertEquals(2, chunkFields.first().fieldNumber)
        assertArrayEquals(pcm, chunkFields.first().bytes)

        val endFields = WireCodec.ProtoReader(RemoteAudioTranscriptionCodec.encodeEndRequest()).readAll()
        assertEquals(3, endFields.first().fieldNumber)

        val readyMsg = WireCodec.ProtoWriter().apply { writeMessage(1) {} }.toByteArray()
        assertTrue(RemoteAudioTranscriptionCodec.decodeResponse(readyMsg) is RemoteAudioTranscriptionCodec.StreamEvent.Ready)

        val updateMsg = WireCodec.ProtoWriter().apply {
            writeMessage(2) {
                writeString(1, "你好世界")
                writeBool(2, true)
            }
        }.toByteArray()
        val upd = RemoteAudioTranscriptionCodec.decodeResponse(updateMsg) as RemoteAudioTranscriptionCodec.StreamEvent.Update
        assertEquals("你好世界", upd.text)
        assertTrue(upd.isFinal)

        val doneMsg = WireCodec.ProtoWriter().apply { writeMessage(3) {} }.toByteArray()
        assertTrue(RemoteAudioTranscriptionCodec.decodeResponse(doneMsg) is RemoteAudioTranscriptionCodec.StreamEvent.Complete)

        // Incremental gRPC 5-byte frame decoder across split chunks
        val f1 = RemoteAudioTranscriptionCodec.encodeGrpcFrame(readyMsg)
        val f2 = RemoteAudioTranscriptionCodec.encodeGrpcFrame(updateMsg)
        val combined = f1 + f2
        val decoder = RemoteAudioTranscriptionCodec.GrpcFrameDecoder()
        val firstSlice = decoder.push(combined.copyOfRange(0, 3))
        assertTrue(firstSlice.isEmpty())
        val rest = decoder.push(combined.copyOfRange(3, combined.size))
        assertEquals(2, rest.size)
        assertArrayEquals(readyMsg, rest[0])
        assertArrayEquals(updateMsg, rest[1])

        // PCM RMS mapping and LE encoding
        val quiet = ShortArray(16) { 0 }
        assertEquals(0.06f, RemoteAudioTranscriptionCodec.computePcmRmsLevel(quiet, 16), 0.0001f)
        val loud = ShortArray(16) { 12000 }
        assertTrue(RemoteAudioTranscriptionCodec.computePcmRmsLevel(loud, 16) > 0.9f)
        assertArrayEquals(byteArrayOf(0x34, 0x12), RemoteAudioTranscriptionCodec.shortsToLittleEndianBytes(shortArrayOf(0x1234), 1))
    }

    @Test
    fun `remote audio transcription client parses grpc stream and reports grpc errors`() = runBlocking {
        val server = MockWebServer()
        server.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
        val readyFrame = RemoteAudioTranscriptionCodec.encodeGrpcFrame(
            WireCodec.ProtoWriter().apply { writeMessage(1) {} }.toByteArray()
        )
        val partialFrame = RemoteAudioTranscriptionCodec.encodeGrpcFrame(
            WireCodec.ProtoWriter().apply {
                writeMessage(2) {
                    writeString(1, "测试")
                    writeBool(2, false)
                }
            }.toByteArray()
        )
        val finalFrame = RemoteAudioTranscriptionCodec.encodeGrpcFrame(
            WireCodec.ProtoWriter().apply {
                writeMessage(2) {
                    writeString(1, "测试完成")
                    writeBool(2, true)
                }
            }.toByteArray()
        )
        val completeFrame = RemoteAudioTranscriptionCodec.encodeGrpcFrame(
            WireCodec.ProtoWriter().apply { writeMessage(3) {} }.toByteArray()
        )
        var capturedPath = ""
        var capturedAuth = ""
        var capturedCt = ""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                capturedPath = request.path.orEmpty()
                capturedAuth = request.getHeader("Authorization").orEmpty()
                capturedCt = request.getHeader("Content-Type").orEmpty()
                val buf = okio.Buffer()
                buf.write(readyFrame)
                buf.write(partialFrame)
                buf.write(finalFrame)
                buf.write(completeFrame)
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("content-type", "application/grpc")
                    .setBody(buf)
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val boq = BoqApiClient(
                authManager = null,
                sessionProvider = {
                    AuthSession(email = "t@example.com", mode = AuthMode.OAUTH_PKCE, accessToken = "tok-xyz")
                }
            )
            val h2cClient = OkHttpClient.Builder().protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE)).build()
            val client = RemoteAudioTranscriptionClient(
                boqApi = boq,
                endpointOrigin = server.url("/").toString().trimEnd('/'),
                clientOverride = h2cClient
            )
            var gotReady = false
            var gotComplete = false
            val updates = mutableListOf<Pair<String, Boolean>>()
            client.runSession(
                languageCode = "zh-CN",
                onSessionHandle = { handle ->
                    handle.sendAudio(byteArrayOf(1, 2, 3, 4))
                    handle.finishAudio()
                },
                onReady = { gotReady = true },
                onTranscript = { txt, fin -> updates.add(txt to fin) },
                onComplete = { gotComplete = true }
            )
            assertEquals(RemoteAudioTranscriptionCodec.RPC_PATH, capturedPath)
            assertEquals("Bearer tok-xyz", capturedAuth)
            assertEquals("application/grpc", capturedCt)
            assertTrue(gotReady)
            assertTrue(gotComplete)
            assertEquals(listOf("测试" to false, "测试完成" to true), updates)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `grpc frame decoder rejects oversized frames and duplex body tracks framed bytes safely`() {
        val decoder = RemoteAudioTranscriptionCodec.GrpcFrameDecoder(maxFrameBytes = 1024)
        val oversizedHeader = byteArrayOf(0x00, 0x00, 0x00, 0x10, 0x00) // 4096 bytes > 1024 cap
        var threw = false
        try {
            decoder.push(oversizedHeader)
        } catch (_: java.io.IOException) {
            threw = true
        }
        assertTrue(threw)

        // Pre-ready buffer byte accounting stays >= 0 and never drifts negative when dropping old chunks
        val body = RemoteAudioTranscriptionClient.DuplexAudioRequestBody(
            setupPayload = RemoteAudioTranscriptionCodec.encodeSetupRequest(languageCodes = listOf("zh-CN")),
            queueCapacity = 2
        )
        val bigChunk = ByteArray(100_000) { 1 }
        repeat(5) { body.enqueueAudio(bigChunk) }
        assertTrue(body.currentPreReadyBytes in 1..RemoteAudioTranscriptionCodec.PRE_READY_MAX_BYTES)

        // Calling enqueueEnd even when queue is filled must still write End frame and terminate cleanly
        body.enqueueEnd()
        val out = okio.Buffer()
        body.writeTo(out)
        val written = out.readByteArray()
        val parsed = RemoteAudioTranscriptionCodec.GrpcFrameDecoder().push(written)
        assertTrue(parsed.size >= 2)
        val lastFields = WireCodec.ProtoReader(parsed.last()).readAll()
        assertEquals(3, lastFields.first().fieldNumber) // End message
    }

    @Test
    fun `remote audio transcription client refreshes token and retries once on 401`() = runBlocking {
        val server = MockWebServer()
        server.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
        var calls = 0
        val seenAuth = mutableListOf<String>()
        val completeFrame = RemoteAudioTranscriptionCodec.encodeGrpcFrame(
            WireCodec.ProtoWriter().apply { writeMessage(3) {} }.toByteArray()
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls++
                seenAuth.add(request.getHeader("Authorization").orEmpty())
                return if (calls == 1) {
                    MockResponse().setResponseCode(401).setBody("expired")
                } else {
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("content-type", "application/grpc")
                        .setBody(okio.Buffer().write(completeFrame))
                }
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val boq = BoqApiClient(
                authManager = null,
                sessionProvider = { forceRefresh ->
                    val tok = if (forceRefresh) "tok-new" else "tok-old"
                    AuthSession(email = "t@example.com", mode = AuthMode.OAUTH_PKCE, accessToken = tok)
                }
            )
            val h2cClient = OkHttpClient.Builder().protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE)).build()
            val client = RemoteAudioTranscriptionClient(
                boqApi = boq,
                endpointOrigin = server.url("/").toString().trimEnd('/'),
                clientOverride = h2cClient
            )
            var completed = false
            client.runSession(
                languageCode = "zh-CN",
                onSessionHandle = { handle -> handle.finishAudio() },
                onReady = {},
                onTranscript = { _, _ -> },
                onComplete = { completed = true }
            )
            assertEquals(listOf("Bearer tok-old", "Bearer tok-new"), seenAuth)
            assertTrue(completed)
        } finally {
            server.shutdown()
        }
    }
}
