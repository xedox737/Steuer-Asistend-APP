package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.assistent.Aenderung
import com.example.app.assistent.Belegvorschlag
import com.example.app.assistent.Protokolleintrag
import com.example.app.assistent.Ziel
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private const val PROPOSALS = 5

/** Vorschläge nach Vorlage: alt und neu, Grund, „Übernehmen“ und „Ändern“. */
@Composable
internal fun ProposalCards(viewModel: ReceiptViewModel, proposals: List<Belegvorschlag>, state: AssistentStand, talk: AssistentGespraech, open: (Ziel) -> Unit) {
    var all by rememberSaveable(state.frage) { mutableStateOf(false) }
    (if (all) proposals else proposals.take(PROPOSALS)).forEach { proposal -> key(proposal.belegId) { ProposalCard(viewModel, proposal, state, talk, open) } }
    if (!all && proposals.size > PROPOSALS) TextButton({ all = true }, Modifier.testTag("assistant_proposals_all")) { Text("Alle ${proposals.size} Vorschläge anzeigen") }
}

@Composable
private fun ProposalCard(viewModel: ReceiptViewModel, proposal: Belegvorschlag, state: AssistentStand, talk: AssistentGespraech, open: (Ziel) -> Unit) {
    val id = proposal.belegId
    var editing by rememberSaveable { mutableStateOf(false) }
    val done = state.erledigt[id]?.let { entry -> talk.aenderungen?.eintraege?.collectAsStateWithLifecycle()?.value?.firstOrNull { it.id == entry } }
    Ui2Card(Modifier.testTag("assistant_proposal_$id")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (done != null) "Übernommen" else "Vorschlag", Modifier.weight(1f).semantics { heading(); if (done != null) liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (done != null) Ui2Badge("Gespeichert", Ui2Tone.Success)
            else Ui2Badge(if (proposal.aenderungen.size == 1) "1 Änderung" else "${proposal.aenderungen.size} Änderungen", Ui2Tone.Ai)
        }
        Ui2ListRow(proposal.name, Modifier.testTag("assistant_proposal_open_$id"), receiptDisplayDate(proposal.datum), Icons.Outlined.Description, onClick = { open(Ziel.Beleg(id)) },
            trailing = { Text(LedgerPresentation.money(proposal.betrag), style = MaterialTheme.typography.titleSmall) })
        proposal.aenderungen.forEach { Ui2RowDivider(); ChangeRow(it) }
        if (done == null) {
            if (proposal.gruende.isNotEmpty()) Ui2Notice("Warum? " + proposal.gruende.joinToString(" "), Ui2Tone.Ai, Icons.Outlined.Psychology, "assistant_reason_$id")
            if (proposal.fehlt.isNotEmpty()) Text("Danach noch offen: ${proposal.fehlt.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (editing) ProposalEditor(viewModel, proposal, talk)
        }
        state.fehler[id]?.let { SettingsError(it, "assistant_error_$id") }
        FlowButtons {
            if (done != null) Ui2SecondaryButton("Rückgängig", { talk.zuruecknehmen(done) }, Modifier.fillMaxWidth().testTag("assistant_undo_$id"), enabled = !state.laeuft)
            else {
                Ui2PrimaryButton("Übernehmen", { editing = false; talk.uebernehmen(proposal) }, Modifier.fillMaxWidth().testTag("assistant_accept_$id"), enabled = !state.laeuft && proposal.aenderungen.isNotEmpty(), icon = Icons.Outlined.Check)
                Ui2SecondaryButton(if (editing) "Fertig geändert" else "Ändern", { editing = !editing }, Modifier.fillMaxWidth().testTag("assistant_change_$id"))
            }
        }
    }
}

@Composable
private fun FlowButtons(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), content = content)

