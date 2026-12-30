package com.example.ui

import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material.icons.outlined.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class Ui2Option<T>(
    val value: T, val title: String, val icon: ImageVector, val tone: Ui2Tone = Ui2Tone.Neutral, val subtitle: String = "", val count: Int? = null
)

/** Einheitliche Symbole für Auswahlfelder. */
internal object Ui2MenuIcons {
    val property = Icons.Outlined.HomeWork
    val unit = Icons.Outlined.MeetingRoom
    val category = Icons.Outlined.Sell
    val account = Icons.Outlined.AccountBalance
    val person = Icons.Outlined.Person
    val calendar = Icons.Outlined.CalendarMonth
    val status = Icons.Outlined.Flag
    val document = Icons.Outlined.Description
}

/** Das gerade offene Menü. In der ganzen App ist höchstens eines aufgeklappt. */
private val openMenu = mutableStateOf<Ui2MenuState?>(null)

@Stable
internal class Ui2MenuState {
    val open get() = openMenu.value === this
    fun toggle() { openMenu.value = if (open) null else this }
    fun close() { if (open) openMenu.value = null }
}

/** Zustand eines aufklappbaren Menüs. „Zurück“ schließt zuerst das Menü und erst danach die Seite. */
@Composable
internal fun rememberUi2Menu(): Ui2MenuState {
    val menu = remember { Ui2MenuState() }
    BackHandler(menu.open, menu::close)
    DisposableEffect(menu) { onDispose(menu::close) }
    return menu
}

/** Karte eines Auswahlfelds; aufgeklappt trägt sie einen farbigen Rand. */
@Composable
internal fun Ui2ChoiceCard(open: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), shape = Ui2.controlShape, color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) { Column(content = content) }

/** Zeile mit der aktuellen Wahl. [action] sagt Vorleseprogrammen, was sich öffnet. */
@Composable
internal fun Ui2ChoiceHeader(icon: ImageVector, title: String, tag: String, action: String, open: Boolean, subtitle: String = "", enabled: Boolean = true, onToggle: () -> Unit) =
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else .5f).clickable(enabled, onClickLabel = action, role = Role.DropdownList, onClick = onToggle).testTag(tag)
        .semantics { stateDescription = if (open) "Aufgeklappt" else "Zugeklappt" }
        .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(18.dp))
    }

/** Einfachauswahl: Symbol, Bezeichnung, Anzahl und Haken an der gewählten Zeile. */
@Composable
internal fun <T> Ui2ChoiceList(options: List<Ui2Option<T>>, selected: T?, tag: String, onSelect: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.background).testTag("${tag}_choices").selectableGroup().padding(6.dp)) {
        options.forEach { option ->
            val chosen = option.value == selected
            Surface(Modifier.fillMaxWidth().clip(Ui2.controlShape).selectable(chosen, role = Role.RadioButton) { onSelect(option.value) },
                shape = Ui2.controlShape, color = if (chosen) Ui2Tone.Info.colors.container else colors.background, contentColor = colors.onSurface) {
                Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 5.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Surface(Modifier.size(32.dp), shape = Ui2.iconShape, color = option.tone.colors.container, contentColor = option.tone.colors.content) {
                        Box(contentAlignment = Alignment.Center) { Icon(option.icon, null, Modifier.size(20.dp)) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(option.title, style = MaterialTheme.typography.titleSmall)
                        if (option.subtitle.isNotEmpty()) Text(option.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    option.count?.let { Text("$it", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
                    Box(Modifier.size(20.dp)) { if (chosen) Icon(Icons.Default.Check, null, tint = colors.primary) }
                }
            }
        }
    }
}

/** Standard für Auswahlfelder: Die Möglichkeiten klappen direkt unter dem Feld auf. Test-Tags: [tag] und `<tag>_choices`. */
@Composable
internal fun <T> Ui2ChoiceField(
    icon: ImageVector, title: String, tag: String, action: String, options: List<Ui2Option<T>>, selected: T, open: Boolean,
    onToggle: () -> Unit, modifier: Modifier = Modifier, subtitle: String = "", onSelect: (T) -> Unit
) = Ui2ChoiceCard(open, modifier) {
    Ui2ChoiceHeader(icon, title, tag, action, open, subtitle, onToggle = onToggle)
    if (open) { Ui2RowDivider(); Ui2ChoiceList(options, selected, tag, onSelect) }
}

/**
 * Auswahlfeld für Formulare und Dialoge: Beschriftung, darunter das Feld mit der aufklappenden Liste.
 * [title] ersetzt die Anzeige, wenn der gespeicherte Wert nicht (mehr) unter [options] steht.
 */
@Composable
internal fun <T> Ui2Dropdown(
    label: String, selected: T?, options: List<T>, text: (T) -> String, tag: String, icon: ImageVector, modifier: Modifier = Modifier,
    title: String = selected?.let(text).orEmpty(), enabled: Boolean = true, onSelect: (T) -> Unit
) {
    val menu = rememberUi2Menu()
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Ui2ChoiceCard(menu.open) {
            Ui2ChoiceHeader(icon, title.ifBlank { "Bitte wählen" }, tag, "$label wählen", menu.open, enabled = enabled && options.isNotEmpty(), onToggle = menu::toggle)
            if (menu.open) {
                Ui2RowDivider()
                Ui2ChoiceList(options.map { Ui2Option(it, text(it), icon) }, selected, tag) { menu.close(); onSelect(it) }
            }
        }
    }
}

/** Karte mit der gewählten Immobilie; bei mehreren Möglichkeiten klappt die Auswahl darunter auf. */
@Composable
internal fun Ui2PropertyPicker(title: String, subtitle: String, options: List<Pair<String, String>>, selected: String, tag: String, onSelect: (String) -> Unit) {
    val menu = rememberUi2Menu()
    val several = options.size > 1
    Ui2ChoiceCard(menu.open) {
        Ui2ListRow(title, Modifier.testTag(tag).then(if (several) Modifier.semantics { stateDescription = if (menu.open) "Aufgeklappt" else "Zugeklappt" } else Modifier)
            .padding(Ui2.padding), subtitle, Ui2MenuIcons.property, Ui2Tone.Info, onClick = if (several) menu::toggle else null,
            trailing = if (several) ({ Icon(if (menu.open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, "Immobilie wählen") }) else null)
        if (menu.open) {
            Ui2RowDivider()
            Ui2ChoiceList(options.map { (id, name) -> Ui2Option(id, name, Ui2MenuIcons.property, Ui2Tone.Info) }, selected, tag) { menu.close(); onSelect(it) }
        }
    }
}
