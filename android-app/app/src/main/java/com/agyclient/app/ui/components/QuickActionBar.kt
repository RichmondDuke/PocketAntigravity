package com.agyclient.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agyclient.app.i18n.LocalAppStrings
import com.agyclient.app.ui.theme.AgyBorder
import com.agyclient.app.ui.theme.AgyCyan
import com.agyclient.app.ui.theme.AgyPrimary
import com.agyclient.app.ui.theme.AgySurfaceVariant
import com.agyclient.app.ui.theme.AgyText

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QuickActionBar(
    snippets: List<String>,
    onOpenFilePicker: () -> Unit,
    onOpenSlashPicker: () -> Unit,
    onInsertText: (String) -> Unit,
    onAddSnippetClick: () -> Unit,
    onRemoveSnippet: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalAppStrings.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ActionChip(label = s.quickAtFiles, accentColor = AgyPrimary, onClick = onOpenFilePicker)
        ActionChip(label = s.quickSlashCmds, accentColor = AgyCyan, onClick = onOpenSlashPicker)

        snippets.forEach { snippet ->
            ActionChip(
                label = snippet,
                accentColor = null,
                onClick = { onInsertText("$snippet ") },
                onLongClick = { onRemoveSnippet(snippet) }
            )
        }

        ActionChip(label = s.quickAddSnippet, accentColor = null, onClick = onAddSnippetClick)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActionChip(
    label: String,
    accentColor: androidx.compose.ui.graphics.Color?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val bg = if (accentColor != null) accentColor.copy(alpha = 0.16f) else AgySurfaceVariant
    val borderColor = if (accentColor != null) accentColor.copy(alpha = 0.45f) else AgyBorder
    val fg = accentColor ?: AgyText

    Text(
        text = label,
        color = fg,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 11.dp, vertical = 5.dp)
    )
}
