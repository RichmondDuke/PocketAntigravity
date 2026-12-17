package com.agyclient.app.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JVM helper for serializing and manipulating a multi-account [AuthSession] vault.
 */
object AccountVaultCodec {

    fun serialize(accounts: List<AuthSession>): String {
        val arr = JSONArray()
        for (s in accounts) {
            if (s.mode == AuthMode.NONE) continue
            arr.put(
                JSONObject().apply {
                    put("email", s.email)
                    put("displayName", s.displayName)
                    put("mode", s.mode.name)
                    put("accessToken", s.accessToken)
                    put("refreshToken", s.refreshToken)
                    put("expiresAtMs", s.expiresAtMs)
                    put("sapisid", s.sapisid)
                    put("sessionIndex", s.sessionIndex)
                    put("cookieHeader", s.cookieHeader)
                    put("originUrl", s.originUrl)
                    put("statusNote", s.statusNote)
                }
            )
        }
        return arr.toString()
    }

    fun deserialize(raw: String?): List<AuthSession> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<AuthSession>(arr.length())
        val seenKeys = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val modeName = o.optString("mode", AuthMode.NONE.name)
            val mode = runCatching { AuthMode.valueOf(modeName) }.getOrDefault(AuthMode.NONE)
            if (mode == AuthMode.NONE) continue
            val s = AuthSession(
                email = o.optString("email", ""),
                displayName = o.optString("displayName", ""),
                mode = mode,
                accessToken = o.optString("accessToken", ""),
                refreshToken = o.optString("refreshToken", ""),
                expiresAtMs = o.optLong("expiresAtMs", 0L),
                sapisid = o.optString("sapisid", ""),
                sessionIndex = o.optString("sessionIndex", "0"),
                cookieHeader = o.optString("cookieHeader", ""),
                originUrl = o.optString("originUrl", "https://antigravity.google.com"),
                statusNote = o.optString("statusNote", "")
            )
            if (seenKeys.add(s.accountKey())) {
                out.add(s)
            }
        }
        return out
    }

    fun upsert(accounts: List<AuthSession>, item: AuthSession): List<AuthSession> {
        if (item.mode == AuthMode.NONE) return accounts
        val key = item.accountKey()
        val next = ArrayList<AuthSession>(accounts.size + 1)
        next.add(item)
        for (existing in accounts) {
            if (existing.accountKey() != key) {
                next.add(existing)
            }
        }
        return next
    }

    fun remove(accounts: List<AuthSession>, accountKey: String): List<AuthSession> =
        accounts.filterNot { it.accountKey() == accountKey }

    fun findByEmail(accounts: List<AuthSession>, email: String): AuthSession? {
        val clean = email.trim().lowercase()
        if (clean.isBlank()) return null
        return accounts.firstOrNull { it.email.trim().lowercase() == clean }
    }
}
