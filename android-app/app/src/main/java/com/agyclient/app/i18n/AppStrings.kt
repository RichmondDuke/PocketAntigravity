package com.agyclient.app.i18n

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class AppLanguage(val code: String) {
    SYSTEM("system"),
    ZH_CN("zh-CN"),
    EN("en");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            values().firstOrNull { it.code.equals(code, ignoreCase = true) } ?: SYSTEM
    }
}

data class AppSettings(
    val language: AppLanguage = AppLanguage.SYSTEM,
    val preferWebRtcP2p: Boolean = false,
    val autoRefreshOnResume: Boolean = true,
    val keepAliveServiceEnabled: Boolean = true,
    val approvalAlertsEnabled: Boolean = true,
    val replyAlertsEnabled: Boolean = true,
    val defaultCollapseProcess: Boolean = true
)

interface AppStrings {
    val isEn: Boolean
    // Common
    val back: String
    val backToHome: String
    val close: String
    val cancel: String
    val save: String
    val apply: String
    val confirm: String
    val refresh: String
    val refreshing: String
    val clear: String
    val delete: String
    val copy: String
    val copied: String
    val copyAll: String
    val copiedAll: String
    val share: String
    val retry: String
    val reset: String
    val done: String
    val open: String
    val inspect: String
    val exportLabel: String
    val detailLabel: String
    val previewLabel: String
    val downloadLabel: String
    val switchLabel: String
    val currentLabel: String
    val activeLabel: String
    val recommended: String
    val yesOn: String
    val noOff: String

    // Home Screen
    val homeTitle: String
    val homeSubtitle: String
    val cdLogs: String
    val cdSettings: String
    val cdQrScan: String
    val cdImportToken: String
    val cdBatteryWhitelist: String
    val cdAddLink: String
    val crashBannerTitle: String
    val crashCopyStack: String
    val crashCopiedStack: String
    val crashDismiss: String
    val desktopInstancesTitle: String
    val desktopInstancesEmpty: String
    val savedHostsHeader: String
    val noSavedHostsTitle: String
    val noSavedHostsDesc: String
    val pasteLink: String
    val scanQr: String
    val needsApprovalTitle: String
    val approveSelected: String
    val highRiskBatchHint: String
    val riskLow: String
    val riskStandard: String
    val riskHigh: String
    val answerBtn: String
    val googleSignedInDefault: String
    val connectDeviceGoogleAccount: String
    val authModeGms: String
    val authModeOauth: String
    val authModeBearer: String
    val authModeCookie: String
    val authModeNone: String
    val cdSignOut: String
    val savedAccountsTitle: String
    val otherDeviceAccountsAdd: String
    val detectedDeviceAccounts: String
    val deviceAccountSignIn: String
    val browserOAuth: String
    val addDeviceAccount: String
    val addBrowserAccount: String
    val connectDirect: String
    val pairDialogTitle: String
    val pairDialogDesc: String
    val pairDialogUrlLabel: String
    val pairDialogUrlPlaceholder: String
    val pairDialogNameLabel: String
    val connectBtn: String
    val importDialogTitle: String
    val importDialogDesc: String
    val importDialogLabel: String

    // Settings Screen
    val settingsTitle: String
    val settingsSubtitle: String
    val settingsLangSection: String
    val settingsDisplayLang: String
    val settingsDisplayLangDesc: String
    val langFollowSystem: String
    val langZhCn: String
    val langEn: String
    val settingsCollapseProcess: String
    val settingsCollapseProcessDesc: String
    val settingsDispatchSection: String
    val settingsDefaultDispatchMode: String
    val settingsDefaultDispatchDesc: String
    val settingsDispatchQueue: String
    val settingsDispatchSteer: String
    val settingsAiRespLang: String
    val settingsAutonomousDefault: String
    val settingsAutonomousDesc: String
    val settingsAiCreditsDefault: String
    val settingsAiCreditsDesc: String
    val settingsConnectionSection: String
    val settingsPreferP2p: String
    val settingsPreferP2pDesc: String
    val settingsAutoResumeRefresh: String
    val settingsAutoResumeRefreshDesc: String
    val settingsKeepAliveService: String
    val settingsKeepAliveServiceDesc: String
    val settingsBatteryOptTitle: String
    val settingsBatteryOptIgnored: String
    val settingsBatteryOptNeeded: String
    val settingsBatteryActionAllow: String
    val settingsAlertsSection: String
    val settingsApprovalAlerts: String
    val settingsApprovalAlertsDesc: String
    val settingsReplyAlerts: String
    val settingsReplyAlertsDesc: String
    val settingsToolsSection: String
    val settingsSnippetsTitle: String
    val settingsSnippetsEmpty: String
    val settingsAddSnippet: String
    val settingsClearDrafts: String
    val settingsClearDraftsDesc: String
    val settingsClearDraftsDone: String
    val settingsOpenLogs: String
    val settingsOpenLogsDesc: String
    val settingsResetDefaults: String
    val settingsResetDone: String

    // Workspace Screen & Drawers
    val transportP2p: String
    val transportHttp2: String
    val transportConnecting: String
    val transportDisconnected: String
    val reconnect: String
    val conversationsTitle: String
    val newConversation: String
    val searchConvPlaceholder: String
    val unlinkedWorkspace: String
    val cloudConversation: String
    val viewGroupedByProject: String
    val viewSortedByTime: String
    val hideArchived: String
    val showArchived: String
    val archivedTag: String
    val waitingTag: String
    val stepUnit: String
    val stepsUnit: String
    val createInProject: String
    val currentAccountPrefix: String
    val notSignedIn: String
    val workspaceToolsTitle: String
    val diffToolTitle: String
    val diffToolSubtitle: String
    val artifactToolTitle: String
    val artifactToolSubtitle: String
    val logsToolTitle: String
    val logsToolSubtitle: String
    val sharedQuotaUsageTitle: String
    val clickForQuotaDetails: String
    val currentPoolTag: String
    val quota5hTitle: String
    val quotaWeeklyTitle: String
    val quotaUnreported: String
    val quotaFullWait: String
    val quotaResetSoon: String
    val contextWindowTitle: String
    val compressedTag: String
    val compressedEstTag: String

    // Composer & Quick Actions
    val composerHintRunningQueue: String
    val composerHintRunningSteer: String
    val composerHintIdle: String
    val send: String
    val stop: String
    val queueTag: String
    val steerTag: String
    val modeQueueChip: String
    val modeSteerChip: String
    val readingAttachments: String
    val removeAttachment: String
    val photoChip: String
    val fileChip: String
    val standardTier: String
    val thinkingLevelLabel: String
    val switchModelLabel: String
    val orchestratorConfigCd: String
    val quickAtFiles: String
    val quickSlashCmds: String
    val quickAddSnippet: String

    // Timeline & Approval
    val tapViewLogs: String
    val loadingWorkspaceHistory: String
    val loadingLongHint: String
    val connectedPrefix: String
    val emptyWorkspaceHint: String
    val loadingOlderSteps: String
    val scrollToBottom: String
    val thinkingProcessTitle: String
    val generatingReply: String
    val previewArtifactPrefix: String
    val copyFullText: String
    val copiedFullText: String
    val forkConversation: String
    val revertHere: String
    val executionStageDefault: String
    val executionErrorFallback: String
    val confirmRunCommandTitle: String
    val confirmAccessDir: String
    val confirmAccessFile: String
    val allowOnce: String
    val allowConversation: String
    val allowExecution: String
    val confirmApproveHigh: String
    val denyBtn: String
    val askAnswerPlaceholder: String
    val submitAnswer: String
    val skipBtn: String

    // Outbox banner
    val outboxQueuedWaitIdle: String
    val outboxSending: String
    val outboxPendingRetry: String
    val outboxPendingReconcile: String
    val outboxFailedPrefix: String
    val outboxAccepted: String
    val steerNowBtn: String
    val resendBtn: String
    val queueBtn: String
    val discardBtn: String

