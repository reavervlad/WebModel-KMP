package com.webmodel.bridge.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Deep-space navy scheme aligned with AppStyle: cyan primary, indigo
// secondary, violet tertiary. Dialogs, text fields and chips inherit this.
private val BridgeDark = darkColorScheme(
    primary = AppStyle.Cyan,
    onPrimary = Color(0xFF04252B),
    primaryContainer = Color(0xFF164E5B),
    onPrimaryContainer = Color(0xFFB7F2FA),
    secondary = AppStyle.Indigo,
    onSecondary = Color(0xFF0A1033),
    secondaryContainer = Color(0xFF262B55),
    onSecondaryContainer = Color(0xFFC9CDFB),
    tertiary = AppStyle.Violet,
    onTertiary = Color(0xFF241342),
    tertiaryContainer = Color(0xFF3A2B63),
    onTertiaryContainer = Color(0xFFE4DCFF),
    background = AppStyle.Bg0,
    onBackground = AppStyle.TextHi,
    surface = AppStyle.Bg1,
    onSurface = AppStyle.TextHi,
    surfaceVariant = AppStyle.Bg2,
    onSurfaceVariant = AppStyle.TextMid,
    surfaceContainer = AppStyle.Bg1,
    surfaceContainerHigh = AppStyle.Bg2,
    surfaceContainerLow = Color(0xFF0E1421),
    outline = AppStyle.Stroke,
    outlineVariant = AppStyle.StrokeSoft,
    error = AppStyle.Error,
    onError = Color(0xFF3B0A0A),
    errorContainer = Color(0xFF4A1620),
    onErrorContainer = Color(0xFFFFC9C4),
)

private val BridgeTypography = Typography().copy(
    headlineSmall = Typography().headlineSmall.copy(fontWeight = FontWeight.Bold),
    titleMedium = Typography().titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Typography().titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = Typography().labelSmall.copy(letterSpacing = 1.2.sp),
    bodySmall = Typography().bodySmall.copy(lineHeight = 19.sp),
)

@Composable
fun WebModelTheme(content: @Composable () -> Unit) {
    // The dashboard is designed dark-first, like the original web dashboard.
    MaterialTheme(
        colorScheme = BridgeDark,
        typography = BridgeTypography,
        content = content,
    )
}
