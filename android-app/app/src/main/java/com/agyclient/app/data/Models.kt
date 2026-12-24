package com.agyclient.app.data

import com.agyclient.app.i18n.AppI18n

enum class LinkConnState {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    OFFLINE
}

enum class TransportKind {
    DISCONNECTED,
    CONNECTING,
    WEBRTC_MESH,
    HTTP2_RELAY
}

enum class AuthMode {
    NONE,
    GMS_DIRECT,
    OAUTH_PKCE,
    BEARER_MANUAL,
    SAPISID_COOKIE
}

data class AuthSession(
    val email: String = "",
    val displayName: String = "",
    val mode: AuthMode = AuthMode.NONE,
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L,
    val sapisid: String = "",
    val sessionIndex: String = "0",
    val cookieHeader: String = "",
    val originUrl: String = "https://antigravity.google.com",
    val statusNote: String = ""
) {
    fun hasUsableCredential(nowMs: Long = System.currentTimeMillis()): Boolean {
        return when (mode) {
            AuthMode.NONE -> false
            AuthMode.SAPISID_COOKIE -> sapisid.isNotBlank() || cookieHeader.isNotBlank()
            AuthMode.GMS_DIRECT, AuthMode.OAUTH_PKCE, AuthMode.BEARER_MANUAL -> {
                if (refreshToken.isNotBlank()) true
                else accessToken.isNotBlank() && (expiresAtMs <= 0L || nowMs < expiresAtMs - 30_000L)
            }
        }
    }

    fun isTokenExpiredOrExpiring(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (accessToken.isBlank()) return true
        if (expiresAtMs <= 0L) return false
        return nowMs >= expiresAtMs - 120_000L
    }

    fun accountKey(): String {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isNotBlank() && cleanEmail.contains("@")) {
            return "email:$cleanEmail"
        }
        val hashSeed = accessToken.take(16).ifBlank { sapisid.take(12) }
        return "${mode.name}:$cleanEmail:$hashSeed"
    }
}

data class RemoteHost(
    val id: String,
    val name: String,
    val url: String,
    val lastUsedMs: Long = System.currentTimeMillis(),
    val preferredEmail: String = ""
)

data class ParsedRemoteLink(
    val originalUrl: String,
    val baseOrigin: String,
    val instanceId: String?,
    val suggestedName: String,
    val emailHint: String? = null
)

data class RemoteInstance(
    val uuid: String,
    val name: String,
    val version: String = "",
    val supportsChunking: Boolean = false,
    val statusCode: Int = 0,
    val statusLastUpdatedMs: Long = 0L
) {
    val isOnline: Boolean get() = statusCode == 1 || statusCode == 3
    val statusLabel: String
        get() = when (statusCode) {
            1 -> if (AppI18n.isEnglish) "Online" else "在线"
            3 -> if (AppI18n.isEnglish) "Online (Idle)" else "在线 (空闲)"
            2 -> if (AppI18n.isEnglish) "Offline/Updating" else "离线/更新中"
            else -> if (AppI18n.isEnglish) "Status $statusCode" else "状态 $statusCode"
        }
}

enum class CascadeRunStatus {
    UNSPECIFIED,
    IDLE,
    RUNNING,
    CANCELING,
    BUSY;

    companion object {
        fun fromWire(value: String?): CascadeRunStatus {
            return when (value?.uppercase()) {
                "CASCADE_RUN_STATUS_IDLE", "IDLE", "1" -> IDLE
                "CASCADE_RUN_STATUS_RUNNING", "RUNNING", "2" -> RUNNING
                "CASCADE_RUN_STATUS_CANCELING", "CANCELING", "3" -> CANCELING
                "CASCADE_RUN_STATUS_BUSY", "BUSY", "4" -> BUSY
                else -> UNSPECIFIED
            }
        }

        fun fromInt(code: Int): CascadeRunStatus = when (code) {
            1 -> IDLE
            2 -> RUNNING
            3 -> CANCELING
            4 -> BUSY
            else -> UNSPECIFIED
        }
    }
}

data class CascadeSummary(
    val cascadeId: String,
    val trajectoryId: String = "",
    val title: String = "",
    val status: CascadeRunStatus = CascadeRunStatus.IDLE,
    val stepCount: Int = 0,
    val workspaces: List<String> = emptyList(),
    val lastModifiedTime: String = "",
    val waitingStepCount: Int = 0,
    val updatedAtMs: Long = 0L,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val branchName: String = "",
    val relativeTimeLabel: String = "",
    val isCloud: Boolean = false,
    val pendingCommandPreview: String = "",
    val pendingStepIndex: Int? = null,
    val lastUserInputStepIndex: Int? = null,
    val projectId: String = "",
    val projectName: String = ""
) {
    val normalizedWorkspacePath: String
        get() = ProjectUtils.normalizeWorkspacePath(workspaces.firstOrNull().orEmpty())

    val projectGroupKey: String
        get() = when {
            projectId.isNotBlank() -> "proj:${projectId.trim()}"
            normalizedWorkspacePath.isNotBlank() -> "ws:${normalizedWorkspacePath.lowercase()}"
            projectName.isNotBlank() -> "name:${projectName.trim().lowercase()}"
            isCloud -> "__cloud__"
            else -> "__none__"
        }

    val projectGroupTitle: String
        get() = when {
            projectName.isNotBlank() -> projectName.trim()
            normalizedWorkspacePath.isNotBlank() -> ProjectUtils.displayFolderName(normalizedWorkspacePath)
            isCloud -> AppI18n.current.cloudConversation
            else -> AppI18n.current.unlinkedWorkspace
        }
}

data class ProjectItem(
    val id: String,
    val name: String,
    val workspaceUri: String = "",
    val workspacePath: String = "",
    val archived: Boolean = false,
    val conversationIds: Set<String> = emptySet()
)

object ProjectUtils {
    fun normalizeWorkspacePath(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        if (s.startsWith("cloud://", ignoreCase = true)) return s
        if (s.startsWith("file://", ignoreCase = true)) {
            s = s.removePrefix("file:///").removePrefix("file://")
        }
        if (s.contains('%')) {
            s = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
        }
        s = s.replace('\\', '/')
        if (s.length >= 3 && s[0] == '/' && s[2] == ':' && s[1].isLetter()) {
            s = s.substring(1)
        }
        if (s.length >= 2 && s[0].isLetter() && s[1] == ':') {
            s = s[0].uppercaseChar() + s.substring(1)
        }
        return s.trimEnd('/')
    }

    fun displayFolderName(raw: String): String {
        val norm = normalizeWorkspacePath(raw)
        if (norm.isBlank()) return ""
        return norm.substringAfterLast('/').ifBlank { norm }
    }

    fun toFileUri(pathOrUri: String): String {
        val trimmed = pathOrUri.trim()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("file://", ignoreCase = true) || trimmed.startsWith("cloud://", ignoreCase = true)) {
            return trimmed
        }
        val norm = normalizeWorkspacePath(trimmed)
        return when {
            norm.length >= 2 && norm[1] == ':' -> "file:///$norm"
            norm.startsWith("/") -> "file://$norm"
            else -> trimmed
        }
    }
}

enum class StepKind {
    USER_INPUT,
    PLANNER_RESPONSE,
    RUN_COMMAND,
    COMMAND_STATUS,
    CODE_ACTION,
    WRITE_FILE,
    VIEW_FILE,
    VIEW_CODE_ITEM,
    LIST_DIR,
    GREP_SEARCH,
    FIND_FILES,
    READ_URL,
    SEARCH_WEB,
    MCP_TOOL,
    INVOKE_SUBAGENT,
    ASK_QUESTION,
    GENERATE_IMAGE,
    TASK_BOUNDARY,
    NOTIFY_USER,
    ERROR_MESSAGE,
    CHECKPOINT,
    GENERIC,
    SYSTEM,
    OTHER
}

