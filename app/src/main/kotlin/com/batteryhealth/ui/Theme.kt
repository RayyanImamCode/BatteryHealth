package com.batteryhealth.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(
    primary = Color(0xFF7FD8BE),
    onPrimary = Color(0xFF00382B),
    primaryContainer = Color(0xFF005140),
    onPrimaryContainer = Color(0xFF9BF5DA),
    secondary = Color(0xFFB2CCC2),
    secondaryContainer = Color(0xFF2B3B36),
    onSecondaryContainer = Color(0xFFCDE8DE),
    background = Color(0xFF0B0F0E),
    onBackground = Color(0xFFE0E4E1),
    surface = Color(0xFF0B0F0E),
    onSurface = Color(0xFFE0E4E1),
    onSurfaceVariant = Color(0xFFAEB9B4),
    surfaceContainer = Color(0xFF141A18),
    surfaceContainerHigh = Color(0xFF1B2220),
    surfaceContainerHighest = Color(0xFF1B2220),
)

private val Light = lightColorScheme(
    primary = Color(0xFF006B56),
    primaryContainer = Color(0xFF9BF5DA),
    onPrimaryContainer = Color(0xFF002019),
    secondary = Color(0xFF4B635B),
    secondaryContainer = Color(0xFFCDE8DE),
    onSecondaryContainer = Color(0xFF07201A),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, content = content)
}
