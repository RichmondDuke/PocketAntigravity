package com.agyclient.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// PocketIon-inspired Obsidian Dark Neutral Surface Ladder & 7-Slot Semantic Accents
val AgyBg = Color(0xFF08090A)
val AgySurfaceObsidian = Color(0xFF0E0F11)
val AgySurface = Color(0xFF131416)
val AgyBubble = Color(0xFF18191B)
val AgySurfaceVariant = Color(0xFF1B1C1E)
val AgyWell = Color(0xFF1D1E20)
val AgyPopover = Color(0xFF222326)
val AgyCodeBg = Color(0xFF0B0C0E)
val AgyInlineCodeBg = Color(0xFF1A1B1D)

val AgyBorder = Color(0x17FFFFFF)
val AgySubtleDivider = Color(0x12FFFFFF)

val AgyPrimary = Color(0xFF8EB4FF)
val AgyGreen = Color(0xFF6FD8A6)
val AgyAmber = Color(0xFFF2B866)
val AgyRed = Color(0xFFF07167)
val AgyViolet = Color(0xFFB794F6)
val AgyCyan = Color(0xFF5FD4E8)

val AgyText = Color(0xFFF4F5F6)
val AgyBodyText = Color(0xFFD4D6DA)
val AgyMuted = Color(0xFF8B8D93)
val AgySubMuted = Color(0xFF808288)

private val AgyDarkColors = darkColorScheme(
    primary = AgyPrimary,
    onPrimary = Color(0xFF08090A),
    background = AgyBg,
    onBackground = AgyText,
    surface = AgySurface,
    onSurface = AgyText,
    surfaceVariant = AgySurfaceVariant,
    onSurfaceVariant = AgyMuted,
    outline = AgyBorder,
    error = AgyRed
)

@Composable
fun AgyClientTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AgyDarkColors,
        content = content
    )
}
