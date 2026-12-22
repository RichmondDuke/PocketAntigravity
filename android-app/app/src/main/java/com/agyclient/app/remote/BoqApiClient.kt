package com.agyclient.app.remote

import com.agyclient.app.auth.GoogleAuthManager
import com.agyclient.app.data.AuthMode
import com.agyclient.app.data.AuthSession
import com.agyclient.app.data.RemoteInstance
import com.agyclient.app.diag.ConnectionLogStore
import com.agyclient.app.proto.BoqJspbCodec
import com.agyclient.app.proto.WireCodec
import com.agyclient.app.protocol.RelayApiKeyExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CoderResult
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Direct HTTP/2 client for Google's `$rpc/devtools_jetski_boq_api_proto.ApiService/<Method>`
 * on `https://antigravity.google.com` (and `cloudcode-pa.googleapis.com` fallback).
 */
class BoqApiClient(
    private val authManager: GoogleAuthManager?,
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        })
        .dns(Ipv4OnlyDns)
        .connectTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build(),
    private val sessionProvider: (suspend (Boolean) -> AuthSession)? = null
) {
    private val diagClient: OkHttpClient = baseClient.newBuilder()
        .eventListenerFactory(DiagnosticEventListenerFactory)
        .build()
    private val unaryClient: OkHttpClient = diagClient
    private val downloadClient: OkHttpClient = diagClient.newBuilder()
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val streamClient: OkHttpClient = diagClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val apiKeyCache = ConcurrentHashMap<String, String>()
    private val apiKeyMutex = Mutex()

    @Volatile
    var baseUrl: String = DEFAULT_BASE_URL

    fun getUnaryClient(): OkHttpClient = unaryClient

    fun getStreamingClient(): OkHttpClient = streamClient

    fun evictIdleConnections() {
        runCatching { unaryClient.connectionPool.evictAll() }
        runCatching { streamClient.connectionPool.evictAll() }
    }

    /**
     * Direct OnePlatform call to `cloudcode-pa.googleapis.com/v1internal:<method>`
     * using OAuth Bearer credentials (used for `loadCodeAssist`, `retrieveUserQuotaSummary`,
     * `retrieveUserQuota`, and `fetchAvailableModels` when desktop peer omits quota buckets).
     */
    suspend fun postDirectCloudCodeJson(method: String, jsonBody: String = "{}"): String {
        var session = getValidSession()
        if (session.mode == AuthMode.SAPISID_COOKIE || session.mode == AuthMode.NONE || session.accessToken.isBlank()) {
            throw BoqRpcException(401, 16, "CloudCode v1internal requires OAuth Bearer token")
        }
        val url = "$ALT_BASE_URL/v1internal:$method"
        val bodyBytes = jsonBody.toByteArray(Charsets.UTF_8)
        val t0 = System.currentTimeMillis()

        suspend fun doPost(s: AuthSession): HttpResult {
            val req = Request.Builder()
                .url(url)
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer ${s.accessToken}")
                .header("User-Agent", "Antigravity/2.0 (Android)")
                .post(bodyBytes.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            return suspendCancellableCoroutine { cont ->
                val call = unaryClient.newCall(req)
                cont.invokeOnCancellation { runCatching { call.cancel() } }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                    override fun onResponse(call: Call, response: Response) {
                        response.use { resp ->
                            try {
                                val text = resp.body?.string().orEmpty()
                                if (cont.isActive) cont.resume(HttpResult(resp.code, text))
                            } catch (t: Throwable) {
                                if (cont.isActive) cont.resumeWithException(t)
                            }
                        }
                    }
                })
            }
        }

        var res = doPost(session)
        if (res.code == 401) {
            session = getValidSession(forceRefresh = true)
            res = doPost(session)
        }
        val elapsed = System.currentTimeMillis() - t0
        if (res.code in 200..299) {
            ConnectionLogStore.info("QUOTA", "<- CloudCode v1internal:$method HTTP ${res.code} ${elapsed}ms bytes=${res.body.length}")
            return res.body
        }
        val rpcErr = BoqJspbCodec.decodeRpcStatusError(res.body)
        val ex = BoqRpcException(
            httpStatus = res.code,
            canonicalCode = rpcErr?.code ?: res.code,
            message = rpcErr?.message ?: res.body.take(240).ifBlank { "HTTP ${res.code}" },
            reason = rpcErr?.reason.orEmpty()
        )
        ConnectionLogStore.warn("QUOTA", "<- CloudCode v1internal:$method failed HTTP ${res.code} ${elapsed}ms: ${ex.message}")
        throw ex
    }

    suspend fun getValidSession(forceRefresh: Boolean = false): AuthSession =
        sessionProvider?.invoke(forceRefresh)
            ?: checkNotNull(authManager) { "GoogleAuthManager not configured" }.ensureValidSession(forceRefresh)

    fun resolveAicodeOrigin(): String {
        val lower = baseUrl.lowercase()
        return when {
            lower.contains("staging") -> "https://staging-aicode-googleapis.sandbox.google.com"
            lower.contains("autopush") -> "https://autopush-aicode-googleapis.sandbox.google.com"
            lower.contains("127.0.0.1") || lower.contains("localhost") -> baseUrl.trimEnd('/')
            else -> AICODE_PROD_ORIGIN
        }
    }

    suspend fun resolveRelayApiKey(forceRefresh: Boolean = false): String {
        val origin = baseUrl.trimEnd('/').ifBlank { DEFAULT_BASE_URL }
        if (!forceRefresh) {
            return apiKeyCache[origin] ?: BOQ_API_KEY
        }
        return apiKeyMutex.withLock {
            val startMs = System.currentTimeMillis()
            val discovered = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder()
                        .url(origin)
                        .header("User-Agent", MOBILE_USER_AGENT)
                        .get()
                        .build()
                    val shortClient = unaryClient.newBuilder()
                        .callTimeout(6, TimeUnit.SECONDS)
                        .build()
                    shortClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            RelayApiKeyExtractor.extractBestApiKey(resp.body?.string().orEmpty())
                        } else null
                    }
                }.getOrNull()
            }
            val chosen = discovered?.takeIf { RelayApiKeyExtractor.isPlausibleGoogleApiKey(it) } ?: BOQ_API_KEY
            apiKeyCache[origin] = chosen
            ConnectionLogStore.info(
                "BOQ",
                "resolveRelayApiKey(force=true) ${System.currentTimeMillis() - startMs}ms discovered=${discovered != null}"
            )
            chosen
        }
    }

    fun buildOnePlatformPostRequest(
        url: String,
        bodyBytes: ByteArray,
        contentType: String,
        session: AuthSession,
        apiKey: String
    ): Request {
        val mediaType = contentType.toMediaType()
        val origin = baseUrl.trimEnd('/').ifBlank { DEFAULT_BASE_URL }
        val builder = Request.Builder()
            .url(url)
            .header("Content-Type", contentType)
            .header("Accept", "*/*")
            .header("User-Agent", MOBILE_USER_AGENT)
            .header("X-User-Agent", "grpc-web-javascript/0.1")
            .header("X-Goog-Api-Key", apiKey)
            .header("Origin", origin)
            .header("Referer", "$origin/")
            .post(bodyBytes.toRequestBody(mediaType))

        when (session.mode) {
            AuthMode.SAPISID_COOKIE -> {
                val cookieOrigin = session.originUrl.ifBlank { origin }
                val auth = GoogleAuthManager.computeSapisidHash(session.sapisid, cookieOrigin)
                builder.header("Authorization", auth)
                builder.header("X-Goog-AuthUser", session.sessionIndex.ifBlank { "0" })
                builder.header("X-Goog-Encode-Response-If-Executable", "base64")
                if (session.cookieHeader.isNotBlank()) {
                    builder.header("Cookie", session.cookieHeader)
                }
            }
            AuthMode.GMS_DIRECT, AuthMode.OAUTH_PKCE, AuthMode.BEARER_MANUAL -> {
                builder.header("Authorization", "Bearer ${session.accessToken}")
            }
            AuthMode.NONE -> Unit
        }
        return builder.build()
    }

    class BoqRpcException(
        val httpStatus: Int,
        val canonicalCode: Int,
        override val message: String,
        val reason: String = ""
    ) : IOException("BoqRpc($httpStatus/$canonicalCode): $message")

    suspend fun listInstances(): List<RemoteInstance> {
        val raw = executeUnary(
            methodName = "ListInstances",
            jspbBody = BoqJspbCodec.encodeListInstancesRequest()
        )
        return BoqJspbCodec.decodeListInstancesResponse(raw)
    }

    suspend fun proxyCommand(
        instanceUuid: String,
        rpcPath: String,
        payload: ByteArray,
        extraHeaders: Map<String, String> = emptyMap()
    ): BoqJspbCodec.ProxyResponseData {
        val headers = LinkedHashMap<String, String>(extraHeaders).apply {
            putIfAbsent("x-jetski-remote-control-surface", "iframe")
            putIfAbsent("connect-protocol-version", "1")
            putIfAbsent("accept-encoding", "gzip")
        }
        val raw = executeUnary(
            methodName = "ProxyCommand",
            jspbBody = BoqJspbCodec.encodeProxyCommandRequest(instanceUuid, rpcPath, payload, headers),
            uniqueSuffix = rpcPath.substringAfterLast('/')
        )
        return BoqJspbCodec.decodeProxyCommandResponse(raw)
    }

    suspend fun proxyCommandWithProgress(
        instanceUuid: String,
        rpcPath: String,
        payload: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
        onProgress: (bytesRead: Long, contentLength: Long) -> Unit
    ): BoqJspbCodec.ProxyResponseData {
        val headers = LinkedHashMap<String, String>(extraHeaders).apply {
            putIfAbsent("x-jetski-remote-control-surface", "iframe")
            putIfAbsent("connect-protocol-version", "1")
            putIfAbsent("accept-encoding", "gzip")
        }
        val raw = executeUnary(
            methodName = "ProxyCommand",
            jspbBody = BoqJspbCodec.encodeProxyCommandRequest(instanceUuid, rpcPath, payload, headers),
            uniqueSuffix = rpcPath.substringAfterLast('/'),
            clientOverride = downloadClient,
            onBodyProgress = onProgress
        )
        return BoqJspbCodec.decodeProxyCommandResponse(raw)
    }

    suspend fun initiateMeshSession(
        targetInstanceId: String,
        clientInstanceId: String,
        publicKeyPem: String
    ): BoqJspbCodec.MeshSessionData {
        val raw = executeUnary(
            methodName = "InitiateMeshSession",
            jspbBody = BoqJspbCodec.encodeInitiateMeshSessionRequest(
                targetInstanceId, clientInstanceId, publicKeyPem
            )
        )
        return BoqJspbCodec.decodeInitiateMeshSessionResponse(raw)
    }

    suspend fun sendSignalingMessage(
        sessionId: String,
        recipientId: String,
        payloadJson: String,
        messageId: String,
        payloadType: String
    ) {
        executeUnary(
            methodName = "SendSignalingMessage",
            jspbBody = BoqJspbCodec.encodeSendSignalingMessageRequest(
                sessionId = sessionId,
                payloadJson = payloadJson,
                messageId = messageId,
                recipientId = recipientId,
                payloadType = payloadType
            )
        )
    }

    suspend fun pollSignalingMessages(
        sessionId: String,
        minCreateSeconds: Long? = null,
        minCreateNanos: Int? = null
    ): List<BoqJspbCodec.SignalingMessageData> {
        val raw = executeUnary(
            methodName = "PollSignalingMessages",
            jspbBody = BoqJspbCodec.encodePollSignalingMessagesRequest(
                sessionId = sessionId,
                minCreateSeconds = minCreateSeconds,
                minCreateNanos = minCreateNanos
            )
        )
        return BoqJspbCodec.decodePollSignalingMessagesResponse(raw)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun streamProxyCommand(
        instanceUuid: String,
        rpcPath: String,
        payload: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
        onChunk: suspend (BoqJspbCodec.ProxyResponseData) -> Unit
    ) {
        val session = getValidSession()
        val headers = LinkedHashMap<String, String>(extraHeaders).apply {
            putIfAbsent("x-jetski-remote-control-surface", "iframe")
            putIfAbsent("connect-protocol-version", "1")
            putIfAbsent("connect-accept-encoding", "gzip")
        }
        val jspbBody = BoqJspbCodec.encodeProxyCommandRequest(instanceUuid, rpcPath, payload, headers)
        val suffix = rpcPath.substringAfterLast('/')
        val url = buildRpcUrl("StreamProxyCommand", suffix)
        val t0 = System.currentTimeMillis()
        ConnectionLogStore.info("BOQ", "-> StreamProxyCommand/$suffix (mode=${session.mode.name})")

        val request = buildBoqPostRequest(url, jspbBody, session)
        val call = streamClient.newCall(request)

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
                    val response = call.execute()
                    response.use { resp ->
                        if (!resp.isSuccessful) {
                            val errBody = resp.body?.string().orEmpty()
                            val rpcErr = BoqJspbCodec.decodeRpcStatusError(errBody)
                            val ex = BoqRpcException(
                                httpStatus = resp.code,
                                canonicalCode = rpcErr?.code ?: resp.code,
                                message = rpcErr?.message ?: errBody.ifBlank { "HTTP ${resp.code}" },
                                reason = rpcErr?.reason.orEmpty()
                            )
                            ConnectionLogStore.error(
                                "BOQ",
                                "<- StreamProxyCommand/$suffix HTTP ${resp.code} ${System.currentTimeMillis() - t0}ms",
                                ex
                            )
                            throw ex
                        }
                        ConnectionLogStore.info(
                            "BOQ",
                            "<= StreamProxyCommand/$suffix opened HTTP ${resp.code} (${resp.protocol}) in ${System.currentTimeMillis() - t0}ms"
                        )
                        val isBase64Outer = resp.headers("x-goog-safety-encoding")
                            .plus(resp.headers("content-transfer-encoding"))
                            .any { it.contains("base64", ignoreCase = true) }

                        val stream = resp.body?.byteStream() ?: throw IOException("Empty stream body")
                        val parser = BoqJspbCodec.BoqStreamParser()
                        val utf8Decoder = IncrementalUtf8Decoder()
                        val b64Accumulator = StringBuilder()

                        suspend fun processText(text: String) {
                            if (text.isEmpty()) return
                            val events = parser.feed(text)
                            for (ev in events) {
                                when (ev) {
                                    is BoqJspbCodec.BoqStreamParser.Event.Message -> {
                                        val data = ev.response
                                        val unpacked = WireCodec.decompressGzipIfNeeded(data.payload)
                                        val normalized = if (unpacked === data.payload) data else data.copy(payload = unpacked)
                                        if (normalized.payload.isNotEmpty() || normalized.headers.isNotEmpty()) {
                                            onChunk(normalized)
                                        }
                                    }
                                    is BoqJspbCodec.BoqStreamParser.Event.Status -> {
                                        if (ev.error.code != 0) {
                                            throw BoqRpcException(
                                                httpStatus = 200,
                                                canonicalCode = ev.error.code,
                                                message = ev.error.message,
                                                reason = ev.error.reason
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (isBase64Outer) {
                            val buf = ByteArray(16384)
                            while (coroutineContext.isActive) {
                                val read = stream.read(buf)
                                if (read == -1) break
                                for (i in 0 until read) {
                                    val ch = (buf[i].toInt() and 0xFF).toChar()
                                    if (!ch.isWhitespace()) {
                                        val mapped = when (ch) {
                                            '-' -> '+'
                                            '_' -> '/'
                                            else -> ch
                                        }
                                        b64Accumulator.append(mapped)
                                    }
                                }
                                val usableLen = (b64Accumulator.length / 4) * 4
                                if (usableLen > 0) {
                                    val block = b64Accumulator.substring(0, usableLen)
                                    b64Accumulator.delete(0, usableLen)
                                    val decodedBytes = Base64.getDecoder().decode(block)
                                    processText(utf8Decoder.feed(decodedBytes, endOfInput = false))
                                }
                            }
                            if (b64Accumulator.isNotEmpty()) {
                                val tail = WireCodec.b64Decode(b64Accumulator.toString())
                                processText(utf8Decoder.feed(tail, endOfInput = true))
                            } else {
                                val rem = utf8Decoder.feed(ByteArray(0), endOfInput = true)
                                if (rem.isNotEmpty()) processText(rem)
                            }
                        } else {
                            val reader = InputStreamReader(stream, Charsets.UTF_8)
                            val charBuf = CharArray(16384)
                            while (coroutineContext.isActive) {
                                val read = reader.read(charBuf)
                                if (read == -1) break
                                if (read > 0) {
                                    processText(String(charBuf, 0, read))
                                }
                            }
                        }
                    }
                }
            } catch (c: CancellationException) {
                ConnectionLogStore.info("BOQ", "StreamProxyCommand/$suffix cancelled after ${System.currentTimeMillis() - t0}ms")
                throw c
            } catch (t: Throwable) {
                if (!isActive || call.isCanceled()) {
                    val elapsed = System.currentTimeMillis() - t0
                    ConnectionLogStore.info("BOQ", "StreamProxyCommand/$suffix closed after ${elapsed}ms")
                    throw CancellationException("StreamProxyCommand/$suffix cancelled after ${elapsed}ms", t)
                } else {
                    ConnectionLogStore.error("BOQ", "StreamProxyCommand/$suffix error after ${System.currentTimeMillis() - t0}ms", t)
                    throw t
                }
            } finally {
                cancelWatcher.cancel()
                runCatching { call.cancel() }
            }
        }
    }

    private class IncrementalUtf8Decoder {
        private val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        private val pending = ByteArrayOutputStream()

        fun feed(bytes: ByteArray, endOfInput: Boolean): String {
            if (bytes.isNotEmpty()) pending.write(bytes)
            val data = pending.toByteArray()
            if (data.isEmpty()) return ""
            val inBuf = ByteBuffer.wrap(data)
            val outBuf = CharBuffer.allocate(data.size * 2 + 16)
            val res: CoderResult = decoder.decode(inBuf, outBuf, endOfInput)
            if (endOfInput) {
                decoder.flush(outBuf)
                pending.reset()
                decoder.reset()
            } else {
                val rem = inBuf.remaining()
                pending.reset()
                if (rem > 0) {
                    val tail = ByteArray(rem)
                    inBuf.get(tail)
                    pending.write(tail)
                }
            }
            if (res.isError) decoder.reset()
            outBuf.flip()
            return outBuf.toString()
        }
    }

    private suspend fun executeUnary(
        methodName: String,
        jspbBody: String,
        uniqueSuffix: String? = null,
        clientOverride: OkHttpClient? = null,
        onBodyProgress: ((bytesRead: Long, contentLength: Long) -> Unit)? = null
    ): String {
        val label = if (uniqueSuffix.isNullOrBlank()) methodName else "$methodName/$uniqueSuffix"
        val isPollNoise = methodName == "PollSignalingMessages"
        val t0 = System.currentTimeMillis()
        var session = getValidSession()
        var apiKey = resolveRelayApiKey()
        val url = buildRpcUrl(methodName, uniqueSuffix)

        if (!isPollNoise) {
            ConnectionLogStore.info("BOQ", "-> $label (mode=${session.mode.name})")
        }
        val activeClient = clientOverride ?: unaryClient
        val firstAttempt = executeRawPost(url, jspbBody, session, apiKey, activeClient, onBodyProgress)
        val resultAttempt = when {
            (firstAttempt.code == 400 || firstAttempt.code == 403) &&
                firstAttempt.body.contains("API_KEY_INVALID", ignoreCase = true) -> {
                ConnectionLogStore.warn("BOQ", "<- $label API_KEY_INVALID, refreshing key...")
                apiKey = resolveRelayApiKey(forceRefresh = true)
                executeRawPost(url, jspbBody, session, apiKey, activeClient, onBodyProgress)
            }
            firstAttempt.code == 401 && session.mode != AuthMode.SAPISID_COOKIE -> {
                ConnectionLogStore.warn("BOQ", "<- $label HTTP 401, refreshing OAuth token...")
                session = getValidSession(forceRefresh = true)
                executeRawPost(url, jspbBody, session, apiKey, activeClient, onBodyProgress)
            }
            else -> firstAttempt
        }
        val elapsed = System.currentTimeMillis() - t0
        if (resultAttempt.code in 200..299) {
            if (!isPollNoise) {
                ConnectionLogStore.info("BOQ", "<- $label HTTP ${resultAttempt.code} ${elapsed}ms bytes=${resultAttempt.body.length}")
            }
            return resultAttempt.body
        }
        val rpcErr = BoqJspbCodec.decodeRpcStatusError(resultAttempt.body)
        val ex = BoqRpcException(
            httpStatus = resultAttempt.code,
            canonicalCode = rpcErr?.code ?: resultAttempt.code,
            message = rpcErr?.message ?: resultAttempt.body.take(300).ifBlank { "HTTP ${resultAttempt.code}" },
            reason = rpcErr?.reason.orEmpty()
        )
        ConnectionLogStore.error("BOQ", "<- $label failed HTTP ${resultAttempt.code} ${elapsed}ms", ex)
        throw ex
    }

    private data class HttpResult(val code: Int, val body: String)

    private suspend fun executeRawPost(
        url: String,
        jspbBody: String,
        session: AuthSession,
        apiKey: String,
        client: OkHttpClient = unaryClient,
        onBodyProgress: ((bytesRead: Long, contentLength: Long) -> Unit)? = null
    ): HttpResult = suspendCancellableCoroutine { cont ->
        val req = buildBoqPostRequest(url, jspbBody, session, apiKey)
        val call = client.newCall(req)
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
                        val bodyObj = resp.body
                        val body = if (onBodyProgress == null || bodyObj == null) {
                            bodyObj?.string().orEmpty()
                        } else {
                            val totalLen = bodyObj.contentLength()
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(16 * 1024)
                            var readTotal = 0L
                            var lastEmitMs = 0L
                            onBodyProgress(0L, totalLen)
                            bodyObj.byteStream().use { ins ->
                                while (cont.isActive) {
                                    val n = ins.read(buf)
                                    if (n < 0) break
                                    if (n > 0) {
                                        out.write(buf, 0, n)
                                        readTotal += n
                                        val now = System.currentTimeMillis()
                                        if (now - lastEmitMs >= 60L || (totalLen > 0L && readTotal >= totalLen)) {
                                            lastEmitMs = now
                                            onBodyProgress(readTotal, totalLen)
                                        }
                                    }
                                }
                            }
                            onBodyProgress(readTotal, totalLen)
                            out.toString(Charsets.UTF_8.name())
                        }
                        if (cont.isActive) cont.resume(HttpResult(resp.code, body))
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    }
                }
            }
        })
    }

    private fun buildRpcUrl(methodName: String, uniqueSuffix: String?): String {
        val cleanBase = baseUrl.trimEnd('/')
        val path = "$cleanBase/\$rpc/devtools_jetski_boq_api_proto.ApiService/$methodName"
        return if (!uniqueSuffix.isNullOrBlank()) {
            "$path?\$unique=$uniqueSuffix"
        } else {
            path
        }
    }

    private fun buildBoqPostRequest(
        url: String,
        jspbBody: String,
        session: AuthSession,
        apiKey: String = BOQ_API_KEY
    ): Request {
        val mediaType = "application/json+protobuf; charset=utf-8".toMediaType()
        val builder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json+protobuf")
            .header("X-User-Agent", "grpc-web-javascript/0.1")
            .header("x-antigravity-test-72e4dd1c-e8ae-4e97-873b-c3d3a01b735d", "true")
            .post(jspbBody.toByteArray(Charsets.UTF_8).toRequestBody(mediaType))

        when (session.mode) {
            AuthMode.SAPISID_COOKIE -> {
                val origin = session.originUrl.ifBlank { "https://antigravity.google.com" }
                val auth = GoogleAuthManager.computeSapisidHash(session.sapisid, origin)
                builder.header("Authorization", auth)
                builder.header("X-Goog-Api-Key", apiKey)
                builder.header("X-Goog-AuthUser", session.sessionIndex.ifBlank { "0" })
                builder.header("X-Origin", origin)
                builder.header("X-Referer", origin)
                if (session.cookieHeader.isNotBlank()) {
                    builder.header("Cookie", session.cookieHeader)
                }
            }
            AuthMode.GMS_DIRECT, AuthMode.OAUTH_PKCE, AuthMode.BEARER_MANUAL -> {
                builder.header("Authorization", "Bearer ${session.accessToken}")
            }
            AuthMode.NONE -> Unit
        }
        return builder.build()
    }

    private object DiagnosticEventListenerFactory : EventListener.Factory {
        override fun create(call: Call): EventListener {
            val url = call.request().url
            val host = url.host
            val path = url.encodedPath
            if (path.endsWith("/PollSignalingMessages")) return EventListener.NONE
            return object : EventListener() {
                private var dnsStartMs = 0L
                private var connStartMs = 0L
                private var tlsStartMs = 0L
                private var dnsMs = -1L
                private var connMs = -1L
                private var tlsMs = -1L
                private var addrSummary = ""

                override fun dnsStart(call: Call, domainName: String) {
                    dnsStartMs = System.currentTimeMillis()
                }

                override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
                    dnsMs = System.currentTimeMillis() - dnsStartMs
                    val v4 = inetAddressList.count { it.address.size == 4 }
                    val v6 = inetAddressList.count { it.address.size == 16 }
                    addrSummary = "v4=$v4,v6=$v6"
                    if (dnsMs >= 250L) {
                        ConnectionLogStore.warn("NET", "slow DNS $domainName ${dnsMs}ms ($addrSummary)")
                    }
                }

                override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
                    connStartMs = System.currentTimeMillis()
                }

                override fun secureConnectStart(call: Call) {
                    tlsStartMs = System.currentTimeMillis()
                }

                override fun secureConnectEnd(call: Call, handshake: okhttp3.Handshake?) {
                    tlsMs = System.currentTimeMillis() - tlsStartMs
                    if (tlsMs >= 400L) {
                        ConnectionLogStore.warn("NET", "slow TLS $host ${tlsMs}ms (${handshake?.tlsVersion})")
                    }
                }

                override fun connectEnd(
                    call: Call,
                    inetSocketAddress: InetSocketAddress,
                    proxy: Proxy,
                    protocol: Protocol?
                ) {
                    connMs = System.currentTimeMillis() - connStartMs
                    val ip = inetSocketAddress.address?.hostAddress ?: "?"
                    ConnectionLogStore.info(
                        "NET",
                        "connected $host ($ip) proto=$protocol dns=${dnsMs}ms tcp+tls=${connMs}ms tls=${tlsMs}ms $addrSummary"
                    )
                }

                override fun connectFailed(
                    call: Call,
                    inetSocketAddress: InetSocketAddress,
                    proxy: Proxy,
                    protocol: Protocol?,
                    ioe: IOException
                ) {
                    val elapsed = if (connStartMs > 0L) System.currentTimeMillis() - connStartMs else 0L
                    ConnectionLogStore.error(
                        "NET",
                        "connectFailed $host (${inetSocketAddress.address?.hostAddress}) ${elapsed}ms dns=${dnsMs}ms",
                        ioe
                    )
                }

                override fun callFailed(call: Call, ioe: IOException) {
                    if (call.isCanceled()) return
                    ConnectionLogStore.error("HTTP", "callFailed $host$path", ioe)
                }
            }
        }
    }

    object Ipv4OnlyDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            val v4 = filterIpv4Only(all)
            if (v4.isEmpty()) {
                throw UnknownHostException("No IPv4 address for $hostname (IPv6 disabled)")
            }
            return v4
        }

        fun filterIpv4Only(addresses: List<InetAddress>): List<InetAddress> =
            addresses.filterIsInstance<Inet4Address>()
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://antigravity.google.com"
        const val ALT_BASE_URL = "https://cloudcode-pa.googleapis.com"
        const val AICODE_PROD_ORIGIN = "https://aicode.clients6.google.com"
        const val BOQ_API_KEY = "AIzaSyCUicsvglkMf8CM2MPlGjopIcIxu3VJEDU"
        private const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}
