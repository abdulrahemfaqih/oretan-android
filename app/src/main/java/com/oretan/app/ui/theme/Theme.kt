package com.oretan.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object OretanColors {
    val CanvasBackdrop = Color(0xFF161719)
    val SurfaceDark = Color(0xFF1F2023)
    val SurfaceElevated = Color(0xFF2B2C2F)
    val SurfaceHighlight = Color(0xFF3C3E42)
    val BorderSubtle = Color(0xFF383A3E)

    val PaperWhite = Color(0xFFFFFFFF)
    val PillLight = Color(0xFFE4E6EB)
    val PillLightText = Color(0xFF18191B)

    val TextPrimary = Color(0xFFF1F3F4)
    val TextSecondary = Color(0xFF9AA0A6)
    val TextMuted = Color(0xFF6E737A)
    val Danger = Color(0xFFEF5350)
}

private val OretanDarkScheme = darkColorScheme(
    primary = OretanColors.PillLight,
    onPrimary = OretanColors.PillLightText,
    secondary = OretanColors.SurfaceHighlight,
    onSecondary = OretanColors.TextPrimary,
    background = OretanColors.CanvasBackdrop,
    onBackground = OretanColors.TextPrimary,
    surface = OretanColors.SurfaceDark,
    onSurface = OretanColors.TextPrimary,
    surfaceVariant = OretanColors.SurfaceElevated,
    onSurfaceVariant = OretanColors.TextSecondary,
    outline = OretanColors.BorderSubtle,
    error = OretanColors.Danger,
)

private val OretanTypography = Typography(
    titleLarge = TextStyle(
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 17.sp,
        fontWeight = FontWeight.Medium,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        fontWeight = FontWeight.Normal,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
    ),
)

@Composable
fun OretanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OretanDarkScheme,
        typography = OretanTypography,
        content = content,
    )
}
