package com.agyclient.app.ui.screens

import android.accounts.Account
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agyclient.app.data.ApprovalRiskLevel
import com.agyclient.app.data.AuthMode
import com.agyclient.app.data.AuthSession
import com.agyclient.app.data.PendingApprovalItem
import com.agyclient.app.data.RemoteHost
import com.agyclient.app.data.RemoteInstance
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.ui.theme.AgyAmber
import com.agyclient.app.ui.theme.AgyBg
import com.agyclient.app.ui.theme.AgyBorder
import com.agyclient.app.ui.theme.AgyBubble
import com.agyclient.app.ui.theme.AgyCodeBg
import com.agyclient.app.ui.theme.AgyGreen
import com.agyclient.app.ui.theme.AgyMuted
import com.agyclient.app.ui.theme.AgyPopover
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgyRed
import com.agyclient.app.ui.theme.AgySurface
import com.agyclient.app.ui.theme.AgySurfaceVariant
import com.agyclient.app.ui.theme.AgyText
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    authSession: AuthSession,
    savedAccounts: List<AuthSession> = emptyList(),
    deviceAccounts: List<Account>,
    isAuthenticating: Boolean,
    authMessage: String?,
    remoteInstances: List<RemoteInstance>,
    isRefreshingInstances: Boolean,
    instancesError: String?,
    pendingApprovals: List<PendingApprovalItem> = emptyList(),
    isBatchApproving: Boolean = false,
    batchApproveStatus: String? = null,
    hosts: List<RemoteHost>,
    isBatteryIgnored: Boolean,
    lastCrashReport: String? = null,
    onDismissCrashReport: () -> Unit = {},
    onOpenLogs: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onPickDeviceAccountSignIn: () -> Unit,
    onSignInWithAccount: (Account) -> Unit,
    onSwitchAccount: (AuthSession) -> Unit = {},
    onRemoveSavedAccount: (AuthSession) -> Unit = {},
    onSignInWithBrowserOAuth: () -> Unit,
    onImportCredential: (String) -> Unit,
    onSignOut: () -> Unit,
    onRefreshInstances: () -> Unit,
    onBatchApprove: (List<PendingApprovalItem>) -> Unit = {},
    onOpenPendingConversation: (PendingApprovalItem) -> Unit = {},
    onConnectInstance: (RemoteInstance) -> Unit,
    onPairAndConnectUrl: (url: String, name: String) -> String?,
    onConnectHost: (RemoteHost) -> Unit,
    onRemoveHost: (String) -> Unit,
    onOpenQrScanner: () -> Unit,
    onRequestBatteryExemption: () -> Unit
) {
    val s = LocalAppStrings.current
    var showAddDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = AgyBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = s.homeTitle,
                            color = AgyText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp
                        )
                        Text(
                            text = s.homeSubtitle,
                            color = AgyMuted,
                            fontSize = 11.sp
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenLogs) {
                        Icon(Icons.Rounded.Terminal, contentDescription = s.cdLogs, tint = AgyMuted)
                    }
                    IconButton(onClick = onOpenQrScanner) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = s.cdQrScan, tint = AgyPrimary)
                    }
                    IconButton(onClick = { showImportDialog = true }) {
                        Icon(Icons.Rounded.Key, contentDescription = s.cdImportToken, tint = AgyMuted)
                    }
                    if (!isBatteryIgnored) {
                        IconButton(onClick = onRequestBatteryExemption) {
                            Icon(Icons.Rounded.BatteryChargingFull, contentDescription = s.cdBatteryWhitelist, tint = AgyAmber)
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Rounded.Settings, contentDescription = s.cdSettings, tint = AgyText)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AgySurface)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = AgyPrimary,
                contentColor = AgyBg
            ) {
                Icon(Icons.Rounded.Add, contentDescription = s.cdAddLink)
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!lastCrashReport.isNullOrBlank()) {
                item(key = "last_crash_report") {
                    val clipboard = LocalClipboardManager.current
                    var copiedCrash by remember(lastCrashReport) { mutableStateOf(false) }
                    Surface(
                        color = AgyRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, AgyRed.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = s.crashBannerTitle,
                                color = AgyRed,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = lastCrashReport.take(900),
                                color = AgyText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                maxLines = 12,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    clipboard.setText(AnnotatedString(lastCrashReport))
                                    copiedCrash = true
                                }) {
                                    Text(
                                        text = if (copiedCrash) s.crashCopiedStack else s.crashCopyStack,
                                        color = AgyPrimary,
                                        fontSize = 12.sp
                                    )
                                }
                                TextButton(onClick = onDismissCrashReport) {
                                    Text(s.crashDismiss, color = AgyMuted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            item {
                AccountCard(
                    session = authSession,
                    savedAccounts = savedAccounts,
                    deviceAccounts = deviceAccounts,
                    isAuthenticating = isAuthenticating,
                    authMessage = authMessage,
                    onPickDeviceAccountSignIn = onPickDeviceAccountSignIn,
                    onSignInWithAccount = onSignInWithAccount,
                    onSwitchAccount = onSwitchAccount,
                    onRemoveSavedAccount = onRemoveSavedAccount,
                    onSignInWithBrowserOAuth = onSignInWithBrowserOAuth,
                    onOpenImport = { showImportDialog = true },
                    onSignOut = onSignOut
                )
            }

            if (pendingApprovals.isNotEmpty() || !batchApproveStatus.isNullOrBlank()) {
                item {
                    NeedsYouBatchCard(
                        items = pendingApprovals,
                        isBatchApproving = isBatchApproving,
                        statusText = batchApproveStatus,
                        onBatchApprove = onBatchApprove,
                        onOpenConversation = onOpenPendingConversation
                    )
                }
            }

            if (authSession.hasUsableCredential()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = s.desktopInstancesTitle,
                            color = AgyText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        IconButton(
                            onClick = onRefreshInstances,
                            enabled = !isRefreshingInstances
                        ) {
                            if (isRefreshingInstances) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = AgyPrimary
                                )
                            } else {
                                Icon(Icons.Rounded.Refresh, contentDescription = s.refresh, tint = AgyPrimary)
                            }
                        }
                    }
                }

                if (!instancesError.isNullOrBlank()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(AgyRed.copy(alpha = 0.12f))
                                .border(1.dp, AgyRed.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                .padding(12.dp)
                        ) {
                            Text(text = instancesError, color = AgyRed, fontSize = 12.sp)
                        }
                    }
                }

                if (remoteInstances.isEmpty() && !isRefreshingInstances && instancesError == null) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(AgySurface)
                                .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                                .padding(14.dp)
                        ) {
                            Text(
                                text = s.desktopInstancesEmpty,
                                color = AgyMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                items(remoteInstances.distinctBy { it.uuid }, key = { "inst_${it.uuid}" }) { instance ->
                    InstanceCard(instance = instance, onClick = { onConnectInstance(instance) })
                }
            }

            item {
                Text(
                    text = "${s.savedHostsHeader} (${hosts.size})",
                    color = AgyText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (hosts.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AgySurface)
                            .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                            .padding(16.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = s.noSavedHostsTitle,
                                color = AgyText,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp
                            )
                            Text(
                                text = s.noSavedHostsDesc,
                                color = AgyMuted,
                                fontSize = 12.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { showAddDialog = true }) {
                                    Text(s.pasteLink)
                                }
                                OutlinedButton(onClick = onOpenQrScanner) {
                                    Text(s.scanQr)
                                }
                            }
                        }
                    }
                }
            } else {
                items(hosts.distinctBy { it.id }, key = { it.id }) { host ->
                    SavedHostCard(
                        host = host,
                        onClick = { onConnectHost(host) },
                        onDelete = { onRemoveHost(host.id) }
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddRemoteLinkDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { url, name ->
                val err = onPairAndConnectUrl(url, name)
                if (err == null) showAddDialog = false
                err
            }
        )
    }

    if (showImportDialog) {
        ImportCredentialDialog(
            onDismiss = { showImportDialog = false },
            onConfirm = { raw ->
                onImportCredential(raw)
                showImportDialog = false
            }
        )
    }
}

