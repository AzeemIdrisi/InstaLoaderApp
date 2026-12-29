package com.alphacorp.instaloader.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorSchemeTest {

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test
    fun `text is readable in every blue scheme`() {
        for (dark in listOf(false, true)) for (level in listOf(0f, 0.5f, 1f)) {
            val s = blueColorScheme(dark, level)
            val brand = brandColors(s, dark)
            val pairs = mapOf(
                "primary" to (s.onPrimary to s.primary),
                "primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
                "secondary" to (s.onSecondary to s.secondary),
                "secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
                "tertiary" to (s.onTertiary to s.tertiary),
                "tertiaryContainer" to (s.onTertiaryContainer to s.tertiaryContainer),
                "link on surface" to (s.primary to s.surface),
                "link on card" to (s.primary to s.surfaceContainerHigh),
                "supporting on card" to (s.onSurfaceVariant to s.surfaceContainerHigh),
                "header" to (brand.onHeader to brand.header),
                "button" to (brand.onButton to brand.button),
            )
            pairs.forEach { (name, pair) ->
                val ratio = contrast(pair.first, pair.second)
                assertTrue("$name dark=$dark level=$level is $ratio", ratio >= 4.5f)
            }
        }
    }

    @Test
    fun `header and main button are the brand blue in both standard themes`() {
        for (dark in listOf(false, true)) {
            val brand = brandColors(blueColorScheme(dark, 0f), dark)
            assertEquals(BrandBlue, brand.header)
            assertEquals(BrandBlue, brand.button)
        }
    }
}
