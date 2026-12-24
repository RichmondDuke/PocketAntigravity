package com.agyclient.app.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.agyclient.app.data.ActiveDownloadState
import com.agyclient.app.data.ArtifactItem
import com.agyclient.app.data.ArtifactPreviewState
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.ui.components.AntigravityMarkdownView
import com.agyclient.app.ui.components.ProvideAgyTextToolbar
import com.agyclient.app.ui.theme.AgyAmber
import com.agyclient.app.ui.theme.AgyBg
import com.agyclient.app.ui.theme.AgyBodyText
import com.agyclient.app.ui.theme.AgyBorder
import com.agyclient.app.ui.theme.AgyBubble
import com.agyclient.app.ui.theme.AgyCodeBg
import com.agyclient.app.ui.theme.AgyCyan
import com.agyclient.app.ui.theme.AgyGreen
import com.agyclient.app.ui.theme.AgyMuted
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgyRed
import com.agyclient.app.ui.theme.AgySubMuted
import com.agyclient.app.ui.theme.AgySubtleDivider
import com.agyclient.app.ui.theme.AgySurface
import com.agyclient.app.ui.theme.AgySurfaceObsidian
import com.agyclient.app.ui.theme.AgyText
import com.agyclient.app.ui.theme.AgyViolet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtifactBrowserSheet(
    artifacts: List<ArtifactItem>,
    isLoading: Boolean,
    statusMessage: String?,
    activeDownload: ActiveDownloadState? = null,
    onCancelDownload: () -> Unit = {},
    onRefresh: () -> Unit,
    onPreview: (ArtifactItem) -> Unit,
    onDownload: (ArtifactItem) -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalAppStrings.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(artifacts, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) artifacts
        else artifacts.filter {
            it.name.lowercase().contains(q) ||
                it.uri.lowercase().contains(q) ||
                it.summary.lowercase().contains(q)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = AgySurfaceObsidian
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${s.artifactsTitle} (${filtered.size})",
                    color = AgyText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
                IconButton(onClick = onRefresh, enabled = !isLoading, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = s.refresh, tint = AgyPrimary)
                }
            }

            if (isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = AgyPrimary)
            }

            if (activeDownload != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AgySurface)
                        .border(1.dp, AgyPrimary.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${s.downloadingLabel}: ${activeDownload.fileName}",
                            color = AgyText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = s.cancel,
                            color = AgyRed,
                            fontSize = 11.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onCancelDownload() }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    val p = activeDownload.progress
                    if (p != null) {
                        LinearProgressIndicator(
                            progress = p.coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = AgyGreen,
                            trackColor = AgyBorder
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = AgyPrimary,
                            trackColor = AgyBorder
                        )
                    }
                    val metaText = when {
                        activeDownload.stageLabel.isNotBlank() -> activeDownload.stageLabel
                        activeDownload.totalBytes > 0L -> {
                            val pct = ((activeDownload.receivedBytes * 100L) / activeDownload.totalBytes).coerceIn(0L, 100L)
                            "${formatByteSize(activeDownload.receivedBytes)} / ${formatByteSize(activeDownload.totalBytes)} ($pct%)"
                        }
                        else -> formatByteSize(activeDownload.receivedBytes)
                    }
                    Text(text = metaText, color = AgyMuted, fontSize = 11.sp)
                }
            }

            if (!statusMessage.isNullOrBlank()) {
                Text(text = statusMessage, color = AgyGreen, fontSize = 12.sp)
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(s.artifactSearchHint, color = AgySubMuted, fontSize = 12.5.sp) },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = AgyMuted, modifier = Modifier.size(16.dp))
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(26.dp)) {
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
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (filtered.isEmpty() && !isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(AgySurface)
                        .border(1.dp, AgyBorder, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = s.noArtifactsEmpty,
                        color = AgyMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(min = 160.dp, max = 420.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered.distinctBy { it.id }, key = { it.id }) { item ->
                        ArtifactListRow(
                            item = item,
                            onPreview = { onPreview(item) },
                            onDownload = { onDownload(item) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtifactListRow(
    item: ArtifactItem,
    onPreview: () -> Unit,
    onDownload: () -> Unit
) {
    val badgeColor = when {
        item.isImage -> AgyViolet
        item.sourceLabel.contains("快照") ||
            item.sourceLabel.contains("产物") ||
            item.sourceLabel.contains("Snapshot", ignoreCase = true) ||
            item.sourceLabel.contains("Artifact", ignoreCase = true) -> AgyCyan
        else -> AgyPrimary
    }
    Surface(
        color = AgySurface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
            .clickable { onPreview() }
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (item.isImage) Icons.Rounded.Image else Icons.Rounded.Description,
                    contentDescription = null,
                    tint = badgeColor,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = item.name,
                    color = AgyText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = item.sourceLabel,
                    color = badgeColor,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeColor.copy(alpha = 0.14f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            if (item.summary.isNotBlank()) {
                Text(
                    text = item.summary,
                    color = AgyBodyText,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = item.uri.removePrefix("file:///"),
                color = AgyMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val metaText = buildList {
                    if (item.sizeBytes > 0L) add(formatByteSize(item.sizeBytes))
                    if (item.updatedAtLabel.isNotBlank()) add(item.updatedAtLabel)
                }.joinToString(" · ")
                Text(text = metaText, color = AgySubMuted, fontSize = 10.5.sp)

                val s = LocalAppStrings.current
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = s.previewLabel,
                        color = AgyPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgyPrimary.copy(alpha = 0.14f))
                            .clickable { onPreview() }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                    Text(
                        text = s.downloadLabel,
                        color = AgyGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgyGreen.copy(alpha = 0.14f))
                            .clickable { onDownload() }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtifactPreviewDialog(
    state: ArtifactPreviewState,
    onRetry: () -> Unit,
    onDownloadToDevice: () -> Unit,
    onStartDeferredDownload: () -> Unit = {},
    onAskAgentToSplit: () -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onSaveAs: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onQuoteText: (String) -> Unit = {},
    onOpenNestedPath: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalAppStrings.current
    val clipboard = LocalClipboardManager.current
    var showRawSource by remember(state.uri) { mutableStateOf(false) }
    var copiedText by remember(state.uri) { mutableStateOf(false) }
    val decodedBitmap = remember(state.rawBytes, state.isImage) {
        val bytes = state.rawBytes
        if (state.isImage && bytes != null && bytes.isNotEmpty()) {
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        } else {
            null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ProvideAgyTextToolbar(onQuoteText = onQuoteText) {
        Scaffold(
            containerColor = AgyBg,
            topBar = {
                Column {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Rounded.ArrowBack, contentDescription = s.close, tint = AgyText)
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    text = state.title,
                                    color = AgyText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = buildList {
                                    if (state.sizeBytes > 0L) add(formatByteSize(state.sizeBytes))
                                    if (decodedBitmap != null) add("${decodedBitmap.width}x${decodedBitmap.height}")
                                    add(state.mimeType)
                                    if (state.truncated) add(s.truncatedTag)
                                }.joinToString(" · ")
                                Text(text = sub, color = AgyMuted, fontSize = 11.sp, maxLines = 1)
                            }
                        },
                        actions = {
                            if (state.isMarkdown && !state.textContent.isNullOrBlank()) {
                                TextButton(onClick = { showRawSource = !showRawSource }) {
                                    Text(if (showRawSource) s.viewRendered else s.viewSource, color = AgyPrimary, fontSize = 12.sp)
                                }
                            }
                            if (!state.textContent.isNullOrBlank()) {
                                IconButton(onClick = {
                                    clipboard.setText(AnnotatedString(state.textContent))
                                    copiedText = true
                                }) {
                                    Icon(
                                        Icons.Rounded.ContentCopy,
                                        contentDescription = s.copyFullText,
                                        tint = if (copiedText) AgyGreen else AgyMuted
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = AgySurfaceObsidian)
                    )
                    Divider(color = AgySubtleDivider, thickness = 1.dp)
                }
            },
            bottomBar = {
                val hasData = (state.rawBytes?.isNotEmpty() == true) || state.textContent != null
                val hasLocalFile = state.hasLocalFile
                val canActOnFile = hasData || hasLocalFile
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AgySurfaceObsidian)
                        .border(1.dp, AgySubtleDivider)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                when {
                                    state.isDownloading -> onCancelDownload()
                                    hasLocalFile && !hasData -> onOpenExternal()
                                    hasData -> onDownloadToDevice()
                                    state.exceedsServerLimit && state.terminalGatewayBlocked -> onAskAgentToSplit()
                                    state.deferredBinaryDownload -> onStartDeferredDownload()
                                }
                            },
                            enabled = when {
                                state.isDownloading -> true
                                hasLocalFile && !hasData -> !state.isLoading
                                hasData -> !state.isLoading
                                state.deferredBinaryDownload -> !state.isLoading
                                else -> false
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = when {
                                    state.isDownloading -> AgyRed
                                    state.exceedsServerLimit && state.terminalGatewayBlocked && !hasLocalFile -> AgyAmber
                                    else -> AgyGreen
                                },
                                contentColor = AgyBg
                            )
                        ) {
                            Text(
                                text = when {
                                    state.isDownloading -> s.cancel
                                    hasLocalFile && !hasData -> s.openExternal
                                    hasData -> s.saveToPhone
                                    state.exceedsServerLimit && state.terminalGatewayBlocked -> s.askAgentSplitBtn
                                    state.exceedsServerLimit -> s.chunkedDownloadBtn
                                    else -> s.downloadToPhone
                                },
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        OutlinedButton(
                            onClick = onSaveAs,
                            enabled = canActOnFile && !state.isLoading && !state.isDownloading
                        ) {
                            Text(s.saveAsLabel, color = AgyText, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onShare,
                            enabled = canActOnFile && !state.isLoading && !state.isDownloading
                        ) {
                            Text(s.share, color = AgyPrimary, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onOpenExternal,
                            enabled = canActOnFile && !state.isLoading && !state.isDownloading
                        ) {
                            Text(s.openExternal, color = AgyText, fontSize = 12.sp)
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
                when {
                    state.isLoading -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .fillMaxWidth(0.78f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val prog = state.downloadProgress
                            if (!state.isCheckingMeta && prog != null) {
                                LinearProgressIndicator(
                                    progress = prog.coerceIn(0f, 1f),
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                    color = AgyPrimary,
                                    trackColor = AgyBorder
                                )
                            } else {
                                CircularProgressIndicator(color = AgyPrimary)
                            }
                            Text(
                                text = if (state.isCheckingMeta) {
                                    if (s.isEn) "Checking file metadata..." else "正在检查文件信息..."
                                } else {
                                    s.loadingArtifactContent
                                },
                                color = AgyMuted,
                                fontSize = 13.sp
                            )
                            if (!state.isCheckingMeta && (state.downloadedBytes > 0L || state.sizeBytes > 0L)) {
                                val detail = if (state.sizeBytes > 0L) {
                                    val pct = ((state.downloadedBytes * 100L) / state.sizeBytes).coerceIn(0L, 100L)
                                    "${formatByteSize(state.downloadedBytes)} / ${formatByteSize(state.sizeBytes)} ($pct%)"
                                } else {
                                    formatByteSize(state.downloadedBytes)
                                }
                                Text(text = detail, color = AgyCyan, fontSize = 11.5.sp)
                            }
                        }
                    }

                    state.deferredBinaryDownload && state.rawBytes == null && state.textContent == null -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .fillMaxWidth(0.84f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(AgySurface)
                                .border(1.dp, if (state.exceedsServerLimit) AgyRed.copy(alpha = 0.5f) else AgyBorder, RoundedCornerShape(14.dp))
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Description,
                                contentDescription = null,
                                tint = when {
                                    state.hasLocalFile -> AgyGreen
                                    state.exceedsServerLimit -> AgyRed
                                    else -> AgyAmber
                                },
                                modifier = Modifier.size(38.dp)
                            )
                            Text(
                                text = state.title,
                                color = AgyText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sizeLabel = if (state.sizeBytes > 0L) {
                                "${formatByteSize(state.sizeBytes)} · ${state.mimeType}"
                            } else {
                                state.mimeType
                            }
                            Text(text = sizeLabel, color = AgyMuted, fontSize = 12.sp)
                            Text(
                                text = when {
                                    state.hasLocalFile ->
                                        if (s.isEn) "Downloaded locally:\n${state.savedLocalPath}\nUse buttons below to open, share, or save elsewhere."
                                        else "已下载到本地：\n${state.savedLocalPath}\n可直接外部打开、分享或另存为其他位置。"
                                    state.exceedsServerLimit -> s.serverLimit20MbNotice
                                    else -> s.deferredBinaryNotice
                                },
                                color = when {
                                    state.hasLocalFile -> AgyGreen
                                    state.exceedsServerLimit -> AgyRed
                                    else -> AgyBodyText
                                },
                                fontSize = 12.5.sp
                            )
                            if (!state.error.isNullOrBlank()) {
                                Text(text = state.error, color = AgyRed, fontSize = 12.sp)
                            }
                            if (state.isDownloading) {
                                val prog = state.downloadProgress
                                if (prog != null) {
                                    LinearProgressIndicator(
                                        progress = prog.coerceIn(0f, 1f),
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                        color = AgyGreen,
                                        trackColor = AgyBorder
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                        color = AgyPrimary,
                                        trackColor = AgyBorder
                                    )
                                }
                                val detail = when {
                                    state.downloadStageLabel.isNotBlank() -> state.downloadStageLabel
                                    state.sizeBytes > 0L -> {
                                        val pct = ((state.downloadedBytes * 100L) / state.sizeBytes).coerceIn(0L, 100L)
                                        "${s.downloadingLabel}: ${formatByteSize(state.downloadedBytes)} / ${formatByteSize(state.sizeBytes)} ($pct%)"
                                    }
                                    else -> "${s.downloadingLabel}: ${formatByteSize(state.downloadedBytes)}"
                                }
                                Text(text = detail, color = AgyCyan, fontSize = 12.sp)
                            } else if (state.hasLocalFile) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = onOpenExternal,
                                        colors = ButtonDefaults.buttonColors(containerColor = AgyGreen, contentColor = AgyBg)
                                    ) {
                                        Text(s.openExternal, fontWeight = FontWeight.SemiBold)
                                    }
                                    OutlinedButton(onClick = onStartDeferredDownload) {
                                        Text(
                                            if (s.isEn) "Re-download" else "重新下载",
                                            color = AgyText
                                        )
                                    }
                                }
                            } else if (state.exceedsServerLimit && state.terminalGatewayBlocked) {
                                Button(
                                    onClick = onAskAgentToSplit,
                                    colors = ButtonDefaults.buttonColors(containerColor = AgyAmber, contentColor = AgyBg)
                                ) {
                                    Text(s.askAgentSplitBtn, fontWeight = FontWeight.SemiBold)
                                }
                            } else {
                                Button(
                                    onClick = onStartDeferredDownload,
                                    colors = ButtonDefaults.buttonColors(containerColor = AgyGreen, contentColor = AgyBg)
                                ) {
                                    Text(
                                        if (state.exceedsServerLimit) s.chunkedDownloadBtn else s.downloadToPhone,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    !state.error.isNullOrBlank() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(text = state.error, color = AgyRed, fontSize = 13.sp)
                            Text(
                                text = state.uri.removePrefix("file:///"),
                                color = AgyMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                            Button(
                                onClick = onRetry,
                                colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg)
                            ) {
                                Text(s.retryRead)
                            }
                        }
                    }

                    decodedBitmap != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                bitmap = decodedBitmap.asImageBitmap(),
                                contentDescription = state.title,
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                            )
                            Text(
                                text = state.uri.removePrefix("file:///"),
                                color = AgyMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }
                    }

                    state.textContent != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = state.uri.removePrefix("file:///"),
                                color = AgySubMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp
                            )
                            if (state.isMarkdown && !showRawSource) {
                                AntigravityMarkdownView(
                                    markdown = state.textContent,
                                    onLocalFileClick = onOpenNestedPath
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(AgyCodeBg)
                                        .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                                        .horizontalScroll(rememberScrollState())
                                        .padding(12.dp)
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = state.textContent,
                                            color = AgyBodyText,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            lineHeight = 18.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Description, contentDescription = null, tint = AgyAmber, modifier = Modifier.size(36.dp))
                            Text(
                                text = if (s.isEn) "Binary artifact (${formatByteSize(state.sizeBytes)})" else "二进制产物 (${formatByteSize(state.sizeBytes)})",
                                color = AgyText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = s.binaryArtifactNotice,
                                color = AgyMuted,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

private fun formatByteSize(bytes: Long): String {
    return when {
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
