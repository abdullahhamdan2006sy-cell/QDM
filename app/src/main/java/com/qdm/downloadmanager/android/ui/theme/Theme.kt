package com.qdm.downloadmanager.android.ui.theme

import android.app.Activity
import android.content.res.Configuration
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val QdmDarkColorScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = Color(0xFF042218),
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = EmeraldPrimary,
    secondary = ElectricBlue,
    onSecondary = Color.White,
    secondaryContainer = ElectricBlueContainer,
    onSecondaryContainer = ElectricBlueBright,
    tertiary = AmberWarn,
    onTertiary = Color(0xFF2B1A00),
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = AmberWarn,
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

private val QdmShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun QdmTheme(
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

    MaterialTheme(
        colorScheme = QdmDarkColorScheme,
        typography = qdmTypography(isArabic),
        shapes = QdmShapes,
        content = content
    )
}
