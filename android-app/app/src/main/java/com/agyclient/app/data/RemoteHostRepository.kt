package com.agyclient.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

class RemoteHostRepository(context: Context) {
    private val prefs = context.getSharedPreferences("agy_remote_hosts", Context.MODE_PRIVATE)

    fun loadHosts(): List<RemoteHost> {
        val raw = prefs.getString(KEY_HOSTS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<RemoteHost>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val url = obj.optString("url", "").trim()
                if (url.isEmpty()) continue
                val lastUsed = when {
                    obj.has("lastUsedMs") -> obj.optLong("lastUsedMs", 0L)
                    else -> obj.optLong("lastOpenedAt", 0L)
                }
                list.add(
                    RemoteHost(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        name = obj.optString("name", "Antigravity"),
                        url = url,
                        lastUsedMs = lastUsed,
                        preferredEmail = obj.optString("preferredEmail", "")
                    )
                )
            }
            list.sortedByDescending { it.lastUsedMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveHost(host: RemoteHost): List<RemoteHost> {
        val current = loadHosts().filterNot { it.id == host.id }.toMutableList()
        current.add(0, host)
        persistHosts(current)
        return current
    }

    fun removeHost(id: String): List<RemoteHost> {
        val next = loadHosts().filterNot { it.id == id }
        persistHosts(next)
        return next
    }

    fun hasCustomSnippets(): Boolean = !prefs.getString(KEY_SNIPPETS, null).isNullOrBlank()

    fun loadSnippets(): List<String> {
        val raw = prefs.getString(KEY_SNIPPETS, null)
        if (raw.isNullOrBlank()) return defaultSnippets()
        return try {
            val arr = JSONArray(raw)
            val list = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            list.ifEmpty { defaultSnippets() }
        } catch (_: Exception) {
            defaultSnippets()
        }
    }

    fun saveSnippets(snippets: List<String>): List<String> {
        val cleaned = snippets.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        prefs.edit().putString(KEY_SNIPPETS, JSONArray(cleaned).toString()).apply()
        return cleaned
    }

    fun parseRemoteLink(rawInput: String): ParsedRemoteLink? =
        Companion.parseRemoteLink(rawInput)

    private fun persistHosts(hosts: List<RemoteHost>) {
        val arr = JSONArray()
        for (h in hosts) {
            arr.put(
                JSONObject().apply {
                    put("id", h.id)
                    put("name", h.name)
                    put("url", h.url)
                    put("lastUsedMs", h.lastUsedMs)
                    if (h.preferredEmail.isNotBlank()) put("preferredEmail", h.preferredEmail)
                }
            )
        }
        prefs.edit().putString(KEY_HOSTS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_HOSTS = "remote_hosts_v1"
        private const val KEY_SNIPPETS = "quick_snippets_v1"
        const val OFFICIAL_DASHBOARD_URL = "https://antigravity.google.com"

        private val INSTANCE_UUID_REGEX = Regex(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(-[a-zA-Z0-9]+)?$"
        )

        val DEFAULT_SNIPPETS = listOf(
            "继续",
            "请检查修改并运行测试",
            "总结当前进度与剩余问题",
            "只看报错原因并给出最小修复"
        )

        fun defaultSnippets(en: Boolean = com.agyclient.app.i18n.AppI18n.isEnglish): List<String> = if (en) {
            listOf(
                "Continue",
                "Review the changes and run tests",
                "Summarize progress and remaining issues",
                "Focus on the error root cause and give a minimal fix"
            )
        } else {
            DEFAULT_SNIPPETS
        }

        fun parseRemoteLink(rawInput: String): ParsedRemoteLink? =
            parseRemoteLinkInternal(rawInput, depth = 0, inheritedEmail = null)

        private fun parseRemoteLinkInternal(
            rawInput: String,
            depth: Int,
            inheritedEmail: String?
        ): ParsedRemoteLink? {
            if (depth > 3) return null
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return null

            if (INSTANCE_UUID_REGEX.matches(trimmed)) {
                return ParsedRemoteLink(
                    originalUrl = "$OFFICIAL_DASHBOARD_URL/r/$trimmed",
                    baseOrigin = OFFICIAL_DASHBOARD_URL,
                    instanceId = trimmed,
                    suggestedName = if (com.agyclient.app.i18n.AppI18n.isEnglish) {
                        "Desktop ${trimmed.take(8)}"
                    } else {
                        "桌面 ${trimmed.take(8)}"
                    },
                    emailHint = inheritedEmail
                )
            }

            val withScheme = when {
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("antigravity.google", ignoreCase = true) ||
                    trimmed.startsWith("cloudcode-pa.googleapis.com", ignoreCase = true) ||
                    trimmed.startsWith("accounts.google.com", ignoreCase = true) -> "https://$trimmed"
                else -> return null
            }

            return try {
                val uri = URI(withScheme)
                val host = (uri.host ?: "").lowercase()
                val queryParams = parseRawQuery(uri.rawQuery)
                val foundEmail = (queryParams["Email"]
                    ?: queryParams["email"]
                    ?: queryParams["login_hint"])
                    ?.trim()
                    ?.takeIf { it.contains("@") }
                    ?: inheritedEmail

                if (host == "accounts.google.com" || host.endsWith(".accounts.google.com")) {
                    val targetContinue = queryParams["continue"]
                        ?: queryParams["url"]
                        ?: queryParams["next"]
                        ?: queryParams["redirect_uri"]
                        ?: return null
                    return parseRemoteLinkInternal(
                        rawInput = targetContinue,
                        depth = depth + 1,
                        inheritedEmail = foundEmail
                    )
                }

                val validHost = host == "antigravity.google.com" ||
                    host.endsWith(".antigravity.google.com") ||
                    host == "antigravity.google" ||
                    host.endsWith(".antigravity.google") ||
                    host == "cloudcode-pa.googleapis.com"
                if (!validHost) return null

                val scheme = (uri.scheme ?: "https").lowercase()
                val portPart = if (uri.port > 0) ":${uri.port}" else ""
                val baseOrigin = "$scheme://$host$portPart"

                val segs = (uri.path ?: "").split("/").filter { it.isNotEmpty() }
                val rIdx = segs.indexOf("r")
                val instanceId = if (rIdx >= 0 && rIdx + 1 < segs.size) {
                    segs[rIdx + 1].takeIf { it.isNotBlank() }
                } else {
                    null
                }
                val suggestedName = if (!instanceId.isNullOrBlank()) {
                    if (com.agyclient.app.i18n.AppI18n.isEnglish) "Desktop ${instanceId.take(8)}" else "桌面 ${instanceId.take(8)}"
                } else {
                    if (com.agyclient.app.i18n.AppI18n.isEnglish) "Antigravity Console" else "Antigravity 官方控制台"
                }
                ParsedRemoteLink(
                    originalUrl = withScheme,
                    baseOrigin = baseOrigin,
                    instanceId = instanceId,
                    suggestedName = suggestedName,
                    emailHint = foundEmail
                )
            } catch (_: Exception) {
                null
            }
        }

        private fun parseRawQuery(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (part in rawQuery.split("&")) {
                val eq = part.indexOf('=')
                if (eq > 0) {
                    val key = runCatching {
                        java.net.URLDecoder.decode(part.substring(0, eq), "UTF-8")
                    }.getOrDefault(part.substring(0, eq))
                    val value = runCatching {
                        java.net.URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                    }.getOrDefault(part.substring(eq + 1))
                    if (key.isNotBlank() && !out.containsKey(key)) {
                        out[key] = value
                    }
                }
            }
            return out
        }
    }
}
