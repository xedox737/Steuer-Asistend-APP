package com.example.assistent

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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.*
import com.example.assistent.regeln.Aenderung
import com.example.assistent.regeln.Antwort
import com.example.assistent.regeln.Belegvorschlag
import com.example.assistent.regeln.Buchungsart
import com.example.assistent.regeln.Aufgabeneingriff
import com.example.assistent.regeln.Buchungseingriff
import com.example.assistent.regeln.Buchungsvorschlag
import com.example.assistent.regeln.Buchungsziel
import com.example.assistent.regeln.Belegeingriff
import com.example.assistent.regeln.Fristvorschlag
import com.example.assistent.regeln.Protokolleintrag
import com.example.assistent.regeln.Ziel
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private const val PROPOSALS = 5

/** Vorschläge nach Vorlage: alt und neu, Grund, „Übernehmen“ und „Ändern“. */
@Composable
internal fun ProposalCards(viewModel: ReceiptViewModel, answer: Antwort, state: AssistentStand, talk: AssistentGespraech, open: (Ziel) -> Unit) {
    var all by rememberSaveable(state.frage) { mutableStateOf(false) }
    val count = answer.vorschlaege.size + answer.buchungsvorschlaege.size + answer.fristvorschlaege.size
    val shown = if (all) count else PROPOSALS
    answer.vorschlaege.take(shown).forEach { p ->
        key(p.belegId) {
            ProposalCard(p.belegId.toString(), p.name, p.datum, p.betrag, Icons.Outlined.Description, Ziel.Beleg(p.belegId), p.aenderungen, p.gruende,
                if (p.fehlt.isEmpty()) "" else "Danach noch offen: ${p.fehlt.joinToString(", ")}", state, talk, open, { talk.uebernehmen(p) }) { ProposalEditor(viewModel, p, talk) }
        }
    }
    answer.buchungsvorschlaege.take(shown).forEach { p ->
        key(p.transactionId) {
            ProposalCard(p.transactionId, p.name, p.datum, p.betrag, Icons.Outlined.AccountBalance, Ziel.Buchung(p.transactionId), p.aenderungen, p.gruende,
                // Beleg, Umbuchung und Privat schließen die Buchung ab, Immobilie und Kategorie allein nicht.
                p.hinweis.ifEmpty { when (p.art) { Buchungsart.ZUORDNEN -> "Danach fehlt noch der Beleg."; Buchungsart.BELEG -> "Fehlt die Immobilie, übernimmt die Buchung sie vom Beleg."; else -> "" } }, state, talk, open, { talk.uebernehmen(p) }) { BankProposalEditor(viewModel, p, talk) }
        }
    }
    answer.fristvorschlaege.take(shown).forEach { p ->
        key(p.aufgabe.id) {
            // Ohne Fundstelle soll niemand einer Frist trauen, deshalb steht sie immer dabei.
            ProposalCard(p.aufgabe.id, p.dokument, "", null, Icons.Outlined.Folder, Ziel.Dokument(p.dokumentId), p.aenderungen, emptyList(), p.hinweis, state, talk, open, { talk.uebernehmen(p) },
                extra = { Ui2Notice("Im Dokument steht: ${p.fundstelle}", Ui2Tone.Ai, Icons.Outlined.FormatQuote, "assistant_source_${p.aufgabe.id}") }) { DeadlineEditor(p, talk) }
        }
    }
    if (!all && count > PROPOSALS) TextButton({ all = true }, Modifier.testTag("assistant_proposals_all")) { Text("Alle $count Vorschläge anzeigen") }
}

