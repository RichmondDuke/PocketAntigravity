package com.agyclient.app.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.agyclient.app.data.AuthMode
import com.agyclient.app.diag.ConnectionLogStore
import com.agyclient.app.proto.WireCodec
import com.agyclient.app.remote.BoqApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Wire codec and gRPC-over-HTTP/2 framing matching official Google Antigravity's
 * `google.gca.aicode.v1alpha.JetskiRemoteAgentProxyService/StreamAudioTranscription`
 * extracted from `assets/jetski_core_bundle.qbc` (Descriptor #394).
 */
object RemoteAudioTranscriptionCodec {
    const val DEFAULT_ENDPOINT_ORIGIN = "https://aicode.googleapis.com"
    const val RPC_PATH = "/google.gca.aicode.v1alpha.JetskiRemoteAgentProxyService/StreamAudioTranscription"
    const val MIME_PCM_16K = "audio/pcm;rate=16000"
    const val SAMPLE_RATE_HZ = 16_000
    const val CHUNK_BYTES = 3_200 // 100ms of 16kHz 16-bit mono PCM
    const val MAX_DURATION_MS = 60_000L
    const val PRE_READY_MAX_BYTES = 256 * 1024
    const val MAX_FRAME_BYTES = 4 * 1024 * 1024
    const val PRE_READY_TIMEOUT_MS = 8_000L

    sealed class StreamEvent {
        object Ready : StreamEvent()
        data class Update(val text: String, val isFinal: Boolean) : StreamEvent()
        object Complete : StreamEvent()
        object Unknown : StreamEvent()
    }

    fun encodeSetupRequest(
        mimeType: String = MIME_PCM_16K,
        continuous: Boolean = false,
        languageCodes: List<String> = emptyList(),
        explicitLanguage: Boolean = languageCodes.isNotEmpty()
    ): ByteArray {
        return WireCodec.ProtoWriter().apply {
            writeMessage(1) { // setup
                writeString(1, mimeType) // mime_type
                writeBool(2, continuous) // continuous
                languageCodes.filter { it.isNotBlank() }.forEach { code ->
                    writeString(4, code) // language_codes
                }
                if (explicitLanguage && languageCodes.any { it.isNotBlank() }) {
                    writeBool(6, true) // language_codes_explicit
                }
            }
        }.toByteArray()
    }

    fun encodeAudioChunkRequest(pcmBytes: ByteArray): ByteArray {
        if (pcmBytes.isEmpty()) return ByteArray(0)
        return WireCodec.ProtoWriter().apply {
            writeBytes(2, pcmBytes) // audio
        }.toByteArray()
    }

    fun encodeEndRequest(): ByteArray {
        return WireCodec.ProtoWriter().apply {
            writeMessage(3) {} // end (empty message)
        }.toByteArray()
    }

    fun decodeResponse(bytes: ByteArray): StreamEvent {
        if (bytes.isEmpty()) return StreamEvent.Unknown
        for (f in WireCodec.ProtoReader(bytes).readAll()) {
            when (f.fieldNumber) {
                1 -> return StreamEvent.Ready
                2 -> {
                    var text = ""
                    var isFinal = false
                    for (uf in WireCodec.ProtoReader(f.bytes).readAll()) {
                        when (uf.fieldNumber) {
                            1 -> text = uf.asString()
                            2 -> isFinal = uf.asBool()
                        }
                    }
                    return StreamEvent.Update(text = text, isFinal = isFinal)
                }
                3 -> return StreamEvent.Complete
            }
        }
        return StreamEvent.Unknown
    }

    fun encodeGrpcFrame(protoPayload: ByteArray): ByteArray {
        val len = protoPayload.size
        val frame = ByteArray(5 + len)
        frame[0] = 0x00 // uncompressed flag
        frame[1] = ((len ushr 24) and 0xFF).toByte()
        frame[2] = ((len ushr 16) and 0xFF).toByte()
        frame[3] = ((len ushr 8) and 0xFF).toByte()
        frame[4] = (len and 0xFF).toByte()
        System.arraycopy(protoPayload, 0, frame, 5, len)
        return frame
    }

    class GrpcFrameDecoder(
        private val maxFrameBytes: Int = MAX_FRAME_BYTES
    ) {
        private val buf = ByteArrayOutputStream()

        fun push(chunk: ByteArray, length: Int = chunk.size): List<ByteArray> {
            if (length <= 0) return emptyList()
            buf.write(chunk, 0, length)
            val data = buf.toByteArray()
            val out = ArrayList<ByteArray>()
            var offset = 0
            while (data.size - offset >= 5) {
                val compressed = data[offset].toInt() and 0xFF
                val msgLen = ((data[offset + 1].toInt() and 0xFF) shl 24) or
                    ((data[offset + 2].toInt() and 0xFF) shl 16) or
                    ((data[offset + 3].toInt() and 0xFF) shl 8) or
                    (data[offset + 4].toInt() and 0xFF)
                if (msgLen < 0 || msgLen > maxFrameBytes || compressed != 0) {
                    throw IOException("Unsupported gRPC frame (compressed=$compressed, len=$msgLen)")
                }
                if (data.size - offset - 5 < msgLen) break
                val msg = ByteArray(msgLen)
                if (msgLen > 0) {
                    System.arraycopy(data, offset + 5, msg, 0, msgLen)
                }
                out.add(msg)
                offset += 5 + msgLen
            }
            buf.reset()
            if (offset < data.size) {
                buf.write(data, offset, data.size - offset)
            }
            return out
        }
    }

    fun computePcmRmsLevel(samples: ShortArray, count: Int): Float {
        if (count <= 0) return 0.06f
        var sumSq = 0.0
        for (i in 0 until count) {
            val s = samples[i].toDouble() / 32768.0
            sumSq += s * s
        }
        val rms = sqrt(sumSq / count)
        // Map typical phone voice RMS (~0.005..0.18) smoothly into 0.06..1.0 bar scale
        return ((rms / 0.14).toFloat()).coerceIn(0.06f, 1f)
    }

    fun shortsToLittleEndianBytes(samples: ShortArray, count: Int): ByteArray {
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val v = samples[i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        return out
    }
}

class RemoteTranscriptionException(
    val httpCode: Int,
    val grpcStatus: String,
    override val message: String
) : IOException("RemoteASR(http=$httpCode, grpc=$grpcStatus): $message")

/**
 * Full-duplex gRPC-over-HTTP/2 streaming session for remote audio transcription.
 */
class RemoteAudioTranscriptionClient(
    private val boqApi: BoqApiClient,
    private val endpointOrigin: String = RemoteAudioTranscriptionCodec.DEFAULT_ENDPOINT_ORIGIN,
    private val clientOverride: OkHttpClient? = null
) {
    private val grpcClient: OkHttpClient by lazy {
        clientOverride ?: boqApi.getStreamingClient().newBuilder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    class StreamSession internal constructor(
        private val requestBody: DuplexAudioRequestBody,
        private val call: Call
    ) {
        fun sendAudio(pcmBytes: ByteArray) {
            if (pcmBytes.isEmpty()) return
            requestBody.enqueueAudio(pcmBytes)
        }

        fun finishAudio() {
            requestBody.enqueueEnd()
        }

        fun cancel() {
            requestBody.abort()
            runCatching { call.cancel() }
        }
    }

    internal class DuplexAudioRequestBody(
        setupPayload: ByteArray,
        queueCapacity: Int = 160
    ) : RequestBody() {
        private val queue = LinkedBlockingQueue<ByteArray>(queueCapacity)
        private val ended = AtomicBoolean(false)
        private val endPending = AtomicBoolean(false)
        private val endSent = AtomicBoolean(false)
        private val aborted = AtomicBoolean(false)
        private val ready = AtomicBoolean(false)
        private val preReadyBuffer = ArrayDeque<ByteArray>()
        private var preReadyBytes = 0
        private val setupFrame = RemoteAudioTranscriptionCodec.encodeGrpcFrame(setupPayload)
        private val endFrame = RemoteAudioTranscriptionCodec.encodeGrpcFrame(RemoteAudioTranscriptionCodec.encodeEndRequest())
        private val mediaType = "application/grpc".toMediaType()

        internal val currentPreReadyBytes: Int
            get() = synchronized(preReadyBuffer) { preReadyBytes }

        override fun contentType(): MediaType = mediaType

        override fun isDuplex(): Boolean = true

        override fun isOneShot(): Boolean = true

        fun markReady() {
            synchronized(preReadyBuffer) {
                if (ready.compareAndSet(false, true)) {
                    while (preReadyBuffer.isNotEmpty()) {
                        val next = preReadyBuffer.first()
                        if (queue.offer(next)) {
                            preReadyBuffer.removeFirst()
                            preReadyBytes -= next.size
                        } else {
                            break
                        }
                    }
                    if (preReadyBuffer.isEmpty()) {
                        preReadyBytes = 0
                    }
                }
            }
        }

        fun enqueueAudio(pcmBytes: ByteArray) {
            if (ended.get() || aborted.get() || pcmBytes.isEmpty()) return
            val chunkFrame = RemoteAudioTranscriptionCodec.encodeGrpcFrame(
                RemoteAudioTranscriptionCodec.encodeAudioChunkRequest(pcmBytes)
            )
            if (ready.get()) {
                synchronized(preReadyBuffer) {
                    if (preReadyBuffer.isEmpty()) {
                        if (!queue.offer(chunkFrame)) {
                            preReadyBuffer.addLast(chunkFrame)
                            preReadyBytes += chunkFrame.size
                        }
                    } else {
                        appendPreReadyLocked(chunkFrame)
                    }
                }
                return
            }
            synchronized(preReadyBuffer) {
                if (ready.get() && preReadyBuffer.isEmpty()) {
                    if (!queue.offer(chunkFrame)) {
                        appendPreReadyLocked(chunkFrame)
                    }
                } else {
                    appendPreReadyLocked(chunkFrame)
                }
            }
        }

        private fun appendPreReadyLocked(chunkFrame: ByteArray) {
            while (preReadyBytes + chunkFrame.size > RemoteAudioTranscriptionCodec.PRE_READY_MAX_BYTES &&
                preReadyBuffer.isNotEmpty()
            ) {
                val dropped = preReadyBuffer.removeFirst()
                preReadyBytes -= dropped.size
            }
            preReadyBuffer.addLast(chunkFrame)
            preReadyBytes += chunkFrame.size
        }

        fun enqueueEnd() {
            if (!ended.compareAndSet(false, true)) return
            markReady()
            endPending.set(true)
        }

        fun abort() {
            aborted.set(true)
            synchronized(preReadyBuffer) {
                preReadyBuffer.clear()
                preReadyBytes = 0
            }
            queue.clear()
        }

        private fun drainOverflowLocked() {
            while (preReadyBuffer.isNotEmpty()) {
                val next = preReadyBuffer.first()
                if (queue.offer(next)) {
                    preReadyBuffer.removeFirst()
                    preReadyBytes -= next.size
                } else {
                    break
                }
            }
        }

        override fun writeTo(sink: BufferedSink) {
            try {
                sink.write(setupFrame)
                sink.flush()
                while (!aborted.get()) {
                    if (ready.get()) {
                        synchronized(preReadyBuffer) {
                            drainOverflowLocked()
                        }
                    }
                    val item = queue.poll(80L, TimeUnit.MILLISECONDS)
                    if (item != null) {
                        sink.write(item)
                        sink.flush()
                        continue
                    }
                    if (endPending.get()) {
                        val hasMore = synchronized(preReadyBuffer) {
                            drainOverflowLocked()
                            preReadyBuffer.isNotEmpty() || queue.isNotEmpty()
                        }
                        if (!hasMore && endSent.compareAndSet(false, true)) {
                            sink.write(endFrame)
                            sink.flush()
                            break
                        }
                    }
                }
            } catch (_: Throwable) {
                // Stream closed by peer or aborted locally
            } finally {
                runCatching { sink.close() }
            }
        }
    }

    suspend fun runSession(
        languageCode: String?,
        continuous: Boolean = false,
        onSessionHandle: (StreamSession) -> Unit,
        onReady: suspend () -> Unit,
        onTranscript: suspend (text: String, isFinal: Boolean) -> Unit,
        onComplete: suspend () -> Unit
    ) {
        val session = boqApi.getValidSession()
        if (session.mode == AuthMode.NONE || session.mode == AuthMode.SAPISID_COOKIE || session.accessToken.isBlank()) {
            throw RemoteTranscriptionException(
                httpCode = 401,
                grpcStatus = "UNAUTHENTICATED",
                message = "Cloud dictation requires an OAuth Bearer session"
            )
        }

        var attempt = 0
        var activeToken = session.accessToken
        while (true) {
            try {
                runSingleAttempt(
                    accessToken = activeToken,
                    languageCode = languageCode,
                    continuous = continuous,
                    onSessionHandle = onSessionHandle,
                    onReady = onReady,
                    onTranscript = onTranscript,
                    onComplete = onComplete
                )
                return
            } catch (e: RemoteTranscriptionException) {
                if (e.httpCode == 401 && attempt == 0) {
                    val refreshed = runCatching { boqApi.getValidSession(forceRefresh = true) }.getOrNull()
                    if (refreshed != null && refreshed.accessToken.isNotBlank() && refreshed.accessToken != activeToken) {
                        ConnectionLogStore.info("VOICE", "cloud 401 -> refreshed token, retrying once")
                        activeToken = refreshed.accessToken
                        attempt++
                        continue
                    }
                }
                throw e
            }
        }
    }

    private suspend fun runSingleAttempt(
        accessToken: String,
        languageCode: String?,
        continuous: Boolean,
        onSessionHandle: (StreamSession) -> Unit,
        onReady: suspend () -> Unit,
        onTranscript: suspend (text: String, isFinal: Boolean) -> Unit,
        onComplete: suspend () -> Unit
    ) {
        val url = "${endpointOrigin.trimEnd('/')}${RemoteAudioTranscriptionCodec.RPC_PATH}"
        val langList = if (!languageCode.isNullOrBlank()) listOf(languageCode) else emptyList()
        val setupBytes = RemoteAudioTranscriptionCodec.encodeSetupRequest(
            mimeType = RemoteAudioTranscriptionCodec.MIME_PCM_16K,
            continuous = continuous,
            languageCodes = langList,
            explicitLanguage = langList.isNotEmpty()
        )
        val reqBody = DuplexAudioRequestBody(setupBytes)
        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/grpc")
            .header("Accept", "application/grpc")
            .header("TE", "trailers")
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", "Antigravity/2.0 (Android)")
            .post(reqBody)
            .build()

        val call = grpcClient.newCall(req)
        val handle = StreamSession(reqBody, call)
        val gotServerEvent = AtomicBoolean(false)
        val preReadyTimedOut = AtomicBoolean(false)
        onSessionHandle(handle)
        ConnectionLogStore.info("VOICE", "cloud start url=$url lang=${languageCode ?: "auto"}")

        coroutineScope {
            val preReadyWatchdog = launch {
                delay(RemoteAudioTranscriptionCodec.PRE_READY_TIMEOUT_MS)
                if (!gotServerEvent.get()) {
                    preReadyTimedOut.set(true)
                    handle.cancel()
                }
            }
            try {
                withContext(Dispatchers.IO) {
                    call.execute().use { resp ->
                        gotServerEvent.set(true)
                        preReadyWatchdog.cancel()
                        val hdrGrpcStatus = resp.header("grpc-status").orEmpty()
                        val hdrGrpcMsg = decodeGrpcMsg(resp.header("grpc-message"))
                        if (!resp.isSuccessful) {
                            val bodySnippet = runCatching { resp.body?.string().orEmpty().take(180) }.getOrDefault("")
                            val detail = hdrGrpcMsg.ifBlank { bodySnippet.ifBlank { "HTTP ${resp.code}" } }
                            ConnectionLogStore.warn("VOICE", "cloud HTTP ${resp.code} grpc=$hdrGrpcStatus msg=$detail")
                            throw RemoteTranscriptionException(resp.code, hdrGrpcStatus.ifBlank { "HTTP_${resp.code}" }, detail)
                        }
                        if (hdrGrpcStatus.isNotBlank() && hdrGrpcStatus != "0") {
                            val detail = hdrGrpcMsg.ifBlank { "grpc-status=$hdrGrpcStatus" }
                            ConnectionLogStore.warn("VOICE", "cloud trailers-only grpc=$hdrGrpcStatus msg=$detail")
                            throw RemoteTranscriptionException(resp.code, hdrGrpcStatus, detail)
                        }

                        val body = resp.body ?: throw RemoteTranscriptionException(resp.code, "EMPTY", "Empty response body")
                        val decoder = RemoteAudioTranscriptionCodec.GrpcFrameDecoder()
                        val buffer = ByteArray(8192)
                        var completed = false
                        body.byteStream().use { input ->
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                val frames = decoder.push(buffer, n)
                                for (msg in frames) {
                                    when (val ev = RemoteAudioTranscriptionCodec.decodeResponse(msg)) {
                                        RemoteAudioTranscriptionCodec.StreamEvent.Ready -> {
                                            ConnectionLogStore.info("VOICE", "cloud ready")
                                            reqBody.markReady()
                                            onReady()
                                        }
                                        is RemoteAudioTranscriptionCodec.StreamEvent.Update -> {
                                            if (ev.text.isNotEmpty()) {
                                                onTranscript(ev.text, ev.isFinal)
                                            }
                                        }
                                        RemoteAudioTranscriptionCodec.StreamEvent.Complete -> {
                                            ConnectionLogStore.info("VOICE", "cloud complete")
                                            completed = true
                                            onComplete()
                                        }
                                        RemoteAudioTranscriptionCodec.StreamEvent.Unknown -> Unit
                                    }
                                }
                                if (completed) break
                            }
                        }

                        val trailers = runCatching { resp.trailers() }.getOrNull()
                        val trailerStatus = trailers?.get("grpc-status").orEmpty()
                        val trailerMsg = decodeGrpcMsg(trailers?.get("grpc-message"))
                        if (trailerStatus.isNotBlank() && trailerStatus != "0") {
                            val detail = trailerMsg.ifBlank { "grpc-status=$trailerStatus" }
                            ConnectionLogStore.warn("VOICE", "cloud trailer error grpc=$trailerStatus msg=$detail")
                            throw RemoteTranscriptionException(resp.code, trailerStatus, detail)
                        }
                        if (!completed) {
                            onComplete()
                        }
                    }
                }
            } catch (c: CancellationException) {
                handle.cancel()
                throw c
            } catch (e: RemoteTranscriptionException) {
                handle.cancel()
                throw e
            } catch (t: Throwable) {
                handle.cancel()
                if (preReadyTimedOut.get()) {
                    throw RemoteTranscriptionException(0, "DEADLINE_EXCEEDED", "Cloud dictation timed out before response")
                }
                ConnectionLogStore.warn("VOICE", "cloud stream error: ${t.javaClass.simpleName}: ${t.message}")
                throw RemoteTranscriptionException(0, t.javaClass.simpleName, t.message ?: "Stream error")
            } finally {
                preReadyWatchdog.cancel()
            }
        }
    }

    private fun decodeGrpcMsg(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }
}

/**
 * Lightweight 16 kHz mono PCM_S16LE capturer modeled on official `AudioRecordDictationCapturer`.
 */
object PcmAudioRecorder {
    @SuppressLint("MissingPermission")
    fun captureLoop(
        isRunning: () -> Boolean,
        onRmsLevel: (Float) -> Unit,
        onPcmChunk: (ByteArray) -> Unit
    ): String? {
        val sampleRate = RemoteAudioTranscriptionCodec.SAMPLE_RATE_HZ
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            return "AudioRecord.getMinBufferSize failed ($minBuf)"
        }
        val bufBytes = maxOf(minBuf, RemoteAudioTranscriptionCodec.CHUNK_BYTES * 2)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufBytes
            )
        } catch (t: Throwable) {
            return "AudioRecord init failed: ${t.message}"
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return "AudioRecord failed to initialize"
        }

        val samples = ShortArray(RemoteAudioTranscriptionCodec.CHUNK_BYTES / 2)
        val startMs = System.currentTimeMillis()
        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                return "AudioRecord failed to start recording"
            }
            while (isRunning() && System.currentTimeMillis() - startMs < RemoteAudioTranscriptionCodec.MAX_DURATION_MS) {
                val read = recorder.read(samples, 0, samples.size)
                if (read > 0) {
                    onRmsLevel(RemoteAudioTranscriptionCodec.computePcmRmsLevel(samples, read))
                    onPcmChunk(RemoteAudioTranscriptionCodec.shortsToLittleEndianBytes(samples, read))
                } else if (read < 0) {
                    return "AudioRecord.read failed ($read)"
                }
            }
            return null
        } catch (t: Throwable) {
            return t.message ?: "Audio capture error"
        } finally {
            runCatching {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop()
                }
            }
            runCatching { recorder.release() }
        }
    }
}
