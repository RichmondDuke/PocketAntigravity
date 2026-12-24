package com.agyclient.app.protocol

import com.agyclient.app.data.ApprovalRiskClassification
import com.agyclient.app.data.ApprovalRiskLevel
import com.agyclient.app.data.PendingInteraction
import com.agyclient.app.data.RemoteInstance
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

/**
 * Matches rotated Desktop Cloud Relay instance UUIDs belonging to the same physical machine
 * (e.g. `mbp01a2b3c-dark-ray` -> `mbp01a2b3c-bright-sky`) while isolating generic display names.
 */
object RelayInstanceMatcher {
    private val GENERIC_MACHINE_PREFIXES = setOf(
        "antigravity", "localhost", "macbook", "desktop", "workspace"
    )

    fun hasRelayMachineSlug(rawName: String): Boolean {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val parts = trimmed.lowercase().split('-').filter { it.isNotEmpty() }
        if (parts.size < 3) return false
        val leading = parts.dropLast(2).joinToString("-")
        return leading.length >= 6 && leading !in GENERIC_MACHINE_PREFIXES
    }

    fun sameHostFamily(lhs: String, rhs: String): Boolean {
        val a = lhs.trim().lowercase()
        val b = rhs.trim().lowercase()
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true

        val aParts = a.split('-').filter { it.isNotEmpty() }
        val bParts = b.split('-').filter { it.isNotEmpty() }
        if (aParts.isEmpty() || bParts.isEmpty()) return false

        val common = ArrayList<String>()
        for (i in 0 until minOf(aParts.size, bParts.size)) {
            if (aParts[i] == bParts[i]) common.add(aParts[i]) else break
        }
        if (common.size >= 2 && common.joinToString("-").length >= 7) {
            return true
        }
        val first = common.firstOrNull()
        return common.size == 1 && first != null && first.length >= 8 && first !in GENERIC_MACHINE_PREFIXES
    }

    fun matchesRotatedFamily(
        candidate: RemoteInstance,
        referenceUuid: String,
        referenceName: String
    ): Boolean {
        val candName = candidate.name.trim()
        val refName = referenceName.trim()
        if (candName.isEmpty() || refName.isEmpty()) return false
        val sameExactName = candName.equals(refName, ignoreCase = true)
        if (sameExactName && candidate.uuid != referenceUuid && !hasRelayMachineSlug(refName)) {
            return false
        }
        return sameHostFamily(candName, refName)
    }

    fun resolveReachableInstance(
        instances: List<RemoteInstance>,
        targetUuid: String?,
        targetName: String?
    ): RemoteInstance? {
        if (instances.isEmpty()) return null
        val trimmedUuid = targetUuid?.trim().orEmpty()
        val trimmedName = targetName?.trim().orEmpty()

        if (trimmedUuid.isNotEmpty()) {
            val exact = instances.firstOrNull { it.uuid == trimmedUuid }
            if (exact != null) {
                if (exact.isOnline) return exact
                val exactName = exact.name.trim()
                if (exactName.isNotEmpty()) {
                    instances.firstOrNull {
                        it.uuid != exact.uuid && it.isOnline && matchesRotatedFamily(it, exact.uuid, exactName)
                    }?.let { return it }
                }
                if (trimmedName.isNotEmpty() && !trimmedName.equals(exactName, ignoreCase = true)) {
                    instances.firstOrNull {
                        it.uuid != exact.uuid && it.isOnline && matchesRotatedFamily(it, exact.uuid, trimmedName)
                    }?.let { return it }
                }
                return null
            }
        }

        if (trimmedName.isNotEmpty()) {
            instances.firstOrNull { it.name.equals(trimmedName, ignoreCase = true) && it.isOnline }
                ?.let { return it }
            instances.firstOrNull { it.isOnline && sameHostFamily(it.name, trimmedName) }
                ?.let { return it }
        }
        return null
    }
}

/**
 * Runtime-learned compatibility profile per Desktop instance (zero upstream cooperation needed):
 * remembers 404/501/UNIMPLEMENTED methods, negative slice support, proto step support, woken cold
 * trajectories, and JSON step truncation ceilings so broken probes never stall subsequent opens.
 */
