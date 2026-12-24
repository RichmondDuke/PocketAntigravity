package com.agyclient.app.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.IndeterminateCheckBox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Report
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WrapText
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agyclient.app.i18n.AppI18n
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.ui.theme.AgyAmber
import com.agyclient.app.ui.theme.AgyBodyText
import com.agyclient.app.ui.theme.AgyBorder
import com.agyclient.app.ui.theme.AgyCodeBg
import com.agyclient.app.ui.theme.AgyCyan
import com.agyclient.app.ui.theme.AgyGreen
import com.agyclient.app.ui.theme.AgyInlineCodeBg
import com.agyclient.app.ui.theme.AgyMuted
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgyRed
import com.agyclient.app.ui.theme.AgySubMuted
import com.agyclient.app.ui.theme.AgySubtleDivider
import com.agyclient.app.ui.theme.AgySurfaceVariant
import com.agyclient.app.ui.theme.AgyText
import com.agyclient.app.ui.theme.AgyViolet
import com.agyclient.app.ui.theme.AgyWell
import kotlinx.coroutines.delay

/**
 * Antigravity / PocketIon-aligned GFM + Callout Rich Markdown parser and Compose renderer.
 */
sealed class AgyMdBlock {
    data class Heading(val level: Int, val text: String) : AgyMdBlock()
    data class Paragraph(val text: String) : AgyMdBlock()
    data class CodeBlock(val language: String, val code: String) : AgyMdBlock()
    data class Blockquote(val alertKind: String?, val lines: List<String>) : AgyMdBlock()
    data class ListBlock(val items: List<MdListItem>) : AgyMdBlock()
    data class TableBlock(val headers: List<String>, val rows: List<List<String>>) : AgyMdBlock()
    object ThematicBreak : AgyMdBlock()
}

data class MdListItem(
    val indent: Int,
    val orderedNum: String?,
    val taskState: Char?, // ' ', 'x', '/' or null
    val text: String
)

object AgyMarkdownParser {
    private val headingRegex = Regex("^(#{1,6})\\s+(.*?)(?:\\s+#+\\s*)?$")
    private val alertRegex = Regex("^\\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\\]\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val taskRegex = Regex("^(\\s*)[-*+]\\s+\\[([ xX/])\\]\\s+(.*)$")
    private val bulletRegex = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val orderedRegex = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val hrRegex = Regex("^([-*_])(?:\\s*\\1){2,}\\s*$")

    fun parse(markdown: String): List<AgyMdBlock> {
        val norm = markdown.replace("\r\n", "\n").replace("\r", "\n")
        if (norm.isBlank()) return emptyList()
        val lines = norm.split('\n')
        val out = ArrayList<AgyMdBlock>()
        var i = 0
        val n = lines.size

        while (i < n) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.isEmpty()) {
                i++
                continue
            }

            // Fenced code blocks supporting 3+ backticks or tildes (and streaming unclosed fences)
            val fence = matchFence(trimmed)
            if (fence != null) {
                val (ch, fLen, lang) = fence
                val codeLines = ArrayList<String>()
                i++
                while (i < n) {
                    val t = lines[i].trim()
                    if (isFenceClose(t, ch, fLen)) {
                        i++
                        break
                    }
                    codeLines.add(lines[i])
                    i++
                }
                out.add(AgyMdBlock.CodeBlock(lang, codeLines.joinToString("\n").trimEnd()))
                continue
            }

            // ATX Heading
            val headingMatch = headingRegex.matchEntire(trimmed)
            if (headingMatch != null) {
                out.add(AgyMdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim()))
                i++
                continue
            }

            // Horizontal rule
            if (hrRegex.matches(trimmed)) {
                out.add(AgyMdBlock.ThematicBreak)
                i++
                continue
            }

            // Blockquote / GitHub Alert callout
            if (trimmed.startsWith(">")) {
                val qLines = ArrayList<String>()
                while (i < n && lines[i].trim().startsWith(">")) {
                    val stripped = lines[i].trim().removePrefix(">").let {
                        if (it.startsWith(" ")) it.substring(1) else it
                    }
                    qLines.add(stripped)
                    i++
                }
                var alertKind: String? = null
                if (qLines.isNotEmpty()) {
                    alertRegex.matchEntire(qLines[0].trim())?.let { am ->
                        alertKind = am.groupValues[1].uppercase()
                        val rest = am.groupValues[2].trim()
                        qLines.removeAt(0)
                        if (rest.isNotEmpty()) qLines.add(0, rest)
                    }
                }
                out.add(AgyMdBlock.Blockquote(alertKind, qLines))
                continue
            }