enum class StepStatus {
    UNSPECIFIED,
    PENDING,
    GENERATING,
    RUNNING,
    WAITING,
    DONE,
    ERROR,
    CANCELED;

    companion object {
        fun fromWire(value: String?): StepStatus {
            return when (value?.uppercase()) {
                "CORTEX_STEP_STATUS_PENDING", "1", "CORTEX_STEP_STATUS_QUEUED", "11" -> PENDING
                "CORTEX_STEP_STATUS_RUNNING", "2" -> RUNNING
                "CORTEX_STEP_STATUS_DONE", "3" -> DONE
                "CORTEX_STEP_STATUS_INVALID", "4", "CORTEX_STEP_STATUS_ERROR", "7" -> ERROR
                "CORTEX_STEP_STATUS_CLEARED", "5", "CORTEX_STEP_STATUS_CANCELED", "6", "CORTEX_STEP_STATUS_INTERRUPTED", "12" -> CANCELED
                "CORTEX_STEP_STATUS_GENERATING", "8" -> GENERATING
                "CORTEX_STEP_STATUS_WAITING", "9" -> WAITING
                else -> UNSPECIFIED
            }
        }

        fun fromInt(code: Int): StepStatus = when (code) {
            1, 11 -> PENDING
            2 -> RUNNING
            3 -> DONE
            4, 7 -> ERROR
            5, 6, 12 -> CANCELED
            8 -> GENERATING
            9 -> WAITING
            else -> UNSPECIFIED
        }
    }
}

data class QuestionOption(
    val id: String,
    val label: String,
    val description: String = "",
    val subtitle: String = "",
    val isRecommended: Boolean = false
)

data class QuestionEntry(
    val question: String,
    val options: List<QuestionOption> = emptyList(),
    val isMultiSelect: Boolean = false
)

sealed class PendingInteraction {
    abstract val trajectoryId: String
    abstract val stepIndex: Int
    open val sourceTrajectoryId: String get() = ""
    open val sourceStepIndex: Int? get() = null
    open val memberKey: String get() = "approvalInteraction"

    val effectiveTargetCascadeId: String
        get() = sourceTrajectoryId.trim().ifBlank { trajectoryId }

    val effectiveStepIndex: Int
        get() = sourceStepIndex ?: stepIndex

    data class RunCommand(
        override val trajectoryId: String,
        override val stepIndex: Int,
        val proposedCommandLine: String,
        override val sourceTrajectoryId: String = "",
        override val sourceStepIndex: Int? = null
    ) : PendingInteraction() {
        override val memberKey: String get() = "runCommand"
    }

    data class FilePermission(
        override val trajectoryId: String,
        override val stepIndex: Int,
        val absolutePathUri: String,
        val isDirectory: Boolean = false,
        override val sourceTrajectoryId: String = "",
        override val sourceStepIndex: Int? = null
    ) : PendingInteraction() {
        override val memberKey: String get() = "filePermission"
    }

    data class Permission(
        override val trajectoryId: String,
        override val stepIndex: Int,
        val actionDescription: String,
        val reason: String = "",
        val resourcePath: String = "",
        val persistPattern: String = "",
        val blockedPersist: Boolean = false,
        override val sourceTrajectoryId: String = "",
        override val sourceStepIndex: Int? = null
    ) : PendingInteraction() {
        override val memberKey: String get() = "permission"
    }

    data class Approval(
        override val trajectoryId: String,
        override val stepIndex: Int,
        val description: String = "需要确认是否继续执行",
        override val memberKey: String = "approvalInteraction",
        override val sourceTrajectoryId: String = "",
        override val sourceStepIndex: Int? = null
    ) : PendingInteraction()

    data class AskQuestion(
        override val trajectoryId: String,
        override val stepIndex: Int,
        val questions: List<QuestionEntry>,
        override val memberKey: String = "askQuestion",
        override val sourceTrajectoryId: String = "",
        override val sourceStepIndex: Int? = null
    ) : PendingInteraction()
}

data class UserMediaAttachment(
    val mimeType: String = "image/jpeg",
    val displayName: String = "",
    val description: String = "",
    val uri: String = "",
    val inlineBase64: String = "",
    val thumbnailBase64: String = "",
    val sourceUri: String = ""
) {
    val remoteUri: String
        get() = uri.ifBlank { sourceUri }

    val resolvedTitle: String
        get() = displayName
            .ifBlank { description }
            .ifBlank {
                remoteUri.removePrefix("file:///").replace('\\', '/').substringAfterLast('/')
            }
            .ifBlank { if (isImage) "image.jpg" else "attachment" }

    val isImage: Boolean
        get() {
            if (mimeType.startsWith("image/", ignoreCase = true)) return true
            val ext = resolvedTitle.substringAfterLast('.', "").lowercase()
            return ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
        }

    val previewBase64: String
        get() = thumbnailBase64.ifBlank { inlineBase64 }

    val fullBase64: String
        get() = inlineBase64.ifBlank { thumbnailBase64 }

    val identityKey: String
        get() = remoteUri.ifBlank {
            "${mimeType}|${resolvedTitle}|${fullBase64.length}:${fullBase64.hashCode()}"
        }
}

data class CascadeStepItem(
    val index: Int,
    val kind: StepKind,
    val status: StepStatus,
    val title: String = "",
    val userText: String = "",
    val thinkingText: String = "",
    val responseText: String = "",
    val toolName: String = "",
    val commandLine: String = "",
    val commandOutput: String = "",
    val exitCode: Int? = null,
    val filePath: String = "",
    val detailText: String = "",
    val errorText: String = "",
    val pendingInteraction: PendingInteraction? = null,
    val createdAtMs: Long = 0L,
    val thinkingDurationSec: Int = 0,
    val additions: Int = 0,
    val deletions: Int = 0,
    val sourceTrajectoryId: String = "",
    val sourceStepIndex: Int? = null,
    val clientMessageId: String = "",
    val artifactUris: List<String> = emptyList(),
    val userMedia: List<UserMediaAttachment> = emptyList()
) {
    val isActive: Boolean
        get() = status == StepStatus.RUNNING || status == StepStatus.GENERATING || status == StepStatus.PENDING
}

data class ModelOption(
    val id: String,
    val label: String,
    val modelEnum: String,
    val description: String = "",
    val remainingFraction: Double? = null,
    val resetTime: String = "",
    val isRecommended: Boolean = false,
    val isPremium: Boolean = false,
    val supportsImages: Boolean = false,
    val creditMultiplier: Double? = null,
    val sortGroupName: String = "",
    val baseModelName: String = "",
    val thinkingLevelLabel: String = "",
    val isDefaultThinking: Boolean = false
)

enum class ModelFamilyCategory(
    val id: String,
    val displayTitle: String,
    val poolKind: QuotaPoolKind?
) {
    ORCHESTRATOR("orchestrator", "Orchestrator", null),
    GEMINI("gemini", "Gemini", QuotaPoolKind.GEMINI),
    CLAUDE("claude", "Claude", QuotaPoolKind.CLAUDE_CODEX),
    CODEX_GPT("codex_gpt", "Codex / GPT", QuotaPoolKind.CLAUDE_CODEX),
    OTHER("other", "其他模型", null);

    val localizedTitle: String
        get() = if (this == OTHER) AppI18n.current.otherModelsCategory else displayTitle
}

data class ThinkingVariantOption(
    val tierLabel: String,
    val rank: Int,
    val model: ModelOption
)

