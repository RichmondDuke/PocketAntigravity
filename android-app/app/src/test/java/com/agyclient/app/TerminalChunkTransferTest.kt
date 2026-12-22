package com.agyclient.app

import android.content.ContextWrapper
import com.agyclient.app.crypto.MeshKeyManager
import com.agyclient.app.data.AuthMode
import com.agyclient.app.data.AuthSession
import com.agyclient.app.diag.TerminalChunkTransfer
import com.agyclient.app.proto.AntigravityProto
import com.agyclient.app.proto.WireCodec
import com.agyclient.app.remote.AntigravityRpcClient
import com.agyclient.app.remote.BoqApiClient
import com.agyclient.app.remote.MeshWebRtcClient
import kotlinx.coroutines.CancellationException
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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.Random
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class TerminalChunkTransferTest {

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { ins ->
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun writeDeterministicFile(file: File, sizeBytes: Int, seed: Long): String {
        val rng = Random(seed)
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(128 * 1024)
        var remaining = sizeBytes
        FileOutputStream(file).use { fos ->
            while (remaining > 0) {
                val take = minOf(remaining, buf.size)
                rng.nextBytes(buf)
                fos.write(buf, 0, take)
                digest.update(buf, 0, take)
                remaining -= take
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun runProcess(vararg cmd: String, timeoutSec: Long = 60L): Pair<Int, String> {
        val pb = ProcessBuilder(*cmd)
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val output = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            throw AssertionError("Process timed out after ${timeoutSec}s: ${cmd.joinToString(" ")}")
        }
        return proc.exitValue() to output
    }

    private fun encodeProxyReply(payloadJson: String): String {
        val b64 = WireCodec.b64Encode(payloadJson.toByteArray(Charsets.UTF_8))
        return JSONArray().put(b64).toString()
    }

    private fun extractProxiedRpc(request: RecordedRequest): Pair<String, JSONObject> {
        val arr = JSONArray(request.body.readUtf8())
        val rpcPath = arr.getString(1)
        val innerB64 = arr.getString(2)
        val innerBytes = WireCodec.b64Decode(innerB64)
        val innerJson = JSONObject(String(innerBytes, Charsets.UTF_8))
        return rpcPath to innerJson
    }

    // -------------------------------------------------------------------------
    // Layer 3: Proto JSON roundtrips & manifest validation
    // -------------------------------------------------------------------------

    @Test
    fun `terminal rpc json encode and decode roundtrip matches language server schema`() {
        val createJson = AntigravityProto.encodeCreateTerminalJson(
            workspaceUri = "file:///E:/WorkSpace/AgyClient",
            conversationId = "cid-1",
            projectId = "proj-1",
            skipAdopt = true
        )
        val createObj = JSONObject(createJson)
        assertEquals("file:///E:/WorkSpace/AgyClient", createObj.getString("workspaceUri"))
        assertEquals("cid-1", createObj.getString("conversationId"))
        assertEquals("proj-1", createObj.getString("projectId"))
        assertTrue(createObj.getBoolean("skipAdopt"))

        val created = AntigravityProto.decodeCreateTerminalResponseJson(
            """{"terminal":{"terminal_id":"term-abc","pid":"4242","title":"Windows PowerShell","cwd":"E:\\WorkSpace\\AgyClient"}}"""
        )
        assertEquals("term-abc", created.terminalId)
        assertEquals(4242L, created.pid)
        assertEquals("Windows PowerShell", created.title)
        assertEquals("E:\\WorkSpace\\AgyClient", created.cwd)

        val inputBytes = "echo 测试\r\n".toByteArray(Charsets.UTF_8)
        val sendJson = AntigravityProto.encodeSendTerminalInputJson(
            terminalId = "term-abc",
            inputBytes = inputBytes,
            inputStreamId = "stream-1",
            inputOffset = 128L
        )
        val sendObj = JSONObject(sendJson)
        assertEquals("term-abc", sendObj.getString("terminalId"))
        assertEquals("stream-1", sendObj.getString("inputStreamId"))
        assertEquals(128L, sendObj.getLong("inputOffset"))
        assertArrayEquals(inputBytes, Base64.getDecoder().decode(sendObj.getString("input")))
        assertEquals(139L, AntigravityProto.decodeSendTerminalInputResponseJson("""{"acked_offset":"139"}"""))

        val closeObj = JSONObject(AntigravityProto.encodeCloseTerminalJson("term-abc", force = true))
        assertEquals("term-abc", closeObj.getString("terminalId"))
        assertTrue(closeObj.getBoolean("force"))

        val listJson = """{"terminals":[{"terminalId":"t1","title":"pwsh"},{"terminal_id":"t2","title":"cmd.exe"}]}"""
        val list = AntigravityProto.decodeListTerminalsResponseJson(listJson)
        assertEquals(2, list.size)
        assertEquals("t1", list[0].terminalId)
        assertEquals("t2", list[1].terminalId)
    }

    @Test
    fun `manifest parser validates bom, traversal, size sum, and remote error`() {
        val validSha = "a".repeat(64)
        val valid = "\uFEFF" + """{"totalSize":10,"chunkSize":4,"chunkCount":3,"sha256":"$validSha","sourceName":"a.bin","chunks":[{"name":"part_0000","size":4},{"name":"part_0001","size":4},{"name":"part_0002","size":2}]}"""
        val parsed = TerminalChunkTransfer.parseManifestJson(valid)
        assertEquals(10L, parsed.totalSize)
        assertEquals(3, parsed.chunkCount)
        assertEquals(validSha, parsed.sha256)

        assertThrows(IOException::class.java) {
            TerminalChunkTransfer.parseManifestJson("""{"totalSize":10,"chunkSize":4,"sha256":"$validSha"}""")
        }
        assertThrows(IOException::class.java) {
            TerminalChunkTransfer.parseManifestJson(
                """{"totalSize":4,"chunkSize":4,"chunkCount":1,"sha256":"$validSha","chunks":[{"name":"../secret","size":4}]}"""
            )
        }
        assertThrows(IOException::class.java) {
            TerminalChunkTransfer.parseManifestJson(
                """{"totalSize":10,"chunkSize":4,"chunkCount":1,"sha256":"$validSha","chunks":[{"name":"part_0000","size":4}]}"""
            )
        }
        val err = assertThrows(IllegalStateException::class.java) {
            TerminalChunkTransfer.parseManifestJson("""{"error":"Source file not found"}""")
        }
        assertTrue(err.message.orEmpty().contains("Source file not found"))
    }

    @Test
    fun `shell detection and path conversion handle windows chinese paths and posix`() {
        assertEquals(
            TerminalChunkTransfer.ShellKind.POWERSHELL,
            TerminalChunkTransfer.detectShellKind("Windows PowerShell", "C:\\Users\\drq", "file:///E:/a.mp4")
        )
        assertEquals(
            TerminalChunkTransfer.ShellKind.CMD,
            TerminalChunkTransfer.detectShellKind("cmd.exe", "C:\\Users\\drq", "file:///E:/a.mp4")
        )
        assertEquals(
            TerminalChunkTransfer.ShellKind.POSIX,
            TerminalChunkTransfer.detectShellKind("bash", "/home/drq", "file:///home/drq/a.mp4")
        )
        val decoded = TerminalChunkTransfer.toShellFilePath(
            "file:///E:/dir/%E6%B5%8B%E8%AF%95%20%E8%A7%86%E9%A2%91%20(1).mp4",
            TerminalChunkTransfer.ShellKind.POWERSHELL
        )
        assertEquals("E:\\dir\\测试 视频 (1).mp4", decoded)

        val plusDecoded = TerminalChunkTransfer.toShellFilePath(
            "file:///E:/dir/a+b%20c.mp4",
            TerminalChunkTransfer.ShellKind.POWERSHELL
        )
        assertEquals("E:\\dir\\a+b c.mp4", plusDecoded)
    }

    // -------------------------------------------------------------------------
    // Layer 3: Streaming merge, single-chunk retry, tamper rejection, cancel
    // -------------------------------------------------------------------------

    @Test
    fun `stream merge retries single failing chunk without refetching completed chunks and verifies sha256`() = runBlocking {
        val c0 = "AAAA".toByteArray(Charsets.UTF_8)
        val c1 = "BBBB".toByteArray(Charsets.UTF_8)
        val c2 = "CC".toByteArray(Charsets.UTF_8)
        val full = c0 + c1 + c2
        val manifest = TerminalChunkTransfer.ChunkManifest(
            totalSize = full.size.toLong(),
            chunkSize = 4,
            chunkCount = 3,
            sha256 = sha256Hex(full),
            chunks = listOf(
                TerminalChunkTransfer.ChunkEntry("part_0000", 4L),
                TerminalChunkTransfer.ChunkEntry("part_0001", 4L),
                TerminalChunkTransfer.ChunkEntry("part_0002", 2L)
            )
        )
        val calls = intArrayOf(0, 0, 0)
        val out = ByteArrayOutputStream()
        val progressSteps = mutableListOf<Pair<Long, Int>>()

        val actualSha = TerminalChunkTransfer.streamMergeChunksToOutput(
            manifest = manifest,
            out = out,
            fetchChunk = { _, idx ->
                calls[idx]++
                when (idx) {
                    0 -> c0
                    1 -> when (calls[1]) {
                        1 -> throw IOException("Simulated HTTP 500 on chunk 1")
                        2 -> byteArrayOf(0x01) // wrong size -> triggers retry
                        else -> c1
                    }
                    else -> c2
                }
            },
            onProgress = { written, _, doneChunks, _ -> progressSteps.add(written to doneChunks) },
            maxRetries = 3,
            retryDelayMs = 1L
        )

        assertArrayEquals(full, out.toByteArray())
        assertEquals(sha256Hex(full), actualSha)
        assertArrayEquals(intArrayOf(1, 3, 1), calls) // chunk 0 and 2 fetched exactly once!
        assertEquals(listOf(4L to 1, 8L to 2, 10L to 3), progressSteps)
    }

    @Test
    fun `stream merge rejects single byte sha256 tamper`() = runBlocking {
        val original = "hello-world!".toByteArray(Charsets.UTF_8)
        val tampered = original.copyOf().apply { this[5] = 'X'.code.toByte() }
        val manifest = TerminalChunkTransfer.ChunkManifest(
            totalSize = original.size.toLong(),
            chunkSize = 12,
            chunkCount = 1,
            sha256 = sha256Hex(original),
            chunks = listOf(TerminalChunkTransfer.ChunkEntry("part_0000", 12L))
        )
        var thrown: Throwable? = null
        try {
            TerminalChunkTransfer.streamMergeChunksToOutput(
                manifest = manifest,
                out = ByteArrayOutputStream(),
                fetchChunk = { _, _ -> tampered },
                maxRetries = 0,
                retryDelayMs = 0L
            )
        } catch (t: Throwable) {
            thrown = t
        }
        assertNotNull(thrown)
        assertTrue(thrown!!.message.orEmpty().contains("SHA-256 mismatch"))
    }

    @Test
    fun `stream merge propagates cancellation immediately without retry`() = runBlocking {
        val manifest = TerminalChunkTransfer.ChunkManifest(
            totalSize = 8L,
            chunkSize = 4,
            chunkCount = 2,
            sha256 = "0".repeat(64),
            chunks = listOf(
                TerminalChunkTransfer.ChunkEntry("part_0000", 4L),
                TerminalChunkTransfer.ChunkEntry("part_0001", 4L)
            )
        )
        val fetchCount = AtomicInteger(0)
        var cancelled = false
        try {
            TerminalChunkTransfer.streamMergeChunksToOutput(
                manifest = manifest,
                out = ByteArrayOutputStream(),
                fetchChunk = { _, idx ->
                    fetchCount.incrementAndGet()
                    if (idx == 1) throw CancellationException("User cancelled")
                    ByteArray(4)
                },
                maxRetries = 3,
                retryDelayMs = 1L
            )
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(2, fetchCount.get())
    }

    // -------------------------------------------------------------------------
    // Layer 3: MockWebServer end-to-end Boq ProxyCommand sequence & 403/12 fallback
    // -------------------------------------------------------------------------

    @Test
    fun `mockwebserver probe terminal succeeds end to end and cleans up`() = runBlocking {
        val server = MockWebServer()
        val seenRpcs = mutableListOf<String>()
        val streamBuf = ByteArrayOutputStream()
        var capturedProbeToken = ""
        var cleanupSeen = false
        var closeForceSeen = false
        var createSkipAdopt = false
        var sendStreamId = ""
        var offsetContiguous = true
        val serverDispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (rpcPath, inner) = extractProxiedRpc(request)
                val method = rpcPath.substringAfterLast('/')
                seenRpcs.add(method)
                return when (method) {
                    "CreateTerminal" -> {
                        createSkipAdopt = inner.optBoolean("skipAdopt", false)
                        MockResponse().setBody(
                            encodeProxyReply("""{"terminal":{"terminalId":"term-99","pid":"123","title":"Windows PowerShell","cwd":"C:\\Users\\drq\\work"}}""")
                        )
                    }
                    "SendTerminalInput" -> {
                        sendStreamId = inner.optString("inputStreamId", "")
                        val cmdBytes = Base64.getDecoder().decode(inner.getString("input"))
                        val offset = inner.optLong("inputOffset", 0L)
                        if (offset != streamBuf.size().toLong()) offsetContiguous = false
                        streamBuf.write(cmdBytes)
                        val allCmd = String(streamBuf.toByteArray(), Charsets.UTF_8)
                        if (allCmd.contains("Remove-Item -LiteralPath \$d -Recurse")) {
                            cleanupSeen = true
                        }
                        if (capturedProbeToken.isEmpty() && allCmd.contains("\r\n")) {
                            val firstLine = allCmd.substringBefore("\r\n")
                            val matches = Regex("FromBase64String\\('([A-Za-z0-9+/=]+)'\\)").findAll(firstLine).toList()
                            if (matches.size >= 2) {
                                capturedProbeToken = String(
                                    Base64.getDecoder().decode(matches[1].groupValues[1]),
                                    Charsets.UTF_8
                                )
                            }
                        }
                        MockResponse().setBody(encodeProxyReply("""{"ackedOffset":"${offset + cmdBytes.size}"}"""))
                    }
                    "StatUri" -> {
                        val size = capturedProbeToken.toByteArray(Charsets.UTF_8).size
                        MockResponse().setBody(
                            encodeProxyReply("""{"normalizedUri":"${inner.getString("uri")}","size":"$size"}""")
                        )
                    }
                    "ReadFile" -> {
                        val b64 = WireCodec.b64Encode(capturedProbeToken.toByteArray(Charsets.UTF_8))
                        MockResponse().setBody(encodeProxyReply("""{"content":"$b64"}"""))
                    }
                    "CloseTerminal" -> {
                        closeForceSeen = inner.optBoolean("force", false)
                        MockResponse().setBody(encodeProxyReply("{}"))
                    }
                    else -> MockResponse().setResponseCode(404).setBody("""[5,"unexpected $method"]""")
                }
            }
        }
        server.dispatcher = serverDispatcher
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val boqApi = BoqApiClient(
                authManager = null,
                sessionProvider = {
                    AuthSession(email = "test@example.com", mode = AuthMode.OAUTH_PKCE, accessToken = "tok-123")
                }
            ).apply {
                baseUrl = server.url("/").toString().trimEnd('/')
            }
            val fakeCtx = ContextWrapper(null)
            val mesh = MeshWebRtcClient(fakeCtx, boqApi, MeshKeyManager(null))
            val rpc = AntigravityRpcClient(boqApi, mesh)

            val res = rpc.probeTerminalChannel(
                instanceUuid = "inst-1",
                conversationId = "cid-1",
                workspaceUri = "file:///E:/WorkSpace/AgyClient",
                pollTimeoutMs = 3_000L,
                pollIntervalMs = 50L
            )
            assertTrue("Expected probe ok, got: $res", res.ok)
            assertFalse(res.gatewayBlocked)
            assertEquals(TerminalChunkTransfer.ShellKind.POWERSHELL, res.shellKind)
            assertTrue(offsetContiguous)
            assertTrue(createSkipAdopt)
            assertTrue(sendStreamId.startsWith("agy-probe-"))
            assertTrue(cleanupSeen)
            assertTrue(closeForceSeen)
            // Consecutive SendTerminalInput calls correspond to <=512B PTY slicing
            val collapsed = mutableListOf<String>()
            for (m in seenRpcs) {
                if (collapsed.lastOrNull() != m) collapsed.add(m)
            }
            assertEquals(
                listOf("CreateTerminal", "SendTerminalInput", "StatUri", "ReadFile", "SendTerminalInput", "CloseTerminal"),
                collapsed
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `mockwebserver 403 and unimplemented mark terminal gateway blocked`() = runBlocking {
        for ((httpCode, canonicalCode, msg) in listOf(
            Triple(403, 7, "PERMISSION_DENIED: terminal RPC forbidden by relay"),
            Triple(404, 12, "UNIMPLEMENTED: unknown method CreateTerminal")
        )) {
            val server = MockWebServer()
            server.enqueue(MockResponse().setResponseCode(httpCode).setBody("""[$canonicalCode,"$msg"]"""))
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            try {
                val boqApi = BoqApiClient(
                    authManager = null,
                    sessionProvider = {
                        AuthSession(email = "test@example.com", mode = AuthMode.OAUTH_PKCE, accessToken = "tok-123")
                    }
                ).apply {
                    baseUrl = server.url("/").toString().trimEnd('/')
                }
                val rpc = AntigravityRpcClient(
                    boqApi,
                    MeshWebRtcClient(ContextWrapper(null), boqApi, MeshKeyManager(null))
                )
                val res = rpc.probeTerminalChannel("inst-blocked", pollTimeoutMs = 1_000L)
                assertFalse(res.ok)
                assertTrue("Expected gatewayBlocked=true for HTTP $httpCode/$canonicalCode, got $res", res.gatewayBlocked)
                assertEquals("CreateTerminal", res.stage)
            } finally {
                server.shutdown()
            }
        }
    }

    // -------------------------------------------------------------------------
    // Layer 2: Real Windows PowerShell 5.1 & CMD chunking execution tests
    // -------------------------------------------------------------------------

    @Test
    fun `layer2 real powershell 51 chunks 24mb, 25_3mb, chinese filename, single chunk, missing file, and cleans up`() = runBlocking {
        assumeTrue("Layer 2 PowerShell test requires Windows host", isWindows())

        val root = Files.createTempDirectory("agy_layer2_ps_").toFile()
        try {
            data class Case(val label: String, val fileName: String, val sizeBytes: Int, val shell: TerminalChunkTransfer.ShellKind, val expectedChunks: Int)
            val cases = listOf(
                Case("exact_24mb", "exact24.bin", 24 * 1024 * 1024, TerminalChunkTransfer.ShellKind.POWERSHELL, 6),
                Case("odd_25_3mb", "odd25.bin", (25 * 1024 * 1024) + (307 * 1024) + 17, TerminalChunkTransfer.ShellKind.POWERSHELL, 7),
                Case("chinese_spaces_parens", "测试 视频 (1).mp4", (5 * 1024 * 1024) + 123, TerminalChunkTransfer.ShellKind.POWERSHELL, 2),
                Case("single_chunk_cmd", "single (1).bin", 1024 * 1024 + 33, TerminalChunkTransfer.ShellKind.CMD, 1)
            )

            for ((idx, c) in cases.withIndex()) {
                val srcFile = File(root, c.fileName)
                val expectedSha = writeDeterministicFile(srcFile, c.sizeBytes, seed = 1000L + idx)
                val tempDir = File(root, "tmp_chunks_$idx")
                val cmd = TerminalChunkTransfer.buildChunkCommand(
                    shellKind = c.shell,
                    sourceFilePath = srcFile.absolutePath,
                    tempDirPath = tempDir.absolutePath
                ).trimEnd('\r', '\n')

                val (code, out) = if (c.shell == TerminalChunkTransfer.ShellKind.POWERSHELL) {
                    runProcess("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", cmd)
                } else {
                    runProcess("cmd.exe", "/c", cmd)
                }
                assertEquals("${c.label} failed (code=$code): $out", 0, code)
                assertTrue("${c.label} missing AGY_CHUNK_OK marker: $out", out.contains("AGY_CHUNK_OK"))

                val manifestFile = File(tempDir, TerminalChunkTransfer.MANIFEST_FILE_NAME)
                assertTrue("${c.label} manifest.json missing", manifestFile.exists())
                val rawBytes = manifestFile.readBytes()
                // Assert UTF-8 without BOM
                assertFalse(
                    "${c.label} manifest.json must not start with UTF-8 BOM",
                    rawBytes.size >= 3 && rawBytes[0] == 0xEF.toByte() && rawBytes[1] == 0xBB.toByte() && rawBytes[2] == 0xBF.toByte()
                )
                val manifest = TerminalChunkTransfer.parseManifestJson(String(rawBytes, Charsets.UTF_8))
                assertEquals("${c.label} totalSize", c.sizeBytes.toLong(), manifest.totalSize)
                assertEquals("${c.label} chunkCount", c.expectedChunks, manifest.chunkCount)
                assertEquals("${c.label} sha256", expectedSha, manifest.sha256)
                assertEquals("${c.label} sourceName", c.fileName, manifest.sourceName)

                val reassembled = File(root, "reassembled_$idx.bin")
                val mergedSha = FileOutputStream(reassembled).use { fos ->
                    TerminalChunkTransfer.streamMergeChunksToOutput(
                        manifest = manifest,
                        out = fos,
                        fetchChunk = { chunk, _ -> File(tempDir, chunk.name).readBytes() }
                    )
                }
                assertEquals("${c.label} merged sha256", expectedSha, mergedSha)
                assertEquals("${c.label} reassembled sha256", expectedSha, sha256Hex(reassembled))
                assertEquals("${c.label} reassembled size", c.sizeBytes.toLong(), reassembled.length())

                // Run generated cleanup command and confirm directory is deleted
                val cleanup = TerminalChunkTransfer.buildCleanupCommand(c.shell, tempDir.absolutePath).trimEnd('\r', '\n')
                val (cleanCode, cleanOut) = if (c.shell == TerminalChunkTransfer.ShellKind.POWERSHELL) {
                    runProcess("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", cleanup)
                } else {
                    runProcess("cmd.exe", "/c", cleanup)
                }
                assertEquals("${c.label} cleanup exit code: $cleanOut", 0, cleanCode)
                assertFalse("${c.label} temp dir still exists after cleanup", tempDir.exists())
                srcFile.delete()
                reassembled.delete()
            }

            // Missing source file must write {"error":"..."} manifest immediately
            val missTemp = File(root, "tmp_missing")
            val missCmd = TerminalChunkTransfer.buildChunkCommand(
                shellKind = TerminalChunkTransfer.ShellKind.POWERSHELL,
                sourceFilePath = File(root, "does_not_exist_中文.mp4").absolutePath,
                tempDirPath = missTemp.absolutePath
            ).trimEnd('\r', '\n')
            val (missCode, missOut) = runProcess("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", missCmd)
            assertEquals("missing file exit code: $missOut", 0, missCode)
            assertTrue("missing file expected AGY_CHUNK_ERR: $missOut", missOut.contains("AGY_CHUNK_ERR"))
            val missManifest = File(missTemp, TerminalChunkTransfer.MANIFEST_FILE_NAME).readText(Charsets.UTF_8)
            val err = assertThrows(IllegalStateException::class.java) {
                TerminalChunkTransfer.parseManifestJson(missManifest)
            }
            assertTrue(err.message.orEmpty().contains("not found", ignoreCase = true))
        } finally {
            root.deleteRecursively()
        }
    }
}
