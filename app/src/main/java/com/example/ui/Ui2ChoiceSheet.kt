package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class Ui2Option<T>(
    val value: T, val title: String, val icon: ImageVector, val tone: Ui2Tone = Ui2Tone.Neutral, val subtitle: String = "", val count: Int? = null
)

/** Einfachauswahl als Blatt von unten: Symbol, Bezeichnung, Anzahl und Haken an der gewählten Zeile. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> Ui2ChoiceSheet(title: String, options: List<Ui2Option<T>>, selected: T, tag: String, onDismiss: () -> Unit, onSelect: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface, contentColor = colors.onSurface, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag(tag).selectableGroup()
            .padding(start = 8.dp, end = 8.dp, bottom = Ui2.screenPadding)) {
            Text(title, Modifier.padding(start = 8.dp, bottom = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            options.forEach { option ->
                val chosen = option.value == selected
                Surface(Modifier.fillMaxWidth().clip(Ui2.controlShape).selectable(chosen, role = Role.RadioButton) { onSelect(option.value) },
                    shape = Ui2.controlShape, color = if (chosen) Ui2Tone.Info.colors.container else colors.surface, contentColor = colors.onSurface) {
                    Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 8.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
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
}
