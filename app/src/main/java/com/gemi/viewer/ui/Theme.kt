package com.gemi.viewer.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val light = lightColorScheme(
    primary = Color(0xFFB4426B), onPrimary = Color.White, primaryContainer = Color(0xFFFFD9E4), onPrimaryContainer = Color(0xFF5A1431),
    secondary = Color(0xFF2C7A84), onSecondary = Color.White, secondaryContainer = Color(0xFFFFD9E4), onSecondaryContainer = Color(0xFF5A1431),
    tertiary = Color(0xFF8A6A1E), tertiaryContainer = Color(0xFFFFE9B5), onTertiaryContainer = Color(0xFF3A2A00),
    background = Color(0xFFFFF8FA), onBackground = Color(0xFF2A1B20), surface = Color(0xFFFFF8FA), onSurface = Color(0xFF2A1B20),
    surfaceVariant = Color(0xFFF6E6EB), onSurfaceVariant = Color(0xFF7A636B), surfaceTint = Color(0xFFB4426B),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFF0F4), surfaceContainer = Color(0xFFFCECF1), surfaceContainerHigh = Color(0xFFF8E6EC), surfaceContainerHighest = Color(0xFFF3DFE6),
    outline = Color(0xFFC9AEB7), outlineVariant = Color(0xFFF0DDE4), error = Color(0xFFC0322F),
)
private val dark = darkColorScheme(
    primary = Color(0xFFFFB0C9), onPrimary = Color(0xFF5A1234), primaryContainer = Color(0xFF6A2B47), onPrimaryContainer = Color(0xFFFFD9E4),
    secondary = Color(0xFF8FD3DB), onSecondary = Color(0xFF00363D), secondaryContainer = Color(0xFF55303F), onSecondaryContainer = Color(0xFFFFD9E4),
    tertiary = Color(0xFFF0CB73), tertiaryContainer = Color(0xFF55431A), onTertiaryContainer = Color(0xFFFFE9B5),
    background = Color(0xFF171215), onBackground = Color(0xFFF1E4E8), surface = Color(0xFF171215), onSurface = Color(0xFFF1E4E8),
    surfaceVariant = Color(0xFF392F34), onSurfaceVariant = Color(0xFFBBA5AD), surfaceTint = Color(0xFFFFB0C9),
    surfaceContainerLowest = Color(0xFF110D0F), surfaceContainerLow = Color(0xFF1F191C), surfaceContainer = Color(0xFF251D21), surfaceContainerHigh = Color(0xFF2F262A), surfaceContainerHighest = Color(0xFF3A3035),
    outline = Color(0xFF6B5860), outlineVariant = Color(0xFF3B3035), error = Color(0xFFFFB4AB),
)

@Composable
fun GemiTheme(isDark: Boolean, content: @Composable () -> Unit) {
    val t = Typography()
    MaterialTheme(
        if (isDark) dark else light,
        shapes = Shapes(RoundedCornerShape(8.dp), RoundedCornerShape(12.dp), RoundedCornerShape(16.dp), RoundedCornerShape(24.dp), RoundedCornerShape(28.dp)),
        typography = t.copy(
            titleLarge = t.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 21.sp, letterSpacing = (-.3).sp),
            titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-.2).sp),
            bodyLarge = t.bodyLarge.copy(letterSpacing = 0.sp), bodyMedium = t.bodyMedium.copy(letterSpacing = 0.sp),
            labelLarge = t.labelLarge.copy(letterSpacing = 0.sp), labelMedium = t.labelMedium.copy(letterSpacing = 0.sp),
        ),
        content = content,
    )
}