    // Dialogs & Sheets inside Workspace
    val filePickerTitle: String
    val filePickerHint: String
    val recentTag: String
    val slashPickerTitle: String
    val pinConv: String
    val unpinConv: String
    val renameConv: String
    val archiveConv: String
    val unarchiveConv: String
    val deleteConv: String
    val renameDialogTitle: String
    val deleteConvTitle: String
    val confirmDeleteBtn: String
    val confirmRevertBtn: String
    val revertDialogDesc: String
    val switchAccountTitle: String
    val noSavedAccountNotice: String
    val returnHomeManageAccount: String
    val pickNewConvWorkspace: String
    val defaultEmptyWorkspace: String
    val addSnippetTitle: String
    val addSnippetLabel: String

    // Usage & Model Sheets
    val usageDetailTitle: String
    val availableCreditsPrefix: String
    val sessionConsumptionTitle: String
    val distributionPrefix: String
    val tokenInput: String
    val tokenCache: String
    val tokenOutput: String
    val tokenThinking: String
    val generationRoundsPrefix: String
    val estimatedCostPrefix: String
    val noSessionUsageYet: String
    val sharedQuotaPoolsTitle: String
    val sharedQuotaPoolsDesc: String
    val noQuotaDataYet: String
    val quotaDiagPrefix: String
    val refreshQuota: String
    val modelPickerTitle: String
    val allCategoriesPrefix: String
    val fixedConfigTag: String
    val orchestratorPanelTitle: String
    val plannerPanelTitle: String
    val execModelLabel: String
    val autoSelectModel: String
    val plannerAgentMode: String
    val plannerReadOnlyMode: String
    val autonomousOnChip: String
    val autonomousOffChip: String
    val creditsOnChip: String
    val creditsOffChip: String
    val langChipAuto: String
    val langChipZh: String
    val langChipEn: String

    // Turn Diff, Artifacts, QR, Logs, Markdown
    val diffTitle: String
    val commitHint: String
    val includeUnstaged: String
    val pushAfterCommit: String
    val commitAndPush: String
    val commitOnly: String
    val filterAll: String
    val filterUnstaged: String
    val filterStaged: String
    val noDiffEmpty: String
    val discardChangesTitle: String
    val discardConfirmBtn: String
    val stagedCancel: String
    val stageBtn: String
    val discardAction: String
    val artifactsTitle: String
    val artifactSearchHint: String
    val noArtifactsEmpty: String
    val truncatedTag: String
    val viewRendered: String
    val viewSource: String
    val downloadToPhone: String
    val saveToPhone: String
    val saveAsLabel: String
    val openExternal: String
    val loadingArtifactContent: String
    val retryRead: String
    val binaryArtifactNotice: String
    val deferredBinaryNotice: String
    val serverLimit20MbNotice: String
    val downloadingLabel: String
    val chunkedDownloadBtn: String
    val askAgentSplitBtn: String
    val probeTerminalBtn: String
    val probingTerminalLabel: String
    val qrNeedCameraPerm: String
    val qrGrantCameraPerm: String
    val qrTorchCd: String
    val qrPrompt: String
    val qrSubPrompt: String
    val logsTitle: String
    val logsHeaderNote: String
    val logsEmpty: String
    val logsSaveFile: String
    val logsShareExport: String
    val mdWrap: String
    val mdWrapped: String
    val mdCopyCode: String
    val mdCopiedPathPrefix: String
    val mdCalloutNote: String
    val mdCalloutTip: String
    val mdCalloutImportant: String
    val mdCalloutWarning: String
    val mdCalloutCaution: String

    // Formatters & KeepAlive & ViewModel errors
    val otherModelsCategory: String
    val quotaGeminiPool: String
    val quotaSharedLabel: String
    val modelDefaultFallback: String
    val serviceKeepAliveTitle: String
    val serviceKeepAliveSubtitle: String
    val serviceActionStop: String
    val serviceActionDisconnect: String
    val serviceChProgressName: String
    val serviceChProgressDesc: String
    val serviceChAlertsName: String
    val serviceChAlertsDesc: String
    val serviceHighRiskAllow: String
    val serviceAllow: String
    val serviceDeny: String
    val serviceReply: String
    val serviceReplyHint: String
    val serviceReplySent: String
    val servicePublicAlertApproval: String
    val servicePublicAlertReply: String
    val remoteTerminalTitle: String
    val remoteTerminalSubtitle: String
    val remoteTerminalHint: String
    val remoteTerminalEmpty: String
    val localhostPreviewTitle: String
    val localhostPreviewSubtitle: String
    val localhostPreviewEmpty: String
    val portLabel: String
    val pathLabel: String
    val voiceInputLabel: String
    val voiceUnavailable: String
    fun formatRunningStep(title: String, count: Int): String = if (isEn) {
        "Running · ${title.ifBlank { "Step $count" }}"
    } else {
        "正在执行 · ${title.ifBlank { "步骤 $count" }}"
    }

    fun formatExecutionFailed(count: Int): String = if (isEn) {
        "Execution had errors ($count steps)"
    } else {
        "过程执行包含错误 ($count 步)"
    }

    fun formatExecutedSummary(count: Int, changedFiles: Int, durText: String): String = buildString {
        if (isEn) {
            append("Executed $count step").append(if (count > 1) "s" else "")
            if (changedFiles > 0) append(" · $changedFiles file").append(if (changedFiles > 1) "s" else "").append(" changed")
            if (durText.isNotBlank()) append(" · $durText")
        } else {
            append("已执行 $count 步")
            if (changedFiles > 0) append(" · 改动 $changedFiles 个文件")
            if (durText.isNotBlank()) append(" · $durText")
        }
    }

    fun formatThinkingHeader(durText: String, charLen: Int): String = if (isEn) {
        val d = if (durText.isNotBlank()) " · $durText" else ""
        "Thinking process$d ($charLen chars)"
    } else {
        val d = if (durText.isNotBlank()) " · $durText" else ""
        "思考过程$d ($charLen 字符)"
    }

    fun formatAllCount(total: Int): String = if (isEn) "All ($total)" else "全部 ($total)"

    fun formatLoadOlder(aboveCount: Int, totalCount: Int): String = if (isEn) {
        val tot = if (totalCount > 0) " · $totalCount total" else ""
        "Load earlier steps ($aboveCount more above$tot)"
    } else {
        val tot = if (totalCount > 0) " · 共 $totalCount 步" else ""
        "加载更早步骤 (上方还有 $aboveCount 步$tot)"
    }

    fun formatSwitchModelCurrent(label: String): String = if (isEn) {
        "Switch Model (Current: $label)"
    } else {
        "切换模型 (当前: $label)"
    }

    fun formatModelCatalogMeta(groupCount: Int, modelCount: Int): String = if (isEn) {
        "$groupCount model families · $modelCount presets"
    } else {
        "$groupCount 类模型 · $modelCount 项配置"
    }

    fun formatVariantCountBadge(variantCount: Int): String = if (isEn) {
        "$variantCount tiers"
    } else {
        "${variantCount}档思考"
    }

    fun formatRemainingQuotaHint(pct: String): String = if (isEn) {
        "Current model remaining $pct"
    } else {
        "当前模型剩余 $pct"
    }

    fun formatResetAfter(days: Long, hours: Long, mins: Long): String = if (isEn) {
        when {
            days > 0L -> "Resets in ${days}d ${hours}h"
            hours > 0L -> "Resets in ${hours}h${mins}m"
            mins > 0L -> "Resets in ${mins}m"
            else -> quotaResetSoon
        }
    } else {
        when {
            days > 0L -> "${days}天${hours}小时后重置"
            hours > 0L -> "${hours}h${mins}m后重置"
            mins > 0L -> "${mins}分钟后重置"
            else -> quotaResetSoon
        }
    }