@Composable
private fun ChangeRow(change: Aenderung) {
    val old = change.alt.ifBlank { "leer" }
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "${change.angabe.titel}: bisher $old, neu ${change.neu}" }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(change.angabe.titel, Modifier.weight(.34f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowChange(old, change.neu, Modifier.weight(.66f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowChange(old: String, new: String, modifier: Modifier) = FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
    Text(buildAnnotatedString { withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(old) } }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(18.dp).align(Alignment.CenterVertically), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(new, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
}

/** Jede Auswahl klappt unter ihrem Feld auf und ändert nur den Vorschlag. */
@Composable
private fun ProposalEditor(viewModel: ReceiptViewModel, proposal: Belegvorschlag, talk: AssistentGespraech) {
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val active = properties.filter { it.status != IMMOBILIE_ARCHIVIERT }
    val property = properties.firstOrNull { it.propertyId == proposal.neu.propertyId }
    val units = property?.let { haus -> viewModel.getWohneinheitenForProperty(haus).map { PropertyUnitScopedData.stableUnitId(haus.propertyId, it) to it.name } }.orEmpty()
    val id = proposal.belegId
    Column(Modifier.fillMaxWidth().testTag("assistant_editor_$id"), Arrangement.spacedBy(8.dp)) {
        Ui2Dropdown("Immobilie", proposal.neu.propertyId, active.map { it.propertyId }, { value -> active.firstOrNull { it.propertyId == value }?.let { it.name.ifBlank { it.adresse } }.orEmpty() }, "assistant_edit_property_$id", Ui2MenuIcons.property) {
            talk.anpassen(proposal, proposal.ziel.copy(propertyId = it, unitId = ""))
        }
        if (units.isNotEmpty()) Ui2Dropdown("Wohnung", proposal.neu.unitId, listOf("") + units.map { it.first }, { value -> units.firstOrNull { it.first == value }?.second ?: "Ganzes Haus" }, "assistant_edit_unit_$id", Ui2MenuIcons.unit) {
            talk.anpassen(proposal, proposal.ziel.copy(propertyId = proposal.neu.propertyId, unitId = it))
        }
        val menu = rememberUi2Menu()
        Text("Kategorie", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Ui2ChoiceCard(menu.open) {
            Ui2ChoiceHeader(Ui2MenuIcons.category, proposal.neu.unterkategorie.ifBlank { proposal.neu.hauptkategorie }.ifBlank { "Bitte wählen" }, "assistant_edit_category_$id", "Kategorie wählen", menu.open, onToggle = menu::toggle)
            if (menu.open) Column(Modifier.padding(8.dp)) { ReceiptCategoryChoices { main, sub -> menu.close(); talk.anpassen(proposal, proposal.ziel.copy(kategorie = main to sub)) } }
        }
    }
}

private val dayFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private fun dayTitle(day: LocalDate?, today: LocalDate) = when (day) { null -> "Ohne Datum"; today -> "Heute"; today.minusDays(1) -> "Gestern"; else -> dayFormat.format(day) }

/** Protokoll nach Vorlage, nach Tagen gruppiert. */
@Composable
internal fun ChangeLog(entries: List<Protokolleintrag>, state: AssistentStand, talk: AssistentGespraech, open: (Ziel) -> Unit) = Column(Modifier.fillMaxWidth().testTag("assistant_log"), Arrangement.spacedBy(10.dp)) {
    if (entries.isEmpty()) Ui2Card { SettingsNote("Noch nichts übernommen. Sobald du einen Vorschlag des Assistenten übernimmst, steht er hier.") }
    val today = LocalDate.now()
    var shown by rememberSaveable { mutableIntStateOf(20) }
    entries.take(shown).groupBy { runCatching { LocalDateTime.parse(it.zeit).toLocalDate() }.getOrNull() }.forEach { (day, list) ->
        Ui2Card {
            Text(dayTitle(day, today), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            list.forEachIndexed { index, entry ->
                if (index > 0) Ui2RowDivider()
                val undone = entry.zurueckgenommen.isNotEmpty()
                Ui2ListRow(entry.name, Modifier.testTag("assistant_log_${entry.id}"), entry.aenderungen.joinToString(" · ") { "${it.angabe.titel}: ${it.alt.ifBlank { "leer" }} → ${it.neu}" },
                    if (undone) Icons.Outlined.Undo else Icons.Outlined.Description, if (undone) Ui2Tone.Neutral else Ui2Tone.Ai, onClick = { open(Ziel.Beleg(entry.belegId)) })
                if (undone) Ui2Badge("Zurückgenommen", Ui2Tone.Neutral)
                else TextButton({ talk.zuruecknehmen(entry) }, Modifier.testTag("assistant_log_undo_${entry.id}"), enabled = !state.laeuft) { Text("Rückgängig") }
                state.fehler[entry.belegId]?.let { if (!undone) SettingsError(it, "assistant_log_error_${entry.id}") }
            }
        }
    }
    if (entries.size > shown) TextButton({ shown += 20 }) { Text("Weitere anzeigen") }
    if (entries.isNotEmpty()) Text("Gespeichert werden die letzten 200 Änderungen.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
