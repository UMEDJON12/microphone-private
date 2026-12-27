package com.microphone.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val MicBg = Color(0xFF0F1419)
val MicSurface = Color(0xFF182028)
val MicSurfaceHigh = Color(0xFF212C37)
val MicAccent = Color(0xFFE6A23C)
val MicAccentDeep = Color(0xFF8C5A14)
val MicDanger = Color(0xFFE05252)
val MicSuccess = Color(0xFF3FB978)
val MicText = Color(0xFFF4F7FA)
val MicTextMuted = Color(0xFFB3C0CC)

private val MicColors = darkColorScheme(
    primary = MicAccent,
    onPrimary = Color(0xFF1B1305),
    primaryContainer = MicAccentDeep,
    onPrimaryContainer = Color(0xFFFFF0D4),
    secondary = Color(0xFF56B4D3),
    onSecondary = Color(0xFF07212C),
    background = MicBg,
    onBackground = MicText,
    surface = MicSurface,
    onSurface = MicText,
    surfaceVariant = MicSurfaceHigh,
    onSurfaceVariant = MicTextMuted,
    error = MicDanger,
    onError = Color.White,
)

private val MicTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MicText),
    titleMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MicText),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = MicText),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = MicTextMuted),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
)

@Composable
fun MicrophoneTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MicColors,
        typography = MicTypography,
        content = content,
    )
}
