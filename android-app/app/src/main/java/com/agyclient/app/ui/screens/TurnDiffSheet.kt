package com.agyclient.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agyclient.app.data.DiffLineKind
import com.agyclient.app.data.FilePatchDiff
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.ui.theme.AgyAmber
import com.agyclient.app.ui.theme.AgyBg
import com.agyclient.app.ui.theme.AgyBodyText
import com.agyclient.app.ui.theme.AgyBorder
import com.agyclient.app.ui.theme.AgyBubble
import com.agyclient.app.ui.theme.AgyCodeBg
import com.agyclient.app.ui.theme.AgyGreen
import com.agyclient.app.ui.theme.AgyMuted
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgyRed
import com.agyclient.app.ui.theme.AgySubMuted
import com.agyclient.app.ui.theme.AgySubtleDivider
import com.agyclient.app.ui.theme.AgySurface
import com.agyclient.app.ui.theme.AgySurfaceObsidian
import com.agyclient.app.ui.theme.AgyText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurnDiffScreen(
    diffs: List<FilePatchDiff>,
    isLoading: Boolean,
    isGitBusy: Boolean,
    statusMessage: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onToggleStage: (path: String, currentlyStaged: Boolean) -> Unit,
    onDiscardFile: (path: String) -> Unit,
    onCommitAndPush: (message: String, includeUnstaged: Boolean, amend: Boolean, pushAfter: Boolean) -> Unit
) {
    val s = LocalAppStrings.current
    var filterTab by remember { mutableStateOf(0) } // 0=all, 1=unstaged, 2=staged
    var commitMsg by remember { mutableStateOf("") }
    var includeUnstaged by remember { mutableStateOf(true) }
    var pushAfterCommit by remember { mutableStateOf(false) }
    var confirmDiscardPath by remember { mutableStateOf<String?>(null) }

    val filtered = remember(diffs, filterTab) {
        when (filterTab) {
            1 -> diffs.filterNot { it.isStaged }
            2 -> diffs.filter { it.isStaged }
            else -> diffs
        }
    }
    val totalAdd = remember(diffs) { diffs.sumOf { it.additions } }
    val totalDel = remember(diffs) { diffs.sumOf { it.deletions } }

    Scaffold(
        containerColor = AgyBg,
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = s.back, tint = AgyText)
                        }
                    },
                    title = {
                        Column {
                            Text("${s.diffTitle} (${diffs.size})", color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text("+$totalAdd  -$totalDel", color = AgyMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                    },
                    actions = {
                        IconButton(onClick = onRefresh, enabled = !isLoading) {
                            Icon(Icons.Rounded.Refresh, contentDescription = s.refresh, tint = AgyPrimary)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = AgySurfaceObsidian)
                )
                Divider(color = AgySubtleDivider, thickness = 1.dp)
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AgySurfaceObsidian)
                    .border(1.dp, AgySubtleDivider)
                    .imePadding()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = commitMsg,
                    onValueChange = { commitMsg = it },
                    placeholder = { Text(s.commitHint, color = AgySubMuted, fontSize = 13.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AgyPrimary,
                        unfocusedBorderColor = AgyBorder,
                        focusedTextColor = AgyText,
                        unfocusedTextColor = AgyText,
                        focusedContainerColor = AgyBg,
                        unfocusedContainerColor = AgyBg
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeUnstaged, onCheckedChange = { includeUnstaged = it })
                        Text(s.includeUnstaged, color = AgyBodyText, fontSize = 12.sp)
                        Spacer(Modifier.width(8.dp))
                        Checkbox(checked = pushAfterCommit, onCheckedChange = { pushAfterCommit = it })
                        Text(s.pushAfterCommit, color = AgyBodyText, fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            onCommitAndPush(commitMsg, includeUnstaged, false, pushAfterCommit)
                            commitMsg = ""
                        },
                        enabled = !isGitBusy && commitMsg.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg)
                    ) {
                        if (isGitBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = AgyBg)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(if (pushAfterCommit) s.commitAndPush else s.commitOnly, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (isLoading || isGitBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = AgyPrimary)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChipButton("${s.filterAll} (${diffs.size})", filterTab == 0) { filterTab = 0 }
                FilterChipButton("${s.filterUnstaged} (${diffs.count { !it.isStaged }})", filterTab == 1) { filterTab = 1 }
                FilterChipButton("${s.filterStaged} (${diffs.count { it.isStaged }})", filterTab == 2) { filterTab = 2 }
            }

            if (!statusMessage.isNullOrBlank()) {
                Text(
                    text = statusMessage,
                    color = AgyPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
            }

            if (filtered.isEmpty() && !isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = statusMessage ?: s.noDiffEmpty,
                        color = AgyMuted,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        filtered.distinctBy { "${it.isStaged}:${it.path}" },
                        key = { "${it.isStaged}:${it.path}" }
                    ) { file ->
                        DiffFileCard(
                            file = file,
                            onToggleStage = { onToggleStage(file.path, file.isStaged) },
                            onDiscard = { confirmDiscardPath = file.path }
                        )
                    }
                }
            }
        }
    }

    confirmDiscardPath?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDiscardPath = null },
            containerColor = AgySurfaceObsidian,
            title = { Text(s.discardChangesTitle, color = AgyText, fontSize = 16.sp) },
            text = {
                Text(
                    text = s.formatDiscardConfirmDesc(target.removePrefix("file:///")),
                    color = AgyMuted,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDiscardPath = null
                        onDiscardFile(target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AgyRed, contentColor = AgyBg)
                ) {
                    Text(s.discardConfirmBtn)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscardPath = null }) { Text(s.cancel, color = AgyMuted) }
            }
        )
    }
}