class HostCapabilityRegistry {
    data class Profile(
        val unsupportedMethods: MutableSet<String> = ConcurrentHashMap.newKeySet(),
        @Volatile var negativeSliceUnsupported: Boolean = false,
        @Volatile var protoStepsUnsupported: Boolean = false,
        @Volatile var protoStreamUnsupported: Boolean = false,
        @Volatile var stepOffsetIgnored: Boolean = false,
        val jsonCeilingByCascade: ConcurrentHashMap<String, Int> = ConcurrentHashMap()
    )

    private val profiles = ConcurrentHashMap<String, Profile>()
    private val wokenCascadeKeys = ConcurrentHashMap.newKeySet<String>()

    fun profile(hostKey: String): Profile =
        profiles.getOrPut(hostKey.ifBlank { "default" }) { Profile() }

    fun isMethodUnsupported(hostKey: String, method: String): Boolean =
        method in profile(hostKey).unsupportedMethods

    fun recordMethodUnsupported(hostKey: String, method: String) {
        profile(hostKey).unsupportedMethods.add(method)
    }

    fun clearMethodUnsupported(hostKey: String, method: String) {
        profile(hostKey).unsupportedMethods.remove(method)
    }

    fun isWoken(hostKey: String, cascadeId: String): Boolean =
        "${hostKey.ifBlank { "default" }}|$cascadeId" in wokenCascadeKeys

    fun markWoken(hostKey: String, cascadeId: String) {
        wokenCascadeKeys.add("${hostKey.ifBlank { "default" }}|$cascadeId")
    }

    fun recordJsonCeiling(hostKey: String, cascadeId: String, ceiling: Int) {
        if (ceiling > 0) {
            val map = profile(hostKey).jsonCeilingByCascade
            val prev = map[cascadeId]
            map[cascadeId] = if (prev == null) ceiling else minOf(prev, ceiling)
        }
    }

    fun jsonCeiling(hostKey: String, cascadeId: String): Int? =
        profile(hostKey).jsonCeilingByCascade[cascadeId]

    companion object {
        fun isMethodUnimplementedError(err: Throwable?): Boolean {
            val msg = err?.message?.lowercase().orEmpty()
            return msg.contains("404") ||
                msg.contains("501") ||
                msg.contains("unimplemented") ||
                msg.contains("not implemented") ||
                msg.contains("unknown method") ||
                msg.contains("does not exist")
        }

        fun isBinaryProtoUnsupportedError(err: Throwable?): Boolean {
            val msg = err?.message?.lowercase().orEmpty()
            return msg.contains("415") ||
                msg.contains("406") ||
                msg.contains("unsupported media") ||
                msg.contains("application/proto") ||
                msg.contains("invalid json") ||
                msg.contains("unexpected character")
        }

        fun isJsonPayloadLimitError(err: Throwable?): Boolean {
            val msg = err?.message?.lowercase().orEmpty()
            return msg.contains("413") ||
                msg.contains("resource_exhausted") ||
                msg.contains("message too large") ||
                msg.contains("max message size") ||
                msg.contains("payload too large") ||
                msg.contains("too many steps")
        }

        fun extractJsonTruncationCeiling(jsonStr: String, fallbackCount: Int): Int? {
            val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return null
            if (obj.has("truncatedAt")) {
                val n = obj.optInt("truncatedAt", -1)
                if (n > 0) return n
                if (obj.optBoolean("truncatedAt", false)) return maxOf(1, fallbackCount)
            }
            if (obj.optBoolean("isTruncated", false) || obj.optBoolean("truncated", false)) {
                return maxOf(1, fallbackCount)
            }
            return null
        }
    }
}

/**
 * Five-tier network quality tracker isolating lightweight control-plane RTT from bulk step transfers,
 * with automatic metadata shedding under degraded links so interactive messages & approvals never starve.
 */
