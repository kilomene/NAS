package com.novainc.nas.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** NAS design tokens — UI kit v1.1, spec §14. Colours are the kit's, not
 *  invented: Action blue #0071E3, pill grey #F0F0F5, text #1D1D1F,
 *  secondary #86868B, success #30D158, badge/alert #FF3B30, Nova gold
 *  #D4AF37 (AGT accent only). */
object NasColors {
    val Blue = Color(0xFF0071E3)
    val BlueBright = Color(0xFF0A84FF)
    val PillGrey = Color(0xFFF0F0F5)
    val TextDark = Color(0xFF1D1D1F)
    val Secondary = Color(0xFF86868B)
    val Green = Color(0xFF34C759)
    val GreenDark = Color(0xFF30D158)
    val Red = Color(0xFFFF3B30)
    val Gold = Color(0xFFD4AF37)
    val CardDark = Color(0xFF1C1C1E)
    val PillDark = Color(0xFF2C2C2E)
    val HairlineLight = Color(0xFFE3E3E6)
    val HairlineDark = Color(0xFF2C2C2E)
}

private val LightScheme = lightColorScheme(
    primary = NasColors.Blue,
    onPrimary = Color.White,
    // iOS grouped layout: soft grey page, white cards on top of it.
    background = Color(0xFFF2F2F7),
    onBackground = NasColors.TextDark,
    surface = Color.White,
    onSurface = NasColors.TextDark,
    surfaceVariant = Color(0xFFECECF1),
    onSurfaceVariant = NasColors.Secondary,
    outline = Color(0xFFC6C6C8),
    error = NasColors.Red,
)

private val DarkScheme = darkColorScheme(
    primary = NasColors.BlueBright,
    onPrimary = Color.White,
    background = Color.Black,
    onBackground = Color(0xFFF5F5F7),
    surface = NasColors.CardDark,
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = NasColors.PillDark,
    onSurfaceVariant = NasColors.Secondary,
    outline = NasColors.HairlineDark,
    error = Color(0xFFFF6961),
)

/** Theme mode from Settings (spec §14.1): "light" | "dark" | "system".
 *  System is the default and follows the phone — light by day, dark by
 *  night, switching automatically with the OS. */
@Composable
fun NasTheme(mode: String, content: @Composable () -> Unit) {
    val dark = when (mode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        content = content,
    )
}
