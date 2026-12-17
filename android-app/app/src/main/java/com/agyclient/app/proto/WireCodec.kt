package com.agyclient.app.proto

import com.agyclient.app.data.RemoteInstance
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * Low-level Protocol Buffers wire reader/writer + Connect-RPC 5-byte envelope +
 * Google Boq JSPB (application/json+protobuf) serialization & stream parser.
 */
object WireCodec {

    const val WIRE_VARINT = 0
    const val WIRE_FIXED64 = 1
    const val WIRE_BYTES = 2
    const val WIRE_FIXED32 = 5

    class ProtoWriter {
        private val out = ByteArrayOutputStream()

        fun writeVarint(value: Long) {
            var v = value
            while ((v and 0x7FL.inv()) != 0L) {
                out.write(((v and 0x7FL) or 0x80L).toInt())
                v = v ushr 7
            }
            out.write((v and 0x7FL).toInt())
        }

        fun writeTag(fieldNumber: Int, wireType: Int) {
            writeVarint(((fieldNumber shl 3) or wireType).toLong())
        }

        fun writeInt32(fieldNumber: Int, value: Int, writeIfZero: Boolean = false) {
            if (value != 0 || writeIfZero) {
                writeTag(fieldNumber, WIRE_VARINT)
                writeVarint(value.toLong())
            }
        }

        fun writeInt64(fieldNumber: Int, value: Long, writeIfZero: Boolean = false) {
            if (value != 0L || writeIfZero) {
                writeTag(fieldNumber, WIRE_VARINT)
                writeVarint(value)
            }
        }

        fun writeUint32(fieldNumber: Int, value: Int) {
            if (value != 0) {
                writeTag(fieldNumber, WIRE_VARINT)
                writeVarint(value.toLong() and 0xFFFFFFFFL)
            }
        }

        fun writeBool(fieldNumber: Int, value: Boolean, writeIfFalse: Boolean = false) {
            if (value || writeIfFalse) {
                writeTag(fieldNumber, WIRE_VARINT)
                out.write(if (value) 1 else 0)
            }
        }

        fun writeTimestamp(fieldNumber: Int, epochMs: Long) {
            if (epochMs <= 0L) return
            val secs = epochMs / 1000L
            val nanos = ((epochMs % 1000L) * 1_000_000L).toInt()
            writeMessage(fieldNumber) {
                writeInt64(1, secs)
                writeInt32(2, nanos)
            }
        }

        fun writeString(fieldNumber: Int, value: String) {
            if (value.isNotEmpty()) {
                val bytes = value.toByteArray(Charsets.UTF_8)
                writeBytes(fieldNumber, bytes)
            }
        }

        fun writeBytes(fieldNumber: Int, bytes: ByteArray) {
            if (bytes.isNotEmpty()) {
                writeTag(fieldNumber, WIRE_BYTES)
                writeVarint(bytes.size.toLong())
                out.write(bytes)
            }
        }