    fun formatContextBar(pct: String, used: String, max: String, compacted: Boolean): String = if (isEn) {
        val c = if (compacted) " · Compacted" else ""
        "Context $pct ($used$max)$c".trim()
    } else {
        val c = if (compacted) " · 已压缩" else ""
        "上下文 $pct ($used$max)$c".trim()
    }

    fun formatAttachmentSizeChip(name: String, kb: Long): String = "$name (${kb}KB)"

    fun formatDiscardConfirmDesc(path: String): String = if (isEn) {
        "Runs desktop GitDiscard on $path. Uncommitted edits cannot be recovered."
    } else {
        "将调用桌面端 GitDiscard 还原 $path，未提交的修改不可恢复。"
    }

    fun formatDeleteConvDesc(title: String): String = if (isEn) {
        "Delete \"$title\" from desktop/cloud?"
    } else {
        "确定要从桌面端/云端删除 \"$title\" 吗？"
    }

    fun formatRevertTitle(stepNum: Int): String = if (isEn) {
        "Revert to Step #$stepNum?"
    } else {
        "回退到 Step #$stepNum？"
    }

    fun formatQuotaWindowPair(prefix5h: String, prefixW: String, has5h: Boolean, r5: String?, hasW: Boolean, rw: String?): Pair<String, String> =
        if (isEn) {
            val s5 = if (has5h) r5.orEmpty() else quotaUnreported
            val sw = if (hasW) rw.orEmpty() else quotaUnreported
            "$prefix5h $s5" to "$prefixW $sw"
        } else {
            val s5 = if (has5h) r5.orEmpty() else quotaUnreported
            val sw = if (hasW) rw.orEmpty() else quotaUnreported
            "$prefix5h $s5" to "$prefixW $sw"
        }
}

object ZhCnStrings : AppStrings {
    override val isEn = false
    override val back = "返回"
    override val backToHome = "返回首页"
    override val close = "关闭"
    override val cancel = "取消"
    override val save = "保存"
    override val apply = "应用"
    override val confirm = "确认"
    override val refresh = "刷新"
    override val refreshing = "刷新中..."
    override val clear = "清除"
    override val delete = "删除"
    override val copy = "复制"
    override val copied = "已复制"
    override val copyAll = "复制全部"
    override val copiedAll = "已复制全文"
    override val share = "分享"
    override val retry = "重试"
    override val reset = "重置"
    override val done = "完成"
    override val open = "打开"
    override val inspect = "查看"
    override val exportLabel = "导出"
    override val detailLabel = "详情"
    override val previewLabel = "预览"
    override val downloadLabel = "下载"
    override val switchLabel = "切换"
    override val currentLabel = "当前"
    override val activeLabel = "当前"
    override val recommended = "推荐"
    override val yesOn = "开启"
    override val noOff = "关闭"

    override val homeTitle = "PocketAntigravity"
    override val homeSubtitle = "Google Boq / WebRTC P2P 直连协议"
    override val cdLogs = "连接日志"
    override val cdSettings = "设置"
    override val cdQrScan = "扫码配对"
    override val cdImportToken = "导入令牌"
    override val cdBatteryWhitelist = "电池白名单"
    override val cdAddLink = "添加链接"
    override val crashBannerTitle = "检测到上次异常退出堆栈（可复制发给开发者排查）"
    override val crashCopyStack = "复制完整堆栈"
    override val crashCopiedStack = "已复制堆栈"
    override val crashDismiss = "忽略并清除"
    override val desktopInstancesTitle = "桌面在线实例 (官方云端拉取)"
    override val desktopInstancesEmpty = "暂未拉取到在线桌面实例。请确保电脑端 Antigravity 已登录同一 Google 账号并开启 Remote Control，或直接点击右下角 + 粘贴 /r/... 链接。"
    override val savedHostsHeader = "已配对 / 粘贴的主机"
    override val noSavedHostsTitle = "还没有保存 Remote Control 链接"
    override val noSavedHostsDesc = "登录后可自动发现桌面实例，也可粘贴 https://antigravity.google.com/r/<instanceId> 直接原生直连，无需加载网页。"
    override val pasteLink = "粘贴链接"
    override val scanQr = "扫码识别"
    override val needsApprovalTitle = "需要你确认"
    override val approveSelected = "放行已选"
    override val highRiskBatchHint = "含高危命令默认不勾选；建议审阅后再放行。"
    override val riskLow = "低风险"
    override val riskStandard = "需确认"
    override val riskHigh = "高危"
    override val answerBtn = "去回答"
    override val googleSignedInDefault = "Google 账号已登录"
    override val connectDeviceGoogleAccount = "接入本机 Google 服务账号"
    override val authModeGms = "本机 GMS 直接签发令牌"
    override val authModeOauth = "本机 Google 账号 OAuth (支持后台自动续期)"
    override val authModeBearer = "已导入 Bearer 令牌"
    override val authModeCookie = "1P SAPISIDHASH Cookie 鉴权"
    override val authModeNone = "选择手机里已登录的 Google 账号一键鉴权"
    override val cdSignOut = "退出登录"
    override val savedAccountsTitle = "已保存账号 · 点击即切换"
    override val otherDeviceAccountsAdd = "添加本机其他 Google 账号:"
    override val detectedDeviceAccounts = "检测到本机已登录账号 (点击直连):"
    override val deviceAccountSignIn = "本机账号登录"
    override val browserOAuth = "浏览器 OAuth"
    override val addDeviceAccount = "+ 本机账号"
    override val addBrowserAccount = "+ 浏览器新账号"
    override val connectDirect = "直连"
    override val pairDialogTitle = "输入 Remote Control 链接"
    override val pairDialogDesc = "支持官方 /r/... 链接、AccountChooser 跳转链接或纯 instanceId，自动提取并通过原生协议直连。"
    override val pairDialogUrlLabel = "官方链接或 instanceId"
    override val pairDialogUrlPlaceholder = "antigravity.google.com/r/... 或 AccountChooser"
    override val pairDialogNameLabel = "主机备注 (可选)"
    override val connectBtn = "连接"
    override val importDialogTitle = "导入 Google 凭证 (可选)"
    override val importDialogDesc = "若无需经浏览器 OAuth，可粘贴 ya29... Bearer Token 或含有 SAPISID= 的 Cookie 字符串。"
    override val importDialogLabel = "Token 或 Cookie"