class AdaptiveNetworkGuard(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    enum class NetworkTier(val initialWindowSteps: Int, val historyPageSteps: Int) {
        EXCELLENT(80, 100),
        NORMAL(80, 100),
        CELLULAR(50, 60),
        WEAK(25, 30),
        VERY_WEAK(12, 15)
    }

    @Volatile
    private var controlEwmaRttMs: Double = 0.0

    @Volatile
    private var metadataConsecutiveFailures: Int = 0

    @Volatile
    private var metadataShedUntilMs: Long = 0L

    private val recentTimeouts = ArrayDeque<Boolean>(12)
    private val lock = Any()

    @Volatile
    var isCellularOrMetered: Boolean = false

    fun recordControlRtt(rttMs: Long, timedOut: Boolean = false) {
        synchronized(lock) {
            if (rttMs > 0L && !timedOut) {
                val clamped = rttMs.coerceIn(1L, 30_000L).toDouble()
                controlEwmaRttMs = if (controlEwmaRttMs <= 0.0) clamped else (0.25 * clamped + 0.75 * controlEwmaRttMs)
            }
            if (recentTimeouts.size >= 12) recentTimeouts.removeFirst()
            recentTimeouts.addLast(timedOut)
        }
    }

    fun recordMetadataOutcome(success: Boolean) {
        synchronized(lock) {
            if (success) {
                metadataConsecutiveFailures = 0
                metadataShedUntilMs = 0L
            } else {
                metadataConsecutiveFailures += 1
                if (metadataConsecutiveFailures >= 2) {
                    metadataShedUntilMs = clockMs() + 15_000L
                }
            }
        }
    }

    fun isMetadataSheddingActive(): Boolean = clockMs() < metadataShedUntilMs

    fun currentTier(): NetworkTier {
        synchronized(lock) {
            val timeoutRate = if (recentTimeouts.isEmpty()) 0.0 else recentTimeouts.count { it }.toDouble() / recentTimeouts.size
            val rtt = controlEwmaRttMs
            return when {
                timeoutRate >= 0.40 || rtt >= 2_500.0 -> NetworkTier.VERY_WEAK
                timeoutRate >= 0.20 || rtt >= 1_200.0 -> NetworkTier.WEAK
                isCellularOrMetered -> NetworkTier.CELLULAR
                rtt in 1.0..350.0 && timeoutRate < 0.05 -> NetworkTier.EXCELLENT
                else -> NetworkTier.NORMAL
            }
        }
    }

    fun recommendedInitialWindow(): Int = currentTier().initialWindowSteps

    fun recommendedHistoryPageSize(): Int = currentTier().historyPageSteps

    fun adaptiveUnaryTimeoutMs(defaultMs: Long = 18_000L): Long {
        val rtt = controlEwmaRttMs
        if (rtt <= 0.0) return defaultMs
        return (rtt * 4.0).toLong().coerceIn(8_000L, 35_000L)
    }

    companion object {
        val INTERACTIVE_WRITE_METHODS = setOf(
            "SendUserCascadeMessage",
            "HandleCascadeUserInteraction",
            "StartCascade",
            "CancelCascadeInvocation",
            "RevertToCascadeStep",
            "ForkConversation"
        )

        val NON_CRITICAL_METADATA_METHODS = setOf(
            "GetCascadeModelConfigData",
            "GetWorkspaceInfos",
            "GetSlashCommands",
            "GetAllWorkflows",
            "ListMcpPrompts",
            "SearchFiles",
            "SearchWorkspaceFiles"
        )

        val SINGLE_FLIGHT_METHODS = setOf(
            "GetAllCascadeTrajectories",
            "GetWorkspaceInfos",
            "GetCascadeModelConfigData"
        )
    }
}

/**
 * PocketIon-aligned command risk classifier (`LOW` / `STANDARD` / `HIGH`) for safe batch approvals
 * and prominent mobile risk badges.
 */
object ApprovalRiskClassifier {
    private val highRiskTokens = listOf(
        "rm ", "rm\t", "rmdir", "sudo ", "git push", "--force", " -f ", "reset --hard",
        "clean -f", "chmod ", "chown ", "curl ", "wget ", "| sh", "| bash", "| zsh",
        "dd ", "mkfs", "kill ", "pkill ", "drop table", "truncate ", "migrate",
        "deploy", "publish", "brew install", "pip install", "npm install", "npm i ",
        "yarn add", "pnpm add", "docker rm", "docker rmi", "kubectl delete",
        "kubectl apply", "terraform apply", "terraform destroy", "eval ", "> /", ">> /",
        "gh pr merge", "--delete-branch", "del /", "remove-item"
    )

    private val shellMetaTokens = listOf(";", "&&", "||", "|", ">", "<", "`", "$(")

    private val safeReadOnlyOrTestPrefixes = listOf(
        "pytest", "python -m pytest", "python3 -m pytest",
        "swift test", "go test", "cargo test", "npm test", "pnpm test", "yarn test",
        "gradle test", "./gradlew test", ".\\gradlew.bat test", "jest", "vitest",
        "git status", "git diff", "git log", "git branch", "git show",
        "ls", "pwd", "dir", "rg ", "grep ", "cat ", "head ", "tail ", "wc ", "which ",
        "ruff check", "eslint", "swiftlint", "ktlint", "golangci-lint"
    )

