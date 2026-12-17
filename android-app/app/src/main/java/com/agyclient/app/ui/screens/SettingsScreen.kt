package com.agyclient.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agyclient.app.data.OrchestratorOptions
import com.agyclient.app.data.SendDispatchMode
import com.agyclient.app.i18n.AppLanguage
import com.agyclient.app.i18n.AppSettings
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.ui.theme.AgyAmber
import com.agyclient.app.ui.theme.AgyBg
import com.agyclient.app.ui.theme.AgyBorder
import com.agyclient.app.ui.theme.AgyBubble
import com.agyclient.app.ui.theme.AgyCyan
import com.agyclient.app.ui.theme.AgyGreen
import com.agyclient.app.ui.theme.AgyMuted
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgyRed
import com.agyclient.app.ui.theme.AgySubMuted
import com.agyclient.app.ui.theme.AgySubtleDivider
import com.agyclient.app.ui.theme.AgySurface
import com.agyclient.app.ui.theme.AgySurfaceObsidian
import com.agyclient.app.ui.theme.AgySurfaceVariant
import com.agyclient.app.ui.theme.AgyText
import com.agyclient.app.ui.theme.AgyViolet

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    sendDispatchMode: SendDispatchMode,
    orchestratorOptions: OrchestratorOptions,
    snippets: List<String>,
    isBatteryIgnored: Boolean,
    onBack: () -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onSetSendDispatchMode: (SendDispatchMode) -> Unit,
    onUpdateOrchestratorOptions: (OrchestratorOptions) -> Unit,
    onAddSnippet: (String) -> Unit,
    onRemoveSnippet: (String) -> Unit,
    onClearAllDrafts: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenLogs: () -> Unit,
    onResetDefaults: () -> Unit,
    onShowFeedback: (String) -> Unit
) {
    val s = LocalAppStrings.current
    var showAddSnippetDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = AgyBg,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = s.back, tint = AgyText)
                    }
                },
                title = {
                    Column {
                        Text(
                            text = s.settingsTitle,
                            color = AgyText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp
                        )
                        Text(
                            text = s.settingsSubtitle,
                            color = AgyMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AgySurface)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Language & Display
            item {
                SettingsSectionCard(
                    icon = Icons.Rounded.Language,
                    iconTint = AgyPrimary,
                    title = s.settingsLangSection
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.settingsDisplayLang, color = AgyText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text(s.settingsDisplayLangDesc, color = AgyMuted, fontSize = 11.5.sp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                AppLanguage.SYSTEM to s.langFollowSystem,
                                AppLanguage.ZH_CN to s.langZhCn,
                                AppLanguage.EN to s.langEn
                            ).forEach { (lang, label) ->
                                val selected = settings.language == lang
                                SegmentedChoicePill(
                                    label = label,
                                    selected = selected,
                                    accent = AgyPrimary,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(settings.copy(language = lang)) }
                                )
                            }
                        }
                    }

                    Divider(color = AgySubtleDivider, thickness = 1.dp)

                    SettingsSwitchRow(
                        title = s.settingsCollapseProcess,
                        subtitle = s.settingsCollapseProcessDesc,
                        checked = settings.defaultCollapseProcess,
                        onCheckedChange = { onUpdateSettings(settings.copy(defaultCollapseProcess = it)) }
                    )
                }
            }

            // 2. Messaging & Orchestrator Defaults
            item {
                SettingsSectionCard(
                    icon = Icons.Rounded.Tune,
                    iconTint = AgyViolet,
                    title = s.settingsDispatchSection
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.settingsDefaultDispatchMode, color = AgyText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text(s.settingsDefaultDispatchDesc, color = AgyMuted, fontSize = 11.5.sp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SegmentedChoicePill(
                                label = s.settingsDispatchQueue,
                                selected = sendDispatchMode == SendDispatchMode.QUEUE,
                                accent = AgyCyan,
                                modifier = Modifier.weight(1f),
                                onClick = { onSetSendDispatchMode(SendDispatchMode.QUEUE) }
                            )
                            SegmentedChoicePill(
                                label = s.settingsDispatchSteer,
                                selected = sendDispatchMode == SendDispatchMode.STEER,
                                accent = AgyAmber,
                                modifier = Modifier.weight(1f),
                                onClick = { onSetSendDispatchMode(SendDispatchMode.STEER) }
                            )
                        }
                    }

                    Divider(color = AgySubtleDivider, thickness = 1.dp)

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.settingsAiRespLang, color = AgyText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "" to s.langFollowSystem,
                                "zh-CN" to s.langZhCn,
                                "en" to s.langEn
                            ).forEach { (code, label) ->
                                SegmentedChoicePill(
                                    label = label,
                                    selected = orchestratorOptions.responseLanguage == code,
                                    accent = AgyViolet,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        onUpdateOrchestratorOptions(orchestratorOptions.copy(responseLanguage = code))
                                    }
                                )
                            }
                        }
                    }

                    Divider(color = AgySubtleDivider, thickness = 1.dp)

                    SettingsSwitchRow(
                        title = s.settingsAutonomousDefault,
                        subtitle = s.settingsAutonomousDesc,
                        checked = orchestratorOptions.autonomous,
                        onCheckedChange = {
                            onUpdateOrchestratorOptions(orchestratorOptions.copy(autonomous = it))
                        }
                    )

                    SettingsSwitchRow(
                        title = s.settingsAiCreditsDefault,
                        subtitle = s.settingsAiCreditsDesc,
                        checked = orchestratorOptions.useAiCredits,
                        onCheckedChange = {
                            onUpdateOrchestratorOptions(orchestratorOptions.copy(useAiCredits = it))
                        }
                    )
                }
            }

            // 3. Connection & Background Keep-Alive
            item {
                SettingsSectionCard(
                    icon = Icons.Rounded.WifiTethering,
                    iconTint = AgyCyan,
                    title = s.settingsConnectionSection
                ) {
                    SettingsSwitchRow(
                        title = s.settingsPreferP2p,
                        subtitle = s.settingsPreferP2pDesc,
                        checked = settings.preferWebRtcP2p,
                        onCheckedChange = { onUpdateSettings(settings.copy(preferWebRtcP2p = it)) }
                    )

                    SettingsSwitchRow(
                        title = s.settingsAutoResumeRefresh,
                        subtitle = s.settingsAutoResumeRefreshDesc,
                        checked = settings.autoRefreshOnResume,
                        onCheckedChange = { onUpdateSettings(settings.copy(autoRefreshOnResume = it)) }
                    )

                    SettingsSwitchRow(
                        title = s.settingsKeepAliveService,
                        subtitle = s.settingsKeepAliveServiceDesc,
                        checked = settings.keepAliveServiceEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(keepAliveServiceEnabled = it)) }
                    )

                    Divider(color = AgySubtleDivider, thickness = 1.dp)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !isBatteryIgnored, onClick = onRequestBatteryExemption)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BatteryChargingFull,
                            contentDescription = null,
                            tint = if (isBatteryIgnored) AgyGreen else AgyAmber,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(s.settingsBatteryOptTitle, color = AgyText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (isBatteryIgnored) s.settingsBatteryOptIgnored else s.settingsBatteryOptNeeded,
                                color = if (isBatteryIgnored) AgyGreen else AgyAmber,
                                fontSize = 11.5.sp
                            )
                        }
                        if (!isBatteryIgnored) {
                            Text(
                                text = s.settingsBatteryActionAllow,
                                color = AgyBg,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AgyAmber)
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            // 4. Notifications & Alerts
            item {
                SettingsSectionCard(
                    icon = Icons.Rounded.NotificationsActive,
                    iconTint = AgyGreen,
                    title = s.settingsAlertsSection
                ) {
                    SettingsSwitchRow(
                        title = s.settingsApprovalAlerts,
                        subtitle = s.settingsApprovalAlertsDesc,
                        checked = settings.approvalAlertsEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(approvalAlertsEnabled = it)) }
                    )

                    SettingsSwitchRow(
                        title = s.settingsReplyAlerts,
                        subtitle = s.settingsReplyAlertsDesc,
                        checked = settings.replyAlertsEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(replyAlertsEnabled = it)) }
                    )
                }
            }

            // 5. Snippets, Drafts & Diagnostics
            item {
                SettingsSectionCard(
                    icon = Icons.Rounded.Terminal,
                    iconTint = AgyMuted,
                    title = s.settingsToolsSection
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(s.settingsSnippetsTitle, color = AgyText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            TextButton(onClick = { showAddSnippetDialog = true }) {
                                Text(s.settingsAddSnippet, color = AgyPrimary, fontSize = 12.sp)
                            }
                        }

                        if (snippets.isEmpty()) {
                            Text(s.settingsSnippetsEmpty, color = AgySubMuted, fontSize = 12.sp)
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                snippets.forEach { snippet ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(AgySurfaceVariant)
                                            .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                                            .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp)
                                    ) {
                                        Text(snippet, color = AgyText, fontSize = 12.sp)
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = s.delete,
                                            tint = AgyMuted,
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clip(CircleShape)
                                                .clickable { onRemoveSnippet(snippet) }
                                        )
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
                            .clickable {
                                onClearAllDrafts()
                                onShowFeedback(s.settingsClearDraftsDone)
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = AgyAmber, modifier = Modifier.size(19.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(s.settingsClearDrafts, color = AgyText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text(s.settingsClearDraftsDesc, color = AgyMuted, fontSize = 11.5.sp)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenLogs)
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.Terminal, contentDescription = null, tint = AgyCyan, modifier = Modifier.size(19.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(s.settingsOpenLogs, color = AgyText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text(s.settingsOpenLogsDesc, color = AgyMuted, fontSize = 11.5.sp)
                        }
                    }

                    Divider(color = AgySubtleDivider, thickness = 1.dp)

                    OutlinedButton(
                        onClick = {
                            onResetDefaults()
                            onShowFeedback(s.settingsResetDone)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = AgyRed, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(s.settingsResetDefaults, color = AgyRed, fontSize = 12.5.sp)
                    }
                }
            }

            item {
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showAddSnippetDialog) {
        var draftSnippet by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddSnippetDialog = false },
            containerColor = AgySurfaceObsidian,
            title = { Text(s.addSnippetTitle, color = AgyText, fontSize = 16.sp) },
            text = {
                OutlinedTextField(
                    value = draftSnippet,
                    onValueChange = { draftSnippet = it },
                    label = { Text(s.addSnippetLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddSnippet(draftSnippet)
                        showAddSnippetDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg)
                ) { Text(s.save) }
            },
            dismissButton = {
                TextButton(onClick = { showAddSnippetDialog = false }) { Text(s.cancel, color = AgyMuted) }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    icon: ImageVector,
    iconTint: androidx.compose.ui.graphics.Color,
    title: String,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Surface(
        color = AgySurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AgyBorder, RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(iconTint.copy(alpha = 0.14f))
                ) {
                    Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(16.dp))
                }
                Text(title, color = AgyText, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
            }
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = AgyText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = AgyMuted, fontSize = 11.5.sp, lineHeight = 16.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AgyBg,
                checkedTrackColor = AgyPrimary,
                uncheckedThumbColor = AgyMuted,
                uncheckedTrackColor = AgyBubble,
                uncheckedBorderColor = AgyBorder
            )
        )
    }
}

@Composable
private fun SegmentedChoicePill(
    label: String,
    selected: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.18f) else AgyBg)
            .border(1.dp, if (selected) accent.copy(alpha = 0.65f) else AgyBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        if (selected) {
            Icon(
                Icons.Rounded.Check,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(13.dp)
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = label,
            color = if (selected) AgyText else AgyMuted,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
