package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Bausteine der Detailseiten, gemeinsam für Belege und Dokumente. */

/** Was noch fehlt, ganz oben auf der Seite; Erledigtes verschwindet. Je Eintrag zeichnet [step] einen [Ui2Step]. */
@Composable
internal fun <T> Ui2OpenSteps(steps: List<T>, tag: String, step: @Composable (number: Int, step: T) -> Unit) {
    if (steps.isEmpty()) return
    val warning = Ui2Tone.Warning.colors
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = Ui2.shape, color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface, border = BorderStroke(1.dp, warning.content.copy(alpha = .4f))) {
        Column(Modifier.padding(Ui2.padding), Arrangement.spacedBy(Ui2.spacing)) {
            Text(if (steps.size == 1) "Noch eine Sache offen" else "Noch ${steps.size} Dinge offen", Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleSmall, color = warning.content)
            steps.forEachIndexed { index, item ->
                key(item) {
                    if (index > 0) Ui2RowDivider()
                    step(index + 1, item)
                }
            }
        }
    }
}

/** Ein offener Schritt. [content] klappt direkt darunter auf; ohne ihn führt [onClick] weiter. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Ui2Step(number: Int, title: String, subtitle: String, tag: String, enabled: Boolean = true, onClick: (() -> Unit)? = null,
    content: (@Composable (close: () -> Unit) -> Unit)? = null) {
    val menu = rememberUi2Menu()
    val target = remember { BringIntoViewRequester() }
    var size by remember { mutableIntStateOf(0) }
    LaunchedEffect(menu.open, size) { if (menu.open && size > 0) target.bringIntoView() }
    val tone = Ui2Tone.Warning.colors
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else .6f).clickable(enabled, role = Role.Button, onClick = onClick ?: menu::toggle).testTag(tag)
        .then(if (content != null) Modifier.semantics { stateDescription = if (menu.open) "Aufgeklappt" else "Zugeklappt" } else Modifier)
        .heightIn(min = Ui2.rowMinHeight), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Surface(Modifier.sizeIn(minWidth = Ui2.iconTileSize, minHeight = Ui2.iconTileSize), shape = Ui2.iconShape, color = tone.container, contentColor = tone.content) {
            Box(contentAlignment = Alignment.Center) { Text("$number", style = MaterialTheme.typography.titleSmall) }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(if (content == null) Icons.AutoMirrored.Filled.KeyboardArrowRight else if (menu.open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (content != null && menu.open) Box(Modifier.bringIntoViewRequester(target).onSizeChanged { size = it.height }) { content(menu::close) }
}

internal data class Ui2QuickAction(val label: String, val spoken: String, val icon: ImageVector, val tag: String,
    val tone: Ui2Tone = Ui2Tone.Info, val enabled: Boolean = true, val onClick: () -> Unit)

/** Bis zu vier Aktionen nebeneinander, bei großer Schrift zwei. */
@Composable
internal fun Ui2QuickActions(actions: List<Ui2QuickAction>) = BoxWithConstraints {
    val columns = if (maxWidth.value >= 300f * LocalDensity.current.fontScale) actions.size.coerceIn(1, 4) else 2
    Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        actions.chunked(columns).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(Ui2.spacing)) {
                row.forEach { action ->
                    Surface(Modifier.weight(1f).fillMaxHeight().clip(Ui2.shape).clickable(action.enabled, onClickLabel = action.spoken, role = Role.Button, onClick = action.onClick)
                        .testTag(action.tag).alpha(if (action.enabled) 1f else .5f), shape = Ui2.shape, color = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Column(Modifier.padding(horizontal = 2.dp, vertical = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                            Ui2IconTile(action.icon, action.tone.colors)
                            Text(action.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

internal data class Ui2Fact(val label: String, val value: String, val icon: ImageVector, val tag: String, val missing: Boolean = false)

/** Angaben als Kacheln; ein Tipp öffnet das Formular. */
@Composable
internal fun Ui2FactTiles(facts: List<Ui2Fact>, onEdit: () -> Unit) = BoxWithConstraints {
    val columns = if (maxWidth.value >= 260f * LocalDensity.current.fontScale) 2 else 1
    Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        facts.chunked(columns).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(Ui2.spacing)) {
                row.forEach { fact ->
                    Surface(Modifier.weight(1f).fillMaxHeight().clip(Ui2.shape).clickable(onClickLabel = "${fact.label} bearbeiten", role = Role.Button, onClick = onEdit)
                        .testTag(fact.tag), shape = Ui2.shape, color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(3.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(fact.icon, null, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(fact.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(if (fact.missing) "Fehlt noch" else fact.value.ifBlank { "Nicht angegeben" }, style = MaterialTheme.typography.titleSmall,
                                color = if (fact.missing) Ui2Tone.Warning.colors.content else Color.Unspecified)
                        }
                    }
                }
            }
        }
    }
}