            // GFM Table (header + |---|---| separator)
            if (i + 1 < n && trimmed.contains('|') && isTableSeparator(lines[i + 1].trim())) {
                val headers = splitTableRow(trimmed)
                i += 2
                val rows = ArrayList<List<String>>()
                while (i < n && lines[i].trim().contains('|') && lines[i].trim().isNotEmpty()) {
                    rows.add(splitTableRow(lines[i].trim()))
                    i++
                }
                out.add(AgyMdBlock.TableBlock(headers, rows))
                continue
            }

            // Lists (bullet, ordered, task)
            if (isListLine(line)) {
                val items = ArrayList<MdListItem>()
                while (i < n) {
                    val cur = lines[i]
                    val parsedItem = parseListItem(cur)
                    if (parsedItem != null) {
                        items.add(parsedItem)
                        i++
                    } else if (cur.isNotBlank() && (cur.startsWith("  ") || cur.startsWith("\t")) && items.isNotEmpty()) {
                        val last = items.removeAt(items.lastIndex)
                        items.add(last.copy(text = "${last.text}\n${cur.trim()}"))
                        i++
                    } else {
                        break
                    }
                }
                out.add(AgyMdBlock.ListBlock(items))
                continue
            }

            // Paragraph until blank line or structural opener
            val paraLines = ArrayList<String>()
            while (i < n) {
                val l = lines[i]
                val lt = l.trim()
                if (lt.isEmpty()) break
                if (paraLines.isNotEmpty() && (
                        matchFence(lt) != null ||
                            headingRegex.matches(lt) ||
                            hrRegex.matches(lt) ||
                            lt.startsWith(">") ||
                            isListLine(l) ||
                            (i + 1 < n && lt.contains('|') && isTableSeparator(lines[i + 1].trim()))
                        )
                ) {
                    break
                }
                paraLines.add(lt)
                i++
            }
            if (paraLines.isNotEmpty()) {
                out.add(AgyMdBlock.Paragraph(paraLines.joinToString("\n")))
            } else {
                i++
            }
        }
        return out
    }

    private fun matchFence(trimmed: String): Triple<Char, Int, String>? {
        if (trimmed.length < 3) return null
        val ch = trimmed[0]
        if (ch != '`' && ch != '~') return null
        var count = 0
        while (count < trimmed.length && trimmed[count] == ch) count++
        if (count < 3) return null
        val info = trimmed.substring(count).trim()
        if (ch == '`' && info.contains('`')) return null
        return Triple(ch, count, info.substringBefore(' '))
    }

    private fun isFenceClose(trimmed: String, ch: Char, openLen: Int): Boolean {
        if (trimmed.length < openLen) return false
        var count = 0
        while (count < trimmed.length && trimmed[count] == ch) count++
        return count >= openLen && trimmed.substring(count).isBlank()
    }

    private fun isTableSeparator(trimmed: String): Boolean {
        val core = trimmed.trim('|').trim()
        if (core.isEmpty() || !trimmed.contains('-')) return false
        val cells = core.split('|')
        return cells.all { cell ->
            val c = cell.trim()
            c.isNotEmpty() && c.all { it == '-' || it == ':' }
        }
    }

    private fun splitTableRow(trimmed: String): List<String> {
        var row = trimmed
        if (row.startsWith("|")) row = row.substring(1)
        if (row.endsWith("|")) row = row.substring(0, row.length - 1)
        return row.split('|').map { it.trim() }
    }

    private fun isListLine(line: String): Boolean =
        taskRegex.matches(line) || bulletRegex.matches(line) || orderedRegex.matches(line)

    private fun parseListItem(line: String): MdListItem? {
        taskRegex.matchEntire(line)?.let { m ->
            val indent = m.groupValues[1].length / 2
            val ch = m.groupValues[2].firstOrNull()?.lowercaseChar() ?: ' '
            return MdListItem(indent, null, ch, m.groupValues[3])
        }
        bulletRegex.matchEntire(line)?.let { m ->
            return MdListItem(m.groupValues[1].length / 2, null, null, m.groupValues[2])
        }
        orderedRegex.matchEntire(line)?.let { m ->
            return MdListItem(m.groupValues[1].length / 2, m.groupValues[2], null, m.groupValues[3])
        }
        return null
    }
}