@Composable
private fun ProposalCard(id: String, name: String, date: String, amount: Double?, icon: ImageVector, target: Ziel, changes: List<Aenderung>, reasons: List<String>, note: String,
    state: AssistentStand, talk: AssistentGespraech, open: (Ziel) -> Unit, accept: () -> Unit, extra: @Composable () -> Unit = {}, editor: @Composable () -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val done = state.erledigt[id]?.let { entry -> talk.aenderungen?.eintraege?.collectAsStateWithLifecycle()?.value?.firstOrNull { it.id == entry } }
    Ui2Card(Modifier.testTag("assistant_proposal_$id")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (done != null) "Übernommen" else "Vorschlag", Modifier.weight(1f).semantics { heading(); if (done != null) liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (done != null) Ui2Badge("Gespeichert", Ui2Tone.Success)
            else Ui2Badge(if (changes.size == 1) "1 Änderung" else "${changes.size} Änderungen", Ui2Tone.Ai)
        }
        Ui2ListRow(name, Modifier.testTag("assistant_proposal_open_$id"), if (date.isEmpty()) "Dokument öffnen" else receiptDisplayDate(date), icon, onClick = { open(target) },
            trailing = amount?.let { { Text(LedgerPresentation.money(it), style = MaterialTheme.typography.titleSmall) } })
        changes.forEach { Ui2RowDivider(); ChangeRow(it) }
        if (done == null) {
            extra()
            if (reasons.isNotEmpty()) Ui2Notice("Warum? " + reasons.joinToString(" "), Ui2Tone.Ai, Icons.Outlined.Psychology, "assistant_reason_$id")
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (editing) editor()
        }
        state.fehler[id]?.let { SettingsError(it, "assistant_error_$id") }
        FlowButtons {
            if (done != null) Ui2SecondaryButton("Rückgängig", { talk.zuruecknehmen(done) }, Modifier.fillMaxWidth().testTag("assistant_undo_$id"), enabled = !state.laeuft)
            else {
                Ui2PrimaryButton("Übernehmen", { editing = false; accept() }, Modifier.fillMaxWidth().testTag("assistant_accept_$id"), enabled = !state.laeuft && changes.isNotEmpty(), icon = Icons.Outlined.Check)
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

@Composable
private fun ProposalEditor(viewModel: ReceiptViewModel, proposal: Belegvorschlag, talk: AssistentGespraech) = AssignmentFields(viewModel, proposal.belegId.toString(), proposal.neu.propertyId, proposal.neu.unitId,
    proposal.neu.hauptkategorie to proposal.neu.unterkategorie,
    { talk.anpassen(proposal, proposal.ziel.copy(propertyId = it, unitId = "")) }, { talk.anpassen(proposal, proposal.ziel.copy(propertyId = proposal.neu.propertyId, unitId = it)) }, { talk.anpassen(proposal, proposal.ziel.copy(kategorie = it)) })

/** Erst was mit der Zahlung geschehen soll, dann bei Bedarf Immobilie und Kategorie. */
@Composable
private fun BankProposalEditor(viewModel: ReceiptViewModel, proposal: Buchungsvorschlag, talk: AssistentGespraech) = AssignmentFields(viewModel, proposal.transactionId, proposal.propertyId, proposal.unitId, proposal.kategorie,
    { talk.anpassen(proposal, proposal.ziel.copy(propertyId = it, unitId = "")) }, { talk.anpassen(proposal, proposal.ziel.copy(propertyId = proposal.propertyId, unitId = it)) }, { talk.anpassen(proposal, proposal.ziel.copy(kategorie = it)) },
    fields = proposal.art == Buchungsart.ZUORDNEN) {
    Ui2Dropdown("Art", proposal.art, proposal.moeglich, { it.titel }, "assistant_edit_kind_${proposal.transactionId}", Icons.Outlined.AccountBalance) { talk.anpassen(proposal, Buchungsziel(art = it, erledigt = proposal.ziel.erledigt)) }
}

/** Titel und Datum lassen sich vor dem Übernehmen ändern; zugeordnet ist die Aufgabe wie das Dokument. */
@Composable
private fun DeadlineEditor(proposal: Fristvorschlag, talk: AssistentGespraech) = Column(Modifier.fillMaxWidth().testTag("assistant_editor_${proposal.aufgabe.id}"), Arrangement.spacedBy(8.dp)) {
    OutlinedTextField(proposal.aufgabe.titel, { talk.anpassen(proposal, titel = it) }, Modifier.fillMaxWidth().testTag("assistant_edit_title_${proposal.aufgabe.id}"), label = { Text("Aufgabe") }, shape = Ui2.controlShape)
    AppDateField(proposal.aufgabe.faellig, { talk.anpassen(proposal, faellig = it) }, "Fällig am", Modifier.fillMaxWidth(), required = true, testTag = "assistant_edit_due_${proposal.aufgabe.id}")
}

/** Jede Auswahl klappt unter ihrem Feld auf und ändert nur den Vorschlag. */
@Composable
private fun AssignmentFields(viewModel: ReceiptViewModel, id: String, propertyId: String, unitId: String, category: Pair<String, String>, onProperty: (String) -> Unit, onUnit: (String) -> Unit, onCategory: (Pair<String, String>) -> Unit,
    fields: Boolean = true, before: @Composable () -> Unit = {}) {
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val active = properties.filter { it.status != IMMOBILIE_ARCHIVIERT }
    val units = properties.firstOrNull { it.propertyId == propertyId }?.let { haus -> viewModel.getWohneinheitenForProperty(haus).map { PropertyUnitScopedData.stableUnitId(haus.propertyId, it) to it.name } }.orEmpty()
    Column(Modifier.fillMaxWidth().testTag("assistant_editor_$id"), Arrangement.spacedBy(8.dp)) {
        before()
        if (!fields) return@Column
        Ui2Dropdown("Immobilie", propertyId, active.map { it.propertyId }, { value -> active.firstOrNull { it.propertyId == value }?.let { it.name.ifBlank { it.adresse } }.orEmpty() }, "assistant_edit_property_$id", Ui2MenuIcons.property, onSelect = onProperty)
        if (units.isNotEmpty()) Ui2Dropdown("Wohnung", unitId, listOf("") + units.map { it.first }, { value -> units.firstOrNull { it.first == value }?.second ?: "Ganzes Haus" }, "assistant_edit_unit_$id", Ui2MenuIcons.unit, onSelect = onUnit)
        val menu = rememberUi2Menu()
        Text("Kategorie", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Ui2ChoiceCard(menu.open) {
            Ui2ChoiceHeader(Ui2MenuIcons.category, category.second.ifBlank { category.first }.ifBlank { "Bitte wählen" }, "assistant_edit_category_$id", "Kategorie wählen", menu.open, onToggle = menu::toggle)
            if (menu.open) Column(Modifier.padding(8.dp)) { ReceiptCategoryChoices { main, sub -> menu.close(); onCategory(main to sub) } }
        }
    }
}

private val dayFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private fun dayTitle(day: LocalDate?, today: LocalDate) = when (day) { null -> "Ohne Datum"; today -> "Heute"; today.minusDays(1) -> "Gestern"; else -> dayFormat.format(day) }

/** Protokoll nach Vorlage, nach Tagen gruppiert. */
@Composable
internal fun ChangeLog(entries: List<Protokolleintrag>, state: AssistentStand, talk: AssistentGespraech, onSeen: (String) -> Unit, open: (Ziel) -> Unit) = Column(Modifier.fillMaxWidth().testTag("assistant_log"), Arrangement.spacedBy(10.dp)) {
    LaunchedEffect(entries.firstOrNull()?.zeit) { entries.firstOrNull()?.let { onSeen(it.zeit) } }
    if (entries.isEmpty()) Ui2Card { SettingsNote("Noch nichts geändert. Was du übernimmst oder der Assistent selbst erledigt, steht hier.") }
    val today = LocalDate.now()
    var shown by rememberSaveable { mutableIntStateOf(20) }
    entries.take(shown).groupBy { runCatching { LocalDateTime.parse(it.zeit).toLocalDate() }.getOrNull() }.forEach { (day, list) ->
        Ui2Card {
            Text(dayTitle(day, today), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            list.forEachIndexed { index, entry ->
                if (index > 0) Ui2RowDivider()
                val (icon, target) = when (val it = entry.eingriff) { is Belegeingriff -> Icons.Outlined.Description to Ziel.Beleg(it.belegId); is Buchungseingriff -> Icons.Outlined.AccountBalance to Ziel.Buchung(it.transactionId); is Aufgabeneingriff -> Icons.Outlined.Folder to Ziel.Dokument(it.dokumentId) }
                val undone = entry.zurueckgenommen.isNotEmpty()
                Ui2ListRow(entry.name, Modifier.testTag("assistant_log_${entry.id}"), entry.aenderungen.joinToString(" · ") { "${it.angabe.titel}: ${it.alt.ifBlank { "leer" }} → ${it.neu}" },
                    if (undone) Icons.Outlined.Undo else icon, if (undone) Ui2Tone.Neutral else Ui2Tone.Ai, onClick = { open(target) })
                if (entry.selbst) Ui2Badge("Selbst erledigt", Ui2Tone.Ai, Modifier.testTag("assistant_log_self_${entry.id}"))
                if (undone) Ui2Badge("Zurückgenommen", Ui2Tone.Neutral)
                else TextButton({ talk.zuruecknehmen(entry) }, Modifier.testTag("assistant_log_undo_${entry.id}"), enabled = !state.laeuft) { Text("Rückgängig") }
                state.fehler[entry.eingriff.schluessel]?.let { if (!undone) SettingsError(it, "assistant_log_error_${entry.id}") }
            }
        }
    }
    if (entries.size > shown) TextButton({ shown += 20 }) { Text("Weitere anzeigen") }
    if (entries.isNotEmpty()) Text("Gespeichert werden die letzten 200 Änderungen.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