@Composable
private fun FilterChipButton(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (selected) AgyBg else AgyBodyText,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) AgyPrimary else AgyBubble)
            .border(1.dp, if (selected) AgyPrimary else AgyBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

@Composable
private fun DiffFileCard(
    file: FilePatchDiff,
    onToggleStage: () -> Unit,
    onDiscard: () -> Unit
) {
    val s = LocalAppStrings.current
    var expanded by remember(file.path) { mutableStateOf(true) }

    Surface(
        color = AgySurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AgyBorder, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = file.statusLetter,
                    color = when (file.statusLetter) {
                        "A" -> AgyGreen
                        "D" -> AgyRed
                        else -> AgyAmber
                    },
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.fileName.ifBlank { file.path },
                        color = AgyText,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = file.path.removePrefix("file:///"),
                        color = AgySubMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text("+${file.additions}", color = AgyGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text("-${file.deletions}", color = AgyRed, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = AgyMuted,
                    modifier = Modifier.size(18.dp)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onToggleStage,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = if (file.isStaged) AgyGreen else AgyPrimary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (file.isStaged) s.stagedCancel else s.stageBtn, color = AgyText, fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = onDiscard,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Rounded.Restore, contentDescription = null, tint = AgyRed, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(s.discardAction, color = AgyRed, fontSize = 11.sp)
                }
            }

            AnimatedVisibility(visible = expanded && file.lines.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AgyCodeBg)
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 6.dp)
                ) {
                    file.lines.forEach { line ->
                        val bg = when (line.kind) {
                            DiffLineKind.ADD -> AgyGreen.copy(alpha = 0.14f)
                            DiffLineKind.DELETE -> AgyRed.copy(alpha = 0.14f)
                            DiffLineKind.HUNK -> AgyBubble
                            DiffLineKind.CONTEXT -> Color.Transparent
                        }
                        val fg = when (line.kind) {
                            DiffLineKind.ADD -> AgyGreen
                            DiffLineKind.DELETE -> AgyRed
                            DiffLineKind.HUNK -> AgyPrimary
                            DiffLineKind.CONTEXT -> AgyBodyText
                        }
                        val prefix = when (line.kind) {
                            DiffLineKind.ADD -> "+"
                            DiffLineKind.DELETE -> "-"
                            DiffLineKind.HUNK -> ""
                            DiffLineKind.CONTEXT -> " "
                        }
                        val numStr = if (line.kind == DiffLineKind.HUNK) ""
                        else "${line.oldLine?.toString()?.padStart(3) ?: "   "} ${line.newLine?.toString()?.padStart(3) ?: "   "} "

                        Text(
                            text = "$numStr$prefix${line.text}",
                            color = fg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(bg)
                                .padding(horizontal = 10.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        }
    }
}