@Composable
fun AntigravityMarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    textColor: Color = AgyBodyText,
    fontSizeSp: Int = 15,
    lineHeightSp: Int = 22,
    onLocalFileClick: ((String) -> Unit)? = null
) {
    val blocks = remember(markdown) { AgyMarkdownParser.parse(markdown) }
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    val onLinkTap: (String) -> Unit = remember(uriHandler, clipboard, context, onLocalFileClick) {
        { target ->
            val t = target.trim()
            if (t.startsWith("http://", true) || t.startsWith("https://", true)) {
                runCatching { uriHandler.openUri(t) }
            } else if (onLocalFileClick != null) {
                onLocalFileClick(t)
            } else {
                val cleanPath = t.removePrefix("file:///")
                clipboard.setText(AnnotatedString(cleanPath))
                Toast.makeText(context, "${AppI18n.current.mdCopiedPathPrefix} $cleanPath", Toast.LENGTH_SHORT).show()
            }
        }
    }

    SelectionContainer {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            blocks.forEach { block ->
                when (block) {
                    is AgyMdBlock.Heading -> {
                        val hSize = when (block.level) {
                            1 -> 20.sp
                            2 -> 18.sp
                            3 -> 16.sp
                            else -> 15.sp
                        }
                        val hLh = when (block.level) {
                            1 -> 26.sp
                            2 -> 24.sp
                            3 -> 22.sp
                            else -> 21.sp
                        }
                        MdInlineText(
                            text = block.text,
                            baseStyle = TextStyle(
                                color = AgyText,
                                fontSize = hSize,
                                lineHeight = hLh,
                                fontWeight = FontWeight.SemiBold
                            ),
                            onLinkClick = onLinkTap,
                            modifier = Modifier.padding(top = if (block.level <= 2) 4.dp else 2.dp)
                        )
                    }

                    is AgyMdBlock.Paragraph -> {
                        MdInlineText(
                            text = block.text,
                            baseStyle = TextStyle(
                                color = textColor,
                                fontSize = fontSizeSp.sp,
                                lineHeight = lineHeightSp.sp
                            ),
                            onLinkClick = onLinkTap
                        )
                    }

                    is AgyMdBlock.CodeBlock -> {
                        MdCodeBlockCard(language = block.language, code = block.code)
                    }

                    is AgyMdBlock.Blockquote -> {
                        MdCalloutOrQuoteBlock(
                            alertKind = block.alertKind,
                            lines = block.lines,
                            onLinkClick = onLinkTap
                        )
                    }

                    is AgyMdBlock.ListBlock -> {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            block.items.forEach { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = (item.indent.coerceAtMost(4) * 14).dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    DisableSelection {
                                        when {
                                            item.taskState != null -> {
                                                val (icon, tint) = when (item.taskState) {
                                                    'x' -> Icons.Rounded.CheckBox to AgyGreen
                                                    '/' -> Icons.Rounded.IndeterminateCheckBox to AgyPrimary
                                                    else -> Icons.Rounded.CheckBoxOutlineBlank to AgyMuted
                                                }
                                                Icon(
                                                    imageVector = icon,
                                                    contentDescription = null,
                                                    tint = tint,
                                                    modifier = Modifier
                                                        .padding(top = 3.dp)
                                                        .size(16.dp)
                                                )
                                            }
                                            item.orderedNum != null -> {
                                                Text(
                                                    text = "${item.orderedNum}.",
                                                    color = AgyMuted,
                                                    fontSize = fontSizeSp.sp,
                                                    lineHeight = lineHeightSp.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                            else -> {
                                                Text(
                                                    text = "•",
                                                    color = AgyPrimary,
                                                    fontSize = fontSizeSp.sp,
                                                    lineHeight = lineHeightSp.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                    MdInlineText(
                                        text = item.text,
                                        baseStyle = TextStyle(
                                            color = textColor,
                                            fontSize = fontSizeSp.sp,
                                            lineHeight = lineHeightSp.sp
                                        ),
                                        onLinkClick = onLinkTap,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    is AgyMdBlock.TableBlock -> {
                        MdTableCard(headers = block.headers, rows = block.rows, onLinkClick = onLinkTap)
                    }

                    AgyMdBlock.ThematicBreak -> {
                        Divider(
                            color = AgySubtleDivider,
                            thickness = 1.dp,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MdCodeBlockCard(
    language: String,
    code: String
) {
    val clipboard = LocalClipboardManager.current
    var wrapText by remember(code) { mutableStateOf(false) }
    var copied by remember(code) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_400L)
            copied = false
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = AgyCodeBg,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AgyBorder, RoundedCornerShape(12.dp))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DisableSelection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AgySurfaceVariant.copy(alpha = 0.5f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                Text(
                    text = language.ifBlank { "code" },
                    color = AgyPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val s = LocalAppStrings.current
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { wrapText = !wrapText }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            Icons.Rounded.WrapText,
                            contentDescription = s.mdWrap,
                            tint = if (wrapText) AgyPrimary else AgyMuted,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (wrapText) s.mdWrapped else s.mdWrap,
                            color = if (wrapText) AgyPrimary else AgyMuted,
                            fontSize = 11.sp
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                clipboard.setText(AnnotatedString(code))
                                copied = true
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = s.mdCopyCode,
                            tint = if (copied) AgyGreen else AgyMuted,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (copied) s.copied else s.copy,
                            color = if (copied) AgyGreen else AgyMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }
            }
            Divider(color = AgySubtleDivider, thickness = 1.dp)
            Box(
                modifier = if (wrapText) {
                    Modifier
                        .fillMaxWidth()
                        .padding(10.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp)
                }
            ) {
                Text(
                    text = code,
                    color = AgyText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

@Composable
private fun MdCalloutOrQuoteBlock(
    alertKind: String?,
    lines: List<String>,
    onLinkClick: (String) -> Unit
) {
    val s = LocalAppStrings.current
    val (accent, label, icon) = when (alertKind) {
        "NOTE" -> Triple(AgyPrimary, s.mdCalloutNote, Icons.Rounded.Info)
        "TIP" -> Triple(AgyGreen, s.mdCalloutTip, Icons.Rounded.Lightbulb)
        "IMPORTANT" -> Triple(AgyViolet, s.mdCalloutImportant, Icons.Rounded.PriorityHigh)
        "WARNING" -> Triple(AgyAmber, s.mdCalloutWarning, Icons.Rounded.Warning)
        "CAUTION" -> Triple(AgyRed, s.mdCalloutCaution, Icons.Rounded.Report)
        else -> Triple(AgyMuted, null, null)
    }
    val bgColor = if (alertKind != null) accent.copy(alpha = 0.09f) else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(accent)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp, vertical = if (alertKind != null) 8.dp else 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (label != null && icon != null) {
                DisableSelection {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                        Text(
                            text = label,
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            val bodyText = lines.joinToString("\n")
            if (bodyText.isNotBlank()) {
                MdInlineText(
                    text = bodyText,
                    baseStyle = TextStyle(
                        color = if (alertKind != null) AgyText else AgyMuted,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    ),
                    onLinkClick = onLinkClick
                )
            }
        }
    }
}

@Composable
private fun MdTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    onLinkClick: (String) -> Unit
) {
    val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgyCodeBg,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AgyBorder, RoundedCornerShape(10.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier
                    .background(AgySurfaceVariant)
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            ) {
                for (c in 0 until colCount) {
                    MdInlineText(
                        text = headers.getOrElse(c) { "" },
                        baseStyle = TextStyle(
                            color = AgyText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        onLinkClick = onLinkClick,
                        modifier = Modifier
                            .width(120.dp)
                            .padding(end = 8.dp)
                    )
                }
            }
            Divider(color = AgyBorder, thickness = 1.dp)
            rows.forEachIndexed { rIdx, r ->
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    for (c in 0 until colCount) {
                        MdInlineText(
                            text = r.getOrElse(c) { "" },
                            baseStyle = TextStyle(
                                color = AgyBodyText,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            ),
                            onLinkClick = onLinkClick,
                            modifier = Modifier
                                .width(120.dp)
                                .padding(end = 8.dp)
                        )
                    }
                }
                if (rIdx < rows.lastIndex) {
                    Divider(color = AgySubtleDivider, thickness = 1.dp)
                }
            }
        }
    }
}

private const val LINK_TAG = "AGY_URL"

@Composable
private fun MdInlineText(
    text: String,
    baseStyle: TextStyle,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val annotated = remember(text) { buildMdAnnotatedString(text) }
    var layoutResult by remember(annotated) { mutableStateOf<TextLayoutResult?>(null) }
    val hasLinks = remember(annotated) {
        annotated.getStringAnnotations(LINK_TAG, 0, annotated.length).isNotEmpty()
    }
    val tapModifier = if (hasLinks) {
        modifier.pointerInput(annotated) {
            detectTapGestures { pos ->
                val layout = layoutResult ?: return@detectTapGestures
                val offset = layout.getOffsetForPosition(pos)
                annotated.getStringAnnotations(LINK_TAG, offset, offset).firstOrNull()?.let { ann ->
                    onLinkClick(ann.item)
                }
            }
        }
    } else {
        modifier
    }
    Text(
        text = annotated,
        style = baseStyle,
        modifier = tapModifier,
        onTextLayout = { layoutResult = it }
    )
}

fun buildMdAnnotatedString(src: String): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        val n = src.length
        while (i < n) {
            when {
                // Inline code `...`
                src[i] == '`' -> {
                    val end = src.indexOf('`', i + 1)
                    if (end > i + 1) {
                        val code = src.substring(i + 1, end)
                        pushStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = AgyInlineCodeBg,
                                color = AgyCyan,
                                fontSize = 13.sp
                            )
                        )
                        append(" $code ")
                        pop()
                        i = end + 1
                    } else {
                        append(src[i++])
                    }
                }

                // Markdown image ![alt](url) or link [label](url)
                src[i] == '[' || (src[i] == '!' && i + 1 < n && src[i + 1] == '[') -> {
                    val isImg = src[i] == '!'
                    val openBracket = if (isImg) i + 1 else i
                    val closeBracket = src.indexOf(']', openBracket + 1)
                    val openParen = if (closeBracket > openBracket && closeBracket + 1 < n && src[closeBracket + 1] == '(') closeBracket + 1 else -1
                    val closeParen = if (openParen > 0) src.indexOf(')', openParen + 1) else -1
                    if (closeBracket >= openBracket + 1 && closeParen > openParen) {
                        val rawLabel = src.substring(openBracket + 1, closeBracket)
                        val label = if (isImg) {
                            val prefix = if (AppI18n.isEnglish) "Image" else "图片"
                            val defPrev = AppI18n.current.previewLabel
                            "[$prefix: ${rawLabel.ifBlank { defPrev }}]"
                        } else rawLabel
                        val url = src.substring(openParen + 1, closeParen).trim()
                        pushStringAnnotation(LINK_TAG, url)
                        pushStyle(
                            SpanStyle(
                                color = if (isImg) AgyViolet else AgyPrimary,
                                textDecoration = TextDecoration.Underline,
                                fontWeight = FontWeight.Medium
                            )
                        )
                        append(label)
                        pop()
                        pop()
                        i = closeParen + 1
                    } else {
                        append(src[i++])
                    }
                }

                // Bold + Italic ***...***
                src.startsWith("***", i) -> {
                    val end = src.indexOf("***", i + 3)
                    if (end > i + 3) {
                        pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic, color = AgyText))
                        append(src.substring(i + 3, end))
                        pop()
                        i = end + 3
                    } else {
                        append("***"); i += 3
                    }
                }

                // Bold **...** or __...__
                src.startsWith("**", i) || src.startsWith("__", i) -> {
                    val delim = src.substring(i, i + 2)
                    val end = src.indexOf(delim, i + 2)
                    if (end > i + 2) {
                        pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = AgyText))
                        append(src.substring(i + 2, end))
                        pop()
                        i = end + 2
                    } else {
                        append(delim); i += 2
                    }
                }

                // Strikethrough ~~...~~
                src.startsWith("~~", i) -> {
                    val end = src.indexOf("~~", i + 2)
                    if (end > i + 2) {
                        pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = AgySubMuted))
                        append(src.substring(i + 2, end))
                        pop()
                        i = end + 2
                    } else {
                        append("~~"); i += 2
                    }
                }

                // Italic *...*
                src[i] == '*' -> {
                    val end = src.indexOf('*', i + 1)
                    if (end > i + 1 && src[i + 1] != ' ' && src[end - 1] != ' ') {
                        pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                        append(src.substring(i + 1, end))
                        pop()
                        i = end + 1
                    } else {
                        append(src[i++])
                    }
                }

                // Bare URL https://... or http://...
                src.startsWith("https://", i) || src.startsWith("http://", i) -> {
                    var end = i
                    while (end < n && !src[end].isWhitespace() && src[end] != ')' && src[end] != ']') end++
                    val url = src.substring(i, end)
                    pushStringAnnotation(LINK_TAG, url)
                    pushStyle(SpanStyle(color = AgyPrimary, textDecoration = TextDecoration.Underline))
                    append(url)
                    pop()
                    pop()
                    i = end
                }

                else -> {
                    append(src[i++])
                }
            }
        }
    }
}
