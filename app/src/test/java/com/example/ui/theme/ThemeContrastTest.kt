package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun check(name: String, foreground: Color, background: Color, min: Float = 4.5f) {
        val ratio = contrast(foreground, background)
        assertTrue("$name: Kontrast $ratio statt mindestens $min", ratio >= min)
    }

    private fun checkScheme(name: String, c: ColorScheme) {
        check("$name primary", c.onPrimary, c.primary)
        check("$name primaryContainer", c.onPrimaryContainer, c.primaryContainer)
        check("$name secondary", c.onSecondary, c.secondary)
        check("$name secondaryContainer", c.onSecondaryContainer, c.secondaryContainer)
        check("$name tertiary", c.onTertiary, c.tertiary)
        check("$name tertiaryContainer", c.onTertiaryContainer, c.tertiaryContainer)
        check("$name error", c.onError, c.error)
        check("$name errorContainer", c.onErrorContainer, c.errorContainer)
        listOf(c.background, c.surface, c.surfaceVariant, c.surfaceContainer, c.surfaceContainerHigh, c.surfaceContainerHighest).forEach {
            check("$name Text", c.onSurface, it)
            check("$name Nebentext", c.onSurfaceVariant, it)
        }
        check("$name Akzenttext", c.primary, c.surface)
        check("$name Fehlertext", c.error, c.surface)
        check("$name Feldrahmen", c.outline, c.surface, 3f)
    }

    private fun checkStatus(name: String, s: StatusColors) =
        mapOf("info" to s.info, "success" to s.success, "warning" to s.warning, "danger" to s.danger,
            "ai" to s.ai, "neutral" to s.neutral).forEach { (tone, colors) -> check("$name $tone", colors.content, colors.container) }

    @Test fun lightSchemeIsReadable() { checkScheme("hell", LightColorScheme); checkStatus("hell", LightStatusColors) }
    @Test fun darkSchemeIsReadable() { checkScheme("dunkel", DarkColorScheme); checkStatus("dunkel", DarkStatusColors) }
}
