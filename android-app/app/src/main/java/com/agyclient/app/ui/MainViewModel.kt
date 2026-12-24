package com.agyclient.app.ui

import android.accounts.Account
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.agyclient.app.auth.GoogleAuthManager
import com.agyclient.app.crypto.MeshKeyManager
import com.agyclient.app.data.ActiveDownloadState
import com.agyclient.app.data.AgentPermissionPresetMode
import com.agyclient.app.data.ApprovalRiskLevel
import com.agyclient.app.data.ArtifactItem
import com.agyclient.app.data.ArtifactPreviewState
import com.agyclient.app.data.AuthSession
import com.agyclient.app.data.CascadeRunStatus
import com.agyclient.app.data.CascadeStepItem
import com.agyclient.app.data.CascadeSummary
import com.agyclient.app.data.DurableOutboxStore
import com.agyclient.app.data.FilePatchDiff
import com.agyclient.app.data.ModelCatalogGrouper
import com.agyclient.app.data.ModelOption
import com.agyclient.app.data.OrchestratorOptions
import com.agyclient.app.data.OutboxDeliveryState
import com.agyclient.app.data.OutboxMessage
import com.agyclient.app.data.PendingApprovalItem
import com.agyclient.app.data.PendingInteraction
import com.agyclient.app.data.ProjectItem
import com.agyclient.app.data.PromptAttachment
import com.agyclient.app.data.RemoteHost
import com.agyclient.app.data.RemoteHostRepository
import com.agyclient.app.data.RemoteInstance
import com.agyclient.app.data.SendDispatchMode
import com.agyclient.app.data.SlashCommandItem
import com.agyclient.app.data.StepKind
import com.agyclient.app.data.StepStatus
import com.agyclient.app.data.TimelineItem
import com.agyclient.app.data.TimelineProjector
import com.agyclient.app.data.TransportKind
import com.agyclient.app.data.UsageSnapshot
import com.agyclient.app.data.UserMediaAttachment
import com.agyclient.app.data.WorkspaceFileItem
import com.agyclient.app.diag.ArtifactDownloader
import com.agyclient.app.diag.ConnectionLogEntry
import com.agyclient.app.diag.ConnectionLogStore
import com.agyclient.app.diag.TerminalChunkTransfer
import com.agyclient.app.i18n.AppI18n
import com.agyclient.app.i18n.AppLanguage
import com.agyclient.app.i18n.AppSettings
import com.agyclient.app.proto.AntigravityProto
import com.agyclient.app.protocol.ApprovalRiskClassifier
import com.agyclient.app.protocol.HostCapabilityRegistry
import com.agyclient.app.protocol.RelayInstanceMatcher
import com.agyclient.app.remote.AntigravityRpcClient
import com.agyclient.app.remote.BoqApiClient
import com.agyclient.app.voice.RemoteAudioTranscriptionClient
import com.agyclient.app.remote.DirectCloudClient
import com.agyclient.app.remote.MeshWebRtcClient
import com.agyclient.app.ui.screens.RemoteTerminalUiState
import com.agyclient.app.ui.screens.SandboxPreviewUiState
import com.agyclient.app.service.AgyActionBridge
import com.agyclient.app.service.AgyKeepAliveService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val ctx: Context = application.applicationContext
    private val hostRepo = RemoteHostRepository(ctx)
    private val outboxStore = DurableOutboxStore(ctx)
    private val workspacePrefs = ctx.getSharedPreferences("agy_workspace_prefs", Context.MODE_PRIVATE)

    val authManager = GoogleAuthManager(ctx)
    private val keyManager = MeshKeyManager(ctx)
    private val boqApi = BoqApiClient(authManager)
    private val meshClient = MeshWebRtcClient(ctx, boqApi, keyManager)
    private val rpcClient = AntigravityRpcClient(boqApi, meshClient)

    val authSession: StateFlow<AuthSession> = authManager.session
    val savedAccounts: StateFlow<List<AuthSession>> = authManager.savedAccounts
    val connectionLogs: StateFlow<List<ConnectionLogEntry>> = ConnectionLogStore.entries

    fun buildConnectionLogExport(): String = ConnectionLogStore.buildExportText(
        context = ctx,
        authSession = authManager.session.value,
        activeHost = _activeHost.value,
        transportKind = _transportKind.value,
        boqBaseUrl = boqApi.baseUrl
    )

    private fun bi(zh: String, en: String): String = if (AppI18n.isEnglish) en else zh

    fun clearConnectionLogs() {
        ConnectionLogStore.clear()
    }

    private val _isProbingTerminal = MutableStateFlow(false)
    val isProbingTerminal: StateFlow<Boolean> = _isProbingTerminal.asStateFlow()

    private val _remoteTerminalState = MutableStateFlow(RemoteTerminalUiState())
    val remoteTerminalState: StateFlow<RemoteTerminalUiState> = _remoteTerminalState.asStateFlow()

    private val _sandboxPreviewState = MutableStateFlow(SandboxPreviewUiState())
    val sandboxPreviewState: StateFlow<SandboxPreviewUiState> = _sandboxPreviewState.asStateFlow()

    private val _permissionPreset = MutableStateFlow(AgentPermissionPresetMode.UNSPECIFIED)
    val permissionPreset: StateFlow<AgentPermissionPresetMode> = _permissionPreset.asStateFlow()

    private val _pendingVoicePromptTrigger = MutableStateFlow(false)
    val pendingVoicePromptTrigger: StateFlow<Boolean> = _pendingVoicePromptTrigger.asStateFlow()

    private var remoteTerminalStreamJob: Job? = null
    private var remoteTerminalInputStreamId: String = ""
    private var remoteTerminalInputOffset: Long = 0L
    private var remoteTerminalShellKind = TerminalChunkTransfer.ShellKind.POWERSHELL

    fun requestVoicePrompt() {
        _pendingVoicePromptTrigger.value = true
    }

    fun consumeVoicePromptTrigger() {
        _pendingVoicePromptTrigger.value = false
    }

    fun handleNewRunQuickAction() {
        val uuid = _activeInstanceUuid.value
        if (!uuid.isNullOrBlank()) {
            createNewConversation()
        } else {
            val host = _hosts.value.firstOrNull()
            if (host != null && authManager.session.value.hasUsableCredential()) {
                openWorkspace(host)
            }
        }
    }

    fun refreshPermissionPreset() {
        val uuid = _activeInstanceUuid.value ?: return
        viewModelScope.launch {
            val preset = rpcClient.getPermissionPreset(uuid)
            if (preset != AgentPermissionPresetMode.UNSPECIFIED) {
                _permissionPreset.value = preset
            }
        }
    }

    fun cyclePermissionPreset() {
        val uuid = _activeInstanceUuid.value ?: return
        val next = when (_permissionPreset.value) {
            AgentPermissionPresetMode.REQUEST_REVIEW -> AgentPermissionPresetMode.AUTO
            AgentPermissionPresetMode.AUTO -> AgentPermissionPresetMode.TURBO
            AgentPermissionPresetMode.TURBO -> AgentPermissionPresetMode.REQUEST_REVIEW
            AgentPermissionPresetMode.UNSPECIFIED -> AgentPermissionPresetMode.TURBO
        }
        val prev = _permissionPreset.value
        _permissionPreset.value = next
        viewModelScope.launch {
            runCatching { rpcClient.setPermissionPreset(uuid, next) }
                .onFailure { err ->
                    _permissionPreset.value = prev
                    _workspaceError.value = bi(
                        "切换权限预设失败: ${err.message}",
                        "Failed to update permission preset: ${err.message}"
                    )
                }
        }
    }

    fun openRemoteTerminal() {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value.orEmpty()
        val ws = _workspaces.value.firstOrNull().orEmpty()
        remoteTerminalStreamJob?.cancel()
        val prevTid = _remoteTerminalState.value.terminalId
        if (prevTid.isNotBlank()) {
            viewModelScope.launch { runCatching { rpcClient.closeTerminal(uuid, prevTid, force = true) } }
        }
        remoteTerminalInputStreamId = "agy-term-${UUID.randomUUID().toString().take(8)}"
        remoteTerminalInputOffset = 0L
        _remoteTerminalState.value = RemoteTerminalUiState(isConnecting = true)

        remoteTerminalStreamJob = viewModelScope.launch {
            try {
                val info = rpcClient.createTerminal(
                    instanceUuid = uuid,
                    workspaceUri = ws,
                    conversationId = cid,
                    skipAdopt = true
                )
                remoteTerminalShellKind = TerminalChunkTransfer.detectShellKind(info.title, info.cwd, ws)
                _remoteTerminalState.value = _remoteTerminalState.value.copy(
                    terminalId = info.terminalId,
                    title = info.title,
                    cwd = info.cwd,
                    isConnecting = false,
                    isConnected = true,
                    error = null
                )
                val buf = StringBuilder()
                rpcClient.streamTerminalOutput(uuid, info.terminalId) { chunk ->
                    val cleaned = AntigravityProto.stripAnsiEscapes(chunk.text)
                    if (cleaned.isNotEmpty()) {
                        buf.append(cleaned)
                        if (buf.length > 64_000) {
                            buf.delete(0, buf.length - 48_000)
                        }
                    }
                    _remoteTerminalState.value = _remoteTerminalState.value.copy(
                        title = chunk.title.ifBlank { _remoteTerminalState.value.title },
                        cwd = chunk.cwd.ifBlank { _remoteTerminalState.value.cwd },
                        output = buf.toString(),
                        exitCode = chunk.exitCode ?: _remoteTerminalState.value.exitCode,
                        isConnected = chunk.exitCode == null
                    )
                }
                _remoteTerminalState.value = _remoteTerminalState.value.copy(isConnected = false)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _remoteTerminalState.value = _remoteTerminalState.value.copy(
                    isConnecting = false,
                    isConnected = false,
                    error = t.message ?: t.javaClass.simpleName
                )
            }
        }
    }

    fun sendRemoteTerminalCommand(command: String) {
        val uuid = _activeInstanceUuid.value ?: return
        val tid = _remoteTerminalState.value.terminalId
        if (tid.isBlank()) return
        val lineEnding = if (remoteTerminalShellKind == TerminalChunkTransfer.ShellKind.POSIX) "\n" else "\r\n"
        val payload = command + lineEnding
        viewModelScope.launch {
            runCatching {
                remoteTerminalInputOffset = rpcClient.sendTerminalCommand(
                    instanceUuid = uuid,
                    terminalId = tid,
                    command = payload,
                    inputStreamId = remoteTerminalInputStreamId,
                    initialOffset = remoteTerminalInputOffset
                )
            }.onFailure { err ->
                _remoteTerminalState.value = _remoteTerminalState.value.copy(error = err.message)
            }
        }
    }

    fun sendRemoteTerminalInterrupt() {
        val uuid = _activeInstanceUuid.value ?: return
        val tid = _remoteTerminalState.value.terminalId
        if (tid.isBlank()) return
        viewModelScope.launch {
            runCatching {
                val ack = rpcClient.sendTerminalInput(
                    instanceUuid = uuid,
                    terminalId = tid,
                    inputBytes = byteArrayOf(0x03),
                    inputStreamId = remoteTerminalInputStreamId,
                    inputOffset = remoteTerminalInputOffset
                )
                remoteTerminalInputOffset = maxOf(ack, remoteTerminalInputOffset + 1L)
            }
        }
    }

    fun clearRemoteTerminalOutput() {
        _remoteTerminalState.value = _remoteTerminalState.value.copy(output = "", error = null)
    }

    fun closeRemoteTerminal() {
        val uuid = _activeInstanceUuid.value
        val tid = _remoteTerminalState.value.terminalId
        remoteTerminalStreamJob?.cancel()
        remoteTerminalStreamJob = null
        _remoteTerminalState.value = RemoteTerminalUiState()
        if (!uuid.isNullOrBlank() && tid.isNotBlank()) {
            viewModelScope.launch {
                runCatching { rpcClient.closeTerminal(uuid, tid, force = true) }
            }
        }
    }

    fun fetchSandboxPreview(port: Int, path: String) {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value.orEmpty()
        val cleanPath = path.trim().ifBlank { "/" }.let { if (it.startsWith("/")) it else "/$it" }
        _sandboxPreviewState.value = _sandboxPreviewState.value.copy(
            portText = port.toString(),
            pathText = cleanPath,
            isLoading = true,
            error = null
        )
        viewModelScope.launch {
            runCatching {
                rpcClient.fetchSandboxPort(
                    instanceUuid = uuid,
                    conversationId = cid,
                    port = port,
                    method = "GET",
                    path = cleanPath
                )
            }.onSuccess { resp ->
                _sandboxPreviewState.value = _sandboxPreviewState.value.copy(
                    isLoading = false,
                    response = resp,
                    error = null
                )
            }.onFailure { err ->
                _sandboxPreviewState.value = _sandboxPreviewState.value.copy(
                    isLoading = false,
                    error = err.message ?: err.javaClass.simpleName
                )
            }
        }
    }

    fun probeTerminalGateway(onResult: (AntigravityRpcClient.TerminalProbeResult) -> Unit) {
        if (_isProbingTerminal.value) return
        val uuid = _activeInstanceUuid.value
        if (uuid.isNullOrBlank()) {
            onResult(
                AntigravityRpcClient.TerminalProbeResult(
                    ok = false,
                    stage = "Precheck",
                    elapsedMs = 0L,
                    detail = bi("桌面实例未连接，请先进入工作区连接主机", "Desktop instance not connected")
                )
            )
            return
        }
        val cid = _activeCascadeId.value.orEmpty()
        val ws = _workspaces.value.firstOrNull().orEmpty()
        viewModelScope.launch {
            _isProbingTerminal.value = true
            try {
                val res = rpcClient.probeTerminalChannel(
                    instanceUuid = uuid,
                    conversationId = cid,
                    workspaceUri = ws
                )
                onResult(res)
            } finally {
                _isProbingTerminal.value = false
            }
        }
    }

    data class PendingApkOpen(
        val localUriString: String?,
        val fileName: String,
        val mimeType: String
    )

    private var pendingApkOpen: PendingApkOpen? = null

    fun stagePendingApkOpen(localUriString: String?, fileName: String, mimeType: String) {
        pendingApkOpen = PendingApkOpen(localUriString, fileName, mimeType)
    }

    fun consumePendingApkOpen(): PendingApkOpen? {
        val cur = pendingApkOpen
        pendingApkOpen = null
        return cur
    }

    fun createRemoteAudioTranscriptionClient(): RemoteAudioTranscriptionClient {
        return RemoteAudioTranscriptionClient(boqApi)
    }

    fun getConnectionSummaryHeader(): String {
        val s = authManager.session.value
        val net = ConnectionLogStore.describeActiveNetwork(ctx)
        return bi(
            "网络: $net\n账号: ${s.email.ifBlank { "未登录" }} (${s.mode.name}) | 通道: ${_transportKind.value.name}",
            "Network: $net\nAccount: ${s.email.ifBlank { "Not signed in" }} (${s.mode.name}) | Transport: ${_transportKind.value.name}"
        )
    }

    private val _deviceAccounts = MutableStateFlow<List<Account>>(emptyList())
    val deviceAccounts: StateFlow<List<Account>> = _deviceAccounts.asStateFlow()

    private val _isAuthenticating = MutableStateFlow(false)
    val isAuthenticating: StateFlow<Boolean> = _isAuthenticating.asStateFlow()

    private val _authMessage = MutableStateFlow<String?>(null)
    val authMessage: StateFlow<String?> = _authMessage.asStateFlow()

    sealed class AuthUiEvent {
        data class LaunchAccountPicker(val intent: Intent) : AuthUiEvent()
        data class LaunchGmsConsent(val account: Account, val intent: Intent) : AuthUiEvent()
        data class LaunchCustomTabsOAuth(val loginHint: String? = null) : AuthUiEvent()
    }

    private val _authEvents = MutableSharedFlow<AuthUiEvent>(extraBufferCapacity = 8)
    val authEvents: SharedFlow<AuthUiEvent> = _authEvents.asSharedFlow()

    // Home host & instance state
    private val _hosts = MutableStateFlow(hostRepo.loadHosts())
    val hosts: StateFlow<List<RemoteHost>> = _hosts.asStateFlow()

    private val _snippets = MutableStateFlow(hostRepo.loadSnippets())
    val snippets: StateFlow<List<String>> = _snippets.asStateFlow()

    private val _remoteInstances = MutableStateFlow<List<RemoteInstance>>(emptyList())
    val remoteInstances: StateFlow<List<RemoteInstance>> = _remoteInstances.asStateFlow()

    private val _isRefreshingInstances = MutableStateFlow(false)
    val isRefreshingInstances: StateFlow<Boolean> = _isRefreshingInstances.asStateFlow()

    private val _instancesError = MutableStateFlow<String?>(null)
    val instancesError: StateFlow<String?> = _instancesError.asStateFlow()

    // Home Needs-You aggregation & batch approval
    private val _pendingApprovals = MutableStateFlow<List<PendingApprovalItem>>(emptyList())
    val pendingApprovals: StateFlow<List<PendingApprovalItem>> = _pendingApprovals.asStateFlow()

    private val _homePreviewInstanceUuid = MutableStateFlow<String?>(null)
    val homePreviewInstanceUuid: StateFlow<String?> = _homePreviewInstanceUuid.asStateFlow()

    private val _isBatchApproving = MutableStateFlow(false)
    val isBatchApproving: StateFlow<Boolean> = _isBatchApproving.asStateFlow()

    private val _batchApproveStatus = MutableStateFlow<String?>(null)
    val batchApproveStatus: StateFlow<String?> = _batchApproveStatus.asStateFlow()

    // Active workspace state
    private val _activeHost = MutableStateFlow<RemoteHost?>(null)
    val activeHost: StateFlow<RemoteHost?> = _activeHost.asStateFlow()

    private val _activeInstanceUuid = MutableStateFlow<String?>(null)
    val activeInstanceUuid: StateFlow<String?> = _activeInstanceUuid.asStateFlow()

    val isMeshReady: StateFlow<Boolean> = meshClient.isMeshReady
    val meshStatusMessage: StateFlow<String> = meshClient.lastStatusMessage

    private val _transportKind = MutableStateFlow(TransportKind.DISCONNECTED)
    val transportKind: StateFlow<TransportKind> = _transportKind.asStateFlow()

    private val _workspaceError = MutableStateFlow<String?>(null)
    val workspaceError: StateFlow<String?> = _workspaceError.asStateFlow()

    private val _isLoadingWorkspace = MutableStateFlow(false)
    val isLoadingWorkspace: StateFlow<Boolean> = _isLoadingWorkspace.asStateFlow()

    private val _models = MutableStateFlow<List<ModelOption>>(emptyList())
    val models: StateFlow<List<ModelOption>> = _models.asStateFlow()

    private val _selectedModelEnum = MutableStateFlow(
        workspacePrefs.getString("selected_model_enum", "").orEmpty()
    )
    val selectedModelEnum: StateFlow<String> = _selectedModelEnum.asStateFlow()

    private val _workspaces = MutableStateFlow<List<String>>(emptyList())
    val workspaces: StateFlow<List<String>> = _workspaces.asStateFlow()

    private val _projects = MutableStateFlow<List<ProjectItem>>(emptyList())
    val projects: StateFlow<List<ProjectItem>> = _projects.asStateFlow()

    private val _trajectories = MutableStateFlow<List<CascadeSummary>>(emptyList())
    val trajectories: StateFlow<List<CascadeSummary>> = _trajectories.asStateFlow()

    private val _isRefreshingConversations = MutableStateFlow(false)
    val isRefreshingConversations: StateFlow<Boolean> = _isRefreshingConversations.asStateFlow()

    private val _activeCascadeId = MutableStateFlow<String?>(null)
    val activeCascadeId: StateFlow<String?> = _activeCascadeId.asStateFlow()

    private val _activeTrajectoryId = MutableStateFlow("")
    val activeTrajectoryId: StateFlow<String> = _activeTrajectoryId.asStateFlow()

    private val _cascadeRunStatus = MutableStateFlow(CascadeRunStatus.IDLE)
    val cascadeRunStatus: StateFlow<CascadeRunStatus> = _cascadeRunStatus.asStateFlow()

    private val _steps = MutableStateFlow<List<CascadeStepItem>>(emptyList())
    val steps: StateFlow<List<CascadeStepItem>> = _steps.asStateFlow()

    private val _timelineItems = MutableStateFlow<List<TimelineItem>>(emptyList())
    val timelineItems: StateFlow<List<TimelineItem>> = _timelineItems.asStateFlow()

    private val _earliestLoadedStepIndex = MutableStateFlow(0)
    val earliestLoadedStepIndex: StateFlow<Int> = _earliestLoadedStepIndex.asStateFlow()

    private val _totalServerSteps = MutableStateFlow(0)
    val totalServerSteps: StateFlow<Int> = _totalServerSteps.asStateFlow()

    private val _isLoadingOlderSteps = MutableStateFlow(false)
    val isLoadingOlderSteps: StateFlow<Boolean> = _isLoadingOlderSteps.asStateFlow()

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    // Draft & Durable Outbox state
    private val _composerDraft = MutableStateFlow("")
    val composerDraft: StateFlow<String> = _composerDraft.asStateFlow()

    private val _sendDispatchMode = MutableStateFlow(
        runCatching {
            SendDispatchMode.valueOf(workspacePrefs.getString("send_dispatch_mode", SendDispatchMode.QUEUE.name).orEmpty())
        }.getOrDefault(SendDispatchMode.QUEUE)
    )
    val sendDispatchMode: StateFlow<SendDispatchMode> = _sendDispatchMode.asStateFlow()

    private val _outboxMessages = MutableStateFlow(outboxStore.loadAll())
    val outboxMessages: StateFlow<List<OutboxMessage>> = _outboxMessages.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<PromptAttachment>>(emptyList())
    val pendingAttachments: StateFlow<List<PromptAttachment>> = _pendingAttachments.asStateFlow()

    private val _isAttachingFiles = MutableStateFlow(false)
    val isAttachingFiles: StateFlow<Boolean> = _isAttachingFiles.asStateFlow()

    private val _orchestratorOptions = MutableStateFlow(loadSavedOrchestratorOptions())
    val orchestratorOptions: StateFlow<OrchestratorOptions> = _orchestratorOptions.asStateFlow()

    private val _appSettings = MutableStateFlow(loadSavedAppSettings())
    val appSettings: StateFlow<AppSettings> = _appSettings.asStateFlow()

    // @ File search & / Live slash commands
    private val _workspaceFiles = MutableStateFlow<List<WorkspaceFileItem>>(emptyList())
    val workspaceFiles: StateFlow<List<WorkspaceFileItem>> = _workspaceFiles.asStateFlow()

    private val _isSearchingFiles = MutableStateFlow(false)
    val isSearchingFiles: StateFlow<Boolean> = _isSearchingFiles.asStateFlow()

    private val _slashCommands = MutableStateFlow<List<SlashCommandItem>>(emptyList())
    val slashCommands: StateFlow<List<SlashCommandItem>> = _slashCommands.asStateFlow()

    // Turn Diff Review & Git VCS state
    private val _turnDiffs = MutableStateFlow<List<FilePatchDiff>>(emptyList())
    val turnDiffs: StateFlow<List<FilePatchDiff>> = _turnDiffs.asStateFlow()

    private val _isLoadingDiffs = MutableStateFlow(false)
    val isLoadingDiffs: StateFlow<Boolean> = _isLoadingDiffs.asStateFlow()

    private val _diffStatusMessage = MutableStateFlow<String?>(null)
    val diffStatusMessage: StateFlow<String?> = _diffStatusMessage.asStateFlow()

    private val _isGitBusy = MutableStateFlow(false)
    val isGitBusy: StateFlow<Boolean> = _isGitBusy.asStateFlow()

    private val _artifacts = MutableStateFlow<List<ArtifactItem>>(emptyList())
    val artifacts: StateFlow<List<ArtifactItem>> = _artifacts.asStateFlow()

    private val _isLoadingArtifacts = MutableStateFlow(false)
    val isLoadingArtifacts: StateFlow<Boolean> = _isLoadingArtifacts.asStateFlow()

    private val _artifactStatusMessage = MutableStateFlow<String?>(null)
    val artifactStatusMessage: StateFlow<String?> = _artifactStatusMessage.asStateFlow()

    data class DownloadConflictPrompt(
        val fileName: String,
        val suggestedRename: String,
        val mimeType: String,
        val bytes: ByteArray? = null,
        val stagedFile: File? = null,
        val previewUri: String = "",
        val onResult: (Result<ArtifactDownloader.SaveDownloadResult>) -> Unit
    )

    private val _artifactPreview = MutableStateFlow<ArtifactPreviewState?>(null)
    val artifactPreview: StateFlow<ArtifactPreviewState?> = _artifactPreview.asStateFlow()

    private val _downloadConflict = MutableStateFlow<DownloadConflictPrompt?>(null)
    val downloadConflict: StateFlow<DownloadConflictPrompt?> = _downloadConflict.asStateFlow()

    private val _activeDownload = MutableStateFlow<ActiveDownloadState?>(null)
    val activeDownload: StateFlow<ActiveDownloadState?> = _activeDownload.asStateFlow()

    private val _usageSnapshot = MutableStateFlow(UsageSnapshot())
    val usageSnapshot: StateFlow<UsageSnapshot> = _usageSnapshot.asStateFlow()

    private val _isRefreshingUsage = MutableStateFlow(false)
    val isRefreshingUsage: StateFlow<Boolean> = _isRefreshingUsage.asStateFlow()

    private var metadataJob: Job? = null
    private var selectJob: Job? = null
    private var streamJob: Job? = null
    private var jetboxStreamJob: Job? = null
    private var loadOlderJob: Job? = null
    private var promptEnsureJob: Job? = null
    private var artifactsJob: Job? = null
    private var previewJob: Job? = null
    private var downloadJob: Job? = null
    private var mediaHydrationJob: Job? = null
    private var usageJob: Job? = null
    private var fileSearchJob: Job? = null
    private var outboxDrainJob: Job? = null

    private val sentMediaByClientMsgId = ConcurrentHashMap<String, List<UserMediaAttachment>>()
    private val sentMediaByPromptKey = ConcurrentHashMap<String, List<UserMediaAttachment>>()
    private val hydratedThumbByUri = ConcurrentHashMap<String, String>()
    private val hydratedBytesByUri = ConcurrentHashMap<String, ByteArray>()
    private val hydratingMediaUris = ConcurrentHashMap.newKeySet<String>()
    private val failedMediaUris = ConcurrentHashMap.newKeySet<String>()
    private var ensuredPromptCascadeKey: String? = null
    private var activeSubscriberId: String = UUID.randomUUID().toString()
    private var userSelectedExplicitly: Boolean = false
    private var previousRunStatus: CascadeRunStatus = CascadeRunStatus.IDLE
    private var lastAlertedWaitingStep: Int = -1
    private var lastAlertedCascadeId: String = ""
    private var lastBackgroundPauseMs: Long = 0L
    private var lastResumeRefreshMs: Long = 0L
    private val resumeRefreshMutex = Mutex()
    private val sendRecoveryMutex = Mutex()
    private val cachedTrajectoriesByInstance = ConcurrentHashMap<String, List<CascadeSummary>>()
    private val firstChatSnapshotReady = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val streamStepBatches = MutableSharedFlow<Pair<String, List<CascadeStepItem>>>(extraBufferCapacity = 32)
    @Volatile private var activeStreamHealthyForPaging: Boolean = false
    @Volatile private var activeStreamCascadeId: String = ""

    init {
        AppI18n.setLanguage(_appSettings.value.language, ctx)
        _slashCommands.value = defaultSlashPresets()
        _snippets.value = hostRepo.loadSnippets()
        rpcClient.preferWebRtcP2p = _appSettings.value.preferWebRtcP2p
        refreshDeviceAccounts()
        registerNotificationActionBridge()

        viewModelScope.launch {
            meshClient.isMeshReady.collect { ready ->
                if (_activeInstanceUuid.value != null) {
                    _transportKind.value = if (ready) TransportKind.WEBRTC_MESH else TransportKind.HTTP2_RELAY
                }
            }
        }
        viewModelScope.launch {
            AgyKeepAliveService.isMeteredOrCellular.collect { metered ->
                rpcClient.networkGuard.isCellularOrMetered = metered
            }
        }
        viewModelScope.launch {
            AgyKeepAliveService.networkRestoredEvents.collect {
                recoverConnectionAndRefresh(
                    reason = "networkRestored",
                    pausedDurationMs = 10_000L,
                    forceDeltaSync = true
                )
            }
        }
        startOutboxLoop()
    }

    fun onAppBackgroundPause() {
        lastBackgroundPauseMs = System.currentTimeMillis()
    }

    fun onAppForegroundResume() {
        if (!_appSettings.value.autoRefreshOnResume) return
        val now = System.currentTimeMillis()
        if (now - lastResumeRefreshMs < 1_500L) return
        lastResumeRefreshMs = now
        val pausedMs = if (lastBackgroundPauseMs > 0L) (now - lastBackgroundPauseMs).coerceAtLeast(0L) else 6_000L
        viewModelScope.launch {
            recoverConnectionAndRefresh(
                reason = "ON_RESUME",
                pausedDurationMs = pausedMs,
                forceDeltaSync = true
            )
        }
    }

    private suspend fun recoverConnectionAndRefresh(
        reason: String,
        pausedDurationMs: Long,
        forceDeltaSync: Boolean
    ) {
        resumeRefreshMutex.withLock {
            if (!AgyKeepAliveService.isNetworkAvailable.value) return
            val uuid = _activeInstanceUuid.value
            val cid = _activeCascadeId.value

            if (uuid.isNullOrBlank()) {
                if (authManager.session.value.hasUsableCredential() && pausedDurationMs >= 4_000L) {
                    ConnectionLogStore.info("VM", "Foreground resume ($reason): refreshing instances")
                    rpcClient.evictStaleConnections()
                    refreshInstances()
                }
                return
            }

            val isNetworkEvent = reason == "networkRestored"
            val meshHealthy = if (rpcClient.preferWebRtcP2p) rpcClient.isMeshHealthy(uuid) else false
            ConnectionLogStore.info(
                "VM",
                "Recovery ($reason): uuid=${uuid.take(12)} cid=${cid?.take(8) ?: "-"} " +
                    "pausedMs=$pausedDurationMs meshHealthy=$meshHealthy p2p=${rpcClient.preferWebRtcP2p}"
            )

            if (isNetworkEvent || pausedDurationMs >= 20_000L) {
                rpcClient.evictStaleConnections()
            }

            if (rpcClient.preferWebRtcP2p) {
                if (!meshHealthy) {
                    rpcClient.startMeshUpgrade(uuid, force = true)
                } else if (pausedDurationMs >= 5_000L) {
                    viewModelScope.launch {
                        try {
                            val alive = rpcClient.probeMeshHealth(uuid, timeoutMs = 2_500L)
                            if (!alive && _activeInstanceUuid.value == uuid) {
                                ConnectionLogStore.warn("VM", "Mesh probe failed on $reason -> restarting P2P handshake")
                                rpcClient.evictStaleConnections()
                                rpcClient.startMeshUpgrade(uuid, force = true)
                            }
                        } catch (c: CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            ConnectionLogStore.warn("VM", "Mesh health probe failed on $reason: ${t.message}")
                        }
                    }
                }
            }

            val needFullRecovery = isNetworkEvent || pausedDurationMs >= 60_000L
            val needLightRecovery = !needFullRecovery && pausedDurationMs >= 15_000L

            if (needFullRecovery) {
                viewModelScope.launch {
                    val refreshedInstances = runCatching { rpcClient.listRemoteInstances() }.getOrNull()
                    if (refreshedInstances != null && refreshedInstances.isNotEmpty() && _activeInstanceUuid.value == uuid) {
                        _remoteInstances.value = refreshedInstances
                        val rotated = RelayInstanceMatcher.resolveReachableInstance(
                            refreshedInstances,
                            uuid,
                            _activeHost.value?.name
                        )
                        if (rotated != null && rotated.uuid != uuid) {
                            switchToRotatedInstance(rotated)
                        }
                    }
                }
            }

            if (!cid.isNullOrBlank()) {
                when {
                    needFullRecovery && forceDeltaSync -> {
                        viewModelScope.launch {
                            val highest = _steps.value.maxOfOrNull { it.index } ?: -1
                            val win = rpcClient.networkGuard.recommendedInitialWindow()
                            val fetchStart = if (highest >= 3) highest - 3 else ((_totalServerSteps.value - win).coerceAtLeast(0))
                            val delta = runCatching {
                                rpcClient.fetchBoundedStepsPage(
                                    instanceUuid = uuid,
                                    cascadeId = cid,
                                    startIndex = fetchStart,
                                    endIndexExclusive = fetchStart + 100
                                )
                            }.getOrDefault(emptyList())
                            if (_activeInstanceUuid.value == uuid && _activeCascadeId.value == cid && delta.isNotEmpty()) {
                                mergeSteps(delta)
                            }
                        }
                        val summary = _trajectories.value.firstOrNull { it.cascadeId == cid }
                        selectJob = startTrajectoryStream(
                            instanceUuid = uuid,
                            cascadeId = cid,
                            knownStepCount = maxOf(_totalServerSteps.value, summary?.stepCount ?: 0),
                            lastUserPromptStepIndex = summary?.lastUserInputStepIndex
                        )
                    }
                    needLightRecovery -> {
                        if (streamJob?.isActive != true) {
                            val summary = _trajectories.value.firstOrNull { it.cascadeId == cid }
                            selectJob = startTrajectoryStream(
                                instanceUuid = uuid,
                                cascadeId = cid,
                                knownStepCount = maxOf(_totalServerSteps.value, summary?.stepCount ?: 0),
                                lastUserPromptStepIndex = summary?.lastUserInputStepIndex
                            )
                        } else {
                            viewModelScope.launch {
                                try {
                                    val highest = _steps.value.maxOfOrNull { it.index } ?: -1
                                    val fetchStart = if (highest >= 2) highest - 2 else 0
                                    val (delta, alreadyMerged) = fetchHistoryPage(
                                        instanceUuid = uuid,
                                        cascadeId = cid,
                                        startIndex = fetchStart,
                                        endIndexExclusive = fetchStart + 100
                                    )
                                    if (!alreadyMerged && _activeInstanceUuid.value == uuid && _activeCascadeId.value == cid && delta.isNotEmpty()) {
                                        mergeSteps(delta)
                                    }
                                } catch (c: CancellationException) {
                                    throw c
                                } catch (t: Throwable) {
                                    ConnectionLogStore.warn(
                                        "VM",
                                        "Light recovery delta fetch failed ($reason): ${t.message ?: t.javaClass.simpleName}"
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        if (streamJob?.isActive != true) {
                            val summary = _trajectories.value.firstOrNull { it.cascadeId == cid }
                            selectJob = startTrajectoryStream(
                                instanceUuid = uuid,
                                cascadeId = cid,
                                knownStepCount = maxOf(_totalServerSteps.value, summary?.stepCount ?: 0),
                                lastUserPromptStepIndex = summary?.lastUserInputStepIndex
                            )
                        }
                    }
                }
            }

            if (needFullRecovery) {
                refreshConversations(waitForFullHistory = true)
                refreshUsageStats()
                drainOutboxQueue(forceImmediate = true)
            } else if (needLightRecovery) {
                refreshConversations(waitForFullHistory = false)
                drainOutboxQueue(forceImmediate = true)
            } else {
                drainOutboxQueue(forceImmediate = false)
            }
        }
    }

    private fun registerNotificationActionBridge() {
        AgyActionBridge.registerHandlers(
            onResolve = { cid, stepIdx, approve ->
                val uuid = _activeInstanceUuid.value ?: _homePreviewInstanceUuid.value
                if (uuid.isNullOrBlank()) return@registerHandlers false
                val waitingStep = _steps.value.firstOrNull {
                    it.index == stepIdx && it.pendingInteraction != null
                } ?: rpcClient.fetchBoundedStepsPage(
                    instanceUuid = uuid,
                    cascadeId = cid,
                    startIndex = (stepIdx - 1).coerceAtLeast(0),
                    endIndexExclusive = stepIdx + 2
                ).firstOrNull { it.index == stepIdx && it.pendingInteraction != null }
                val pi = waitingStep?.pendingInteraction ?: return@registerHandlers false
                rpcClient.handleUserInteraction(
                    instanceUuid = uuid,
                    cascadeId = cid,
                    interaction = pi,
                    approve = approve,
                    scope = "PERMISSION_SCOPE_ONCE"
                )
                refreshAfterInteraction(uuid, cid, stepIdx)
                true
            },
            onCancel = { cid ->
                val uuid = _activeInstanceUuid.value ?: return@registerHandlers false
                val targetCid = cid.ifBlank { _activeCascadeId.value.orEmpty() }
                if (targetCid.isBlank()) return@registerHandlers false
                rpcClient.cancelInvocation(uuid, targetCid)
                true
            },
            onReply = { cid, replyText ->
                val uuid = _activeInstanceUuid.value ?: return@registerHandlers false
                val targetCid = cid.ifBlank { _activeCascadeId.value.orEmpty() }
                if (targetCid.isBlank()) return@registerHandlers false
                withContext(Dispatchers.Main.immediate) {
                    if (targetCid == _activeCascadeId.value) {
                        sendMessage(replyText, overrideMode = SendDispatchMode.STEER)
                    } else {
                        viewModelScope.launch {
                            runCatching {
                                rpcClient.sendUserMessage(
                                    instanceUuid = uuid,
                                    cascadeId = targetCid,
                                    text = replyText,
                                    modelEnum = _selectedModelEnum.value.takeIf { it.isNotBlank() }
                                )
                            }
                        }
                    }
                }
                true
            }
        )
    }

    private fun startOutboxLoop() {
        outboxDrainJob?.cancel()
        outboxDrainJob = viewModelScope.launch {
            while (isActive) {
                delay(2_500L)
                if (AgyKeepAliveService.isNetworkAvailable.value) {
                    try {
                        drainOutboxQueue(forceImmediate = false)
                    } catch (t: TimeoutCancellationException) {
                        ConnectionLogStore.warn("VM", "Outbox drain timeout ignored cleanly: ${t.message}")
                    } catch (c: CancellationException) {
                        if (!isActive) throw c
                    } catch (e: Exception) {
                        ConnectionLogStore.warn("VM", "Outbox drain error: ${e.message}")
                    }
                }
            }
        }
    }

    private suspend fun drainOutboxQueue(forceImmediate: Boolean) {
        val now = System.currentTimeMillis()
        val due = _outboxMessages.value.filter { entry ->
            when (entry.deliveryState) {
                OutboxDeliveryState.PENDING -> forceImmediate || now >= entry.nextRetryAtMs
                OutboxDeliveryState.UNKNOWN_PENDING_RECONCILIATION -> forceImmediate || now >= entry.nextRetryAtMs
                else -> false
            }
        }
        if (due.isEmpty()) return

        for (entry in due) {
            if (entry.cascadeId == _activeCascadeId.value && _steps.value.isNotEmpty()) {
                val (reconciled, hitCount) = outboxStore.reconcileWithServerSteps(entry.cascadeId, _steps.value)
                _outboxMessages.value = reconciled
                if (hitCount > 0) continue
            }
            val uuid = resolveInstanceUuid(entry.instanceUuid)
            if (uuid.isBlank()) continue
            dispatchOutboxEntry(entry.copy(instanceUuid = uuid), allowReconnectRecovery = true)
        }
    }

    private suspend fun dispatchOutboxEntry(
        entry: OutboxMessage,
        allowReconnectRecovery: Boolean = true
    ) {
        if (entry.cascadeId == _activeCascadeId.value && _steps.value.isNotEmpty()) {
            val (reconciled, hitCount) = outboxStore.reconcileWithServerSteps(entry.cascadeId, _steps.value)
            _outboxMessages.value = reconciled
            if (hitCount > 0) return
        }
        _outboxMessages.value = outboxStore.markSending(entry.id)
        rememberSentMedia(entry)
        try {
            rpcClient.sendUserMessage(
                instanceUuid = entry.instanceUuid,
                cascadeId = entry.cascadeId,
                text = entry.promptText,
                modelEnum = entry.modelEnum,
                clientMessageId = entry.clientMessageId,
                isCloud = entry.isCloud,
                attachments = entry.attachments,
                orchestratorOptions = entry.orchestratorOptions,
                isOrchestratorModel = ModelCatalogGrouper.isOrchestratorModelEnum(entry.modelEnum, _models.value)
            )
            onSendAccepted(entry, forceRestartStream = false)
        } catch (t: Throwable) {
            if (t is CancellationException && t !is TimeoutCancellationException && !coroutineContext.isActive) {
                throw t
            }
            val isDisconnect = AntigravityRpcClient.isDisconnectError(t) || t is TimeoutCancellationException
            val isNotFound = AntigravityRpcClient.isNotFoundError(t)
            if (allowReconnectRecovery && (isDisconnect || isNotFound)) {
                ConnectionLogStore.warn(
                    "VM",
                    "Send failed (${t.message ?: t.javaClass.simpleName}), attempting disconnect recovery & immediate retry"
                )
                try {
                    recoverAndRetryOutboxSend(entry, wakeColdTrajectory = isNotFound)
                    return
                } catch (recErr: Throwable) {
                    if (recErr is CancellationException && recErr !is TimeoutCancellationException && !coroutineContext.isActive) {
                        throw recErr
                    }
                    val ambiguous = DurableOutboxStore.isAmbiguousTransportError(recErr)
                    _outboxMessages.value = outboxStore.markRetryScheduled(
                        id = entry.id,
                        ambiguousOutcome = ambiguous,
                        errorMessage = recErr.message ?: t.message ?: bi("重连后发送失败", "Send failed after reconnect")
                    )
                    return
                }
            }
            val ambiguous = DurableOutboxStore.isAmbiguousTransportError(t)
            _outboxMessages.value = outboxStore.markRetryScheduled(
                id = entry.id,
                ambiguousOutcome = ambiguous,
                errorMessage = t.message ?: bi("发送中断", "Send interrupted")
            )
        }
    }

    private fun onSendAccepted(entry: OutboxMessage, forceRestartStream: Boolean) {
        _outboxMessages.value = outboxStore.markAccepted(entry.id)
        if (entry.cascadeId == _activeCascadeId.value) {
            _cascadeRunStatus.value = CascadeRunStatus.RUNNING
            rebuildTimeline()
            val curUuid = _activeInstanceUuid.value
            if (!curUuid.isNullOrBlank() && (forceRestartStream || streamJob?.isActive != true)) {
                selectJob = startTrajectoryStream(
                    instanceUuid = curUuid,
                    cascadeId = entry.cascadeId,
                    knownStepCount = _totalServerSteps.value
                )
            }
        }
    }

    private suspend fun recoverAndRetryOutboxSend(entry: OutboxMessage, wakeColdTrajectory: Boolean) {
        sendRecoveryMutex.withLock {
            // 1. Drop broken P2P DataChannel + stale idle HTTP/2 pooled sockets
            rpcClient.teardownMesh("send failure recovery")
            rpcClient.evictStaleConnections()

            // 2. Re-resolve live remote instance UUID in case desktop reconnected / rotated
            var effectiveUuid = resolveInstanceUuid(entry.instanceUuid)
            val refreshedInstances = runCatching { rpcClient.listRemoteInstances() }.getOrNull()
            if (refreshedInstances != null && refreshedInstances.isNotEmpty()) {
                _remoteInstances.value = refreshedInstances
                val matched = RelayInstanceMatcher.resolveReachableInstance(
                    refreshedInstances,
                    effectiveUuid,
                    _activeHost.value?.name
                )
                if (matched != null) {
                    if (matched.uuid != effectiveUuid && _activeInstanceUuid.value == effectiveUuid) {
                        switchToRotatedInstance(matched)
                    }
                    effectiveUuid = matched.uuid
                }
            }

            // 3. Re-arm WebRTC upgrade asynchronously while HTTP/2 handles the retry immediately
            if (effectiveUuid.isNotBlank()) {
                rpcClient.startMeshUpgrade(effectiveUuid, force = true)
            }

            // 4. Wake cold trajectory if server reported NOT_FOUND / 404
            if (wakeColdTrajectory) {
                runCatching { rpcClient.loadTrajectory(effectiveUuid, entry.cascadeId) }
            }

            // 5. Reconcile recent server steps before re-sending so a dropped ACK never duplicates a prompt
            val recentStart = if (entry.cascadeId == _activeCascadeId.value && _steps.value.isNotEmpty()) {
                ((_steps.value.maxOfOrNull { it.index } ?: 0) - 2).coerceAtLeast(0)
            } else {
                (entry.knownStepCountBeforeSend - 1).coerceAtLeast(0)
            }
            val recentSteps = runCatching {
                rpcClient.fetchBoundedStepsPage(
                    instanceUuid = effectiveUuid,
                    cascadeId = entry.cascadeId,
                    startIndex = recentStart,
                    endIndexExclusive = recentStart + 30
                )
            }.getOrDefault(emptyList())
            if (recentSteps.isNotEmpty()) {
                if (entry.cascadeId == _activeCascadeId.value) {
                    mergeSteps(recentSteps)
                }
                val (reconciled, hitCount) = outboxStore.reconcileWithServerSteps(entry.cascadeId, recentSteps)
                _outboxMessages.value = reconciled
                if (hitCount > 0) {
                    ConnectionLogStore.info("VM", "Outbox prompt confirmed delivered during recovery (cid=${entry.cascadeId.take(8)})")
                    if (entry.cascadeId == _activeCascadeId.value) {
                        _cascadeRunStatus.value = CascadeRunStatus.RUNNING
                        rebuildTimeline()
                        selectJob = startTrajectoryStream(effectiveUuid, entry.cascadeId, knownStepCount = _totalServerSteps.value)
                    }
                    return
                }
            }

            // 6. Immediately retry SendUserCascadeMessage over refreshed HTTP/2 connection
            rpcClient.sendUserMessage(
                instanceUuid = effectiveUuid,
                cascadeId = entry.cascadeId,
                text = entry.promptText,
                modelEnum = entry.modelEnum,
                clientMessageId = entry.clientMessageId,
                isCloud = entry.isCloud,
                attachments = entry.attachments,
                orchestratorOptions = entry.orchestratorOptions,
                isOrchestratorModel = ModelCatalogGrouper.isOrchestratorModelEnum(entry.modelEnum, _models.value)
            )
            ConnectionLogStore.info("VM", "Outbox send succeeded after disconnect recovery (uuid=${effectiveUuid.take(12)})")
            onSendAccepted(entry.copy(instanceUuid = effectiveUuid), forceRestartStream = true)
        }
    }

    fun refreshDeviceAccounts() {
        _deviceAccounts.value = authManager.getDeviceGoogleAccounts()
    }

    fun requestDeviceGoogleAccountSignIn() {
        refreshDeviceAccounts()
        val accounts = _deviceAccounts.value
        if (accounts.size == 1) {
            signInWithPickedAccount(ctx, accounts.first())
        } else {
            val pickerIntent = runCatching { authManager.createAccountPickerIntent() }.getOrNull()
            if (pickerIntent != null) {
                _authEvents.tryEmit(AuthUiEvent.LaunchAccountPicker(pickerIntent))
            } else {
                _authEvents.tryEmit(AuthUiEvent.LaunchCustomTabsOAuth(null))
            }
        }
    }

    fun signInWithPickedAccount(uiContext: Context, account: Account) {
        viewModelScope.launch {
            _isAuthenticating.value = true
            _authMessage.value = bi("正在通过本机 Google 服务验证 ${account.name}...", "Verifying ${account.name} via Google Play Services...")
            try {
                when (val outcome = authManager.acquireTokenFromDeviceGms(account)) {
                    is GoogleAuthManager.GmsTokenOutcome.Success -> {
                        _authMessage.value = outcome.session.statusNote
                        refreshInstances()
                    }
                    is GoogleAuthManager.GmsTokenOutcome.RecoverableConsent -> {
                        _authMessage.value = bi("请在系统弹窗中确认授权 ${account.name}", "Confirm authorization for ${account.name} in system dialog")
                        _authEvents.emit(AuthUiEvent.LaunchGmsConsent(account, outcome.intent))
                    }
                    is GoogleAuthManager.GmsTokenOutcome.FallbackToOAuthPkce -> {
                        _authMessage.value = outcome.reason
                        if (uiContext is Activity) {
                            val session = authManager.signInWithCustomTabsOAuth(uiContext, account.name)
                            _authMessage.value = "${session.email}: ${session.statusNote}"
                            refreshInstances()
                        } else {
                            _authEvents.emit(AuthUiEvent.LaunchCustomTabsOAuth(account.name))
                        }
                    }
                }
            } catch (e: Exception) {
                _authMessage.value = e.message ?: bi("Google 登录失败", "Google sign-in failed")
            } finally {
                _isAuthenticating.value = false
            }
        }
    }

    fun signInWithCustomTabs(uiContext: Context, loginHint: String? = null) {
        viewModelScope.launch {
            _isAuthenticating.value = true
            _authMessage.value = bi("正在打开系统浏览器完成 OAuth 授权...", "Opening system browser for OAuth...")
            try {
                val session = authManager.signInWithCustomTabsOAuth(uiContext, loginHint)
                _authMessage.value = "${session.email}: ${session.statusNote}"
                refreshInstances()
            } catch (e: Exception) {
                _authMessage.value = e.message ?: bi("OAuth 授权失败", "OAuth authorization failed")
            } finally {
                _isAuthenticating.value = false
            }
        }
    }

    fun importManualCredential(raw: String) {
        viewModelScope.launch {
            _isAuthenticating.value = true
            try {
                val s = authManager.importManualCredential(raw)
                _authMessage.value = s.statusNote
                refreshInstances()
            } catch (e: Exception) {
                _authMessage.value = e.message ?: bi("凭证格式无效", "Invalid credential format")
            } finally {
                _isAuthenticating.value = false
            }
        }
    }

    fun signOut() {
        authManager.signOut()
        _remoteInstances.value = emptyList()
        _pendingApprovals.value = emptyList()
        _instancesError.value = null
        val next = authManager.session.value
        if (next.hasUsableCredential()) {
            _authMessage.value = bi(
                "已退出原账号，切换至 ${next.email.ifBlank { next.mode.name }}",
                "Signed out; switched to ${next.email.ifBlank { next.mode.name }}"
            )
            refreshInstances()
            if (_activeHost.value != null) reconnectActiveWorkspace()
        } else {
            _authMessage.value = bi("已退出登录", "Signed out")
        }
    }

    fun switchAccount(account: AuthSession) {
        if (account.accountKey() == authManager.session.value.accountKey()) return
        val active = authManager.switchAccount(account)
        rpcClient.directCloud.directCloudUnavailable = false
        cachedTrajectoriesByInstance.clear()
        _remoteInstances.value = emptyList()
        _pendingApprovals.value = emptyList()
        _instancesError.value = null
        _authMessage.value = bi(
            "已切换账号至 ${active.email.ifBlank { active.mode.name }}",
            "Switched account to ${active.email.ifBlank { active.mode.name }}"
        )
        refreshInstances()
        if (_activeHost.value != null) {
            reconnectActiveWorkspace()
        }
    }

    fun removeSavedAccount(account: AuthSession) {
        val wasActive = account.accountKey() == authManager.session.value.accountKey()
        val next = authManager.removeSavedAccount(account)
        if (wasActive) {
            _remoteInstances.value = emptyList()
            _pendingApprovals.value = emptyList()
            _instancesError.value = null
            if (next.hasUsableCredential()) {
                _authMessage.value = bi(
                    "已移除原账号，当前使用 ${next.email.ifBlank { next.mode.name }}",
                    "Account removed; now using ${next.email.ifBlank { next.mode.name }}"
                )
                refreshInstances()
                if (_activeHost.value != null) reconnectActiveWorkspace()
            } else {
                _authMessage.value = bi("已移除账号", "Account removed")
            }
        }
    }

    fun refreshInstances() {
        if (!authSession.value.hasUsableCredential()) return
        viewModelScope.launch {
            _isRefreshingInstances.value = true
            _instancesError.value = null
            ConnectionLogStore.info("VM", "refreshInstances start (${ConnectionLogStore.describeActiveNetwork(ctx)})")
            try {
                val instances = rpcClient.listRemoteInstances()
                _remoteInstances.value = instances
                ConnectionLogStore.info("VM", "listRemoteInstances ok count=${instances.size}")

                // Check for UUID rotation on active workspace host
                val activeUuid = _activeInstanceUuid.value
                val activeName = _activeHost.value?.name
                if (!activeUuid.isNullOrBlank()) {
                    val resolved = RelayInstanceMatcher.resolveReachableInstance(instances, activeUuid, activeName)
                    if (resolved != null && resolved.uuid != activeUuid) {
                        switchToRotatedInstance(resolved)
                    }
                }

                // Populate Home Needs-You approvals from primary online host
                val previewHost = instances.firstOrNull { it.isOnline }
                if (previewHost != null) {
                    _homePreviewInstanceUuid.value = previewHost.uuid
                    val summaries = runCatching {
                        rpcClient.getAllCascadeTrajectories(
                            instanceUuid = previewHost.uuid,
                            waitForFullHistory = false
                        )
                    }.getOrDefault(emptyList())
                    if (summaries.isNotEmpty()) {
                        cachedTrajectoriesByInstance[previewHost.uuid] = summaries
                    }
                    recomputePendingApprovals(summaries, previewHost.uuid)
                }
            } catch (e: Exception) {
                ConnectionLogStore.error("VM", "refreshInstances failed", e)
                _instancesError.value = e.message ?: bi("拉取云端主机失败", "Failed to load online desktop instances")
            } finally {
                _isRefreshingInstances.value = false
            }
        }
    }

    private fun switchToRotatedInstance(newInstance: RemoteInstance) {
        val currentHost = _activeHost.value
        val updatedHost = (currentHost ?: RemoteHost(newInstance.uuid, newInstance.name, "https://antigravity.google.com/r/${newInstance.uuid}"))
            .copy(
                id = currentHost?.id ?: newInstance.uuid,
                name = newInstance.name.ifBlank { currentHost?.name.orEmpty() },
                url = "https://antigravity.google.com/r/${newInstance.uuid}",
                lastUsedMs = System.currentTimeMillis()
            )
        hostRepo.saveHost(updatedHost)
        _hosts.value = hostRepo.loadHosts()
        _activeHost.value = updatedHost
        _activeInstanceUuid.value = newInstance.uuid
        AgyActionBridge.activeInstanceUuid = newInstance.uuid
        rpcClient.startMeshUpgrade(newInstance.uuid)
        val cid = _activeCascadeId.value
        if (!cid.isNullOrBlank()) {
            selectJob?.cancel()
            selectJob = startTrajectoryStream(newInstance.uuid, cid, knownStepCount = _totalServerSteps.value)
        }
    }

    private fun resolveInstanceUuid(rawUuid: String): String {
        val resolved = RelayInstanceMatcher.resolveReachableInstance(
            _remoteInstances.value,
            rawUuid,
            _activeHost.value?.name
        )
        return resolved?.uuid ?: rawUuid
    }

    private suspend fun recomputePendingApprovals(
        summaries: List<CascadeSummary>,
        instanceUuid: String
    ) {
        val waitingList = summaries.filter { it.waitingStepCount > 0 }
        val items = ArrayList<PendingApprovalItem>(waitingList.size)
        for (summary in waitingList) {
            var cmdPreview = summary.pendingCommandPreview
            var stepIdx = summary.pendingStepIndex ?: ((summary.stepCount - 1).coerceAtLeast(0))
            var matchedInteraction: PendingInteraction? = null

            val matchingLiveStep = if (summary.cascadeId == _activeCascadeId.value) {
                _steps.value.lastOrNull { it.status == StepStatus.WAITING && it.pendingInteraction != null }
            } else {
                null
            }
            if (matchingLiveStep != null) {
                matchedInteraction = matchingLiveStep.pendingInteraction
                stepIdx = matchingLiveStep.index
                if (matchingLiveStep.commandLine.isNotBlank()) cmdPreview = matchingLiveStep.commandLine
            }

            val isQuestion = matchedInteraction is PendingInteraction.AskQuestion
            val isCmd = matchedInteraction is PendingInteraction.RunCommand ||
                (matchedInteraction == null && cmdPreview.isNotBlank())
            val risk = when {
                matchedInteraction != null -> ApprovalRiskClassifier.classifyInteraction(matchedInteraction)
                cmdPreview.isNotBlank() -> ApprovalRiskClassifier.classifyCommand(cmdPreview)
                else -> ApprovalRiskClassifier.classifyCommand("")
            }
            items.add(
                PendingApprovalItem(
                    cascadeId = summary.cascadeId,
                    title = summary.title.ifBlank { bi("会话 ${summary.cascadeId.take(6)}", "Session ${summary.cascadeId.take(6)}") },
                    stepIndex = stepIdx,
                    commandPreview = cmdPreview.ifBlank { bi("等待确认继续执行", "Waiting for approval to continue") },
                    isCommandPreview = isCmd,
                    isQuestionOnly = isQuestion,
                    riskLevel = risk.level,
                    riskReason = risk.reason,
                    preselected = !isQuestion && risk.level != ApprovalRiskLevel.HIGH,
                    updatedAtMs = summary.updatedAtMs,
                    isCloud = summary.isCloud,
                    interaction = matchedInteraction
                )
            )
        }
        _pendingApprovals.value = items

        // Hydrate detail for up to 3 top waiting items lacking preview
        val needHydrate = items.filter { it.interaction == null }.take(3)
        for (item in needHydrate) {
            val tailStart = (item.stepIndex - 3).coerceAtLeast(0)
            val steps = runCatching {
                rpcClient.fetchBoundedStepsPage(instanceUuid, item.cascadeId, tailStart, tailStart + 6)
            }.getOrDefault(emptyList())
            val wStep = steps.lastOrNull { it.status == StepStatus.WAITING && it.pendingInteraction != null } ?: continue
            val pi = wStep.pendingInteraction ?: continue
            val risk = ApprovalRiskClassifier.classifyInteraction(pi)
            val preview = when (pi) {
                is PendingInteraction.RunCommand -> pi.proposedCommandLine.ifBlank { wStep.commandLine }
                is PendingInteraction.FilePermission -> pi.absolutePathUri.removePrefix("file:///")
                is PendingInteraction.Permission -> pi.actionDescription
                is PendingInteraction.AskQuestion -> pi.questions.firstOrNull()?.question ?: bi("需要选择回答", "Input required")
                is PendingInteraction.Approval -> pi.description
            }
            val isQ = pi is PendingInteraction.AskQuestion
            _pendingApprovals.value = _pendingApprovals.value.map { cur ->
                if (cur.cascadeId != item.cascadeId) cur
                else cur.copy(
                    stepIndex = wStep.index,
                    commandPreview = preview.ifBlank { cur.commandPreview },
                    isCommandPreview = pi is PendingInteraction.RunCommand,
                    isQuestionOnly = isQ,
                    riskLevel = risk.level,
                    riskReason = risk.reason,
                    preselected = !isQ && risk.level != ApprovalRiskLevel.HIGH,
                    interaction = pi
                )
            }
        }
    }

    fun approveBatchOnHome(selectedItems: List<PendingApprovalItem>) {
        val uuid = _activeInstanceUuid.value ?: _homePreviewInstanceUuid.value ?: return
        val targets = selectedItems.filter { !it.isQuestionOnly }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            _isBatchApproving.value = true
            _batchApproveStatus.value = null
            var okCount = 0
            var failCount = 0
            for (item in targets) {
                try {
                    val tailStart = (item.stepIndex - 2).coerceAtLeast(0)
                    val latestSteps = rpcClient.fetchBoundedStepsPage(uuid, item.cascadeId, tailStart, tailStart + 6)
                    val waitingStep = latestSteps.lastOrNull { it.status == StepStatus.WAITING && it.pendingInteraction != null }
                    val pi = waitingStep?.pendingInteraction ?: item.interaction
                    if (pi == null || pi is PendingInteraction.AskQuestion) {
                        failCount++
                        continue
                    }
                    rpcClient.handleUserInteraction(
                        instanceUuid = uuid,
                        cascadeId = item.cascadeId,
                        interaction = pi,
                        approve = true,
                        scope = "PERMISSION_SCOPE_ONCE",
                        isCloud = item.isCloud
                    )
                    okCount++
                } catch (_: Exception) {
                    failCount++
                }
            }
            val refreshed = runCatching { rpcClient.getAllCascadeTrajectories(uuid) }.getOrDefault(emptyList())
            if (refreshed.isNotEmpty()) {
                recomputePendingApprovals(refreshed, uuid)
            }
            _batchApproveStatus.value = if (failCount == 0) {
                bi("已批量放行 $okCount 项操作", "Approved $okCount operation(s)")
            } else {
                bi(
                    "已放行 $okCount 项，$failCount 项未执行（步骤已变化或超时）",
                    "Approved $okCount; $failCount skipped (step changed or timed out)"
                )
            }
            _isBatchApproving.value = false
        }
    }

    fun openWaitingConversationOnHome(item: PendingApprovalItem) {
        val uuid = _activeInstanceUuid.value ?: _homePreviewInstanceUuid.value ?: return
        val inst = _remoteInstances.value.firstOrNull { it.uuid == uuid }
        val host = _hosts.value.firstOrNull { hostRepo.parseRemoteLink(it.url)?.instanceId == uuid }
            ?: RemoteHost(
                id = uuid,
                name = inst?.name ?: "Antigravity",
                url = "https://antigravity.google.com/r/$uuid"
            )
        openWorkspace(host, initialCascadeId = item.cascadeId)
    }

    fun pairAndSaveUrl(rawUrl: String, customName: String = ""): Pair<RemoteHost?, String?> {
        val parsed = hostRepo.parseRemoteLink(rawUrl)
            ?: return null to bi(
                "链接格式无效，需要包含 antigravity.google.com/r/<instanceId>、AccountChooser 跳转链接或完整 UUID",
                "Invalid link format; provide an antigravity.google.com/r/<instanceId> URL, AccountChooser redirect, or full UUID"
            )
        val uuid = parsed.instanceId
            ?: return null to bi(
                "未能从链接提取到 instanceId，请粘贴带 /r/<instanceId> 的官方 Remote Control 链接",
                "Could not extract instanceId; paste a Remote Control URL containing /r/<instanceId>"
            )
        val normalizedUrl = "${parsed.baseOrigin}/r/$uuid"
        val finalName = customName.trim().ifBlank { parsed.suggestedName }
        val existing = _hosts.value.find { hostRepo.parseRemoteLink(it.url)?.instanceId == uuid }
        val entry = RemoteHost(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = if (existing != null && customName.isBlank()) existing.name else finalName,
            url = normalizedUrl,
            lastUsedMs = System.currentTimeMillis(),
            preferredEmail = parsed.emailHint?.takeIf { it.isNotBlank() } ?: existing?.preferredEmail.orEmpty()
        )
        hostRepo.saveHost(entry)
        _hosts.value = hostRepo.loadHosts()

        val hintEmail = parsed.emailHint
        if (!hintEmail.isNullOrBlank()) {
            val curEmail = authManager.session.value.email
            val switched = if (!curEmail.equals(hintEmail, ignoreCase = true)) {
                authManager.switchAccountByEmail(hintEmail)
            } else null
            if (switched != null) {
                _remoteInstances.value = emptyList()
                _pendingApprovals.value = emptyList()
                _authMessage.value = bi("已自动切换至链接指定账号 $hintEmail", "Switched to linked account $hintEmail")
                refreshInstances()
            } else if (!authManager.session.value.hasUsableCredential()) {
                _authMessage.value = bi(
                    "已从链接提取账号 $hintEmail 与实例 $uuid，请先用该账号完成登录",
                    "Extracted account $hintEmail and instance $uuid; sign in with that account first"
                )
            } else if (curEmail.isNotBlank() && !curEmail.equals(hintEmail, ignoreCase = true)) {
                _authMessage.value = bi(
                    "链接指定账号为 $hintEmail（当前登录为 $curEmail），可先添加并切换该账号",
                    "Link specifies $hintEmail (signed in as $curEmail); add & switch to that account"
                )
            }
        }
        return entry to null
    }

    fun connectToInstance(instance: RemoteInstance) {
        val host = RemoteHost(
            id = instance.uuid,
            name = instance.name,
            url = "https://antigravity.google.com/r/${instance.uuid}",
            lastUsedMs = System.currentTimeMillis()
        )
        hostRepo.saveHost(host)
        _hosts.value = hostRepo.loadHosts()
        openWorkspace(host)
    }

    fun removeHost(id: String) {
        hostRepo.removeHost(id)
        _hosts.value = hostRepo.loadHosts()
    }

    fun addSnippet(text: String) {
        val t = text.trim()
        if (t.isNotEmpty()) {
            val next = (_snippets.value + t).distinct()
            hostRepo.saveSnippets(next)
            _snippets.value = next
        }
    }

    fun removeSnippet(text: String) {
        val next = _snippets.value.filterNot { it == text }
        hostRepo.saveSnippets(next)
        _snippets.value = next
    }

    fun openWorkspace(host: RemoteHost, initialCascadeId: String? = null) {
        metadataJob?.cancel()
        selectJob?.cancel()
        streamJob?.cancel()
        jetboxStreamJob?.cancel()
        loadOlderJob?.cancel()
        promptEnsureJob?.cancel()
        artifactsJob?.cancel()
        previewJob?.cancel()
        mediaHydrationJob?.cancel()
        hydratingMediaUris.clear()
        failedMediaUris.clear()
        usageJob?.cancel()
        ensuredPromptCascadeKey = null
        userSelectedExplicitly = initialCascadeId != null

        if (host.preferredEmail.isNotBlank()) {
            val cur = authManager.session.value
            if (!cur.email.equals(host.preferredEmail, ignoreCase = true)) {
                authManager.switchAccountByEmail(host.preferredEmail)?.let { switched ->
                    _authMessage.value = bi("已匹配该主机绑定的账号 ${switched.email}", "Matched host account ${switched.email}")
                }
            }
        }

        val parsed = hostRepo.parseRemoteLink(host.url)
        val rawUuid = parsed?.instanceId
        val rotatedMatch = RelayInstanceMatcher.resolveReachableInstance(_remoteInstances.value, rawUuid, host.name)
        val instanceUuid = rotatedMatch?.uuid ?: rawUuid

        val finalHost = if (rotatedMatch != null && rotatedMatch.uuid != rawUuid) {
            host.copy(
                name = rotatedMatch.name.ifBlank { host.name },
                url = "https://antigravity.google.com/r/${rotatedMatch.uuid}",
                lastUsedMs = System.currentTimeMillis()
            )
        } else {
            host.copy(lastUsedMs = System.currentTimeMillis())
        }

        _activeHost.value = finalHost
        _activeInstanceUuid.value = instanceUuid
        AgyActionBridge.activeInstanceUuid = instanceUuid.orEmpty()
        _workspaceError.value = null
        _steps.value = emptyList()
        _timelineItems.value = emptyList()
        val cachedTrajs = instanceUuid?.let { cachedTrajectoriesByInstance[it] }.orEmpty()
        _trajectories.value = cachedTrajs
        _projects.value = emptyList()
        _isRefreshingConversations.value = false
        _turnDiffs.value = emptyList()
        _artifacts.value = emptyList()
        _isLoadingArtifacts.value = false
        _artifactStatusMessage.value = null
        _artifactPreview.value = null
        _usageSnapshot.value = UsageSnapshot()
        _activeCascadeId.value = null
        _earliestLoadedStepIndex.value = 0
        _totalServerSteps.value = 0
        _composerDraft.value = ""
        refreshPermissionPreset()

        val origin = parsed?.baseOrigin.orEmpty()
        if (origin.contains("googleapis.com") || origin.contains("google.com")) {
            boqApi.baseUrl = origin
        }

        if (instanceUuid.isNullOrBlank()) {
            _workspaceError.value = bi("该主机记录缺少 Antigravity instanceId", "Host entry is missing an Antigravity instanceId")
            return
        }

        hostRepo.saveHost(finalHost)
        _hosts.value = hostRepo.loadHosts()

        if (_appSettings.value.keepAliveServiceEnabled) {
            val s = AppI18n.current
            AgyKeepAliveService.startOrUpdate(
                context = ctx,
                title = "${s.serviceKeepAliveTitle}: ${finalHost.name}",
                subtitle = s.serviceKeepAliveSubtitle,
                isRunningTask = false
            )
        }

        ConnectionLogStore.info(
            "VM",
            "openWorkspace host=${finalHost.name} uuid=${instanceUuid.take(12)} " +
                "origin=${boqApi.baseUrl} p2p=${_appSettings.value.preferWebRtcP2p} " +
                "net=${ConnectionLogStore.describeActiveNetwork(ctx)}"
        )
        rpcClient.preferWebRtcP2p = _appSettings.value.preferWebRtcP2p
        if (_appSettings.value.preferWebRtcP2p) {
            rpcClient.startMeshUpgrade(instanceUuid)
        } else {
            rpcClient.disconnectMesh()
            _transportKind.value = TransportKind.HTTP2_RELAY
        }
        loadWorkspaceMetadataAndInitialChat(instanceUuid, preferredCascadeId = initialCascadeId)
    }

    fun closeWorkspace(stopService: Boolean = false) {
        activeStreamHealthyForPaging = false
        activeStreamCascadeId = ""
        firstChatSnapshotReady.values.forEach { it.complete(Unit) }
        firstChatSnapshotReady.clear()
        metadataJob?.cancel()
        selectJob?.cancel()
        streamJob?.cancel()
        jetboxStreamJob?.cancel()
        loadOlderJob?.cancel()
        promptEnsureJob?.cancel()
        artifactsJob?.cancel()
        previewJob?.cancel()
        mediaHydrationJob?.cancel()
        hydratingMediaUris.clear()
        failedMediaUris.clear()
        hydratedThumbByUri.clear()
        hydratedBytesByUri.clear()
        usageJob?.cancel()
        rpcClient.disconnectMesh()
        _activeHost.value = null
        _activeInstanceUuid.value = null
        AgyActionBridge.activeInstanceUuid = ""
        AgyActionBridge.activeCascadeId = ""
        _transportKind.value = TransportKind.DISCONNECTED
        if (stopService) {
            AgyKeepAliveService.stop(ctx)
        }
    }

    fun reconnectActiveWorkspace() {
        val host = _activeHost.value ?: return
        openWorkspace(host, initialCascadeId = _activeCascadeId.value)
    }

    private fun loadWorkspaceMetadataAndInitialChat(
        instanceUuid: String,
        preferredCascadeId: String? = null
    ) {
        metadataJob?.cancel()
        firstChatSnapshotReady[instanceUuid]?.complete(Unit)
        val chatGate = CompletableDeferred<Unit>()
        firstChatSnapshotReady[instanceUuid] = chatGate

        metadataJob = viewModelScope.launch {
            _isLoadingWorkspace.value = true
            _workspaceError.value = null
            _transportKind.value = if (_appSettings.value.preferWebRtcP2p && meshClient.isMeshReady.value) {
                TransportKind.WEBRTC_MESH
            } else {
                TransportKind.HTTP2_RELAY
            }

            val cachedList = _trajectories.value.ifEmpty { cachedTrajectoriesByInstance[instanceUuid].orEmpty() }
            val immediateCid = preferredCascadeId
                ?: workspacePrefs.getString("last_cascade_$instanceUuid", null)
                ?: cachedList.firstOrNull { !it.archived }?.cascadeId
                ?: cachedList.firstOrNull()?.cascadeId
            if (!immediateCid.isNullOrBlank()) {
                selectConversation(immediateCid, explicitUserTap = preferredCascadeId != null)
            } else {
                chatGate.complete(Unit)
            }

            suspend fun awaitChatPriorityGate() {
                if (!chatGate.isCompleted) {
                    withTimeoutOrNull(1_200L) { chatGate.await() }
                }
            }

            launch {
                awaitChatPriorityGate()
                val fetchedModels = runCatching { rpcClient.getModelConfigs(instanceUuid) }.getOrDefault(emptyList())
                if (_activeInstanceUuid.value == instanceUuid && fetchedModels.isNotEmpty()) {
                    _models.value = fetchedModels
                    if (_selectedModelEnum.value.isBlank()) {
                        val rec = fetchedModels.firstOrNull { it.isRecommended } ?: fetchedModels.first()
                        selectModel(rec.modelEnum)
                    }
                }
            }
            launch {
                awaitChatPriorityGate()
                val fetchedWs = runCatching { rpcClient.getWorkspaceInfos(instanceUuid) }.getOrDefault(emptyList())
                if (_activeInstanceUuid.value == instanceUuid && fetchedWs.isNotEmpty()) {
                    _workspaces.value = fetchedWs
                    if (_trajectories.value.isNotEmpty()) {
                        applySummariesSnapshot(_trajectories.value, instanceUuid)
                    }
                    loadSlashCommands()
                }
            }
            launch {
                awaitChatPriorityGate()
                val fetchedProjects = runCatching { rpcClient.listProjects(instanceUuid) }.getOrDefault(emptyList())
                if (_activeInstanceUuid.value == instanceUuid && fetchedProjects.isNotEmpty()) {
                    _projects.value = fetchedProjects
                    if (_trajectories.value.isNotEmpty()) {
                        applySummariesSnapshot(_trajectories.value, instanceUuid)
                    }
                }
            }
            launch {
                awaitChatPriorityGate()
                val acctQuota = runCatching { rpcClient.getUserQuotaSnapshot(instanceUuid) }.getOrNull()
                if (_activeInstanceUuid.value == instanceUuid && acctQuota != null) {
                    _usageSnapshot.value = _usageSnapshot.value.copy(
                        planName = acctQuota.planName.ifBlank { _usageSnapshot.value.planName },
                        availableCredits = acctQuota.availableCredits ?: _usageSnapshot.value.availableCredits,
                        quotaSummaryDescription = acctQuota.quotaSummaryDescription.ifBlank { _usageSnapshot.value.quotaSummaryDescription },
                        quotaBuckets = if (acctQuota.quotaBuckets.isNotEmpty()) acctQuota.quotaBuckets else _usageSnapshot.value.quotaBuckets,
                        cloudAiCompanionProject = acctQuota.cloudAiCompanionProject.ifBlank { _usageSnapshot.value.cloudAiCompanionProject },
                        quotaFetchNote = acctQuota.quotaFetchNote
                    )
                }
            }

            try {
                _isRefreshingConversations.value = true
                val fastTrajs = rpcClient.getAllCascadeTrajectories(
                    instanceUuid = instanceUuid,
                    waitForFullHistory = false,
                    onPartialUpdate = { partial ->
                        if (_activeInstanceUuid.value == instanceUuid && partial.isNotEmpty()) {
                            applySummariesSnapshot(partial, instanceUuid)
                        }
                    }
                )
                if (_activeInstanceUuid.value != instanceUuid) return@launch
                applySummariesSnapshot(fastTrajs, instanceUuid)
                recomputePendingApprovals(_trajectories.value, instanceUuid)
                startJetboxSummarySubscription(instanceUuid)

                val curCid = _activeCascadeId.value
                val matchedCur = curCid?.let { cid -> fastTrajs.firstOrNull { it.cascadeId == cid } }
                if (matchedCur != null) {
                    _totalServerSteps.value = maxOf(_totalServerSteps.value, matchedCur.stepCount)
                    if (matchedCur.status != CascadeRunStatus.UNSPECIFIED && _cascadeRunStatus.value == CascadeRunStatus.IDLE) {
                        _cascadeRunStatus.value = matchedCur.status
                    }
                    if (_steps.value.isNotEmpty() && _steps.value.none { it.kind == StepKind.USER_INPUT }) {
                        scheduleEnsureLoadedBackToLastUserPrompt(instanceUuid, matchedCur.cascadeId)
                    }
                } else if (curCid == null || (!userSelectedExplicitly && preferredCascadeId.isNullOrBlank() && !_isLoadingWorkspace.value && _steps.value.isEmpty())) {
                    val savedCid = preferredCascadeId ?: workspacePrefs.getString("last_cascade_$instanceUuid", null)
                    val initialCid = fastTrajs.firstOrNull { it.cascadeId == savedCid }?.cascadeId
                        ?: fastTrajs.firstOrNull { !it.archived }?.cascadeId
                        ?: fastTrajs.firstOrNull()?.cascadeId
                        ?: preferredCascadeId

                    if (initialCid != null && initialCid != curCid) {
                        selectConversation(initialCid, explicitUserTap = false)
                    } else if (initialCid == null && curCid == null) {
                        _isLoadingWorkspace.value = false
                        createNewConversation()
                    }
                }

                // Backfill full archived conversation search lazily after initial chat & list appear
                launch {
                    awaitChatPriorityGate()
                    val fullTrajs = runCatching {
                        rpcClient.getAllCascadeTrajectories(
                            instanceUuid = instanceUuid,
                            waitForFullHistory = true,
                            onPartialUpdate = { partial ->
                                if (_activeInstanceUuid.value == instanceUuid && partial.isNotEmpty()) {
                                    applySummariesSnapshot(partial, instanceUuid)
                                }
                            }
                        )
                    }.getOrNull()
                    if (_activeInstanceUuid.value == instanceUuid && fullTrajs != null) {
                        applySummariesSnapshot(fullTrajs, instanceUuid)
                        recomputePendingApprovals(_trajectories.value, instanceUuid)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                ConnectionLogStore.error("VM", "loadWorkspaceMetadataAndInitialChat failed", e)
                if (_steps.value.isEmpty()) {
                    _isLoadingWorkspace.value = false
                    _workspaceError.value = e.message ?: bi(
                        "连接桌面实例失败，请确认登录账号与桌面端一致且桌面端在线",
                        "Failed to connect to desktop instance; ensure it is online and signed into the same account"
                    )
                }
            } finally {
                chatGate.complete(Unit)
                if (_activeInstanceUuid.value == instanceUuid) {
                    _isRefreshingConversations.value = false
                }
            }
        }
    }

    private fun applySummariesSnapshot(rawList: List<CascadeSummary>, instanceUuid: String) {
        val enriched = AntigravityProto.mergeSummariesWithProjects(
            summaries = rawList,
            projects = _projects.value,
            activeWorkspaces = _workspaces.value
        )
        _trajectories.value = enriched
        if (enriched.isNotEmpty()) {
            cachedTrajectoriesByInstance[instanceUuid] = enriched
        }
    }

    private fun applyLiveJetboxDelta(delta: AntigravityProto.JetboxSummariesDelta, instanceUuid: String) {
        val map = LinkedHashMap<String, CascadeSummary>()
        for (existing in _trajectories.value) {
            map[existing.cascadeId] = existing
        }
        for (delId in delta.deletes) {
            map.remove(delId)
        }
        for (upd in delta.updates) {
            val prev = map[upd.cascadeId]
            map[upd.cascadeId] = if (prev == null) upd else upd.copy(
                trajectoryId = upd.trajectoryId.ifBlank { prev.trajectoryId },
                title = if ((upd.title.startsWith("会话 ") || upd.title.startsWith("Session ")) &&
                    !(prev.title.startsWith("会话 ") || prev.title.startsWith("Session "))
                ) prev.title else upd.title,
                status = if (upd.status != CascadeRunStatus.UNSPECIFIED) upd.status else prev.status,
                stepCount = maxOf(prev.stepCount, upd.stepCount),
                workspaces = upd.workspaces.ifEmpty { prev.workspaces },
                lastModifiedTime = upd.lastModifiedTime.ifBlank { prev.lastModifiedTime },
                waitingStepCount = upd.waitingStepCount,
                updatedAtMs = maxOf(prev.updatedAtMs, upd.updatedAtMs),
                branchName = upd.branchName.ifBlank { prev.branchName },
                relativeTimeLabel = upd.relativeTimeLabel.ifBlank { prev.relativeTimeLabel },
                isCloud = upd.isCloud || prev.isCloud,
                pendingCommandPreview = upd.pendingCommandPreview.ifBlank { prev.pendingCommandPreview },
                pendingStepIndex = upd.pendingStepIndex ?: prev.pendingStepIndex,
                lastUserInputStepIndex = upd.lastUserInputStepIndex ?: prev.lastUserInputStepIndex,
                projectId = upd.projectId.ifBlank { prev.projectId },
                projectName = upd.projectName.ifBlank { prev.projectName }
            )
        }
        applySummariesSnapshot(map.values.toList(), instanceUuid)
    }

    private fun startJetboxSummarySubscription(instanceUuid: String) {
        jetboxStreamJob?.cancel()
        jetboxStreamJob = viewModelScope.launch {
            var backoffMs = 2_000L
            while (isActive && _activeInstanceUuid.value == instanceUuid) {
                try {
                    rpcClient.streamJetboxSummaries(instanceUuid) { delta ->
                        backoffMs = 2_000L
                        if (_activeInstanceUuid.value == instanceUuid) {
                            applyLiveJetboxDelta(delta, instanceUuid)
                        }
                    }
                    delay(1_500L)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
                }
            }
        }
    }

    fun refreshConversations(waitForFullHistory: Boolean = true) {
        val uuid = _activeInstanceUuid.value ?: return
        viewModelScope.launch {
            _isRefreshingConversations.value = true
            try {
                val projDef = async { runCatching { rpcClient.listProjects(uuid) }.getOrDefault(emptyList()) }
                val list = rpcClient.getAllCascadeTrajectories(
                    instanceUuid = uuid,
                    waitForFullHistory = waitForFullHistory,
                    onPartialUpdate = { partial ->
                        if (_activeInstanceUuid.value == uuid && partial.isNotEmpty()) {
                            applySummariesSnapshot(partial, uuid)
                        }
                    }
                )
                val projs = projDef.await()
                if (_activeInstanceUuid.value == uuid) {
                    if (projs.isNotEmpty()) _projects.value = projs
                    applySummariesSnapshot(list, uuid)
                    recomputePendingApprovals(_trajectories.value, uuid)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (_activeInstanceUuid.value == uuid) {
                    _workspaceError.value = e.message
                }
            } finally {
                if (_activeInstanceUuid.value == uuid) {
                    _isRefreshingConversations.value = false
                }
            }
        }
    }

    fun selectConversation(cascadeId: String, explicitUserTap: Boolean = true) {
        val uuid = _activeInstanceUuid.value ?: return
        if (explicitUserTap) {
            userSelectedExplicitly = true
        }

        // Save current draft before switching, restore target conversation's draft
        _activeCascadeId.value?.let { prevCid ->
            if (prevCid.isNotBlank()) outboxStore.saveDraft(prevCid, _composerDraft.value)
        }
        val savedDraft = outboxStore.loadDraft(cascadeId)
        val stagedIncoming = pendingIncomingDraft
        pendingIncomingDraft = ""
        _composerDraft.value = mergeDraftWithIncoming(savedDraft, stagedIncoming)

        selectJob?.cancel()
        streamJob?.cancel()
        loadOlderJob?.cancel()
        promptEnsureJob?.cancel()
        artifactsJob?.cancel()
        activeStreamHealthyForPaging = false
        activeStreamCascadeId = cascadeId
        ensuredPromptCascadeKey = null

        _activeCascadeId.value = cascadeId
        AgyActionBridge.activeCascadeId = cascadeId
        _activeTrajectoryId.value = ""
        _steps.value = emptyList()
        _timelineItems.value = emptyList()
        _turnDiffs.value = emptyList()
        _artifacts.value = emptyList()
        _isLoadingArtifacts.value = false
        _artifactStatusMessage.value = null
        _usageSnapshot.value = _usageSnapshot.value.withSessionReset()
        _earliestLoadedStepIndex.value = 0
        val summary = _trajectories.value.firstOrNull { it.cascadeId == cascadeId }
        _totalServerSteps.value = summary?.stepCount ?: 0
        _cascadeRunStatus.value = summary?.status ?: CascadeRunStatus.IDLE
        previousRunStatus = _cascadeRunStatus.value
        _workspaceError.value = null
        _isLoadingWorkspace.value = true
        lastAlertedWaitingStep = -1

        workspacePrefs.edit().putString("last_cascade_$uuid", cascadeId).apply()

        selectJob = startTrajectoryStream(
            instanceUuid = uuid,
            cascadeId = cascadeId,
            knownStepCount = summary?.stepCount ?: 0,
            lastUserPromptStepIndex = summary?.lastUserInputStepIndex
        )
    }

    private var pendingIncomingDraft: String = ""

    private fun mergeDraftWithIncoming(existing: String, incoming: String): String {
        val cleanIncoming = incoming.trim()
        if (cleanIncoming.isEmpty()) return existing
        val cleanExisting = existing.trimEnd()
        return if (cleanExisting.isEmpty()) cleanIncoming else "$cleanExisting\n\n$cleanIncoming"
    }

    fun stageIncomingShare(text: String, uris: List<Uri>) {
        val cleanText = text.trim()
        if (cleanText.isNotEmpty()) {
            val activeCid = _activeCascadeId.value
            if (!activeCid.isNullOrBlank()) {
                val merged = mergeDraftWithIncoming(_composerDraft.value, cleanText)
                updateDraftText(merged)
            } else {
                pendingIncomingDraft = mergeDraftWithIncoming(pendingIncomingDraft, cleanText)
                _composerDraft.value = mergeDraftWithIncoming(_composerDraft.value, cleanText)
            }
        }
        if (uris.isNotEmpty()) {
            attachLocalUris(uris)
        }
    }

    fun updateDraftText(text: String) {
        _composerDraft.value = text
        _activeCascadeId.value?.let { cid ->
            outboxStore.saveDraft(cid, text)
        }
    }

    fun createNewConversation(workspaceUri: String? = null) {
        val uuid = _activeInstanceUuid.value ?: return
        userSelectedExplicitly = true
        selectJob?.cancel()
        streamJob?.cancel()
        loadOlderJob?.cancel()
        promptEnsureJob?.cancel()
        artifactsJob?.cancel()

        viewModelScope.launch {
            _isLoadingWorkspace.value = true
            _workspaceError.value = null
            try {
                val isCloudWs = workspaceUri?.startsWith("cloud://") == true
                val wsList = if (!workspaceUri.isNullOrBlank()) listOf(workspaceUri) else _workspaces.value.take(1)
                val newCid = rpcClient.startCascade(
                    instanceUuid = uuid,
                    workspaceUris = wsList,
                    modelEnum = _selectedModelEnum.value.takeIf { it.isNotBlank() },
                    isCloud = isCloudWs
                )
                _trajectories.value = runCatching { rpcClient.getAllCascadeTrajectories(uuid) }
                    .getOrDefault(_trajectories.value)
                selectConversation(newCid, explicitUserTap = true)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _workspaceError.value = bi("新建对话失败: ${e.message}", "Failed to create conversation: ${e.message}")
                _isLoadingWorkspace.value = false
            }
        }
    }

    fun pinConversation(cascadeId: String, pinned: Boolean) {
        val uuid = _activeInstanceUuid.value ?: return
        viewModelScope.launch {
            runCatching { rpcClient.pinCascade(uuid, cascadeId, pinned) }
                .onSuccess {
                    _trajectories.value = _trajectories.value.map {
                        if (it.cascadeId == cascadeId) it.copy(pinned = pinned) else it
                    }.let { com.agyclient.app.proto.AntigravityProto.sortSummaries(it) }
                }
                .onFailure { _workspaceError.value = bi("置顶失败: ${it.message}", "Pin failed: ${it.message}") }
        }
    }

    fun archiveConversation(cascadeId: String, archived: Boolean) {
        val uuid = _activeInstanceUuid.value ?: return
        viewModelScope.launch {
            runCatching { rpcClient.archiveCascade(uuid, cascadeId, archived) }
                .onSuccess {
                    _trajectories.value = _trajectories.value.map {
                        if (it.cascadeId == cascadeId) it.copy(archived = archived) else it
                    }
                }
                .onFailure { _workspaceError.value = bi("归档失败: ${it.message}", "Archive failed: ${it.message}") }
        }
    }

    fun renameConversation(cascadeId: String, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return
        val uuid = _activeInstanceUuid.value ?: return
        viewModelScope.launch {
            runCatching { rpcClient.renameCascade(uuid, cascadeId, trimmed) }
                .onSuccess {
                    _trajectories.value = _trajectories.value.map {
                        if (it.cascadeId == cascadeId) it.copy(title = trimmed) else it
                    }
                }
                .onFailure { _workspaceError.value = bi("重命名失败: ${it.message}", "Rename failed: ${it.message}") }
        }
    }

    fun deleteConversation(cascadeId: String) {
        val uuid = _activeInstanceUuid.value ?: return
        viewModelScope.launch {
            runCatching { rpcClient.deleteCascade(uuid, cascadeId) }
                .onSuccess {
                    val remaining = _trajectories.value.filterNot { it.cascadeId == cascadeId }
                    _trajectories.value = remaining
                    if (_activeCascadeId.value == cascadeId) {
                        val nextCid = remaining.firstOrNull { !it.archived }?.cascadeId ?: remaining.firstOrNull()?.cascadeId
                        if (nextCid != null) selectConversation(nextCid, explicitUserTap = false)
                        else {
                            _activeCascadeId.value = null
                            _steps.value = emptyList()
                            _timelineItems.value = emptyList()
                        }
                    }
                }
                .onFailure { _workspaceError.value = bi("删除对话失败: ${it.message}", "Delete failed: ${it.message}") }
        }
    }

    fun revertToStep(stepIndex: Int, conversationOnly: Boolean = true) {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        viewModelScope.launch {
            _isLoadingWorkspace.value = true
            runCatching {
                rpcClient.revertToStep(uuid, cid, stepIndex, conversationOnly)
                selectConversation(cid, explicitUserTap = false)
            }.onFailure {
                _isLoadingWorkspace.value = false
                _workspaceError.value = bi("回退步骤失败: ${it.message}", "Revert failed: ${it.message}")
            }
        }
    }

    fun forkFromStep(stepIndex: Int) {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        viewModelScope.launch {
            _isLoadingWorkspace.value = true
            runCatching {
                val newCid = rpcClient.forkConversation(uuid, cid, stepIndex)
                if (newCid.isNotBlank()) {
                    _trajectories.value = runCatching { rpcClient.getAllCascadeTrajectories(uuid) }
                        .getOrDefault(_trajectories.value)
                    selectConversation(newCid, explicitUserTap = true)
                }
            }.onFailure {
                _isLoadingWorkspace.value = false
                _workspaceError.value = bi("分叉对话失败: ${it.message}", "Fork failed: ${it.message}")
            }
        }
    }

    fun loadOlderSteps() {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        val earliest = _earliestLoadedStepIndex.value
        if (earliest <= 0 || _isLoadingOlderSteps.value) return

        promptEnsureJob?.cancel()
        loadOlderJob?.cancel()
        loadOlderJob = viewModelScope.launch {
            _isLoadingOlderSteps.value = true
            try {
                val pageSize = rpcClient.networkGuard.recommendedHistoryPageSize()
                val start = (earliest - pageSize).coerceAtLeast(0)
                val (older, alreadyMerged) = fetchHistoryPage(
                    instanceUuid = uuid,
                    cascadeId = cid,
                    startIndex = start,
                    endIndexExclusive = earliest
                )
                if (!alreadyMerged && _activeInstanceUuid.value == uuid && _activeCascadeId.value == cid && older.isNotEmpty()) {
                    mergeSteps(older)
                } else if (older.isEmpty() && start == 0) {
                    _earliestLoadedStepIndex.value = 0
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _workspaceError.value = bi("加载更早历史失败: ${e.message}", "Failed to load earlier steps: ${e.message}")
            } finally {
                _isLoadingOlderSteps.value = false
            }
        }
    }

    fun selectModel(modelEnum: String) {
        _selectedModelEnum.value = modelEnum
        workspacePrefs.edit().putString("selected_model_enum", modelEnum).apply()
    }

    fun updateOrchestratorOptions(options: OrchestratorOptions) {
        _orchestratorOptions.value = options
        workspacePrefs.edit()
            .putString("orch_exec_model", options.executionModelEnum)
            .putBoolean("orch_readonly_plan", options.readOnlyPlanMode)
            .putBoolean("orch_agentic", options.agenticMode)
            .putBoolean("orch_autonomous", options.autonomous)
            .putBoolean("orch_use_credits", options.useAiCredits)
            .putString("orch_resp_lang", options.responseLanguage)
            .apply()
    }

    private fun loadSavedOrchestratorOptions(): OrchestratorOptions = OrchestratorOptions(
        executionModelEnum = workspacePrefs.getString("orch_exec_model", "").orEmpty(),
        readOnlyPlanMode = workspacePrefs.getBoolean("orch_readonly_plan", false),
        agenticMode = workspacePrefs.getBoolean("orch_agentic", true),
        autonomous = workspacePrefs.getBoolean("orch_autonomous", true),
        useAiCredits = workspacePrefs.getBoolean("orch_use_credits", false),
        responseLanguage = workspacePrefs.getString("orch_resp_lang", "").orEmpty()
    )

    fun updateAppSettings(next: AppSettings) {
        val prev = _appSettings.value
        _appSettings.value = next
        workspacePrefs.edit()
            .putString("app_language", next.language.code)
            .putBoolean("prefer_webrtc_p2p", next.preferWebRtcP2p)
            .putBoolean("auto_refresh_on_resume", next.autoRefreshOnResume)
            .putBoolean("keep_alive_service_enabled", next.keepAliveServiceEnabled)
            .putBoolean("approval_alerts_enabled", next.approvalAlertsEnabled)
            .putBoolean("reply_alerts_enabled", next.replyAlertsEnabled)
            .putBoolean("default_collapse_process", next.defaultCollapseProcess)
            .apply()

        if (prev.language != next.language) {
            AppI18n.setLanguage(next.language, ctx)
            val presetMap = defaultSlashPresets().associateBy { it.command.lowercase() }
            _slashCommands.value = if (_slashCommands.value.isEmpty()) {
                defaultSlashPresets()
            } else {
                _slashCommands.value.map { presetMap[it.command.lowercase()] ?: it }
            }
            _snippets.value = hostRepo.loadSnippets()
            if (next.keepAliveServiceEnabled && _activeHost.value != null) {
                syncLiveServiceNotification()
            }
        }

        rpcClient.preferWebRtcP2p = next.preferWebRtcP2p
        if (prev.preferWebRtcP2p != next.preferWebRtcP2p) {
            val activeUuid = _activeInstanceUuid.value
            if (!next.preferWebRtcP2p) {
                rpcClient.disconnectMesh()
                if (activeUuid != null) {
                    _transportKind.value = TransportKind.HTTP2_RELAY
                }
            } else if (!activeUuid.isNullOrBlank()) {
                rpcClient.startMeshUpgrade(activeUuid, force = true)
            }
        }

        if (prev.keepAliveServiceEnabled != next.keepAliveServiceEnabled) {
            if (!next.keepAliveServiceEnabled) {
                AgyKeepAliveService.stop(ctx)
            } else if (_activeHost.value != null) {
                syncLiveServiceNotification()
            }
        }
    }

    fun clearAllDrafts() {
        outboxStore.clearAllDrafts()
        _composerDraft.value = ""
    }

    fun resetAllSettings() {
        updateAppSettings(AppSettings())
        setSendDispatchMode(SendDispatchMode.QUEUE)
        updateOrchestratorOptions(OrchestratorOptions())
    }

    private fun loadSavedAppSettings(): AppSettings {
        val migratedV2 = workspacePrefs.getBoolean("transport_default_http2_v2", false)
        if (!migratedV2) {
            workspacePrefs.edit()
                .putBoolean("prefer_webrtc_p2p", false)
                .putBoolean("transport_default_http2_v2", true)
                .apply()
        }
        return AppSettings(
            language = AppLanguage.fromCode(workspacePrefs.getString("app_language", AppLanguage.SYSTEM.code)),
            preferWebRtcP2p = workspacePrefs.getBoolean("prefer_webrtc_p2p", false),
            autoRefreshOnResume = workspacePrefs.getBoolean("auto_refresh_on_resume", true),
            keepAliveServiceEnabled = workspacePrefs.getBoolean("keep_alive_service_enabled", true),
            approvalAlertsEnabled = workspacePrefs.getBoolean("approval_alerts_enabled", true),
            replyAlertsEnabled = workspacePrefs.getBoolean("reply_alerts_enabled", true),
            defaultCollapseProcess = workspacePrefs.getBoolean("default_collapse_process", true)
        )
    }

    fun attachLocalUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isAttachingFiles.value = true
            _workspaceError.value = null
            try {
                val (added, err) = withContext(Dispatchers.IO) {
                    val currentCount = _pendingAttachments.value.size
                    val remaining = (MAX_ATTACHMENTS_PER_MESSAGE - currentCount).coerceAtLeast(0)
                    if (remaining == 0) {
                        return@withContext emptyList<PromptAttachment>() to bi(
                            "单次最多附加 $MAX_ATTACHMENTS_PER_MESSAGE 个文件或图片",
                            "Up to $MAX_ATTACHMENTS_PER_MESSAGE attachments per message"
                        )
                    }
                    val picked = ArrayList<PromptAttachment>(remaining.coerceAtMost(uris.size))
                    val errors = ArrayList<String>()
                    for (uri in uris.take(remaining)) {
                        val (att, e) = buildAttachmentFromUri(uri)
                        if (att != null) picked.add(att)
                        if (!e.isNullOrBlank()) errors.add(e)
                    }
                    if (uris.size > remaining) {
                        errors.add(
                            bi(
                                "已达到单次 $MAX_ATTACHMENTS_PER_MESSAGE 个附件上限，多余项未加入",
                                "Reached $MAX_ATTACHMENTS_PER_MESSAGE-attachment limit; extra files skipped"
                            )
                        )
                    }
                    picked to errors.firstOrNull()
                }
                if (added.isNotEmpty()) {
                    _pendingAttachments.value = _pendingAttachments.value + added
                }
                if (!err.isNullOrBlank()) {
                    _workspaceError.value = err
                }
            } finally {
                _isAttachingFiles.value = false
            }
        }
    }

    fun removePendingAttachment(id: String) {
        _pendingAttachments.value = _pendingAttachments.value.filterNot { it.id == id }
    }

    fun clearPendingAttachments() {
        _pendingAttachments.value = emptyList()
    }

    private fun buildAttachmentFromUri(uri: Uri): Pair<PromptAttachment?, String?> {
        val resolver = ctx.contentResolver
        var displayName = "attachment"
        var reportedSize = -1L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) {
                            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                        }
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            reportedSize = cursor.getLong(sizeIdx)
                        }
                    }
                }
        }
        val detectedMime = resolver.getType(uri)?.trim().orEmpty()
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val fallbackMime = when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "pdf" -> "application/pdf"
            "json" -> "application/json"
            "md" -> "text/markdown"
            "txt", "log", "kt", "java", "py", "ts", "tsx", "js", "jsx", "xml", "yml", "yaml", "gradle", "sh", "sql", "csv" -> "text/plain"
            else -> "application/octet-stream"
        }
        val mime = detectedMime.ifBlank { fallbackMime }
        val isImage = mime.startsWith("image/", ignoreCase = true)

        if (isImage) {
            val rawBytes = resolver.openInputStream(uri)?.use { input ->
                readStreamBounded(input, MAX_RAW_IMAGE_BYTES)
            } ?: return null to bi("图片超过 12MB 限制或无法读取: $displayName", "Image exceeds 12MB or unreadable: $displayName")
            val finalBytes = compressImageIfNeeded(rawBytes, mime)
            val finalMime = if (finalBytes !== rawBytes) "image/jpeg" else mime
            val b64 = Base64.encodeToString(finalBytes, Base64.NO_WRAP)
            return PromptAttachment(
                fileName = displayName,
                mimeType = finalMime,
                sizeBytes = finalBytes.size.toLong(),
                base64Data = b64,
                isImage = true
            ) to null
        }

        if (reportedSize > MAX_BINARY_FILE_BYTES) {
            return null to bi(
                "$displayName 超过 4MB 附件上限 (${reportedSize / 1024} KB)",
                "$displayName exceeds 4MB limit (${reportedSize / 1024} KB)"
            )
        }
        val fileBytes = resolver.openInputStream(uri)?.use { input ->
            readStreamBounded(input, MAX_BINARY_FILE_BYTES)
        } ?: return null to bi("$displayName 超过 4MB 上限或无法读取", "$displayName exceeds 4MB limit or unreadable")

        val isLikelyText = mime.startsWith("text/", ignoreCase = true) ||
            mime.contains("json", ignoreCase = true) ||
            mime.contains("xml", ignoreCase = true) ||
            ext in TEXT_FILE_EXTENSIONS
        if (isLikelyText && fileBytes.size <= MAX_INLINE_TEXT_BYTES && !containsNulByte(fileBytes)) {
            val textStr = fileBytes.toString(Charsets.UTF_8)
            return PromptAttachment(
                fileName = displayName,
                mimeType = mime,
                sizeBytes = fileBytes.size.toLong(),
                base64Data = "",
                isImage = false,
                inlineText = textStr
            ) to null
        }

        val b64 = Base64.encodeToString(fileBytes, Base64.NO_WRAP)
        return PromptAttachment(
            fileName = displayName,
            mimeType = mime,
            sizeBytes = fileBytes.size.toLong(),
            base64Data = b64,
            isImage = false,
            inlineText = null
        ) to null
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun compressImageIfNeeded(raw: ByteArray, mime: String): ByteArray {
        if (mime.equals("image/gif", ignoreCase = true) && raw.size <= MAX_TARGET_IMAGE_BYTES) return raw
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return raw
        if (raw.size <= 550_000 && w <= MAX_IMAGE_DIM_PX && h <= MAX_IMAGE_DIM_PX) return raw

        var sample = 1
        var curW = w
        var curH = h
        while (curW > MAX_IMAGE_DIM_PX * 2 || curH > MAX_IMAGE_DIM_PX * 2) {
            sample *= 2
            curW /= 2
            curH /= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts) ?: return raw
        val scaled = if (decoded.width > MAX_IMAGE_DIM_PX || decoded.height > MAX_IMAGE_DIM_PX) {
            val scale = MAX_IMAGE_DIM_PX.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
            val nw = (decoded.width * scale).toInt().coerceAtLeast(1)
            val nh = (decoded.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, nw, nh, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            if (out.size() > MAX_TARGET_IMAGE_BYTES) {
                out.reset()
                scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
            }
            out.toByteArray()
        } finally {
            scaled.recycle()
        }
    }

    private fun containsNulByte(bytes: ByteArray): Boolean {
        for (b in bytes) {
            if (b.toInt() == 0) return true
        }
        return false
    }

    fun refreshUsageStats() {
        val uuid = _activeInstanceUuid.value ?: return
        usageJob?.cancel()
        usageJob = viewModelScope.launch {
            _isRefreshingUsage.value = true
            try {
                val modelsDef = async { runCatching { rpcClient.getModelConfigs(uuid) }.getOrDefault(emptyList()) }
                val quotaDef = async { runCatching { rpcClient.getUserQuotaSnapshot(uuid) }.getOrNull() }
                val fetchedModels = modelsDef.await()
                val acctQuota = quotaDef.await()
                if (_activeInstanceUuid.value != uuid) return@launch
                if (fetchedModels.isNotEmpty()) {
                    _models.value = fetchedModels
                }
                if (acctQuota != null) {
                    _usageSnapshot.value = _usageSnapshot.value.copy(
                        planName = acctQuota.planName.ifBlank { _usageSnapshot.value.planName },
                        availableCredits = acctQuota.availableCredits ?: _usageSnapshot.value.availableCredits,
                        quotaSummaryDescription = acctQuota.quotaSummaryDescription.ifBlank { _usageSnapshot.value.quotaSummaryDescription },
                        quotaBuckets = if (acctQuota.quotaBuckets.isNotEmpty()) acctQuota.quotaBuckets else _usageSnapshot.value.quotaBuckets,
                        cloudAiCompanionProject = acctQuota.cloudAiCompanionProject.ifBlank { _usageSnapshot.value.cloudAiCompanionProject },
                        quotaFetchNote = acctQuota.quotaFetchNote
                    )
                }
            } finally {
                if (_activeInstanceUuid.value == uuid) {
                    _isRefreshingUsage.value = false
                }
            }
        }
    }

    fun setSendDispatchMode(mode: SendDispatchMode) {
        _sendDispatchMode.value = mode
        workspacePrefs.edit().putString("send_dispatch_mode", mode.name).apply()
    }

    fun toggleSendDispatchMode() {
        val next = if (_sendDispatchMode.value == SendDispatchMode.QUEUE) {
            SendDispatchMode.STEER
        } else {
            SendDispatchMode.QUEUE
        }
        setSendDispatchMode(next)
    }

    fun sendMessage(promptText: String, overrideMode: SendDispatchMode? = null) {
        val attachments = _pendingAttachments.value.toList()
        val trimmed = promptText.trim().ifBlank {
            if (attachments.isNotEmpty()) bi("请查看附带的文件或图片内容。", "Please review the attached file(s) or image(s).") else ""
        }
        if (trimmed.isEmpty() && attachments.isEmpty()) return
        val uuid = _activeInstanceUuid.value ?: return
        val activeOrchOptions = _orchestratorOptions.value

        viewModelScope.launch {
            _isSending.value = true
            _workspaceError.value = null
            try {
                var cid = _activeCascadeId.value
                val summary = _trajectories.value.firstOrNull { it.cascadeId == cid }
                val isCloud = (cid != null && DirectCloudClient.isCloudCascadeId(cid)) || (summary?.isCloud == true)
                if (cid.isNullOrBlank()) {
                    cid = rpcClient.startCascade(
                        instanceUuid = uuid,
                        workspaceUris = _workspaces.value.take(1),
                        initialPrompt = trimmed,
                        modelEnum = _selectedModelEnum.value.takeIf { it.isNotBlank() }
                    )
                    _activeCascadeId.value = cid
                    AgyActionBridge.activeCascadeId = cid
                    selectJob = startTrajectoryStream(uuid, cid, knownStepCount = 0)
                    if (isCloud && attachments.isEmpty()) {
                        _composerDraft.value = ""
                        _pendingAttachments.value = emptyList()
                        _isSending.value = false
                        return@launch
                    }
                }

                // Clear draft & pending attachments immediately upon queuing or sending
                _composerDraft.value = ""
                outboxStore.saveDraft(cid, "")
                _pendingAttachments.value = emptyList()

                val runningNow = _cascadeRunStatus.value == CascadeRunStatus.RUNNING ||
                    _cascadeRunStatus.value == CascadeRunStatus.BUSY
                val chosenMode = overrideMode ?: _sendDispatchMode.value
                if (runningNow && chosenMode == SendDispatchMode.QUEUE) {
                    val queuedEntry = outboxStore.enqueue(
                        cascadeId = cid,
                        instanceUuid = uuid,
                        promptText = trimmed,
                        modelEnum = _selectedModelEnum.value.takeIf { it.isNotBlank() },
                        isCloud = isCloud,
                        knownStepCountBeforeSend = _steps.value.size,
                        dispatchMode = SendDispatchMode.QUEUE,
                        initialState = OutboxDeliveryState.QUEUED_WAIT_IDLE,
                        attachments = attachments,
                        orchestratorOptions = activeOrchOptions
                    )
                    rememberSentMedia(queuedEntry)
                    _outboxMessages.value = outboxStore.loadAll()
                    ConnectionLogStore.info("VM", "Queued message behind running turn (cid=${cid.take(8)}, len=${trimmed.length}, att=${attachments.size})")
                    return@launch
                }

                val entry = outboxStore.enqueue(
                    cascadeId = cid,
                    instanceUuid = uuid,
                    promptText = trimmed,
                    modelEnum = _selectedModelEnum.value.takeIf { it.isNotBlank() },
                    isCloud = isCloud,
                    knownStepCountBeforeSend = _steps.value.size,
                    dispatchMode = SendDispatchMode.STEER,
                    initialState = OutboxDeliveryState.SENDING,
                    attachments = attachments,
                    orchestratorOptions = activeOrchOptions
                )
                rememberSentMedia(entry)
                _outboxMessages.value = outboxStore.loadAll()
                ConnectionLogStore.info("VM", "Dispatching message immediately (mode=${chosenMode.name}, running=$runningNow, att=${attachments.size})")
                dispatchOutboxEntry(entry)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _workspaceError.value = bi("发送失败: ${e.message}", "Send failed: ${e.message}")
            } finally {
                _isSending.value = false
            }
        }
    }

    fun sendQueuedMessageNow(outboxId: String) {
        viewModelScope.launch {
            val (updatedList, target) = outboxStore.promoteToSteer(outboxId)
            _outboxMessages.value = updatedList
            if (target != null) {
                ConnectionLogStore.info("VM", "Promoted queued message to steer now (id=${target.id.take(6)})")
                dispatchOutboxEntry(target.copy(instanceUuid = resolveInstanceUuid(target.instanceUuid)))
            }
        }
    }

    fun moveOutboxToQueue(outboxId: String) {
        _outboxMessages.value = outboxStore.moveToQueue(outboxId)
    }

    fun retryOutboxMessage(outboxId: String) {
        val target = _outboxMessages.value.firstOrNull { it.id == outboxId } ?: return
        viewModelScope.launch {
            _outboxMessages.value = outboxStore.markSending(outboxId)
            dispatchOutboxEntry(
                entry = target.copy(instanceUuid = resolveInstanceUuid(target.instanceUuid)),
                allowReconnectRecovery = true
            )
        }
    }

    fun discardOutboxMessage(outboxId: String) {
        _outboxMessages.value = outboxStore.remove(outboxId)
    }

    fun respondToInteraction(
        interaction: PendingInteraction,
        approve: Boolean,
        scope: String = "PERMISSION_SCOPE_ONCE",
        commandOverride: String? = null,
        selectedOptionId: String? = null,
        selectedOptionIds: List<String> = emptyList(),
        customResponse: String? = null
    ) {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        val isCloud = DirectCloudClient.isCloudCascadeId(cid) ||
            (_trajectories.value.firstOrNull { it.cascadeId == cid }?.isCloud == true)
        viewModelScope.launch {
            try {
                rpcClient.handleUserInteraction(
                    instanceUuid = uuid,
                    cascadeId = cid,
                    interaction = interaction,
                    approve = approve,
                    scope = scope,
                    commandOverride = commandOverride,
                    selectedOptionId = selectedOptionId,
                    selectedOptionIds = selectedOptionIds,
                    customResponse = customResponse,
                    isCloud = isCloud
                )
                refreshAfterInteraction(uuid, cid, interaction.stepIndex)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _workspaceError.value = bi("交互响应失败: ${e.message}", "Interaction failed: ${e.message}")
            }
        }
    }

    private suspend fun refreshAfterInteraction(uuid: String, cid: String, stepIndex: Int) {
        val updated = runCatching {
            rpcClient.fetchBoundedStepsPage(
                instanceUuid = uuid,
                cascadeId = cid,
                startIndex = (stepIndex - 1).coerceAtLeast(0),
                endIndexExclusive = stepIndex + 4
            )
        }.getOrDefault(emptyList())
        if (_activeInstanceUuid.value == uuid && _activeCascadeId.value == cid) {
            mergeSteps(updated)
        }
    }

    fun cancelCurrentRun() {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        viewModelScope.launch {
            runCatching { rpcClient.cancelInvocation(uuid, cid) }
                .onFailure { _workspaceError.value = bi("停止失败: ${it.message}", "Stop failed: ${it.message}") }
        }
    }

    // -------------------------------------------------------------------------
    // @ File Search & / Slash Commands
    // -------------------------------------------------------------------------

    fun searchWorkspaceFiles(query: String) {
        val uuid = _activeInstanceUuid.value ?: return
        val wsUri = _workspaces.value.firstOrNull().orEmpty()
        fileSearchJob?.cancel()
        fileSearchJob = viewModelScope.launch {
            _isSearchingFiles.value = true
            delay(180L)
            runCatching { rpcClient.searchWorkspaceFiles(uuid, query, wsUri) }
                .onSuccess { if (_activeInstanceUuid.value == uuid) _workspaceFiles.value = it }
            _isSearchingFiles.value = false
        }
    }

    fun loadSlashCommands() {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value
        val wsList = _workspaces.value
        val modelEnum = _selectedModelEnum.value.takeIf { it.isNotBlank() }
        viewModelScope.launch {
            val remote = runCatching { rpcClient.fetchLiveSlashCommands(uuid, wsList, cid, modelEnum) }
                .getOrDefault(emptyList())
            val combined = (remote + defaultSlashPresets()).distinctBy { it.command.lowercase() }
            if (_activeInstanceUuid.value == uuid) {
                _slashCommands.value = combined
            }
        }
    }

    // -------------------------------------------------------------------------
    // Turn Diff Review & Git VCS
    // -------------------------------------------------------------------------

    fun loadTurnDiffs(stepIndex: Int? = null) {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        val isCloud = DirectCloudClient.isCloudCascadeId(cid) ||
            (_trajectories.value.firstOrNull { it.cascadeId == cid }?.isCloud == true)
        viewModelScope.launch {
            _isLoadingDiffs.value = true
            _diffStatusMessage.value = null
            runCatching {
                rpcClient.getTurnDiff(uuid, cid, stepIndex, isCloud)
            }.onSuccess {
                _turnDiffs.value = it
                if (it.isEmpty()) _diffStatusMessage.value = bi("当前轮次暂无代码文件改动", "No file changes in current turn")
            }.onFailure {
                _diffStatusMessage.value = bi("拉取 Diff 失败: ${it.message}", "Failed to load diff: ${it.message}")
            }
            _isLoadingDiffs.value = false
        }
    }

    fun gitStage(path: String, staged: Boolean) {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        viewModelScope.launch {
            _isGitBusy.value = true
            runCatching {
                if (staged) rpcClient.gitUnstageFile(uuid, cid, path)
                else rpcClient.gitStageFile(uuid, cid, path)
            }.onSuccess {
                _turnDiffs.value = _turnDiffs.value.map {
                    if (it.path == path) it.copy(isStaged = !staged) else it
                }
                val fname = path.substringAfterLast('/')
                _diffStatusMessage.value = if (staged) {
                    bi("已取消暂存 $fname", "Unstaged $fname")
                } else {
                    bi("已暂存 $fname", "Staged $fname")
                }
            }.onFailure {
                _diffStatusMessage.value = bi("Git 操作失败: ${it.message}", "Git action failed: ${it.message}")
            }
            _isGitBusy.value = false
        }
    }

    fun gitDiscard(path: String) {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        viewModelScope.launch {
            _isGitBusy.value = true
            runCatching {
                rpcClient.gitDiscardFile(uuid, cid, path)
            }.onSuccess {
                _turnDiffs.value = _turnDiffs.value.filterNot { it.path == path }
                _diffStatusMessage.value = bi("已还原文件改动", "Reverted file changes")
            }.onFailure {
                _diffStatusMessage.value = bi("还原失败: ${it.message}", "Revert failed: ${it.message}")
            }
            _isGitBusy.value = false
        }
    }

    fun gitCommitAndOptionallyPush(message: String, includeUnstaged: Boolean, amend: Boolean, pushAfter: Boolean) {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) {
            _diffStatusMessage.value = bi("请填写 Commit 说明", "Please enter a commit message")
            return
        }
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        val branch = _trajectories.value.firstOrNull { it.cascadeId == cid }?.branchName.orEmpty()
        viewModelScope.launch {
            _isGitBusy.value = true
            runCatching {
                rpcClient.gitCommitChanges(uuid, cid, trimmed, includeUnstaged, amend)
                if (pushAfter) rpcClient.gitPushBranch(uuid, cid, branch)
            }.onSuccess {
                _diffStatusMessage.value = if (pushAfter) {
                    bi("Commit 并推送成功", "Committed & pushed")
                } else {
                    bi("Commit 成功", "Committed")
                }
                loadTurnDiffs()
            }.onFailure {
                _diffStatusMessage.value = bi("提交失败: ${it.message}", "Commit failed: ${it.message}")
            }
            _isGitBusy.value = false
        }
    }

    // -------------------------------------------------------------------------
    // Artifacts Preview & Download
    // -------------------------------------------------------------------------

    fun loadArtifacts() {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value ?: return
        artifactsJob?.cancel()
        artifactsJob = viewModelScope.launch {
            _isLoadingArtifacts.value = true
            _artifactStatusMessage.value = null
            try {
                val snapDef = async {
                    runCatching { rpcClient.getArtifactSnapshots(uuid, cid) }.getOrDefault(emptyList())
                }
                val diffDef = async {
                    runCatching { rpcClient.getTurnArtifactDiffs(uuid, cid) }.getOrDefault(emptyList())
                }
                val stepItems = AntigravityProto.extractArtifactsFromSteps(_steps.value)
                val merged = mergeArtifactCatalogs(
                    snapshots = snapDef.await(),
                    diffs = diffDef.await(),
                    fromSteps = stepItems
                )
                if (_activeInstanceUuid.value == uuid && _activeCascadeId.value == cid) {
                    _artifacts.value = merged
                    _artifactStatusMessage.value = if (merged.isEmpty()) {
                        bi("当前对话暂未检测到产出的文件、报告或图片。", "No artifacts, reports, or images detected in this conversation yet.")
                    } else null
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (_activeInstanceUuid.value == uuid && _activeCascadeId.value == cid) {
                    _artifactStatusMessage.value = bi("加载产物列表失败: ${e.message}", "Failed to load artifacts: ${e.message}")
                }
            } finally {
                if (_activeInstanceUuid.value == uuid && _activeCascadeId.value == cid) {
                    _isLoadingArtifacts.value = false
                }
            }
        }
    }

    private fun mergeArtifactCatalogs(
        snapshots: List<ArtifactItem>,
        diffs: List<ArtifactItem>,
        fromSteps: List<ArtifactItem>
    ): List<ArtifactItem> {
        val map = LinkedHashMap<String, ArtifactItem>()
        fun insertOrEnrich(item: ArtifactItem) {
            val key = item.uri.trim().lowercase().ifBlank { item.id.lowercase() }
            val existing = map[key]
            if (existing == null) {
                map[key] = item
            } else {
                map[key] = existing.copy(
                    name = existing.name.ifBlank { item.name },
                    summary = existing.summary.ifBlank { item.summary },
                    artifactType = existing.artifactType.ifBlank { item.artifactType },
                    updatedAtLabel = existing.updatedAtLabel.ifBlank { item.updatedAtLabel },
                    contentText = existing.contentText ?: item.contentText,
                    contentBytes = existing.contentBytes ?: item.contentBytes,
                    sizeBytes = maxOf(existing.sizeBytes, item.sizeBytes),
                    isImage = existing.isImage || item.isImage
                )
            }
        }
        snapshots.forEach(::insertOrEnrich)
        diffs.forEach(::insertOrEnrich)
        fromSteps.forEach(::insertOrEnrich)
        return map.values.toList()
    }

    private fun refreshArtifactsFromCurrentSteps(steps: List<CascadeStepItem>) {
        val fromSteps = AntigravityProto.extractArtifactsFromSteps(steps)
        if (fromSteps.isEmpty()) return
        val merged = mergeArtifactCatalogs(
            snapshots = _artifacts.value,
            diffs = emptyList(),
            fromSteps = fromSteps
        )
        if (merged != _artifacts.value) {
            _artifacts.value = merged
        }
    }

    fun openArtifactPreview(item: ArtifactItem) {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value.orEmpty()
        val mime = ArtifactDownloader.guessMimeType(item.name)
        val inlineBytes = item.contentBytes ?: item.contentText?.toByteArray(Charsets.UTF_8)
        if (inlineBytes != null && !item.isImage) {
            previewJob?.cancel()
            _artifactPreview.value = ArtifactPreviewState(
                uri = item.uri,
                title = item.name,
                mimeType = mime,
                sizeBytes = maxOf(item.sizeBytes, inlineBytes.size.toLong()),
                isLoading = false,
                textContent = item.contentText ?: ArtifactDownloader.decodeTextIfTextual(inlineBytes, item.name),
                rawBytes = inlineBytes,
                isImage = false,
                isMarkdown = ArtifactDownloader.isMarkdownFileName(item.name)
            )
            return
        }
        fetchPreviewRemote(
            instanceUuid = uuid,
            cascadeId = cid,
            rawPathOrUri = item.uri,
            displayTitle = item.name,
            fallbackText = item.contentText
        )
    }

    fun openLocalFilePreview(rawPathOrUri: String) {
        val uuid = _activeInstanceUuid.value ?: return
        val cid = _activeCascadeId.value.orEmpty()
        val normalizedKey = rawPathOrUri.trim().lowercase()
        val existing = _artifacts.value.firstOrNull {
            it.uri.trim().lowercase() == normalizedKey ||
                it.uri.removePrefix("file:///").replace('\\', '/').equals(
                    rawPathOrUri.removePrefix("file:///").replace('\\', '/'),
                    ignoreCase = true
                )
        }
        if (existing != null) {
            openArtifactPreview(existing)
            return
        }
        fetchPreviewRemote(
            instanceUuid = uuid,
            cascadeId = cid,
            rawPathOrUri = rawPathOrUri,
            displayTitle = ArtifactDownloader.sanitizeFileName(rawPathOrUri),
            fallbackText = null
        )
    }

    private fun fetchPreviewRemote(
        instanceUuid: String,
        cascadeId: String,
        rawPathOrUri: String,
        displayTitle: String,
        fallbackText: String?
    ) {
        previewJob?.cancel()
        val mime = ArtifactDownloader.guessMimeType(displayTitle)
        _artifactPreview.value = ArtifactPreviewState(
            uri = rawPathOrUri,
            title = displayTitle,
            mimeType = mime,
            isLoading = true,
            isCheckingMeta = true,
            isImage = ArtifactDownloader.isImageFileName(displayTitle),
            isMarkdown = ArtifactDownloader.isMarkdownFileName(displayTitle)
        )
        previewJob = viewModelScope.launch {
            try {
                val ws = _workspaces.value.firstOrNull().orEmpty()
                val meta = rpcClient.statRemoteFileMeta(
                    instanceUuid = instanceUuid,
                    cascadeId = cascadeId,
                    rawPathOrUri = rawPathOrUri,
                    workspaceUri = ws
                )
                val resolvedMetaTitle = meta?.fileName?.ifBlank { displayTitle } ?: displayTitle
                val resolvedMetaMime = ArtifactDownloader.guessMimeType(resolvedMetaTitle)
                val knownSize = meta?.sizeBytes ?: 0L
                val resolvedUri = meta?.uri?.ifBlank { rawPathOrUri } ?: rawPathOrUri

                val existingLocal = withContext(Dispatchers.IO) {
                    ArtifactDownloader.findExistingOwnedDownload(ctx, resolvedMetaTitle, knownSize)
                }

                if (knownSize > ArtifactDownloader.SERVER_MAX_READ_FILE_BYTES) {
                    _artifactPreview.value = ArtifactPreviewState(
                        uri = resolvedUri,
                        title = resolvedMetaTitle,
                        mimeType = resolvedMetaMime,
                        sizeBytes = knownSize,
                        isLoading = false,
                        isCheckingMeta = false,
                        isImage = ArtifactDownloader.isImageFileName(resolvedMetaTitle),
                        isMarkdown = ArtifactDownloader.isMarkdownFileName(resolvedMetaTitle),
                        deferredBinaryDownload = true,
                        exceedsServerLimit = true,
                        savedLocalUri = existingLocal?.localUri.orEmpty(),
                        savedLocalPath = existingLocal?.displayPath.orEmpty(),
                        savedLocalFileName = existingLocal?.fileName.orEmpty()
                    )
                    return@launch
                }

                val shouldAutoLoad = if (meta != null) {
                    ArtifactDownloader.shouldAutoLoadPreview(resolvedMetaTitle, knownSize)
                } else {
                    ArtifactDownloader.isPreviewableFileName(resolvedMetaTitle)
                }
                if (!shouldAutoLoad) {
                    _artifactPreview.value = ArtifactPreviewState(
                        uri = resolvedUri,
                        title = resolvedMetaTitle,
                        mimeType = resolvedMetaMime,
                        sizeBytes = knownSize,
                        isLoading = false,
                        isCheckingMeta = false,
                        isImage = ArtifactDownloader.isImageFileName(resolvedMetaTitle),
                        isMarkdown = ArtifactDownloader.isMarkdownFileName(resolvedMetaTitle),
                        deferredBinaryDownload = true,
                        exceedsServerLimit = false,
                        savedLocalUri = existingLocal?.localUri.orEmpty(),
                        savedLocalPath = existingLocal?.displayPath.orEmpty(),
                        savedLocalFileName = existingLocal?.fileName.orEmpty()
                    )
                    return@launch
                }

                _artifactPreview.value = _artifactPreview.value?.copy(
                    uri = resolvedUri,
                    title = resolvedMetaTitle,
                    mimeType = resolvedMetaMime,
                    sizeBytes = knownSize,
                    isCheckingMeta = false,
                    isLoading = true,
                    downloadedBytes = 0L,
                    downloadProgress = if (knownSize > 0L) 0f else null
                )

                val payload = rpcClient.readRemoteFile(
                    instanceUuid = instanceUuid,
                    cascadeId = cascadeId,
                    rawPathOrUri = resolvedUri,
                    workspaceUri = ws,
                    expectedSizeBytes = knownSize
                ) { received, total ->
                    val frac = if (total > 0L) (received.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    _artifactPreview.value = _artifactPreview.value?.copy(
                        downloadedBytes = received,
                        sizeBytes = if (total > 0L && knownSize <= 0L) total else _artifactPreview.value?.sizeBytes ?: knownSize,
                        downloadProgress = frac
                    )
                }
                val resolvedTitle = payload.fileName.ifBlank { resolvedMetaTitle }
                val resolvedMime = ArtifactDownloader.guessMimeType(resolvedTitle)
                val isImg = ArtifactDownloader.isImageFileName(resolvedTitle) || isImageMagicBytes(payload.rawBytes)
                _artifactPreview.value = ArtifactPreviewState(
                    uri = payload.uri,
                    title = resolvedTitle,
                    mimeType = resolvedMime,
                    sizeBytes = maxOf(knownSize, payload.sizeBytes),
                    isLoading = false,
                    isCheckingMeta = false,
                    textContent = if (!isImg) (payload.textContent ?: fallbackText) else null,
                    rawBytes = payload.rawBytes,
                    isImage = isImg,
                    isMarkdown = !isImg && ArtifactDownloader.isMarkdownFileName(resolvedTitle),
                    truncated = payload.truncated,
                    downloadProgress = 1f,
                    downloadedBytes = payload.rawBytes.size.toLong()
                )
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (fallbackText != null) {
                    val bytes = fallbackText.toByteArray(Charsets.UTF_8)
                    _artifactPreview.value = ArtifactPreviewState(
                        uri = rawPathOrUri,
                        title = displayTitle,
                        mimeType = mime,
                        sizeBytes = bytes.size.toLong(),
                        isLoading = false,
                        isCheckingMeta = false,
                        textContent = fallbackText,
                        rawBytes = bytes,
                        isImage = false,
                        isMarkdown = ArtifactDownloader.isMarkdownFileName(displayTitle)
                    )
                } else {
                    _artifactPreview.value = _artifactPreview.value?.copy(
                        isLoading = false,
                        isCheckingMeta = false,
                        error = bi("读取远程文件失败: ${e.message ?: "未知错误"}", "Failed to read remote file: ${e.message ?: "Unknown error"}")
                    )
                }
            }
        }
    }

    fun startDeferredPreviewDownload(onResult: (Result<ArtifactDownloader.SaveDownloadResult>) -> Unit) {
        val state = _artifactPreview.value ?: return
        if (state.isDownloading) return
        val uuid = _activeInstanceUuid.value ?: run {
            onResult(Result.failure(IllegalStateException(bi("桌面实例未连接", "Desktop instance not connected"))))
            return
        }
        val cid = _activeCascadeId.value.orEmpty()
        val ws = _workspaces.value.firstOrNull().orEmpty()
        downloadJob?.cancel()
        if (state.exceedsServerLimit || state.sizeBytes > ArtifactDownloader.SERVER_MAX_READ_FILE_BYTES) {
            downloadJob = viewModelScope.launch {
                _artifactPreview.value = _artifactPreview.value?.copy(
                    isDownloading = true,
                    error = null,
                    downloadedBytes = 0L,
                    downloadProgress = null,
                    downloadStageLabel = bi("正在创建桌面终端...", "Creating desktop terminal...")
                )
                try {
                    val staged = downloadLargeFileViaTerminal(
                        instanceUuid = uuid,
                        cascadeId = cid,
                        workspaceUri = ws,
                        rawPathOrUri = state.uri,
                        displayTitle = state.title,
                        expectedSizeBytes = state.sizeBytes
                    ) { stage, written, total, frac ->
                        _artifactPreview.value = _artifactPreview.value?.copy(
                            isDownloading = true,
                            downloadedBytes = written,
                            sizeBytes = if (total > 0L) total else _artifactPreview.value?.sizeBytes ?: state.sizeBytes,
                            downloadProgress = frac,
                            downloadStageLabel = stage
                        )
                    }
                    _artifactPreview.value = _artifactPreview.value?.copy(
                        isDownloading = false,
                        downloadProgress = 1f,
                        downloadStageLabel = "",
                        downloadedBytes = staged.totalBytes
                    )
                    saveOrPromptFileConflict(
                        fileName = state.title,
                        stagedFile = staged.file,
                        mimeType = state.mimeType,
                        previewUri = state.uri,
                        onResult = onResult
                    )
                } catch (c: CancellationException) {
                    _artifactPreview.value = _artifactPreview.value?.copy(
                        isDownloading = false,
                        downloadProgress = null,
                        downloadStageLabel = ""
                    )
                    throw c
                } catch (t: Throwable) {
                    val blocked = AntigravityRpcClient.isTerminalGatewayBlockedError(t)
                    val msg = if (blocked) {
                        bi(
                            "网关拦截或不支持终端 RPC (${t.message})。可点击「让桌面 Agent 切片」作为替代方案。",
                            "Gateway blocked or unsupported terminal RPC (${t.message}). Tap 'Ask Agent to Split' as fallback."
                        )
                    } else {
                        bi("分片下载失败: ${t.message ?: "未知错误"}", "Chunked download failed: ${t.message ?: "Unknown error"}")
                    }
                    _artifactPreview.value = _artifactPreview.value?.copy(
                        isDownloading = false,
                        downloadProgress = null,
                        downloadStageLabel = "",
                        terminalGatewayBlocked = blocked,
                        error = msg
                    )
                    onResult(Result.failure(t))
                }
            }
            return
        }
        downloadJob = viewModelScope.launch {
            _artifactPreview.value = _artifactPreview.value?.copy(
                isDownloading = true,
                error = null,
                downloadedBytes = 0L,
                downloadProgress = if (state.sizeBytes > 0L) 0f else null
            )
            try {
                val payload = rpcClient.readRemoteFile(
                    instanceUuid = uuid,
                    cascadeId = cid,
                    rawPathOrUri = state.uri,
                    workspaceUri = ws,
                    expectedSizeBytes = state.sizeBytes
                ) { received, total ->
                    val frac = if (total > 0L) (received.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    _artifactPreview.value = _artifactPreview.value?.copy(
                        isDownloading = true,
                        downloadedBytes = received,
                        downloadProgress = frac
                    )
                }
                val resolvedTitle = payload.fileName.ifBlank { state.title }
                val resolvedMime = ArtifactDownloader.guessMimeType(resolvedTitle)
                val isImg = ArtifactDownloader.isImageFileName(resolvedTitle) || isImageMagicBytes(payload.rawBytes)
                _artifactPreview.value = ArtifactPreviewState(
                    uri = payload.uri,
                    title = resolvedTitle,
                    mimeType = resolvedMime,
                    sizeBytes = maxOf(state.sizeBytes, payload.sizeBytes),
                    isLoading = false,
                    textContent = if (!isImg) payload.textContent else null,
                    rawBytes = payload.rawBytes,
                    isImage = isImg,
                    isMarkdown = !isImg && ArtifactDownloader.isMarkdownFileName(resolvedTitle),
                    truncated = payload.truncated,
                    deferredBinaryDownload = false,
                    isDownloading = false,
                    downloadedBytes = payload.rawBytes.size.toLong(),
                    downloadProgress = 1f
                )
                saveOrPromptDownloadConflict(
                    fileName = resolvedTitle,
                    bytes = payload.rawBytes,
                    mimeType = resolvedMime,
                    onResult = onResult
                )
            } catch (c: CancellationException) {
                _artifactPreview.value = _artifactPreview.value?.copy(
                    isDownloading = false,
                    downloadProgress = null
                )
                throw c
            } catch (t: Throwable) {
                _artifactPreview.value = _artifactPreview.value?.copy(
                    isDownloading = false,
                    downloadProgress = null,
                    error = bi("下载失败: ${t.message ?: "未知错误"}", "Download failed: ${t.message ?: "Unknown error"}")
                )
                onResult(Result.failure(t))
            }
        }
    }

    fun sendAgentSplitFallbackPrompt() {
        val state = _artifactPreview.value ?: return
        val shellKind = if (state.uri.removePrefix("file:///").let { it.length >= 2 && it[1] == ':' }) {
            TerminalChunkTransfer.ShellKind.POWERSHELL
        } else {
            TerminalChunkTransfer.ShellKind.POSIX
        }
        val sourcePath = TerminalChunkTransfer.toShellFilePath(state.uri, shellKind)
        val token = UUID.randomUUID().toString().replace("-", "").take(10)
        val tempDir = TerminalChunkTransfer.buildTempDirPath(sourcePath, _workspaces.value.firstOrNull().orEmpty(), shellKind, token)
        val prompt = TerminalChunkTransfer.buildAgentSplitPrompt(sourcePath, tempDir)
        closeArtifactPreview()
        sendMessage(prompt)
    }

    private data class StagedLargeDownload(
        val file: File,
        val totalBytes: Long,
        val sha256: String
    )

    private suspend fun downloadLargeFileViaTerminal(
        instanceUuid: String,
        cascadeId: String,
        workspaceUri: String,
        rawPathOrUri: String,
        displayTitle: String,
        expectedSizeBytes: Long,
        onProgress: (stageLabel: String, writtenBytes: Long, totalBytes: Long, fraction: Float?) -> Unit
    ): StagedLargeDownload {
        val token = UUID.randomUUID().toString().replace("-", "").take(10)
        val streamId = "agy-dl-$token"
        val stageDir = File(ctx.cacheDir, "large_downloads").apply { mkdirs() }
        val stagedFile = File(stageDir, "dl_$token.tmp")
        var terminalId: String? = null
        var shellKind: TerminalChunkTransfer.ShellKind? = null
        var remoteTempDir: String? = null
        var cmdOffset = 0L

        try {
            onProgress(bi("正在创建桌面终端...", "Creating desktop terminal..."), 0L, expectedSizeBytes, null)
            val term = rpcClient.createTerminal(
                instanceUuid = instanceUuid,
                workspaceUri = workspaceUri,
                conversationId = cascadeId,
                skipAdopt = true
            )
            terminalId = term.terminalId
            val detectedShell = TerminalChunkTransfer.detectShellKind(term.title, term.cwd, rawPathOrUri)
            shellKind = detectedShell
            val sourcePath = TerminalChunkTransfer.toShellFilePath(rawPathOrUri, detectedShell)
            val tempDir = TerminalChunkTransfer.buildTempDirPath(sourcePath, term.cwd, detectedShell, token)
            remoteTempDir = tempDir
            ConnectionLogStore.info(
                "DL",
                "Large download start file='$displayTitle' size=$expectedSizeBytes shell=$detectedShell tempDir=$tempDir"
            )

            onProgress(bi("正在请求桌面切片 (4MB/片)...", "Staging 4MB chunks on desktop..."), 0L, expectedSizeBytes, null)
            delay(400L)
            val chunkCmd = TerminalChunkTransfer.buildChunkCommand(
                shellKind = detectedShell,
                sourceFilePath = sourcePath,
                tempDirPath = tempDir
            )
            cmdOffset = rpcClient.sendTerminalCommand(instanceUuid, term.terminalId, chunkCmd, streamId, cmdOffset)

            val manifestUri = TerminalChunkTransfer.toDesktopFileUri(
                TerminalChunkTransfer.joinChildPath(tempDir, TerminalChunkTransfer.MANIFEST_FILE_NAME, detectedShell)
            )
            val manifestDeadline = System.currentTimeMillis() + TerminalChunkTransfer.MANIFEST_WAIT_TIMEOUT_MS
            var manifest: TerminalChunkTransfer.ChunkManifest? = null
            while (System.currentTimeMillis() < manifestDeadline) {
                val meta = rpcClient.statRemoteFileMeta(instanceUuid, cascadeId, manifestUri, workspaceUri)
                if (meta != null && meta.sizeBytes > 0L) {
                    val manifestPayload = rpcClient.readRemoteFile(
                        instanceUuid = instanceUuid,
                        cascadeId = cascadeId,
                        rawPathOrUri = manifestUri,
                        workspaceUri = workspaceUri,
                        expectedSizeBytes = meta.sizeBytes
                    )
                    val json = String(manifestPayload.rawBytes, Charsets.UTF_8)
                    manifest = TerminalChunkTransfer.parseManifestJson(json)
                    break
                }
                delay(TerminalChunkTransfer.MANIFEST_POLL_INTERVAL_MS)
            }
            val readyManifest = manifest
                ?: throw java.io.IOException(bi("等待桌面分片清单超时", "Timed out waiting for desktop chunk manifest"))

            ConnectionLogStore.info(
                "DL",
                "Manifest ready total=${readyManifest.totalSize} chunks=${readyManifest.chunkCount} sha=${readyManifest.sha256.take(12)}"
            )
            val verifiedSha = FileOutputStream(stagedFile).use { fos ->
                TerminalChunkTransfer.streamMergeChunksToOutput(
                    manifest = readyManifest,
                    out = fos,
                    fetchChunk = { chunk, _ ->
                        val chunkUri = TerminalChunkTransfer.toDesktopFileUri(
                            TerminalChunkTransfer.joinChildPath(tempDir, chunk.name, detectedShell)
                        )
                        rpcClient.readRemoteFile(
                            instanceUuid = instanceUuid,
                            cascadeId = cascadeId,
                            rawPathOrUri = chunkUri,
                            workspaceUri = workspaceUri,
                            expectedSizeBytes = chunk.size
                        ).rawBytes
                    },
                    onProgress = { written, total, doneChunks, totalChunks ->
                        val frac = if (total > 0L) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                        val mbDone = String.format(java.util.Locale.US, "%.1f", written / (1024.0 * 1024.0))
                        val mbTot = String.format(java.util.Locale.US, "%.1f", total / (1024.0 * 1024.0))
                        onProgress(
                            bi(
                                "分片 $doneChunks/$totalChunks · $mbDone / $mbTot MB",
                                "Chunk $doneChunks/$totalChunks · $mbDone / $mbTot MB"
                            ),
                            written,
                            total,
                            frac
                        )
                    }
                )
            }
            ConnectionLogStore.info("DL", "Large download verified sha=${verifiedSha.take(12)} bytes=${readyManifest.totalSize}")
            return StagedLargeDownload(
                file = stagedFile,
                totalBytes = readyManifest.totalSize,
                sha256 = verifiedSha
            )
        } catch (t: Throwable) {
            stagedFile.delete()
            throw t
        } finally {
            withContext(NonCancellable) {
                val tid = terminalId
                val sk = shellKind
                val dir = remoteTempDir
                if (tid != null && sk != null && dir != null) {
                    runCatching {
                        val cleanup = TerminalChunkTransfer.buildCleanupCommand(sk, dir)
                        rpcClient.sendTerminalCommand(instanceUuid, tid, cleanup, streamId, cmdOffset)
                        delay(250L)
                    }.onFailure { ConnectionLogStore.warn("DL", "Remote chunk cleanup failed: ${it.message}") }
                }
                if (tid != null) {
                    runCatching { rpcClient.closeTerminal(instanceUuid, tid, force = true) }
                        .onFailure { ConnectionLogStore.warn("DL", "CloseTerminal failed: ${it.message}") }
                }
            }
        }
    }

    fun cancelActiveDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _activeDownload.value = null
        _artifactPreview.value = _artifactPreview.value?.copy(
            isDownloading = false,
            downloadProgress = null
        )
    }

    fun openUserMediaPreview(media: UserMediaAttachment) {
        val title = media.resolvedTitle
        val mime = media.mimeType.ifBlank { ArtifactDownloader.guessMimeType(title) }
        val fullB64 = media.inlineBase64
        val cachedRemoteBytes = media.remoteUri.takeIf { it.isNotBlank() }?.let { hydratedBytesByUri[it] }
        val inlineBytes = when {
            fullB64.isNotBlank() -> runCatching { Base64.decode(fullB64, Base64.DEFAULT) }.getOrNull()
            cachedRemoteBytes != null && cachedRemoteBytes.isNotEmpty() -> cachedRemoteBytes
            media.remoteUri.isBlank() && media.thumbnailBase64.isNotBlank() ->
                runCatching { Base64.decode(media.thumbnailBase64, Base64.DEFAULT) }.getOrNull()
            else -> null
        }
        if (inlineBytes != null && inlineBytes.isNotEmpty()) {
            previewJob?.cancel()
            val isImg = media.isImage || isImageMagicBytes(inlineBytes)
            _artifactPreview.value = ArtifactPreviewState(
                uri = media.remoteUri.ifBlank { "inline://$title" },
                title = title,
                mimeType = mime,
                sizeBytes = inlineBytes.size.toLong(),
                isLoading = false,
                textContent = if (!isImg) ArtifactDownloader.decodeTextIfTextual(inlineBytes, title) else null,
                rawBytes = inlineBytes,
                isImage = isImg,
                isMarkdown = !isImg && ArtifactDownloader.isMarkdownFileName(title)
            )
            return
        }
        if (media.remoteUri.isNotBlank()) {
            openLocalFilePreview(media.remoteUri)
        }
    }

    fun retryArtifactPreview() {
        val current = _artifactPreview.value ?: return
        if (current.uri.startsWith("inline://")) return
        openLocalFilePreview(current.uri)
    }

    fun closeArtifactPreview() {
        previewJob?.cancel()
        downloadJob?.cancel()
        _artifactPreview.value = null
    }

    fun downloadArtifactToPhone(
        item: ArtifactItem,
        onResult: (Result<ArtifactDownloader.SaveDownloadResult>) -> Unit
    ) {
        val uuid = _activeInstanceUuid.value
        val cid = _activeCascadeId.value.orEmpty()
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            try {
                val cachedBytes = item.contentBytes ?: item.contentText?.takeIf { !item.isImage }?.toByteArray(Charsets.UTF_8)
                val (fileName, bytes) = if (cachedBytes != null) {
                    item.name to cachedBytes
                } else {
                    checkNotNull(uuid) { bi("桌面实例未连接", "Desktop instance not connected") }
                    val ws = _workspaces.value.firstOrNull().orEmpty()
                    _activeDownload.value = ActiveDownloadState(
                        uri = item.uri,
                        fileName = item.name,
                        stageLabel = bi("检查文件信息...", "Checking file info...")
                    )
                    val meta = rpcClient.statRemoteFileMeta(uuid, cid, item.uri, ws)
                    val expectedSize = meta?.sizeBytes ?: item.sizeBytes
                    val resolvedUri = meta?.uri ?: item.uri
                    val resolvedName = meta?.fileName?.ifBlank { item.name } ?: item.name
                    if (expectedSize > ArtifactDownloader.SERVER_MAX_READ_FILE_BYTES) {
                        val staged = downloadLargeFileViaTerminal(
                            instanceUuid = uuid,
                            cascadeId = cid,
                            workspaceUri = ws,
                            rawPathOrUri = resolvedUri,
                            displayTitle = resolvedName,
                            expectedSizeBytes = expectedSize
                        ) { stage, written, total, frac ->
                            _activeDownload.value = ActiveDownloadState(
                                uri = resolvedUri,
                                fileName = resolvedName,
                                receivedBytes = written,
                                totalBytes = total,
                                progress = frac,
                                stageLabel = stage
                            )
                        }
                        _activeDownload.value = null
                        saveOrPromptFileConflict(
                            fileName = resolvedName,
                            stagedFile = staged.file,
                            mimeType = ArtifactDownloader.guessMimeType(resolvedName),
                            previewUri = resolvedUri,
                            onResult = onResult
                        )
                        return@launch
                    }
                    _activeDownload.value = ActiveDownloadState(
                        uri = resolvedUri,
                        fileName = resolvedName,
                        totalBytes = expectedSize,
                        progress = if (expectedSize > 0L) 0f else null
                    )
                    val payload = rpcClient.readRemoteFile(
                        instanceUuid = uuid,
                        cascadeId = cid,
                        rawPathOrUri = resolvedUri,
                        workspaceUri = ws,
                        expectedSizeBytes = expectedSize
                    ) { received, total ->
                        val effTotal = if (total > 0L) total else expectedSize
                        val frac = if (effTotal > 0L) (received.toFloat() / effTotal.toFloat()).coerceIn(0f, 1f) else null
                        _activeDownload.value = ActiveDownloadState(
                            uri = resolvedUri,
                            fileName = resolvedName,
                            receivedBytes = received,
                            totalBytes = effTotal,
                            progress = frac
                        )
                    }
                    payload.fileName.ifBlank { item.name } to payload.rawBytes
                }
                _activeDownload.value = null
                saveOrPromptDownloadConflict(
                    fileName = fileName,
                    bytes = bytes,
                    mimeType = ArtifactDownloader.guessMimeType(fileName),
                    onResult = onResult
                )
            } catch (c: CancellationException) {
                _activeDownload.value = null
                throw c
            } catch (t: Throwable) {
                _activeDownload.value = null
                onResult(Result.failure(t))
            }
        }
    }

    fun downloadCurrentPreviewToPhone(
        onResult: (Result<ArtifactDownloader.SaveDownloadResult>) -> Unit
    ) {
        val state = _artifactPreview.value ?: run {
            onResult(Result.failure(IllegalStateException(bi("没有可下载的预览内容", "No preview content to download"))))
            return
        }
        val bytes = state.rawBytes ?: state.textContent?.toByteArray(Charsets.UTF_8)
        if (bytes == null) {
            onResult(Result.failure(IllegalStateException(bi("文件内容尚未加载完成", "File content is still loading"))))
            return
        }
        viewModelScope.launch {
            saveOrPromptDownloadConflict(
                fileName = state.title,
                bytes = bytes,
                mimeType = state.mimeType,
                onResult = onResult
            )
        }
    }

    private suspend fun saveOrPromptDownloadConflict(
        fileName: String,
        bytes: ByteArray,
        mimeType: String,
        onResult: (Result<ArtifactDownloader.SaveDownloadResult>) -> Unit
    ) {
        val safeName = ArtifactDownloader.sanitizeFileName(fileName)
        val conflict = withContext(Dispatchers.IO) {
            ArtifactDownloader.checkDownloadConflict(ctx, safeName)
        }
        if (conflict != null) {
            val suggested = withContext(Dispatchers.IO) {
                ArtifactDownloader.pickUniqueFileName(conflict) { candidate ->
                    ArtifactDownloader.checkDownloadConflict(ctx, candidate) != null
                }
            }
            _downloadConflict.value = DownloadConflictPrompt(
                fileName = conflict,
                suggestedRename = suggested,
                mimeType = mimeType,
                bytes = bytes,
                onResult = onResult
            )
            return
        }
        val result = runCatching {
            withContext(Dispatchers.IO) {
                ArtifactDownloader.saveToDownloads(
                    context = ctx,
                    fileName = safeName,
                    bytes = bytes,
                    mimeType = mimeType,
                    conflictResolution = ArtifactDownloader.ConflictResolution.RENAME
                )
            }
        }
        onResult(result)
    }

    fun copyLocalFileToUri(
        sourceUri: Uri,
        destUri: Uri,
        onResult: (Result<Unit>) -> Unit
    ) {
        viewModelScope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    ArtifactDownloader.copyUriToUri(ctx, sourceUri, destUri)
                }
            }
            onResult(res)
        }
    }

    private fun attachSavedLocalToPreviewIfMatch(previewUri: String, saved: ArtifactDownloader.SaveDownloadResult) {
        if (previewUri.isBlank() || saved.localUri.isBlank()) return
        val cur = _artifactPreview.value ?: return
        if (cur.uri == previewUri) {
            _artifactPreview.value = cur.copy(
                savedLocalUri = saved.localUri,
                savedLocalPath = saved.displayPath,
                savedLocalFileName = saved.fileName
            )
        }
    }

    private suspend fun saveOrPromptFileConflict(
        fileName: String,
        stagedFile: File,
        mimeType: String,
        previewUri: String = "",
        onResult: (Result<ArtifactDownloader.SaveDownloadResult>) -> Unit
    ) {
        val safeName = ArtifactDownloader.sanitizeFileName(fileName)
        val conflict = withContext(Dispatchers.IO) {
            ArtifactDownloader.checkDownloadConflict(ctx, safeName)
        }
        if (conflict != null) {
            val suggested = withContext(Dispatchers.IO) {
                ArtifactDownloader.pickUniqueFileName(conflict) { candidate ->
                    ArtifactDownloader.checkDownloadConflict(ctx, candidate) != null
                }
            }
            _downloadConflict.value = DownloadConflictPrompt(
                fileName = conflict,
                suggestedRename = suggested,
                mimeType = mimeType,
                stagedFile = stagedFile,
                previewUri = previewUri,
                onResult = onResult
            )
            return
        }
        val result = runCatching {
            withContext(Dispatchers.IO) {
                try {
                    ArtifactDownloader.copyFileToDownloads(
                        context = ctx,
                        sourceFile = stagedFile,
                        fileName = safeName,
                        mimeType = mimeType,
                        conflictResolution = ArtifactDownloader.ConflictResolution.RENAME
                    )
                } finally {
                    stagedFile.delete()
                }
            }
        }
        result.onSuccess { attachSavedLocalToPreviewIfMatch(previewUri, it) }
        onResult(result)
    }

    fun resolveDownloadConflict(resolution: ArtifactDownloader.ConflictResolution?) {
        val prompt = _downloadConflict.value ?: return
        _downloadConflict.value = null
        if (resolution == null) {
            prompt.stagedFile?.delete()
            return
        }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val file = prompt.stagedFile
                    if (file != null) {
                        try {
                            ArtifactDownloader.copyFileToDownloads(
                                context = ctx,
                                sourceFile = file,
                                fileName = prompt.fileName,
                                mimeType = prompt.mimeType,
                                conflictResolution = resolution
                            )
                        } finally {
                            file.delete()
                        }
                    } else {
                        ArtifactDownloader.saveToDownloads(
                            context = ctx,
                            fileName = prompt.fileName,
                            bytes = prompt.bytes ?: ByteArray(0),
                            mimeType = prompt.mimeType,
                            conflictResolution = resolution
                        )
                    }
                }
            }
            result.onSuccess { attachSavedLocalToPreviewIfMatch(prompt.previewUri, it) }
            prompt.onResult(result)
        }
    }

    private suspend fun fetchHistoryPage(
        instanceUuid: String,
        cascadeId: String,
        startIndex: Int,
        endIndexExclusive: Int
    ): Pair<List<CascadeStepItem>, Boolean> {
        val summary = _trajectories.value.firstOrNull { it.cascadeId == cascadeId }
        val isCloud = DirectCloudClient.isCloudCascadeId(cascadeId) || (summary?.isCloud == true)
        val subId = activeSubscriberId
        if (!isCloud &&
            activeStreamHealthyForPaging &&
            activeStreamCascadeId == cascadeId &&
            subId.isNotBlank() &&
            !rpcClient.hostCapabilities.isMethodUnsupported(instanceUuid, "RequestAgentStatePageUpdate")
        ) {
            val expectedCount = (endIndexExclusive - startIndex).coerceAtLeast(1)
            val collected = LinkedHashMap<Int, CascadeStepItem>()
            var collectorJob: Job? = null
            var settleJob: Job? = null
            try {
                val matched = coroutineScope {
                    val done = CompletableDeferred<Unit>()
                    collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
                        streamStepBatches.collect { (batchCid, batchSteps) ->
                            if (batchCid != cascadeId) return@collect
                            var hitAny = false
                            for (step in batchSteps) {
                                if (step.index in startIndex until endIndexExclusive) {
                                    collected[step.index] = step
                                    hitAny = true
                                }
                            }
                            if (collected.size >= expectedCount) {
                                settleJob?.cancel()
                                done.complete(Unit)
                            } else if (hitAny && settleJob == null) {
                                settleJob = launch {
                                    delay(160L)
                                    done.complete(Unit)
                                }
                            }
                        }
                    }
                    rpcClient.requestAgentStatePageUpdate(
                        instanceUuid = instanceUuid,
                        conversationId = cascadeId,
                        subscriberId = subId,
                        startIndex = startIndex,
                        endIndexExclusive = endIndexExclusive
                    )
                    withTimeoutOrNull(3_500L) { done.await() }
                    settleJob?.cancel()
                    collectorJob?.cancel()
                    collected.entries.sortedBy { it.key }.map { it.value }
                }
                if (matched.isNotEmpty()) {
                    return matched to true
                }
                activeStreamHealthyForPaging = false
            } catch (c: CancellationException) {
                settleJob?.cancel()
                collectorJob?.cancel()
                throw c
            } catch (t: Throwable) {
                settleJob?.cancel()
                collectorJob?.cancel()
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    rpcClient.hostCapabilities.recordMethodUnsupported(instanceUuid, "RequestAgentStatePageUpdate")
                } else {
                    activeStreamHealthyForPaging = false
                }
            }
        }
        val fallback = rpcClient.fetchBoundedStepsPage(
            instanceUuid = instanceUuid,
            cascadeId = cascadeId,
            startIndex = startIndex,
            endIndexExclusive = endIndexExclusive
        )
        return fallback to false
    }

    /**
     * Ensures at least the user's latest prompt (StepKind.USER_INPUT) is included in the loaded steps
     * when opening or switching conversations whose tail window only contains tool/planner steps.
     */
    private fun scheduleEnsureLoadedBackToLastUserPrompt(instanceUuid: String, cascadeId: String) {
        val key = "$instanceUuid:$cascadeId"
        if (ensuredPromptCascadeKey == key) return
        if (_steps.value.any { it.kind == StepKind.USER_INPUT }) {
            ensuredPromptCascadeKey = key
            return
        }
        if (_earliestLoadedStepIndex.value <= 0 || promptEnsureJob?.isActive == true) return

        promptEnsureJob = viewModelScope.launch {
            try {
                var pages = 0
                val maxBackPages = 12
                while (
                    isActive &&
                    _activeInstanceUuid.value == instanceUuid &&
                    _activeCascadeId.value == cascadeId &&
                    _earliestLoadedStepIndex.value > 0 &&
                    _steps.value.none { it.kind == StepKind.USER_INPUT } &&
                    pages < maxBackPages
                ) {
                    while (_isLoadingOlderSteps.value && isActive) {
                        delay(120L)
                    }
                    val curEarliest = _earliestLoadedStepIndex.value
                    if (curEarliest <= 0 || _steps.value.any { it.kind == StepKind.USER_INPUT }) break
                    val pageSize = rpcClient.networkGuard.recommendedHistoryPageSize().coerceAtLeast(30)
                    val start = (curEarliest - pageSize).coerceAtLeast(0)
                    _isLoadingOlderSteps.value = true
                    val (older, alreadyMerged) = try {
                        fetchHistoryPage(
                            instanceUuid = instanceUuid,
                            cascadeId = cascadeId,
                            startIndex = start,
                            endIndexExclusive = curEarliest
                        )
                    } finally {
                        _isLoadingOlderSteps.value = false
                    }
                    if (_activeInstanceUuid.value != instanceUuid || _activeCascadeId.value != cascadeId) return@launch
                    if (older.isEmpty()) {
                        if (start == 0) _earliestLoadedStepIndex.value = 0
                        break
                    }
                    if (!alreadyMerged) {
                        mergeSteps(older)
                    }
                    pages++
                }
                ensuredPromptCascadeKey = key
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                ConnectionLogStore.warn("VM", "Auto-backfill to last user prompt stopped: ${e.message}")
            }
        }
    }

    // -------------------------------------------------------------------------
    // Live Streaming Core
    // -------------------------------------------------------------------------

    private fun startTrajectoryStream(
        instanceUuid: String,
        cascadeId: String,
        knownStepCount: Int = 0,
        lastUserPromptStepIndex: Int? = null
    ): Job {
        streamJob?.cancel()
        val job = viewModelScope.launch {
            var backoffMs = 900L
            var wokeColdTrajectory = false
            var sawFirstSnapshot = false

            while (isActive && _activeInstanceUuid.value == instanceUuid && _activeCascadeId.value == cascadeId) {
                val highestLoaded = _steps.value.maxOfOrNull { it.index } ?: -1
                val winSize = rpcClient.networkGuard.recommendedInitialWindow()
                val tailStart = when {
                    highestLoaded >= 20 -> (highestLoaded - 15).coerceAtLeast(0)
                    lastUserPromptStepIndex != null && knownStepCount > winSize &&
                        (knownStepCount - lastUserPromptStepIndex) in 1..150 ->
                        minOf(lastUserPromptStepIndex, (knownStepCount - winSize).coerceAtLeast(0))
                    else -> -winSize
                }
                activeSubscriberId = "agy-${UUID.randomUUID()}"

                try {
                    rpcClient.streamAgentStateUpdates(
                        instanceUuid = instanceUuid,
                        conversationId = cascadeId,
                        subscriberId = activeSubscriberId,
                        startIndex = tailStart,
                        endIndexExclusive = 0
                    ) { event ->
                        backoffMs = 900L
                        if (_activeInstanceUuid.value != instanceUuid || _activeCascadeId.value != cascadeId) {
                            return@streamAgentStateUpdates
                        }
                        if (!sawFirstSnapshot) {
                            sawFirstSnapshot = true
                            _isLoadingWorkspace.value = false
                            _workspaceError.value = null
                            firstChatSnapshotReady[instanceUuid]?.complete(Unit)
                            scheduleEnsureLoadedBackToLastUserPrompt(instanceUuid, cascadeId)
                        }
                        if (cascadeId == activeStreamCascadeId) {
                            activeStreamHealthyForPaging = true
                        }
                        if (event.trajectoryId.isNotBlank()) {
                            _activeTrajectoryId.value = event.trajectoryId
                        }
                        if (event.totalLength > 0) {
                            _totalServerSteps.value = maxOf(_totalServerSteps.value, event.totalLength)
                        }
                        if (event.status != CascadeRunStatus.UNSPECIFIED) {
                            handleRunStatusTransition(event.status)
                            _cascadeRunStatus.value = event.status
                        }
                        event.usageUpdate?.let { delta ->
                            _usageSnapshot.value = _usageSnapshot.value.mergeStreamUpdate(delta)
                        }
                        if (event.updatedSteps.isNotEmpty()) {
                            mergeSteps(event.updatedSteps)
                            streamStepBatches.tryEmit(cascadeId to event.updatedSteps)
                        } else {
                            val currentMax = _steps.value.maxOfOrNull { it.index } ?: -1
                            if (event.totalLength > 0 && event.totalLength - 1 > currentMax) {
                                val fetchStart = (currentMax + 1).coerceAtLeast(event.totalLength - winSize)
                                val delta = rpcClient.getCascadeTrajectoryStepsProto(
                                    instanceUuid = instanceUuid,
                                    cascadeId = cascadeId,
                                    trajectoryId = _activeTrajectoryId.value,
                                    stepOffset = fetchStart
                                )
                                mergeSteps(delta)
                            } else {
                                rebuildTimeline()
                            }
                        }
                        syncLiveServiceNotification()
                    }

                    activeStreamHealthyForPaging = false
                    if (!sawFirstSnapshot) {
                        val tailOffset = (knownStepCount - winSize).coerceAtLeast(0)
                        val fallback = runCatching {
                            rpcClient.getCascadeTrajectoryStepsProto(instanceUuid, cascadeId, "", tailOffset)
                        }.getOrDefault(emptyList())
                        if (_activeInstanceUuid.value == instanceUuid && _activeCascadeId.value == cascadeId) {
                            if (fallback.isNotEmpty()) mergeSteps(fallback)
                            sawFirstSnapshot = true
                            _isLoadingWorkspace.value = false
                            firstChatSnapshotReady[instanceUuid]?.complete(Unit)
                            scheduleEnsureLoadedBackToLastUserPrompt(instanceUuid, cascadeId)
                        }
                    }
                    delay(1_200L)
                } catch (c: CancellationException) {
                    activeStreamHealthyForPaging = false
                    throw c
                } catch (e: Exception) {
                    activeStreamHealthyForPaging = false
                    val msg = e.message.orEmpty()
                    val isNotFound = msg.contains("not found", ignoreCase = true) ||
                        msg.contains("404") ||
                        msg.contains("NOT_FOUND")
                    if (isNotFound && !wokeColdTrajectory) {
                        wokeColdTrajectory = true
                        runCatching { rpcClient.loadTrajectory(instanceUuid, cascadeId) }
                        continue
                    }
                    if (AntigravityRpcClient.isDisconnectError(e)) {
                        rpcClient.teardownMesh("stream disconnect: ${e.message}")
                        rpcClient.evictStaleConnections()
                    }

                    val tailOffset = (maxOf(knownStepCount, _totalServerSteps.value) - winSize).coerceAtLeast(0)
                    val recovered = runCatching {
                        rpcClient.getCascadeTrajectoryStepsProto(
                            instanceUuid = instanceUuid,
                            cascadeId = cascadeId,
                            trajectoryId = _activeTrajectoryId.value,
                            stepOffset = tailOffset
                        )
                    }.getOrNull()

                    if (_activeInstanceUuid.value != instanceUuid || _activeCascadeId.value != cascadeId) {
                        break
                    }

                    if (recovered != null && recovered.isNotEmpty()) {
                        mergeSteps(recovered)
                        sawFirstSnapshot = true
                        _isLoadingWorkspace.value = false
                        _workspaceError.value = null
                        firstChatSnapshotReady[instanceUuid]?.complete(Unit)
                    } else if (!sawFirstSnapshot) {
                        _isLoadingWorkspace.value = false
                        firstChatSnapshotReady[instanceUuid]?.complete(Unit)
                        _workspaceError.value = bi(
                            "加载会话失败: ${e.message ?: "连接中断"}",
                            "Failed to load conversation: ${e.message ?: "Connection lost"}"
                        )
                    }

                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(10_000L)
                }
            }
        }
        streamJob = job
        return job
    }

    private fun syncLiveServiceNotification() {
        if (!_appSettings.value.keepAliveServiceEnabled) return
        val host = _activeHost.value ?: return
        val cid = _activeCascadeId.value.orEmpty()
        val running = _cascadeRunStatus.value == CascadeRunStatus.RUNNING ||
            _cascadeRunStatus.value == CascadeRunStatus.BUSY
        val latestStep = _steps.value.lastOrNull()
        val stepNum = ((latestStep?.index ?: -1) + 1).coerceAtLeast(0)
        val total = maxOf(_totalServerSteps.value, stepNum)
        val en = AppI18n.isEnglish
        val sub = when {
            running && latestStep != null -> if (en) "Step #$stepNum · ${latestStep.title.ifBlank { "Running" }}" else "步骤 #$stepNum · ${latestStep.title.ifBlank { "执行中" }}"
            running -> if (en) "Agent running..." else "Agent 正在执行中..."
            else -> if (en) "Idle · $total steps synced" else "空闲待命 · 已同步 $total 步"
        }
        AgyKeepAliveService.startOrUpdate(
            context = ctx,
            title = "PocketAntigravity · ${host.name}",
            subtitle = sub,
            progress = stepNum,
            progressMax = if (running) 0 else total,
            isRunningTask = running,
            cascadeId = cid
        )
    }

    private fun handleRunStatusTransition(newStatus: CascadeRunStatus) {
        if (previousRunStatus == CascadeRunStatus.RUNNING && newStatus == CascadeRunStatus.IDLE) {
            if (_appSettings.value.replyAlertsEnabled) {
                val en = AppI18n.isEnglish
                val hostTitle = _activeHost.value?.name ?: "Antigravity"
                AgyKeepAliveService.postAgentAlert(
                    ctx,
                    title = if (en) "$hostTitle Replied" else "$hostTitle 已回复",
                    message = if (en) "Agent turn completed. Tap to view response." else "任务回合已执行完成，点击查看结果",
                    cascadeId = _activeCascadeId.value.orEmpty()
                )
            }
            syncLiveServiceNotification()
        }
        previousRunStatus = newStatus

        if (newStatus == CascadeRunStatus.IDLE) {
            val cid = _activeCascadeId.value
            if (!cid.isNullOrBlank()) {
                val hasQueued = _outboxMessages.value.any {
                    it.cascadeId == cid && it.deliveryState == OutboxDeliveryState.QUEUED_WAIT_IDLE
                }
                if (hasQueued) {
                    viewModelScope.launch {
                        val (updatedList, nextItem) = outboxStore.takeNextQueuedForIdle(cid)
                        _outboxMessages.value = updatedList
                        if (nextItem != null) {
                            ConnectionLogStore.info("VM", "Auto-dispatching queued prompt after IDLE (id=${nextItem.id.take(6)})")
                            dispatchOutboxEntry(nextItem.copy(instanceUuid = resolveInstanceUuid(nextItem.instanceUuid)))
                        }
                    }
                }
            }
        }
    }

    private fun mergeSteps(incoming: List<CascadeStepItem>) {
        if (incoming.isEmpty()) return
        val cid = _activeCascadeId.value.orEmpty()
        val uuid = _activeInstanceUuid.value.orEmpty()
        val map = LinkedHashMap<Int, CascadeStepItem>()
        for (existing in _steps.value) {
            map[existing.index] = existing
        }
        for (step in incoming) {
            val prev = map[step.index]
            map[step.index] = if (step.createdAtMs <= 0L && prev != null && prev.createdAtMs > 0L) {
                step.copy(createdAtMs = prev.createdAtMs)
            } else {
                step
            }
            val pi = step.pendingInteraction
            if (step.status == StepStatus.WAITING && pi != null) {
                AgyActionBridge.latestPending = AgyActionBridge.PendingContext(uuid, cid, pi)
                if ((step.index != lastAlertedWaitingStep || cid != lastAlertedCascadeId) &&
                    _appSettings.value.approvalAlertsEnabled
                ) {
                    lastAlertedWaitingStep = step.index
                    lastAlertedCascadeId = cid
                    val risk = ApprovalRiskClassifier.classifyInteraction(pi)
                    val isHigh = risk.level == ApprovalRiskLevel.HIGH
                    val en = AppI18n.isEnglish
                    val riskPrefix = if (isHigh) (if (en) "[High-Risk] " else "[高危命令] ") else ""
                    val preview = when (pi) {
                        is PendingInteraction.RunCommand -> pi.proposedCommandLine.ifBlank { step.commandLine }
                        is PendingInteraction.FilePermission -> pi.absolutePathUri.removePrefix("file:///")
                        is PendingInteraction.Permission -> pi.actionDescription
                        is PendingInteraction.AskQuestion -> pi.questions.firstOrNull()?.question ?: (if (en) "Agent Question" else "智能体提问")
                        is PendingInteraction.Approval -> pi.description
                    }
                    AgyKeepAliveService.postApprovalAlert(
                        context = ctx,
                        title = "${riskPrefix}${if (en) "Antigravity Needs Approval" else "Antigravity 需要你的确认"}",
                        message = preview.ifBlank { step.title.ifBlank { if (en) "Step #${step.index + 1} waiting" else "Step #${step.index + 1} 等待批准" } },
                        cascadeId = cid,
                        stepIndex = step.index,
                        isHighRisk = isHigh
                    )
                }
            }
        }
        val sorted = map.entries.sortedBy { it.key }.map { it.value }
        _steps.value = sorted
        _earliestLoadedStepIndex.value = sorted.firstOrNull()?.index ?: 0

        if (cid.isNotBlank()) {
            val (reconciled, _) = outboxStore.reconcileWithServerSteps(cid, sorted)
            _outboxMessages.value = reconciled
            val curUuid = _activeInstanceUuid.value
            if (!curUuid.isNullOrBlank() &&
                _earliestLoadedStepIndex.value > 0 &&
                sorted.none { it.kind == StepKind.USER_INPUT } &&
                ensuredPromptCascadeKey != "$curUuid:$cid"
            ) {
                scheduleEnsureLoadedBackToLastUserPrompt(curUuid, cid)
            }
        }
        refreshArtifactsFromCurrentSteps(sorted)
        rebuildTimeline(sorted)
    }

    private fun rememberSentMedia(entry: OutboxMessage) {
        val mediaItems = entry.attachments
            .filter { it.inlineText == null && it.base64Data.isNotBlank() }
            .map { att ->
                UserMediaAttachment(
                    mimeType = att.mimeType.ifBlank { "image/jpeg" },
                    displayName = att.fileName,
                    description = att.fileName,
                    inlineBase64 = att.base64Data
                )
            }
        if (mediaItems.isEmpty()) return
        if (sentMediaByClientMsgId.size > 80) sentMediaByClientMsgId.clear()
        if (sentMediaByPromptKey.size > 80) sentMediaByPromptKey.clear()
        if (entry.clientMessageId.isNotBlank()) {
            sentMediaByClientMsgId[entry.clientMessageId] = mediaItems
        }
        val cleanPrompt = entry.promptText.trim()
        if (cleanPrompt.isNotBlank()) {
            sentMediaByPromptKey["${entry.cascadeId}|$cleanPrompt"] = mediaItems
        }
    }

    private fun enrichUserMediaSteps(
        sortedSteps: List<CascadeStepItem>
    ): Pair<List<CascadeStepItem>, List<String>> {
        val cid = _activeCascadeId.value.orEmpty()
        val pendingRemoteUris = LinkedHashSet<String>()
        val enriched = sortedSteps.map { step ->
            if (step.kind != StepKind.USER_INPUT) return@map step
            val cachedSent = step.clientMessageId.takeIf { it.isNotBlank() }
                ?.let { sentMediaByClientMsgId[it] }
                ?: sentMediaByPromptKey["$cid|${step.userText.trim()}"]
            var mergedMedia = when {
                step.userMedia.isEmpty() && cachedSent != null -> cachedSent
                step.userMedia.isNotEmpty() && cachedSent != null -> step.userMedia.mapIndexed { idx, srv ->
                    val sent = cachedSent.getOrNull(idx)
                    if (sent != null && srv.inlineBase64.isBlank()) {
                        srv.copy(
                            inlineBase64 = sent.inlineBase64,
                            displayName = srv.displayName.ifBlank { sent.displayName }
                        )
                    } else srv
                }
                else -> step.userMedia
            }
            if (mergedMedia.isNotEmpty()) {
                mergedMedia = mergedMedia.map { m ->
                    val rUri = m.remoteUri
                    if (m.previewBase64.isBlank() && rUri.isNotBlank() && m.isImage) {
                        val thumb = hydratedThumbByUri[rUri]
                        if (!thumb.isNullOrBlank()) {
                            m.copy(thumbnailBase64 = thumb)
                        } else {
                            if (!failedMediaUris.contains(rUri) && !hydratingMediaUris.contains(rUri)) {
                                pendingRemoteUris.add(rUri)
                            }
                            m
                        }
                    } else m
                }
            }
            if (mergedMedia == step.userMedia) step else step.copy(userMedia = mergedMedia)
        }
        return enriched to pendingRemoteUris.toList()
    }

    private fun scheduleMediaThumbnailHydration(uris: List<String>) {
        if (uris.isEmpty()) return
        val uuid = _activeInstanceUuid.value?.takeIf { it.isNotBlank() } ?: return
        val cid = _activeCascadeId.value.orEmpty()
        val ws = _workspaces.value.firstOrNull().orEmpty()
        val queued = uris.filter { hydratingMediaUris.add(it) }
        if (queued.isEmpty()) return

        mediaHydrationJob = viewModelScope.launch {
            var updatedAny = false
            withContext(Dispatchers.IO) {
                for (uri in queued) {
                    try {
                        val payload = rpcClient.readRemoteFile(
                            instanceUuid = uuid,
                            cascadeId = cid,
                            rawPathOrUri = uri,
                            workspaceUri = ws
                        )
                        if (payload.rawBytes.isNotEmpty()) {
                            if (hydratedBytesByUri.size > 40) hydratedBytesByUri.clear()
                            if (payload.rawBytes.size <= 8 * 1024 * 1024) {
                                hydratedBytesByUri[uri] = payload.rawBytes
                            }
                            val thumbB64 = encodeThumbnailBase64(payload.rawBytes, maxDimPx = 360)
                            if (thumbB64.isNotBlank()) {
                                if (hydratedThumbByUri.size > 80) hydratedThumbByUri.clear()
                                hydratedThumbByUri[uri] = thumbB64
                                updatedAny = true
                            } else {
                                failedMediaUris.add(uri)
                            }
                        } else {
                            failedMediaUris.add(uri)
                        }
                    } catch (c: CancellationException) {
                        hydratingMediaUris.remove(uri)
                        throw c
                    } catch (_: Throwable) {
                        failedMediaUris.add(uri)
                    } finally {
                        hydratingMediaUris.remove(uri)
                    }
                }
            }
            if (updatedAny && _activeCascadeId.value == cid) {
                rebuildTimeline()
            }
        }
    }

    private fun encodeThumbnailBase64(raw: ByteArray, maxDimPx: Int): String {
        if (raw.isEmpty()) return ""
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return ""
        var sample = 1
        while (w / sample > maxDimPx * 2 || h / sample > maxDimPx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return ""
        val scale = minOf(maxDimPx.toFloat() / decoded.width, maxDimPx.toFloat() / decoded.height, 1f)
        val target = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            decoded
        }
        return try {
            val out = ByteArrayOutputStream()
            target.compress(Bitmap.CompressFormat.JPEG, 78, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            if (target !== decoded) target.recycle()
            decoded.recycle()
        }
    }

    private fun isImageMagicBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return true
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return true
        if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38) return true
        if (b0 == 0x42 && b1 == 0x4D) return true
        if (bytes.size >= 12 &&
            b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 &&
            (bytes[8].toInt() and 0xFF) == 0x57 && (bytes[9].toInt() and 0xFF) == 0x45 &&
            (bytes[10].toInt() and 0xFF) == 0x42 && (bytes[11].toInt() and 0xFF) == 0x50
        ) return true
        return false
    }

    private fun rebuildTimeline(sortedSteps: List<CascadeStepItem> = _steps.value) {
        val running = _cascadeRunStatus.value == CascadeRunStatus.RUNNING ||
            _cascadeRunStatus.value == CascadeRunStatus.BUSY
        val (enrichedSteps, pendingMediaUris) = enrichUserMediaSteps(sortedSteps)
        _timelineItems.value = TimelineProjector.buildDisplayItems(enrichedSteps, isCascadeRunning = running)
        if (pendingMediaUris.isNotEmpty()) {
            scheduleMediaThumbnailHydration(pendingMediaUris)
        }
    }

    override fun onCleared() {
        super.onCleared()
        AgyActionBridge.clearHandlers()
        metadataJob?.cancel()
        selectJob?.cancel()
        streamJob?.cancel()
        jetboxStreamJob?.cancel()
        loadOlderJob?.cancel()
        promptEnsureJob?.cancel()
        artifactsJob?.cancel()
        previewJob?.cancel()
        mediaHydrationJob?.cancel()
        usageJob?.cancel()
        fileSearchJob?.cancel()
        outboxDrainJob?.cancel()
        rpcClient.disconnectMesh()
    }

    companion object {
        private const val MAX_ATTACHMENTS_PER_MESSAGE = 10
        private const val MAX_RAW_IMAGE_BYTES = 12 * 1024 * 1024
        private const val MAX_TARGET_IMAGE_BYTES = 1_200_000
        private const val MAX_IMAGE_DIM_PX = 1600
        private const val MAX_BINARY_FILE_BYTES = 4 * 1024 * 1024
        private const val MAX_INLINE_TEXT_BYTES = 64 * 1024
        private val TEXT_FILE_EXTENSIONS = setOf(
            "txt", "log", "md", "markdown", "json", "yaml", "yml", "xml",
            "kt", "kts", "java", "py", "ts", "tsx", "js", "jsx", "c", "cpp", "h", "hpp",
            "rs", "go", "rb", "php", "cs", "swift", "sh", "bash", "ps1", "bat",
            "gradle", "properties", "toml", "ini", "cfg", "conf", "sql", "csv", "html", "css", "proto"
        )

        fun defaultSlashPresets(en: Boolean = AppI18n.isEnglish): List<SlashCommandItem> = if (en) {
            listOf(
                SlashCommandItem("/plan", "Create execution plan", "Align implementation steps before making edits", false, "Built-in"),
                SlashCommandItem("/compact", "Compact context window", "Summarize long history to free context space", false, "Built-in"),
                SlashCommandItem("/review", "Review current changes", "Check for potential bugs and edge cases", false, "Built-in"),
                SlashCommandItem("/browser", "Browser-assisted check", "Inspect directly in the live browser page", false, "Built-in")
            )
        } else {
            listOf(
                SlashCommandItem("/plan", "制定执行计划", "先对齐实现步骤再动手改动", false, "Built-in"),
                SlashCommandItem("/compact", "压缩会话上下文", "总结长历史释出上下文窗口", false, "Built-in"),
                SlashCommandItem("/review", "审查当前变更", "检查潜在 Bug 与边界条件", false, "Built-in"),
                SlashCommandItem("/browser", "浏览器辅助排查", "在真实页面中联动检查", false, "Built-in")
            )
        }
    }
}