data class GroupedModelEntry(
    val key: String,
    val category: ModelFamilyCategory,
    val baseName: String,
    val description: String,
    val isRecommended: Boolean,
    val defaultModel: ModelOption,
    val variants: List<ThinkingVariantOption>
) {
    val hasThinkingChoices: Boolean
        get() = variants.size > 1
}

object ModelCatalogGrouper {
    private val parenTierRegex = Regex("""^(.*?)\s*[\(（]([^()（）]+)[\)）]\s*$""")

    fun isOrchestratorModel(model: ModelOption?): Boolean {
        if (model == null) return false
        val text = "${model.label} ${model.modelEnum} ${model.id} ${model.sortGroupName}".lowercase()
        return text.contains("orchestrator") || text.contains("plan_execute") || text.contains("plan & execute")
    }

    fun isOrchestratorModelEnum(modelEnum: String?, models: List<ModelOption>): Boolean {
        if (modelEnum.isNullOrBlank()) return false
        val matched = models.firstOrNull { it.modelEnum == modelEnum }
        if (matched != null) return isOrchestratorModel(matched)
        val low = modelEnum.lowercase()
        return low.contains("orchestrator") || low.contains("plan_execute")
    }

    fun classifyCategory(model: ModelOption): ModelFamilyCategory {
        val text = "${model.label} ${model.modelEnum} ${model.id} ${model.sortGroupName}".lowercase()
        return when {
            isOrchestratorModel(model) -> ModelFamilyCategory.ORCHESTRATOR
            text.contains("claude") || text.contains("sonnet") || text.contains("opus") || text.contains("haiku") || text.contains("anthropic") ->
                ModelFamilyCategory.CLAUDE
            text.contains("codex") || text.contains("gpt") || text.contains("openai") ||
                Regex("""\bo[134](?:\b|[-_])""").containsMatchIn(text) ->
                ModelFamilyCategory.CODEX_GPT
            text.contains("gemini") -> ModelFamilyCategory.GEMINI
            else -> ModelFamilyCategory.OTHER
        }
    }

    fun extractBaseAndThinking(model: ModelOption): Triple<String, String, Int> {
        val explicitBase = model.baseModelName.trim()
        val explicitTier = model.thinkingLevelLabel.trim()
        val stdLabel = AppI18n.current.standardTier
        if (explicitBase.isNotEmpty()) {
            val (tierDisplay, rank) = if (explicitTier.isNotEmpty()) {
                normalizeThinkingTier(explicitTier)
            } else {
                stdLabel to 0
            }
            return Triple(explicitBase, tierDisplay, rank)
        }

        val rawLabel = model.label.trim().ifBlank { model.modelEnum.trim() }
        val m = parenTierRegex.matchEntire(rawLabel)
        if (m != null) {
            val basePart = m.groupValues[1].trim()
            val suffix = m.groupValues[2].trim()
            val classified = classifyThinkingSuffix(suffix)
            if (classified != null && basePart.isNotEmpty()) {
                return Triple(basePart, classified.first, classified.second)
            }
        }
        return Triple(rawLabel, stdLabel, 0)
    }

    private fun classifyThinkingSuffix(rawSuffix: String): Pair<String, Int>? {
        val s = rawSuffix.trim().lowercase()
        val en = AppI18n.isEnglish
        return when (s) {
            "minimal", "min", "极简" -> (if (en) "Minimal" else "极简 (Minimal)") to 1
            "low", "l", "低" -> (if (en) "Low" else "低 (Low)") to 2
            "medium", "med", "m", "中" -> (if (en) "Medium" else "中 (Medium)") to 3
            "high", "h", "高" -> (if (en) "High" else "高 (High)") to 4
            "max", "maximum", "extreme", "极高" -> (if (en) "Max" else "极高 (Max)") to 5
            "thinking", "deep", "深度思考", "思考" -> (if (en) "Thinking" else "深度思考 (Thinking)") to 6
            "standard", "default", "normal", "标准", "默认" -> (if (en) "Standard" else "标准") to 0
            else -> null
        }
    }

    private fun normalizeThinkingTier(raw: String): Pair<String, Int> {
        return classifyThinkingSuffix(raw) ?: (raw.trim() to 10)
    }

    fun groupModels(models: List<ModelOption>): List<GroupedModelEntry> {
        if (models.isEmpty()) return emptyList()
        val bucket = LinkedHashMap<String, MutableList<Pair<ModelOption, Pair<String, Int>>>>()
        val baseNames = LinkedHashMap<String, String>()
        val categories = LinkedHashMap<String, ModelFamilyCategory>()

        for (model in models) {
            val cat = classifyCategory(model)
            val (base, tierLabel, rank) = extractBaseAndThinking(model)
            val key = "${cat.id}::${base.lowercase()}"
            categories[key] = cat
            if (!baseNames.containsKey(key)) baseNames[key] = base
            bucket.getOrPut(key) { ArrayList() }.add(model to (tierLabel to rank))
        }

        val out = ArrayList<GroupedModelEntry>(bucket.size)
        for ((key, pairs) in bucket) {
            val cat = categories[key] ?: ModelFamilyCategory.OTHER
            val baseName = baseNames[key].orEmpty()
            val sortedVariants = pairs
                .sortedWith(compareBy<Pair<ModelOption, Pair<String, Int>>> { it.second.second }.thenBy { it.first.label })
                .map { (m, tierInfo) ->
                    ThinkingVariantOption(
                        tierLabel = tierInfo.first,
                        rank = tierInfo.second,
                        model = m
                    )
                }
            val defaultOpt = sortedVariants.firstOrNull { it.model.isDefaultThinking }?.model
                ?: sortedVariants.firstOrNull { it.model.isRecommended }?.model
                ?: sortedVariants.lastOrNull()?.model
                ?: pairs.first().first
            val bestDesc = pairs.firstNotNullOfOrNull { it.first.description.trim().takeIf(String::isNotEmpty) }.orEmpty()
            val rec = pairs.any { it.first.isRecommended }
            out.add(
                GroupedModelEntry(
                    key = key,
                    category = cat,
                    baseName = baseName,
                    description = bestDesc,
                    isRecommended = rec,
                    defaultModel = defaultOpt,
                    variants = sortedVariants
                )
            )
        }
        return out
    }

    fun pickMatchingVariant(
        targetGroup: GroupedModelEntry,
        preferredTierRank: Int?
    ): ModelOption {
        if (preferredTierRank != null) {
            targetGroup.variants.firstOrNull { it.rank == preferredTierRank }?.let { return it.model }
        }
        return targetGroup.defaultModel
    }
}

/**
 * Antigravity / PocketIon-aligned timeline projection items that group internal tool execution,
 * thinking turns, and edits between user prompts and planner replies.
 */
sealed class TimelineItem {
    abstract val key: String

    data class UserTurn(val step: CascadeStepItem) : TimelineItem() {
        override val key: String = "user_${step.index}"
    }

    data class AssistantReply(
        val step: CascadeStepItem,
        val absorbedThinkingText: String = "",
        val thinkingDurationSec: Int = 0,
        val showFooter: Boolean = true
    ) : TimelineItem() {
        override val key: String = "reply_${step.index}"
    }

    data class EvidenceGroup(
        val id: String,
        val steps: List<CascadeStepItem>,
        val filesChangedCount: Int,
        val durationSec: Int,
        val isRunning: Boolean,
        val hasFailed: Boolean,
        val currentStepTitle: String
    ) : TimelineItem() {
        override val key: String = id
    }

    data class TaskCard(val step: CascadeStepItem) : TimelineItem() {
        override val key: String = "task_${step.index}"
    }

    data class ErrorCard(val step: CascadeStepItem) : TimelineItem() {
        override val key: String = "err_${step.index}"
    }

