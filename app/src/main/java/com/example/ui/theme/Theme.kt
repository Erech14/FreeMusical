package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = run {
  val p = DarkGlassPalette
  darkColorScheme(
    primary = p.accent,
    onPrimary = p.onAccent,
    secondary = p.iris,
    onSecondary = Color.White,
    tertiary = p.amber,
    onTertiary = Color(0xFF1B1206),
    background = p.bgTop,
    onBackground = p.textPrimary,
    surface = p.bgBottom,
    onSurface = p.textPrimary,
    surfaceVariant = p.matteFill,
    onSurfaceVariant = p.textSecondary,
    outline = p.glassBorder,
    outlineVariant = Color.White.copy(alpha = 0.10f),
    error = p.danger,
    onError = Color.White,
    errorContainer = Color(0xFF4A1320),
    onErrorContainer = Color(0xFFFFD5DA)
  )
}

private val LightColorScheme = run {
  val p = LightGlassPalette
  lightColorScheme(
    primary = p.accent,
    onPrimary = Color.White,
    secondary = p.iris,
    onSecondary = Color.White,
    tertiary = p.amber,
    onTertiary = Color(0xFF2A1604),
    background = p.bgTop,
    onBackground = p.textPrimary,
    surface = p.bgBottom,
    onSurface = p.textPrimary,
    surfaceVariant = Color(0xFFE9EEF9),
    onSurfaceVariant = p.textSecondary,
    outline = Color(0xFFB9C4DA),
    outlineVariant = Color(0xFFD7DEEC),
    error = p.danger,
    onError = Color.White,
    errorContainer = Color(0xFFFFDADF),
    onErrorContainer = Color(0xFF5A0F1B)
  )
}

@Composable
fun MyApplicationTheme(
  appTheme: Int = 0, // 0: Dark, 1: Light, 2: Adaptive
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val isDark = when (appTheme) {
    0 -> true
    1 -> false
    else -> darkTheme
  }
  ProvideGlassAccessibility {
    MaterialTheme(
      colorScheme = if (isDark) DarkColorScheme else LightColorScheme,
      typography = Typography,
      content = content
    )
  }
}
