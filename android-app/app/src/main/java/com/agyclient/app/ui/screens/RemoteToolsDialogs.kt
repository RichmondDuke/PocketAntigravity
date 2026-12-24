package com.agyclient.app.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.agyclient.app.data.SandboxPortResponse
import com.agyclient.app.i18n.LocalAppStrings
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
import com.agyclient.app.ui.theme.AgySubtleDivider
import com.agyclient.app.ui.theme.AgySurface
import com.agyclient.app.ui.theme.AgySurfaceObsidian
import com.agyclient.app.ui.theme.AgyText

data class RemoteTerminalUiState(
    val terminalId: String = "",
    val title: String = "",
    val cwd: String = "",
    val output: String = "",
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val exitCode: Int? = null,
    val error: String? = null
)

data class SandboxPreviewUiState(
    val portText: String = "3000",
    val pathText: String = "/",
    val isLoading: Boolean = false,
    val response: SandboxPortResponse? = null,
    val error: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteTerminalDialog(
    state: RemoteTerminalUiState,
    onReconnect: () -> Unit,
    onSendCommand: (String) -> Unit,
    onSendInterrupt: () -> Unit,
    onClearOutput: () -> Unit,
    onQuoteText: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val s = LocalAppStrings.current
    var commandText by remember { mutableStateOf("") }
    val scrollState = rememberScrollState()

    LaunchedEffect(state.output.length) {
        scrollState.scrollTo(scrollState.maxValue)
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
                                    text = state.title.ifBlank { s.remoteTerminalTitle },
                                    color = AgyText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = when {
                                    state.isConnecting -> s.transportConnecting
                                    state.exitCode != null -> "exit=${state.exitCode}"
                                    state.cwd.isNotBlank() -> state.cwd
                                    state.isConnected -> s.transportP2p
                                    else -> s.transportDisconnected
                                }
                                Text(
                                    text = sub,
                                    color = when {
                                        state.isConnected -> AgyGreen
                                        state.isConnecting -> AgyAmber
                                        else -> AgyMuted
                                    },
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        actions = {
                            TextButton(onClick = onClearOutput) {
                                Text(s.clear, color = AgyMuted, fontSize = 12.sp)
                            }
                            IconButton(onClick = onReconnect) {
                                Icon(Icons.Rounded.Refresh, contentDescription = s.reconnect, tint = AgyPrimary)
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = AgySurfaceObsidian)
                    )
                    if (state.isConnecting) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = AgyPrimary)
                    }
                    Divider(color = AgySubtleDivider, thickness = 1.dp)
                }
            },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AgySurfaceObsidian)
                        .border(1.dp, AgySubtleDivider)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TerminalChip("Ctrl+C", AgyRed) { onSendInterrupt() }
                        TerminalChip("git status", AgyCyan) { onSendCommand("git status") }
                        TerminalChip("ls", AgyText) { onSendCommand("ls") }
                        TerminalChip("dir", AgyText) { onSendCommand("dir") }
                        TerminalChip("pwd", AgyText) { onSendCommand("pwd") }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = commandText,
                            onValueChange = { commandText = it },
                            placeholder = { Text(s.remoteTerminalHint, color = AgyMuted, fontSize = 12.5.sp) },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(
                                color = AgyText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (commandText.isNotEmpty()) {
                                        onSendCommand(commandText)
                                        commandText = ""
                                    }
                                }
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AgyPrimary.copy(alpha = 0.7f),
                                unfocusedBorderColor = AgyBorder,
                                focusedContainerColor = AgyBg,
                                unfocusedContainerColor = AgyBg
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                onSendCommand(commandText)
                                commandText = ""
                            },
                            enabled = state.isConnected
                        ) {
                            Icon(
                                Icons.Rounded.Send,
                                contentDescription = s.send,
                                tint = if (state.isConnected) AgyPrimary else AgyMuted
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!state.error.isNullOrBlank()) {
                    Text(
                        text = state.error,
                        color = AgyRed,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgyRed.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AgyCodeBg)
                        .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
                        .verticalScroll(scrollState)
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    SelectionContainer {
                        Text(
                            text = state.output.ifBlank {
                                if (state.isConnecting) s.transportConnecting else s.remoteTerminalEmpty
                            },
                            color = AgyBodyText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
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
private fun TerminalChip(label: String, tint: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(
        text = label,
        color = tint,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(AgyBubble)
            .border(1.dp, AgyBorder, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SandboxPreviewDialog(
    state: SandboxPreviewUiState,
    onFetch: (port: Int, path: String) -> Unit,
    onQuoteText: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val s = LocalAppStrings.current
    var portInput by remember(state.portText) { mutableStateOf(state.portText) }
    var pathInput by remember(state.pathText) { mutableStateOf(state.pathText) }
    var showRaw by remember { mutableStateOf(false) }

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
                                    text = s.localhostPreviewTitle,
                                    color = AgyText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp
                                )
                                val resp = state.response
                                val sub = if (resp != null) {
                                    "HTTP ${resp.statusCode} · ${resp.contentType.ifBlank { "bytes=${resp.body.size}" }}" +
                                        if (resp.truncated) " · ${s.truncatedTag}" else ""
                                } else {
                                    "127.0.0.1:${portInput.trim()}${pathInput.trim().ifBlank { "/" }}"
                                }
                                Text(text = sub, color = AgyMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        actions = {
                            if (state.response?.isHtml == true) {
                                TextButton(onClick = { showRaw = !showRaw }) {
                                    Text(if (showRaw) s.viewRendered else s.viewSource, color = AgyPrimary, fontSize = 12.sp)
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = AgySurfaceObsidian)
                    )
                    if (state.isLoading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = AgyPrimary)
                    }
                    Divider(color = AgySubtleDivider, thickness = 1.dp)
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text(s.portLabel, fontSize = 11.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AgyPrimary,
                            unfocusedBorderColor = AgyBorder,
                            focusedTextColor = AgyText,
                            unfocusedTextColor = AgyText,
                            focusedContainerColor = AgySurface,
                            unfocusedContainerColor = AgySurface
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(0.32f)
                    )
                    OutlinedTextField(
                        value = pathInput,
                        onValueChange = { pathInput = it },
                        label = { Text(s.pathLabel, fontSize = 11.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AgyPrimary,
                            unfocusedBorderColor = AgyBorder,
                            focusedTextColor = AgyText,
                            unfocusedTextColor = AgyText,
                            focusedContainerColor = AgySurface,
                            unfocusedContainerColor = AgySurface
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(0.48f)
                    )
                    Button(
                        onClick = {
                            val p = portInput.toIntOrNull() ?: return@Button
                            onFetch(p, pathInput.ifBlank { "/" })
                        },
                        enabled = !state.isLoading && (portInput.toIntOrNull() in 1..65535),
                        colors = ButtonDefaults.buttonColors(containerColor = AgyPrimary, contentColor = AgyBg),
                        modifier = Modifier.weight(0.20f)
                    ) {
                        Text(s.open, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("3000", "5173", "8080", "8000", "4200").forEach { preset ->
                        TerminalChip(":$preset", if (portInput == preset) AgyPrimary else AgyMuted) {
                            portInput = preset
                            onFetch(preset.toInt(), pathInput.ifBlank { "/" })
                        }
                    }
                }

                if (!state.error.isNullOrBlank()) {
                    Text(
                        text = state.error,
                        color = AgyRed,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgyRed.copy(alpha = 0.12f))
                            .padding(10.dp)
                    )
                }

                val resp = state.response
                when {
                    resp == null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(12.dp))
                                .background(AgySurface)
                                .border(1.dp, AgyBorder, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(s.localhostPreviewEmpty, color = AgyMuted, fontSize = 12.5.sp)
                        }
                    }
                    resp.isHtml && !showRaw -> {
                        val basePort = portInput.toIntOrNull() ?: 3000
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.domStorageEnabled = true
                                    webViewClient = WebViewClient()
                                }
                            },
                            update = { webView ->
                                val baseUrl = "http://127.0.0.1:$basePort/"
                                webView.loadDataWithBaseURL(baseUrl, resp.bodyText, "text/html", "UTF-8", null)
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                        )
                    }
                    else -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(12.dp))
                                .background(AgyCodeBg)
                                .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            SelectionContainer {
                                Text(
                                    text = resp.bodyText,
                                    color = AgyBodyText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
}
