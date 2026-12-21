package com.collection.tracker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val CollectionColors = darkColorScheme(
    primary = Color(0xFFE6AA52),
    onPrimary = Color(0xFF241800),
    secondary = Color(0xFF9BC8B3),
    background = Color(0xFF101114),
    onBackground = Color(0xFFF1EEE8),
    surface = Color(0xFF1A1C22),
    onSurface = Color(0xFFF1EEE8),
    surfaceVariant = Color(0xFF272A33),
    onSurfaceVariant = Color(0xFFC9C5BD),
    outline = Color(0xFF5D606B),
    error = Color(0xFFFFB4AB)
)

@Composable
fun CollectionTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CollectionColors,
        content = content
    )
}