    data class ApprovalCard(val step: CascadeStepItem) : TimelineItem() {
        override val key: String = "gate_${step.index}"
    }
}

object TimelineProjector {

    fun buildDisplayItems(
        steps: List<CascadeStepItem>,
        isCascadeRunning: Boolean = false
    ): List<TimelineItem> {
        if (steps.isEmpty()) return emptyList()
        val result = ArrayList<TimelineItem>(steps.size)
        val buffer = ArrayList<CascadeStepItem>()
        val absorbedThoughts = ArrayList<String>()
        var absorbedThinkSec = 0

        fun flushBuffer(followingStep: CascadeStepItem? = null) {
            if (buffer.isEmpty()) return
            val groupSteps = buffer.toList()
            buffer.clear()
            val changedFiles = groupSteps
                .filter { it.kind == StepKind.CODE_ACTION || it.kind == StepKind.WRITE_FILE }
                .mapNotNull { it.filePath.trim().takeIf { p -> p.isNotEmpty() } }
                .distinct()
                .size
            val minTs = groupSteps.mapNotNull { it.createdAtMs.takeIf { t -> t > 1_000_000_000_000L } }.minOrNull() ?: 0L
            val maxTs = groupSteps.mapNotNull { it.createdAtMs.takeIf { t -> t > 1_000_000_000_000L } }.maxOrNull() ?: 0L
            val spanSec = if (maxTs > minTs) ((maxTs - minTs) / 1000L).toInt() else 0
            val durSec = maxOf(absorbedThinkSec, spanSec)
            val isRunning = groupSteps.any { it.isActive }
            val hasFailed = groupSteps.any {
                it.status == StepStatus.ERROR || (it.exitCode != null && it.exitCode != 0)
            } || followingStep?.kind == StepKind.ERROR_MESSAGE
            val currentTitle = groupSteps.lastOrNull()?.let { last ->
                when (last.kind) {
                    StepKind.RUN_COMMAND -> if (last.commandLine.isNotBlank()) "运行 ${last.commandLine}" else last.title
                    else -> last.title
                }
            }.orEmpty()
            result.add(
                TimelineItem.EvidenceGroup(
                    id = "group_${groupSteps.first().index}_${groupSteps.last().index}",
                    steps = groupSteps,
                    filesChangedCount = changedFiles,
                    durationSec = durSec,
                    isRunning = isRunning,
                    hasFailed = hasFailed,
                    currentStepTitle = currentTitle
                )
            )
        }

        for (step in steps) {
            // 1. Suppress purely internal non-visible bookkeeping unless errored or waiting
            val isHousekeeping = step.kind == StepKind.SYSTEM ||
                step.kind == StepKind.CHECKPOINT ||
                (step.kind == StepKind.COMMAND_STATUS && !step.isActive && step.errorText.isBlank())
            if (isHousekeeping && step.errorText.isBlank() && step.pendingInteraction == null) {
                continue
            }

            // 2. Waiting user interaction always breaks out prominently
            if (step.pendingInteraction != null || step.status == StepStatus.WAITING) {
                flushBuffer(step)
                if (step.pendingInteraction != null) {
                    result.add(TimelineItem.ApprovalCard(step))
                } else {
                    result.add(
                        TimelineItem.ApprovalCard(
                            step.copy(
                                pendingInteraction = PendingInteraction.Approval(
                                    trajectoryId = "",
                                    stepIndex = step.index,
                                    description = step.title.ifBlank { "Step #${step.index + 1} 等待确认" }
                                )
                            )
                        )
                    )
                }
                continue
            }

            when (step.kind) {
                StepKind.USER_INPUT -> {
                    flushBuffer(step)
                    absorbedThoughts.clear()
                    absorbedThinkSec = 0
                    if (step.userText.isNotBlank() || step.title.isNotBlank() || step.userMedia.isNotEmpty()) {
                        result.add(TimelineItem.UserTurn(step))
                    }
                }

                StepKind.PLANNER_RESPONSE -> {
                    if (step.thinkingText.isNotBlank()) {
                        absorbedThoughts.add(step.thinkingText)
                    }
                    if (step.thinkingDurationSec > 0) {
                        absorbedThinkSec += step.thinkingDurationSec
                    }
                    val isToolInvocationStep = step.toolName.isNotBlank()
                    if (isToolInvocationStep) {
                        val toolDetail = step.detailText.ifBlank { step.responseText }
                        val toolTitle = if (step.title.isBlank() || step.title == "Antigravity") {
                            "调用 ${step.toolName}"
                        } else {
                            step.title
                        }
                        buffer.add(step.copy(title = toolTitle, detailText = toolDetail))
                        continue
                    }
                    val hasVisibleProse = step.responseText.isNotBlank() || step.isActive
                    if (!hasVisibleProse) {
                        if (step.errorText.isNotBlank()) {
                            flushBuffer(step)
                            result.add(TimelineItem.ErrorCard(step))
                        }
                        continue
                    }
                    flushBuffer(step)
                    val mergedThoughts = absorbedThoughts.joinToString("\n\n---\n\n")
                    absorbedThoughts.clear()
                    result.add(
                        TimelineItem.AssistantReply(
                            step = step,
                            absorbedThinkingText = mergedThoughts,
                            thinkingDurationSec = absorbedThinkSec
                        )
                    )
                    absorbedThinkSec = 0
                }

                StepKind.NOTIFY_USER -> {
                    if (step.thinkingText.isNotBlank()) {
                        absorbedThoughts.add(step.thinkingText)
                    }
                    if (step.thinkingDurationSec > 0) {
                        absorbedThinkSec += step.thinkingDurationSec
                    }
                    val hasVisibleProse = step.responseText.isNotBlank() || step.isActive
                    if (!hasVisibleProse) {
                        if (step.errorText.isNotBlank()) {
                            flushBuffer(step)
                            result.add(TimelineItem.ErrorCard(step))
                        }
                        continue
                    }
                    flushBuffer(step)
                    val mergedThoughts = absorbedThoughts.joinToString("\n\n---\n\n")
                    absorbedThoughts.clear()
                    result.add(
                        TimelineItem.AssistantReply(
                            step = step,
                            absorbedThinkingText = mergedThoughts,
                            thinkingDurationSec = absorbedThinkSec
                        )
                    )
                    absorbedThinkSec = 0
                }

                StepKind.TASK_BOUNDARY -> {
                    if (step.title.isNotBlank() || step.detailText.isNotBlank()) {
                        buffer.add(step)
                    }
                }

                StepKind.ERROR_MESSAGE -> {
                    flushBuffer(step)
                    if (step.errorText.isNotBlank() || step.detailText.isNotBlank()) {
                        result.add(TimelineItem.ErrorCard(step))
                    }
                }

                else -> {
                    if (step.errorText.isNotBlank() &&
                        step.kind == StepKind.OTHER &&
                        step.detailText.isBlank()
                    ) {
                        flushBuffer(step)
                        result.add(TimelineItem.ErrorCard(step))
                    } else {
                        buffer.add(step)
                    }
                }
            }
        }
        flushBuffer(null)

        // Show copy footer only on the last completed assistant prose of each turn
        for (i in result.indices) {
            val item = result[i]
            if (item is TimelineItem.AssistantReply) {
                val isLast = (i == result.lastIndex)
                val nextItem = result.getOrNull(i + 1)
                val isTurnEnd = isLast || nextItem is TimelineItem.UserTurn
                val showCopy = item.step.responseText.isNotBlank() &&
                    (!isLast || (!isCascadeRunning && !item.step.isActive)) &&
                    isTurnEnd
                result[i] = item.copy(showFooter = showCopy)
            }
        }

        return result
    }