    override val settingsTitle = "设置"
    override val settingsSubtitle = "多语言、传输通道、后台保活与默认策略"
    override val settingsLangSection = "语言与展示"
    override val settingsDisplayLang = "界面语言"
    override val settingsDisplayLangDesc = "切换后立即生效，无需断连重进"
    override val langFollowSystem = "跟随系统"
    override val langZhCn = "简体中文"
    override val langEn = "English"
    override val settingsCollapseProcess = "默认折叠执行步骤与思考过程"
    override val settingsCollapseProcessDesc = "开启后会话消息默认直接输出回复，执行步骤和思考仅保留折叠标题"
    override val settingsDispatchSection = "默认发送与编排策略"
    override val settingsDefaultDispatchMode = "运行中默认发送模式"
    override val settingsDefaultDispatchDesc = "任务执行期间发送新消息时的默认行为"
    override val settingsDispatchQueue = "排队 (Queue)"
    override val settingsDispatchSteer = "引导 (Steer)"
    override val settingsAiRespLang = "Agent / Orchestrator 回复语言"
    override val settingsAutonomousDefault = "自主连续执行"
    override val settingsAutonomousDesc = "关闭则高危/关键规划更保守分步确认"
    override val settingsAiCreditsDefault = "配额不足时允许使用 AI Credits"
    override val settingsAiCreditsDesc = "超出常规 5 小时/周配额池时回退消耗 Credits"
    override val settingsConnectionSection = "连接与后台保活"
    override val settingsPreferP2p = "优先启用 WebRTC P2P 直连"
    override val settingsPreferP2pDesc = "默认关闭（推荐走 HTTP/2 稳定中继）；仅无 VPN 的直连局域网建议开启 P2P"
    override val settingsAutoResumeRefresh = "切回前台自动同步状态"
    override val settingsAutoResumeRefreshDesc = "从后台返回 App 时自动重连断线隧道并同步最新对话步骤"
    override val settingsKeepAliveService = "启用后台保活前台服务"
    override val settingsKeepAliveServiceDesc = "锁定 Wi-Fi/CPU 并在通知栏显示桌面任务实时进度"
    override val settingsBatteryOptTitle = "电池优化白名单"
    override val settingsBatteryOptIgnored = "已豁免系统休眠限制，长连接更稳定"
    override val settingsBatteryOptNeeded = "尚未加入白名单，息屏后可能被系统挂起连接"
    override val settingsBatteryActionAllow = "去放行"
    override val settingsAlertsSection = "通知提醒"
    override val settingsApprovalAlerts = "需要确认/审批时推送通知"
    override val settingsApprovalAlertsDesc = "含命令与文件读写权限通知栏快捷放行按钮"
    override val settingsReplyAlerts = "任务回复完成时推送通知"
    override val settingsReplyAlertsDesc = "后台等待的桌面 Agent 执行完毕后立即提醒"
    override val settingsToolsSection = "常用词、草稿与诊断"
    override val settingsSnippetsTitle = "输入框快捷常用词"
    override val settingsSnippetsEmpty = "暂无自定义常用词"
    override val settingsAddSnippet = "+ 添加常用词"
    override val settingsClearDrafts = "清除全部会话未发送草稿"
    override val settingsClearDraftsDesc = "释放本地缓存的输入框草稿文本"
    override val settingsClearDraftsDone = "已清除全部会话草稿"
    override val settingsOpenLogs = "查看 / 导出连接诊断日志"
    override val settingsOpenLogsDesc = "排查 WebRTC ICE、Boq HTTP/2 及恢复记录"
    override val settingsResetDefaults = "恢复默认设置"
    override val settingsResetDone = "已恢复默认设置"

    override val transportP2p = "P2P直连"
    override val transportHttp2 = "HTTP/2 直连"
    override val transportConnecting = "握手中..."
    override val transportDisconnected = "未连接"
    override val reconnect = "重连"
    override val conversationsTitle = "对话列表"
    override val newConversation = "新建对话"
    override val searchConvPlaceholder = "搜索标题 / 项目 / 工作区..."
    override val unlinkedWorkspace = "未关联工作区"
    override val cloudConversation = "云端会话"
    override val viewGroupedByProject = "视图: 按项目分组"
    override val viewSortedByTime = "视图: 按时间排序"
    override val hideArchived = "隐藏归档"
    override val showArchived = "显示归档"
    override val archivedTag = "已归档"
    override val waitingTag = "待确认"
    override val stepUnit = "步"
    override val stepsUnit = "步"
    override val createInProject = "在该项目新建对话"
    override val currentAccountPrefix = "当前账号:"
    override val notSignedIn = "未登录"
    override val workspaceToolsTitle = "工作区工具"
    override val diffToolTitle = "代码变更 (Diff / Git)"
    override val diffToolSubtitle = "查看本轮文件修改、暂存或提交推送"
    override val artifactToolTitle = "产物预览与下载"
    override val artifactToolSubtitle = "预览 Markdown / 代码 / 图片产物或保存到本地"
    override val logsToolTitle = "连接诊断日志"
    override val logsToolSubtitle = "查看 WebRTC / HTTP2 握手与发送恢复记录并导出"
    override val sharedQuotaUsageTitle = "共享配额与用量"
    override val clickForQuotaDetails = "点击查看详细上下文与配额数据"
    override val currentPoolTag = "当前池"
    override val quota5hTitle = "5小时额度"
    override val quotaWeeklyTitle = "周额度"
    override val quotaUnreported = "未上报"
    override val quotaFullWait = "满额待使用"
    override val quotaResetSoon = "即将重置"
    override val contextWindowTitle = "上下文窗口"
    override val compressedTag = " · 已压缩"
    override val compressedEstTag = "(已压缩估算)"

    override val composerHintRunningQueue = "任务进行中，输入将在结束后排队发送..."
    override val composerHintRunningSteer = "任务进行中，输入将直接作为引导发送..."
    override val composerHintIdle = "输入指令 (@ 引用文件，/ 技能，下方可附截图/文件)..."
    override val send = "发送"
    override val stop = "停止"
    override val queueTag = "排队"
    override val steerTag = "引导"
    override val modeQueueChip = "模式: 排队"
    override val modeSteerChip = "模式: 引导"
    override val readingAttachments = "读取附件..."
    override val removeAttachment = "移除附件"
    override val photoChip = "图片"
    override val fileChip = "文件"
    override val standardTier = "标准"
    override val thinkingLevelLabel = "思考程度"
    override val switchModelLabel = "切换模型"
    override val orchestratorConfigCd = "Orchestrator 细化配置"
    override val quickAtFiles = "@ 文件"
    override val quickSlashCmds = "/ 指令"
    override val quickAddSnippet = "+ 常用词"

    override val tapViewLogs = "点击查看 / 导出连接诊断日志"
    override val loadingWorkspaceHistory = "正在拉取会话与桌面历史..."
    override val loadingLongHint = "若等待过久，可查看或导出连接诊断日志"
    override val connectedPrefix = "已连接"
    override val emptyWorkspaceHint = "输入指令开始工作，点右上角工具抽屉可随时查看 Diff 与产物。"
    override val loadingOlderSteps = "正在加载更早步骤..."
    override val scrollToBottom = "回到底部"
    override val thinkingProcessTitle = "思考过程"
    override val generatingReply = "正在思考与生成回复..."
    override val previewArtifactPrefix = "预览产物:"
    override val copyFullText = "复制全文"
    override val copiedFullText = "已复制全文"
    override val forkConversation = "分叉对话"
    override val revertHere = "回退到此处"
    override val executionStageDefault = "执行阶段"
    override val executionErrorFallback = "执行出错"
    override val confirmRunCommandTitle = "是否运行此终端命令？"
    override val confirmAccessDir = "允许访问此目录？"
    override val confirmAccessFile = "允许访问此文件？"
    override val allowOnce = "允许一次"
    override val allowConversation = "本对话允许"
    override val allowExecution = "允许执行"
    override val confirmApproveHigh = "确认放行"
    override val denyBtn = "拒绝"
    override val askAnswerPlaceholder = "或直接输入你的回答..."
    override val submitAnswer = "提交回答"
    override val skipBtn = "跳过"

    override val outboxQueuedWaitIdle = "排队中 · 当前任务结束后自动发送"
    override val outboxSending = "正在发送..."
    override val outboxPendingRetry = "离线队列 · 等待恢复重发"
    override val outboxPendingReconcile = "断网待对账确认..."
    override val outboxFailedPrefix = "发送失败"
    override val outboxAccepted = "已确认"
    override val steerNowBtn = "立即引导"
    override val resendBtn = "重发"
    override val queueBtn = "排队"
    override val discardBtn = "撤销"

