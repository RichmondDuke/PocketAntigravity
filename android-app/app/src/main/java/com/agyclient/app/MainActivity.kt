package com.agyclient.app

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.agyclient.app.data.RemoteHostRepository
import com.agyclient.app.diag.ArtifactDownloader
import com.agyclient.app.i18n.AppI18n
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.ui.MainViewModel
import com.agyclient.app.ui.components.ConnectionLogDialog
import com.agyclient.app.ui.screens.ArtifactBrowserSheet
import com.agyclient.app.ui.screens.ArtifactPreviewDialog
import com.agyclient.app.ui.screens.HomeScreen
import com.agyclient.app.ui.screens.QrScannerScreen
import com.agyclient.app.ui.screens.SettingsScreen
import com.agyclient.app.ui.screens.TurnDiffScreen
import com.agyclient.app.ui.screens.WorkspaceScreen
import com.agyclient.app.ui.theme.AgyBodyText
import com.agyclient.app.ui.theme.AgyClientTheme
import com.agyclient.app.ui.theme.AgyCyan
import com.agyclient.app.ui.theme.AgyMuted
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgySurfaceObsidian
import com.agyclient.app.ui.theme.AgyText

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var hasPausedOnce: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReporter.install(this)

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) {
                hasPausedOnce = true
                viewModel.onAppBackgroundPause()
            }

            override fun onResume(owner: LifecycleOwner) {
                if (hasPausedOnce) {
                    viewModel.onAppForegroundResume()
                }
            }
        })

        handleIncomingIntent(intent)

        setContent {
            val appSettings by viewModel.appSettings.collectAsState()
            val appStrings by AppI18n.stringsFlow.collectAsState()
            CompositionLocalProvider(LocalAppStrings provides appStrings) {
                AgyClientTheme {
                var lastCrashReport by remember { mutableStateOf(CrashReporter.readLastCrash(this@MainActivity)) }
                val authSession by viewModel.authSession.collectAsState()
                val savedAccounts by viewModel.savedAccounts.collectAsState()
                val deviceAccounts by viewModel.deviceAccounts.collectAsState()
                val isAuthenticating by viewModel.isAuthenticating.collectAsState()
                val authMessage by viewModel.authMessage.collectAsState()
                val remoteInstances by viewModel.remoteInstances.collectAsState()
                val isRefreshingInstances by viewModel.isRefreshingInstances.collectAsState()
                val instancesError by viewModel.instancesError.collectAsState()
                val pendingApprovals by viewModel.pendingApprovals.collectAsState()
                val isBatchApproving by viewModel.isBatchApproving.collectAsState()
                val batchApproveStatus by viewModel.batchApproveStatus.collectAsState()
                val hosts by viewModel.hosts.collectAsState()
                val snippets by viewModel.snippets.collectAsState()

                val activeHost by viewModel.activeHost.collectAsState()
                val transportKind by viewModel.transportKind.collectAsState()
                val meshStatusMessage by viewModel.meshStatusMessage.collectAsState()
                val isLoadingWorkspace by viewModel.isLoadingWorkspace.collectAsState()
                val workspaceError by viewModel.workspaceError.collectAsState()
                val cascadeRunStatus by viewModel.cascadeRunStatus.collectAsState()
                val trajectories by viewModel.trajectories.collectAsState()
                val activeCascadeId by viewModel.activeCascadeId.collectAsState()
                val timelineItems by viewModel.timelineItems.collectAsState()
                val earliestLoadedStepIndex by viewModel.earliestLoadedStepIndex.collectAsState()
                val totalServerSteps by viewModel.totalServerSteps.collectAsState()
                val isLoadingOlderSteps by viewModel.isLoadingOlderSteps.collectAsState()
                val models by viewModel.models.collectAsState()
                val selectedModelEnum by viewModel.selectedModelEnum.collectAsState()
                val workspaces by viewModel.workspaces.collectAsState()
                val projects by viewModel.projects.collectAsState()
                val isRefreshingConversations by viewModel.isRefreshingConversations.collectAsState()
                val isSending by viewModel.isSending.collectAsState()
                val composerDraft by viewModel.composerDraft.collectAsState()
                val sendDispatchMode by viewModel.sendDispatchMode.collectAsState()
                val outboxMessages by viewModel.outboxMessages.collectAsState()
                val pendingAttachments by viewModel.pendingAttachments.collectAsState()
                val isAttachingFiles by viewModel.isAttachingFiles.collectAsState()
                val orchestratorOptions by viewModel.orchestratorOptions.collectAsState()
                val workspaceFiles by viewModel.workspaceFiles.collectAsState()
                val isSearchingFiles by viewModel.isSearchingFiles.collectAsState()
                val slashCommands by viewModel.slashCommands.collectAsState()

                val turnDiffs by viewModel.turnDiffs.collectAsState()
                val isLoadingDiffs by viewModel.isLoadingDiffs.collectAsState()
                val diffStatusMessage by viewModel.diffStatusMessage.collectAsState()
                val isGitBusy by viewModel.isGitBusy.collectAsState()
                val connectionLogs by viewModel.connectionLogs.collectAsState()
                val isProbingTerminal by viewModel.isProbingTerminal.collectAsState()
                val artifacts by viewModel.artifacts.collectAsState()
                val isLoadingArtifacts by viewModel.isLoadingArtifacts.collectAsState()
                val artifactStatusMessage by viewModel.artifactStatusMessage.collectAsState()
                val artifactPreview by viewModel.artifactPreview.collectAsState()
                val downloadConflict by viewModel.downloadConflict.collectAsState()
                val activeDownload by viewModel.activeDownload.collectAsState()
                val usageSnapshot by viewModel.usageSnapshot.collectAsState()
                val isRefreshingUsage by viewModel.isRefreshingUsage.collectAsState()

                var showQrScanner by remember { mutableStateOf(false) }
                var showSettingsScreen by remember { mutableStateOf(false) }
                var showDiffScreen by remember { mutableStateOf(false) }
                var showArtifactsSheet by remember { mutableStateOf(false) }
                var showConnectionLogs by remember { mutableStateOf(false) }
                var pendingExportLogText by remember { mutableStateOf<String?>(null) }
                var pendingSaveBytes by remember { mutableStateOf<ByteArray?>(null) }
                var pendingSaveLocalUri by remember { mutableStateOf<android.net.Uri?>(null) }
                var batteryIgnored by remember { mutableStateOf(isIgnoringBatteryOptimizations()) }
                var pendingConsentAccount by remember { mutableStateOf<Account?>(null) }

                val saveArtifactAsLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("*/*")
                ) { uri ->
                    val bytes = pendingSaveBytes
                    val srcLocalUri = pendingSaveLocalUri
                    pendingSaveBytes = null
                    pendingSaveLocalUri = null
                    if (uri != null && srcLocalUri != null) {
                        viewModel.copyLocalFileToUri(srcLocalUri, uri) { res ->
                            res.onSuccess {
                                Toast.makeText(
                                    this@MainActivity,
                                    if (appStrings.isEn) "Artifact saved to selected location" else "产物已保存到所选位置",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    this@MainActivity,
                                    "${if (appStrings.isEn) "Save failed" else "保存失败"}: ${err.message}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    } else if (uri != null && bytes != null) {
                        runCatching {
                            contentResolver.openOutputStream(uri)?.use { os ->
                                os.write(bytes)
                                os.flush()
                            }
                        }.onSuccess {
                            Toast.makeText(
                                this@MainActivity,
                                if (appStrings.isEn) "Artifact saved to selected location" else "产物已保存到所选位置",
                                Toast.LENGTH_SHORT
                            ).show()
                        }.onFailure { err ->
                            Toast.makeText(
                                this@MainActivity,
                                "${if (appStrings.isEn) "Save failed" else "保存失败"}: ${err.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }

                val exportLogLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("text/plain")
                ) { uri ->
                    val payload = pendingExportLogText
                    pendingExportLogText = null
                    if (uri != null && !payload.isNullOrBlank()) {
                        runCatching {
                            contentResolver.openOutputStream(uri)?.use { os ->
                                os.write(payload.toByteArray(Charsets.UTF_8))
                                os.flush()
                            }
                        }.onSuccess {
                            Toast.makeText(
                                this@MainActivity,
                                if (appStrings.isEn) "Diagnostics log saved to file" else "诊断日志已保存到文件",
                                Toast.LENGTH_SHORT
                            ).show()
                        }.onFailure { err ->
                            Toast.makeText(
                                this@MainActivity,
                                "${if (appStrings.isEn) "Save failed" else "保存失败"}: ${err.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }

                val accountPickerLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK) {
                        val name = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
                        val type = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE) ?: "com.google"
                        if (!name.isNullOrBlank()) {
                            viewModel.signInWithPickedAccount(this@MainActivity, Account(name, type))
                        }
                    }
                }

                val gmsConsentLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    val acc = pendingConsentAccount
                    pendingConsentAccount = null
                    if (result.resultCode == Activity.RESULT_OK && acc != null) {
                        viewModel.signInWithPickedAccount(this@MainActivity, acc)
                    } else if (acc != null) {
                        viewModel.signInWithCustomTabs(this@MainActivity, acc.name)
                    }
                }

                val permissionsLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    viewModel.refreshDeviceAccounts()
                }

                LaunchedEffect(Unit) {
                    val perms = buildList {
                        add(Manifest.permission.GET_ACCOUNTS)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }.filter {
                        ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED
                    }
                    if (perms.isNotEmpty()) {
                        runCatching { permissionsLauncher.launch(perms.toTypedArray()) }
                    }
                    if (authSession.hasUsableCredential()) {
                        viewModel.refreshInstances()
                    }
                }

                LaunchedEffect(Unit) {
                    viewModel.authEvents.collect { ev ->
                        when (ev) {
                            is MainViewModel.AuthUiEvent.LaunchAccountPicker -> {
                                try {
                                    accountPickerLauncher.launch(ev.intent)
                                } catch (_: Exception) {
                                    viewModel.signInWithCustomTabs(this@MainActivity)
                                }
                            }
                            is MainViewModel.AuthUiEvent.LaunchGmsConsent -> {
                                pendingConsentAccount = ev.account
                                try {
                                    gmsConsentLauncher.launch(ev.intent)
                                } catch (_: Exception) {
                                    pendingConsentAccount = null
                                    viewModel.signInWithCustomTabs(this@MainActivity, ev.account.name)
                                }
                            }
                            is MainViewModel.AuthUiEvent.LaunchCustomTabsOAuth -> {
                                viewModel.signInWithCustomTabs(this@MainActivity, ev.loginHint)
                            }
                        }
                    }
                }

                val cameraPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) showQrScanner = true
                    else Toast.makeText(this@MainActivity, appStrings.qrNeedCameraPerm, Toast.LENGTH_SHORT).show()
                }

                val pickFilesLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenMultipleDocuments()
                ) { uris ->
                    if (uris.isNotEmpty()) {
                        viewModel.attachLocalUris(uris)
                    }
                }

                val pickImagesLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.PickMultipleVisualMedia(maxItems = 8)
                ) { uris ->
                    if (uris.isNotEmpty()) {
                        viewModel.attachLocalUris(uris)
                    }
                }

                when {
                    showQrScanner -> {
                        BackHandler { showQrScanner = false }
                        QrScannerScreen(
                            onBack = { showQrScanner = false },
                            onQrScanned = { scanned ->
                                showQrScanner = false
                                val (host, err) = viewModel.pairAndSaveUrl(scanned)
                                if (host != null) {
                                    viewModel.openWorkspace(host)
                                } else if (!err.isNullOrBlank()) {
                                    Toast.makeText(this@MainActivity, err, Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    }

                    activeHost != null && showDiffScreen -> {
                        BackHandler { showDiffScreen = false }
                        TurnDiffScreen(
                            diffs = turnDiffs,
                            isLoading = isLoadingDiffs,
                            isGitBusy = isGitBusy,
                            statusMessage = diffStatusMessage,
                            onBack = { showDiffScreen = false },
                            onRefresh = { viewModel.loadTurnDiffs() },
                            onToggleStage = { path, staged -> viewModel.gitStage(path, staged) },
                            onDiscardFile = { path -> viewModel.gitDiscard(path) },
                            onCommitAndPush = { msg, inc, amend, push ->
                                viewModel.gitCommitAndOptionallyPush(msg, inc, amend, push)
                            }
                        )
                    }

                    activeHost != null -> {
                        val currentHost = activeHost
                        if (currentHost != null) {
                            BackHandler { viewModel.closeWorkspace(stopService = false) }
                            WorkspaceScreen(
                                host = currentHost,
                            transportKind = transportKind,
                            meshStatusMessage = meshStatusMessage,
                            isLoadingWorkspace = isLoadingWorkspace,
                            workspaceError = workspaceError,
                            cascadeRunStatus = cascadeRunStatus,
                            trajectories = trajectories,
                            activeCascadeId = activeCascadeId,
                            timelineItems = timelineItems,
                            earliestLoadedStepIndex = earliestLoadedStepIndex,
                            totalServerSteps = totalServerSteps,
                            isLoadingOlderSteps = isLoadingOlderSteps,
                            models = models,
                            selectedModelEnum = selectedModelEnum,
                            workspaces = workspaces,
                            projects = projects,
                            isRefreshingConversations = isRefreshingConversations,
                            snippets = snippets,
                            isSending = isSending,
                            composerDraft = composerDraft,
                                sendDispatchMode = sendDispatchMode,
                                outboxMessages = outboxMessages,
                                pendingAttachments = pendingAttachments,
                                isAttachingFiles = isAttachingFiles,
                                orchestratorOptions = orchestratorOptions,
                                defaultCollapseProcess = appSettings.defaultCollapseProcess,
                                savedAccounts = savedAccounts,
                            activeAuthSession = authSession,
                            workspaceFiles = workspaceFiles,
                            isSearchingFiles = isSearchingFiles,
                            slashCommands = slashCommands,
                            onBack = { viewModel.closeWorkspace(stopService = false) },
                            onReconnect = { viewModel.reconnectActiveWorkspace() },
                            onSwitchAccount = { acc -> viewModel.switchAccount(acc) },
                            onOpenDiffScreen = {
                                viewModel.loadTurnDiffs()
                                showDiffScreen = true
                            },
                            artifactCount = artifacts.size,
                            onOpenArtifacts = {
                                showArtifactsSheet = true
                                viewModel.loadArtifacts()
                            },
                            onOpenLocalFile = { path -> viewModel.openLocalFilePreview(path) },
                            onOpenUserMedia = { media -> viewModel.openUserMediaPreview(media) },
                            usageSnapshot = usageSnapshot,
                            isRefreshingUsage = isRefreshingUsage,
                            onRefreshUsage = { viewModel.refreshUsageStats() },
                            onRefreshConversations = { viewModel.refreshConversations() },
                            onSelectConversation = { cid -> viewModel.selectConversation(cid) },
                            onPinConversation = { cid, p -> viewModel.pinConversation(cid, p) },
                            onArchiveConversation = { cid, a -> viewModel.archiveConversation(cid, a) },
                            onRenameConversation = { cid, t -> viewModel.renameConversation(cid, t) },
                            onDeleteConversation = { cid -> viewModel.deleteConversation(cid) },
                            onRevertToStep = { idx -> viewModel.revertToStep(idx) },
                            onForkFromStep = { idx -> viewModel.forkFromStep(idx) },
                            onLoadOlderSteps = { viewModel.loadOlderSteps() },
                            onNewConversation = { ws -> viewModel.createNewConversation(ws) },
                            onSelectModel = { m -> viewModel.selectModel(m) },
                            onDraftChange = { t -> viewModel.updateDraftText(t) },
                            onToggleSendDispatchMode = { viewModel.toggleSendDispatchMode() },
                            onSendPrompt = { txt -> viewModel.sendMessage(txt) },
                            onPromoteQueuedToSteer = { id -> viewModel.sendQueuedMessageNow(id) },
                            onMoveOutboxToQueue = { id -> viewModel.moveOutboxToQueue(id) },
                            onRetryOutbox = { id -> viewModel.retryOutboxMessage(id) },
                            onDiscardOutbox = { id -> viewModel.discardOutboxMessage(id) },
                            onStopRun = { viewModel.cancelCurrentRun() },
                            onSearchFiles = { q -> viewModel.searchWorkspaceFiles(q) },
                            onRefreshSlashCommands = { viewModel.loadSlashCommands() },
                            onRespondInteraction = { pi, approve, scope, cmd, optId, optIds, custom ->
                                viewModel.respondToInteraction(pi, approve, scope, cmd, optId, optIds, custom)
                            },
                                onAddSnippet = { s -> viewModel.addSnippet(s) },
                                onRemoveSnippet = { s -> viewModel.removeSnippet(s) },
                                onPickImages = {
                                    runCatching {
                                        pickImagesLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }.onFailure {
                                        runCatching { pickFilesLauncher.launch(arrayOf("image/*")) }.onFailure { err ->
                                            Toast.makeText(
                                                this@MainActivity,
                                                "${if (appStrings.isEn) "Cannot open photo picker" else "无法打开图片选择器"}: ${err.message}",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                },
                                onPickFiles = {
                                    runCatching {
                                        pickFilesLauncher.launch(arrayOf("*/*"))
                                    }.onFailure { err ->
                                        Toast.makeText(
                                            this@MainActivity,
                                            "${if (appStrings.isEn) "Cannot open file picker" else "无法打开文件选择器"}: ${err.message}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                onRemoveAttachment = { id -> viewModel.removePendingAttachment(id) },
                                onUpdateOrchestratorOptions = { opts -> viewModel.updateOrchestratorOptions(opts) },
                                onOpenLogs = { showConnectionLogs = true }
                            )
                        }
                    }

                    showSettingsScreen -> {
                        BackHandler { showSettingsScreen = false }
                        SettingsScreen(
                            settings = appSettings,
                            sendDispatchMode = sendDispatchMode,
                            orchestratorOptions = orchestratorOptions,
                            snippets = snippets,
                            isBatteryIgnored = batteryIgnored,
                            onBack = { showSettingsScreen = false },
                            onUpdateSettings = { next -> viewModel.updateAppSettings(next) },
                            onSetSendDispatchMode = { mode -> viewModel.setSendDispatchMode(mode) },
                            onUpdateOrchestratorOptions = { opts -> viewModel.updateOrchestratorOptions(opts) },
                            onAddSnippet = { sn -> viewModel.addSnippet(sn) },
                            onRemoveSnippet = { sn -> viewModel.removeSnippet(sn) },
                            onClearAllDrafts = { viewModel.clearAllDrafts() },
                            onRequestBatteryExemption = {
                                requestIgnoreBatteryOptimizations()
                                batteryIgnored = isIgnoringBatteryOptimizations()
                            },
                            onOpenLogs = { showConnectionLogs = true },
                            onResetDefaults = { viewModel.resetAllSettings() },
                            onShowFeedback = { msg ->
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                            }
                        )
                    }

                    else -> {
                        HomeScreen(
                            authSession = authSession,
                            savedAccounts = savedAccounts,
                            deviceAccounts = deviceAccounts,
                            isAuthenticating = isAuthenticating,
                            authMessage = authMessage,
                            remoteInstances = remoteInstances,
                            isRefreshingInstances = isRefreshingInstances,
                            instancesError = instancesError,
                            pendingApprovals = pendingApprovals,
                            isBatchApproving = isBatchApproving,
                            batchApproveStatus = batchApproveStatus,
                            hosts = hosts,
                            isBatteryIgnored = batteryIgnored,
                            lastCrashReport = lastCrashReport,
                            onDismissCrashReport = {
                                CrashReporter.clearLastCrash(this@MainActivity)
                                lastCrashReport = null
                            },
                            onOpenLogs = { showConnectionLogs = true },
                            onOpenSettings = {
                                batteryIgnored = isIgnoringBatteryOptimizations()
                                showSettingsScreen = true
                            },
                            onPickDeviceAccountSignIn = { viewModel.requestDeviceGoogleAccountSignIn() },
                            onSignInWithAccount = { acc -> viewModel.signInWithPickedAccount(this@MainActivity, acc) },
                            onSwitchAccount = { acc -> viewModel.switchAccount(acc) },
                            onRemoveSavedAccount = { acc -> viewModel.removeSavedAccount(acc) },
                            onSignInWithBrowserOAuth = { viewModel.signInWithCustomTabs(this@MainActivity) },
                            onImportCredential = { raw -> viewModel.importManualCredential(raw) },
                            onSignOut = { viewModel.signOut() },
                            onRefreshInstances = { viewModel.refreshInstances() },
                            onBatchApprove = { sel -> viewModel.approveBatchOnHome(sel) },
                            onOpenPendingConversation = { item -> viewModel.openWaitingConversationOnHome(item) },
                            onConnectInstance = { inst -> viewModel.connectToInstance(inst) },
                            onPairAndConnectUrl = { url, name ->
                                val (host, err) = viewModel.pairAndSaveUrl(url, name)
                                if (host != null) viewModel.openWorkspace(host)
                                err
                            },
                            onConnectHost = { host -> viewModel.openWorkspace(host) },
                            onRemoveHost = { id -> viewModel.removeHost(id) },
                            onOpenQrScanner = {
                                if (ContextCompat.checkSelfPermission(
                                        this@MainActivity,
                                        Manifest.permission.CAMERA
                                    ) == PackageManager.PERMISSION_GRANTED
                                ) {
                                    showQrScanner = true
                                } else {
                                    runCatching { cameraPermLauncher.launch(Manifest.permission.CAMERA) }
                                }
                            },
                            onRequestBatteryExemption = {
                                requestIgnoreBatteryOptimizations()
                                batteryIgnored = isIgnoringBatteryOptimizations()
                            }
                        )
                    }
                }

                if (showConnectionLogs) {
                    ConnectionLogDialog(
                        entries = connectionLogs,
                        summaryHeader = viewModel.getConnectionSummaryHeader(),
                        isProbingTerminal = isProbingTerminal,
                        onProbeTerminal = {
                            viewModel.probeTerminalGateway { res ->
                                val msg = if (res.ok) {
                                    if (appStrings.isEn) "Terminal OK (${res.elapsedMs}ms, ${res.shellKind})"
                                    else "终端通道可用 (${res.elapsedMs}ms, ${res.shellKind})"
                                } else {
                                    if (appStrings.isEn) "Terminal probe failed [${res.stage}]: ${res.detail}"
                                    else "终端探测失败 [${res.stage}]: ${res.detail}"
                                }
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                            }
                        },
                        onBuildExportText = { viewModel.buildConnectionLogExport() },
                        onSaveToFile = { txt ->
                            pendingExportLogText = txt
                            val fileName = "pocket-antigravity-conn-${System.currentTimeMillis() / 1000L}.log"
                            runCatching { exportLogLauncher.launch(fileName) }.onFailure { err ->
                                pendingExportLogText = null
                                Toast.makeText(
                                    this@MainActivity,
                                    "${if (appStrings.isEn) "Cannot open file picker" else "无法打开文件选择器"}: ${err.message}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        onShareText = { txt ->
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "PocketAntigravity ${appStrings.logsTitle}")
                                putExtra(Intent.EXTRA_TEXT, txt)
                            }
                            runCatching {
                                startActivity(Intent.createChooser(shareIntent, appStrings.logsShareExport))
                            }.onFailure { err ->
                                Toast.makeText(
                                    this@MainActivity,
                                    "${if (appStrings.isEn) "Share failed" else "分享失败"}: ${err.message}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onClear = { viewModel.clearConnectionLogs() },
                        onDismiss = { showConnectionLogs = false }
                    )
                }

                if (showArtifactsSheet) {
                    ArtifactBrowserSheet(
                        artifacts = artifacts,
                        isLoading = isLoadingArtifacts,
                        statusMessage = artifactStatusMessage,
                        activeDownload = activeDownload,
                        onCancelDownload = { viewModel.cancelActiveDownload() },
                        onRefresh = { viewModel.loadArtifacts() },
                        onPreview = { item ->
                            showArtifactsSheet = false
                            viewModel.openArtifactPreview(item)
                        },
                        onDownload = { item ->
                            viewModel.downloadArtifactToPhone(item) { res ->
                                res.onSuccess { saved ->
                                    val msg = when {
                                        saved.overwritten ->
                                            if (appStrings.isEn) "Overwrote ${saved.displayPath}" else "已覆盖保存到 ${saved.displayPath}"
                                        saved.renamedFromConflict ->
                                            if (appStrings.isEn) "Saved copy as ${saved.displayPath}" else "重名已自动保存为 ${saved.displayPath}"
                                        else ->
                                            if (appStrings.isEn) "Downloaded to ${saved.displayPath}" else "已下载到 ${saved.displayPath}"
                                    }
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    Toast.makeText(
                                        this@MainActivity,
                                        "${if (appStrings.isEn) "Download failed" else "下载失败"}: ${err.message}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        onDismiss = { showArtifactsSheet = false }
                    )
                }

                artifactPreview?.let { previewState ->
                    ArtifactPreviewDialog(
                        state = previewState,
                        onRetry = { viewModel.retryArtifactPreview() },
                        onStartDeferredDownload = {
                            viewModel.startDeferredPreviewDownload { res ->
                                res.onSuccess { saved ->
                                    val msg = when {
                                        saved.overwritten ->
                                            if (appStrings.isEn) "Overwrote ${saved.displayPath}" else "已覆盖保存到 ${saved.displayPath}"
                                        saved.renamedFromConflict ->
                                            if (appStrings.isEn) "Saved copy as ${saved.displayPath}" else "重名已自动保存为 ${saved.displayPath}"
                                        else ->
                                            if (appStrings.isEn) "Downloaded to ${saved.displayPath}" else "已下载到 ${saved.displayPath}"
                                    }
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    Toast.makeText(
                                        this@MainActivity,
                                        "${if (appStrings.isEn) "Download failed" else "下载失败"}: ${err.message}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        onAskAgentToSplit = { viewModel.sendAgentSplitFallbackPrompt() },
                        onCancelDownload = { viewModel.cancelActiveDownload() },
                        onDownloadToDevice = {
                            viewModel.downloadCurrentPreviewToPhone { res ->
                                res.onSuccess { saved ->
                                    val msg = when {
                                        saved.overwritten ->
                                            if (appStrings.isEn) "Overwrote ${saved.displayPath}" else "已覆盖保存到 ${saved.displayPath}"
                                        saved.renamedFromConflict ->
                                            if (appStrings.isEn) "Saved copy as ${saved.displayPath}" else "重名已自动保存为 ${saved.displayPath}"
                                        else ->
                                            if (appStrings.isEn) "Downloaded to ${saved.displayPath}" else "已下载到 ${saved.displayPath}"
                                    }
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    Toast.makeText(
                                        this@MainActivity,
                                        "${if (appStrings.isEn) "Download failed" else "下载失败"}: ${err.message}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        onSaveAs = {
                            if (previewState.hasLocalFile) {
                                pendingSaveBytes = null
                                pendingSaveLocalUri = android.net.Uri.parse(previewState.savedLocalUri)
                                val suggested = previewState.savedLocalFileName.ifBlank { previewState.title }
                                runCatching { saveArtifactAsLauncher.launch(suggested) }.onFailure { err ->
                                    pendingSaveLocalUri = null
                                    Toast.makeText(
                                        this@MainActivity,
                                        "${if (appStrings.isEn) "Cannot open file picker" else "无法打开文件选择器"}: ${err.message}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            } else {
                                val bytes = previewState.rawBytes ?: previewState.textContent?.toByteArray(Charsets.UTF_8)
                                if (bytes != null) {
                                    pendingSaveLocalUri = null
                                    pendingSaveBytes = bytes
                                    runCatching { saveArtifactAsLauncher.launch(previewState.title) }.onFailure { err ->
                                        pendingSaveBytes = null
                                        Toast.makeText(
                                            this@MainActivity,
                                            "${if (appStrings.isEn) "Cannot open file picker" else "无法打开文件选择器"}: ${err.message}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        },
                        onShare = {
                            val shareName = previewState.savedLocalFileName.ifBlank { previewState.title }
                            val shareIntent = if (previewState.hasLocalFile) {
                                ArtifactDownloader.createShareOrOpenIntentFromUri(
                                    context = this@MainActivity,
                                    localUri = android.net.Uri.parse(previewState.savedLocalUri),
                                    fileName = shareName,
                                    mimeType = previewState.mimeType,
                                    openView = false
                                )
                            } else {
                                val bytes = previewState.rawBytes ?: previewState.textContent?.toByteArray(Charsets.UTF_8)
                                bytes?.let {
                                    ArtifactDownloader.createShareOrOpenIntent(
                                        context = this@MainActivity,
                                        fileName = previewState.title,
                                        bytes = it,
                                        mimeType = previewState.mimeType,
                                        openView = false
                                    )
                                }
                            }
                            if (shareIntent != null) {
                                runCatching { startActivity(shareIntent) }.onFailure { err ->
                                    Toast.makeText(
                                        this@MainActivity,
                                        "${if (appStrings.isEn) "Share failed" else "分享失败"}: ${err.message}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        onOpenExternal = {
                            val openName = previewState.savedLocalFileName.ifBlank { previewState.title }
                            val viewIntent = if (previewState.hasLocalFile) {
                                ArtifactDownloader.createShareOrOpenIntentFromUri(
                                    context = this@MainActivity,
                                    localUri = android.net.Uri.parse(previewState.savedLocalUri),
                                    fileName = openName,
                                    mimeType = previewState.mimeType,
                                    openView = true
                                )
                            } else {
                                val bytes = previewState.rawBytes ?: previewState.textContent?.toByteArray(Charsets.UTF_8)
                                bytes?.let {
                                    ArtifactDownloader.createShareOrOpenIntent(
                                        context = this@MainActivity,
                                        fileName = previewState.title,
                                        bytes = it,
                                        mimeType = previewState.mimeType,
                                        openView = true
                                    )
                                }
                            }
                            if (viewIntent != null) {
                                runCatching { startActivity(viewIntent) }.onFailure {
                                    Toast.makeText(
                                        this@MainActivity,
                                        if (appStrings.isEn) "No app found to open this file type" else "未找到可打开此类型文件的应用",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        onOpenNestedPath = { nestedPath -> viewModel.openLocalFilePreview(nestedPath) },
                        onDismiss = { viewModel.closeArtifactPreview() }
                    )
                }

                downloadConflict?.let { conflict ->
                    AlertDialog(
                        onDismissRequest = { viewModel.resolveDownloadConflict(null) },
                        containerColor = AgySurfaceObsidian,
                        title = {
                            Text(
                                text = if (appStrings.isEn) "File Already Exists" else "文件已存在",
                                color = AgyText,
                                fontSize = 16.sp
                            )
                        },
                        text = {
                            Text(
                                text = if (appStrings.isEn) {
                                    "\"${conflict.fileName}\" already exists in Download/PocketAntigravity.\nOverwrite it, or save automatically as \"${conflict.suggestedRename}\"?"
                                } else {
                                    "默认目录 Download/PocketAntigravity 已存在「${conflict.fileName}」。\n请选择覆盖原文件，或自动重命名为「${conflict.suggestedRename}」。"
                                },
                                color = AgyBodyText,
                                fontSize = 13.5.sp
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    viewModel.resolveDownloadConflict(ArtifactDownloader.ConflictResolution.OVERWRITE)
                                }
                            ) {
                                Text(
                                    text = if (appStrings.isEn) "Overwrite" else "覆盖",
                                    color = AgyPrimary
                                )
                            }
                        },
                        dismissButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    onClick = { viewModel.resolveDownloadConflict(null) }
                                ) {
                                    Text(
                                        text = if (appStrings.isEn) "Cancel" else "取消",
                                        color = AgyMuted
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        viewModel.resolveDownloadConflict(ArtifactDownloader.ConflictResolution.RENAME)
                                    }
                                ) {
                                    Text(
                                        text = if (appStrings.isEn) "Auto-Rename" else "自动重命名",
                                        color = AgyCyan
                                    )
                                }
                            }
                        }
                    )
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        runCatching {
            val dataStr = intent?.dataString ?: return
            if (RemoteHostRepository.parseRemoteLink(dataStr) != null) {
                val (host, _) = viewModel.pairAndSaveUrl(dataStr)
                if (host != null && viewModel.authSession.value.hasUsableCredential()) {
                    viewModel.openWorkspace(host)
                }
            }
        }
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(packageName)
        } catch (_: Exception) {
            true
        }
    }

    private fun requestIgnoreBatteryOptimizations() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
        }
    }
}
