package com.yuki.downloader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object YukiColors {
    val Black = Color(0xFF000000)
    val Surface1 = Color(0xFF080C11)
    val Surface2 = Color(0xFF0E141C)
    val Border = Color(0xFF1C2633)
    val Ice = Color(0xFF7DD3FC)
    val IceStrong = Color(0xFF38BDF8)
    val IceMuted = Color(0xFF0B2232)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val Success = Color(0xFF34D399)
    val Danger = Color(0xFFF87171)
    val Warning = Color(0xFFFBBF24)
}

private val YukiDarkColorScheme = darkColorScheme(
    primary = YukiColors.Ice,
    onPrimary = YukiColors.Black,
    primaryContainer = YukiColors.IceMuted,
    onPrimaryContainer = YukiColors.Ice,
    secondary = YukiColors.IceStrong,
    onSecondary = YukiColors.Black,
    background = YukiColors.Black,
    onBackground = YukiColors.TextPrimary,
    surface = YukiColors.Surface1,
    onSurface = YukiColors.TextPrimary,
    surfaceVariant = YukiColors.Surface2,
    onSurfaceVariant = YukiColors.TextSecondary,
    outline = YukiColors.Border,
    error = YukiColors.Danger,
    onError = YukiColors.Black
)

private val YukiTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        letterSpacing = (-0.3).sp,
        color = YukiColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = YukiColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        color = YukiColors.TextPrimary
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.2.sp,
        color = YukiColors.TextSecondary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        color = YukiColors.TextSecondary
    )
)

@Composable
fun YukiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = YukiDarkColorScheme,
        typography = YukiTypography,
        content = content
    )
}
