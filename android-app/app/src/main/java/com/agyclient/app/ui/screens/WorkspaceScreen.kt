package com.agyclient.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agyclient.app.data.AgentPermissionPresetMode
import com.agyclient.app.data.ApprovalRiskLevel
import com.agyclient.app.data.AuthSession
import com.agyclient.app.data.CascadeRunStatus
import com.agyclient.app.data.CascadeStepItem
import com.agyclient.app.data.CascadeSummary
import com.agyclient.app.data.GroupedModelEntry
import com.agyclient.app.data.ModelCatalogGrouper
import com.agyclient.app.data.ModelFamilyCategory
import com.agyclient.app.data.ModelOption
import com.agyclient.app.data.OrchestratorOptions
import com.agyclient.app.data.OutboxDeliveryState
import com.agyclient.app.data.OutboxMessage
import com.agyclient.app.data.PendingInteraction
import com.agyclient.app.data.ProjectItem
import com.agyclient.app.data.ProjectUtils
import com.agyclient.app.data.PromptAttachment
import com.agyclient.app.data.QuotaPoolKind
import com.agyclient.app.data.QuotaPoolSummary
import com.agyclient.app.data.QuotaWindowSlot
import com.agyclient.app.data.RemoteHost
import com.agyclient.app.data.SendDispatchMode
import com.agyclient.app.data.SlashCommandItem
import com.agyclient.app.data.StepKind
import com.agyclient.app.data.TimelineItem
import com.agyclient.app.data.TimelineProjector
import com.agyclient.app.data.TransportKind
import com.agyclient.app.data.UsageFormatters
import com.agyclient.app.data.UsageSnapshot
import com.agyclient.app.data.UserMediaAttachment
import com.agyclient.app.data.WorkspaceFileItem
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.protocol.ApprovalRiskClassifier
import java.util.Locale
import com.agyclient.app.ui.components.AntigravityMarkdownView
import com.agyclient.app.ui.components.QuickActionBar
import com.agyclient.app.ui.theme.AgyAmber
import com.agyclient.app.ui.theme.AgyBg
import com.agyclient.app.ui.theme.AgyBodyText
import com.agyclient.app.ui.theme.AgyBorder
import com.agyclient.app.ui.theme.AgyBubble
import com.agyclient.app.ui.theme.AgyCodeBg
import com.agyclient.app.ui.theme.AgyCyan
import com.agyclient.app.ui.theme.AgyGreen
import com.agyclient.app.ui.theme.AgyMuted
import com.agyclient.app.ui.theme.AgyPopover
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgyRed
import com.agyclient.app.ui.theme.AgySubMuted
import com.agyclient.app.ui.theme.AgySubtleDivider
import com.agyclient.app.ui.theme.AgySurface
import com.agyclient.app.ui.theme.AgySurfaceObsidian
import com.agyclient.app.ui.theme.AgySurfaceVariant
import com.agyclient.app.ui.theme.AgyText
import com.agyclient.app.ui.theme.AgyViolet
import com.agyclient.app.ui.theme.AgyWell
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    host: RemoteHost,
    transportKind: TransportKind,
    meshStatusMessage: String,
    isLoadingWorkspace: Boolean,
    workspaceError: String?,
    cascadeRunStatus: CascadeRunStatus,
    trajectories: List<CascadeSummary>,
    activeCascadeId: String?,
    timelineItems: List<TimelineItem>,
    earliestLoadedStepIndex: Int,
    @Suppress("UNUSED_PARAMETER") totalServerSteps: Int,
    isLoadingOlderSteps: Boolean,
    models: List<ModelOption>,
    selectedModelEnum: String,
    workspaces: List<String>,
    projects: List<ProjectItem> = emptyList(),
    isRefreshingConversations: Boolean = false,
    snippets: List<String>,
    isSending: Boolean,
    composerDraft: String,
    sendDispatchMode: SendDispatchMode = SendDispatchMode.QUEUE,
    outboxMessages: List<OutboxMessage>,
    pendingAttachments: List<PromptAttachment> = emptyList(),
    isAttachingFiles: Boolean = false,
    orchestratorOptions: OrchestratorOptions = OrchestratorOptions(),
    defaultCollapseProcess: Boolean = true,
    savedAccounts: List<AuthSession> = emptyList(),
    activeAuthSession: AuthSession = AuthSession(),
    workspaceFiles: List<WorkspaceFileItem>,
    isSearchingFiles: Boolean,
    slashCommands: List<SlashCommandItem>,
    onBack: () -> Unit,
    onReconnect: () -> Unit,
    onSwitchAccount: (AuthSession) -> Unit = {},
    onOpenDiffScreen: () -> Unit,
    artifactCount: Int = 0,
    onOpenArtifacts: () -> Unit = {},
    onOpenLocalFile: (String) -> Unit = {},
    onOpenUserMedia: (UserMediaAttachment) -> Unit = {},
    usageSnapshot: UsageSnapshot = UsageSnapshot(),
    isRefreshingUsage: Boolean = false,
    onRefreshUsage: () -> Unit = {},
    onRefreshConversations: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onPinConversation: (cascadeId: String, pinned: Boolean) -> Unit,
    onArchiveConversation: (cascadeId: String, archived: Boolean) -> Unit,
    onRenameConversation: (cascadeId: String, newTitle: String) -> Unit,
    onDeleteConversation: (cascadeId: String) -> Unit,
    onRevertToStep: (stepIndex: Int) -> Unit,
    onForkFromStep: (stepIndex: Int) -> Unit,
    onLoadOlderSteps: () -> Unit,
    onNewConversation: (workspaceUri: String?) -> Unit,
    onSelectModel: (String) -> Unit,
    onDraftChange: (String) -> Unit,
    onToggleSendDispatchMode: () -> Unit = {},
    onSendPrompt: (String) -> Unit,
    onPromoteQueuedToSteer: (String) -> Unit = {},
    onMoveOutboxToQueue: (String) -> Unit = {},
    onRetryOutbox: (String) -> Unit,
    onDiscardOutbox: (String) -> Unit,
    onStopRun: () -> Unit,
    onSearchFiles: (String) -> Unit,
    onRefreshSlashCommands: () -> Unit,
    onRespondInteraction: (
        interaction: PendingInteraction,
        approve: Boolean,
        scope: String,
        cmdOverride: String?,
        optionId: String?,
        optionIds: List<String>,
        customResponse: String?
    ) -> Unit,
    onAddSnippet: (String) -> Unit,
    onRemoveSnippet: (String) -> Unit,
    onPickImages: () -> Unit = {},
    onPickFiles: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onUpdateOrchestratorOptions: (OrchestratorOptions) -> Unit = {},
    permissionPreset: AgentPermissionPresetMode = AgentPermissionPresetMode.UNSPECIFIED,
    onCyclePermissionPreset: () -> Unit = {},
    onVoiceInput: () -> Unit = {},
    onOpenTerminal: () -> Unit = {},
    onOpenLocalhostPreview: () -> Unit = {},
    onOpenLogs: () -> Unit = {}
) {
    val s = LocalAppStrings.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val rightDrawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    BackHandler(enabled = drawerState.isOpen || rightDrawerState.isOpen) {
        coroutineScope.launch {
            if (rightDrawerState.isOpen) rightDrawerState.close()
            if (drawerState.isOpen) drawerState.close()
        }
    }

    var showModelSheet by remember { mutableStateOf(false) }
    var showUsageSheet by remember { mutableStateOf(false) }
    var showAccountSheet by remember { mutableStateOf(false) }
    var showWorkspacePicker by remember { mutableStateOf(false) }
    var showAddSnippetDialog by remember { mutableStateOf(false) }
    var showFilePickerSheet by remember { mutableStateOf(false) }
    var showSlashPickerSheet by remember { mutableStateOf(false) }
    var actionTargetSummary by remember { mutableStateOf<CascadeSummary?>(null) }
    var renameTargetSummary by remember { mutableStateOf<CascadeSummary?>(null) }
    var deleteTargetSummary by remember { mutableStateOf<CascadeSummary?>(null) }
    var revertConfirmStepIndex by remember { mutableStateOf<Int?>(null) }
    var fileQuery by remember { mutableStateOf("") }
    var drawerSearch by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(true) }
    var selectedProjectKey by remember { mutableStateOf<String?>(null) }
    var groupByProject by remember { mutableStateOf(true) }
    val collapsedProjects = remember { mutableStateMapOf<String, Boolean>() }

    val activeConvoTitle = remember(trajectories, activeCascadeId, host.name) {
        trajectories.firstOrNull { it.cascadeId == activeCascadeId }?.title?.takeIf { it.isNotBlank() }
            ?: host.name
    }

    val activeModelOption = remember(models, selectedModelEnum) {
        models.firstOrNull { it.modelEnum == selectedModelEnum }
            ?: models.firstOrNull { it.isRecommended }
            ?: models.firstOrNull()
    }
    val activeModelLabel = models.firstOrNull { it.modelEnum == selectedModelEnum }?.label
        ?: selectedModelEnum.ifBlank { s.modelDefaultFallback }

    val activeOutbox = remember(outboxMessages, activeCascadeId) {
        if (activeCascadeId.isNullOrBlank()) emptyList()
        else outboxMessages.filter { it.cascadeId == activeCascadeId }
    }

    val uniqueTimelineItems = remember(timelineItems) { timelineItems.distinctBy { it.key } }
    val scrollTracker = remember { TimelineScrollTracker() }
    val latestUniqueItems by rememberUpdatedState(uniqueTimelineItems)
    val latestEarliestStep by rememberUpdatedState(earliestLoadedStepIndex)
    val latestIsLoadingOlder by rememberUpdatedState(isLoadingOlderSteps)
    val latestOnLoadOlderSteps by rememberUpdatedState(onLoadOlderSteps)

    val isScrolledAwayFromBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            val viewportBottom = info.viewportEndOffset - info.afterContentPadding
            last.index < info.totalItemsCount - 1 || (last.offset + last.size) > viewportBottom + 64
        }
    }

    suspend fun scrollToTrueBottom(animate: Boolean) {
        val count = uniqueTimelineItems.size
        if (count <= 0) return
        val targetIdx = count - 1
        if (animate && listState.firstVisibleItemIndex >= (targetIdx - 4).coerceAtLeast(0)) {
            listState.animateScrollToItem(targetIdx)
        } else {
            listState.scrollToItem(targetIdx)
        }
        withFrameNanos { }
        val info = listState.layoutInfo
        val lastInfo = info.visibleItemsInfo.lastOrNull { it.index == targetIdx }
        if (lastInfo != null) {
            val viewportBottom = info.viewportEndOffset - info.afterContentPadding
            val hiddenTail = (lastInfo.offset + lastInfo.size) - viewportBottom
            if (hiddenTail > 0) {
                listState.scrollBy(hiddenTail.toFloat())
            }
        }
    }

    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) {
            onRefreshConversations()
        }
    }

    LaunchedEffect(activeCascadeId) {
        scrollTracker.resetForCascade(activeCascadeId)
    }

    LaunchedEffect(listState, activeCascadeId) {
        snapshotFlow {
            val info = listState.layoutInfo
            val idx = listState.firstVisibleItemIndex
            val offset = listState.firstVisibleItemScrollOffset
            val last = info.visibleItemsInfo.lastOrNull()
            val away = if (last == null || info.totalItemsCount == 0) {
                false
            } else {
                last.index < info.totalItemsCount - 1 ||
                    (last.offset + last.size) > (info.viewportEndOffset - info.afterContentPadding + 64)
            }
            val earliest = latestEarliestStep
            val loadingOlder = latestIsLoadingOlder
            val items = latestUniqueItems
            TimelineObserverSnapshot(
                settledBottom = scrollTracker.settledBottom,
                firstIdx = idx,
                firstOffset = offset,
                canScrollBackward = listState.canScrollBackward,
                isAwayFromBottom = away,
                earliestStepIndex = earliest,
                isLoadingOlder = loadingOlder,
                itemCount = items.size
            )
        }.distinctUntilChanged().collect { snap ->
            val items = latestUniqueItems
            if (snap.settledBottom && scrollTracker.prevItems === items && items.isNotEmpty()) {
                val anchorItem = items.getOrNull(snap.firstIdx)
                scrollTracker.anchorKey = anchorItem?.key
                scrollTracker.anchorFallbackStepIdx = anchorItem?.let { TimelineProjector.extractAnchorStepIndex(it) }
                scrollTracker.anchorScrollOffset = snap.firstOffset
                scrollTracker.wasAwayFromBottom = snap.isAwayFromBottom
            }
            if (
                snap.settledBottom &&
                snap.earliestStepIndex > 0 &&
                !snap.isLoadingOlder &&
                snap.itemCount > 0
            ) {
                val nearTop = snap.firstIdx in 1..2 || (snap.firstIdx == 0 && snap.firstOffset < 240)
                val shouldPrefill = !snap.canScrollBackward && scrollTracker.autoPrefillCount < 4
                if ((snap.canScrollBackward && nearTop) || shouldPrefill) {
                    if (!snap.canScrollBackward) scrollTracker.autoPrefillCount++
                    latestOnLoadOlderSteps()
                }
            }
        }
    }

    val tailContentSig = remember(uniqueTimelineItems) {
        when (val last = uniqueTimelineItems.lastOrNull()) {
            is TimelineItem.AssistantReply -> "${last.key}:${last.step.responseText.length}:${last.absorbedThinkingText.length}:${last.showFooter}"
            is TimelineItem.EvidenceGroup -> "${last.key}:${last.steps.size}:${last.isRunning}"
            else -> last?.key.orEmpty()
        }
    }

    LaunchedEffect(activeCascadeId, uniqueTimelineItems, tailContentSig) {
        if (uniqueTimelineItems.isEmpty()) {
            scrollTracker.prevItems = emptyList()
            scrollTracker.anchorKey = null
            scrollTracker.anchorFallbackStepIdx = null
            scrollTracker.anchorScrollOffset = 0
            scrollTracker.wasAwayFromBottom = false
            return@LaunchedEffect
        }

        if (!scrollTracker.settledBottom) {
            withTimeoutOrNull(400L) {
                snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it >= uniqueTimelineItems.size }
            }
            scrollToTrueBottom(animate = false)
            scrollTracker.settledBottom = true
            scrollTracker.wasAwayFromBottom = false
        } else {
            val oldItems = scrollTracker.prevItems
            val isPrepend = TimelineProjector.isPrependUpdate(oldItems, uniqueTimelineItems)
            if (isPrepend) {
                if (!scrollTracker.wasAwayFromBottom) {
                    withFrameNanos { }
                    scrollToTrueBottom(animate = false)
                } else {
                    val anchorIdx = TimelineProjector.findAnchorIndex(
                        items = uniqueTimelineItems,
                        anchorKey = scrollTracker.anchorKey,
                        fallbackStepIdx = scrollTracker.anchorFallbackStepIdx
                    )
                    if (anchorIdx >= 0 && (anchorIdx != listState.firstVisibleItemIndex ||
                            kotlin.math.abs(listState.firstVisibleItemScrollOffset - scrollTracker.anchorScrollOffset) > 4)
                    ) {
                        listState.scrollToItem(anchorIdx, scrollTracker.anchorScrollOffset)
                    }
                }
            } else if (!scrollTracker.wasAwayFromBottom) {
                scrollToTrueBottom(animate = oldItems.isNotEmpty() && uniqueTimelineItems.size > oldItems.size)
            }
        }

        scrollTracker.prevItems = uniqueTimelineItems
        withFrameNanos { }
        val settledIdx = listState.firstVisibleItemIndex
        val settledItem = uniqueTimelineItems.getOrNull(settledIdx)
        scrollTracker.anchorKey = settledItem?.key
        scrollTracker.anchorFallbackStepIdx = settledItem?.let { TimelineProjector.extractAnchorStepIndex(it) }
        scrollTracker.anchorScrollOffset = listState.firstVisibleItemScrollOffset
        scrollTracker.wasAwayFromBottom = isScrolledAwayFromBottom
    }

    val activeWorkspaceKeySet = remember(workspaces) {
        workspaces.mapNotNull { w ->
            ProjectUtils.normalizeWorkspacePath(w).takeIf { it.isNotBlank() }?.let { "ws:${it.lowercase()}" }
        }.toSet()
    }
    val activeWorkspacePathSet = remember(workspaces) {
        workspaces.mapNotNull { w ->
            ProjectUtils.normalizeWorkspacePath(w).takeIf { it.isNotBlank() }?.lowercase()
        }.toSet()
    }

    val drawerBaseTrajectories = remember(trajectories, drawerSearch, showArchived) {
        val q = drawerSearch.trim().lowercase()
        trajectories.filter { item ->
            (showArchived || !item.archived) && (
                q.isEmpty() ||
                    item.title.lowercase().contains(q) ||
                    item.cascadeId.lowercase().contains(q) ||
                    item.projectGroupTitle.lowercase().contains(q) ||
                    item.workspaces.any { it.lowercase().contains(q) }
                )
        }.distinctBy { it.cascadeId }
    }

    val projectGroups = remember(drawerBaseTrajectories, projects, activeWorkspaceKeySet, activeWorkspacePathSet, drawerSearch) {
        val bucketMap = LinkedHashMap<String, MutableList<CascadeSummary>>()
        val titleMap = LinkedHashMap<String, String>()
        val pathMap = LinkedHashMap<String, String>()
        val uriMap = LinkedHashMap<String, String>()

        for (item in drawerBaseTrajectories) {
            val gKey = item.projectGroupKey
            bucketMap.getOrPut(gKey) { ArrayList() }.add(item)
            if (!titleMap.containsKey(gKey)) titleMap[gKey] = item.projectGroupTitle
            if (!pathMap.containsKey(gKey) && item.normalizedWorkspacePath.isNotBlank()) {
                pathMap[gKey] = item.normalizedWorkspacePath
            }
            if (!uriMap.containsKey(gKey) && item.normalizedWorkspacePath.isNotBlank()) {
                uriMap[gKey] = ProjectUtils.toFileUri(item.normalizedWorkspacePath)
            }
        }

        if (drawerSearch.isBlank()) {
            for (proj in projects) {
                if (proj.archived) continue
                val gKey = "proj:${proj.id.trim()}"
                val wsKey = proj.workspacePath.takeIf { it.isNotBlank() }?.let { "ws:${it.lowercase()}" }
                val existingKey = when {
                    bucketMap.containsKey(gKey) -> gKey
                    wsKey != null && bucketMap.containsKey(wsKey) -> wsKey
                    else -> gKey
                }
                bucketMap.getOrPut(existingKey) { ArrayList() }
                if (!titleMap.containsKey(existingKey)) titleMap[existingKey] = proj.name
                if (!pathMap.containsKey(existingKey) && proj.workspacePath.isNotBlank()) {
                    pathMap[existingKey] = proj.workspacePath
                }
                if (!uriMap.containsKey(existingKey) && proj.workspaceUri.isNotBlank()) {
                    uriMap[existingKey] = proj.workspaceUri
                }
            }
        }

        bucketMap.entries.map { (key, list) ->
            val normPath = pathMap[key].orEmpty()
            val isActive = key in activeWorkspaceKeySet ||
                (normPath.isNotBlank() && normPath.lowercase() in activeWorkspacePathSet)
            DrawerProjectGroup(
                key = key,
                title = titleMap[key].orEmpty().ifBlank { s.unlinkedWorkspace },
                workspacePath = normPath,
                workspaceUri = uriMap[key].orEmpty(),
                isActiveWorkspace = isActive,
                items = list,
                latestUpdatedAtMs = list.maxOfOrNull { it.updatedAtMs } ?: 0L
            )
        }.sortedWith(
            compareByDescending<DrawerProjectGroup> { it.isActiveWorkspace }
                .thenByDescending { it.key != "__none__" }
                .thenByDescending { it.latestUpdatedAtMs }
                .thenByDescending { it.items.size }
                .thenBy { it.title }
        )
    }

    val filteredTrajectories = remember(drawerBaseTrajectories, selectedProjectKey) {
        val sel = selectedProjectKey
        if (sel == null) drawerBaseTrajectories
        else drawerBaseTrajectories.filter { it.projectGroupKey == sel }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = AgySurfaceObsidian,
                modifier = Modifier.width(322.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${s.conversationsTitle} (${filteredTrajectories.size}/${trajectories.size})",
                            color = AgyText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onRefreshConversations) {
                                if (isRefreshingConversations) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AgyPrimary)
                                } else {
                                    Icon(Icons.Rounded.Refresh, contentDescription = s.refresh, tint = AgyMuted)
                                }
                            }
                            IconButton(onClick = {
                                val selUri = projectGroups.firstOrNull { it.key == selectedProjectKey }?.workspaceUri?.takeIf { it.isNotBlank() }
                                if (selUri != null) {
                                    onNewConversation(selUri)
                                    coroutineScope.launch { drawerState.close() }
                                } else if (workspaces.size > 1) {
                                    showWorkspacePicker = true
                                } else {
                                    onNewConversation(workspaces.firstOrNull())
                                    coroutineScope.launch { drawerState.close() }
                                }
                            }) {
                                Icon(Icons.Rounded.AddComment, contentDescription = s.newConversation, tint = AgyPrimary)
                            }
                        }
                    }

                    if (isRefreshingConversations) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = AgyPrimary,
                            trackColor = AgyBubble
                        )
                    }

                    OutlinedTextField(
                        value = drawerSearch,
                        onValueChange = { drawerSearch = it },
                        placeholder = { Text(s.searchConvPlaceholder, color = AgySubMuted, fontSize = 12.sp) },
                        leadingIcon = {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = AgyMuted, modifier = Modifier.size(16.dp))
                        },
                        trailingIcon = {
                            if (drawerSearch.isNotEmpty()) {
                                IconButton(onClick = { drawerSearch = "" }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = s.clear, tint = AgyMuted, modifier = Modifier.size(14.dp))
                                }
                            }
                        },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AgyPrimary.copy(alpha = 0.6f),
                            unfocusedBorderColor = AgyBorder,
                            focusedTextColor = AgyText,
                            unfocusedTextColor = AgyText,
                            focusedContainerColor = AgyBg,
                            unfocusedContainerColor = AgyBg
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                    )

                    if (projectGroups.size > 1 || (projectGroups.isNotEmpty() && selectedProjectKey != null)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val allSel = selectedProjectKey == null
                            Text(
                                text = s.formatAllCount(drawerBaseTrajectories.size),
                                color = if (allSel) AgyBg else AgyText,
                                fontSize = 11.sp,
                                fontWeight = if (allSel) FontWeight.SemiBold else FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (allSel) AgyPrimary else AgySurface)
                                    .border(1.dp, if (allSel) AgyPrimary else AgyBorder, RoundedCornerShape(10.dp))
                                    .clickable { selectedProjectKey = null }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                            projectGroups.forEach { grp ->
                                val isSel = selectedProjectKey == grp.key
                                val chipLabel = if (grp.isActiveWorkspace) {
                                    "${grp.title} (${grp.items.size}) · ${s.currentLabel}"
                                } else {
                                    "${grp.title} (${grp.items.size})"
                                }
                                Text(
                                    text = chipLabel,
                                    color = when {
                                        isSel -> AgyBg
                                        grp.isActiveWorkspace -> AgyGreen
                                        else -> AgyMuted
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = if (isSel || grp.isActiveWorkspace) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSel) AgyPrimary else AgySurface)
                                        .border(
                                            1.dp,
                                            if (isSel) AgyPrimary else if (grp.isActiveWorkspace) AgyGreen.copy(alpha = 0.5f) else AgyBorder,
                                            RoundedCornerShape(10.dp)
                                        )
                                        .clickable {
                                            selectedProjectKey = if (isSel) null else grp.key
                                        }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    val archivedCount = remember(trajectories) { trajectories.count { it.archived } }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (groupByProject && selectedProjectKey == null) {
                                "${s.viewGroupedByProject} (${projectGroups.size})"
                            } else {
                                s.viewSortedByTime
                            },
                            color = AgyCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(AgyCyan.copy(alpha = 0.12f))
                                .clickable { groupByProject = !groupByProject }
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                        if (archivedCount > 0) {
                            Text(
                                text = if (showArchived) "${s.hideArchived} ($archivedCount)" else "${s.showArchived} ($archivedCount)",
                                color = AgyPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showArchived = !showArchived }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Divider(color = AgySubtleDivider, thickness = 1.dp)
                    Spacer(Modifier.height(6.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val useGrouped = groupByProject && selectedProjectKey == null && projectGroups.isNotEmpty()
                        if (useGrouped) {
                            projectGroups.forEach { grp ->
                                val isCollapsed = collapsedProjects[grp.key] == true
                                item(key = "proj_hdr_${grp.key}") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp, bottom = 2.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (grp.isActiveWorkspace) AgyGreen.copy(alpha = 0.08f) else AgySurface)
                                            .border(
                                                1.dp,
                                                if (grp.isActiveWorkspace) AgyGreen.copy(alpha = 0.35f) else AgyBorder,
                                                RoundedCornerShape(10.dp)
                                            )
                                            .clickable { collapsedProjects[grp.key] = !isCollapsed }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = if (isCollapsed) Icons.Rounded.ChevronRight else Icons.Rounded.ExpandMore,
                                                contentDescription = null,
                                                tint = AgyMuted,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.Folder,
                                                contentDescription = null,
                                                tint = if (grp.isActiveWorkspace) AgyGreen else AgyPrimary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Text(
                                                        text = grp.title,
                                                        color = AgyText,
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 12.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "${grp.items.size}",
                                                        color = AgyMuted,
                                                        fontSize = 10.5.sp
                                                    )
                                                    if (grp.isActiveWorkspace) {
                                                        Text(
                                                            text = s.currentLabel,
                                                            color = AgyGreen,
                                                            fontSize = 9.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(4.dp))
                                                                .background(AgyGreen.copy(alpha = 0.14f))
                                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                                if (grp.workspacePath.isNotBlank() && !grp.workspacePath.equals(grp.title, ignoreCase = true)) {
                                                    Text(
                                                        text = grp.workspacePath,
                                                        color = AgySubMuted,
                                                        fontSize = 9.5.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                        if (grp.workspaceUri.isNotBlank()) {
                                            IconButton(
                                                onClick = {
                                                    onNewConversation(grp.workspaceUri)
                                                    coroutineScope.launch { drawerState.close() }
                                                },
                                                modifier = Modifier.size(26.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.AddComment,
                                                    contentDescription = s.createInProject,
                                                    tint = AgyPrimary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                if (!isCollapsed) {
                                    items(grp.items, key = { "${grp.key}_${it.cascadeId}" }) { item ->
                                        DrawerConversationRow(
                                            item = item,
                                            selected = item.cascadeId == activeCascadeId,
                                            onClick = {
                                                onSelectConversation(item.cascadeId)
                                                coroutineScope.launch { drawerState.close() }
                                            },
                                            onOpenMenu = { actionTargetSummary = item }
                                        )
                                    }
                                }
                            }
                        } else {
                            items(filteredTrajectories.distinctBy { it.cascadeId }, key = { it.cascadeId }) { item ->
                                DrawerConversationRow(
                                    item = item,
                                    selected = item.cascadeId == activeCascadeId,
                                    onClick = {
                                        onSelectConversation(item.cascadeId)
                                        coroutineScope.launch { drawerState.close() }
                                    },
                                    onOpenMenu = { actionTargetSummary = item }
                                )
                            }
                        }
                    }

                    Divider(color = AgySubtleDivider, thickness = 1.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showAccountSheet = true }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${s.currentAccountPrefix} ${activeAuthSession.email.ifBlank { s.notSignedIn }}",
                            color = AgyText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${s.switchLabel} (${savedAccounts.size})",
                            color = AgyPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            ModalNavigationDrawer(
                drawerState = rightDrawerState,
                gesturesEnabled = rightDrawerState.isOpen,
                drawerContent = {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        ModalDrawerSheet(
                            drawerContainerColor = AgySurfaceObsidian,
                            modifier = Modifier.width(304.dp)
                        ) {
                            RightToolsDrawerContent(
                                hostName = host.name,
                                transportKind = transportKind,
                                meshStatusMessage = meshStatusMessage,
                                activeAccountEmail = activeAuthSession.email,
                                savedAccountCount = savedAccounts.size,
                                activeModel = activeModelOption,
                                models = models,
                                usageSnapshot = usageSnapshot,
                                artifactCount = artifactCount,
                                isRefreshingUsage = isRefreshingUsage,
                                onClose = { coroutineScope.launch { rightDrawerState.close() } },
                                onOpenDiff = {
                                    coroutineScope.launch { rightDrawerState.close() }
                                    onOpenDiffScreen()
                                },
                                onOpenArtifacts = {
                                    coroutineScope.launch { rightDrawerState.close() }
                                    onOpenArtifacts()
                                },
                                onOpenLogs = {
                                    coroutineScope.launch { rightDrawerState.close() }
                                    onOpenLogs()
                                },
                                onOpenTerminal = {
                                    coroutineScope.launch { rightDrawerState.close() }
                                    onOpenTerminal()
                                },
                                onOpenLocalhostPreview = {
                                    coroutineScope.launch { rightDrawerState.close() }
                                    onOpenLocalhostPreview()
                                },
                                onOpenUsage = {
                                    coroutineScope.launch { rightDrawerState.close() }
                                    onRefreshUsage()
                                    showUsageSheet = true
                                },
                                onRefreshUsage = onRefreshUsage,
                                onReconnect = {
                                    coroutineScope.launch { rightDrawerState.close() }
                                    onReconnect()
                                },
                                onSwitchAccount = {
                                    coroutineScope.launch { rightDrawerState.close() }
                                    showAccountSheet = true
                                }
                            )
                        }
                    }
                }
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Scaffold(
            containerColor = AgyBg,
            topBar = {
                Column {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = { coroutineScope.launch { drawerState.open() } }) {
                                Icon(Icons.Rounded.Menu, contentDescription = s.conversationsTitle, tint = AgyText)
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    text = activeConvoTitle,
                                    color = AgyText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val (tLabel, tColor) = when (transportKind) {
                                    TransportKind.WEBRTC_MESH -> s.transportP2p to AgyGreen
                                    TransportKind.HTTP2_RELAY -> s.transportHttp2 to AgyPrimary
                                    TransportKind.CONNECTING -> s.transportConnecting to AgyAmber
                                    TransportKind.DISCONNECTED -> s.transportDisconnected to AgyRed
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(tColor)
                                    )
                                    Text(text = tLabel, color = tColor, fontSize = 11.sp)
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.Home, contentDescription = s.backToHome, tint = AgyMuted, modifier = Modifier.size(19.dp))
                            }
                            IconButton(
                                onClick = onReconnect,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = s.reconnect, tint = AgyMuted, modifier = Modifier.size(19.dp))
                            }
                            Box(contentAlignment = Alignment.TopEnd) {
                                IconButton(
                                    onClick = { coroutineScope.launch { rightDrawerState.open() } },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.Rounded.Tune, contentDescription = s.workspaceToolsTitle, tint = AgyText, modifier = Modifier.size(19.dp))
                                }
                                if (artifactCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 6.dp, end = 6.dp)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(AgyViolet)
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = AgySurfaceObsidian)
                    )
                    Divider(color = AgySubtleDivider, thickness = 1.dp)
                    UsageSummaryStrip(
                        usageSnapshot = usageSnapshot,
                        onOpenDetails = {
                            onRefreshUsage()
                            showUsageSheet = true
                        }
                    )
                }
            },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AgySurfaceObsidian)
                        .border(1.dp, AgySubtleDivider)
                        .imePadding()
                        .padding(top = 4.dp, bottom = 8.dp)
                ) {
                    if (activeOutbox.isNotEmpty()) {
                        OutboxQueueBanner(
                            items = activeOutbox,
                            onPromoteToSteer = onPromoteQueuedToSteer,
                            onMoveToQueue = onMoveOutboxToQueue,
                            onRetry = onRetryOutbox,
                            onDiscard = onDiscardOutbox
                        )
                    }

                    QuickActionBar(
                        snippets = snippets,
                        onOpenFilePicker = {
                            fileQuery = ""
                            onSearchFiles("")
                            showFilePickerSheet = true
                        },
                        onOpenSlashPicker = {
                            onRefreshSlashCommands()
                            showSlashPickerSheet = true
                        },
                        onInsertText = { ins -> onDraftChange(composerDraft + ins) },
                        onAddSnippetClick = { showAddSnippetDialog = true },
                        onRemoveSnippet = onRemoveSnippet
                    )

                    val isRunning = cascadeRunStatus == CascadeRunStatus.RUNNING ||
                        cascadeRunStatus == CascadeRunStatus.BUSY
                    val modeColor = if (sendDispatchMode == SendDispatchMode.STEER) AgyAmber else AgyCyan
                    val quotaPoolsComposer = remember(usageSnapshot.quotaBuckets, models) {
                        usageSnapshot.summarizeQuotaPools(models)
                    }
                    val groupedModelsComposer = remember(models) {
                        ModelCatalogGrouper.groupModels(models)
                    }
                    val activeGroupComposer = remember(groupedModelsComposer, selectedModelEnum, activeModelOption) {
                        groupedModelsComposer.firstOrNull { g ->
                            g.variants.any { it.model.modelEnum == selectedModelEnum }
                        } ?: groupedModelsComposer.firstOrNull { g ->
                            g.variants.any { it.model == activeModelOption }
                        }
                    }
                    val activeVariantComposer = remember(activeGroupComposer, selectedModelEnum) {
                        activeGroupComposer?.variants?.firstOrNull { it.model.modelEnum == selectedModelEnum }
                            ?: activeGroupComposer?.variants?.firstOrNull()
                    }
                    var showQuickThinkingMenu by remember { mutableStateOf(false) }
                    val activePoolSlot = remember(activeModelOption, quotaPoolsComposer) {
                        val kind = activeModelOption?.let {
                            UsageFormatters.classifyModelPool(it.label, it.modelEnum, it.id)
                        }
                        val poolSummary = kind?.let { k -> quotaPoolsComposer.firstOrNull { it.kind == k } }
                        poolSummary?.primarySlot?.remainingFraction ?: activeModelOption?.remainingFraction
                    }
                    val displayModelBase = remember(activeGroupComposer, activeModelLabel) {
                        activeGroupComposer?.baseName ?: UsageFormatters.conciseModelLabel(activeModelLabel)
                    }
                    val isOrchestratorComposer = remember(activeVariantComposer, selectedModelEnum, models) {
                        ModelCatalogGrouper.isOrchestratorModel(activeVariantComposer?.model) ||
                            ModelCatalogGrouper.isOrchestratorModelEnum(selectedModelEnum, models)
                    }
                    val canSend = composerDraft.isNotBlank() || pendingAttachments.isNotEmpty()

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = AgySurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .border(1.dp, AgyBorder, RoundedCornerShape(18.dp))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, bottom = 6.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 4.dp, end = 8.dp, top = 2.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                OutlinedTextField(
                                    value = composerDraft,
                                    onValueChange = { next ->
                                        onDraftChange(next)
                                        if (next.endsWith("@")) {
                                            fileQuery = ""
                                            onSearchFiles("")
                                            showFilePickerSheet = true
                                        } else if (next == "/") {
                                            onRefreshSlashCommands()
                                            showSlashPickerSheet = true
                                        }
                                    },
                                    placeholder = {
                                        Text(
                                            text = if (isRunning) {
                                                if (sendDispatchMode == SendDispatchMode.QUEUE) {
                                                    s.composerHintRunningQueue
                                                } else {
                                                    s.composerHintRunningSteer
                                                }
                                            } else {
                                                s.composerHintIdle
                                            },
                                            color = AgySubMuted,
                                            fontSize = 13.sp
                                        )
                                    },
                                    maxLines = 5,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                        unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                        focusedTextColor = AgyText,
                                        unfocusedTextColor = AgyText,
                                        focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                        unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent
                                    ),
                                    modifier = Modifier.weight(1f)
                                )

                                // Send / Stop anchored stably in upper-right corner of the input box
                                Column(
                                    modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    if (isRunning && !canSend) {
                                        IconButton(
                                            onClick = onStopRun,
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(AgyWell)
                                                .border(1.dp, AgyRed.copy(alpha = 0.45f), CircleShape)
                                        ) {
                                            Icon(Icons.Rounded.Stop, contentDescription = s.stop, tint = AgyRed, modifier = Modifier.size(18.dp))
                                        }
                                    } else {
                                        IconButton(
                                            onClick = {
                                                if (canSend) {
                                                    onSendPrompt(composerDraft)
                                                }
                                            },
                                            enabled = !isSending && !isAttachingFiles && canSend,
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when {
                                                        !canSend -> AgyWell
                                                        isRunning && sendDispatchMode == SendDispatchMode.QUEUE -> AgyCyan
                                                        isRunning && sendDispatchMode == SendDispatchMode.STEER -> AgyAmber
                                                        else -> AgyPrimary
                                                    }
                                                )
                                        ) {
                                            if (isSending) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(15.dp),
                                                    strokeWidth = 2.dp,
                                                    color = AgyBg
                                                )
                                            } else {
                                                Icon(
                                                    Icons.Rounded.Send,
                                                    contentDescription = s.send,
                                                    tint = if (canSend) AgyBg else AgyMuted,
                                                    modifier = Modifier.size(17.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (isRunning && canSend) {
                                        Text(
                                            text = if (sendDispatchMode == SendDispatchMode.QUEUE) s.queueTag else s.steerTag,
                                            color = modeColor,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }

                            if (isAttachingFiles || pendingAttachments.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                        .horizontalScroll(rememberScrollState()),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isAttachingFiles) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(AgyBubble)
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(12.dp),
                                                strokeWidth = 1.8.dp,
                                                color = AgyCyan
                                            )
                                            Text(s.readingAttachments, color = AgyCyan, fontSize = 11.sp)
                                        }
                                    }
                                    pendingAttachments.forEach { att ->
                                        val kb = ((att.sizeBytes + 1023L) / 1024L).coerceAtLeast(1L)
                                        val chipColor = if (att.isImage) AgyCyan else AgyPrimary
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(chipColor.copy(alpha = 0.13f))
                                                .border(1.dp, chipColor.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                                .padding(start = if (att.isImage) 4.dp else 7.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                        ) {
                                            val thumbBmp = if (att.isImage && att.base64Data.isNotBlank()) {
                                                rememberDecodedThumbnail(att.base64Data, maxSidePx = 120)
                                            } else null
                                            if (thumbBmp != null) {
                                                Image(
                                                    bitmap = thumbBmp,
                                                    contentDescription = att.fileName,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier
                                                        .size(22.dp)
                                                        .clip(RoundedCornerShape(5.dp))
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = if (att.isImage) Icons.Rounded.Image else Icons.Rounded.InsertDriveFile,
                                                    contentDescription = null,
                                                    tint = chipColor,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                            Text(
                                                text = "${att.fileName} (${kb}KB)",
                                                color = AgyText,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.width(120.dp)
                                            )
                                            Icon(
                                                Icons.Rounded.Close,
                                                contentDescription = s.removeAttachment,
                                                tint = AgyMuted,
                                                modifier = Modifier
                                                    .size(15.dp)
                                                    .clip(CircleShape)
                                                    .clickable { onRemoveAttachment(att.id) }
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 2.dp)
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                // Native image & file upload pills
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AgyBubble)
                                        .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                                        .clickable(enabled = !isAttachingFiles) { onPickImages() }
                                        .padding(horizontal = 7.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.AddPhotoAlternate,
                                        contentDescription = s.photoChip,
                                        tint = AgyCyan,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(s.photoChip, color = AgyText, fontSize = 11.sp)
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AgyBubble)
                                        .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                                        .clickable(enabled = !isAttachingFiles) { onPickFiles() }
                                        .padding(horizontal = 7.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.AttachFile,
                                        contentDescription = s.fileChip,
                                        tint = AgyGreen,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(s.fileChip, color = AgyText, fontSize = 11.sp)
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AgyBubble)
                                        .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                                        .clickable { onVoiceInput() }
                                        .padding(horizontal = 7.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Mic,
                                        contentDescription = s.voiceInputLabel,
                                        tint = AgyViolet,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }

                                val presetTint = when (permissionPreset) {
                                    AgentPermissionPresetMode.TURBO -> AgyAmber
                                    AgentPermissionPresetMode.AUTO -> AgyCyan
                                    AgentPermissionPresetMode.REQUEST_REVIEW -> AgyGreen
                                    AgentPermissionPresetMode.UNSPECIFIED -> AgyMuted
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AgyBubble)
                                        .border(1.dp, presetTint.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                        .clickable { onCyclePermissionPreset() }
                                        .padding(horizontal = 7.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Shield,
                                        contentDescription = permissionPreset.shortLabel,
                                        tint = presetTint,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(permissionPreset.shortLabel, color = presetTint, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }

                                // Desktop GUI-style compact Base Model Switcher pill
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AgyBubble)
                                        .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                                        .clickable { showModelSheet = true }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Memory,
                                        contentDescription = s.switchModelLabel,
                                        tint = AgyPrimary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = displayModelBase,
                                        color = AgyText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    activePoolSlot?.let { frac ->
                                        val qCol = when {
                                            frac > 0.4 -> AgyGreen
                                            frac > 0.15 -> AgyAmber
                                            else -> AgyRed
                                        }
                                        Text(
                                            text = UsageFormatters.formatPercent(frac),
                                            color = qCol,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Icon(
                                        Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        tint = AgyMuted,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }

                                // Separate Thinking Level quick pill (matches desktop Antigravity GUI)
                                if (activeGroupComposer != null &&
                                    (activeGroupComposer.hasThinkingChoices || (activeVariantComposer?.rank ?: 0) != 0)
                                ) {
                                    val tierText = activeVariantComposer?.tierLabel?.substringBefore(" (")?.ifBlank {
                                        activeVariantComposer.tierLabel
                                    } ?: s.standardTier
                                    Box {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(AgyViolet.copy(alpha = 0.13f))
                                                .border(1.dp, AgyViolet.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                                .clickable {
                                                    if (activeGroupComposer.hasThinkingChoices) {
                                                        showQuickThinkingMenu = true
                                                    } else {
                                                        showModelSheet = true
                                                    }
                                                }
                                                .padding(horizontal = 7.dp, vertical = 4.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Psychology,
                                                contentDescription = s.thinkingLevelLabel,
                                                tint = AgyViolet,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Text(
                                                text = tierText,
                                                color = AgyViolet,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1
                                            )
                                            if (activeGroupComposer.hasThinkingChoices) {
                                                Icon(
                                                    Icons.Rounded.ExpandMore,
                                                    contentDescription = null,
                                                    tint = AgyViolet,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }
                                        DropdownMenu(
                                            expanded = showQuickThinkingMenu,
                                            onDismissRequest = { showQuickThinkingMenu = false },
                                            modifier = Modifier.background(AgyPopover)
                                        ) {
                                            activeGroupComposer.variants.forEach { variant ->
                                                val isVarSel = variant.model.modelEnum == selectedModelEnum
                                                DropdownMenuItem(
                                                    text = {
                                                        val multHint = variant.model.creditMultiplier?.let {
                                                            if (it != 1.0) " · ${String.format(Locale.US, "%.1fx", it)}" else ""
                                                        }.orEmpty()
                                                        Text(
                                                            text = "${variant.tierLabel}$multHint",
                                                            color = if (isVarSel) AgyPrimary else AgyText,
                                                            fontSize = 12.5.sp,
                                                            fontWeight = if (isVarSel) FontWeight.SemiBold else FontWeight.Normal
                                                        )
                                                    },
                                                    trailingIcon = {
                                                        if (isVarSel) {
                                                            Icon(Icons.Rounded.Check, contentDescription = null, tint = AgyPrimary, modifier = Modifier.size(15.dp))
                                                        }
                                                    },
                                                    onClick = {
                                                        onSelectModel(variant.model.modelEnum)
                                                        showQuickThinkingMenu = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                // Orchestrator / Planner quick badge pill
                                if (isOrchestratorComposer || orchestratorOptions.hasCustomOverrides()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(AgyViolet.copy(alpha = 0.14f))
                                            .border(1.dp, AgyViolet.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                            .clickable { showModelSheet = true }
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Tune,
                                            contentDescription = s.orchestratorConfigCd,
                                            tint = AgyViolet,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = orchestratorOptions.summaryBadge(models),
                                            color = AgyViolet,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }

                                // Stationary Queue / Steer dispatch mode toggle pill (never collides with Send)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(modeColor.copy(alpha = 0.13f))
                                        .border(1.dp, modeColor.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                        .clickable { onToggleSendDispatchMode() }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = if (sendDispatchMode == SendDispatchMode.QUEUE) s.modeQueueChip else s.modeSteerChip,
                                        color = modeColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    if (isRunning) {
                                        Box(
                                            modifier = Modifier
                                                .size(5.dp)
                                                .clip(CircleShape)
                                                .background(AgyGreen)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (isLoadingWorkspace || cascadeRunStatus == CascadeRunStatus.RUNNING) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(2.dp),
                            color = AgyPrimary,
                            trackColor = AgySurfaceVariant
                        )
                    }

                    if (!workspaceError.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(AgyRed.copy(alpha = 0.1f))
                                .border(1.dp, AgyRed.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                .padding(10.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(text = workspaceError, color = AgyRed, fontSize = 12.sp)
                                Text(
                                    text = s.tapViewLogs,
                                    color = AgyPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clickable { onOpenLogs() }
                                )
                            }
                        }
                    }

                    if (meshStatusMessage.isNotBlank() && transportKind != TransportKind.WEBRTC_MESH) {
                        Text(
                            text = meshStatusMessage,
                            color = AgySubMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                        )
                    }

                    if (timelineItems.isEmpty() && isLoadingWorkspace) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(28.dp)
                            ) {
                                CircularProgressIndicator(color = AgyPrimary, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                                Text(
                                    text = s.loadingWorkspaceHistory,
                                    color = AgyText,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = s.loadingLongHint,
                                    color = AgyPrimary,
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onOpenLogs() }
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    } else if (timelineItems.isEmpty() && !isLoadingWorkspace) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(28.dp)
                            ) {
                                Text(
                                    text = "${s.connectedPrefix} ${host.name}",
                                    color = AgyText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 17.sp
                                )
                                Text(
                                    text = s.emptyWorkspaceHint,
                                    color = AgyMuted,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(activeCascadeId) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                                        val startY = down.position.y
                                        var triggered = false
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Final)
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            val dy = change.position.y - startY
                                            if (!triggered &&
                                                dy > 42f &&
                                                !listState.canScrollBackward &&
                                                latestEarliestStep > 0 &&
                                                !latestIsLoadingOlder
                                            ) {
                                                triggered = true
                                                latestOnLoadOlderSteps()
                                            }
                                        }
                                    }
                                },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(uniqueTimelineItems, key = { it.key }) { item ->
                                TimelineItemView(
                                    item = item,
                                    defaultCollapseProcess = defaultCollapseProcess,
                                    onRespondInteraction = onRespondInteraction,
                                    onForkStep = onForkFromStep,
                                    onRequestRevertStep = { idx -> revertConfirmStepIndex = idx },
                                    onOpenLocalFile = onOpenLocalFile,
                                    onOpenUserMedia = onOpenUserMedia
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = isScrolledAwayFromBottom && uniqueTimelineItems.isNotEmpty(),
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = AgyPopover,
                        modifier = Modifier
                            .border(1.dp, AgyBorder, CircleShape)
                            .clickable {
                                coroutineScope.launch {
                                    scrollToTrueBottom(animate = true)
                                    scrollTracker.wasAwayFromBottom = false
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = AgyText, modifier = Modifier.size(16.dp))
                            Text(s.scrollToBottom, color = AgyText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
                }
            }
        }
    }

    if (showFilePickerSheet) {
        ModalBottomSheet(
            onDismissRequest = { showFilePickerSheet = false },
            containerColor = AgySurfaceObsidian
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(s.filePickerTitle, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                OutlinedTextField(
                    value = fileQuery,
                    onValueChange = {
                        fileQuery = it
                        onSearchFiles(it)
                    },
                    placeholder = { Text(s.filePickerHint, color = AgySubMuted, fontSize = 13.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isSearchingFiles) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = AgyPrimary)
                }
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(
                        workspaceFiles.distinctBy { "${it.isDirectory}:${it.path}" },
                        key = { "${it.isDirectory}:${it.path}" }
                    ) { f ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(AgySurface)
                                .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                                .clickable {
                                    val base = if (composerDraft.endsWith("@")) composerDraft.dropLast(1) else composerDraft
                                    onDraftChange("$base@${f.path} ")
                                    showFilePickerSheet = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                if (f.isDirectory) Icons.Rounded.Folder else Icons.Rounded.Description,
                                contentDescription = null,
                                tint = AgyPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(f.displayName, color = AgyText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(f.path, color = AgyMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (f.isRecent) {
                                Text(s.recentTag, color = AgyGreen, fontSize = 10.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    if (showSlashPickerSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSlashPickerSheet = false },
            containerColor = AgySurfaceObsidian
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(s.slashPickerTitle, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(slashCommands.distinctBy { it.command }, key = { it.command }) { cmd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(AgySurface)
                                .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                                .clickable {
                                    val base = if (composerDraft == "/") "" else composerDraft
                                    onDraftChange("$base${cmd.command} ")
                                    showSlashPickerSheet = false
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(cmd.command, color = AgyCyan, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                    if (cmd.scopeLabel.isNotBlank()) {
                                        Text(
                                            text = cmd.scopeLabel,
                                            color = if (cmd.isSkill) AgyViolet else AgyMuted,
                                            fontSize = 10.sp,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(AgyBubble)
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                if (cmd.summary.isNotBlank()) {
                                    Text(cmd.summary, color = AgyMuted, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    actionTargetSummary?.let { target ->
        ModalBottomSheet(
            onDismissRequest = { actionTargetSummary = null },
            containerColor = AgySurfaceObsidian
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(target.title, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Divider(color = AgySubtleDivider, thickness = 1.dp)
                SheetActionRow(
                    icon = Icons.Rounded.PushPin,
                    label = if (target.pinned) s.unpinConv else s.pinConv,
                    tint = AgyPrimary
                ) {
                    actionTargetSummary = null
                    onPinConversation(target.cascadeId, !target.pinned)
                }
                SheetActionRow(
                    icon = Icons.Rounded.Edit,
                    label = s.renameConv,
                    tint = AgyText
                ) {
                    actionTargetSummary = null
                    renameTargetSummary = target
                }
                SheetActionRow(
                    icon = if (target.archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                    label = if (target.archived) s.unarchiveConv else s.archiveConv,
                    tint = AgyAmber
                ) {
                    actionTargetSummary = null
                    onArchiveConversation(target.cascadeId, !target.archived)
                }
                SheetActionRow(
                    icon = Icons.Rounded.Delete,
                    label = s.deleteConv,
                    tint = AgyRed
                ) {
                    actionTargetSummary = null
                    deleteTargetSummary = target
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    renameTargetSummary?.let { target ->
        var nextTitle by remember(target.cascadeId) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameTargetSummary = null },
            containerColor = AgySurfaceObsidian,
            title = { Text(s.renameDialogTitle, color = AgyText, fontSize = 16.sp) },
            text = {
                OutlinedTextField(value = nextTitle, onValueChange = { nextTitle = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                Button(
                    onClick = {
                        renameTargetSummary = null
                        onRenameConversation(target.cascadeId, nextTitle)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg)
                ) { Text(s.save) }
            },
            dismissButton = {
                TextButton(onClick = { renameTargetSummary = null }) { Text(s.cancel, color = AgyMuted) }
            }
        )
    }

    deleteTargetSummary?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTargetSummary = null },
            containerColor = AgySurfaceObsidian,
            title = { Text(s.deleteConvTitle, color = AgyText, fontSize = 16.sp) },
            text = { Text(s.formatDeleteConvDesc(target.title), color = AgyMuted, fontSize = 13.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTargetSummary = null
                        onDeleteConversation(target.cascadeId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AgyRed, contentColor = AgyBg)
                ) { Text(s.confirmDeleteBtn) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetSummary = null }) { Text(s.cancel, color = AgyMuted) }
            }
        )
    }

    revertConfirmStepIndex?.let { idx ->
        AlertDialog(
            onDismissRequest = { revertConfirmStepIndex = null },
            containerColor = AgySurfaceObsidian,
            title = { Text(s.formatRevertTitle(idx + 1), color = AgyText, fontSize = 16.sp) },
            text = { Text(s.revertDialogDesc, color = AgyMuted, fontSize = 13.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        revertConfirmStepIndex = null
                        onRevertToStep(idx)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AgyAmber, contentColor = AgyBg)
                ) { Text(s.confirmRevertBtn) }
            },
            dismissButton = {
                TextButton(onClick = { revertConfirmStepIndex = null }) { Text(s.cancel, color = AgyMuted) }
            }
        )
    }

    if (showModelSheet) {
        GroupedModelPickerSheet(
            models = models,
            selectedModelEnum = selectedModelEnum,
            activeModelOption = activeModelOption,
            usageSnapshot = usageSnapshot,
            orchestratorOptions = orchestratorOptions,
            isRefreshingUsage = isRefreshingUsage,
            onRefreshUsage = onRefreshUsage,
            onSelectModel = onSelectModel,
            onUpdateOrchestratorOptions = onUpdateOrchestratorOptions,
            onDismiss = { showModelSheet = false }
        )
    }

    if (showUsageSheet) {
        UsageDetailSheet(
            activeModel = activeModelOption,
            models = models,
            selectedModelEnum = selectedModelEnum,
            usageSnapshot = usageSnapshot,
            isRefreshing = isRefreshingUsage,
            onRefresh = onRefreshUsage,
            onOpenModelPicker = {
                showUsageSheet = false
                showModelSheet = true
            },
            onDismiss = { showUsageSheet = false }
        )
    }

    if (showAccountSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAccountSheet = false },
            containerColor = AgySurfaceObsidian
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${s.switchAccountTitle} (${savedAccounts.size})",
                    color = AgyText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
                if (savedAccounts.isEmpty()) {
                    Text(s.noSavedAccountNotice, color = AgyMuted, fontSize = 12.sp)
                } else {
                    val activeKey = activeAuthSession.accountKey()
                    savedAccounts.distinctBy { it.accountKey() }.forEach { acc ->
                        val isCur = acc.accountKey() == activeKey
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isCur) AgyPrimary.copy(alpha = 0.14f) else AgySurface)
                                .border(
                                    1.dp,
                                    if (isCur) AgyPrimary.copy(alpha = 0.6f) else AgyBorder,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    showAccountSheet = false
                                    if (!isCur) {
                                        onSwitchAccount(acc)
                                        coroutineScope.launch { drawerState.close() }
                                    }
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = acc.email.ifBlank { acc.mode.name },
                                    color = AgyText,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(text = acc.mode.name, color = AgyMuted, fontSize = 11.sp)
                            }
                            if (isCur) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = AgyPrimary)
                            } else {
                                Text(s.switchLabel, color = AgyPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        showAccountSheet = false
                        onBack()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(s.returnHomeManageAccount, color = AgyText, fontSize = 12.5.sp)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showWorkspacePicker) {
        AlertDialog(
            onDismissRequest = { showWorkspacePicker = false },
            containerColor = AgySurfaceObsidian,
            title = { Text(s.pickNewConvWorkspace, color = AgyText, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    workspaces.forEach { ws ->
                        Text(
                            text = ws.removePrefix("file:///"),
                            color = AgyText,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(AgyBubble)
                                .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                                .clickable {
                                    showWorkspacePicker = false
                                    onNewConversation(ws)
                                    coroutineScope.launch { drawerState.close() }
                                }
                                .padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showWorkspacePicker = false
                    onNewConversation(null)
                    coroutineScope.launch { drawerState.close() }
                }) {
                    Text(s.defaultEmptyWorkspace, color = AgyPrimary)
                }
            }
        )
    }

    if (showAddSnippetDialog) {
        var snippetInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddSnippetDialog = false },
            containerColor = AgySurfaceObsidian,
            title = { Text(s.addSnippetTitle, color = AgyText, fontSize = 16.sp) },
            text = {
                OutlinedTextField(
                    value = snippetInput,
                    onValueChange = { snippetInput = it },
                    label = { Text(s.addSnippetLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (snippetInput.isNotBlank()) onAddSnippet(snippetInput)
                        showAddSnippetDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg)
                ) {
                    Text(s.save)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddSnippetDialog = false }) { Text(s.cancel, color = AgyMuted) }
            }
        )
    }
}

@Composable
private fun OutboxQueueBanner(
    items: List<OutboxMessage>,
    onPromoteToSteer: (String) -> Unit,
    onMoveToQueue: (String) -> Unit,
    onRetry: (String) -> Unit,
    onDiscard: (String) -> Unit
) {
    val s = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items.forEach { entry ->
            val (label, col) = when (entry.deliveryState) {
                OutboxDeliveryState.QUEUED_WAIT_IDLE -> s.outboxQueuedWaitIdle to AgyCyan
                OutboxDeliveryState.SENDING -> s.outboxSending to AgyPrimary
                OutboxDeliveryState.PENDING -> "${s.outboxPendingRetry} (${entry.attemptCount})" to AgyAmber
                OutboxDeliveryState.UNKNOWN_PENDING_RECONCILIATION -> s.outboxPendingReconcile to AgyAmber
                OutboxDeliveryState.FAILED -> "${s.outboxFailedPrefix} (${entry.lastError.orEmpty().take(24)})" to AgyRed
                OutboxDeliveryState.ACCEPTED -> s.outboxAccepted to AgyGreen
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(AgyBubble)
                    .border(1.dp, col.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(label, color = col, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text(entry.promptText, color = AgyBodyText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (entry.attachments.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            entry.attachments.take(4).forEach { att ->
                                val thumb = if (att.isImage && att.base64Data.isNotBlank()) {
                                    rememberDecodedThumbnail(att.base64Data, maxSidePx = 120)
                                } else null
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb,
                                        contentDescription = att.fileName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .border(1.dp, AgyBorder, RoundedCornerShape(6.dp))
                                    )
                                } else {
                                    Text(
                                        text = att.fileName,
                                        color = AgyMuted,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(AgySurface)
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                if (entry.deliveryState == OutboxDeliveryState.QUEUED_WAIT_IDLE) {
                    Text(
                        text = s.steerNowBtn,
                        color = AgyAmber,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onPromoteToSteer(entry.id) }.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                } else {
                    Text(
                        text = s.resendBtn,
                        color = AgyPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onRetry(entry.id) }.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        text = s.queueBtn,
                        color = AgyCyan,
                        fontSize = 11.5.sp,
                        modifier = Modifier.clickable { onMoveToQueue(entry.id) }.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = s.discardBtn,
                    color = AgyMuted,
                    fontSize = 11.5.sp,
                    modifier = Modifier.clickable { onDiscard(entry.id) }.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AgySurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerConversationRow(
    item: CascadeSummary,
    selected: Boolean,
    onClick: () -> Unit,
    onOpenMenu: () -> Unit
) {
    val s = LocalAppStrings.current
    val dotColor = when {
        item.waitingStepCount > 0 -> AgyAmber
        item.status == CascadeRunStatus.RUNNING || item.status == CascadeRunStatus.BUSY -> AgyPrimary
        item.status == CascadeRunStatus.CANCELING -> AgyAmber
        else -> AgySubMuted
    }
    val rowBg = if (selected) AgyPrimary.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(rowBg)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onOpenMenu
            )
            .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (item.pinned) {
                    Icon(Icons.Rounded.PushPin, contentDescription = null, tint = AgyPrimary, modifier = Modifier.size(12.dp))
                }
                if (item.isCloud) {
                    Text(
                        text = if (s.isEn) "Cloud" else "云",
                        color = AgyCyan,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(AgyCyan.copy(alpha = 0.16f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = item.title,
                    color = if (selected) AgyText else AgyBodyText,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val wsName = item.projectName.ifBlank {
                ProjectUtils.displayFolderName(item.workspaces.firstOrNull().orEmpty())
            }.takeIf { it.isNotBlank() }
            val meta = listOfNotNull(
                wsName,
                if (item.stepCount > 0) "${item.stepCount} ${if (item.stepCount == 1) s.stepUnit else s.stepsUnit}" else null,
                item.relativeTimeLabel.takeIf { it.isNotBlank() },
                if (item.waitingStepCount > 0) "${s.waitingTag}(${item.waitingStepCount})" else null,
                if (item.archived) s.archivedTag else null
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    color = if (item.waitingStepCount > 0) AgyAmber else AgyMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onOpenMenu, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Rounded.MoreVert, contentDescription = s.open, tint = AgySubMuted, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun TimelineItemView(
    item: TimelineItem,
    defaultCollapseProcess: Boolean,
    onRespondInteraction: (PendingInteraction, Boolean, String, String?, String?, List<String>, String?) -> Unit,
    onForkStep: (Int) -> Unit,
    onRequestRevertStep: (Int) -> Unit,
    onOpenLocalFile: (String) -> Unit,
    onOpenUserMedia: (UserMediaAttachment) -> Unit
) {
    val s = LocalAppStrings.current
    val clipboard = LocalClipboardManager.current

    when (item) {
        is TimelineItem.UserTurn -> {
            val mediaItems = item.step.userMedia
            val imageMedia = remember(mediaItems) { mediaItems.filter { it.isImage } }
            val fileMedia = remember(mediaItems) { mediaItems.filterNot { it.isImage } }
            val userText = item.step.userText.ifBlank {
                if (mediaItems.isEmpty()) item.step.title else ""
            }
            var copied by remember(item.key) { mutableStateOf(false) }
            LaunchedEffect(copied) {
                if (copied) {
                    delay(1_400L)
                    copied = false
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (imageMedia.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth(0.88f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        imageMedia.forEach { att ->
                            UserMediaThumbnailCard(
                                attachment = att,
                                singleItem = imageMedia.size == 1,
                                onClick = { onOpenUserMedia(att) }
                            )
                        }
                    }
                }
                if (fileMedia.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth(0.88f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        fileMedia.forEach { att ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AgyBubble)
                                    .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                                    .clickable { onOpenUserMedia(att) }
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.InsertDriveFile,
                                    contentDescription = att.resolvedTitle,
                                    tint = AgyPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = att.resolvedTitle,
                                    color = AgyBodyText,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 160.dp)
                                )
                            }
                        }
                    }
                }
                if (userText.isNotBlank()) {
                    Surface(
                        color = AgyBubble,
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.88f)
                            .border(
                                1.dp,
                                AgyBorder,
                                RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 4.dp)
                            )
                    ) {
                        SelectionContainer {
                            Text(
                                text = highlightPromptCapsules(userText),
                                color = AgyText,
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                clipboard.setText(AnnotatedString(userText))
                                copied = true
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = s.copy,
                            tint = if (copied) AgyGreen else AgySubMuted,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (copied) s.copied else s.copy, color = if (copied) AgyGreen else AgySubMuted, fontSize = 11.sp)
                    }
                }
            }
        }

        is TimelineItem.EvidenceGroup -> {
            val groupKey = item.steps.firstOrNull()?.index ?: item.id
            var expanded by remember(groupKey, defaultCollapseProcess) {
                mutableStateOf(!defaultCollapseProcess)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize()
                    .padding(vertical = 2.dp)
            ) {
                val label = when {
                    item.isRunning -> s.formatRunningStep(item.currentStepTitle, item.steps.size)
                    item.hasFailed -> s.formatExecutionFailed(item.steps.size)
                    else -> s.formatExecutedSummary(
                        item.steps.size,
                        item.filesChangedCount,
                        if (item.durationSec > 0) formatDurationLabel(item.durationSec) else ""
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 4.dp, vertical = 6.dp)
                ) {
                    if (item.isRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = AgyPrimary
                        )
                    } else {
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = if (item.hasFailed) AgyRed else AgyMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Text(
                        text = label,
                        color = when {
                            item.isRunning -> AgyPrimary
                            item.hasFailed -> AgyRed
                            else -> AgyMuted
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                AnimatedVisibility(visible = expanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        item.steps.forEach { step ->
                            EvidenceStepRow(
                                step = step,
                                defaultCollapseProcess = defaultCollapseProcess,
                                onOpenLocalFile = onOpenLocalFile
                            )
                        }
                    }
                }
            }
        }

        is TimelineItem.AssistantReply -> {
            val step = item.step
            var showThinking by remember(item.key, defaultCollapseProcess) { mutableStateOf(!defaultCollapseProcess) }
            var copiedReply by remember(item.key) { mutableStateOf(false) }
            LaunchedEffect(copiedReply) {
                if (copiedReply) {
                    delay(1_400L)
                    copiedReply = false
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (item.absorbedThinkingText.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AgySurface)
                            .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showThinking = !showThinking }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Psychology,
                                contentDescription = null,
                                tint = AgyMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            val durHint = if (item.thinkingDurationSec > 0) formatDurationLabel(item.thinkingDurationSec) else ""
                            Text(
                                text = s.formatThinkingHeader(durHint, item.absorbedThinkingText.length),
                                color = AgyMuted,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                if (showThinking) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = AgyMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        if (showThinking) {
                            Divider(color = AgySubtleDivider, thickness = 1.dp)
                            SelectionContainer {
                                Text(
                                    text = item.absorbedThinkingText,
                                    color = AgyMuted,
                                    fontSize = 12.5.sp,
                                    lineHeight = 19.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(AgySurfaceObsidian)
                                        .padding(12.dp)
                                )
                            }
                        }
                    }
                }

                if (step.responseText.isNotBlank()) {
                    AntigravityMarkdownView(
                        markdown = step.responseText,
                        onLocalFileClick = onOpenLocalFile
                    )
                } else if (step.isActive) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = AgyPrimary)
                        Text(text = s.generatingReply, color = AgyMuted, fontSize = 13.sp)
                    }
                }

                if (step.artifactUris.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        step.artifactUris.forEach { artUri ->
                            val shortName = artUri.removePrefix("file:///").replace('\\', '/').substringAfterLast('/')
                            Text(
                                text = "${s.previewArtifactPrefix} $shortName",
                                color = AgyViolet,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AgyViolet.copy(alpha = 0.14f))
                                    .border(1.dp, AgyViolet.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                    .clickable { onOpenLocalFile(artUri) }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (item.showFooter) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    clipboard.setText(AnnotatedString(step.responseText))
                                    copiedReply = true
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = if (copiedReply) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = s.copyFullText,
                                tint = if (copiedReply) AgyGreen else AgySubMuted,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (copiedReply) s.copiedFullText else s.copyFullText,
                                color = if (copiedReply) AgyGreen else AgySubMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        Text(
                            text = s.forkConversation,
                            color = AgySubMuted,
                            fontSize = 11.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onForkStep(step.index) }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onRequestRevertStep(step.index) }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Rounded.Restore, contentDescription = null, tint = AgySubMuted, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(s.revertHere, color = AgySubMuted, fontSize = 11.5.sp)
                        }
                    }
                }
            }
        }

        is TimelineItem.TaskCard -> {
            val step = item.step
            var expanded by remember(item.key, defaultCollapseProcess) { mutableStateOf(!defaultCollapseProcess && step.detailText.isNotBlank()) }
            val hasDetail = step.detailText.isNotBlank()
            Surface(
                color = AgyBubble,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                    .clickable(enabled = hasDetail) { expanded = !expanded }
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = AgyMuted,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = step.title.ifBlank { s.executionStageDefault },
                            color = AgyMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (expanded && hasDetail) {
                        SelectionContainer {
                            Text(text = step.detailText, color = AgyMuted, fontSize = 11.5.sp, lineHeight = 16.sp)
                        }
                    }
                }
            }
        }

        is TimelineItem.ErrorCard -> {
            val step = item.step
            Surface(
                color = AgyRed.copy(alpha = 0.085f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, AgyRed.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = AgyRed, modifier = Modifier.size(16.dp))
                    SelectionContainer {
                        Text(
                            text = step.errorText.ifBlank { step.detailText.ifBlank { s.executionErrorFallback } },
                            color = AgyRed,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }
        }

        is TimelineItem.ApprovalCard -> {
            val pi = item.step.pendingInteraction
            if (pi != null) {
                InteractionGateCard(interaction = pi, onRespond = onRespondInteraction)
            }
        }
    }
}

@Composable
private fun EvidenceStepRow(
    step: CascadeStepItem,
    defaultCollapseProcess: Boolean,
    onOpenLocalFile: (String) -> Unit
) {
    val s = LocalAppStrings.current
    var expanded by remember(step.index, defaultCollapseProcess) {
        mutableStateOf(!defaultCollapseProcess && step.exitCode != null && step.exitCode != 0)
    }
    val icon = when (step.kind) {
        StepKind.RUN_COMMAND -> Icons.Rounded.Terminal
        StepKind.CODE_ACTION, StepKind.WRITE_FILE -> Icons.Rounded.Edit
        StepKind.VIEW_FILE, StepKind.VIEW_CODE_ITEM -> Icons.Rounded.Description
        StepKind.LIST_DIR -> Icons.Rounded.Folder
        StepKind.GREP_SEARCH, StepKind.FIND_FILES -> Icons.Rounded.Search
        StepKind.READ_URL, StepKind.SEARCH_WEB -> Icons.Rounded.Language
        StepKind.MCP_TOOL, StepKind.GENERIC -> Icons.Rounded.Build
        else -> Icons.Rounded.Code
    }
    val hasExpandableDetail = step.commandOutput.isNotBlank() || step.detailText.isNotBlank() || step.errorText.isNotBlank()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = AgySurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = hasExpandableDetail) { expanded = !expanded }
            ) {
                Icon(icon, contentDescription = null, tint = AgyMuted, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(7.dp))
                val label = when {
                    step.kind == StepKind.RUN_COMMAND && step.commandLine.isNotBlank() -> "$ ${step.commandLine}"
                    step.filePath.isNotBlank() -> "${step.title} · ${step.filePath.removePrefix("file:///").substringAfterLast('/')}"
                    step.detailText.isNotBlank() -> "${step.title}: ${step.detailText.take(40)}"
                    else -> step.title
                }
                Text(
                    text = label,
                    color = AgyBodyText,
                    fontFamily = if (step.kind == StepKind.RUN_COMMAND) FontFamily.Monospace else FontFamily.SansSerif,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (step.additions > 0 || step.deletions > 0) {
                    Spacer(Modifier.width(6.dp))
                    if (step.additions > 0) {
                        Text("+${step.additions}", color = AgyGreen, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                    if (step.deletions > 0) {
                        Spacer(Modifier.width(4.dp))
                        Text("-${step.deletions}", color = AgyRed, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                if (step.filePath.isNotBlank() && (
                        step.kind == StepKind.WRITE_FILE ||
                            step.kind == StepKind.VIEW_FILE ||
                            step.kind == StepKind.CODE_ACTION ||
                            step.kind == StepKind.GENERATE_IMAGE
                        )
                ) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = s.previewLabel,
                        color = AgyViolet,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(AgyViolet.copy(alpha = 0.14f))
                            .clickable { onOpenLocalFile(step.filePath) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (step.exitCode != null) {
                    Spacer(Modifier.width(6.dp))
                    val c = if (step.exitCode == 0) AgyGreen else AgyRed
                    Text(
                        text = "exit ${step.exitCode}",
                        color = c,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            if (expanded && hasExpandableDetail) {
                val body = step.commandOutput.ifBlank { step.errorText.ifBlank { step.detailText } }
                if (body.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgyCodeBg)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(8.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                text = body,
                                color = AgyMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InteractionGateCard(
    interaction: PendingInteraction,
    onRespond: (PendingInteraction, Boolean, String, String?, String?, List<String>, String?) -> Unit
) {
    val s = LocalAppStrings.current
    val risk = remember(interaction) { ApprovalRiskClassifier.classifyInteraction(interaction) }
    val riskColor = when (risk.level) {
        ApprovalRiskLevel.LOW -> AgyGreen
        ApprovalRiskLevel.STANDARD -> AgyAmber
        ApprovalRiskLevel.HIGH -> AgyRed
    }
    val riskTitle = when (risk.level) {
        ApprovalRiskLevel.LOW -> "${s.riskLow} · ${risk.reason}"
        ApprovalRiskLevel.STANDARD -> risk.reason
        ApprovalRiskLevel.HIGH -> "${s.riskHigh} · ${risk.reason}"
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = AgyPopover,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, riskColor.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = riskTitle,
                    color = riskColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(riskColor.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            when (interaction) {
                is PendingInteraction.RunCommand -> {
                    var editedCmd by remember(interaction.stepIndex) {
                        mutableStateOf(interaction.proposedCommandLine)
                    }
                    Text(s.confirmRunCommandTitle, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    OutlinedTextField(
                        value = editedCmd,
                        onValueChange = { editedCmd = it },
                        textStyle = TextStyle(color = AgyText, fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AgyPrimary,
                            unfocusedBorderColor = AgyBorder,
                            focusedContainerColor = AgyCodeBg,
                            unfocusedContainerColor = AgyCodeBg
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onRespond(interaction, true, "PERMISSION_SCOPE_ONCE", editedCmd, null, emptyList(), null) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (risk.level == ApprovalRiskLevel.HIGH) AgyAmber else AgyGreen,
                                contentColor = AgyBg
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (risk.level == ApprovalRiskLevel.HIGH) s.confirmApproveHigh else s.allowExecution, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = { onRespond(interaction, false, "PERMISSION_SCOPE_ONCE", editedCmd, null, emptyList(), null) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(s.denyBtn, color = AgyRed, fontSize = 13.sp)
                        }
                    }
                }

                is PendingInteraction.FilePermission -> {
                    Text(
                        text = if (interaction.isDirectory) s.confirmAccessDir else s.confirmAccessFile,
                        color = AgyText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = interaction.absolutePathUri.removePrefix("file:///"),
                        color = AgyAmber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onRespond(interaction, true, "PERMISSION_SCOPE_ONCE", null, null, emptyList(), null) },
                            colors = ButtonDefaults.buttonColors(containerColor = AgyGreen, contentColor = AgyBg)
                        ) { Text(s.allowOnce, fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = { onRespond(interaction, true, "PERMISSION_SCOPE_CONVERSATION", null, null, emptyList(), null) }
                        ) { Text(s.allowConversation, color = AgyText, fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = { onRespond(interaction, false, "PERMISSION_SCOPE_ONCE", null, null, emptyList(), null) }
                        ) { Text(s.denyBtn, color = AgyRed, fontSize = 12.sp) }
                    }
                }

                is PendingInteraction.Permission -> {
                    Text(text = interaction.actionDescription, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    if (interaction.reason.isNotBlank()) {
                        Text(text = interaction.reason, color = AgyMuted, fontSize = 12.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onRespond(interaction, true, "PERMISSION_SCOPE_ONCE", null, null, emptyList(), null) },
                            colors = ButtonDefaults.buttonColors(containerColor = AgyGreen, contentColor = AgyBg)
                        ) { Text(s.allowOnce, fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = { onRespond(interaction, true, "PERMISSION_SCOPE_CONVERSATION", null, null, emptyList(), null) }
                        ) { Text(s.allowConversation, color = AgyText, fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = { onRespond(interaction, false, "PERMISSION_SCOPE_ONCE", null, null, emptyList(), null) }
                        ) { Text(s.denyBtn, color = AgyRed, fontSize = 12.sp) }
                    }
                }

                is PendingInteraction.Approval -> {
                    Text(text = interaction.description, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onRespond(interaction, true, "PERMISSION_SCOPE_ONCE", null, null, emptyList(), null) },
                            colors = ButtonDefaults.buttonColors(containerColor = AgyGreen, contentColor = AgyBg),
                            modifier = Modifier.weight(1f)
                        ) { Text(s.confirm, fontSize = 13.sp) }
                        OutlinedButton(
                            onClick = { onRespond(interaction, false, "PERMISSION_SCOPE_ONCE", null, null, emptyList(), null) },
                            modifier = Modifier.weight(1f)
                        ) { Text(s.denyBtn, color = AgyRed, fontSize = 13.sp) }
                    }
                }

                is PendingInteraction.AskQuestion -> {
                    val selectedMap = remember(interaction.stepIndex) { mutableStateMapOf<String, Boolean>() }
                    var customReply by remember(interaction.stepIndex) { mutableStateOf("") }
                    val anyMulti = interaction.questions.any { it.isMultiSelect }

                    interaction.questions.forEach { q ->
                        Text(text = q.question, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            q.options.forEach { opt ->
                                val isSel = selectedMap[opt.id] == true
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isSel) AgyPrimary.copy(alpha = 0.14f) else AgyBubble)
                                        .border(
                                            1.dp,
                                            if (isSel) AgyPrimary.copy(alpha = 0.65f) else AgyBorder,
                                            RoundedCornerShape(14.dp)
                                        )
                                        .clickable {
                                            if (q.isMultiSelect) {
                                                selectedMap[opt.id] = !isSel
                                            } else {
                                                onRespond(
                                                    interaction, true, "PERMISSION_SCOPE_ONCE",
                                                    null, opt.id, listOf(opt.id), null
                                                )
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (q.isMultiSelect) {
                                        Checkbox(
                                            checked = isSel,
                                            onCheckedChange = { selectedMap[opt.id] = it }
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(opt.label, color = AgyText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                            if (opt.isRecommended) {
                                                Text(
                                                    text = s.recommended,
                                                    color = AgyGreen,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(AgyGreen.copy(alpha = 0.16f))
                                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        if (opt.subtitle.isNotBlank()) {
                                            Text(opt.subtitle, color = AgyMuted, fontSize = 11.5.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = customReply,
                        onValueChange = { customReply = it },
                        placeholder = { Text(s.askAnswerPlaceholder, color = AgySubMuted, fontSize = 12.5.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val pickedIds = selectedMap.filterValues { it }.keys.toList()
                        if (anyMulti || customReply.isNotBlank()) {
                            Button(
                                onClick = {
                                    onRespond(
                                        interaction,
                                        true,
                                        "PERMISSION_SCOPE_ONCE",
                                        null,
                                        pickedIds.firstOrNull(),
                                        pickedIds,
                                        customReply.takeIf { it.isNotBlank() }
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(s.submitAnswer, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        OutlinedButton(
                            onClick = { onRespond(interaction, false, "PERMISSION_SCOPE_ONCE", null, null, emptyList(), null) }
                        ) {
                            Text(s.skipBtn, color = AgyMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

private fun highlightPromptCapsules(text: String): AnnotatedString {
    val tokenRegex = Regex("(?<!\\S)(@[A-Za-z0-9_./:-]+|/[A-Za-z0-9_:-]+)")
    return buildAnnotatedString {
        var idx = 0
        for (m in tokenRegex.findAll(text)) {
            if (m.range.first > idx) append(text.substring(idx, m.range.first))
            val color = if (m.value.startsWith("@")) AgyPrimary else AgyCyan
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.Medium)) {
                append(m.value)
            }
            idx = m.range.last + 1
        }
        if (idx < text.length) append(text.substring(idx))
    }
}

private class TimelineScrollTracker {
    var cascadeId: String? = null
    var settledBottom by mutableStateOf(false)
    var prevItems: List<TimelineItem> = emptyList()
    var anchorKey: String? = null
    var anchorFallbackStepIdx: Int? = null
    var anchorScrollOffset: Int = 0
    var wasAwayFromBottom: Boolean = false
    var autoPrefillCount: Int = 0

    fun resetForCascade(nextCascadeId: String?) {
        cascadeId = nextCascadeId
        settledBottom = false
        prevItems = emptyList()
        anchorKey = null
        anchorFallbackStepIdx = null
        anchorScrollOffset = 0
        wasAwayFromBottom = false
        autoPrefillCount = 0
    }
}

private data class TimelineObserverSnapshot(
    val settledBottom: Boolean,
    val firstIdx: Int,
    val firstOffset: Int,
    val canScrollBackward: Boolean,
    val isAwayFromBottom: Boolean,
    val earliestStepIndex: Int,
    val isLoadingOlder: Boolean,
    val itemCount: Int
)

private data class DrawerProjectGroup(
    val key: String,
    val title: String,
    val workspacePath: String,
    val workspaceUri: String,
    val isActiveWorkspace: Boolean,
    val items: List<CascadeSummary>,
    val latestUpdatedAtMs: Long
)

private fun formatDurationLabel(sec: Int): String {
    return if (sec < 60) "${sec}s" else "${sec / 60}m${sec % 60}s"
}

@Composable
private fun UsageSummaryStrip(
    usageSnapshot: UsageSnapshot,
    onOpenDetails: () -> Unit
) {
    if (!usageSnapshot.hasContextData) return
    val s = LocalAppStrings.current

    val ratio = (usageSnapshot.contextUsageRatio ?: 0f).coerceIn(0f, 1f)
    val ctxColor = when {
        ratio >= 0.85f -> AgyRed
        ratio >= 0.65f -> AgyAmber
        else -> AgyCyan
    }
    val pctText = usageSnapshot.contextUsageRatio?.let { "${(it * 100f).toInt()}%" }.orEmpty()
    val usedText = UsageFormatters.formatTokenCount(usageSnapshot.estimatedTokensUsed.toLong())
    val maxText = if (usageSnapshot.maxContextTokens > 0) {
        " / ${UsageFormatters.formatTokenCount(usageSnapshot.maxContextTokens.toLong())}"
    } else ""

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(AgySurface)
                .clickable(onClick = onOpenDetails)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = s.formatContextBar(pctText, usedText, maxText, usageSnapshot.estimatedAfterCompaction),
                color = ctxColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (usageSnapshot.contextUsageRatio != null) {
                LinearProgressIndicator(
                    progress = ratio,
                    color = ctxColor,
                    trackColor = AgyBubble,
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.detailLabel, color = AgyMuted, fontSize = 10.5.sp)
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = s.contextWindowTitle,
                    tint = AgyMuted,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Divider(color = AgySubtleDivider, thickness = 1.dp)
    }
}

@Composable
private fun UsageMetricChip(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = text,
        color = color,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.13f))
            .border(1.dp, color.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UsageDetailSheet(
    activeModel: ModelOption?,
    models: List<ModelOption>,
    selectedModelEnum: String,
    usageSnapshot: UsageSnapshot,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onDismiss: () -> Unit
) {
    val quotaPools = remember(usageSnapshot.quotaBuckets, models) {
        usageSnapshot.summarizeQuotaPools(models)
    }
    val activePoolKind = remember(activeModel, selectedModelEnum) {
        activeModel?.let { UsageFormatters.classifyModelPool(it.label, it.modelEnum, it.id) }
    }
    val s = LocalAppStrings.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = AgySurfaceObsidian
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(s.usageDetailTitle, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    if (usageSnapshot.planName.isNotBlank() || usageSnapshot.availableCredits != null) {
                        val info = buildString {
                            if (usageSnapshot.planName.isNotBlank()) append(usageSnapshot.planName)
                            usageSnapshot.availableCredits?.let {
                                if (isNotEmpty()) append(" · ")
                                append(s.availableCreditsPrefix).append(" ").append(it)
                            }
                        }
                        Text(info, color = AgyPrimary, fontSize = 12.sp)
                    }
                }
                OutlinedButton(onClick = onRefresh, enabled = !isRefreshing) {
                    if (isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = AgyPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text(s.refreshing, color = AgyPrimary, fontSize = 12.sp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = AgyPrimary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(s.refresh, color = AgyPrimary, fontSize = 12.sp)
                    }
                }
            }

            // 1. Live session context window + token/credit consumption
            Surface(
                color = AgySurface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(s.sessionConsumptionTitle, color = AgyText, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
                    if (usageSnapshot.hasContextData) {
                        val ratio = usageSnapshot.contextUsageRatio ?: 0f
                        val ctxColor = when {
                            ratio >= 0.85f -> AgyRed
                            ratio >= 0.65f -> AgyAmber
                            else -> AgyCyan
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${s.contextWindowTitle} ${UsageFormatters.formatTokenCount(usageSnapshot.estimatedTokensUsed.toLong())} / ${UsageFormatters.formatTokenCount(usageSnapshot.maxContextTokens.toLong())}",
                                color = ctxColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (usageSnapshot.estimatedAfterCompaction) "${(ratio * 100f).toInt()}% (${s.compressedEstTag})" else "${(ratio * 100f).toInt()}%",
                                color = AgyMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        LinearProgressIndicator(
                            progress = ratio.coerceIn(0f, 1f),
                            color = ctxColor,
                            trackColor = AgyBubble,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        if (usageSnapshot.tokenBreakdownSummary.isNotBlank()) {
                            Text(
                                text = "${s.distributionPrefix} ${usageSnapshot.tokenBreakdownSummary}",
                                color = AgyMuted,
                                fontSize = 11.sp
                            )
                        }
                    }

                    if (usageSnapshot.hasSessionCostOrCredits) {
                        Divider(color = AgySubtleDivider, thickness = 1.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (usageSnapshot.inputTokens > 0L) {
                                UsageMetricChip("${s.tokenInput} ${UsageFormatters.formatTokenCount(usageSnapshot.inputTokens)}", AgyPrimary)
                            }
                            if (usageSnapshot.cacheReadTokens > 0L) {
                                UsageMetricChip("${s.tokenCache} ${UsageFormatters.formatTokenCount(usageSnapshot.cacheReadTokens)}", AgyGreen)
                            }
                            if (usageSnapshot.outputTokens > 0L) {
                                UsageMetricChip("${s.tokenOutput} ${UsageFormatters.formatTokenCount(usageSnapshot.outputTokens)}", AgyCyan)
                            }
                            if (usageSnapshot.thinkingTokens > 0L) {
                                UsageMetricChip("${s.tokenThinking} ${UsageFormatters.formatTokenCount(usageSnapshot.thinkingTokens)}", AgyViolet)
                            }
                        }
                        val metaLine = buildList {
                            if (usageSnapshot.generationCount > 0) add("${s.generationRoundsPrefix} ${usageSnapshot.generationCount}")
                            if (usageSnapshot.totalConsumedCredits > 0L) add("Credits: ${usageSnapshot.totalConsumedCredits}")
                            usageSnapshot.estimatedCostUsd?.takeIf { it > 0.0 }?.let {
                                add("${s.estimatedCostPrefix} $${String.format(Locale.US, "%.4f", it)}")
                            }
                            if (usageSnapshot.activePricingModelName.isNotBlank()) add(usageSnapshot.activePricingModelName)
                        }.joinToString(" · ")
                        if (metaLine.isNotBlank()) {
                            Text(metaLine, color = AgyMuted, fontSize = 11.sp)
                        }
                    }

                    if (!usageSnapshot.hasContextData && !usageSnapshot.hasSessionCostOrCredits) {
                        Text(
                            text = s.noSessionUsageYet,
                            color = AgySubMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }

            // 2. Simplified 2 Shared Quota Pools (Gemini & Claude/Codex -> Weekly + 5-hour)
            Surface(
                color = AgySurface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(s.sharedQuotaPoolsTitle, color = AgyText, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
                        Text(
                            text = s.sharedQuotaPoolsDesc,
                            color = AgySubMuted,
                            fontSize = 11.sp
                        )
                    }
                    if (usageSnapshot.quotaSummaryDescription.isNotBlank()) {
                        Text(usageSnapshot.quotaSummaryDescription, color = AgyMuted, fontSize = 11.5.sp)
                    }
                    if (quotaPools.isEmpty()) {
                        Text(
                            text = s.noQuotaDataYet,
                            color = AgySubMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        quotaPools.forEach { pool ->
                            val isActivePool = pool.kind == activePoolKind
                            QuotaPoolCard(pool = pool, isActivePool = isActivePool)
                        }
                    }
                    if (usageSnapshot.quotaFetchNote.isNotBlank()) {
                        Text(
                            text = "${s.quotaDiagPrefix} ${usageSnapshot.quotaFetchNote}",
                            color = AgyAmber,
                            fontSize = 11.sp
                        )
                    }
                    if (models.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onOpenModelPicker,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = s.formatSwitchModelCurrent(UsageFormatters.conciseModelLabel(activeModel?.label.orEmpty())),
                                color = AgyPrimary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun QuotaPoolCard(
    pool: QuotaPoolSummary,
    isActivePool: Boolean
) {
    val s = LocalAppStrings.current
    Surface(
        color = if (isActivePool) AgyPrimary.copy(alpha = 0.08f) else AgyBg,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                if (isActivePool) AgyPrimary.copy(alpha = 0.45f) else AgyBorder,
                RoundedCornerShape(10.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = pool.title,
                    color = AgyText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp
                )
                if (isActivePool) {
                    Text(
                        text = s.currentPoolTag,
                        color = AgyPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(AgyPrimary.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            QuotaWindowRow(title = s.quota5hTitle, slot = pool.fiveHour)
            QuotaWindowRow(title = s.quotaWeeklyTitle, slot = pool.weekly)
        }
    }
}

@Composable
private fun QuotaWindowRow(
    title: String,
    slot: QuotaWindowSlot?
) {
    val s = LocalAppStrings.current
    val frac = slot?.remainingFraction
    val barColor = when {
        frac == null -> AgySubMuted
        frac > 0.4 -> AgyGreen
        frac > 0.15 -> AgyAmber
        else -> AgyRed
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = title, color = AgyMuted, fontSize = 12.sp)
            val rightText = if (slot != null && slot.isReported) {
                val resetFormatted = UsageFormatters.formatResetWithClockTime(slot.resetTime)
                buildList {
                    frac?.let { add(UsageFormatters.formatPercent(it)) }
                    slot.remainingAmount?.let { add(if (s.isEn) "Left $it" else "余 $it") }
                    when {
                        resetFormatted.isNotBlank() -> add(resetFormatted)
                        frac != null && frac >= 0.999 -> add(s.quotaFullWait)
                    }
                }.joinToString(" · ")
            } else {
                s.quotaUnreported
            }
            Text(
                text = rightText,
                color = if (slot != null && slot.isReported) barColor else AgySubMuted,
                fontSize = 11.5.sp,
                fontWeight = if (slot != null && slot.isReported) FontWeight.Medium else FontWeight.Normal
            )
        }
        if (frac != null) {
            LinearProgressIndicator(
                progress = frac.toFloat().coerceIn(0f, 1f),
                color = barColor,
                trackColor = AgyBubble,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        }
    }
}

@Composable
private fun RightToolsDrawerContent(
    hostName: String,
    transportKind: TransportKind,
    meshStatusMessage: String,
    activeAccountEmail: String,
    savedAccountCount: Int,
    activeModel: ModelOption?,
    models: List<ModelOption>,
    usageSnapshot: UsageSnapshot,
    artifactCount: Int,
    isRefreshingUsage: Boolean,
    onClose: () -> Unit,
    onOpenDiff: () -> Unit,
    onOpenArtifacts: () -> Unit,
    onOpenTerminal: () -> Unit = {},
    onOpenLocalhostPreview: () -> Unit = {},
    onOpenLogs: () -> Unit,
    onOpenUsage: () -> Unit,
    onRefreshUsage: () -> Unit,
    onReconnect: () -> Unit,
    onSwitchAccount: () -> Unit
) {
    val s = LocalAppStrings.current
    val quotaPools = remember(usageSnapshot.quotaBuckets, models) {
        usageSnapshot.summarizeQuotaPools(models)
    }
    val (tLabel, tColor) = when (transportKind) {
        TransportKind.WEBRTC_MESH -> s.transportP2p to AgyGreen
        TransportKind.HTTP2_RELAY -> s.transportHttp2 to AgyPrimary
        TransportKind.CONNECTING -> s.transportConnecting to AgyAmber
        TransportKind.DISCONNECTED -> s.transportDisconnected to AgyRed
    }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(s.workspaceToolsTitle, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(tColor)
                    )
                    Text(
                        text = "$hostName · $tLabel",
                        color = tColor,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = s.close, tint = AgyMuted, modifier = Modifier.size(18.dp))
            }
        }

        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            RightToolActionCard(
                icon = Icons.Rounded.Code,
                iconTint = AgyGreen,
                title = s.diffToolTitle,
                subtitle = s.diffToolSubtitle,
                badgeText = s.inspect,
                onClick = onOpenDiff
            )

            RightToolActionCard(
                icon = Icons.Rounded.Description,
                iconTint = AgyViolet,
                title = s.artifactToolTitle,
                subtitle = s.artifactToolSubtitle,
                badgeText = if (artifactCount > 0) "$artifactCount" else s.open,
                onClick = onOpenArtifacts
            )

            RightToolActionCard(
                icon = Icons.Rounded.Terminal,
                iconTint = AgyAmber,
                title = s.remoteTerminalTitle,
                subtitle = s.remoteTerminalSubtitle,
                badgeText = s.open,
                onClick = onOpenTerminal
            )

            RightToolActionCard(
                icon = Icons.Rounded.Public,
                iconTint = AgyPrimary,
                title = s.localhostPreviewTitle,
                subtitle = s.localhostPreviewSubtitle,
                badgeText = s.open,
                onClick = onOpenLocalhostPreview
            )

            RightToolActionCard(
                icon = Icons.Rounded.Terminal,
                iconTint = AgyCyan,
                title = s.logsToolTitle,
                subtitle = s.logsToolSubtitle,
                badgeText = s.exportLabel,
                onClick = onOpenLogs
            )

            // Quick Quota overview card (2 pools -> 5h & Weekly)
            Surface(
                color = AgySurface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenUsage)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = AgyPrimary, modifier = Modifier.size(16.dp))
                            Text(s.sharedQuotaUsageTitle, color = AgyText, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            IconButton(onClick = onRefreshUsage, enabled = !isRefreshingUsage, modifier = Modifier.size(24.dp)) {
                                if (isRefreshingUsage) {
                                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp, color = AgyPrimary)
                                } else {
                                    Icon(Icons.Rounded.Refresh, contentDescription = s.refresh, tint = AgyMuted, modifier = Modifier.size(14.dp))
                                }
                            }
                            Text("${s.detailLabel} >", color = AgyPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }

                    val activePoolKindDrawer = activeModel?.let {
                        UsageFormatters.classifyModelPool(it.label, it.modelEnum, it.id)
                    }
                    if (quotaPools.isEmpty()) {
                        Text(
                            text = activeModel?.remainingFraction?.let { s.formatRemainingQuotaHint(UsageFormatters.formatPercent(it)) }
                                ?: s.clickForQuotaDetails,
                            color = AgySubMuted,
                            fontSize = 11.5.sp
                        )
                    } else {
                        quotaPools.forEach { pool ->
                            val isActivePool = pool.kind == activePoolKindDrawer
                            Surface(
                                color = if (isActivePool) AgyPrimary.copy(alpha = 0.08f) else AgyBg,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        1.dp,
                                        if (isActivePool) AgyPrimary.copy(alpha = 0.45f) else AgySubtleDivider,
                                        RoundedCornerShape(10.dp)
                                    )
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = pool.title,
                                            color = AgyText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (isActivePool) {
                                            Text(
                                                text = s.currentPoolTag,
                                                color = AgyPrimary,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(AgyPrimary.copy(alpha = 0.16f))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    QuotaWindowRow(title = s.quota5hTitle, slot = pool.fiveHour)
                                    QuotaWindowRow(title = s.quotaWeeklyTitle, slot = pool.weekly)
                                }
                            }
                        }
                    }

                    if (usageSnapshot.hasContextData) {
                        val ratio = (usageSnapshot.contextUsageRatio ?: 0f).coerceIn(0f, 1f)
                        val ctxColor = when {
                            ratio < 0.65f -> AgyPrimary
                            ratio < 0.85f -> AgyAmber
                            else -> AgyRed
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(s.contextWindowTitle, color = AgyMuted, fontSize = 11.5.sp)
                                Text(
                                    text = "${(ratio * 100f).toInt()}% (${UsageFormatters.formatTokenCount(usageSnapshot.estimatedTokensUsed.toLong())})",
                                    color = ctxColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            LinearProgressIndicator(
                                progress = ratio,
                                color = ctxColor,
                                trackColor = AgyBubble,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                        }
                    }
                }
            }

            if (meshStatusMessage.isNotBlank()) {
                Surface(
                    color = AgyBg,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, AgySubtleDivider, RoundedCornerShape(10.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = meshStatusMessage,
                            color = AgySubMuted,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onReconnect) {
                            Text(s.reconnect, color = AgyPrimary, fontSize = 11.5.sp)
                        }
                    }
                }
            }
        }

        Divider(color = AgySubtleDivider, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onSwitchAccount)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${s.currentAccountPrefix} ${activeAccountEmail.ifBlank { s.notSignedIn }}",
                color = AgyText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${s.switchLabel} ($savedAccountCount)",
                color = AgyPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun RightToolActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: androidx.compose.ui.graphics.Color,
    title: String,
    subtitle: String,
    badgeText: String,
    onClick: () -> Unit
) {
    Surface(
        color = AgySurface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(iconTint.copy(alpha = 0.14f))
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = AgyText, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                Text(subtitle, color = AgyMuted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(
                text = badgeText,
                color = iconTint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(iconTint.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupedModelPickerSheet(
    models: List<ModelOption>,
    selectedModelEnum: String,
    activeModelOption: ModelOption?,
    usageSnapshot: UsageSnapshot,
    orchestratorOptions: OrchestratorOptions,
    isRefreshingUsage: Boolean,
    onRefreshUsage: () -> Unit,
    onSelectModel: (String) -> Unit,
    onUpdateOrchestratorOptions: (OrchestratorOptions) -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalAppStrings.current
    val groupedEntries = remember(models) { ModelCatalogGrouper.groupModels(models) }
    val quotaPools = remember(usageSnapshot.quotaBuckets, models) {
        usageSnapshot.summarizeQuotaPools(models)
    }
    val activeGroup = remember(groupedEntries, selectedModelEnum, activeModelOption) {
        groupedEntries.firstOrNull { g ->
            g.variants.any { it.model.modelEnum == selectedModelEnum }
        } ?: groupedEntries.firstOrNull { g ->
            g.variants.any { it.model == activeModelOption }
        } ?: groupedEntries.firstOrNull()
    }
    val activeVariant = remember(activeGroup, selectedModelEnum) {
        activeGroup?.variants?.firstOrNull { it.model.modelEnum == selectedModelEnum }
            ?: activeGroup?.variants?.firstOrNull()
    }
    val availableCategories = remember(groupedEntries) {
        groupedEntries.map { it.category }.distinct()
    }
    var selectedCategory by remember(groupedEntries) {
        mutableStateOf<ModelFamilyCategory?>(activeGroup?.category ?: availableCategories.firstOrNull())
    }
    val visibleEntries = remember(groupedEntries, selectedCategory) {
        val cat = selectedCategory
        if (cat == null) groupedEntries else groupedEntries.filter { it.category == cat }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = AgySurfaceObsidian
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(s.modelPickerTitle, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(
                        text = s.formatModelCatalogMeta(groupedEntries.size, models.size),
                        color = AgySubMuted,
                        fontSize = 11.sp
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(onClick = onRefreshUsage, enabled = !isRefreshingUsage) {
                        Text(
                            text = if (isRefreshingUsage) s.refreshing else s.refreshQuota,
                            color = AgyCyan,
                            fontSize = 12.sp
                        )
                    }
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(s.done, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (availableCategories.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    availableCategories.forEach { cat ->
                        val isCatSel = selectedCategory == cat
                        val poolPct = quotaPools.firstOrNull { it.kind == cat.poolKind }
                            ?.primarySlot?.remainingFraction?.let { UsageFormatters.formatPercent(it) }
                        val catTitle = cat.localizedTitle
                        val tabTitle = if (poolPct != null) "$catTitle · $poolPct" else catTitle
                        Text(
                            text = tabTitle,
                            color = if (isCatSel) AgyBg else AgyText,
                            fontSize = 12.sp,
                            fontWeight = if (isCatSel) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isCatSel) AgyPrimary else AgySurface)
                                .border(1.dp, if (isCatSel) AgyPrimary else AgyBorder, RoundedCornerShape(10.dp))
                                .clickable { selectedCategory = cat }
                                .padding(horizontal = 11.dp, vertical = 6.dp)
                        )
                    }
                    if (availableCategories.size > 1) {
                        val isAllSel = selectedCategory == null
                        Text(
                            text = s.formatAllCount(groupedEntries.size),
                            color = if (isAllSel) AgyBg else AgyMuted,
                            fontSize = 12.sp,
                            fontWeight = if (isAllSel) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isAllSel) AgyPrimary else AgySurface)
                                .border(1.dp, if (isAllSel) AgyPrimary else AgyBorder, RoundedCornerShape(10.dp))
                                .clickable { selectedCategory = null }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            val focusPoolKind = selectedCategory?.poolKind ?: activeGroup?.category?.poolKind
            val focusPool = focusPoolKind?.let { k -> quotaPools.firstOrNull { it.kind == k } }
            if (focusPool != null && focusPool.hasAnyData) {
                Surface(
                    color = AgyBg,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, AgySubtleDivider, RoundedCornerShape(10.dp))
                ) {
                    val label5h = if (s.isEn) "5h" else "5小时"
                    val labelWeekly = if (s.isEn) "Weekly" else "周"
                    val f5 = focusPool.fiveHour?.let { slot ->
                        val p = UsageFormatters.formatPercent(slot.remainingFraction)
                        val r = UsageFormatters.formatResetWithClockTime(slot.resetTime)
                        if (r.isNotBlank()) "$label5h $p · $r" else "$label5h $p"
                    } ?: "$label5h ${s.quotaUnreported}"
                    val fw = focusPool.weekly?.let { slot ->
                        val p = UsageFormatters.formatPercent(slot.remainingFraction)
                        val r = UsageFormatters.formatResetWithClockTime(slot.resetTime)
                        if (r.isNotBlank()) "$labelWeekly $p · $r" else "$labelWeekly $p"
                    } ?: "$labelWeekly ${s.quotaUnreported}"
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "${focusPool.title} ${s.quotaSharedLabel}",
                            color = AgyMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "$f5  |  $fw",
                            color = AgyCyan,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                var lastHeaderCat: ModelFamilyCategory? = null
                visibleEntries.forEach { entry ->
                    if (selectedCategory == null && entry.category != lastHeaderCat) {
                        lastHeaderCat = entry.category
                        Text(
                            text = entry.category.localizedTitle,
                            color = AgyCyan,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                        )
                    }
                    val isGroupSel = entry.key == activeGroup?.key
                    Surface(
                        color = if (isGroupSel) AgyPrimary.copy(alpha = 0.14f) else AgySurface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                if (isGroupSel) AgyPrimary.copy(alpha = 0.65f) else AgyBorder,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable {
                                val nextOpt = ModelCatalogGrouper.pickMatchingVariant(
                                    targetGroup = entry,
                                    preferredTierRank = activeVariant?.rank
                                )
                                onSelectModel(nextOpt.modelEnum)
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = entry.baseName,
                                        color = AgyText,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp
                                    )
                                    if (entry.isRecommended) {
                                        Text(
                                            text = s.recommended,
                                            color = AgyGreen,
                                            fontSize = 10.sp,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(AgyGreen.copy(alpha = 0.15f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                    if (entry.hasThinkingChoices) {
                                        Text(
                                            text = s.formatVariantCountBadge(entry.variants.size),
                                            color = AgyViolet,
                                            fontSize = 10.sp,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(AgyViolet.copy(alpha = 0.14f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                if (entry.description.isNotBlank()) {
                                    Text(
                                        text = entry.description,
                                        color = AgyMuted,
                                        fontSize = 11.5.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (isGroupSel) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = AgyPrimary)
                            }
                        }
                    }
                }
            }

            if (activeGroup != null) {
                Surface(
                    color = AgySurface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, AgyViolet.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Psychology,
                                    contentDescription = null,
                                    tint = AgyViolet,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "${s.thinkingLevelLabel} · ${activeGroup.baseName}",
                                    color = AgyText,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp
                                )
                            }
                            if (!activeGroup.hasThinkingChoices) {
                                Text(s.fixedConfigTag, color = AgySubMuted, fontSize = 11.sp)
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            activeGroup.variants.forEach { variant ->
                                val isVarSel = variant.model.modelEnum == selectedModelEnum ||
                                    (selectedModelEnum.isBlank() && variant == activeVariant)
                                val mult = variant.model.creditMultiplier?.let {
                                    if (it != 1.0) " · ${String.format(Locale.US, "%.1fx", it)}" else ""
                                }.orEmpty()
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isVarSel) AgyViolet.copy(alpha = 0.22f) else AgyBg)
                                        .border(
                                            1.dp,
                                            if (isVarSel) AgyViolet else AgyBorder,
                                            RoundedCornerShape(10.dp)
                                        )
                                        .clickable { onSelectModel(variant.model.modelEnum) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    if (isVarSel) {
                                        Icon(
                                            Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = AgyViolet,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                    Text(
                                        text = "${variant.tierLabel}$mult",
                                        color = if (isVarSel) AgyText else AgyMuted,
                                        fontSize = 12.sp,
                                        fontWeight = if (isVarSel) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val isOrchestratorActive = remember(activeVariant, selectedModelEnum, selectedCategory, models) {
                ModelCatalogGrouper.isOrchestratorModel(activeVariant?.model) ||
                    ModelCatalogGrouper.isOrchestratorModelEnum(selectedModelEnum, models) ||
                    selectedCategory == ModelFamilyCategory.ORCHESTRATOR
            }
            var showPlannerConfig by remember(isOrchestratorActive) {
                mutableStateOf(isOrchestratorActive || orchestratorOptions.hasCustomOverrides())
            }
            var showExecModelMenu by remember { mutableStateOf(false) }
            val executorCandidates = remember(models) {
                models.filterNot { ModelCatalogGrouper.isOrchestratorModel(it) }
            }

            Surface(
                color = AgySurface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        if (isOrchestratorActive || orchestratorOptions.hasCustomOverrides()) {
                            AgyViolet.copy(alpha = 0.45f)
                        } else {
                            AgyBorder
                        },
                        RoundedCornerShape(12.dp)
                    )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showPlannerConfig = !showPlannerConfig },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = if (isOrchestratorActive) AgyViolet else AgyCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Column {
                                Text(
                                    text = if (isOrchestratorActive) s.orchestratorPanelTitle else s.plannerPanelTitle,
                                    color = AgyText,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = orchestratorOptions.summaryBadge(models),
                                    color = AgyMuted,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (orchestratorOptions.hasCustomOverrides()) {
                                Text(
                                    text = s.reset,
                                    color = AgyCyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onUpdateOrchestratorOptions(OrchestratorOptions()) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Icon(
                                imageVector = if (showPlannerConfig) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = AgyMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (showPlannerConfig) {
                        Divider(color = AgySubtleDivider, thickness = 1.dp)

                        // 1. Execution Model selector (planExecuteConfig.executionModel)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(s.execModelLabel, color = AgyMuted, fontSize = 11.5.sp)
                            Box {
                                val execLabel = if (orchestratorOptions.executionModelEnum.isBlank()) {
                                    s.autoSelectModel
                                } else {
                                    executorCandidates.firstOrNull {
                                        it.modelEnum == orchestratorOptions.executionModelEnum
                                    }?.label ?: orchestratorOptions.executionModelEnum
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(AgyBg)
                                        .border(1.dp, AgyBorder, RoundedCornerShape(8.dp))
                                        .clickable { showExecModelMenu = true }
                                        .padding(horizontal = 9.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = execLabel,
                                        color = AgyText,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.heightIn(max = 20.dp)
                                    )
                                    Icon(
                                        Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        tint = AgyMuted,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showExecModelMenu,
                                    onDismissRequest = { showExecModelMenu = false },
                                    modifier = Modifier
                                        .background(AgyPopover)
                                        .heightIn(max = 260.dp)
                                ) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                s.autoSelectModel,
                                                color = if (orchestratorOptions.executionModelEnum.isBlank()) AgyPrimary else AgyText,
                                                fontSize = 12.sp
                                            )
                                        },
                                        trailingIcon = {
                                            if (orchestratorOptions.executionModelEnum.isBlank()) {
                                                Icon(Icons.Rounded.Check, contentDescription = null, tint = AgyPrimary, modifier = Modifier.size(14.dp))
                                            }
                                        },
                                        onClick = {
                                            onUpdateOrchestratorOptions(orchestratorOptions.copy(executionModelEnum = ""))
                                            showExecModelMenu = false
                                        }
                                    )
                                    executorCandidates.forEach { cand ->
                                        val isSel = cand.modelEnum == orchestratorOptions.executionModelEnum
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    cand.label,
                                                    color = if (isSel) AgyPrimary else AgyText,
                                                    fontSize = 12.sp
                                                )
                                            },
                                            trailingIcon = {
                                                if (isSel) {
                                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = AgyPrimary, modifier = Modifier.size(14.dp))
                                                }
                                            },
                                            onClick = {
                                                onUpdateOrchestratorOptions(orchestratorOptions.copy(executionModelEnum = cand.modelEnum))
                                                showExecModelMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // 2. Planner Mode: Agent Execution vs Read-Only Planning
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val isAgentSel = !orchestratorOptions.readOnlyPlanMode
                            Text(
                                text = s.plannerAgentMode,
                                color = if (isAgentSel) AgyGreen else AgyMuted,
                                fontSize = 11.5.sp,
                                fontWeight = if (isAgentSel) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isAgentSel) AgyGreen.copy(alpha = 0.14f) else AgyBg)
                                    .border(1.dp, if (isAgentSel) AgyGreen.copy(alpha = 0.45f) else AgyBorder, RoundedCornerShape(8.dp))
                                    .clickable {
                                        onUpdateOrchestratorOptions(
                                            orchestratorOptions.copy(readOnlyPlanMode = false, agenticMode = true)
                                        )
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                            val isRoSel = orchestratorOptions.readOnlyPlanMode
                            Text(
                                text = s.plannerReadOnlyMode,
                                color = if (isRoSel) AgyAmber else AgyMuted,
                                fontSize = 11.5.sp,
                                fontWeight = if (isRoSel) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isRoSel) AgyAmber.copy(alpha = 0.14f) else AgyBg)
                                    .border(1.dp, if (isRoSel) AgyAmber.copy(alpha = 0.45f) else AgyBorder, RoundedCornerShape(8.dp))
                                    .clickable {
                                        onUpdateOrchestratorOptions(
                                            orchestratorOptions.copy(readOnlyPlanMode = true, agenticMode = false)
                                        )
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }

                        // 3. Autonomous & AI Credits switches
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val autoOn = orchestratorOptions.autonomous && !orchestratorOptions.readOnlyPlanMode
                            Text(
                                text = if (autoOn) s.autonomousOnChip else s.autonomousOffChip,
                                color = if (autoOn) AgyCyan else AgyMuted,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (autoOn) AgyCyan.copy(alpha = 0.13f) else AgyBg)
                                    .border(1.dp, if (autoOn) AgyCyan.copy(alpha = 0.4f) else AgyBorder, RoundedCornerShape(8.dp))
                                    .clickable {
                                        onUpdateOrchestratorOptions(
                                            orchestratorOptions.copy(autonomous = !orchestratorOptions.autonomous)
                                        )
                                    }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                            Text(
                                text = if (orchestratorOptions.useAiCredits) s.creditsOnChip else s.creditsOffChip,
                                color = if (orchestratorOptions.useAiCredits) AgyViolet else AgyMuted,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (orchestratorOptions.useAiCredits) AgyViolet.copy(alpha = 0.13f) else AgyBg)
                                    .border(1.dp, if (orchestratorOptions.useAiCredits) AgyViolet.copy(alpha = 0.4f) else AgyBorder, RoundedCornerShape(8.dp))
                                    .clickable {
                                        onUpdateOrchestratorOptions(
                                            orchestratorOptions.copy(useAiCredits = !orchestratorOptions.useAiCredits)
                                        )
                                    }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                            listOf("" to s.langChipAuto, "zh-CN" to s.langChipZh, "en" to s.langChipEn).forEach { (code, label) ->
                                val langSel = orchestratorOptions.responseLanguage == code
                                Text(
                                    text = label,
                                    color = if (langSel) AgyPrimary else AgyMuted,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (langSel) AgyPrimary.copy(alpha = 0.13f) else AgyBg)
                                        .border(1.dp, if (langSel) AgyPrimary.copy(alpha = 0.4f) else AgyBorder, RoundedCornerShape(8.dp))
                                        .clickable {
                                            onUpdateOrchestratorOptions(
                                                orchestratorOptions.copy(responseLanguage = code)
                                            )
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}

private object UserThumbBitmapCache {
    private val cache = LruCache<String, ImageBitmap>(48)

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, bitmap: ImageBitmap) {
        synchronized(cache) {
            cache.put(key, bitmap)
        }
    }
}

@Composable
private fun rememberDecodedThumbnail(
    base64: String,
    maxSidePx: Int = 360
): ImageBitmap? {
    val cleanKey = remember(base64, maxSidePx) {
        if (base64.isBlank()) "" else "${maxSidePx}:${base64.length}:${base64.hashCode()}"
    }
    val initial = remember(cleanKey) {
        if (cleanKey.isBlank()) null else UserThumbBitmapCache.get(cleanKey)
    }
    val decoded by produceState(initialValue = initial, key1 = cleanKey) {
        if (cleanKey.isBlank()) {
            value = null
            return@produceState
        }
        val cached = UserThumbBitmapCache.get(cleanKey)
        if (cached != null) {
            value = cached
            return@produceState
        }
        val bmp = withContext(Dispatchers.Default) {
            runCatching {
                val cleanB64 = base64.substringAfter("base64,", base64).trim()
                val raw = Base64.decode(cleanB64, Base64.DEFAULT)
                if (raw.isEmpty()) return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > maxSidePx * 2 ||
                    bounds.outHeight / sample > maxSidePx * 2
                ) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)?.asImageBitmap()
            }.getOrNull()
        }
        if (bmp != null) {
            UserThumbBitmapCache.put(cleanKey, bmp)
        }
        value = bmp
    }
    return decoded
}

@Composable
private fun UserMediaThumbnailCard(
    attachment: UserMediaAttachment,
    singleItem: Boolean,
    onClick: () -> Unit
) {
    val b64 = attachment.previewBase64
    val thumbBmp = rememberDecodedThumbnail(b64, maxSidePx = 360)
    val canOpen = b64.isNotBlank() || attachment.remoteUri.isNotBlank()
    val cardHeight = if (singleItem) 124.dp else 96.dp
    val cardWidth = if (singleItem) {
        if (thumbBmp != null && thumbBmp.height > 0) {
            val ratio = thumbBmp.width.toFloat() / thumbBmp.height.toFloat()
            (124f * ratio).coerceIn(84f, 210f).dp
        } else {
            116.dp
        }
    } else {
        96.dp
    }

    Box(
        modifier = Modifier
            .width(cardWidth)
            .height(cardHeight)
            .clip(RoundedCornerShape(14.dp))
            .background(AgyBubble)
            .border(1.dp, AgyBorder, RoundedCornerShape(14.dp))
            .clickable(enabled = canOpen, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (thumbBmp != null) {
            Image(
                bitmap = thumbBmp,
                contentDescription = attachment.resolvedTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier.padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (attachment.remoteUri.isNotBlank() && attachment.previewBase64.isBlank()) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = AgyCyan
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Image,
                        contentDescription = attachment.resolvedTitle,
                        tint = AgyCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = attachment.resolvedTitle,
                    color = AgyMuted,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