    override val filePickerTitle = "@ 引用工作区文件"
    override val filePickerHint = "输入文件名或路径关键字..."
    override val recentTag = "最近"
    override val slashPickerTitle = "/ 斜杠命令与技能"
    override val pinConv = "置顶对话"
    override val unpinConv = "取消置顶"
    override val renameConv = "重命名标题"
    override val archiveConv = "归档隐藏"
    override val unarchiveConv = "取消归档"
    override val deleteConv = "删除会话"
    override val renameDialogTitle = "重命名会话"
    override val deleteConvTitle = "删除该对话？"
    override val confirmDeleteBtn = "确认删除"
    override val confirmRevertBtn = "确认回退"
    override val revertDialogDesc = "将调用 RevertToCascadeStep 撤回后续轮次（仅回退对话记录）。"
    override val switchAccountTitle = "切换 Google 账号"
    override val noSavedAccountNotice = "尚未保存账号，请返回首页添加账号。"
    override val returnHomeManageAccount = "返回首页管理或添加账号"
    override val pickNewConvWorkspace = "选择新对话的工作区"
    override val defaultEmptyWorkspace = "默认空工作区"
    override val addSnippetTitle = "添加快捷指令"
    override val addSnippetLabel = "常用词 / 路径 / 斜杠命令"

    override val usageDetailTitle = "用量与共享额度"
    override val availableCreditsPrefix = "可用 Credits:"
    override val sessionConsumptionTitle = "当前对话实时消耗"
    override val distributionPrefix = "分布:"
    override val tokenInput = "输入"
    override val tokenCache = "缓存"
    override val tokenOutput = "输出"
    override val tokenThinking = "思考"
    override val generationRoundsPrefix = "调用轮次:"
    override val estimatedCostPrefix = "估算费用:"
    override val noSessionUsageYet = "尚未收到本会话的上下文与 Token 用量事件，发送消息或运行步骤后将自动更新。"
    override val sharedQuotaPoolsTitle = "共享额度池"
    override val sharedQuotaPoolsDesc = "同系列模型共享限额，按 Gemini 与 Claude / Codex 两类显示 5 小时及周额度"
    override val noQuotaDataYet = "暂未获取到模型或账户配额数据，可点击右上角「刷新」重试。"
    override val quotaDiagPrefix = "配额诊断:"
    override val refreshQuota = "刷新配额"
    override val modelPickerTitle = "选择模型与思考程度"
    override val allCategoriesPrefix = "全部"
    override val fixedConfigTag = "固定配置"
    override val orchestratorPanelTitle = "Orchestrator 编排与执行配置"
    override val plannerPanelTitle = "规划与执行细化配置 (Planner)"
    override val execModelLabel = "执行器模型"
    override val autoSelectModel = "自动选择 (Auto)"
    override val plannerAgentMode = "Agent 编排执行"
    override val plannerReadOnlyMode = "仅规划只读 (Plan)"
    override val autonomousOnChip = "✓ 自主连续执行"
    override val autonomousOffChip = "○ 分步确认"
    override val creditsOnChip = "✓ 使用 AI Credits"
    override val creditsOffChip = "○ 默认额度池"
    override val langChipAuto = "语言:自动"
    override val langChipZh = "中文"
    override val langChipEn = "EN"

    override val diffTitle = "本轮代码变更"
    override val commitHint = "输入 Git Commit 说明..."
    override val includeUnstaged = "含未暂存"
    override val pushAfterCommit = "同时 Push"
    override val commitAndPush = "提交并推送"
    override val commitOnly = "Commit"
    override val filterAll = "全部"
    override val filterUnstaged = "未暂存"
    override val filterStaged = "已暂存"
    override val noDiffEmpty = "暂无可展示的文件 Diff"
    override val discardChangesTitle = "确认丢弃文件改动？"
    override val discardConfirmBtn = "确认还原"
    override val stagedCancel = "已暂存(取消)"
    override val stageBtn = "暂存 Stage"
    override val discardAction = "还原"
    override val artifactsTitle = "产物与交付文件"
    override val artifactSearchHint = "筛选文件名、产物报告或图片..."
    override val noArtifactsEmpty = "当前对话暂未发现产物；生成报告、代码文件或图片后可在此预览或下载"
    override val truncatedTag = "已截断"
    override val viewRendered = "渲染视图"
    override val viewSource = "源码"
    override val downloadToPhone = "下载到手机"
    override val saveToPhone = "保存到手机"
    override val saveAsLabel = "另存为..."
    override val openExternal = "外部打开"
    override val loadingArtifactContent = "正在从桌面端读取产物内容..."
    override val retryRead = "重试读取"
    override val binaryArtifactNotice = "当前文件类型不支持内联文本渲染，请点击下方「保存到手机」或「外部打开」。"
    override val deferredBinaryNotice = "此文件不支持内联预览或超过 5MB，尚未传输内容数据。点击下方「下载到手机」开始传输并查看实时进度。"
    override val serverLimit20MbNotice = "该文件超过桌面端 ReadFile 20MB 硬限制，将尝试通过桌面终端 4MB 分片 + SHA-256 校验流式下载（若网关拦截终端 RPC，可改用「让桌面 Agent 切片」）。"
    override val downloadingLabel = "正在下载"
    override val chunkedDownloadBtn = "分片下载 (>20MB)"
    override val askAgentSplitBtn = "让桌面 Agent 切片"
    override val probeTerminalBtn = "探测终端通道"
    override val probingTerminalLabel = "探测中..."
    override val qrNeedCameraPerm = "需要相机权限以扫描桌面配对二维码"
    override val qrGrantCameraPerm = "授予相机权限"
    override val qrTorchCd = "手电筒"
    override val qrPrompt = "请对准桌面端「在手机上打开 / Remote Control」二维码"
    override val qrSubPrompt = "扫码后将自动导入并启用后台长连接保活外壳"
    override val logsTitle = "连接诊断日志"
    override val logsHeaderNote = "日志已自动脱敏，可放心复制或导出发给排查。"
    override val logsEmpty = "暂无连接记录，尝试登录或连接主机后查看"
    override val logsSaveFile = "保存文件"
    override val logsShareExport = "分享导出"
    override val mdWrap = "换行"
    override val mdWrapped = "已换行"
    override val mdCopyCode = "复制代码"
    override val mdCopiedPathPrefix = "已复制路径:"
    override val mdCalloutNote = "说明 NOTE"
    override val mdCalloutTip = "提示 TIP"
    override val mdCalloutImportant = "重要 IMPORTANT"
    override val mdCalloutWarning = "注意 WARNING"
    override val mdCalloutCaution = "警告 CAUTION"

    override val otherModelsCategory = "其他模型"
    override val quotaGeminiPool = "Gemini 系列"
    override val quotaSharedLabel = "共享配额"
    override val modelDefaultFallback = "模型"
    override val serviceKeepAliveTitle = "PocketAntigravity 后台保活"
    override val serviceKeepAliveSubtitle = "HTTP/2 + WebRTC 会话守护中"
    override val serviceActionStop = "停止任务"
    override val serviceActionDisconnect = "断开保活"
    override val serviceChProgressName = "Antigravity 远程实时进度与保活"
    override val serviceChProgressDesc = "维持后台连接并显示桌面 Agent 实时步骤进度"
    override val serviceChAlertsName = "Agent 审批与完成提醒"
    override val serviceChAlertsDesc = "桌面 Agent 等待确认或完成任务时提醒，支持通知栏直接放行/拒绝"
    override val serviceHighRiskAllow = "高危放行"
    override val serviceAllow = "允许"
    override val serviceDeny = "拒绝"
    override val serviceReply = "回复引导"
    override val serviceReplyHint = "输入指令并发送给 Agent..."
    override val serviceReplySent = "已发送回复给 Agent"
    override val servicePublicAlertApproval = "Agent 等待确认（解锁查看详情）"
    override val servicePublicAlertReply = "Agent 有新回复（解锁查看详情）"
    override val remoteTerminalTitle = "远程终端"
    override val remoteTerminalSubtitle = "实时连接桌面 Shell 输出与输入"
    override val remoteTerminalHint = "输入命令后发送..."
    override val remoteTerminalEmpty = "等待终端输出..."
    override val localhostPreviewTitle = "Localhost 预览"
    override val localhostPreviewSubtitle = "通过 FetchSandboxPort 代理桌面开发服务"
    override val localhostPreviewEmpty = "输入桌面本地端口（如 3000 / 5173）并点击打开"
    override val portLabel = "端口"
    override val pathLabel = "路径"
    override val voiceInputLabel = "语音输入"
    override val voiceUnavailable = "当前设备不支持系统语音识别"
}

