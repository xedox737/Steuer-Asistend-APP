package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal val DarkColorScheme =
  darkColorScheme(
    primary = ImmoPalette.DarkBlue,
    onPrimary = ImmoPalette.OnDarkBlue,
    primaryContainer = ImmoPalette.DarkBlueContainer,
    onPrimaryContainer = ImmoPalette.BlueContainer,
    secondary = ImmoPalette.DarkInkMuted,
    onSecondary = ImmoPalette.OnDarkBlue,
    // Ausgewählte Filter und getönte Knöpfe sind in den Vorlagen grün.
    secondaryContainer = ImmoPalette.DarkGreenContainer,
    onSecondaryContainer = ImmoPalette.OnDarkGreenContainer,
    tertiary = ImmoPalette.DarkGreen,
    onTertiary = ImmoPalette.DarkBackground,
    tertiaryContainer = ImmoPalette.DarkGreenContainer,
    onTertiaryContainer = ImmoPalette.OnDarkGreenContainer,
    background = ImmoPalette.DarkBackground,
    onBackground = ImmoPalette.DarkInk,
    surface = ImmoPalette.DarkSurface,
    onSurface = ImmoPalette.DarkInk,
    surfaceVariant = ImmoPalette.DarkSubtle,
    onSurfaceVariant = ImmoPalette.DarkInkMuted,
    surfaceContainerLowest = ImmoPalette.DarkBackground,
    surfaceContainerLow = ImmoPalette.DarkSurface,
    surfaceContainer = ImmoPalette.DarkSurface,
    surfaceContainerHigh = ImmoPalette.DarkSurface,
    surfaceContainerHighest = ImmoPalette.DarkSubtle,
    outline = ImmoPalette.DarkFieldBorder,
    outlineVariant = ImmoPalette.DarkLine,
    error = ImmoPalette.DarkRed,
    onError = ImmoPalette.DarkBackground,
    errorContainer = ImmoPalette.DarkRedContainer,
    onErrorContainer = ImmoPalette.DarkRed,
  )

internal val LightColorScheme =
  lightColorScheme(
    primary = ImmoPalette.Blue,
    onPrimary = Color.White,
    primaryContainer = ImmoPalette.BlueContainer,
    onPrimaryContainer = ImmoPalette.OnBlueContainer,
    secondary = ImmoPalette.InkMuted,
    onSecondary = Color.White,
    secondaryContainer = ImmoPalette.GreenContainer,
    onSecondaryContainer = ImmoPalette.OnGreenContainer,
    tertiary = ImmoPalette.Green,
    onTertiary = Color.White,
    tertiaryContainer = ImmoPalette.GreenContainer,
    onTertiaryContainer = ImmoPalette.OnGreenContainer,
    background = ImmoPalette.Background,
    onBackground = ImmoPalette.Ink,
    surface = Color.White,
    onSurface = ImmoPalette.Ink,
    surfaceVariant = ImmoPalette.Subtle,
    onSurfaceVariant = ImmoPalette.InkMuted,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = ImmoPalette.Subtle,
    outline = ImmoPalette.FieldBorder,
    outlineVariant = ImmoPalette.Line,
    error = ImmoPalette.Red,
    onError = Color.White,
    errorContainer = ImmoPalette.RedContainer,
    onErrorContainer = ImmoPalette.Red,
  )

/** Hintergrund und Inhalt gehören immer zusammen, damit der Kontrast stimmt. */
@Immutable
data class ToneColors(val container: Color, val content: Color)

/** Feste Bedeutung der Statusfarben, unabhängig vom Material-Farbschema. */
@Immutable
data class StatusColors(
  val info: ToneColors,
  val success: ToneColors,
  val warning: ToneColors,
  val danger: ToneColors,
  val ai: ToneColors,
  val neutral: ToneColors,
  // Diagramme: Zufluss, Abfluss, Anteilsring.
  val chartIncome: Color,
  val chartExpense: Color,
  val chartRing: Color,
)

internal val LightStatusColors =
  StatusColors(
    info = ToneColors(ImmoPalette.BlueContainer, ImmoPalette.OnBlueContainer),
    success = ToneColors(ImmoPalette.GreenContainer, ImmoPalette.OnGreenContainer),
    warning = ToneColors(ImmoPalette.OrangeContainer, ImmoPalette.OnOrangeContainer),
    danger = ToneColors(ImmoPalette.RedContainer, ImmoPalette.Red),
    ai = ToneColors(ImmoPalette.PurpleContainer, ImmoPalette.OnPurpleContainer),
    neutral = ToneColors(ImmoPalette.Subtle, ImmoPalette.InkMuted),
    chartIncome = ImmoPalette.Blue,
    chartExpense = ImmoPalette.Orange,
    chartRing = ImmoPalette.Green,
  )

internal val DarkStatusColors =
  StatusColors(
    info = ToneColors(ImmoPalette.DarkBlueContainer, ImmoPalette.BlueContainer),
    success = ToneColors(ImmoPalette.DarkGreenContainer, ImmoPalette.OnDarkGreenContainer),
    warning = ToneColors(ImmoPalette.DarkOrangeContainer, ImmoPalette.DarkOrange),
    danger = ToneColors(ImmoPalette.DarkRedContainer, ImmoPalette.DarkRed),
    ai = ToneColors(ImmoPalette.DarkPurpleContainer, ImmoPalette.DarkPurple),
    neutral = ToneColors(ImmoPalette.DarkSubtle, ImmoPalette.DarkInkMuted),
    chartIncome = ImmoPalette.DarkChartBlue,
    chartExpense = ImmoPalette.Orange,
    chartRing = ImmoPalette.DarkGreen,
  )

val LocalStatusColors = staticCompositionLocalOf { LightStatusColors }

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  // Status- und Markenfarben bleiben bei Finanzdaten auf allen Geräten eindeutig.
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when {
      dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      }

      darkTheme -> DarkColorScheme
      else -> LightColorScheme
    }

  CompositionLocalProvider(
    LocalStatusColors provides if (darkTheme) DarkStatusColors else LightStatusColors
  ) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = Typography,
      shapes = Shapes(
        extraSmall = RoundedCornerShape(12.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(16.dp),
        extraLarge = RoundedCornerShape(20.dp)
      ),
      content = content
    )
  }
}
