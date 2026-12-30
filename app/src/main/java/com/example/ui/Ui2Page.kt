package com.example.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/** Zwei Spalten erst, wenn jede Spalte auch bei großer Schrift gut lesbar breit bleibt. */
internal fun usesTwoColumns(contentWidthDp: Float, fontScale: Float): Boolean =
    contentWidthDp >= 720f * fontScale.coerceAtLeast(1f)

/**
 * Unterseite nach Vorlage: Zurück-Pfeil, Titel, Untertitel und scrollbarer Inhalt.
 * [content] erfährt, ob Platz für zwei Spalten ist. Test-Tags: [tag] und `<tag>_back`.
 */
@Composable
internal fun Ui2Page(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    tag: String,
    content: @Composable ColumnScope.(twoColumns: Boolean) -> Unit
) {
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet
        else Ui2.screenPadding
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        Column(
            Modifier.fillMaxSize().testTag(tag).verticalScroll(rememberScrollState())
                .padding(start = margin, end = margin, bottom = Ui2.screenPadding),
            verticalArrangement = Arrangement.spacedBy(Ui2.spacing)
        ) {
            Ui2PageHeader(title, subtitle, onBack, "${tag}_back")
            content(twoColumns)
        }
    }
}

/** Kopf einer Unterseite: Zurück-Pfeil, Titel und Untertitel. */
@Composable
internal fun Ui2PageHeader(
    title: String, subtitle: String, onBack: () -> Unit, backTag: String, backLabel: String = "Zurück", action: (@Composable () -> Unit)? = null
) {
    VerbesserungenAnschluss.modul?.Unterseite(backTag.removeSuffix("_back"))
    Row(verticalAlignment = Alignment.CenterVertically) {
        // 48 dp Tippfläche, der Pfeil selbst steht bündig am Seitenrand.
        IconButton(onBack, Modifier.offset(x = (-12).dp).size(48.dp).testTag(backTag)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, backLabel, tint = MaterialTheme.colorScheme.onBackground)
        }
        Column(Modifier.weight(1f)) {
            if (action != null) Ui2FittingTitle(title)
            else Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        action?.let { Spacer(Modifier.width(8.dp)); it() }
    }
}

/** Neben einer Aktion bleibt der Titel bei leicht vergrößerter Schrift einzeilig; erst wenn er dafür zu klein würde, bricht er um. */
@Composable
private fun Ui2FittingTitle(title: String) = BoxWithConstraints {
    val style = MaterialTheme.typography.titleLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val fitted = remember(title, style, density, constraints.maxWidth) {
        // Jede Stufe wird gemessen: Android vergrößert kleine Schrift stärker als große, Umrechnen läge daneben.
        (20 downTo 16).asSequence().map { style.copy(fontSize = style.fontSize * (it / 20f), lineHeight = style.lineHeight * (it / 20f)) }
            .firstOrNull { measurer.measure(title, it, softWrap = false, maxLines = 1).size.width < constraints.maxWidth }
    }
    Text(title, Modifier.semantics { heading() }, style = fitted ?: style, softWrap = fitted == null, maxLines = if (fitted == null) Int.MAX_VALUE else 1,
        color = MaterialTheme.colorScheme.onBackground)
}

/** Zwei gleich breite, oben bündige Spalten. */
@Composable
internal fun Ui2Columns(left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf(left, right).forEach { column ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), content = column)
        }
    }
}

/** Wirkt wie die Zurück-Taste, damit der Pfeil einer Hauptseite zum selben Ziel führt. */
@Composable
internal fun rememberSystemBack(): () -> Unit {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    return { dispatcher?.onBackPressed() }
}