    fun extractAnchorStepIndex(item: TimelineItem): Int? = when (item) {
        is TimelineItem.UserTurn -> item.step.index
        is TimelineItem.AssistantReply -> item.step.index
        is TimelineItem.TaskCard -> item.step.index
        is TimelineItem.ErrorCard -> item.step.index
        is TimelineItem.ApprovalCard -> item.step.index
        is TimelineItem.EvidenceGroup -> item.steps.lastOrNull()?.index
    }

    fun findAnchorIndex(
        items: List<TimelineItem>,
        anchorKey: String?,
        fallbackStepIdx: Int?
    ): Int {
        if (!anchorKey.isNullOrBlank()) {
            val byKey = items.indexOfFirst { it.key == anchorKey }
            if (byKey >= 0) return byKey
        }
        if (fallbackStepIdx != null) {
            return items.indexOfFirst { item ->
                when (item) {
                    is TimelineItem.UserTurn -> item.step.index == fallbackStepIdx
                    is TimelineItem.AssistantReply -> item.step.index == fallbackStepIdx
                    is TimelineItem.TaskCard -> item.step.index == fallbackStepIdx
                    is TimelineItem.ErrorCard -> item.step.index == fallbackStepIdx
                    is TimelineItem.ApprovalCard -> item.step.index == fallbackStepIdx
                    is TimelineItem.EvidenceGroup -> item.steps.any { it.index == fallbackStepIdx }
                }
            }
        }
        return -1
    }

    fun isPrependUpdate(
        oldItems: List<TimelineItem>,
        newItems: List<TimelineItem>
    ): Boolean {
        if (oldItems.isEmpty() || newItems.isEmpty()) return false
        if (newItems.first().key == oldItems.first().key) return false
        return newItems.size >= oldItems.size
    }
}

enum class ApprovalRiskLevel {
    LOW,
    STANDARD,
    HIGH
}

data class ApprovalRiskClassification(
    val level: ApprovalRiskLevel,
    val reason: String
)

data class PendingApprovalItem(
    val cascadeId: String,
    val title: String,
    val stepIndex: Int,
    val commandPreview: String,
    val isCommandPreview: Boolean,
    val isQuestionOnly: Boolean,
    val riskLevel: ApprovalRiskLevel,
    val riskReason: String,
    val preselected: Boolean,
    val updatedAtMs: Long,
    val isCloud: Boolean = false,
    val interaction: PendingInteraction? = null
)

data class WorkspaceFileItem(
    val path: String,
    val displayName: String,
    val uri: String,
    val isDirectory: Boolean = false,
    val isRecent: Boolean = false
)

data class SlashCommandItem(
    val command: String,
    val title: String,
    val summary: String,
    val isSkill: Boolean = false,
    val scopeLabel: String = ""
)

enum class DiffLineKind {
    CONTEXT,
    ADD,
    DELETE,
    HUNK
}

data class DiffLine(
    val id: Int,
    val kind: DiffLineKind,
    val oldLine: Int? = null,
    val newLine: Int? = null,
    val text: String
)

data class FilePatchDiff(
    val path: String,
    val statusLetter: String = "M",
    val additions: Int = 0,
    val deletions: Int = 0,
    val isStaged: Boolean = false,
    val lines: List<DiffLine> = emptyList(),
    val originalContents: String = "",
    val modifiedContents: String = ""
) {
    val fileName: String get() = path.removePrefix("file:///").substringAfterLast('/')
}

enum class SendDispatchMode {
    QUEUE,
    STEER
}

enum class OutboxDeliveryState {
    QUEUED_WAIT_IDLE,
    PENDING,
    SENDING,
    ACCEPTED,
    UNKNOWN_PENDING_RECONCILIATION,
    FAILED
}

data class PromptAttachment(
    val id: String = java.util.UUID.randomUUID().toString(),
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val base64Data: String = "",
    val isImage: Boolean = false,
    val inlineText: String? = null
)

data class OrchestratorOptions(
    val executionModelEnum: String = "",
    val readOnlyPlanMode: Boolean = false,
    val agenticMode: Boolean = true,
    val autonomous: Boolean = true,
    val useAiCredits: Boolean = false,
    val responseLanguage: String = ""
) {
    fun hasCustomOverrides(): Boolean =
        executionModelEnum.isNotBlank() ||
            readOnlyPlanMode ||
            !agenticMode ||
            !autonomous ||
            useAiCredits ||
            responseLanguage.isNotBlank()

    fun summaryBadge(models: List<ModelOption>): String {
        val en = AppI18n.isEnglish
        val parts = ArrayList<String>(3)
        if (executionModelEnum.isNotBlank()) {
            val execLabel = models.firstOrNull { it.modelEnum == executionModelEnum }?.label
                ?.let { UsageFormatters.conciseModelLabel(it) }
                ?: executionModelEnum.substringAfter("MODEL_").take(12)
            parts.add(if (en) "Exec:$execLabel" else "执行:$execLabel")
        } else {
            parts.add(if (en) "Exec:Auto" else "执行:自动")
        }
        parts.add(if (readOnlyPlanMode) (if (en) "Plan-Only" else "只读规划") else "Agent")
        if (useAiCredits) parts.add("Credits")
        return parts.joinToString(" · ")
    }
}

data class OutboxMessage(
    val id: String,
    val clientMessageId: String,
    val cascadeId: String,
    val instanceUuid: String,
    val promptText: String,
    val modelEnum: String?,
    val isCloud: Boolean = false,
    val knownStepCountBeforeSend: Int = 0,
    val dispatchMode: SendDispatchMode = SendDispatchMode.QUEUE,
    val deliveryState: OutboxDeliveryState = OutboxDeliveryState.PENDING,
    val attemptCount: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis(),
    val nextRetryAtMs: Long = 0L,
    val lastError: String? = null,
    val attachments: List<PromptAttachment> = emptyList(),
    val orchestratorOptions: OrchestratorOptions? = null
)

data class ArtifactItem(
    val id: String,
    val name: String,
    val uri: String,
    val summary: String = "",
    val artifactType: String = "",
    val updatedAtLabel: String = "",
    val contentText: String? = null,
    val contentBytes: ByteArray? = null,
    val sizeBytes: Long = 0L,
    val isImage: Boolean = false,
    val sourceLabel: String = "产物"
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ArtifactItem) return false
        return id == other.id &&
            name == other.name &&
            uri == other.uri &&
            summary == other.summary &&
            artifactType == other.artifactType &&
            updatedAtLabel == other.updatedAtLabel &&
            contentText == other.contentText &&
            sizeBytes == other.sizeBytes &&
            isImage == other.isImage &&
            sourceLabel == other.sourceLabel &&
            (contentBytes == null && other.contentBytes == null ||
                contentBytes != null && other.contentBytes != null && contentBytes.contentEquals(other.contentBytes))
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + uri.hashCode()
        result = 31 * result + (contentText?.hashCode() ?: 0)
        result = 31 * result + (contentBytes?.contentHashCode() ?: 0)
        return result
    }

    fun extractAnchorStepIndex(item: TimelineItem): Int? = when (item) {
        is TimelineItem.UserTurn -> item.step.index
        is TimelineItem.AssistantReply -> item.step.index
        is TimelineItem.TaskCard -> item.step.index
        is TimelineItem.ErrorCard -> item.step.index
        is TimelineItem.ApprovalCard -> item.step.index
        is TimelineItem.EvidenceGroup -> item.steps.lastOrNull()?.index
    }

    fun findAnchorIndex(
        items: List<TimelineItem>,
        anchorKey: String?,
        fallbackStepIdx: Int?
    ): Int {
        if (!anchorKey.isNullOrBlank()) {
            val byKey = items.indexOfFirst { it.key == anchorKey }
            if (byKey >= 0) return byKey
        }
        if (fallbackStepIdx != null) {
            return items.indexOfFirst { item ->
                when (item) {
                    is TimelineItem.UserTurn -> item.step.index == fallbackStepIdx
                    is TimelineItem.AssistantReply -> item.step.index == fallbackStepIdx
                    is TimelineItem.TaskCard -> item.step.index == fallbackStepIdx
                    is TimelineItem.ErrorCard -> item.step.index == fallbackStepIdx
                    is TimelineItem.ApprovalCard -> item.step.index == fallbackStepIdx
                    is TimelineItem.EvidenceGroup -> item.steps.any { it.index == fallbackStepIdx }
                }
            }
        }
        return -1
    }

    fun isPrependUpdate(
        oldItems: List<TimelineItem>,
        newItems: List<TimelineItem>
    ): Boolean {
        if (oldItems.isEmpty() || newItems.isEmpty()) return false
        if (newItems.first().key == oldItems.first().key) return false
        return newItems.size >= oldItems.size
    }
}