    private fun bi(zh: String, en: String): String =
        if (com.agyclient.app.i18n.AppI18n.isEnglish) en else zh

    fun classifyCommand(commandLine: String): ApprovalRiskClassification {
        val normalized = commandLine.replace("\n", " ").trim().lowercase()
        if (normalized.isEmpty()) {
            return ApprovalRiskClassification(ApprovalRiskLevel.STANDARD, bi("需确认后执行", "Requires confirmation"))
        }
        if (normalized == "rm" || highRiskTokens.any { normalized.contains(it) }) {
            return ApprovalRiskClassification(ApprovalRiskLevel.HIGH, bi("破坏性、提权或外部变更命令", "Destructive, elevated, or external command"))
        }
        val hasShellChain = shellMetaTokens.any { normalized.contains(it) }
        if (!hasShellChain) {
            for (prefix in safeReadOnlyOrTestPrefixes) {
                if (normalized == prefix || normalized.startsWith("$prefix ") || (prefix.endsWith(" ") && normalized.startsWith(prefix))) {
                    return ApprovalRiskClassification(ApprovalRiskLevel.LOW, bi("只读检索或本地测试命令", "Read-only or local test command"))
                }
            }
        }
        return ApprovalRiskClassification(ApprovalRiskLevel.STANDARD, bi("工作区终端命令", "Workspace shell command"))
    }

    fun classifyInteraction(interaction: PendingInteraction): ApprovalRiskClassification {
        return when (interaction) {
            is PendingInteraction.RunCommand -> classifyCommand(interaction.proposedCommandLine)
            is PendingInteraction.FilePermission -> ApprovalRiskClassification(
                ApprovalRiskLevel.STANDARD,
                bi("工作区文件访问授权", "Workspace file access permission")
            )
            is PendingInteraction.Permission -> {
                val combined = "${interaction.actionDescription} ${interaction.reason} ${interaction.resourcePath}".lowercase()
                if (combined.contains("delete") || combined.contains("push") || combined.contains("network")) {
                    ApprovalRiskClassification(ApprovalRiskLevel.HIGH, bi("敏感权限操作", "Sensitive permission request"))
                } else {
                    ApprovalRiskClassification(ApprovalRiskLevel.STANDARD, bi("能力权限请求", "Capability permission request"))
                }
            }
            is PendingInteraction.Approval -> ApprovalRiskClassification(ApprovalRiskLevel.STANDARD, interaction.description)
            is PendingInteraction.AskQuestion -> ApprovalRiskClassification(ApprovalRiskLevel.STANDARD, bi("智能体提问选择", "Agent question prompt"))
        }
    }
}

/**
 * Dynamically extracts and validates Google public browser API keys (`AIza...`) from official
 * Antigravity web pages while rejecting XSRF tokens and third-party Firebase configs.
 */
object RelayApiKeyExtractor {
    private val keyPattern = Pattern.compile("""["'](AIza[0-9A-Za-z_-]{31,41})["']""")

    fun isPlausibleGoogleApiKey(rawKey: String?): Boolean {
        val trimmed = rawKey?.trim() ?: return false
        if (trimmed.length !in 35..45 || !trimmed.startsWith("AIza")) return false
        return trimmed.drop(4).all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' || it == '_' || it == '-' }
    }

    fun extractBestApiKey(htmlOrJs: String): String? {
        if (htmlOrJs.isBlank()) return null
        val matcher = keyPattern.matcher(htmlOrJs)
        var fallbackKey: String? = null
        while (matcher.find()) {
            val candidate = matcher.group(1) ?: continue
            if (!isPlausibleGoogleApiKey(candidate)) continue
            val start = matcher.start()
            val end = matcher.end()
            val prefix = htmlOrJs.substring((start - 48).coerceAtLeast(0), start).lowercase()
            val suffix = htmlOrJs.substring(end, (end + 120).coerceAtMost(htmlOrJs.length)).lowercase()
            if (prefix.contains("configservice.api_key") || prefix.contains("x-goog-api-key") || prefix.contains("wiu0nc")) {
                return candidate
            }
            if (prefix.contains("firebase") || prefix.contains("feedback_api_key") ||
                suffix.contains("firebaseapp.com") || suffix.contains("authdomain")
            ) {
                continue
            }
            if (fallbackKey == null) fallbackKey = candidate
        }
        return fallbackKey
    }
}
