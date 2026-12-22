package com.agyclient.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agyclient.app.diag.ConnectionLogEntry
import com.agyclient.app.diag.ConnectionLogLevel
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.ui.theme.AgyAmber
import com.agyclient.app.ui.theme.AgyBg
import com.agyclient.app.ui.theme.AgyBodyText
import com.agyclient.app.ui.theme.AgyBorder
import com.agyclient.app.ui.theme.AgyCodeBg
import com.agyclient.app.ui.theme.AgyGreen
import com.agyclient.app.ui.theme.AgyMuted
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgyRed
import com.agyclient.app.ui.theme.AgySubtleDivider
import com.agyclient.app.ui.theme.AgySurfaceObsidian
import com.agyclient.app.ui.theme.AgyText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ConnectionLogDialog(
    entries: List<ConnectionLogEntry>,
    summaryHeader: String,
    isProbingTerminal: Boolean = false,
    onProbeTerminal: (() -> Unit)? = null,
    onBuildExportText: () -> String,
    onSaveToFile: (String) -> Unit,
    onShareText: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalAppStrings.current
    val clipboard = LocalClipboardManager.current
    var copiedNotice by remember { mutableStateOf(false) }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AgySurfaceObsidian,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${s.logsTitle} (${entries.size})",
                    color = AgyText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
                TextButton(onClick = onClear) {
                    Text(s.clear, color = AgyMuted, fontSize = 12.sp)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "$summaryHeader\n${s.logsHeaderNote}",
                    color = AgyMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
                Divider(color = AgySubtleDivider, thickness = 1.dp)

                if (entries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(AgyCodeBg)
                            .border(1.dp, AgyBorder, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(s.logsEmpty, color = AgyMuted, fontSize = 12.sp)
                    }
                } else {
                    val reversed = remember(entries) { entries.asReversed() }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 180.dp, max = 340.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(AgyCodeBg)
                            .border(1.dp, AgyBorder, RoundedCornerShape(10.dp)),
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(reversed, key = { it.id }) { item ->
                            val color = when (item.level) {
                                ConnectionLogLevel.INFO -> AgyBodyText
                                ConnectionLogLevel.WARN -> AgyAmber
                                ConnectionLogLevel.ERROR -> AgyRed
                            }
                            val ts = timeFmt.format(Date(item.timestampMs))
                            Text(
                                text = "$ts [${item.tag}] ${item.message}",
                                color = color,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val txt = onBuildExportText()
                            clipboard.setText(AnnotatedString(txt))
                            copiedNotice = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg)
                    ) {
                        Text(
                            text = if (copiedNotice) s.copiedAll else s.copyAll,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    OutlinedButton(onClick = { onSaveToFile(onBuildExportText()) }) {
                        Text(s.logsSaveFile, color = AgyGreen, fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { onShareText(onBuildExportText()) }) {
                        Text(s.logsShareExport, color = AgyText, fontSize = 12.sp)
                    }
                    if (onProbeTerminal != null) {
                        OutlinedButton(
                            onClick = onProbeTerminal,
                            enabled = !isProbingTerminal
                        ) {
                            Text(
                                text = if (isProbingTerminal) s.probingTerminalLabel else s.probeTerminalBtn,
                                color = AgyAmber,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(s.close, color = AgyMuted)
            }
        }
    )
}