        fun writeMessage(fieldNumber: Int, build: ProtoWriter.() -> Unit) {
            val child = ProtoWriter().apply(build).toByteArray()
            writeTag(fieldNumber, WIRE_BYTES)
            writeVarint(child.size.toLong())
            out.write(child)
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    data class FieldEntry(
        val fieldNumber: Int,
        val wireType: Int,
        val varint: Long = 0L,
        val bytes: ByteArray = EMPTY_BYTES,
        val fixed32: Int = 0,
        val fixed64: Long = 0L
    ) {
        fun asString(): String = String(bytes, Charsets.UTF_8)
        fun asBool(): Boolean = varint != 0L
        fun asInt(): Int = varint.toInt()
        fun asFloat(): Float = java.lang.Float.intBitsToFloat(fixed32)
    }

    class ProtoReader(private val buf: ByteArray) {
        private var pos = 0

        fun readAll(): List<FieldEntry> {
            val list = ArrayList<FieldEntry>()
            while (pos < buf.size) {
                val tag = readRawVarint().toInt()
                val fn = tag ushr 3
                val wt = tag and 0x7
                if (fn <= 0) break
                when (wt) {
                    WIRE_VARINT -> list.add(FieldEntry(fn, wt, varint = readRawVarint()))
                    WIRE_FIXED64 -> {
                        if (pos + 8 > buf.size) break
                        val v = ByteBuffer.wrap(buf, pos, 8).order(ByteOrder.LITTLE_ENDIAN).long
                        pos += 8
                        list.add(FieldEntry(fn, wt, fixed64 = v))
                    }
                    WIRE_BYTES -> {
                        val len = readRawVarint().toInt().coerceAtLeast(0)
                        if (pos + len > buf.size) break
                        val slice = buf.copyOfRange(pos, pos + len)
                        pos += len
                        list.add(FieldEntry(fn, wt, bytes = slice))
                    }
                    WIRE_FIXED32 -> {
                        if (pos + 4 > buf.size) break
                        val v = ByteBuffer.wrap(buf, pos, 4).order(ByteOrder.LITTLE_ENDIAN).int
                        pos += 4
                        list.add(FieldEntry(fn, wt, fixed32 = v))
                    }
                    else -> break
                }
            }
            return list
        }

        private fun readRawVarint(): Long {
            var shift = 0
            var result = 0L
            while (pos < buf.size && shift < 64) {
                val b = buf[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            return result
        }
    }

    private val EMPTY_BYTES = ByteArray(0)

    /** Connect-RPC 5-byte length-prefixed framing: [flags:1][uint32be(len)][payload]. */
    fun encodeConnectEnvelope(payload: ByteArray, flags: Int = 0): ByteArray {
        val out = ByteArray(5 + payload.size)
        out[0] = (flags and 0xFF).toByte()
        out[1] = ((payload.size ushr 24) and 0xFF).toByte()
        out[2] = ((payload.size ushr 16) and 0xFF).toByte()
        out[3] = ((payload.size ushr 8) and 0xFF).toByte()
        out[4] = (payload.size and 0xFF).toByte()
        System.arraycopy(payload, 0, out, 5, payload.size)
        return out
    }

    data class ConnectFrame(val flags: Int, val payload: ByteArray)

    class ConnectStreamDecoder {
        private val buffer = ByteArrayOutputStream()

        fun hasBufferedBytes(): Boolean = buffer.size() > 0

        fun feed(chunk: ByteArray): List<ConnectFrame> {
            if (chunk.isNotEmpty()) buffer.write(chunk)
            val data = buffer.toByteArray()
            var offset = 0
            val frames = ArrayList<ConnectFrame>()
            while (data.size - offset >= 5) {
                val flags = data[offset].toInt() and 0xFF
                val len = ((data[offset + 1].toInt() and 0xFF) shl 24) or
                    ((data[offset + 2].toInt() and 0xFF) shl 16) or
                    ((data[offset + 3].toInt() and 0xFF) shl 8) or
                    (data[offset + 4].toInt() and 0xFF)
                if (len < 0 || data.size - offset - 5 < len) break
                val payload = data.copyOfRange(offset + 5, offset + 5 + len)
                frames.add(ConnectFrame(flags, payload))
                offset += 5 + len
            }
            if (offset > 0) {
                buffer.reset()
                if (offset < data.size) {
                    buffer.write(data, offset, data.size - offset)
                }
            }
            return frames
        }
    }

    fun b64Encode(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    fun b64Decode(b64: String): ByteArray {
        val normalized = b64.trim()
            .replace('-', '+')
            .replace('_', '/')
        if (normalized.isEmpty()) return EMPTY_BYTES
        val pad = when (normalized.length % 4) {
            2 -> "=="
            3 -> "="
            else -> ""
        }
        return Base64.getDecoder().decode(normalized + pad)
    }

    fun decompressGzipIfNeeded(bytes: ByteArray): ByteArray {
        if (bytes.size < 18) return bytes
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        if (b0 != 0x1F || b1 != 0x8B || b2 != 0x08) return bytes
        return try {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { gz ->
                val out = ByteArrayOutputStream()
                val tmp = ByteArray(8192)
                while (true) {
                    val n = gz.read(tmp)
                    if (n <= 0) break
                    out.write(tmp, 0, n)
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            bytes
        }
    }
}

/**
 * Exact Google JSPB (`application/json+protobuf`) encoder/decoder verified from boq_base.js / boq_app.js:
 * - Standard proto fields map 1-based tag `N` -> 0-based JSON array index `N - 1`.
 * - Proto `bytes` encode/decode as standard Base64 strings.
 * - Proto `map<string, string>` encodes/decodes as array of `[key, value]` tuples.
 * - Streaming responses (`_.Cja`) arrive as nested JSON array `[ [msg1, msg2, ...], [status] ]`.
 */
object BoqJspbCodec {

    data class ProxyResponseData(
        val payload: ByteArray,
        val headers: Map<String, String>
    )

    data class MeshSessionData(
        val sessionId: String,
        val stunServers: List<String>,
        val turnServers: List<String>,
        val signalingTimeoutMs: Long
    )

    data class SignalingMessageData(
        val sessionId: String,
        val payload: String,
        val createdSeconds: Long,
        val createdNanos: Int
    )

    data class RpcStatusError(
        val code: Int,
        val message: String,
        val reason: String = ""
    )

    fun encodeListInstancesRequest(): String = "[]"

    /**
     * `_.mr`: 1=instanceId, 2=rpcPath, 3=payload(bytes), 4=headers(map<string,string>)
     */
    fun encodeProxyCommandRequest(
        instanceUuid: String,
        rpcPath: String,
        payload: ByteArray,
        headers: Map<String, String> = emptyMap()
    ): String {
        val arr = JSONArray()
        arr.put(instanceUuid)
        arr.put(rpcPath)
        arr.put(WireCodec.b64Encode(payload))
        if (headers.isNotEmpty()) {
            val mapArr = JSONArray()
            for ((k, v) in headers) {
                mapArr.put(JSONArray().apply { put(k); put(v) })
            }
            arr.put(mapArr)
        }
        return arr.toString()
    }

    /**
     * `_.rr`: 1=targetInstanceId, 2=clientInstanceId, 3=publicKeyPem
     */
    fun encodeInitiateMeshSessionRequest(
        targetInstanceId: String,
        clientInstanceId: String,
        publicKeyPem: String
    ): String {
        return JSONArray().apply {
            put(targetInstanceId)
            put(clientInstanceId)
            put(publicKeyPem)
        }.toString()
    }

    /**
     * `_.ms`: 1=sessionId, 2=payload, 3=messageId, 4=senderId("frontend"), 5=recipientId, 6=payloadType
     */
    fun encodeSendSignalingMessageRequest(
        sessionId: String,
        payloadJson: String,
        messageId: String,
        recipientId: String,
        payloadType: String,
        senderId: String = "frontend"
    ): String {
        return JSONArray().apply {
            put(sessionId)
            put(payloadJson)
            put(messageId)
            put(senderId)
            put(recipientId)
            put(payloadType)
        }.toString()
    }

    /**
     * `_.ur`: 1=sessionId, 2=Timestamp([seconds, nanos])
     */
    fun encodePollSignalingMessagesRequest(
        sessionId: String,
        minCreateSeconds: Long? = null,
        minCreateNanos: Int? = null
    ): String {
        return JSONArray().apply {
            put(sessionId)
            if (minCreateSeconds != null && minCreateNanos != null) {
                put(JSONArray().apply {
                    put(minCreateSeconds.toString())
                    put(minCreateNanos)
                })
            }
        }.toString()
    }

    fun decodeListInstancesResponse(jsonStr: String): List<RemoteInstance> {
        val root = JSONArray(jsonStr)
        val instancesArr = root.optJSONArray(0) ?: return emptyList()
        val result = ArrayList<RemoteInstance>(instancesArr.length())
        for (i in 0 until instancesArr.length()) {
            val item = instancesArr.optJSONArray(i) ?: continue
            val uuid = item.optString(0, "")
            if (uuid.isBlank()) continue
            val meta = item.optJSONArray(1)
            val name = meta?.optString(0, "")?.takeIf { it.isNotBlank() } ?: "Antigravity Host"
            val version = meta?.optString(1, "") ?: ""
            val supportsChunking = meta?.optInt(2, 0) == 1 || meta?.optBoolean(2, false) == true
            val statusCode = item.optInt(2, 0)
            val ts = item.optJSONArray(3)
            val sec = ts?.optString(0, "0")?.toLongOrNull() ?: ts?.optLong(0, 0L) ?: 0L
            val nanos = ts?.optLong(1, 0L) ?: 0L
            result.add(
                RemoteInstance(
                    uuid = uuid,
                    name = name,
                    version = version,
                    supportsChunking = supportsChunking,
                    statusCode = statusCode,
                    statusLastUpdatedMs = sec * 1000L + nanos / 1_000_000L
                )
            )
        }
        return result
    }

    fun decodeProxyResponseArray(arr: JSONArray): ProxyResponseData {
        val payloadStr = arr.optString(0, "")
        val rawBytes = if (payloadStr.isEmpty()) ByteArray(0) else WireCodec.b64Decode(payloadStr)
        val payloadBytes = WireCodec.decompressGzipIfNeeded(rawBytes)
        val headers = LinkedHashMap<String, String>()
        val hdrArr = arr.optJSONArray(1)
        if (hdrArr != null) {
            for (i in 0 until hdrArr.length()) {
                val entry = hdrArr.optJSONArray(i) ?: continue
                val k = entry.optString(0, "")
                val v = entry.optString(1, "")
                if (k.isNotEmpty()) headers[k] = v
            }
        }
        return ProxyResponseData(payload = payloadBytes, headers = headers)
    }

    fun decodeProxyCommandResponse(jsonStr: String): ProxyResponseData {
        return decodeProxyResponseArray(JSONArray(jsonStr))
    }

    fun decodeInitiateMeshSessionResponse(jsonStr: String): MeshSessionData {
        val root = JSONArray(jsonStr)
        val sessionId = root.optString(0, "")
        val stunList = ArrayList<String>()
        root.optJSONArray(1)?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i, "").takeIf { it.isNotBlank() }?.let { stunList.add(it) }
            }
        }
        val turnList = ArrayList<String>()
        root.optJSONArray(2)?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i, "").takeIf { it.isNotBlank() }?.let { turnList.add(it) }
            }
        }
        val timeoutRaw = root.opt(3)
        val timeoutMs = when (timeoutRaw) {
            is Number -> timeoutRaw.toLong()
            is String -> timeoutRaw.toLongOrNull() ?: 15_000L
            else -> 15_000L
        }
        return MeshSessionData(
            sessionId = sessionId,
            stunServers = stunList,
            turnServers = turnList,
            signalingTimeoutMs = timeoutMs
        )
    }

