package com.example.oztube

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Green = Color(0xFF1DB954)

private val SpotifyColors = darkColorScheme(
    primary = Green,
    onPrimary = Color.Black,
    secondary = Green,
    onSecondary = Color.Black,
    background = Color(0xFF121212),
    onBackground = Color.White,
    surface = Color(0xFF121212),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF282828),
    onSurfaceVariant = Color(0xFFB3B3B3),
    secondaryContainer = Green,
    onSecondaryContainer = Color.Black,
    surfaceContainer = Color(0xFF181818),
    surfaceContainerHigh = Color(0xFF242424),
    surfaceContainerHighest = Color(0xFF282828),
    error = Color(0xFFFF6B6B)
)

@Composable
fun OzTubeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = SpotifyColors, typography = Typography(), content = content)
}
