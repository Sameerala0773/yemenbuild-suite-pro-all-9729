package com.aistudio.mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7CA7FF),
    onPrimary = Color(0xFF0A1D42),
    primaryContainer = Color(0xFF1E325C),
    onPrimaryContainer = Color(0xFFD8E4FF),
    secondary = Color(0xFF93C5FD),
    background = Color(0xFF0F1117),
    onBackground = Color(0xFFE8ECF4),
    surface = Color(0xFF161A23),
    onSurface = Color(0xFFE8ECF4),
    surfaceVariant = Color(0xFF202533),
    onSurfaceVariant = Color(0xFFA9B2C6),
    error = Color(0xFFF28B82)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1A73E8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD2E3FC),
    onPrimaryContainer = Color(0xFF0D2B59),
    secondary = Color(0xFF4285F4),
    background = Color(0xFFF7F9FC),
    onBackground = Color(0xFF1A1D26),
    surface = Color.White,
    onSurface = Color(0xFF1A1D26),
    surfaceVariant = Color(0xFFEEF2F8),
    onSurfaceVariant = Color(0xFF4F596E),
    error = Color(0xFFD93025)
)

@Composable
fun AIStudioTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
