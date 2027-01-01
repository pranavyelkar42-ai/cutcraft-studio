package com.cutcraft.studio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val StudioBg = Color(0xFF0B0D13)
val StudioSurface = Color(0xFF131722)
val StudioCard = Color(0xFF181D2A)
val StudioBorder = Color(0xFF262E40)
val StudioAccent = Color(0xFF3B82F6)
val StudioText = Color(0xFFF3F6FC)
val StudioMuted = Color(0xFF9AA5B8)
val StudioSuccess = Color(0xFF22C55E)
val StudioWarn = Color(0xFFF59E0B)

private val DarkPalette = darkColorScheme(
    primary = StudioAccent,
    onPrimary = Color.White,
    background = StudioBg,
    onBackground = StudioText,
    surface = StudioSurface,
    onSurface = StudioText,
    surfaceVariant = StudioCard,
    onSurfaceVariant = StudioMuted,
    outline = StudioBorder,
)

@Composable
fun CutCraftTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkPalette,
        content = content
    )
}