@Composable
private fun NeedsYouBatchCard(
    items: List<PendingApprovalItem>,
    isBatchApproving: Boolean,
    statusText: String?,
    onBatchApprove: (List<PendingApprovalItem>) -> Unit,
    onOpenConversation: (PendingApprovalItem) -> Unit
) {
    val checkedMap = remember(items) {
        mutableStateMapOf<String, Boolean>().apply {
            items.forEach { put(it.cascadeId, it.preselected) }
        }
    }
    val s = LocalAppStrings.current
    val selectedItems = items.filter { !it.isQuestionOnly && (checkedMap[it.cascadeId] == true) }
    val highRiskCount = items.count { it.riskLevel == ApprovalRiskLevel.HIGH }

    Surface(
        color = AgyPopover,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AgyAmber.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = AgyAmber, modifier = Modifier.size(18.dp))
                    Text(
                        text = "${s.needsApprovalTitle} (${items.size})",
                        color = AgyText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                }
                if (items.any { !it.isQuestionOnly }) {
                    Button(
                        onClick = { onBatchApprove(selectedItems) },
                        enabled = !isBatchApproving && selectedItems.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = AgyGreen, contentColor = AgyBg),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        if (isBatchApproving) {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = AgyBg)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("${s.approveSelected} (${selectedItems.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (highRiskCount > 0) {
                Text(
                    text = if (s.isEn) "$highRiskCount high-risk item(s) unchecked by default; review carefully." else "含 $highRiskCount 项高危命令，默认不勾选；建议审阅后再放行。",
                    color = AgyRed,
                    fontSize = 11.5.sp
                )
            }

            items.forEach { item ->
                val riskColor = when (item.riskLevel) {
                    ApprovalRiskLevel.LOW -> AgyGreen
                    ApprovalRiskLevel.STANDARD -> AgyPrimary
                    ApprovalRiskLevel.HIGH -> AgyRed
                }
                val riskLabel = when (item.riskLevel) {
                    ApprovalRiskLevel.LOW -> s.riskLow
                    ApprovalRiskLevel.STANDARD -> s.riskStandard
                    ApprovalRiskLevel.HIGH -> s.riskHigh
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AgyBubble)
                        .border(1.dp, if (item.riskLevel == ApprovalRiskLevel.HIGH) AgyRed.copy(alpha = 0.45f) else AgyBorder, RoundedCornerShape(12.dp))
                        .clickable { onOpenConversation(item) }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!item.isQuestionOnly) {
                        Checkbox(
                            checked = checkedMap[item.cascadeId] == true,
                            onCheckedChange = { checkedMap[item.cascadeId] = it }
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = riskLabel,
                                color = riskColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(riskColor.copy(alpha = 0.16f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                            Text(
                                text = item.title,
                                color = AgyText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = item.commandPreview,
                            color = AgyMuted,
                            fontFamily = if (item.isCommandPreview) FontFamily.Monospace else FontFamily.SansSerif,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(AgyCodeBg)
                                .padding(horizontal = 7.dp, vertical = 4.dp)
                        )
                    }
                    Text(
                        text = if (item.isQuestionOnly) s.answerBtn else s.inspect,
                        color = AgyPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (!statusText.isNullOrBlank()) {
                Text(text = statusText, color = AgyGreen, fontSize = 12.sp)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountCard(
    session: AuthSession,
    savedAccounts: List<AuthSession>,
    deviceAccounts: List<Account>,
    isAuthenticating: Boolean,
    authMessage: String?,
    onPickDeviceAccountSignIn: () -> Unit,
    onSignInWithAccount: (Account) -> Unit,
    onSwitchAccount: (AuthSession) -> Unit,
    onRemoveSavedAccount: (AuthSession) -> Unit,
    onSignInWithBrowserOAuth: () -> Unit,
    onOpenImport: () -> Unit,
    onSignOut: () -> Unit
) {
    val s = LocalAppStrings.current
    Surface(
        color = AgySurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AgyBorder, RoundedCornerShape(14.dp))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AccountCircle,
                        contentDescription = null,
                        tint = if (session.hasUsableCredential()) AgyGreen else AgyPrimary,
                        modifier = Modifier.size(32.dp)
                    )
                    Column {
                        Text(
                            text = if (session.hasUsableCredential()) {
                                session.email.ifBlank { s.googleSignedInDefault }
                            } else {
                                s.connectDeviceGoogleAccount
                            },
                            color = AgyText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val modeLabel = when (session.mode) {
                            AuthMode.GMS_DIRECT -> s.authModeGms
                            AuthMode.OAUTH_PKCE -> s.authModeOauth
                            AuthMode.BEARER_MANUAL -> s.authModeBearer
                            AuthMode.SAPISID_COOKIE -> s.authModeCookie
                            AuthMode.NONE -> s.authModeNone
                        }
                        Text(text = modeLabel, color = AgyMuted, fontSize = 11.sp)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onOpenImport) {
                        Icon(
                            Icons.Rounded.Key,
                            contentDescription = s.cdImportToken,
                            tint = AgyMuted
                        )
                    }
                    if (session.hasUsableCredential()) {
                        IconButton(onClick = onSignOut) {
                            Icon(Icons.Rounded.Logout, contentDescription = s.cdSignOut, tint = AgyMuted)
                        }
                    }
                }
            }

            if (savedAccounts.isNotEmpty()) {
                val activeKey = session.accountKey()
                Text(
                    text = "${s.savedAccountsTitle} (${savedAccounts.size})",
                    color = AgyMuted,
                    fontSize = 11.sp
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    savedAccounts.distinctBy { it.accountKey() }.forEach { acc ->
                        val isCurrent = acc.accountKey() == activeKey
                        val modeTag = when (acc.mode) {
                            AuthMode.GMS_DIRECT -> "GMS"
                            AuthMode.OAUTH_PKCE -> "OAuth"
                            AuthMode.BEARER_MANUAL -> "Bearer"
                            AuthMode.SAPISID_COOKIE -> "Cookie"
                            AuthMode.NONE -> "-"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isCurrent) AgyPrimary.copy(alpha = 0.14f) else AgyBubble)
                                .border(
                                    1.dp,
                                    if (isCurrent) AgyPrimary.copy(alpha = 0.6f) else AgyBorder,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable(enabled = !isCurrent && !isAuthenticating) { onSwitchAccount(acc) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isCurrent) AgyGreen else AgyMuted.copy(alpha = 0.4f))
                            )
                            Text(
                                text = acc.email.ifBlank { modeTag },
                                color = AgyText,
                                fontSize = 12.5.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = modeTag,
                                color = AgyMuted,
                                fontSize = 10.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(AgyCodeBg)
                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                            Text(
                                text = if (isCurrent) s.currentLabel else s.switchLabel,
                                color = if (isCurrent) AgyGreen else AgyPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                            IconButton(
                                onClick = { onRemoveSavedAccount(acc) },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = s.delete,
                                    tint = AgyMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }
            }

            val unsavedDeviceAccounts = deviceAccounts.filter { dev ->
                savedAccounts.none { it.email.equals(dev.name, ignoreCase = true) }
            }
            if (unsavedDeviceAccounts.isNotEmpty()) {
                Text(
                    text = if (session.hasUsableCredential()) s.otherDeviceAccountsAdd else s.detectedDeviceAccounts,
                    color = AgyMuted,
                    fontSize = 11.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    unsavedDeviceAccounts.forEach { acc ->
                        Text(
                            text = "+ ${acc.name}",
                            color = AgyPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .padding(bottom = 6.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(AgyPrimary.copy(alpha = 0.14f))
                                .border(1.dp, AgyPrimary.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                                .clickable(enabled = !isAuthenticating) { onSignInWithAccount(acc) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!session.hasUsableCredential()) {
                    Button(
                        onClick = onPickDeviceAccountSignIn,
                        enabled = !isAuthenticating,
                        colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isAuthenticating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = AgyBg
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(s.deviceAccountSignIn, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = onSignInWithBrowserOAuth,
                        enabled = !isAuthenticating
                    ) {
                        Text(s.browserOAuth, fontSize = 12.sp, color = AgyText)
                    }
                } else {
                    OutlinedButton(
                        onClick = onPickDeviceAccountSignIn,
                        enabled = !isAuthenticating,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(s.addDeviceAccount, fontSize = 12.sp, color = AgyPrimary)
                    }
                    OutlinedButton(
                        onClick = onSignInWithBrowserOAuth,
                        enabled = !isAuthenticating,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(s.addBrowserAccount, fontSize = 12.sp, color = AgyText)
                    }
                }
            }

            if (!authMessage.isNullOrBlank()) {
                Text(
                    text = authMessage,
                    color = AgyMuted,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun InstanceCard(
    instance: RemoteInstance,
    onClick: () -> Unit
) {
    val dotColor = if (instance.isOnline) AgyGreen else AgyMuted
    Surface(
        color = AgySurface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, if (instance.isOnline) AgyGreen.copy(alpha = 0.45f) else AgyBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Icon(Icons.Rounded.Computer, contentDescription = null, tint = AgyPrimary)
                Column {
                    Text(
                        text = instance.name,
                        color = AgyText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${instance.statusLabel} · v${instance.version.ifBlank { "?" }} · ${instance.uuid.take(12)}...",
                        color = AgyMuted,
                        fontSize = 11.sp
                    )
                }
            }
            val s = LocalAppStrings.current
            Text(
                text = s.connectDirect,
                color = AgyPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(AgyPrimary.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
private fun SavedHostCard(
    host: RemoteHost,
    onClick: () -> Unit,
    onDelete: () -> Unit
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
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Link, contentDescription = null, tint = AgyMuted)
                Column {
                    Text(
                        text = host.name,
                        color = AgyText,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (host.preferredEmail.isNotBlank()) {
                            "${host.preferredEmail} · ${host.url}"
                        } else {
                            host.url
                        },
                        color = AgyMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            val s = LocalAppStrings.current
            IconButton(onClick = onDelete) {
                Icon(Icons.Rounded.Delete, contentDescription = s.delete, tint = AgyMuted)
            }
        }
    }
}

@Composable
private fun AddRemoteLinkDialog(
    onDismiss: () -> Unit,
    onConfirm: (url: String, name: String) -> String?
) {
    val s = LocalAppStrings.current
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AgySurface,
        title = { Text(s.pairDialogTitle, color = AgyText, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = s.pairDialogDesc,
                    color = AgyMuted,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; errorText = null },
                    label = { Text(s.pairDialogUrlLabel) },
                    placeholder = { Text(s.pairDialogUrlPlaceholder, fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(s.pairDialogNameLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                errorText?.takeIf { it.isNotBlank() }?.let { errMsg ->
                    Text(text = errMsg, color = AgyRed, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { errorText = onConfirm(url, name) },
                colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg)
            ) {
                Text(s.connectBtn)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel, color = AgyMuted) }
        }
    )
}

@Composable
private fun ImportCredentialDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val s = LocalAppStrings.current
    var text by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AgySurface,
        title = { Text(s.importDialogTitle, color = AgyText, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = s.importDialogDesc,
                    color = AgyMuted,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(s.importDialogLabel) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (text.isNotBlank()) onConfirm(text) },
                colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg)
            ) {
                Text(s.apply)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel, color = AgyMuted) }
        }
    )
}
