package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val StudioDarkColorScheme = darkColorScheme(
    primary = RecordCoral,
    onPrimary = Color.White,
    primaryContainer = RecordCoralContainer,
    onPrimaryContainer = RecordCoralSoft,
    secondary = SignalCyan,
    onSecondary = StudioObsidian,
    secondaryContainer = SignalCyanContainer,
    onSecondaryContainer = SignalCyanMuted,
    tertiary = AnalogAmber,
    onTertiary = StudioObsidian,
    tertiaryContainer = AnalogAmberContainer,
    onTertiaryContainer = AnalogAmber,
    background = StudioObsidian,
    onBackground = TextPrimaryDark,
    surface = StudioRackDark,
    onSurface = TextPrimaryDark,
    surfaceVariant = StudioConsoleSurface,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLow = StudioRackDark,
    surfaceContainer = StudioConsoleSurface,
    surfaceContainerHigh = StudioConsoleElevated,
    outline = StudioHairline,
    outlineVariant = StudioHairline.copy(alpha = 0.55f),
    error = MeterClipRed,
    onError = Color.White
)

private val StudioLightColorScheme = lightColorScheme(
    primary = RecordCoralLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD2),
    onPrimaryContainer = Color(0xFF410B00),
    secondary = SignalCyanLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFF4FA),
    onSecondaryContainer = Color(0xFF002026),
    tertiary = AnalogAmberLight,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE0B2),
    onTertiaryContainer = Color(0xFF331D00),
    background = StudioDaylightBg,
    onBackground = TextPrimaryLight,
    surface = StudioDaylightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = StudioDaylightVariant,
    onSurfaceVariant = TextSecondaryLight,
    outline = Color(0xFFC5CEE0)
)

val FlowCutShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun FlowCutTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) StudioDarkColorScheme else StudioLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = FlowCutTypography,
        shapes = FlowCutShapes,
        content = content
    )
}
