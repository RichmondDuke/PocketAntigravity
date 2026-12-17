package com.agyclient.app.remote

import android.content.Context
import com.agyclient.app.crypto.MeshKeyManager
import com.agyclient.app.diag.ConnectionLogStore
import com.agyclient.app.proto.BoqJspbCodec
import com.agyclient.app.proto.WireCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * Pure native Android WebRTC P2P `"mesh-dc"` DataChannel client implementing:
 * - `InitiateMeshSession` + `SendSignalingMessage` + `PollSignalingMessages`
 * - DTLS fingerprint channel-bound ECDSA P-256 challenge authentication (`W3f`)
 * - Request chunking (`j2f`) + Response reassembly (`_.t3f`) + cancellation (`x-cancel-request`)
 */
class MeshWebRtcClient(
    private val context: Context,
    private val boqApi: BoqApiClient,
    private val keyManager: MeshKeyManager
) {
    private fun bi(zh: String, en: String): String =
        if (com.agyclient.app.i18n.AppI18n.isEnglish) en else zh

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _lastStatusMessage.value = bi(
            "WebRTC 通道退避至 HTTP/2 中继 (${throwable.message ?: throwable.javaClass.simpleName})",
            "WebRTC fell back to HTTP/2 relay (${throwable.message ?: throwable.javaClass.simpleName})"
        )
        teardownConnectionOnly()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    private val _isMeshReady = MutableStateFlow(false)
    val isMeshReady: StateFlow<Boolean> = _isMeshReady.asStateFlow()

    private val _lastStatusMessage = MutableStateFlow("")
    val lastStatusMessage: StateFlow<String> = _lastStatusMessage.asStateFlow()

    @Volatile
    private var activeInstanceId: String = ""

    @Volatile
    private var peerSupportsChunking: Boolean = true

    @Volatile
    private var peerConnection: PeerConnection? = null

    @Volatile
    private var dataChannel: DataChannel? = null

    private var connectJob: Job? = null
    private var pollJob: Job? = null
    private var disconnectedWatchdogJob: Job? = null

    @Volatile
    private var lastPcState: PeerConnection.PeerConnectionState? = null

    @Volatile
    private var lastActivityMs: Long = 0L

    private val reqSeq = AtomicInteger(1)
    private val msgIdSeq = AtomicInteger(1)

    private data class InFlightRequest(
        val rpcPath: String,
        val onFrame: (headers: Map<String, String>, payload: ByteArray, isFinal: Boolean) -> Unit,
        val onError: (Throwable) -> Unit,
        val onComplete: () -> Unit
    )

    private val inFlight = ConcurrentHashMap<String, InFlightRequest>()

    @Synchronized
    fun ensureFactoryInitialized(): PeerConnectionFactory {
        factoryInstance?.let { return it }
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        return PeerConnectionFactory.builder().createPeerConnectionFactory().also {
            factoryInstance = it
        }
    }

    fun connect(instanceUuid: String) {
        if (instanceUuid.isBlank()) return
        if (activeInstanceId == instanceUuid && _isMeshReady.value && dataChannel?.state() == DataChannel.State.OPEN) {
            return
        }
        disconnect()
        activeInstanceId = instanceUuid
        connectJob = scope.launch {
            try {
                establishMeshSession(instanceUuid)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                ConnectionLogStore.warn("WEBRTC", "WebRTC handshake failed -> HTTP/2 fallback ($msg)")
                _lastStatusMessage.value = bi(
                    "WebRTC 通道退避至 HTTP/2 中继 ($msg)",
                    "WebRTC fell back to HTTP/2 relay ($msg)"
                )
                teardownConnectionOnly()
            }
        }
    }

    fun isConnectionHealthy(expectedInstanceUuid: String): Boolean {
        if (expectedInstanceUuid.isBlank()) return false
        if (!_isMeshReady.value || activeInstanceId != expectedInstanceUuid) return false
        val dc = dataChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false
        val state = lastPcState
        return state == null || state == PeerConnection.PeerConnectionState.CONNECTED
    }

    fun reconnect(instanceUuid: String) {
        if (instanceUuid.isBlank()) return
        disconnect()
        connect(instanceUuid)
    }

    fun markStaleAndTeardown(reason: String) {
        if (!_isMeshReady.value && peerConnection == null && dataChannel == null) return
        ConnectionLogStore.warn("WEBRTC", "Mesh marked stale ($reason), switching to HTTP/2 fallback")
        _lastStatusMessage.value = bi(
            "WebRTC 连接已断开 ($reason)，已切换至 HTTP/2",
            "WebRTC disconnected ($reason); switched to HTTP/2"
        )
        disconnectedWatchdogJob?.cancel()
        disconnectedWatchdogJob = null
        lastPcState = null
        teardownConnectionOnly()
    }

    suspend fun probeHealth(instanceUuid: String, timeoutMs: Long = 2_500L): Boolean {
        if (!isConnectionHealthy(instanceUuid)) return false
        return try {
            proxyCommand(
                instanceUuid = instanceUuid,
                rpcPath = "/exa.language_server_pb.LanguageServerService/GetWorkspaceInfos",
                payload = "{}".toByteArray(Charsets.UTF_8),
                extraHeaders = mapOf(
                    "x-is-streaming" to "false",
                    "content-type" to "application/json",
                    "connect-protocol-version" to "1"
                ),
                timeoutMs = timeoutMs
            )
            true
        } catch (c: CancellationException) {
            if (!coroutineContext.isActive) throw c
            false
        } catch (_: BoqApiClient.BoqRpcException) {
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        pollJob?.cancel()
        pollJob = null
        disconnectedWatchdogJob?.cancel()
        disconnectedWatchdogJob = null
        lastPcState = null
        activeInstanceId = ""
        teardownConnectionOnly()
    }

    @Synchronized
    private fun teardownConnectionOnly() {
        _isMeshReady.value = false
        lastPcState = null
        val dc = dataChannel
        dataChannel = null
        val pc = peerConnection
        peerConnection = null

        val err = IOException("WebRTC DataChannel closed")
        inFlight.values.forEach {
            runCatching { it.onError(err) }
        }
        inFlight.clear()
        try {
            dc?.unregisterObserver()
            dc?.close()
            dc?.dispose()
        } catch (_: Throwable) {
        }
        try {
            pc?.close()
            pc?.dispose()
        } catch (_: Throwable) {
        }
    }

    suspend fun proxyCommand(
        instanceUuid: String,
        rpcPath: String,
        payload: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
        timeoutMs: Long = 15_000L
    ): BoqJspbCodec.ProxyResponseData {
        val dc = dataChannel
        if (!_isMeshReady.value || dc == null || dc.state() != DataChannel.State.OPEN || activeInstanceId != instanceUuid) {
            markStaleAndTeardown("mesh-dc not open (${dc?.state()})")
            throw IOException("WebRTC mesh-dc not ready")
        }

        val requestId = reqSeq.getAndIncrement().toString()
        val deferred = CompletableDeferred<BoqJspbCodec.ProxyResponseData>()
        val reassembler = ByteArrayOutputStream()
        val mergedHeaders = LinkedHashMap<String, String>()

        val entry = InFlightRequest(
            rpcPath = rpcPath,
            onFrame = { hdrs, bytes, isFinal ->
                lastActivityMs = System.currentTimeMillis()
                mergedHeaders.putAll(hdrs)
                if (bytes.isNotEmpty()) {
                    synchronized(reassembler) { reassembler.write(bytes) }
                }
                if (isFinal) {
                    val assembled = synchronized(reassembler) { reassembler.toByteArray() }
                    deferred.complete(BoqJspbCodec.ProxyResponseData(assembled, mergedHeaders))
                }
            },
            onError = { err -> deferred.completeExceptionally(err) },
            onComplete = {
                if (!deferred.isCompleted) {
                    val assembled = synchronized(reassembler) { reassembler.toByteArray() }
                    deferred.complete(BoqJspbCodec.ProxyResponseData(assembled, mergedHeaders))
                }
            }
        )
        inFlight[requestId] = entry
        try {
            sendDataChannelRequest(dc, instanceUuid, requestId, rpcPath, payload, extraHeaders)
            val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
            if (result == null) {
                sendCancelFrame(dc, instanceUuid, requestId, rpcPath)
                markStaleAndTeardown("unary timeout ${timeoutMs}ms on ${rpcPath.substringAfterLast('/')}")
                throw IOException("WebRTC proxy timeout after ${timeoutMs}ms")
            }
            return result
        } catch (c: CancellationException) {
            sendCancelFrame(dc, instanceUuid, requestId, rpcPath)
            throw c
        } catch (rpcErr: BoqApiClient.BoqRpcException) {
            throw rpcErr
        } catch (t: Throwable) {
            sendCancelFrame(dc, instanceUuid, requestId, rpcPath)
            markStaleAndTeardown("unary error: ${t.message ?: t.javaClass.simpleName}")
            throw t
        } finally {
            inFlight.remove(requestId)
        }
    }

    suspend fun streamProxyCommand(
        instanceUuid: String,
        rpcPath: String,
        payload: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
        onChunk: suspend (BoqJspbCodec.ProxyResponseData) -> Unit
    ) {
        val dc = dataChannel
        if (!_isMeshReady.value || dc == null || dc.state() != DataChannel.State.OPEN || activeInstanceId != instanceUuid) {
            throw IOException("WebRTC mesh-dc not ready")
        }

        val requestId = reqSeq.getAndIncrement().toString()
        val chunkChannel = Channel<BoqJspbCodec.ProxyResponseData>(Channel.UNLIMITED)

        inFlight[requestId] = InFlightRequest(
            rpcPath = rpcPath,
            onFrame = { hdrs, bytes, isFinal ->
                if (bytes.isNotEmpty() || hdrs.isNotEmpty()) {
                    chunkChannel.trySend(BoqJspbCodec.ProxyResponseData(bytes, hdrs))
                }
                if (isFinal) {
                    chunkChannel.close()
                }
            },
            onError = { err -> chunkChannel.close(err) },
            onComplete = { chunkChannel.close() }
        )

        try {
            sendDataChannelRequest(dc, instanceUuid, requestId, rpcPath, payload, extraHeaders)
            for (chunk in chunkChannel) {
                onChunk(chunk)
            }
        } finally {
            inFlight.remove(requestId)
            chunkChannel.close()
            sendCancelFrame(dc, instanceUuid, requestId, rpcPath)
        }
    }

    private suspend fun establishMeshSession(instanceUuid: String) {
        val t0 = System.currentTimeMillis()
        ConnectionLogStore.info("WEBRTC", "initiateMeshSession start uuid=${instanceUuid.take(12)}")
        val factory = ensureFactoryInitialized()
        val clientId = keyManager.getOrCreateClientInstanceId()
        val pubPem = keyManager.getPublicKeyPem()

        val meshInfo = boqApi.initiateMeshSession(instanceUuid, clientId, pubPem)
        val sessionId = meshInfo.sessionId
        if (sessionId.isBlank()) throw IOException("Empty mesh sessionId")
        ConnectionLogStore.info(
            "WEBRTC",
            "initiateMeshSession ok ${System.currentTimeMillis() - t0}ms sid=${sessionId.take(10)} " +
                "stun=${meshInfo.stunServers.size} turn=${meshInfo.turnServers.size} timeout=${meshInfo.signalingTimeoutMs}ms"
        )

        val iceServers = buildIceServers(meshInfo.stunServers, meshInfo.turnServers)
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        val bufferedRemoteCandidates = ArrayList<IceCandidate>()
        var remoteDescSet = false
        val authReadyDeferred = CompletableDeferred<Unit>()
        var createdPc: PeerConnection? = null

        val pcObserver = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate == null) return
                scope.launch {
                    try {
                        val candJson = JSONObject().apply {
                            put("candidate", candidate.sdp)
                            put("sdpMid", candidate.sdpMid)
                            put("sdpMLineIndex", candidate.sdpMLineIndex)
                        }.toString()
                        boqApi.sendSignalingMessage(
                            sessionId = sessionId,
                            recipientId = instanceUuid,
                            payloadJson = candJson,
                            messageId = nextMessageId(),
                            payloadType = "candidate"
                        )
                    } catch (_: Exception) {
                    }
                }
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                ConnectionLogStore.info("WEBRTC", "PeerConnection state=$newState")
                lastPcState = newState
                when (newState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> {
                        disconnectedWatchdogJob?.cancel()
                        disconnectedWatchdogJob = null
                    }
                    PeerConnection.PeerConnectionState.DISCONNECTED -> {
                        val targetPc = createdPc
                        if (_isMeshReady.value && targetPc != null && peerConnection === targetPc) {
                            disconnectedWatchdogJob?.cancel()
                            disconnectedWatchdogJob = scope.launch {
                                delay(2_500L)
                                if (peerConnection === targetPc &&
                                    lastPcState == PeerConnection.PeerConnectionState.DISCONNECTED &&
                                    _isMeshReady.value
                                ) {
                                    markStaleAndTeardown("ICE disconnected watchdog")
                                }
                            }
                        }
                    }
                    PeerConnection.PeerConnectionState.FAILED,
                    PeerConnection.PeerConnectionState.CLOSED -> {
                        if (!authReadyDeferred.isCompleted) {
                            authReadyDeferred.completeExceptionally(IOException("ICE state=$newState"))
                        }
                        scope.launch { teardownConnectionOnly() }
                    }
                    else -> Unit
                }
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                val targetPc = createdPc
                if (newState == PeerConnection.IceConnectionState.DISCONNECTED &&
                    _isMeshReady.value && targetPc != null && peerConnection === targetPc && disconnectedWatchdogJob?.isActive != true
                ) {
                    disconnectedWatchdogJob = scope.launch {
                        delay(2_500L)
                        if (peerConnection === targetPc &&
                            (lastPcState == PeerConnection.PeerConnectionState.DISCONNECTED ||
                                runCatching { targetPc.iceConnectionState() }.getOrNull() == PeerConnection.IceConnectionState.DISCONNECTED) &&
                            _isMeshReady.value
                        ) {
                            markStaleAndTeardown("IceConnectionState disconnected watchdog")
                        }
                    }
                } else if (newState == PeerConnection.IceConnectionState.FAILED ||
                    newState == PeerConnection.IceConnectionState.CLOSED
                ) {
                    scope.launch { teardownConnectionOnly() }
                }
            }

            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(ms: MediaStream?) {}
            override fun onRemoveStream(ms: MediaStream?) {}
            override fun onDataChannel(dc: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver?, ms: Array<out MediaStream>?) {}
        }

        val pc = factory.createPeerConnection(rtcConfig, pcObserver)
            ?: throw IOException("Failed to create PeerConnection")
        createdPc = pc
        peerConnection = pc

        val dcInit = DataChannel.Init().apply { ordered = true }
        val dc = pc.createDataChannel("mesh-dc", dcInit)
            ?: throw IOException("Failed to create mesh-dc")
        dataChannel = dc

        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                val st = runCatching { dc.state() }.getOrNull()
                if (st == DataChannel.State.CLOSING || st == DataChannel.State.CLOSED) {
                    scope.launch { teardownConnectionOnly() }
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer?) {
                if (buffer == null) return
                lastActivityMs = System.currentTimeMillis()
                try {
                    val bytes = ByteArray(buffer.data.remaining())
                    buffer.data.get(bytes)
                    val text = String(bytes, Charsets.UTF_8)
                    handleIncomingDataChannelMessage(pc, dc, text, authReadyDeferred)
                } catch (_: Throwable) {
                }
            }
        })

        // Create Offer
        val offerSdp = suspendCreateOffer(pc)
        suspendSetLocalDescription(pc, offerSdp)

        val offerJson = JSONObject().apply {
            put("type", "offer")
            put("sdp", offerSdp.description)
        }.toString()
        boqApi.sendSignalingMessage(
            sessionId = sessionId,
            recipientId = instanceUuid,
            payloadJson = offerJson,
            messageId = nextMessageId(),
            payloadType = "offer"
        )

        // Start signaling poll loop
        var cursorSec: Long? = null
        var cursorNanos: Int? = null
        pollJob = scope.launch {
            while (isActive && !_isMeshReady.value && peerConnection === pc) {
                try {
                    val msgs = boqApi.pollSignalingMessages(sessionId, cursorSec, cursorNanos)
                    for (m in msgs) {
                        if (m.createdSeconds > 0 &&
                            (cursorSec == null || m.createdSeconds > cursorSec!! ||
                                (m.createdSeconds == cursorSec && m.createdNanos > (cursorNanos ?: 0)))
                        ) {
                            cursorSec = m.createdSeconds
                            cursorNanos = m.createdNanos
                        }
                        if (m.payload.isBlank()) continue
                        val env = JSONObject(m.payload)
                        val pt = env.optString("payload_type", "").lowercase()
                        val inner = env.optJSONObject("payload") ?: continue
                        when (pt) {
                            "answer" -> {
                                val sdpStr = inner.optString("sdp", "")
                                if (sdpStr.isNotBlank() && !remoteDescSet) {
                                    suspendSetRemoteDescription(
                                        pc,
                                        SessionDescription(SessionDescription.Type.ANSWER, sdpStr)
                                    )
                                    remoteDescSet = true
                                    bufferedRemoteCandidates.forEach { pc.addIceCandidate(it) }
                                    bufferedRemoteCandidates.clear()
                                }
                            }
                            "candidate" -> {
                                val senderId = env.optString("sender_id", "")
                                if (senderId != "frontend") {
                                    val candStr = inner.optString("candidate", "")
                                    if (candStr.isNotBlank()) {
                                        val ice = IceCandidate(
                                            inner.optString("sdpMid", ""),
                                            inner.optInt("sdpMLineIndex", 0),
                                            candStr
                                        )
                                        if (remoteDescSet) pc.addIceCandidate(ice)
                                        else bufferedRemoteCandidates.add(ice)
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                }
                delay(900)
            }
        }

        val timeoutMs = meshInfo.signalingTimeoutMs.coerceIn(8_000L, 25_000L)
        withTimeout(timeoutMs) { authReadyDeferred.await() }
        ConnectionLogStore.info("WEBRTC", "DataChannel mesh-dc AUTH SUCCESS in ${System.currentTimeMillis() - t0}ms")
        _lastStatusMessage.value = bi("WebRTC P2P 直连已就绪", "WebRTC P2P Direct connected")
    }

    private fun handleIncomingDataChannelMessage(
        pc: PeerConnection,
        dc: DataChannel,
        text: String,
        authReadyDeferred: CompletableDeferred<Unit>
    ) {
        val json = try {
            JSONObject(text)
        } catch (_: Exception) {
            return
        }

        if (!_isMeshReady.value) {
            val authType = json.optString("type", "")
            when (authType) {
                "challenge" -> {
                    val challengeB64 = json.optString("challenge", "")
                    val localSdp = pc.localDescription?.description.orEmpty()
                    val remoteSdp = pc.remoteDescription?.description.orEmpty()
                    try {
                        val challengeBytes = WireCodec.b64Decode(challengeB64)
                        val sigB64 = keyManager.signChannelBindingChallenge(
                            challengeBytes = challengeBytes,
                            localSdp = localSdp,
                            remoteSdp = remoteSdp
                        )
                        val respJson = JSONObject().apply {
                            put("type", "response")
                            put("signature", sigB64)
                            put("pubKey", keyManager.getPublicKeyPem())
                        }.toString()
                        sendTextFrame(dc, respJson)
                    } catch (e: Exception) {
                        if (!authReadyDeferred.isCompleted) authReadyDeferred.completeExceptionally(e)
                    }
                    return
                }
                "success" -> {
                    peerSupportsChunking = json.optBoolean("supportsChunking", true)
                    lastActivityMs = System.currentTimeMillis()
                    _isMeshReady.value = true
                    if (!authReadyDeferred.isCompleted) authReadyDeferred.complete(Unit)
                    return
                }
                "error" -> {
                    val err = IOException("Mesh auth failed: ${json.optString("error", "unknown")}")
                    if (!authReadyDeferred.isCompleted) authReadyDeferred.completeExceptionally(err)
                    return
                }
            }
        }

        val proxyResp = json.optJSONObject("proxyResponse") ?: return
        val reqId = proxyResp.optString("requestId", "")
        val target = inFlight[reqId] ?: return
        val statusCode = proxyResp.optInt("statusCode", 200)
        val isFinal = proxyResp.optBoolean("isFinal", true)

        val payloadBytes = when {
            proxyResp.has("payloadText") -> proxyResp.optString("payloadText", "").toByteArray(Charsets.UTF_8)
            proxyResp.has("payload") -> WireCodec.b64Decode(proxyResp.optString("payload", ""))
            else -> ByteArray(0)
        }

        if (statusCode != 0 && (statusCode < 200 || statusCode >= 300)) {
            val errMsg = String(payloadBytes, Charsets.UTF_8).ifBlank { "HTTP $statusCode" }
            target.onError(BoqApiClient.BoqRpcException(statusCode, statusCode, errMsg))
            return
        }

        val hdrMap = LinkedHashMap<String, String>()
        proxyResp.optJSONObject("headers")?.let { ho ->
            val keys = ho.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                hdrMap[k] = ho.optString(k, "")
            }
        }

        target.onFrame(hdrMap, payloadBytes, isFinal)
        if (isFinal) target.onComplete()
    }

    private fun sendDataChannelRequest(
        dc: DataChannel,
        instanceUuid: String,
        requestId: String,
        rpcPath: String,
        payload: ByteArray,
        headers: Map<String, String>
    ) {
        val textUtf8 = tryDecodeStrictUtf8(payload)
        val chunkLimit = 16_384
        if (!peerSupportsChunking || payload.size <= chunkLimit) {
            val envelope = buildProxyRequestJson(instanceUuid, requestId, rpcPath, headers, payload, textUtf8, true)
            sendTextFrame(dc, envelope)
            return
        }
        var offset = 0
        var first = true
        while (offset < payload.size) {
            val end = (offset + chunkLimit).coerceAtMost(payload.size)
            val slice = payload.copyOfRange(offset, end)
            val isLast = end == payload.size
            val sliceText = if (textUtf8 != null) tryDecodeStrictUtf8(slice) else null
            val envelope = buildProxyRequestJson(
                instanceUuid = instanceUuid,
                requestId = requestId,
                rpcPath = rpcPath,
                headers = if (first) headers else emptyMap(),
                payload = slice,
                payloadText = sliceText,
                isFinal = isLast
            )
            sendTextFrame(dc, envelope)
            offset = end
            first = false
        }
    }

    private fun sendCancelFrame(dc: DataChannel, instanceUuid: String, requestId: String, rpcPath: String) {
        try {
            if (dc.state() == DataChannel.State.OPEN) {
                val json = buildProxyRequestJson(
                    instanceUuid = instanceUuid,
                    requestId = requestId,
                    rpcPath = rpcPath,
                    headers = mapOf("x-cancel-request" to "true"),
                    payload = ByteArray(0),
                    payloadText = "",
                    isFinal = true
                )
                sendTextFrame(dc, json)
            }
        } catch (_: Exception) {
        }
    }

    private fun buildProxyRequestJson(
        instanceUuid: String,
        requestId: String,
        rpcPath: String,
        headers: Map<String, String>,
        payload: ByteArray,
        payloadText: String?,
        isFinal: Boolean
    ): String {
        val pr = JSONObject().apply {
            put("requestId", requestId)
            put("rpcPath", rpcPath)
            if (headers.isNotEmpty()) {
                val hObj = JSONObject()
                headers.forEach { (k, v) -> hObj.put(k, v) }
                put("headers", hObj)
            }
            put("isFinal", isFinal)
            if (payloadText != null) put("payloadText", payloadText)
            else put("payload", WireCodec.b64Encode(payload))
        }
        return JSONObject().apply {
            put("instanceUuid", instanceUuid)
            put("proxyRequest", pr)
        }.toString()
    }

    private fun sendTextFrame(dc: DataChannel, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val ok = dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
        if (!ok) {
            throw IOException("WebRTC DataChannel.send failed (state=${runCatching { dc.state() }.getOrNull()})")
        }
        lastActivityMs = System.currentTimeMillis()
    }

    private fun tryDecodeStrictUtf8(bytes: ByteArray): String? {
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun nextMessageId(): String = msgIdSeq.getAndIncrement().toString()

    private fun buildIceServers(stunRaw: List<String>, turnRaw: List<String>): List<PeerConnection.IceServer> {
        val list = ArrayList<PeerConnection.IceServer>()
        val stunUrls = stunRaw.filter { it.startsWith("stun:", ignoreCase = true) }
        if (stunUrls.isNotEmpty()) {
            list.add(PeerConnection.IceServer.builder(stunUrls).createIceServer())
        } else {
            list.add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        }
        for (entry in turnRaw) {
            val t = entry.trim()
            if (t.startsWith("{")) {
                try {
                    val obj = JSONObject(t)
                    val urlsList = ArrayList<String>()
                    when (val u = obj.opt("urls")) {
                        is String -> urlsList.add(u)
                        is JSONArray -> for (i in 0 until u.length()) urlsList.add(u.optString(i))
                    }
                    if (urlsList.isNotEmpty()) {
                        val b = PeerConnection.IceServer.builder(urlsList)
                        obj.optString("username", "").takeIf { it.isNotBlank() }?.let { b.setUsername(it) }
                        obj.optString("credential", "").takeIf { it.isNotBlank() }?.let { b.setPassword(it) }
                        list.add(b.createIceServer())
                    }
                } catch (_: Exception) {
                }
            } else if (t.startsWith("turn:", ignoreCase = true) || t.startsWith("turns:", ignoreCase = true)) {
                list.add(PeerConnection.IceServer.builder(t).createIceServer())
            }
        }
        return list
    }

    private suspend fun suspendCreateOffer(pc: PeerConnection): SessionDescription {
        val d = CompletableDeferred<SessionDescription>()
        pc.createOffer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                if (sdp != null) d.complete(sdp) else d.completeExceptionally(IOException("Null offer SDP"))
            }
            override fun onCreateFailure(err: String?) { d.completeExceptionally(IOException(err ?: "createOffer failed")) }
            override fun onSetSuccess() {}
            override fun onSetFailure(p0: String?) {}
        }, MediaConstraints())
        return d.await()
    }

    private suspend fun suspendSetLocalDescription(pc: PeerConnection, sdp: SessionDescription) {
        val d = CompletableDeferred<Unit>()
        pc.setLocalDescription(object : SdpObserver {
            override fun onSetSuccess() { d.complete(Unit) }
            override fun onSetFailure(err: String?) { d.completeExceptionally(IOException(err ?: "setLocalDesc failed")) }
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onCreateFailure(p0: String?) {}
        }, sdp)
        d.await()
    }

    private suspend fun suspendSetRemoteDescription(pc: PeerConnection, sdp: SessionDescription) {
        val d = CompletableDeferred<Unit>()
        pc.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() { d.complete(Unit) }
            override fun onSetFailure(err: String?) { d.completeExceptionally(IOException(err ?: "setRemoteDesc failed")) }
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onCreateFailure(p0: String?) {}
        }, sdp)
        d.await()
    }

    companion object {
        @Volatile
        private var factoryInstance: PeerConnectionFactory? = null
    }
}
