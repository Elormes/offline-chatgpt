package com.pocket.assistant.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color

internal data class AccentOption(val key: String, val label: String, val color: Color)

internal val AccentOptions = listOf(
    AccentOption("white", "Ice cyan", Color(0xFF6CE7EE)),
    AccentOption("silver", "Silver", Color(0xFFE5E7EB)),
    AccentOption("blue", "Blue", Color(0xFF8AB4F8)),
    AccentOption("violet", "Violet", Color(0xFFB7A5F5)),
    AccentOption("green", "Green", Color(0xFF8BC7A1)),
    AccentOption("amber", "Amber", Color(0xFFE7BD78))
)

@Composable
internal fun PocketAssistantTheme(accentKey: String, content: @Composable () -> Unit) {
    val targetAccent = AccentOptions.firstOrNull { it.key == accentKey }?.color ?: AccentOptions.first().color
    val accent by animateColorAsState(targetValue = targetAccent, animationSpec = tween(260), label = "accent-color")
    val scheme = darkColorScheme(
        primary = accent, onPrimary = Color(0xFF080808),
        secondary = accent, onSecondary = Color(0xFF080808),
        background = Color(0xFF050C13), onBackground = Color(0xFFF5F5F5),
        surface = Color(0xFF0B1723), onSurface = Color(0xFFF5F5F5),
        surfaceVariant = Color(0xFF122536), onSurfaceVariant = Color(0xFF96AEBF),
        outline = Color(0xFF315364), outlineVariant = Color(0xFF203D4D),
        error = Color(0xFFCF6679), onError = Color(0xFF1A080B)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
