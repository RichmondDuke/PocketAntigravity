package com.agyclient.app.crypto

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.UUID

/**
 * Manages the persistent ECDSA P-256 identity and implements exact DTLS channel-bound
 * challenge signing verified against Antigravity `boq_app.js` (`W3f`/`P2f`) and
 * `language_server.exe` (`want 64` raw P1363 `(r || s)` signature).
 */
class MeshKeyManager(context: Context? = null) {

    private val prefs = context?.getSharedPreferences("agy_mesh_identity", Context.MODE_PRIVATE)

    @Volatile
    private var cachedKeyPair: KeyPair? = null

    @Volatile
    private var cachedClientId: String? = null

    @Synchronized
    fun getOrCreateClientInstanceId(): String {
        cachedClientId?.let { return it }
        val saved = prefs?.getString("client_instance_id", null)
        if (!saved.isNullOrBlank()) {
            cachedClientId = saved
            return saved
        }
        val generated = "frontend-${UUID.randomUUID()}"
        prefs?.edit()?.putString("client_instance_id", generated)?.apply()
        cachedClientId = generated
        return generated
    }

    @Synchronized
    fun getOrCreateKeyPair(): KeyPair {
        cachedKeyPair?.let { return it }
        val privB64 = prefs?.getString("ec_priv_pkcs8", null)
        val pubB64 = prefs?.getString("ec_pub_spki", null)
        if (!privB64.isNullOrBlank() && !pubB64.isNullOrBlank()) {
            try {
                val kf = KeyFactory.getInstance("EC")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(privB64)))
                val pub = kf.generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(pubB64)))
                return KeyPair(pub, priv).also { cachedKeyPair = it }
            } catch (_: Exception) {
                // Regenerate if persisted key was corrupted
            }
        }
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()
        prefs?.edit()
            ?.putString("ec_priv_pkcs8", Base64.getEncoder().encodeToString(kp.private.encoded))
            ?.putString("ec_pub_spki", Base64.getEncoder().encodeToString(kp.public.encoded))
            ?.apply()
        cachedKeyPair = kp
        return kp
    }

    fun getPublicKeyPem(): String {
        val spki = getOrCreateKeyPair().public.encoded
        val b64 = Base64.getEncoder().encodeToString(spki)
        val lines = b64.chunked(64).joinToString("\n")
        return "-----BEGIN PUBLIC KEY-----\n$lines\n-----END PUBLIC KEY-----"
    }

    fun signChannelBindingChallenge(
        challengeBytes: ByteArray,
        localSdp: String,
        remoteSdp: String
    ): String {
        val signedPayload = buildCanonicalBindingPayload(
            challengeBytes = challengeBytes,
            localFingerprint = extractDtlsFingerprint(localSdp),
            remoteFingerprint = extractDtlsFingerprint(remoteSdp)
        )
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(getOrCreateKeyPair().private)
        sig.update(signedPayload)
        val derSignature = sig.sign()
        val rawP1363 = derToP1363(derSignature)
        return Base64.getEncoder().encodeToString(rawP1363)
    }

    companion object {
        private val SHA256_FINGERPRINT_HEX = Regex("^[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){31}$")

        /**
         * Port of `P2f` in `boq_app.js`:
         * Extracts `a=fingerprint:sha-256 XX:YY:...`, rejects non-sha-256 or conflicting attributes,
         * normalizes to `"sha-256 <64-lowercase-hex>"`.
         */
        fun extractDtlsFingerprint(sdp: String): String {
            var found: String? = null
            val lines = sdp.split("\n")
            for (idx in lines.indices) {
                var line = lines[idx]
                if (idx < lines.size - 1 && line.endsWith("\r")) {
                    line = line.dropLast(1)
                }
                require(!line.contains('\r')) { "malformed DTLS fingerprint in SDP: bare CR" }
                if (line == "a=fingerprint" || line.indexOf("a=fingerprint", startIndex = 1) != -1) {
                    throw IllegalArgumentException("malformed DTLS fingerprint in SDP: $line")
                }
                if (!line.startsWith("a=fingerprint:")) continue
                val rest = line.substring(14)
                val spaceIdx = rest.indexOf(' ')
                require(spaceIdx > 0) { "malformed DTLS fingerprint attribute: $rest" }
                val alg = rest.substring(0, spaceIdx)
                val hex = rest.substring(spaceIdx + 1)
                require(alg.equals("sha-256", ignoreCase = true)) {
                    "unsupported DTLS hash algorithm: $alg"
                }
                require(SHA256_FINGERPRINT_HEX.matches(hex)) {
                    "malformed DTLS sha-256 hex: $hex"
                }
                val normalized = "sha-256 ${hex.replace(":", "").lowercase()}"
                if (found == null) {
                    found = normalized
                } else if (found != normalized) {
                    throw IllegalArgumentException("SDP carries conflicting a=fingerprint attributes")
                }
            }
            return found ?: throw IllegalArgumentException("no a=fingerprint attribute found in SDP")
        }

        /**
         * Exact `W3f` length-prefixed payload:
         * `pair = len32be(min(fpA, fpB)) + min + len32be(max) + max`
         * `payload = len32be(challenge) + challenge + len32be(pair) + pair`
         */
        fun buildCanonicalBindingPayload(
            challengeBytes: ByteArray,
            localFingerprint: String,
            remoteFingerprint: String
        ): ByteArray {
            val (first, second) = if (localFingerprint <= remoteFingerprint) {
                localFingerprint to remoteFingerprint
            } else {
                remoteFingerprint to localFingerprint
            }
            val firstBytes = first.toByteArray(Charsets.UTF_8)
            val secondBytes = second.toByteArray(Charsets.UTF_8)
            val pairBuf = ByteBuffer.allocate(8 + firstBytes.size + secondBytes.size)
                .order(ByteOrder.BIG_ENDIAN)
                .putInt(firstBytes.size).put(firstBytes)
                .putInt(secondBytes.size).put(secondBytes)
                .array()
            return ByteBuffer.allocate(8 + challengeBytes.size + pairBuf.size)
                .order(ByteOrder.BIG_ENDIAN)
                .putInt(challengeBytes.size).put(challengeBytes)
                .putInt(pairBuf.size).put(pairBuf)
                .array()
        }

        /**
         * Converts ASN.1 DER ECDSA signature (`30 len 02 rLen R 02 sLen S`)
         * to WebCrypto / Go-expected 64-byte IEEE P1363 `(r[32] || s[32])`.
         */
        fun derToP1363(der: ByteArray, componentSize: Int = 32): ByteArray {
            require(der.size >= 8 && der[0] == 0x30.toByte()) { "Invalid DER ECDSA signature" }
            var idx = 1
            val seqLenByte = der[idx++].toInt() and 0xFF
            if ((seqLenByte and 0x80) != 0) {
                idx += (seqLenByte and 0x7F)
            }
            require(der[idx++] == 0x02.toByte()) { "Expected INTEGER for r" }
            val rLen = der[idx++].toInt() and 0xFF
            val rBytes = der.copyOfRange(idx, idx + rLen)
            idx += rLen
            require(der[idx++] == 0x02.toByte()) { "Expected INTEGER for s" }
            val sLen = der[idx++].toInt() and 0xFF
            val sBytes = der.copyOfRange(idx, idx + sLen)

            val out = ByteArray(componentSize * 2)
            copyUnsignedInt(rBytes, out, 0, componentSize)
            copyUnsignedInt(sBytes, out, componentSize, componentSize)
            return out
        }

        private fun copyUnsignedInt(src: ByteArray, dst: ByteArray, dstOffset: Int, size: Int) {
            var start = 0
            while (start < src.size && src[start] == 0.toByte()) start++
            val sigLen = src.size - start
            require(sigLen <= size) { "ECDSA integer exceeds $size bytes: $sigLen" }
            System.arraycopy(src, start, dst, dstOffset + (size - sigLen), sigLen)
        }
    }
}