object EnStrings : AppStrings {
    override val isEn = true
    override val back = "Back"
    override val backToHome = "Back to Home"
    override val close = "Close"
    override val cancel = "Cancel"
    override val save = "Save"
    override val apply = "Apply"
    override val confirm = "Confirm"
    override val refresh = "Refresh"
    override val refreshing = "Refreshing..."
    override val clear = "Clear"
    override val delete = "Delete"
    override val copy = "Copy"
    override val copied = "Copied"
    override val copyAll = "Copy All"
    override val copiedAll = "Copied All"
    override val share = "Share"
    override val retry = "Retry"
    override val reset = "Reset"
    override val done = "Done"
    override val open = "Open"
    override val inspect = "View"
    override val exportLabel = "Export"
    override val detailLabel = "Details"
    override val previewLabel = "Preview"
    override val downloadLabel = "Download"
    override val switchLabel = "Switch"
    override val currentLabel = "Current"
    override val activeLabel = "Active"
    override val recommended = "Recommended"
    override val yesOn = "On"
    override val noOff = "Off"

    override val homeTitle = "PocketAntigravity"
    override val homeSubtitle = "Google Boq / WebRTC P2P Direct Protocol"
    override val cdLogs = "Connection Logs"
    override val cdSettings = "Settings"
    override val cdQrScan = "Scan QR"
    override val cdImportToken = "Import Token"
    override val cdBatteryWhitelist = "Battery Whitelist"
    override val cdAddLink = "Add Link"
    override val crashBannerTitle = "Previous crash trace detected (copy to debug)"
    override val crashCopyStack = "Copy Stack Trace"
    override val crashCopiedStack = "Stack Copied"
    override val crashDismiss = "Dismiss"
    override val desktopInstancesTitle = "Online Desktop Instances (Cloud)"
    override val desktopInstancesEmpty = "No online desktop instances found yet. Make sure Antigravity desktop is signed into the same Google account with Remote Control enabled, or tap + below to paste a /r/... link."
    override val savedHostsHeader = "Paired / Saved Hosts"
    override val noSavedHostsTitle = "No Remote Control links saved"
    override val noSavedHostsDesc = "Sign in to auto-discover desktops, or paste https://antigravity.google.com/r/<instanceId> to connect natively without WebView."
    override val pasteLink = "Paste Link"
    override val scanQr = "Scan QR"
    override val needsApprovalTitle = "Needs Your Approval"
    override val approveSelected = "Approve Selected"
    override val highRiskBatchHint = "High-risk commands are unchecked by default; review carefully before approving."
    override val riskLow = "Low Risk"
    override val riskStandard = "Review"
    override val riskHigh = "High Risk"
    override val answerBtn = "Answer"
    override val googleSignedInDefault = "Google Account Signed In"
    override val connectDeviceGoogleAccount = "Connect Device Google Account"
    override val authModeGms = "Device GMS Direct Token"
    override val authModeOauth = "Google OAuth (Auto Background Refresh)"
    override val authModeBearer = "Manual Bearer Token"
    override val authModeCookie = "1P SAPISIDHASH Cookie Auth"
    override val authModeNone = "Pick a Google account signed in on this device"
    override val cdSignOut = "Sign Out"
    override val savedAccountsTitle = "Saved Accounts · Tap to Switch"
    override val otherDeviceAccountsAdd = "Add Another Device Google Account:"
    override val detectedDeviceAccounts = "Detected Device Accounts (Tap to Sign In):"
    override val deviceAccountSignIn = "Device Sign-In"
    override val browserOAuth = "Browser OAuth"
    override val addDeviceAccount = "+ Device Account"
    override val addBrowserAccount = "+ Browser Account"
    override val connectDirect = "Connect"
    override val pairDialogTitle = "Enter Remote Control Link"
    override val pairDialogDesc = "Supports official /r/... links, AccountChooser redirects, or a raw instanceId via native protocol."
    override val pairDialogUrlLabel = "Remote URL or instanceId"
    override val pairDialogUrlPlaceholder = "antigravity.google.com/r/... or AccountChooser"
    override val pairDialogNameLabel = "Host Alias (Optional)"
    override val connectBtn = "Connect"
    override val importDialogTitle = "Import Google Credential (Optional)"
    override val importDialogDesc = "Paste a ya29... Bearer Token or a Cookie string containing SAPISID=."
    override val importDialogLabel = "Token or Cookie"

    override val settingsTitle = "Settings"
    override val settingsSubtitle = "Language, transport, keep-alive & default policies"
    override val settingsLangSection = "Language & Display"
    override val settingsDisplayLang = "Display Language"
    override val settingsDisplayLangDesc = "Applies immediately without disconnecting"
    override val langFollowSystem = "System"
    override val langZhCn = "简体中文"
    override val langEn = "English"
    override val settingsCollapseProcess = "Collapse Steps & Thinking by Default"
    override val settingsCollapseProcessDesc = "Directly output final responses in chat while keeping steps and thinking collapsed"
    override val settingsDispatchSection = "Messaging & Orchestrator Defaults"
    override val settingsDefaultDispatchMode = "Default Mode While Running"
    override val settingsDefaultDispatchDesc = "Behavior when sending a message while Agent is busy"
    override val settingsDispatchQueue = "Queue"
    override val settingsDispatchSteer = "Steer"
    override val settingsAiRespLang = "Agent / Orchestrator Response Language"
    override val settingsAutonomousDefault = "Autonomous Execution"
    override val settingsAutonomousDesc = "Disable for more conservative step-by-step confirmations"
    override val settingsAiCreditsDefault = "Use AI Credits Fallback"
    override val settingsAiCreditsDesc = "Fall back to AI Credits when standard 5h / weekly pool is exhausted"
    override val settingsConnectionSection = "Connection & Background Keep-Alive"
    override val settingsPreferP2p = "Prefer WebRTC P2P Direct"
    override val settingsPreferP2pDesc = "Off by default (uses reliable HTTP/2 Relay); enable only on direct LAN without VPN"
    override val settingsAutoResumeRefresh = "Auto-Refresh on Foreground Resume"
    override val settingsAutoResumeRefreshDesc = "Verify tunnel health and sync latest steps when returning to app"
    override val settingsKeepAliveService = "Background Keep-Alive Service"
    override val settingsKeepAliveServiceDesc = "Hold Wi-Fi/CPU locks and show live progress in notification shade"
    override val settingsBatteryOptTitle = "Battery Optimization Exemption"
    override val settingsBatteryOptIgnored = "Exempted from system doze for stable long connections"
    override val settingsBatteryOptNeeded = "Not exempted yet; background sockets may sleep on lock screen"
    override val settingsBatteryActionAllow = "Allow"
    override val settingsAlertsSection = "Notifications & Alerts"
    override val settingsApprovalAlerts = "Approval Prompt Alerts"
    override val settingsApprovalAlertsDesc = "Push actionable Allow / Deny notifications for pending commands & file access"
    override val settingsReplyAlerts = "Agent Reply Alerts"
    override val settingsReplyAlertsDesc = "Notify when a background Agent turn finishes"
    override val settingsToolsSection = "Snippets, Drafts & Diagnostics"
    override val settingsSnippetsTitle = "Composer Quick Snippets"
    override val settingsSnippetsEmpty = "No custom snippets saved"
    override val settingsAddSnippet = "+ Add Snippet"
    override val settingsClearDrafts = "Clear Saved Composer Drafts"
    override val settingsClearDraftsDesc = "Purge cached unsent prompt drafts across conversations"
    override val settingsClearDraftsDone = "Cleared all saved drafts"
    override val settingsOpenLogs = "View / Export Connection Diagnostics"
    override val settingsOpenLogsDesc = "Inspect WebRTC ICE, Boq HTTP/2 and reconnect timeline"
    override val settingsResetDefaults = "Reset to Defaults"
    override val settingsResetDone = "Settings reset to defaults"

