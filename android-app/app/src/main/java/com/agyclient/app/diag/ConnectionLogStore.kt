package com.agyclient.app.diag

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.agyclient.app.data.AuthSession
import com.agyclient.app.data.RemoteHost
import com.agyclient.app.data.TransportKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ConnectionLogLevel {
    INFO,
    WARN,
    ERROR
}

data class ConnectionLogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: ConnectionLogLevel,
    val tag: String,
    val message: String
)

/**
 * Thread-safe in-memory connection & protocol diagnostics ring buffer with automatic
 * credential redaction so users can safely copy or export logs when troubleshooting slow
 * connections or stalled conversation loading.
 */
object ConnectionLogStore {

    private const val MAX_ENTRIES = 600
    private val lock = Any()
    private val entriesBuffer = ArrayDeque<ConnectionLogEntry>(MAX_ENTRIES)
    private var nextId = 1L

    private val _entries = MutableStateFlow<List<ConnectionLogEntry>>(emptyList())
    val entries: StateFlow<List<ConnectionLogEntry>> = _entries.asStateFlow()

    fun info(tag: String, message: String) = append(ConnectionLogLevel.INFO, tag, message)

    fun warn(tag: String, message: String) = append(ConnectionLogLevel.WARN, tag, message)

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        val full = if (throwable != null) {
            val detail = throwable.message?.takeIf { it.isNotBlank() } ?: throwable.javaClass.simpleName
            "$message (${throwable.javaClass.simpleName}: $detail)"
        } else {
            message
        }
        append(ConnectionLogLevel.ERROR, tag, full)
    }

    fun clear() {
        synchronized(lock) {
            entriesBuffer.clear()
            _entries.value = emptyList()
        }
    }

    private fun append(level: ConnectionLogLevel, tag: String, rawMessage: String) {
        val sanitized = redactSecrets(rawMessage.trim())
        val entry = ConnectionLogEntry(
            id = synchronized(lock) { nextId++ },
            timestampMs = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = sanitized
        )
        synchronized(lock) {
            if (entriesBuffer.size >= MAX_ENTRIES) {
                entriesBuffer.removeFirst()
            }
            entriesBuffer.addLast(entry)
            _entries.value = entriesBuffer.toList()
        }
    }

    fun redactSecrets(input: String): String {
        if (input.isEmpty()) return input
        var out = input
        out = out.replace(Regex("(Bearer\\s+)[A-Za-z0-9._~+/-]+=*", RegexOption.IGNORE_CASE), "$1[REDACTED]")
        out = out.replace(Regex("ya29\\.[A-Za-z0-9._-]+"), "ya29.[REDACTED]")
        out = out.replace(Regex("1//[A-Za-z0-9._-]+"), "1//[REDACTED]")
        out = out.replace(Regex("(SAPISID=)[^;\\s]+", RegexOption.IGNORE_CASE), "$1[REDACTED]")
        out = out.replace(Regex("(SAPISIDHASH\\s+)[^\\s]+", RegexOption.IGNORE_CASE), "$1[REDACTED]")
        out = out.replace(Regex("(Cookie:\\s*)[^\\r\\n]+", RegexOption.IGNORE_CASE), "$1[REDACTED]")
        return out
    }

    fun describeActiveNetwork(context: Context): String {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return "none (no active network)"
            val caps = cm.getNetworkCapabilities(net) ?: return "unknown (no capabilities)"
            val transports = buildList {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("WIFI")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("CELLULAR")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("ETHERNET")
            }.ifEmpty { listOf("OTHER") }.joinToString("+")
            val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val metered = cm.isActiveNetworkMetered
            "$transports | internet=$internet | validated=$validated | metered=$metered"
        }.getOrElse { "unavailable (${it.javaClass.simpleName})" }
    }

    fun buildExportText(
        context: Context,
        authSession: AuthSession,
        activeHost: RemoteHost?,
        transportKind: TransportKind,
        boqBaseUrl: String
    ): String {
        val snapshot = synchronized(lock) { entriesBuffer.toList() }
        val fullFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val lineFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        val now = System.currentTimeMillis()
        val ttlSec = if (authSession.expiresAtMs > 0L) (authSession.expiresAtMs - now) / 1000L else null

        return buildString {
            appendLine("=== PocketAntigravity 连接诊断日志 ===")
            appendLine("Exported: ${fullFmt.format(Date(now))}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
            appendLine("Network: ${describeActiveNetwork(context)}")
            appendLine(
                "Auth: mode=${authSession.mode.name}, email=${authSession.email.ifBlank { "<none>" }}, " +
                    "usable=${authSession.hasUsableCredential()}, tokenLen=${authSession.accessToken.length}, " +
                    "hasRefresh=${authSession.refreshToken.isNotBlank()}, ttlSec=${ttlSec ?: "n/a"}"
            )
            appendLine("BoqOrigin: $boqBaseUrl")
            appendLine(
                "ActiveHost: ${activeHost?.name ?: "<none>"} | uuid=${activeHost?.id ?: "<none>"} | " +
                    "transport=${transportKind.name}"
            )
            appendLine("TotalEntries: ${snapshot.size}")
            appendLine("--- Log Timeline ---")
            for (item in snapshot) {
                val lvl = when (item.level) {
                    ConnectionLogLevel.INFO -> "I"
                    ConnectionLogLevel.WARN -> "W"
                    ConnectionLogLevel.ERROR -> "E"
                }
                appendLine("${lineFmt.format(Date(item.timestampMs))} [$lvl/${item.tag}] ${item.message}")
            }
        }
    }
}
