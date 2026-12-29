package com.example.ki

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.*

private val aiSearchExamples = listOf(
    "Wie viel habe ich dieses Jahr für die Heizung ausgegeben?", "Zeige Baumarkt-Rechnungen", "Ausgaben für Reparaturen"
)

/** Belegsuche in natürlicher Sprache. Aufgeklappt mit Eingabe und Beispielen; Antworten bleiben immer sichtbar. */
@Composable
internal fun AiSearchCard(viewModel: ReceiptViewModel, expanded: Boolean, onToggle: () -> Unit) {
    val state by viewModel.aiSearchState.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val open = expanded || state.isLoading || state.result != null || state.error != null
    Ui2Card(Modifier.testTag("ai_search_card")) {
        Ui2ListRow("Belege mit KI durchsuchen", Modifier.testTag("ai_search_toggle").semantics { stateDescription = if (open) "aufgeklappt" else "zugeklappt" },
            subtitle = if (open) "" else "Fragen in natürlicher Sprache", icon = Icons.Outlined.AutoAwesome, tone = Ui2Tone.Ai, onClick = onToggle,
            trailing = { Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(20.dp)) })
        if (!open) return@Ui2Card
        OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth().testTag("ai_search_input"), shape = Ui2.controlShape, singleLine = true,
            placeholder = { Text("Deine Frage") },
            trailingIcon = {
                IconButton({ viewModel.performAiSearch(input) }, Modifier.testTag("ai_search_submit_button"),
                    enabled = input.isNotBlank() && !state.isLoading) { Icon(Icons.Outlined.AutoAwesome, "KI fragen") }
            })
        if (state.result == null && !state.isLoading) aiSearchExamples.forEach { example ->
            TextButton({ input = example; viewModel.performAiSearch(example) }, Modifier.heightIn(min = 48.dp)) { Text(example) }
        }
        if (state.isLoading) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Die KI durchsucht deine Belege …", style = MaterialTheme.typography.bodyMedium)
        }
        state.result?.let { result ->
            Column(Modifier.testTag("ai_search_result_card"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                result.totalAmount?.let { Ui2Badge("Summe: ${NumberFormatter.format(it)}", Ui2Tone.Success) }
                Text(result.answer, style = MaterialTheme.typography.bodyMedium)
                if (result.matchingReceiptIds.isNotEmpty()) Text("🎯 ${result.matchingReceiptIds.size} passende Belege werden unten angezeigt.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        state.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        if (state.result != null || state.error != null)
            Ui2SecondaryButton("KI-Suche zurücksetzen", { viewModel.clearAiSearch(); input = "" }, Modifier.fillMaxWidth())
    }
}
