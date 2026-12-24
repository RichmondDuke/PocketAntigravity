package com.agyclient.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Rect
import android.os.Build
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import com.agyclient.app.i18n.AppI18n
import kotlin.math.roundToInt

/**
 * Formats selected text as a markdown blockquote prefix ready for composer follow-up.
 */
fun formatQuotedSelection(raw: String): String {
    val clean = raw.replace("\r\n", "\n").replace("\r", "\n").trim()
    if (clean.isEmpty()) return ""
    val clipped = if (clean.length > 2000) clean.take(2000) + "..." else clean
    return clipped.lines().joinToString("\n") { "> $it" } + "\n\n"
}

/**
 * Native Android floating ActionMode TextToolbar replacing Compose 1.4.3's copy-only toolbar.
 * Exposes Copy, Quote & Ask (read-only selection), Cut/Paste/Select All (editable fields),
 * and third-party ACTION_PROCESS_TEXT handlers (Translate, Search, etc.).
 */
class AgyTextToolbar(
    private val view: View,
    private val context: Context,
    private val onQuoteText: (String) -> Unit
) : TextToolbar {

    private var actionMode: ActionMode? = null
    override var status: TextToolbarStatus = TextToolbarStatus.Hidden
        private set

    override fun showMenu(
        rect: androidx.compose.ui.geometry.Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?
    ) {
        val currentRect = Rect(
            rect.left.roundToInt(),
            rect.top.roundToInt(),
            rect.right.roundToInt(),
            rect.bottom.roundToInt()
        )
        hide()
        val isReadOnlySelection = onCopyRequested != null && onPasteRequested == null && onCutRequested == null
        val externalProcessTextApps = if (onCopyRequested != null) {
            queryExternalProcessTextApps(context)
        } else {
            emptyList()
        }

        val callback = object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                val isEn = AppI18n.isEnglish
                var order = 0
                if (onCopyRequested != null) {
                    menu.add(Menu.NONE, MENU_COPY, order++, if (isEn) "Copy" else "复制")
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                }
                if (isReadOnlySelection) {
                    menu.add(Menu.NONE, MENU_QUOTE_ASK, order++, if (isEn) "Quote & Ask" else "引用追问")
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                }
                if (onCutRequested != null) {
                    menu.add(Menu.NONE, MENU_CUT, order++, if (isEn) "Cut" else "剪切")
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                }
                if (onPasteRequested != null) {
                    menu.add(Menu.NONE, MENU_PASTE, order++, if (isEn) "Paste" else "粘贴")
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                }
                if (onSelectAllRequested != null) {
                    menu.add(Menu.NONE, MENU_SELECT_ALL, order++, if (isEn) "Select All" else "全选")
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                }
                externalProcessTextApps.forEachIndexed { idx, info ->
                    val label = runCatching { info.loadLabel(context.packageManager) }
                        .getOrNull()?.toString()?.takeIf { it.isNotBlank() }
                        ?: return@forEachIndexed
                    menu.add(Menu.NONE, MENU_PROCESS_TEXT_BASE + idx, order++, label)
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                }
                return menu.size() > 0
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                when {
                    item.itemId == MENU_COPY -> {
                        onCopyRequested?.invoke()
                        hide()
                        return true
                    }
                    item.itemId == MENU_QUOTE_ASK -> {
                        val selected = extractSelectedText(context, onCopyRequested)
                        hide()
                        if (selected.isNotBlank()) {
                            onQuoteText(selected)
                        }
                        return true
                    }
                    item.itemId == MENU_CUT -> {
                        onCutRequested?.invoke()
                        hide()
                        return true
                    }
                    item.itemId == MENU_PASTE -> {
                        onPasteRequested?.invoke()
                        hide()
                        return true
                    }
                    item.itemId == MENU_SELECT_ALL -> {
                        onSelectAllRequested?.invoke()
                        return true
                    }
                    item.itemId >= MENU_PROCESS_TEXT_BASE -> {
                        val idx = item.itemId - MENU_PROCESS_TEXT_BASE
                        val target = externalProcessTextApps.getOrNull(idx)
                        if (target != null) {
                            val selected = extractSelectedText(context, onCopyRequested)
                            hide()
                            if (selected.isNotBlank()) {
                                launchProcessText(context, target, selected)
                            }
                        } else {
                            hide()
                        }
                        return true
                    }
                    else -> return false
                }
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                if (actionMode === mode) {
                    actionMode = null
                    status = TextToolbarStatus.Hidden
                }
            }

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                outRect.set(currentRect)
            }
        }

        val started = runCatching { view.startActionMode(callback, ActionMode.TYPE_FLOATING) }.getOrNull()
        if (started != null) {
            actionMode = started
            status = TextToolbarStatus.Shown
        }
    }

    override fun hide() {
        val current = actionMode
        actionMode = null
        status = TextToolbarStatus.Hidden
        current?.finish()
    }

    private fun extractSelectedText(context: Context, onCopyRequested: (() -> Unit)?): String {
        if (onCopyRequested == null) return ""
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        val previous: ClipData? = runCatching { cm.primaryClip }.getOrNull()
        val prevText = runCatching { previous?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
        var copiedText = ""
        return try {
            onCopyRequested.invoke()
            copiedText = runCatching {
                cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
            }.getOrNull().orEmpty()
            copiedText.trim()
        } finally {
            runCatching {
                when {
                    previous == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                        cm.clearPrimaryClip()
                    }
                    previous != null && prevText != copiedText -> {
                        cm.setPrimaryClip(previous)
                    }
                }
            }
        }
    }

    private fun queryExternalProcessTextApps(context: Context): List<ResolveInfo> {
        val probe = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        }
        return runCatching {
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentActivities(
                    probe,
                    PackageManager.ResolveInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentActivities(probe, 0)
            }
            list.filter { it.activityInfo?.packageName != context.packageName }
                .take(4)
        }.getOrDefault(emptyList())
    }

    private fun launchProcessText(context: Context, info: ResolveInfo, selected: String) {
        val ai = info.activityInfo ?: return
        val intent = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, selected)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            setClassName(ai.packageName, ai.name)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private companion object {
        const val MENU_COPY = 1
        const val MENU_QUOTE_ASK = 2
        const val MENU_CUT = 3
        const val MENU_PASTE = 4
        const val MENU_SELECT_ALL = 5
        const val MENU_PROCESS_TEXT_BASE = 100
    }
}

@Composable
fun ProvideAgyTextToolbar(
    onQuoteText: (String) -> Unit,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    val context = LocalContext.current
    val latestOnQuote by rememberUpdatedState(onQuoteText)
    val toolbar = remember(view, context) {
        AgyTextToolbar(view = view, context = context, onQuoteText = { latestOnQuote(it) })
    }
    DisposableEffect(toolbar) {
        onDispose { toolbar.hide() }
    }
    CompositionLocalProvider(LocalTextToolbar provides toolbar, content = content)
}
