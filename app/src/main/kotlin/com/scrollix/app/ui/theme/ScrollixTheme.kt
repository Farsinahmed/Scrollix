package com.scrollix.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object ScrollixColors {
    val EmeraldPrimary = Color(0xFF00A86B)
    val MintAccent = Color(0xFF10B981)
    val MintSoft = Color(0xFFE6F7F0)
    val MintSurface = Color(0xFFF4FBF8)
    val CrispBackground = Color(0xFFF9FCFA)
    val CardWhite = Color(0xFFFFFFFF)
    val InkDark = Color(0xFF0F241B)
    val InkMuted = Color(0xFF526B60)
    val BorderMint = Color(0xFFD5EDE2)
    val AlertRed = Color(0xFFD9383A)
    val AlertSoft = Color(0xFFFDECEC)
}

private val ScrollixLightColors = lightColorScheme(
    primary = ScrollixColors.EmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = ScrollixColors.MintSoft,
    onPrimaryContainer = ScrollixColors.InkDark,
    secondary = ScrollixColors.MintAccent,
    onSecondary = Color.White,
    secondaryContainer = ScrollixColors.MintSurface,
    onSecondaryContainer = ScrollixColors.InkDark,
    tertiary = Color(0xFF059669),
    background = ScrollixColors.CrispBackground,
    onBackground = ScrollixColors.InkDark,
    surface = ScrollixColors.CardWhite,
    onSurface = ScrollixColors.InkDark,
    surfaceVariant = ScrollixColors.MintSurface,
    onSurfaceVariant = ScrollixColors.InkMuted,
    outlineVariant = ScrollixColors.BorderMint,
    error = ScrollixColors.AlertRed,
    errorContainer = ScrollixColors.AlertSoft,
    onErrorContainer = Color(0xFF7F1D1D),
)

private val ScrollixShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
)

@Composable
fun ScrollixTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ScrollixLightColors,
        shapes = ScrollixShapes,
        content = content,
    )
}
