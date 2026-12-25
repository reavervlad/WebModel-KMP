package com.webmodel.bridge.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Bridge palette: deep harbour navy + teal arch + signal blue.
private val BridgeDark = darkColorScheme(
    primary = Color(0xFF7FD1C8),
    onPrimary = Color(0xFF00201C),
    primaryContainer = Color(0xFF1F4741),
    onPrimaryContainer = Color(0xFFA9F0E6),
    secondary = Color(0xFF4E9AF1),
    onSecondary = Color(0xFF002E66),
    secondaryContainer = Color(0xFF1D3660),
    onSecondaryContainer = Color(0xFFBAD4FF),
    tertiary = Color(0xFFF0B86E),
    onTertiary = Color(0xFF3F2500),
    background = Color(0xFF0F1620),
    onBackground = Color(0xFFE3EAF3),
    surface = Color(0xFF151F2C),
    onSurface = Color(0xFFE3EAF3),
    surfaceVariant = Color(0xFF1C2A3A),
    onSurfaceVariant = Color(0xFFB9C5D3),
    outline = Color(0xFF536175),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

@Composable
fun WebModelTheme(content: @Composable () -> Unit) {
    // The dashboard is designed dark-first, like the original web dashboard.
    MaterialTheme(
        colorScheme = BridgeDark,
        content = content,
    )
}
