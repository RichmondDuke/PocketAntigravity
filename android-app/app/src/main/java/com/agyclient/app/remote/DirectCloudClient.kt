package com.agyclient.app.remote

import com.agyclient.app.data.CascadeRunStatus
import com.agyclient.app.data.CascadeSummary
import com.agyclient.app.data.FilePatchDiff
import com.agyclient.app.data.PendingInteraction
import com.agyclient.app.diag.ConnectionLogStore
import com.agyclient.app.proto.AntigravityProto
import com.agyclient.app.proto.WireCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Direct 1-hop client for Google OnePlatform
 * `https://aicode.clients6.google.com/$rpc/google.gca.aicode.v1alpha.JetskiRemoteAgentProxyService/<Method>`
 * matching Antigravity's binary Protobuf + PbStream framing (`RemoteAgents`).
 * Enables instant Cloud conversation sync, streaming, approvals, diffs, and annotations
 * even when no local Desktop WebRTC/Relay tunnel is active.
 */
class DirectCloudClient(
    private val boqApi: BoqApiClient
) {
    private val unsupportedMethods = ConcurrentHashMap.newKeySet<String>()
    private val canonicalIdByBareId = ConcurrentHashMap<String, String>()

    @Volatile
    var directCloudUnavailable: Boolean = false

    companion object {
        private const val SERVICE_PREFIX = "/\$rpc/google.gca.aicode.v1alpha.JetskiRemoteAgentProxyService"

        fun isCloudCascadeId(cascadeId: String): Boolean {
            val trimmed = cascadeId.trim()
            return trimmed.startsWith("v1/") || trimmed.startsWith("cloud:")
        }
    }

    fun candidateIdsFor(cascadeId: String): List<String> {
        val trimmed = cascadeId.trim().removePrefix("cloud:")
        if (trimmed.isEmpty()) return emptyList()
        canonicalIdByBareId[trimmed]?.let { canonical ->
            return listOf(canonical, trimmed).distinct()
        }
        if (trimmed.startsWith("v1/")) return listOf(trimmed)
        return listOf(
            trimmed,
            "v1/default/jetski_remote_agents_3p/$trimmed",
            "v1/default/jetski_remote_agents_3p_devbox/$trimmed"
        )
    }

    suspend fun listConversations(pageSize: Int = 60): List<CascadeSummary> {
        val req = WireCodec.ProtoWriter().apply {
            writeInt32(2, pageSize)
        }.toByteArray()
        val resp = callUnary("ListConversations", req)
        return decodeListConversationsResponse(resp)
    }

    suspend fun startCascade(
        initialPrompt: String,
        modelEnum: String?,
        clientMessageId: String? = null
    ): String {
        val req = WireCodec.ProtoWriter().apply {
            writeString(2, initialPrompt)
            writeString(9, "outside-of-project")
            if (!clientMessageId.isNullOrBlank()) writeString(14, clientMessageId)
            val modelNum = mapModelEnumToNumber(modelEnum)
            if (modelNum != null) {
                writeMessage(6) { writeInt32(1, modelNum) }
            }
        }.toByteArray()
        val res = callUnary("StartCascade", req)
        val fields = WireCodec.ProtoReader(res).readAll()
        val cid = fields.firstOrNull { it.fieldNumber == 1 }?.asString()?.trim().orEmpty()
        require(cid.isNotBlank()) { "Cloud StartCascade returned empty conversation id" }
        canonicalIdByBareId[cid.substringAfterLast('/')] = cid
        return cid
    }

    suspend fun sendUserMessage(
        cascadeId: String,
        text: String,
        modelEnum: String?,
        clientMessageId: String?
    ) {
        val candidates = candidateIdsFor(cascadeId)
        var lastErr: Exception? = null
        for (cid in candidates) {
            val req = WireCodec.ProtoWriter().apply {
                writeString(1, cid)
                writeString(2, text)
                val modelNum = mapModelEnumToNumber(modelEnum)
                if (modelNum != null) {
                    writeMessage(7) { writeInt32(1, modelNum) }
                }
                if (!clientMessageId.isNullOrBlank()) writeString(13, clientMessageId)
            }.toByteArray()
            try {
                callUnary("SendUserCascadeMessage", req)
                canonicalIdByBareId[cascadeId.substringAfterLast('/')] = cid
                return
            } catch (e: Exception) {
                lastErr = e
                if (!isNotFoundError(e)) throw e
            }
        }
        throw lastErr ?: IOException("Cloud conversation not found")
    }

    suspend fun handleUserInteraction(
        cascadeId: String,
        interaction: PendingInteraction,
        approve: Boolean,
        scope: String = "PERMISSION_SCOPE_ONCE",
        commandOverride: String? = null,
        selectedOptionIds: List<String> = emptyList(),
        customResponse: String? = null
    ) {
        val targetCid = candidateIdsFor(cascadeId).firstOrNull() ?: cascadeId
        val targetTraj = interaction.effectiveTargetCascadeId.ifBlank { targetCid }
        val scopeNum = mapScopeToInt(scope)

        val interactionBytes = WireCodec.ProtoWriter().apply {
            writeString(1, targetTraj)
            writeInt32(2, interaction.effectiveStepIndex, writeIfZero = true)
            when (interaction) {
                is PendingInteraction.RunCommand -> {
                    val cmd = commandOverride?.takeIf { it.isNotBlank() } ?: interaction.proposedCommandLine
                    writeMessage(5) {
                        writeBool(1, approve)
                        writeString(2, interaction.proposedCommandLine)
                        writeString(3, cmd)
                    }
                }
                is PendingInteraction.FilePermission -> {
                    writeMessage(19) {
                        writeBool(1, approve)
                        writeInt32(2, scopeNum)
                        writeString(3, interaction.absolutePathUri)
                    }
                }
                is PendingInteraction.Permission -> {
                    writeMessage(21) {
                        writeBool(1, approve)
                        writeInt32(2, scopeNum)
                        if (approve && interaction.persistPattern.isNotBlank() && !interaction.blockedPersist) {
                            writeMessage(4) { writeString(1, interaction.persistPattern) }
                        }
                    }
                }
                is PendingInteraction.AskQuestion -> {
                    writeMessage(22) {
                        writeMessage(1) {
                            for (opt in selectedOptionIds) writeString(4, opt)
                            if (!customResponse.isNullOrBlank()) writeString(5, customResponse)
                        }
                    }
                }
                is PendingInteraction.Approval -> {
                    val fieldNum = when (interaction.memberKey) {
                        "deploy" -> 4
                        "openBrowserUrl" -> 6
                        "runExtensionCode" -> 7
                        "executeBrowserJavascript" -> 8
                        "captureBrowserScreenshot" -> 9
                        "clickBrowserPixel" -> 10
                        "browserAction" -> 13
                        "openBrowserSetup" -> 14
                        "confirmBrowserSetup" -> 15
                        "sendCommandInput" -> 16
                        "readUrlContent" -> 17
                        "mcp" -> 18
                        else -> 23
                    }
                    val boolVal = if (fieldNum == 4) !approve else approve
                    writeMessage(fieldNum) { writeBool(1, boolVal, writeIfFalse = true) }
                }
            }
        }.toByteArray()

        val finalReq = WireCodec.ProtoWriter().apply {
            writeString(1, targetCid)
            writeBytes(2, interactionBytes)
        }.toByteArray()
        callUnary("HandleCascadeUserInteraction", finalReq)
    }

    suspend fun cancelCascade(cascadeId: String) {
        val cid = candidateIdsFor(cascadeId).firstOrNull() ?: cascadeId
        val req = WireCodec.ProtoWriter().apply { writeString(1, cid) }.toByteArray()
        callUnary("CancelCascade", req)
    }

    suspend fun upsertConversationConfig(
        cascadeId: String,
        pinned: Boolean? = null,
        archived: Boolean? = null,
        title: String? = null
    ) {
        val cid = candidateIdsFor(cascadeId).firstOrNull() ?: cascadeId
        val paths = ArrayList<String>()
        val cfgBytes = WireCodec.ProtoWriter().apply {
            writeString(1, cid)
            if (pinned != null) {
                writeBool(2, pinned, writeIfFalse = true)
                paths.add("pinned")
            }
            if (archived != null) {
                writeBool(3, archived, writeIfFalse = true)
                paths.add("archived")
            }
            if (title != null) {
                writeString(4, title)
                paths.add("title")
            }
        }.toByteArray()
        val maskBytes = WireCodec.ProtoWriter().apply {
            for (p in paths) writeString(1, p)
        }.toByteArray()
        val req = WireCodec.ProtoWriter().apply {
            writeBytes(1, cfgBytes)
            writeBytes(2, maskBytes)
        }.toByteArray()
        callUnary("UpsertConversationConfig", req)
    }

    suspend fun deleteConversation(cascadeId: String) {
        val cid = candidateIdsFor(cascadeId).firstOrNull() ?: cascadeId
        val req = WireCodec.ProtoWriter().apply { writeString(1, cid) }.toByteArray()
        callUnary("DeleteConversation", req)
    }

    suspend fun revertCascadeToStep(
        cascadeId: String,
        stepIndex: Int,
        conversationOnly: Boolean = false
    ) {
        val cid = candidateIdsFor(cascadeId).firstOrNull() ?: cascadeId
        val req = WireCodec.ProtoWriter().apply {
            writeString(1, cid)
            writeInt32(2, stepIndex, writeIfZero = true)
            writeBool(3, conversationOnly)
        }.toByteArray()
        callUnary("RevertCascadeToStep", req)
    }

    suspend fun forkConversation(cascadeId: String, forkAtStepIndex: Int? = null): String {
        val cid = candidateIdsFor(cascadeId).firstOrNull() ?: cascadeId
        val req = WireCodec.ProtoWriter().apply {
            writeString(1, cid)
            if (forkAtStepIndex != null && forkAtStepIndex >= 0) {
                writeInt32(3, forkAtStepIndex, writeIfZero = true)
            }
        }.toByteArray()
        val res = callUnary("ForkConversation", req)
        return WireCodec.ProtoReader(res).readAll()
            .firstOrNull { it.fieldNumber == 1 }
            ?.asString()
            .orEmpty()
    }

    suspend fun getTurnDiff(cascadeId: String, stepIndex: Int? = null): List<FilePatchDiff> {
        for (cid in candidateIdsFor(cascadeId)) {
            val req = WireCodec.ProtoWriter().apply {
                writeString(1, cid)
                if (stepIndex != null && stepIndex > 0) writeInt32(2, stepIndex)
            }.toByteArray()
            try {
                val res = callUnary("GetTurnDiff", req)
                return decodeTurnDiffResponseProto(res)
            } catch (e: Exception) {
                if (!isNotFoundError(e)) throw e
            }
        }
        return emptyList()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun streamAgentStateUpdates(
        cascadeId: String,
        startIndex: Int? = null,
        onEvent: suspend (AntigravityProto.AgentStateStreamEvent) -> Unit
    ) {
        var lastErr: Exception? = null
        for (cid in candidateIdsFor(cascadeId)) {
            val reqBytes = WireCodec.ProtoWriter().apply {
                writeString(1, cid)
                if (startIndex != null && startIndex >= 0) {
                    writeMessage(3) {
                        writeInt32(1, startIndex)
                    }
                }
                writeInt32(4, 2) // PROD_UI
            }.toByteArray()

            try {
                val session = boqApi.getValidSession()
                var apiKey = boqApi.resolveRelayApiKey()
                val origin = boqApi.resolveAicodeOrigin()
                val url = "$origin$SERVICE_PREFIX/StreamAgentStateUpdates"
                val request = boqApi.buildOnePlatformPostRequest(
                    url = url,
                    bodyBytes = reqBytes,
                    contentType = "application/x-protobuf",
                    session = session,
                    apiKey = apiKey
                )

                val call = boqApi.getStreamingClient().newCall(request)
                coroutineScope {
                    val cancelWatcher = launch(Dispatchers.Unconfined, start = CoroutineStart.ATOMIC) {
                        try {
                            awaitCancellation()
                        } finally {
                            runCatching { call.cancel() }
                        }
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            call.execute().use { resp ->
                                if (!resp.isSuccessful) {
                                    val errText = decodeMaybeBase64(resp, resp.body?.bytes() ?: ByteArray(0))
                                        .toString(Charsets.UTF_8)
                                    if (resp.code == 400 && errText.contains("trusted domain", ignoreCase = true)) {
                                        directCloudUnavailable = true
                                    } else if ((resp.code == 400 || resp.code == 403) &&
                                        errText.contains("API_KEY_INVALID", ignoreCase = true)
                                    ) {
                                        apiKey = boqApi.resolveRelayApiKey(forceRefresh = true)
                                    }
                                    ConnectionLogStore.error("CLOUD", "<- StreamAgentStateUpdates HTTP ${resp.code}: ${errText.take(180)}")
                                    throw BoqApiClient.BoqRpcException(resp.code, resp.code, errText.take(240))
                                }
                                ConnectionLogStore.info("CLOUD", "<= StreamAgentStateUpdates opened HTTP ${resp.code} ($cid)")
                                val isBase64 = isBase64Response(resp)
                                val stream = resp.body?.byteStream() ?: throw IOException("Empty cloud stream")
                                val frameParser = PbStreamFrameParser()
                                val b64Acc = StringBuilder()
                                val buf = ByteArray(16384)

                                suspend fun processRaw(rawChunk: ByteArray, len: Int) {
                                    for (frame in frameParser.feed(rawChunk, len)) {
                                        when (frame) {
                                            is PbStreamFrameParser.Frame.Message -> {
                                                val decoded = AntigravityProto.decodeStreamAgentStateUpdatesResponse(frame.payload)
                                                if (decoded != null) {
                                                    canonicalIdByBareId[cascadeId.substringAfterLast('/')] = cid
                                                    onEvent(decoded)
                                                }
                                            }
                                            is PbStreamFrameParser.Frame.Status -> {
                                                if (frame.statusCode != 0) {
                                                    throw BoqApiClient.BoqRpcException(200, frame.statusCode, frame.statusMessage)
                                                }
                                            }
                                        }
                                    }
                                }

                                while (coroutineContext.isActive) {
                                    val n = stream.read(buf)
                                    if (n == -1) break
                                    if (isBase64) {
                                        for (i in 0 until n) {
                                            val ch = (buf[i].toInt() and 0xFF).toChar()
                                            if (!ch.isWhitespace()) {
                                                b64Acc.append(when (ch) { '-' -> '+'; '_' -> '/'; else -> ch })
                                            }
                                        }
                                        val usable = (b64Acc.length / 4) * 4
                                        if (usable > 0) {
                                            val block = b64Acc.substring(0, usable)
                                            b64Acc.delete(0, usable)
                                            val raw = Base64.getDecoder().decode(block)
                                            processRaw(raw, raw.size)
                                        }
                                    } else {
                                        processRaw(buf, n)
                                    }
                                }
                                if (isBase64 && b64Acc.isNotEmpty()) {
                                    val tail = WireCodec.b64Decode(b64Acc.toString())
                                    processRaw(tail, tail.size)
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        if (!isActive || call.isCanceled()) {
                            throw CancellationException("DirectCloud stream cancelled", t)
                        }
                        throw t
                    } finally {
                        cancelWatcher.cancel()
                        runCatching { call.cancel() }
                    }
                }
                return
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                lastErr = e
                ConnectionLogStore.warn("CLOUD", "StreamAgentStateUpdates ($cid) failed: ${e.message}")
                if (!isNotFoundError(e)) throw e
            }
        }
        throw lastErr ?: IOException("Cloud stream unavailable")
    }

    private suspend fun callUnary(method: String, payload: ByteArray): ByteArray {
        if (directCloudUnavailable || method in unsupportedMethods) {
            throw BoqApiClient.BoqRpcException(404, 12, "$method unavailable on OnePlatform")
        }
        var session = boqApi.getValidSession()
        var apiKey = boqApi.resolveRelayApiKey()
        val origin = boqApi.resolveAicodeOrigin()
        val url = "$origin$SERVICE_PREFIX/$method"
        val t0 = System.currentTimeMillis()
        ConnectionLogStore.info("CLOUD", "-> $method")

        suspend fun execOnce(): Pair<Int, ByteArray> = suspendCancellableCoroutine { cont ->
            val req = boqApi.buildOnePlatformPostRequest(
                url = url,
                bodyBytes = payload,
                contentType = "application/x-protobuf",
                session = session,
                apiKey = apiKey
            )
            val call = boqApi.getUnaryClient().newCall(req)
            cont.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        try {
                            val raw = resp.body?.bytes() ?: ByteArray(0)
                            val decoded = decodeMaybeBase64(resp, raw)
                            if (cont.isActive) cont.resume(resp.code to decoded)
                        } catch (t: Throwable) {
                            if (cont.isActive) cont.resumeWithException(t)
                        }
                    }
                }
            })
        }

        var (code, bytes) = execOnce()
        if ((code == 400 || code == 403) &&
            String(bytes, Charsets.UTF_8).contains("API_KEY_INVALID", ignoreCase = true)
        ) {
            apiKey = boqApi.resolveRelayApiKey(forceRefresh = true)
            val retried = execOnce()
            code = retried.first
            bytes = retried.second
        }
        if (code == 401 && session.mode.name != "SAPISID_COOKIE") {
            session = boqApi.getValidSession(forceRefresh = true)
            val retried = execOnce()
            code = retried.first
            bytes = retried.second
        }
        val elapsed = System.currentTimeMillis() - t0
        if (code in 200..299) {
            ConnectionLogStore.info("CLOUD", "<- $method HTTP $code ${elapsed}ms bytes=${bytes.size}")
            return bytes
        }
        val text = String(bytes, Charsets.UTF_8).take(300)
        ConnectionLogStore.error("CLOUD", "<- $method failed HTTP $code ${elapsed}ms: ${text.take(160)}")
        if (code == 400 && text.contains("trusted domain", ignoreCase = true)) {
            directCloudUnavailable = true
        } else if (code == 501 || (code == 404 && !text.contains("not_found", true))) {
            unsupportedMethods.add(method)
        }
        throw BoqApiClient.BoqRpcException(code, code, text.ifBlank { "HTTP $code" })
    }

    private fun isBase64Response(resp: Response): Boolean {
        return resp.headers("x-goog-safety-encoding")
            .plus(resp.headers("content-transfer-encoding"))
            .plus(resp.headers("x-content-transfer-encoding"))
            .any { it.contains("base64", ignoreCase = true) }
    }

    private fun decodeMaybeBase64(resp: Response, raw: ByteArray): ByteArray {
        if (!isBase64Response(resp) || raw.isEmpty()) return raw
        val txt = String(raw, Charsets.UTF_8)
        return runCatching { WireCodec.b64Decode(txt) }.getOrDefault(raw)
    }

    private fun isNotFoundError(e: Exception): Boolean {
        val m = e.message?.lowercase().orEmpty()
        return m.contains("404") || m.contains("not_found") || m.contains("not found") || m.contains("400")
    }

    private fun decodeListConversationsResponse(data: ByteArray): List<CascadeSummary> {
        val out = ArrayList<CascadeSummary>()
        val now = System.currentTimeMillis()
        for (f in WireCodec.ProtoReader(data).readAll()) {
            if (f.fieldNumber == 1 && f.wireType == WireCodec.WIRE_BYTES) {
                decodeCloudSummaryEntry(f.bytes, now)?.let {
                    canonicalIdByBareId[it.cascadeId.substringAfterLast('/')] = it.cascadeId
                    out.add(it)
                }
            }
        }
        return out
    }

    private fun decodeCloudSummaryEntry(bytes: ByteArray, nowMs: Long): CascadeSummary? {
        val fields = WireCodec.ProtoReader(bytes).readAll()
        var summaryText = ""
        var stepCount = 0
        var lastModifiedMs = 0L
        var createdMs = 0L
        var trajectoryId = ""
        var runStatusCode = 0
        var waitingCount = 0
        var workspaceUri = ""
        var branchName = ""
        var annotTitle = ""
        var archived = false
        var pinned = false
        var killed = false

        for (f in fields) {
            when (f.fieldNumber) {
                1 -> summaryText = f.asString().trim()
                2 -> stepCount = f.asInt()
                3 -> lastModifiedMs = readTimestampMs(f.bytes)
                4 -> trajectoryId = f.asString().trim()
                5 -> runStatusCode = f.asInt()
                7 -> createdMs = readTimestampMs(f.bytes)
                8 -> if (f.bytes.isNotEmpty()) waitingCount++
                9 -> {
                    val ws = WireCodec.ProtoReader(f.bytes).readAll()
                    val folder = ws.firstOrNull { it.fieldNumber == 1 }?.asString().orEmpty()
                    val git = ws.firstOrNull { it.fieldNumber == 2 }?.asString().orEmpty()
                    if (workspaceUri.isBlank()) workspaceUri = folder.ifBlank { git }
                    if (branchName.isBlank()) branchName = ws.firstOrNull { it.fieldNumber == 4 }?.asString().orEmpty()
                }
                15 -> { // annotations
                    for (af in WireCodec.ProtoReader(f.bytes).readAll()) {
                        when (af.fieldNumber) {
                            1 -> annotTitle = af.asString().trim()
                            4 -> archived = af.asBool()
                            12 -> pinned = af.asBool()
                        }
                    }
                }
                23 -> killed = f.asBool()
            }
        }
        if (trajectoryId.isBlank() || (killed && runStatusCode == 0)) return null
        val updatedAtMs = maxOf(lastModifiedMs, createdMs)
        val title = annotTitle.ifBlank { summaryText }.ifBlank { "Cloud ${trajectoryId.substringAfterLast('/').take(8)}" }
        val status = when {
            runStatusCode in 1..4 -> CascadeRunStatus.fromInt(runStatusCode)
            stepCount > 0 -> CascadeRunStatus.IDLE
            else -> CascadeRunStatus.UNSPECIFIED
        }
        return CascadeSummary(
            cascadeId = trajectoryId,
            trajectoryId = trajectoryId,
            title = title,
            status = status,
            stepCount = stepCount,
            workspaces = listOfNotNull(workspaceUri.removePrefix("file:///").takeIf { it.isNotBlank() }),
            waitingStepCount = waitingCount,
            updatedAtMs = updatedAtMs,
            pinned = pinned,
            archived = archived,
            branchName = branchName,
            relativeTimeLabel = AntigravityProto.formatRelativeTime(updatedAtMs, nowMs),
            isCloud = true
        )
    }

    private fun decodeTurnDiffResponseProto(data: ByteArray): List<FilePatchDiff> {
        val out = ArrayList<FilePatchDiff>()
        for (f in WireCodec.ProtoReader(data).readAll()) {
            if (f.fieldNumber == 1 && f.wireType == WireCodec.WIRE_BYTES) {
                val entry = WireCodec.ProtoReader(f.bytes).readAll()
                val key = entry.firstOrNull { it.fieldNumber == 1 }?.asString().orEmpty()
                val valBytes = entry.firstOrNull { it.fieldNumber == 2 }?.bytes ?: continue
                if (key.isBlank()) continue
                var add = 0
                var del = 0
                var orig = ""
                var mod = ""
                var isArt = false
                for (vf in WireCodec.ProtoReader(valBytes).readAll()) {
                    when (vf.fieldNumber) {
                        1 -> add = vf.asInt()
                        2 -> del = vf.asInt()
                        3 -> orig = vf.asString()
                        4 -> mod = vf.asString()
                        5 -> isArt = vf.asBool()
                    }
                }
                if (isArt) continue
                out.add(AntigravityProto.buildFilePatchDiffFromContents(key, orig, mod, add, del))
            }
        }
        return out
    }

    private fun readTimestampMs(bytes: ByteArray): Long {
        val f = WireCodec.ProtoReader(bytes).readAll()
        val sec = f.firstOrNull { it.fieldNumber == 1 }?.varint ?: return 0L
        val nanos = f.firstOrNull { it.fieldNumber == 2 }?.varint ?: 0L
        return if (sec > 946_684_800L) sec * 1000L + nanos / 1_000_000L else 0L
    }

    private fun mapScopeToInt(scope: String): Int {
        val u = scope.uppercase()
        return when {
            u.contains("CONVERSATION") || u.contains("TURN") -> 2
            u.contains("WORKSPACE") -> 3
            u.contains("GLOBAL") || u.contains("ALWAYS") -> 4
            u.contains("PROJECT") -> 5
            u.contains("ONCE") -> 1
            else -> 1
        }
    }

    private fun mapModelEnumToNumber(modelEnum: String?): Int? {
        val u = modelEnum?.trim()?.uppercase() ?: return null
        return when {
            u.contains("M37") -> 37
            u.contains("M36") -> 36
            u.contains("M35") -> 35
            u.contains("M34") -> 34
            u.contains("M26") -> 26
            u.contains("M18") -> 18
            else -> u.substringAfterLast("_M", "").toIntOrNull()
        }
    }

    /** Exact OnePlatform `PbStreamFrameParser` (tag #1 message, tag #2 status, tag #15 padding). */
    class PbStreamFrameParser {
        sealed class Frame {
            data class Message(val payload: ByteArray) : Frame()
            data class Status(val statusCode: Int, val statusMessage: String) : Frame()
        }

        private var state = 0
        private var currentTag = 0
        private var currentLength = 0
        private var lengthBytesRead = 0
        private var msgBuf = ByteArray(0)
        private var msgRead = 0

        fun feed(chunk: ByteArray, length: Int = chunk.size): List<Frame> {
            if (length <= 0 || state == 3) return emptyList()
            val out = ArrayList<Frame>()
            var i = 0
            while (i < length) {
                val b = chunk[i].toInt() and 0xFF
                when (state) {
                    0 -> {
                        if ((b and 0x80) != 0 || (b and 0x07) != 2) {
                            state = 3
                            return out
                        }
                        val fn = b ushr 3
                        if (fn != 1 && fn != 2 && fn != 15) {
                            state = 3
                            return out
                        }
                        currentTag = fn
                        currentLength = 0
                        lengthBytesRead = 0
                        state = 1
                    }
                    1 -> {
                        lengthBytesRead++
                        currentLength = currentLength or ((b and 0x7F) shl ((lengthBytesRead - 1) * 7))
                        if ((b and 0x80) == 0) {
                            if (currentLength < 0 || currentLength > 64 * 1024 * 1024) {
                                state = 3
                                return out
                            }
                            if (currentLength == 0) {
                                emitCurrent(out)
                                state = 0
                            } else {
                                msgBuf = ByteArray(currentLength)
                                msgRead = 0
                                state = 2
                            }
                        }
                    }
                    2 -> {
                        val copyLen = minOf(currentLength - msgRead, length - i)
                        System.arraycopy(chunk, i, msgBuf, msgRead, copyLen)
                        msgRead += copyLen
                        i += copyLen - 1
                        if (msgRead == currentLength) {
                            emitCurrent(out)
                            state = 0
                        }
                    }
                    else -> return out
                }
                i++
            }
            return out
        }

        private fun emitCurrent(out: MutableList<Frame>) {
            when (currentTag) {
                1 -> out.add(Frame.Message(msgBuf))
                2 -> {
                    val sf = WireCodec.ProtoReader(msgBuf).readAll()
                    val code = sf.firstOrNull { it.fieldNumber == 1 }?.asInt() ?: 0
                    val msg = sf.firstOrNull { it.fieldNumber == 2 }?.asString().orEmpty()
                    out.add(Frame.Status(code, msg))
                }
            }
            msgBuf = ByteArray(0)
            msgRead = 0
            currentLength = 0
        }
    }
}