    override val transportP2p = "P2P Mesh"
    override val transportHttp2 = "HTTP/2 Relay"
    override val transportConnecting = "Handshake..."
    override val transportDisconnected = "Offline"
    override val reconnect = "Reconnect"
    override val conversationsTitle = "Conversations"
    override val newConversation = "New Chat"
    override val searchConvPlaceholder = "Search title / project / workspace..."
    override val unlinkedWorkspace = "No Workspace"
    override val cloudConversation = "Cloud Chat"
    override val viewGroupedByProject = "View: By Project"
    override val viewSortedByTime = "View: By Time"
    override val hideArchived = "Hide Archived"
    override val showArchived = "Show Archived"
    override val archivedTag = "Archived"
    override val waitingTag = "Waiting"
    override val stepUnit = "step"
    override val stepsUnit = "steps"
    override val createInProject = "New chat in this project"
    override val currentAccountPrefix = "Account:"
    override val notSignedIn = "Signed Out"
    override val workspaceToolsTitle = "Workspace Tools"
    override val diffToolTitle = "Code Changes (Diff / Git)"
    override val diffToolSubtitle = "Review modified files, stage or commit/push"
    override val artifactToolTitle = "Artifacts Preview & Download"
    override val artifactToolSubtitle = "Preview Markdown / code / image artifacts or save locally"
    override val logsToolTitle = "Connection Diagnostics"
    override val logsToolSubtitle = "Inspect WebRTC / HTTP2 handshake logs and export"
    override val sharedQuotaUsageTitle = "Shared Quota & Usage"
    override val clickForQuotaDetails = "Tap to inspect context & quota details"
    override val currentPoolTag = "Active Pool"
    override val quota5hTitle = "5h Limit"
    override val quotaWeeklyTitle = "Weekly Limit"
    override val quotaUnreported = "N/A"
    override val quotaFullWait = "Full"
    override val quotaResetSoon = "Resets soon"
    override val contextWindowTitle = "Context Window"
    override val compressedTag = " · Compacted"
    override val compressedEstTag = "(Compacted Est.)"

    override val composerHintRunningQueue = "Task running, prompt queues for idle..."
    override val composerHintRunningSteer = "Task running, prompt steers immediately..."
    override val composerHintIdle = "Message (@ file, / skill, attach image/file below)..."
    override val send = "Send"
    override val stop = "Stop"
    override val queueTag = "Queue"
    override val steerTag = "Steer"
    override val modeQueueChip = "Mode: Queue"
    override val modeSteerChip = "Mode: Steer"
    override val readingAttachments = "Reading files..."
    override val removeAttachment = "Remove attachment"
    override val photoChip = "Photo"
    override val fileChip = "File"
    override val standardTier = "Standard"
    override val thinkingLevelLabel = "Thinking Level"
    override val switchModelLabel = "Switch Model"
    override val orchestratorConfigCd = "Orchestrator Config"
    override val quickAtFiles = "@ Files"
    override val quickSlashCmds = "/ Commands"
    override val quickAddSnippet = "+ Snippet"

    override val tapViewLogs = "Tap to view / export connection diagnostics"
    override val loadingWorkspaceHistory = "Syncing workspace & trajectory history..."
    override val loadingLongHint = "Taking a while? Open connection logs to diagnose"
    override val connectedPrefix = "Connected to"
    override val emptyWorkspaceHint = "Type a prompt to start, or open the right drawer anytime for Diff & Artifacts."
    override val loadingOlderSteps = "Loading earlier steps..."
    override val scrollToBottom = "Bottom"
    override val thinkingProcessTitle = "Thinking Process"
    override val generatingReply = "Thinking & generating response..."
    override val previewArtifactPrefix = "Preview:"
    override val copyFullText = "Copy Reply"
    override val copiedFullText = "Reply Copied"
    override val forkConversation = "Fork Chat"
    override val revertHere = "Revert Here"
    override val executionStageDefault = "Execution Stage"
    override val executionErrorFallback = "Execution failed"
    override val confirmRunCommandTitle = "Run this terminal command?"
    override val confirmAccessDir = "Allow directory access?"
    override val confirmAccessFile = "Allow file access?"
    override val allowOnce = "Once"
    override val allowConversation = "This Chat"
    override val allowExecution = "Run"
    override val confirmApproveHigh = "Approve High-Risk"
    override val denyBtn = "Deny"
    override val askAnswerPlaceholder = "Or type your response..."
    override val submitAnswer = "Submit"
    override val skipBtn = "Skip"

    override val outboxQueuedWaitIdle = "Queued · Auto-sends when turn finishes"
    override val outboxSending = "Sending..."
    override val outboxPendingRetry = "Outbox · Waiting to retry"
    override val outboxPendingReconcile = "Reconciling after disconnect..."
    override val outboxFailedPrefix = "Failed"
    override val outboxAccepted = "Sent"
    override val steerNowBtn = "Steer Now"
    override val resendBtn = "Resend"
    override val queueBtn = "Queue"
    override val discardBtn = "Discard"

    override val filePickerTitle = "@ Reference Workspace File"
    override val filePickerHint = "Filter by file name or path..."
    override val recentTag = "Recent"
    override val slashPickerTitle = "/ Slash Commands & Skills"
    override val pinConv = "Pin Chat"
    override val unpinConv = "Unpin Chat"
    override val renameConv = "Rename Title"
    override val archiveConv = "Archive"
    override val unarchiveConv = "Unarchive"
    override val deleteConv = "Delete Chat"
    override val renameDialogTitle = "Rename Conversation"
    override val deleteConvTitle = "Delete conversation?"
    override val confirmDeleteBtn = "Delete"
    override val confirmRevertBtn = "Revert"
    override val revertDialogDesc = "Calls RevertToCascadeStep to roll back later turns (conversation history only)."
    override val switchAccountTitle = "Switch Google Account"
    override val noSavedAccountNotice = "No saved accounts yet; return Home to sign in."
    override val returnHomeManageAccount = "Manage or Add Account on Home"
    override val pickNewConvWorkspace = "Choose Workspace for New Chat"
    override val defaultEmptyWorkspace = "Default Empty Workspace"
    override val addSnippetTitle = "Add Quick Snippet"
    override val addSnippetLabel = "Snippet / Path / Slash Command"

    override val usageDetailTitle = "Usage & Shared Quotas"
    override val availableCreditsPrefix = "Credits:"
    override val sessionConsumptionTitle = "Current Conversation Usage"
    override val distributionPrefix = "Breakdown:"
    override val tokenInput = "In"
    override val tokenCache = "Cache"
    override val tokenOutput = "Out"
    override val tokenThinking = "Think"
    override val generationRoundsPrefix = "Turns:"
    override val estimatedCostPrefix = "Est. Cost:"
    override val noSessionUsageYet = "No context or token events received yet; updates automatically once a turn runs."
    override val sharedQuotaPoolsTitle = "Shared Quota Pools"
    override val sharedQuotaPoolsDesc = "Models in the same family share limits across 5-hour & weekly windows"
    override val noQuotaDataYet = "No quota data reported yet. Tap Refresh above to retry."
    override val quotaDiagPrefix = "Quota Diag:"
    override val refreshQuota = "Refresh Quota"
    override val modelPickerTitle = "Select Model & Thinking"
    override val allCategoriesPrefix = "All"
    override val fixedConfigTag = "Fixed Tier"
    override val orchestratorPanelTitle = "Orchestrator Execution Config"
    override val plannerPanelTitle = "Planner & Execution Config"
    override val execModelLabel = "Executor Model"
    override val autoSelectModel = "Auto Select"
    override val plannerAgentMode = "Agent Execution"
    override val plannerReadOnlyMode = "Plan-Only (Read-Only)"
    override val autonomousOnChip = "✓ Autonomous"
    override val autonomousOffChip = "○ Step Confirm"
    override val creditsOnChip = "✓ AI Credits"
    override val creditsOffChip = "○ Standard Pool"
    override val langChipAuto = "Lang: Auto"
    override val langChipZh = "中文"
    override val langChipEn = "EN"