    fun decodePollSignalingMessagesResponse(jsonStr: String): List<SignalingMessageData> {
        val root = JSONArray(jsonStr)
        val msgs = root.optJSONArray(0) ?: return emptyList()
        val result = ArrayList<SignalingMessageData>(msgs.length())
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONArray(i) ?: continue
            val sid = m.optString(0, "")
            val payload = m.optString(1, "")
            val ts = m.optJSONArray(2)
            val sec = ts?.optString(0, "0")?.toLongOrNull() ?: ts?.optLong(0, 0L) ?: 0L
            val nanos = ts?.optInt(1, 0) ?: 0
            result.add(SignalingMessageData(sid, payload, sec, nanos))
        }
        return result
    }

    fun decodeRpcStatusError(jsonStr: String): RpcStatusError? {
        return try {
            val arr = JSONArray(jsonStr)
            val code = arr.optInt(0, -1)
            val message = arr.optString(1, "")
            if (code < 0 && message.isEmpty()) return null
            var reason = ""
            val details = arr.optJSONArray(2)
            if (details != null) {
                for (i in 0 until details.length()) {
                    val d = details.optJSONArray(i) ?: continue
                    val inner = d.optJSONArray(1)
                    if (inner != null && inner.length() > 0) {
                        reason = inner.optString(0, "")
                        if (reason.isNotBlank()) break
                    }
                }
            }
            RpcStatusError(code = code, message = message, reason = reason)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Incremental parser for Google Boq server-streaming JSPB (_.Cja).
     * Extracts each complete JSON element inside the messages and status arrays as chunks arrive.
     */
    class BoqStreamParser {
        private enum class State {
            WAIT_OUTER_OPEN,
            WAIT_MESSAGES_OR_STATUS,
            IN_MESSAGES_ARRAY,
            WAIT_AFTER_MESSAGES,
            IN_STATUS_ELEMENT,
            DONE
        }

        private var state = State.WAIT_OUTER_OPEN
        private var inString = false
        private var escaped = false
        private var depth = 0
        private val currentElement = StringBuilder()

        sealed class Event {
            data class Message(val response: ProxyResponseData) : Event()
            data class Status(val error: RpcStatusError) : Event()
        }

        fun feed(text: String): List<Event> {
            val events = ArrayList<Event>()
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                when (state) {
                    State.WAIT_OUTER_OPEN -> {
                        if (!ch.isWhitespace()) {
                            if (ch == '[') state = State.WAIT_MESSAGES_OR_STATUS
                        }
                    }
                    State.WAIT_MESSAGES_OR_STATUS -> {
                        if (!ch.isWhitespace()) {
                            when (ch) {
                                '[' -> {
                                    state = State.IN_MESSAGES_ARRAY
                                    depth = 0
                                    inString = false
                                    escaped = false
                                    currentElement.setLength(0)
                                }
                                ',', 'n', 'u', 'l' -> {
                                    // Handle `[null,[status]]` -> skip until inner `,` then expect status
                                    if (ch == ',') state = State.IN_STATUS_ELEMENT
                                }
                                ']' -> state = State.DONE
                            }
                        }
                    }
                    State.IN_MESSAGES_ARRAY -> {
                        if (depth == 0) {
                            when {
                                ch.isWhitespace() || ch == ',' -> Unit
                                ch == ']' -> state = State.WAIT_AFTER_MESSAGES
                                ch == '[' -> {
                                    depth = 1
                                    inString = false
                                    escaped = false
                                    currentElement.setLength(0)
                                    currentElement.append(ch)
                                }
                            }
                        } else {
                            currentElement.append(ch)
                            if (inString) {
                                if (escaped) {
                                    escaped = false
                                } else if (ch == '\\') {
                                    escaped = true
                                } else if (ch == '"') {
                                    inString = false
                                }
                            } else {
                                when (ch) {
                                    '"' -> inString = true
                                    '[', '{' -> depth++
                                    ']', '}' -> {
                                        depth--
                                        if (depth == 0) {
                                            val raw = currentElement.toString()
                                            currentElement.setLength(0)
                                            events.add(Event.Message(decodeProxyCommandResponse(raw)))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    State.WAIT_AFTER_MESSAGES -> {
                        if (!ch.isWhitespace()) {
                            when (ch) {
                                ',' -> {
                                    state = State.IN_STATUS_ELEMENT
                                    depth = 0
                                    inString = false
                                    escaped = false
                                    currentElement.setLength(0)
                                }
                                ']' -> state = State.DONE
                            }
                        }
                    }
                    State.IN_STATUS_ELEMENT -> {
                        if (depth == 0) {
                            when {
                                ch.isWhitespace() -> Unit
                                ch == ']' -> state = State.DONE
                                ch == '[' -> {
                                    depth = 1
                                    inString = false
                                    escaped = false
                                    currentElement.setLength(0)
                                    currentElement.append(ch)
                                }
                            }
                        } else {
                            currentElement.append(ch)
                            if (inString) {
                                if (escaped) escaped = false
                                else if (ch == '\\') escaped = true
                                else if (ch == '"') inString = false
                            } else {
                                when (ch) {
                                    '"' -> inString = true
                                    '[', '{' -> depth++
                                    ']', '}' -> {
                                        depth--
                                        if (depth == 0) {
                                            val raw = currentElement.toString()
                                            currentElement.setLength(0)
                                            decodeRpcStatusError(raw)?.let { events.add(Event.Status(it)) }
                                            state = State.DONE
                                        }
                                    }
                                }
                            }
                        }
                    }
                    State.DONE -> Unit
                }
                i++
            }
            return events
        }
    }
}
