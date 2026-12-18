package com.qdm.downloadmanager.android.ui.theme

import android.app.Activity
import android.content.res.Configuration
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.qdm.downloadmanager.android.data.model.AppAccent

val LocalLiquidGlass = staticCompositionLocalOf { true }

private data class AccentPalette(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color
)

private fun buildColorScheme(accent: AppAccent): ColorScheme {
    val palette = when (accent) {
        AppAccent.INDIGO_VIOLET -> AccentPalette(
            IndigoBright, Color(0xFF0A0F28), IndigoContainer, Color(0xFFC7D2FE),
            VioletBright, VioletContainer, EmeraldPrimary
        )
        AppAccent.EMERALD_CYAN -> AccentPalette(
            EmeraldPrimary, Color(0xFF042218), EmeraldContainer, EmeraldPrimary,
            ElectricBlueBright, ElectricBlueContainer, ElectricBlueBright
        )
        AppAccent.ELECTRIC_BLUE -> AccentPalette(
            ElectricBlueBright, Color(0xFF061A3D), ElectricBlueContainer, Color(0xFFBFDBFE),
            EmeraldPrimary, EmeraldContainer, EmeraldPrimary
        )
    }
    return darkColorScheme(
        primary = palette.primary,
        onPrimary = palette.onPrimary,
        primaryContainer = palette.primaryContainer,
        onPrimaryContainer = palette.onPrimaryContainer,
        secondary = palette.secondary,
        onSecondary = Color(0xFF0A0F1E),
        secondaryContainer = palette.secondaryContainer,
        onSecondaryContainer = palette.onSecondaryContainer,
        tertiary = EmeraldPrimary,
        onTertiary = Color(0xFF042218),
        tertiaryContainer = EmeraldContainer,
        onTertiaryContainer = EmeraldPrimary,
        background = ObsidianBg,
        onBackground = TextPrimary,
        surface = ObsidianSurface,
        onSurface = TextPrimary,
        surfaceVariant = ObsidianSurfaceHigh,
        onSurfaceVariant = TextSecondary,
        surfaceContainerLowest = ObsidianBg,
        surfaceContainerLow = ObsidianSurface,
        surfaceContainer = ObsidianSurface,
        surfaceContainerHigh = ObsidianSurfaceHigh,
        surfaceContainerHighest = ObsidianSurfaceHighest,
        outline = ObsidianBorder,
        outlineVariant = ObsidianBorder.copy(alpha = 0.55f),
        error = CoralError,
        onError = Color(0xFF2E0B0B),
        errorContainer = CoralContainer,
        onErrorContainer = CoralError
    )
}

private val QdmShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun QdmTheme(
    accent: AppAccent = AppAccent.INDIGO_VIOLET,
    liquidGlassEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val configuration: Configuration = LocalConfiguration.current
    val locale = configuration.locales.get(0)
    val isArabic = locale?.language?.startsWith("ar") == true

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }

    CompositionLocalProvider(LocalLiquidGlass provides liquidGlassEnabled) {
        MaterialTheme(
            colorScheme = buildColorScheme(accent),
            typography = qdmTypography(isArabic),
            shapes = QdmShapes,
            content = content
        )
    }
}