data class RemoteFilePayload(
    val uri: String,
    val fileName: String,
    val rawBytes: ByteArray,
    val textContent: String?,
    val sizeBytes: Long,
    val language: String = "",
    val truncated: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RemoteFilePayload) return false
        return uri == other.uri &&
            fileName == other.fileName &&
            textContent == other.textContent &&
            sizeBytes == other.sizeBytes &&
            truncated == other.truncated &&
            rawBytes.contentEquals(other.rawBytes)
    }

    override fun hashCode(): Int = 31 * uri.hashCode() + rawBytes.contentHashCode()
}

data class ActiveDownloadState(
    val uri: String,
    val fileName: String,
    val receivedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Float? = null,
    val stageLabel: String = ""
)

data class TerminalInfo(
    val terminalId: String,
    val pid: Long = 0L,
    val title: String = "",
    val conversationId: String = "",
    val projectId: String = "",
    val cwd: String = "",
    val splitGroupId: String = "",
    val workspaceUri: String = ""
)

data class TerminalOutputChunk(
    val output: ByteArray = ByteArray(0),
    val exitCode: Int? = null,
    val title: String = "",
    val cwd: String = "",
    val isScrollback: Boolean = false
) {
    val text: String get() = String(output, Charsets.UTF_8)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TerminalOutputChunk) return false
        return output.contentEquals(other.output) &&
            exitCode == other.exitCode &&
            title == other.title &&
            cwd == other.cwd &&
            isScrollback == other.isScrollback
    }

    override fun hashCode(): Int {
        var r = output.contentHashCode()
        r = 31 * r + (exitCode ?: -1)
        r = 31 * r + title.hashCode()
        r = 31 * r + cwd.hashCode()
        r = 31 * r + isScrollback.hashCode()
        return r
    }
}

data class SandboxHttpHeader(
    val name: String,
    val value: String
)

data class SandboxPortResponse(
    val statusCode: Int,
    val headers: List<SandboxHttpHeader> = emptyList(),
    val body: ByteArray = ByteArray(0),
    val truncated: Boolean = false
) {
    val contentType: String
        get() = headers.firstOrNull { it.name.equals("content-type", ignoreCase = true) }?.value.orEmpty()

    val isHtml: Boolean
        get() {
            val ct = contentType.lowercase()
            if (ct.contains("text/html") || ct.contains("application/xhtml")) return true
            val peek = String(body, 0, minOf(body.size, 256), Charsets.UTF_8).trimStart().lowercase()
            return peek.startsWith("<!doctype html") || peek.startsWith("<html")
        }

    val bodyText: String get() = String(body, Charsets.UTF_8)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SandboxPortResponse) return false
        return statusCode == other.statusCode &&
            headers == other.headers &&
            body.contentEquals(other.body) &&
            truncated == other.truncated
    }

    override fun hashCode(): Int =
        31 * (31 * statusCode + headers.hashCode()) + body.contentHashCode()
}

enum class AgentPermissionPresetMode(val wireValue: String) {
    UNSPECIFIED("AGENT_PERMISSION_PRESET_UNSPECIFIED"),
    REQUEST_REVIEW("AGENT_PERMISSION_PRESET_REQUEST_REVIEW"),
    AUTO("AGENT_PERMISSION_PRESET_AUTO"),
    TURBO("AGENT_PERMISSION_PRESET_TURBO");

    val shortLabel: String
        get() = when (this) {
            REQUEST_REVIEW -> if (AppI18n.isEnglish) "Review" else "审批"
            AUTO -> "Auto"
            TURBO -> "Turbo"
            UNSPECIFIED -> if (AppI18n.isEnglish) "Default" else "默认"
        }

    companion object {
        fun fromWire(value: String?): AgentPermissionPresetMode {
            val upper = value?.trim()?.uppercase().orEmpty()
            return when {
                upper.contains("TURBO") -> TURBO
                upper.contains("AUTO") -> AUTO
                upper.contains("REVIEW") -> REQUEST_REVIEW
                upper == "3" -> TURBO
                upper == "6" -> AUTO
                upper == "2" -> REQUEST_REVIEW
                else -> UNSPECIFIED
            }
        }
    }
}

data class ArtifactPreviewState(
    val uri: String,
    val title: String,
    val mimeType: String,
    val sizeBytes: Long = 0L,
    val isLoading: Boolean = false,
    val error: String? = null,
    val textContent: String? = null,
    val rawBytes: ByteArray? = null,
    val isImage: Boolean = false,
    val isMarkdown: Boolean = false,
    val truncated: Boolean = false,
    val isCheckingMeta: Boolean = false,
    val deferredBinaryDownload: Boolean = false,
    val exceedsServerLimit: Boolean = false,
    val terminalGatewayBlocked: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val downloadProgress: Float? = null,
    val downloadStageLabel: String = "",
    val savedLocalUri: String = "",
    val savedLocalPath: String = "",
    val savedLocalFileName: String = ""
) {
    val hasLocalFile: Boolean get() = savedLocalUri.isNotBlank()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ArtifactPreviewState) return false
        return uri == other.uri &&
            title == other.title &&
            mimeType == other.mimeType &&
            sizeBytes == other.sizeBytes &&
            isLoading == other.isLoading &&
            error == other.error &&
            textContent == other.textContent &&
            isImage == other.isImage &&
            isMarkdown == other.isMarkdown &&
            truncated == other.truncated &&
            isCheckingMeta == other.isCheckingMeta &&
            deferredBinaryDownload == other.deferredBinaryDownload &&
            exceedsServerLimit == other.exceedsServerLimit &&
            terminalGatewayBlocked == other.terminalGatewayBlocked &&
            isDownloading == other.isDownloading &&
            downloadedBytes == other.downloadedBytes &&
            downloadProgress == other.downloadProgress &&
            downloadStageLabel == other.downloadStageLabel &&
            savedLocalUri == other.savedLocalUri &&
            savedLocalPath == other.savedLocalPath &&
            savedLocalFileName == other.savedLocalFileName &&
            (rawBytes == null && other.rawBytes == null ||
                rawBytes != null && other.rawBytes != null && rawBytes.contentEquals(other.rawBytes))
    }

    override fun hashCode(): Int {
        var result = 31 * uri.hashCode() + (rawBytes?.contentHashCode() ?: 0)
        result = 31 * result + isLoading.hashCode()
        result = 31 * result + isDownloading.hashCode()
        result = 31 * result + downloadedBytes.hashCode()
        result = 31 * result + (downloadProgress?.hashCode() ?: 0)
        result = 31 * result + deferredBinaryDownload.hashCode()
        result = 31 * result + exceedsServerLimit.hashCode()
        result = 31 * result + terminalGatewayBlocked.hashCode()
        result = 31 * result + downloadStageLabel.hashCode()
        result = 31 * result + savedLocalUri.hashCode()
        result = 31 * result + savedLocalPath.hashCode()
        result = 31 * result + savedLocalFileName.hashCode()
        return result
    }
}

