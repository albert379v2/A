package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val VaultDarkColorScheme = darkColorScheme(
    primary = ChromeBlue,
    onPrimary = OnChromeBlue,
    primaryContainer = ChromeBlueContainer,
    onPrimaryContainer = SlateTextPrimary,
    secondary = CyberTeal,
    onSecondary = OnCyberTeal,
    tertiary = AmberProxy,
    error = CoralAlert,
    onError = OnCoralAlert,
    background = ObsidianBg,
    onBackground = SlateTextPrimary,
    surface = MidnightSurface,
    onSurface = SlateTextPrimary,
    surfaceVariant = ElevatedContainer,
    onSurfaceVariant = SlateTextSecondary,
    surfaceContainerHigh = ElevatedContainer,
    surfaceContainerHighest = HighestContainer,
    outline = HairlineBorder,
    outlineVariant = HairlineBorder.copy(alpha = 0.6f)
)

private val VaultShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(24.dp)
)

@Composable
fun VaultTabTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = VaultDarkColorScheme,
        typography = Typography,
        shapes = VaultShapes,
        content = content
    )
}
