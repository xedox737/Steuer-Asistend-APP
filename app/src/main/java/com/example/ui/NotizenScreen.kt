package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.belege.BelegText
import com.example.app.gehirn.Notiz
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import java.util.UUID

private const val CLOSE = ""

/** Notizen zum Händler eines Belegs. */
@Composable
internal fun ReceiptNotes(notes: List<Notiz>, receipt: Receipt) {
    val own = notes.filter { it.gehoertZu(receipt.aussteller, receipt.propertyId) }
    if (own.isNotEmpty()) Ui2Section(if (own.size == 1) "Deine Notiz" else "Deine Notizen", Modifier.testTag("receipt_note")) {
        own.forEachIndexed { index, note ->
            if (index > 0) Ui2RowDivider()
            Text(note.text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun NoteRow(note: Notiz, property: String, active: Boolean = false, onClick: () -> Unit) =
    Ui2ListRow(note.titel.let { if (it.length > 80) it.take(80).trimEnd() + "…" else it }, Modifier.testTag("note_${note.id}").semantics { if (active) stateDescription = "Geöffnet" },
        listOf(note.haendler, property, DateFormatUtils.safeFormat(note.geaendert)).filter { it.isNotBlank() }.joinToString(" · "),
        Icons.Outlined.EditNote, if (active) Ui2Tone.Info else Ui2Tone.Ai, onClick = onClick)

/** Liste und Bearbeitung der eigenen Notizen; auf breiten Fenstern nebeneinander. [start]: diese Notiz gleich öffnen. */
@Composable
internal fun NotizenPage(viewModel: ReceiptViewModel, start: String?, onBack: () -> Unit) {
    val notes by viewModel.notizen.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val first = notes.firstOrNull { it.id == start }
    // Eine neue Notiz bekommt ihre ID beim Öffnen: Doppeltes Tippen auf „Speichern“ legt sie nicht zweimal an.
    var selected by rememberSaveable { mutableStateOf(first?.id) }
    var text by rememberSaveable { mutableStateOf(first?.text.orEmpty()) }
    var vendor by rememberSaveable { mutableStateOf(first?.haendler.orEmpty()) }
    var property by rememberSaveable { mutableStateOf(first?.propertyId.orEmpty()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    // Wohin es nach „Verwerfen“ geht: eine Notiz-ID oder [CLOSE].
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val states = rememberSaveableStateHolder()
    val note = notes.firstOrNull { it.id == selected }
    val changed = selected != null && (text != note?.text.orEmpty() || vendor != note?.haendler.orEmpty() || property != note?.propertyId.orEmpty())
    fun show(target: String) {
        val next = notes.firstOrNull { it.id == target }
        selected = target.takeIf { it != CLOSE }; error = null; pending = null
        text = next?.text.orEmpty(); vendor = next?.haendler.orEmpty(); property = next?.propertyId.orEmpty()
    }
    fun go(target: String) { if (target == selected) return; if (changed) pending = target else show(target) }
    val propertyName = { id: String -> properties.firstOrNull { it.propertyId == id }?.let { it.name.ifBlank { it.adresse } }.orEmpty() }

    BackHandler { if (selected != null) go(CLOSE) else onBack() }
    pending?.let { target ->
        AlertDialog({ pending = null }, title = { Text("Änderungen verwerfen?") }, text = { Text("Die Notiz ist noch nicht gespeichert.") },
            confirmButton = { TextButton({ show(target) }, Modifier.testTag("note_discard")) { Text("Verwerfen") } },
            dismissButton = { TextButton({ pending = null }) { Text("Weiter bearbeiten") } })
    }

    val editor: @Composable ColumnScope.() -> Unit = {
        val id = selected.orEmpty()
        Ui2Card(Modifier.testTag("note_form")) {
            OutlinedTextField(text, { text = it; error = null }, Modifier.fillMaxWidth().testTag("note_text"), label = { Text("Notiz") },
                placeholder = { Text("z. B. Kundennummer 4711, Ansprechpartner im Büro") }, minLines = 4, shape = Ui2.controlShape)
            OutlinedTextField(vendor, { vendor = it }, Modifier.fillMaxWidth().testTag("note_vendor"), label = { Text("Händler (freiwillig)") }, singleLine = true, shape = Ui2.controlShape)
            VendorSuggestions(viewModel, vendor) { vendor = it }
            SettingsNote("Mit Händler erscheint die Notiz an seinen Belegen.")
            Ui2Dropdown("Immobilie (freiwillig)", property, listOf("") + properties.filter { it.status != "Archiviert" }.map { it.propertyId },
                { if (it.isEmpty()) "Nicht festgelegt" else propertyName(it).ifBlank { "Nicht mehr vorhanden" } }, "note_property", Ui2MenuIcons.property) { property = it }
        }
        error?.let { SettingsError(it, "note_error") }
        Ui2PrimaryButton("Speichern", { viewModel.notizSpeichern(Notiz(id, text, vendor, property)) { message -> if (message == null) show(CLOSE) else error = message } },
            Modifier.fillMaxWidth().testTag("note_save"), enabled = text.isNotBlank(), icon = Icons.Default.Check)
        if (note != null) ForgetButton("Notiz löschen", "note_delete", "Die Notiz wird gelöscht. Belege bleiben unverändert.") {
            viewModel.notizLoeschen(id) { message -> if (message == null) show(CLOSE) else error = message }
        }
    }
    BoxWithConstraints {
        val wide = usesTwoColumns(maxWidth.value - 2 * Ui2.screenPaddingTablet.value, LocalDensity.current.fontScale)
        if (selected != null && !wide) {
            Ui2Page(if (note == null) "Neue Notiz" else "Notiz", "Nur für dich, geht nicht an eine KI", { go(CLOSE) }, "note_detail") { editor() }
            return@BoxWithConstraints
        }
        states.SaveableStateProvider("list") {
            Ui2Page("Eigene Notizen", "Nur für dich, gehen nicht an eine KI", { if (selected != null) go(CLOSE) else onBack() }, "notes") {
                val list: @Composable ColumnScope.() -> Unit = {
                    Ui2SecondaryButton("Notiz hinzufügen", { go(UUID.randomUUID().toString()) }, Modifier.fillMaxWidth().testTag("note_add"), icon = Icons.Default.Add)
                    if (notes.isEmpty()) Ui2Notice("Noch keine Notiz. Halte fest, was du dir merken willst, zum Beispiel eine Kundennummer oder eine Absprache.",
                        Ui2Tone.Info, Icons.Outlined.EditNote, "notes_empty")
                    else Ui2Card(Modifier.testTag("notes_list")) { Rows(notes) { NoteRow(it, propertyName(it.propertyId), it.id == selected) { go(it.id) } } }
                }
                if (wide) Ui2Columns(list) { if (selected != null) editor() else SettingsNote("Wähle links eine Notiz oder lege eine neue an.") } else list()
            }
        }
    }
}

/** Bekannte Händler direkt unter dem Feld, damit die Schreibweise zu den Belegen passt. */
@Composable
private fun ColumnScope.VendorSuggestions(viewModel: ReceiptViewModel, typed: String, onSelect: (String) -> Unit) {
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val wanted = BelegText.norm(typed)
    if (wanted.length < 2) return
    val names = receipts.map { it.aussteller.trim() }.distinctBy(BelegText::nameOhneRechtsform)
    if (names.any { BelegText.nameOhneRechtsform(it) == BelegText.nameOhneRechtsform(typed) }) return
    names.filter { wanted in BelegText.norm(it) }.sortedBy { it.lowercase() }.take(3).forEach { name ->
        Ui2ListRow(name, Modifier.testTag("note_vendor_$name"), "Aus deinen Belegen", Icons.Outlined.Storefront, Ui2Tone.Neutral, onClick = { onSelect(name) })
    }
}