    override val diffTitle = "Turn Code Changes"
    override val commitHint = "Enter Git commit message..."
    override val includeUnstaged = "Include Unstaged"
    override val pushAfterCommit = "Also Push"
    override val commitAndPush = "Commit & Push"
    override val commitOnly = "Commit"
    override val filterAll = "All"
    override val filterUnstaged = "Unstaged"
    override val filterStaged = "Staged"
    override val noDiffEmpty = "No file diffs to display"
    override val discardChangesTitle = "Discard file changes?"
    override val discardConfirmBtn = "Discard"
    override val stagedCancel = "Staged (Unstage)"
    override val stageBtn = "Stage"
    override val discardAction = "Discard"
    override val artifactsTitle = "Artifacts & Deliverables"
    override val artifactSearchHint = "Filter filename, report or image..."
    override val noArtifactsEmpty = "No artifacts detected yet; reports, code files or images will appear here"
    override val truncatedTag = "Truncated"
    override val viewRendered = "Rendered"
    override val viewSource = "Source"
    override val downloadToPhone = "Download to Device"
    override val saveToPhone = "Save to Device"
    override val saveAsLabel = "Save As..."
    override val openExternal = "Open External"
    override val loadingArtifactContent = "Loading artifact from desktop..."
    override val retryRead = "Retry"
    override val binaryArtifactNotice = "Inline preview unavailable for this file type. Use Save to Device or Open External below."
    override val deferredBinaryNotice = "Preview skipped for this file type or size (>5MB). No data transferred yet. Tap Download below to start with live progress."
    override val serverLimit20MbNotice = "This file exceeds the desktop ReadFile 20MB hard limit. Tap Chunked Download to stage 4MB parts via desktop terminal with SHA-256 verification (or Ask Agent to Split if gateway blocks terminal RPCs)."
    override val downloadingLabel = "Downloading"
    override val chunkedDownloadBtn = "Chunked Download (>20MB)"
    override val askAgentSplitBtn = "Ask Agent to Split"
    override val probeTerminalBtn = "Probe Terminal"
    override val probingTerminalLabel = "Probing..."
    override val qrNeedCameraPerm = "Camera permission is required to scan pairing QR codes"
    override val qrGrantCameraPerm = "Grant Camera Permission"
    override val qrTorchCd = "Flashlight"
    override val qrPrompt = "Point camera at Desktop \"Open on Phone / Remote Control\" QR code"
    override val qrSubPrompt = "Automatically pairs and enables background keep-alive connection"
    override val logsTitle = "Connection Diagnostics"
    override val logsHeaderNote = "Tokens are redacted automatically before copy/export."
    override val logsEmpty = "No logs yet; sign in or connect to a host to record events."
    override val logsSaveFile = "Save File"
    override val logsShareExport = "Share Export"
    override val mdWrap = "Wrap"
    override val mdWrapped = "Wrapped"
    override val mdCopyCode = "Copy Code"
    override val mdCopiedPathPrefix = "Copied path:"
    override val mdCalloutNote = "NOTE"
    override val mdCalloutTip = "TIP"
    override val mdCalloutImportant = "IMPORTANT"
    override val mdCalloutWarning = "WARNING"
    override val mdCalloutCaution = "CAUTION"

    override val otherModelsCategory = "Other Models"
    override val quotaGeminiPool = "Gemini Series"
    override val quotaSharedLabel = "Shared Quota"
    override val modelDefaultFallback = "Model"
    override val serviceKeepAliveTitle = "PocketAntigravity Keep-Alive"
    override val serviceKeepAliveSubtitle = "HTTP/2 + WebRTC session guard active"
    override val serviceActionStop = "Stop Run"
    override val serviceActionDisconnect = "Disconnect"
    override val serviceChProgressName = "Antigravity Live Progress & Keep-Alive"
    override val serviceChProgressDesc = "Maintains background link and shows live desktop agent progress"
    override val serviceChAlertsName = "Agent Approvals & Reply Alerts"
    override val serviceChAlertsDesc = "Notifies on pending approvals and completed replies with quick actions"
    override val serviceHighRiskAllow = "Allow High-Risk"
    override val serviceAllow = "Allow"
    override val serviceDeny = "Deny"
    override val serviceReply = "Reply"
    override val serviceReplyHint = "Send follow-up instruction..."
    override val serviceReplySent = "Reply sent to Agent"
    override val servicePublicAlertApproval = "Agent waiting for approval (unlock to view details)"
    override val servicePublicAlertReply = "New Agent reply (unlock to view details)"
    override val remoteTerminalTitle = "Remote Terminal"
    override val remoteTerminalSubtitle = "Live desktop shell I/O via StreamTerminalOutput"
    override val remoteTerminalHint = "Type command..."
    override val remoteTerminalEmpty = "Waiting for terminal output..."
    override val localhostPreviewTitle = "Localhost Preview"
    override val localhostPreviewSubtitle = "Proxy desktop dev server via FetchSandboxPort"
    override val localhostPreviewEmpty = "Enter a desktop localhost port (e.g. 3000 / 5173) and tap Open"
    override val portLabel = "Port"
    override val pathLabel = "Path"
    override val voiceInputLabel = "Voice"
    override val voiceUnavailable = "Speech recognition unavailable on this device"
}

object AppI18n {
    private val _languageFlow = MutableStateFlow(AppLanguage.SYSTEM)
    val languageFlow: StateFlow<AppLanguage> = _languageFlow.asStateFlow()

    private val _stringsFlow = MutableStateFlow<AppStrings>(ZhCnStrings)
    val stringsFlow: StateFlow<AppStrings> = _stringsFlow.asStateFlow()

    val current: AppStrings
        get() = _stringsFlow.value

    val isEnglish: Boolean
        get() = _stringsFlow.value.isEn

    fun resolveSystemLocale(context: Context? = null): Locale {
        if (context != null) {
            val cfg: Configuration = context.resources.configuration
            val loc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cfg.locales[0]
            } else {
                @Suppress("DEPRECATION")
                cfg.locale
            }
            if (loc != null) return loc
        }
        return Locale.getDefault()
    }

    fun resolveIsEnglish(language: AppLanguage, locale: Locale = Locale.getDefault()): Boolean =
        when (language) {
            AppLanguage.EN -> true
            AppLanguage.ZH_CN -> false
            AppLanguage.SYSTEM -> !locale.language.startsWith("zh", ignoreCase = true)
        }

    fun setLanguage(language: AppLanguage, context: Context? = null) {
        _languageFlow.value = language
        val useEn = if (language == AppLanguage.SYSTEM && context == null) {
            // Keep deterministic ZH_CN default in unit tests without explicit Context/Locale override
            // unless explicit EN or context-backed system locale is supplied.
            false
        } else {
            resolveIsEnglish(language, resolveSystemLocale(context))
        }
        _stringsFlow.value = if (useEn) EnStrings else ZhCnStrings
    }

    fun applyLanguageWithLocale(language: AppLanguage, locale: Locale) {
        _languageFlow.value = language
        _stringsFlow.value = if (resolveIsEnglish(language, locale)) EnStrings else ZhCnStrings
    }
}

val LocalAppStrings = staticCompositionLocalOf<AppStrings> { ZhCnStrings }
