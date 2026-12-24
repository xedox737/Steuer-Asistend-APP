package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

// Zeilenhöhe relativ (em): Viele Screens setzen nur fontSize und erben die Zeilenhöhe.
private fun style(size: Int, weight: FontWeight, lineHeight: Double = 1.3) =
  TextStyle(
    // Systemschrift, auf Android Roboto wie in den Vorlagen.
    fontFamily = FontFamily.Default,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.em,
    letterSpacing = 0.sp,
  )

/** Schriftstufen aus den Vorlagen in `docs/design/seiten`. */
val Typography =
  Typography(
    // Große Kennzahlen
    headlineLarge = style(32, FontWeight.ExtraBold, 1.1),
    headlineMedium = style(28, FontWeight.ExtraBold, 1.1),
    headlineSmall = style(22, FontWeight.ExtraBold, 1.2),
    // Seitentitel, Kartentitel, Zeilentitel
    titleLarge = style(20, FontWeight.Bold, 1.2),
    titleMedium = style(15, FontWeight.ExtraBold),
    titleSmall = style(14, FontWeight.Bold),
    // Eingaben, Fließtext, Nebentext
    bodyLarge = style(14, FontWeight.Normal, 1.4),
    bodyMedium = style(13, FontWeight.Normal, 1.4),
    bodySmall = style(12, FontWeight.Normal),
    // Knöpfe, Marken, Kleinstbeschriftung
    labelLarge = style(14, FontWeight.Bold),
    labelMedium = style(12, FontWeight.Bold),
    labelSmall = style(11, FontWeight.Medium),
  )