data class QuotaBucketItem(
    val id: String,
    val label: String,
    val remainingFraction: Double? = null,
    val remainingAmount: Long? = null,
    val resetTime: String = "",
    val windowLabel: String = ""
)

enum class QuotaPoolKind(val id: String, val displayTitle: String, val shortTitle: String) {
    GEMINI("gemini", "Gemini 系列", "Gemini"),
    CLAUDE_CODEX("claude_codex", "Claude / Codex", "Claude/Codex");

    val localizedTitle: String
        get() = if (this == GEMINI) AppI18n.current.quotaGeminiPool else displayTitle
}

enum class QuotaWindowKind(val label: String) {
    FIVE_HOUR("5小时额度"),
    WEEKLY("周额度");

    val localizedLabel: String
        get() = if (this == FIVE_HOUR) AppI18n.current.quota5hTitle else AppI18n.current.quotaWeeklyTitle
}

data class QuotaWindowSlot(
    val windowKind: QuotaWindowKind,
    val remainingFraction: Double? = null,
    val remainingAmount: Long? = null,
    val resetTime: String = "",
    val windowLabel: String = "",
    val inferredFromReset: Boolean = false
) {
    val isReported: Boolean
        get() = remainingFraction != null || remainingAmount != null
}

data class QuotaPoolSummary(
    val kind: QuotaPoolKind,
    val fiveHour: QuotaWindowSlot? = null,
    val weekly: QuotaWindowSlot? = null
) {
    val id: String get() = kind.id
    val title: String get() = kind.localizedTitle
    val shortTitle: String get() = kind.shortTitle
    val hasAnyData: Boolean get() = fiveHour != null || weekly != null

    /**
     * Most restrictive (or primary) active slot for compact top badges.
     */
    val primarySlot: QuotaWindowSlot?
        get() = when {
            fiveHour != null && weekly != null -> {
                val f5 = fiveHour.remainingFraction ?: Double.MAX_VALUE
                val fw = weekly.remainingFraction ?: Double.MAX_VALUE
                if (fw < f5) weekly else fiveHour
            }
            fiveHour != null -> fiveHour
            else -> weekly
        }
}

data class StreamUsageUpdate(
    val estimatedTokensUsed: Int? = null,
    val maxContextTokens: Int? = null,
    val estimatedAfterCompaction: Boolean = false,
    val tokenBreakdownSummary: String = "",
    val totalConsumedCredits: Long? = null,
    val generationCount: Int? = null,
    val inputTokens: Long? = null,
    val cacheReadTokens: Long? = null,
    val outputTokens: Long? = null,
    val thinkingTokens: Long? = null,
    val estimatedCostUsd: Double? = null,
    val activePricingModelName: String = ""
)

data class UsageSnapshot(
    val planName: String = "",
    val availableCredits: Long? = null,
    val quotaSummaryDescription: String = "",
    val quotaBuckets: List<QuotaBucketItem> = emptyList(),
    val cloudAiCompanionProject: String = "",
    val quotaFetchNote: String = "",
    val estimatedTokensUsed: Int = 0,
    val maxContextTokens: Int = 0,
    val estimatedAfterCompaction: Boolean = false,
    val tokenBreakdownSummary: String = "",
    val totalConsumedCredits: Long = 0L,
    val generationCount: Int = 0,
    val inputTokens: Long = 0L,
    val cacheReadTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val thinkingTokens: Long = 0L,
    val estimatedCostUsd: Double? = null,
    val activePricingModelName: String = ""
) {
    val contextUsageRatio: Float?
        get() = if (maxContextTokens > 0) {
            (estimatedTokensUsed.toFloat() / maxContextTokens.toFloat()).coerceIn(0f, 1f)
        } else null

    val totalReportedTokens: Long
        get() = inputTokens + cacheReadTokens + outputTokens + thinkingTokens

    val hasContextData: Boolean
        get() = maxContextTokens > 0 || estimatedTokensUsed > 0

    val hasSessionCostOrCredits: Boolean
        get() = totalConsumedCredits > 0L || estimatedCostUsd != null || generationCount > 0 || totalReportedTokens > 0L

    fun withSessionReset(): UsageSnapshot = copy(
        estimatedTokensUsed = 0,
        maxContextTokens = 0,
        estimatedAfterCompaction = false,
        tokenBreakdownSummary = "",
        totalConsumedCredits = 0L,
        generationCount = 0,
        inputTokens = 0L,
        cacheReadTokens = 0L,
        outputTokens = 0L,
        thinkingTokens = 0L,
        estimatedCostUsd = null,
        activePricingModelName = ""
    )

    fun summarizeQuotaPools(
        models: List<ModelOption>,
        nowMs: Long = System.currentTimeMillis()
    ): List<QuotaPoolSummary> {
        val fiveHourByPool = LinkedHashMap<QuotaPoolKind, QuotaWindowSlot>()
        val weeklyByPool = LinkedHashMap<QuotaPoolKind, QuotaWindowSlot>()

        fun putBetterSlot(
            map: MutableMap<QuotaPoolKind, QuotaWindowSlot>,
            kind: QuotaPoolKind,
            candidate: QuotaWindowSlot,
            preferOverExisting: Boolean = false
        ) {
            val prev = map[kind]
            if (prev == null) {
                map[kind] = candidate
                return
            }
            if (preferOverExisting && !prev.inferredFromReset && candidate.inferredFromReset) return
            val prevFrac = prev.remainingFraction
            val candFrac = candidate.remainingFraction
            val replace = when {
                preferOverExisting && prev.inferredFromReset && !candidate.inferredFromReset -> true
                candFrac != null && prevFrac == null -> true
                candFrac != null && prevFrac != null && candFrac < prevFrac -> true
                else -> false
            }
            if (replace) map[kind] = candidate
        }

        // 1. Model-level pool fallback from GetCascadeModelConfigData (always share 1 pool per family)
        for (model in models) {
            val pool = UsageFormatters.classifyModelPool(model.label, model.modelEnum, model.id) ?: continue
            val frac = model.remainingFraction ?: continue
            val (windowKind, inferred) = UsageFormatters.classifyQuotaWindow(
                windowLabel = "",
                bucketLabel = model.label,
                bucketId = model.modelEnum,
                resetTimeIso = model.resetTime,
                nowMs = nowMs
            )
            val slot = QuotaWindowSlot(
                windowKind = windowKind,
                remainingFraction = frac,
                remainingAmount = null,
                resetTime = model.resetTime,
                windowLabel = if (windowKind == QuotaWindowKind.FIVE_HOUR) "5h" else "7d",
                inferredFromReset = inferred
            )
            if (windowKind == QuotaWindowKind.WEEKLY) {
                putBetterSlot(weeklyByPool, pool, slot)
            } else {
                putBetterSlot(fiveHourByPool, pool, slot)
            }
        }

        // 2. Explicit account quota buckets from GetUserQuotaSummary (preferred when reported)
        for (bucket in quotaBuckets) {
            val pool = UsageFormatters.classifyModelPool(bucket.label, bucket.id, bucket.windowLabel) ?: continue
            if (bucket.remainingFraction == null && bucket.remainingAmount == null) continue
            val (windowKind, inferred) = UsageFormatters.classifyQuotaWindow(
                windowLabel = bucket.windowLabel,
                bucketLabel = bucket.label,
                bucketId = bucket.id,
                resetTimeIso = bucket.resetTime,
                nowMs = nowMs
            )
            val slot = QuotaWindowSlot(
                windowKind = windowKind,
                remainingFraction = bucket.remainingFraction,
                remainingAmount = bucket.remainingAmount,
                resetTime = bucket.resetTime,
                windowLabel = bucket.windowLabel.ifBlank {
                    if (windowKind == QuotaWindowKind.FIVE_HOUR) "5h" else "7d"
                },
                inferredFromReset = inferred
            )
            if (windowKind == QuotaWindowKind.WEEKLY) {
                putBetterSlot(weeklyByPool, pool, slot, preferOverExisting = true)
            } else {
                putBetterSlot(fiveHourByPool, pool, slot, preferOverExisting = true)
            }
        }

        val poolsPresent = linkedSetOf<QuotaPoolKind>()
        models.forEach { UsageFormatters.classifyModelPool(it.label, it.modelEnum, it.id)?.let(poolsPresent::add) }
        poolsPresent.addAll(fiveHourByPool.keys)
        poolsPresent.addAll(weeklyByPool.keys)

        return listOf(QuotaPoolKind.GEMINI, QuotaPoolKind.CLAUDE_CODEX).mapNotNull { kind ->
            val f5 = fiveHourByPool[kind]
            val wk = weeklyByPool[kind]
            if (f5 != null || wk != null || kind in poolsPresent) {
                QuotaPoolSummary(kind = kind, fiveHour = f5, weekly = wk)
            } else null
        }
    }

    fun mergeStreamUpdate(delta: StreamUsageUpdate): UsageSnapshot {
        val nextUsed = delta.estimatedTokensUsed ?: estimatedTokensUsed
        val nextMax = delta.maxContextTokens ?: maxContextTokens
        return copy(
            estimatedTokensUsed = nextUsed,
            maxContextTokens = nextMax,
            estimatedAfterCompaction = if (delta.estimatedTokensUsed != null) delta.estimatedAfterCompaction else estimatedAfterCompaction,
            tokenBreakdownSummary = delta.tokenBreakdownSummary.ifBlank { tokenBreakdownSummary },
            totalConsumedCredits = delta.totalConsumedCredits?.let { maxOf(totalConsumedCredits, it) } ?: totalConsumedCredits,
            generationCount = delta.generationCount ?: generationCount,
            inputTokens = delta.inputTokens ?: inputTokens,
            cacheReadTokens = delta.cacheReadTokens ?: cacheReadTokens,
            outputTokens = delta.outputTokens ?: outputTokens,
            thinkingTokens = delta.thinkingTokens ?: thinkingTokens,
            estimatedCostUsd = delta.estimatedCostUsd ?: estimatedCostUsd,
            activePricingModelName = delta.activePricingModelName.ifBlank { activePricingModelName }
        )
    }
}

object UsageFormatters {
    fun formatTokenCount(tokens: Long): String {
        val abs = if (tokens < 0L) 0L else tokens
        return when {
            abs >= 1_000_000L -> String.format(java.util.Locale.US, "%.2fM", abs / 1_000_000.0)
            abs >= 10_000L -> String.format(java.util.Locale.US, "%.0fK", abs / 1_000.0)
            abs >= 1_000L -> String.format(java.util.Locale.US, "%.1fK", abs / 1_000.0)
            else -> abs.toString()
        }
    }

    fun formatPercent(fraction: Double?): String {
        if (fraction == null) return ""
        val pct = (fraction * 100.0).coerceIn(0.0, 100.0)
        return "${pct.toInt()}%"
    }

    fun parseResetInstantMs(rawResetTime: String): Long? {
        val trimmed = rawResetTime.trim()
        if (trimmed.isEmpty()) return null
        trimmed.toLongOrNull()?.let { n ->
            return when {
                n > 1_000_000_000_000L -> n
                n > 1_000_000_000L -> n * 1000L
                else -> null
            }
        }
        return runCatching { java.time.Instant.parse(trimmed).toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }.getOrNull()
    }

    fun formatResetCountdown(rawResetTime: String, nowMs: Long = System.currentTimeMillis()): String {
        val targetMs = parseResetInstantMs(rawResetTime) ?: return ""
        val diffSec = (targetMs - nowMs) / 1000L
        if (diffSec <= 0L) return AppI18n.current.quotaResetSoon
        val days = diffSec / 86400L
        val hours = (diffSec % 86400L) / 3600L
        val mins = (diffSec % 3600L) / 60L
        return AppI18n.current.formatResetAfter(days, hours, mins)
    }

    fun formatResetWithClockTime(
        rawResetTime: String,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: java.time.ZoneId = java.time.ZoneId.systemDefault()
    ): String {
        val targetMs = parseResetInstantMs(rawResetTime) ?: return ""
        val countdown = formatResetCountdown(rawResetTime, nowMs)
        val zdt = java.time.Instant.ofEpochMilli(targetMs).atZone(zoneId)
        val nowZdt = java.time.Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val pattern = if (zdt.toLocalDate() == nowZdt.toLocalDate()) "HH:mm" else "MM/dd HH:mm"
        val clock = zdt.format(java.time.format.DateTimeFormatter.ofPattern(pattern))
        return if (countdown.isNotBlank()) "$countdown ($clock)" else clock
    }

    fun classifyModelPool(
        label: String,
        modelEnum: String = "",
        id: String = ""
    ): QuotaPoolKind? {
        val text = "$label $modelEnum $id".lowercase()
        val isClaudeOrCodex = text.contains("claude") ||
            text.contains("sonnet") ||
            text.contains("opus") ||
            text.contains("haiku") ||
            text.contains("anthropic") ||
            text.contains("codex") ||
            text.contains("openai") ||
            text.contains("gpt") ||
            Regex("""\bo[134](?:\b|[-_])""").containsMatchIn(text)
        if (isClaudeOrCodex) return QuotaPoolKind.CLAUDE_CODEX
        if (text.contains("gemini")) return QuotaPoolKind.GEMINI
        return null
    }

    fun classifyQuotaWindow(
        windowLabel: String,
        bucketLabel: String = "",
        bucketId: String = "",
        resetTimeIso: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): Pair<QuotaWindowKind, Boolean> {
        val meta = "$windowLabel $bucketLabel $bucketId".lowercase()
        if (meta.contains("week") ||
            meta.contains("weekly") ||
            meta.contains("7d") ||
            meta.contains("1w") ||
            meta.contains("168h") ||
            meta.contains("7_day") ||
            meta.contains("7 day") ||
            meta.contains("周")
        ) {
            return QuotaWindowKind.WEEKLY to false
        }
        if (meta.contains("5h") ||
            meta.contains("5-h") ||
            meta.contains("5 h") ||
            meta.contains("5_h") ||
            meta.contains("300m") ||
            meta.contains("five_hour") ||
            meta.contains("five hour") ||
            meta.contains("five-hour") ||
            meta.contains("5小时") ||
            meta.contains("session")
        ) {
            return QuotaWindowKind.FIVE_HOUR to false
        }
        val resetMs = parseResetInstantMs(resetTimeIso)
        if (resetMs != null) {
            val diffHours = (resetMs - nowMs) / 3_600_000.0
            if (diffHours > 12.0) {
                return QuotaWindowKind.WEEKLY to true
            }
        }
        return QuotaWindowKind.FIVE_HOUR to true
    }

    fun conciseModelLabel(label: String, fallback: String = AppI18n.current.modelDefaultFallback): String {
        val clean = label.trim().ifBlank { fallback.trim() }
        if (clean.isEmpty()) return AppI18n.current.modelDefaultFallback
        return clean
            .replace(" (Thinking)", "", ignoreCase = true)
            .replace("Thinking", "", ignoreCase = true)
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
