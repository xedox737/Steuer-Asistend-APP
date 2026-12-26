@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import com.example.util.DateFormatUtils

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.util.LogbookCsvExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Angefangene Fahrten zum Fortsetzen oder Verwerfen. */
@Composable
internal fun LogbookDraftCards(drafts: Map<String, String>, viewModel: ReceiptViewModel, onResume: (Int) -> Unit) {
    var discard by remember { mutableStateOf<String?>(null) }
    val readable = drafts.mapNotNull { (key, raw) -> runCatching { key to JSONObject(raw) }.getOrNull() }
    if (readable.isNotEmpty()) Ui2Section("Entwürfe", Modifier.testTag("logbook_drafts")) {
        readable.forEachIndexed { index, (key, draft) ->
            if (index > 0) Ui2RowDivider()
            Ui2ListRow("Fahrt fortsetzen", Modifier.testTag("logbook_draft_$key"), draft.optString("purpose").ifBlank { "Unfertige Fahrt vorhanden" },
                Icons.Outlined.Description, Ui2Tone.Success, onClick = { onResume(key.toIntOrNull() ?: 0) },
                trailing = { IconButton({ discard = key }) { Icon(Icons.Outlined.Delete, "Entwurf verwerfen") } })
        }
    }
    discard?.let { key ->
        AlertDialog(onDismissRequest = { discard = null }, title = { Text("Entwurf verwerfen?") },
            text = { Text("Die ungespeicherten Eingaben dieser Fahrt werden gelöscht.") },
            confirmButton = { TextButton(onClick = { viewModel.clearLogbookDraft(key); discard = null }) { Text("Verwerfen") } },
            dismissButton = { TextButton(onClick = { discard = null }) { Text("Behalten") } })
    }
}

@Composable
internal fun LogbookReceiptPicker(receipts: List<Receipt>, onDismiss: () -> Unit, onSelect: (Receipt) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Beleg verknüpfen") }, text = {
        Column {
            OutlinedTextField(search, { search = it }, label = { Text("Beleg suchen") }, singleLine = true)
            Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState())) {
                receipts.filter { "${it.aussteller} ${DateFormatUtils.safeFormat(it.datum)} ${it.beschreibung}".contains(search, true) }.forEach { receipt ->
                    TextButton(onClick = { onSelect(receipt) }) { Text("${receipt.aussteller} · ${DateFormatUtils.safeFormat(receipt.datum)}") }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } })
}

@Composable
internal fun LogbookTripBrowser(trips: List<LogbookTrip>, onBack: () -> Unit, onOpen: (LogbookTrip) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var search by rememberSaveable { mutableStateOf("") }
    var year by rememberSaveable { mutableStateOf("") }
    var month by rememberSaveable { mutableStateOf("") }
    var cancelled by rememberSaveable { mutableStateOf(false) }
    var csv by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val filtered = trips.filter { trip ->
        (cancelled || trip.cancelledAt.isBlank()) && (year.isBlank() || trip.date.startsWith(year)) &&
            (month.isBlank() || trip.date.substringAfter('-').substringBefore('-') == month) &&
            "${trip.purpose} ${trip.startAddress} ${trip.destinationAddress} ${trip.propertyReference}".contains(search, true)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(("\uFEFF" + csv).toByteArray(Charsets.UTF_8)) }
            } }
            message = result.fold({ "CSV gespeichert." }, { "Export fehlgeschlagen: ${it.message}" })
        }
    }
    var shown by rememberSaveable(search, year, month, cancelled) { mutableStateOf(TRIPS_PER_PAGE) }
    Ui2Page("Alle Fahrten", "${filtered.size} von ${trips.size} · ${filtered.filter { it.cancelledAt.isBlank() }.sumOf { it.taxDistanceKm }.germanKm()}", onBack, "logbook_trips") {
        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().testTag("logbook_search"), label = { Text("Fahrten suchen") }, singleLine = true, shape = Ui2.controlShape)
        LogbookPeriodFilter(year, trips.map { it.date.take(4) }.distinct().sortedDescending(), month, { year = it }) { month = it }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(cancelled, role = Role.Checkbox) { cancelled = it }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Checkbox(cancelled, null)
            Text("Stornierte Fahrten anzeigen", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground)
        }
        if (filtered.isEmpty()) Ui2Card { Text("Keine passenden Fahrten.", style = MaterialTheme.typography.bodyMedium) }
        else Ui2Card {
            filtered.take(shown).forEachIndexed { index, trip ->
                if (index > 0) Ui2RowDivider()
                val active = trip.cancelledAt.isBlank()
                Ui2ListRow("${trip.startAddress.substringBefore(',')} → ${trip.destinationAddress.substringBefore(',')}", Modifier.testTag("logbook_trip_${trip.id}"),
                    "${DateFormatUtils.safeFormat(trip.date)} · ${trip.purpose} · ${if (active) trip.taxDistanceKm.germanKm() else "Storniert"}",
                    Icons.Outlined.DirectionsCar, if (active) Ui2Tone.Info else Ui2Tone.Neutral, onClick = { onOpen(trip) })
            }
            if (filtered.size > shown) TextButton({ shown += TRIPS_PER_PAGE }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Weitere ${minOf(TRIPS_PER_PAGE, filtered.size - shown)} anzeigen") }
        }
        Ui2SecondaryButton("CSV exportieren (${filtered.size})", { csv = LogbookCsvExporter.create(filtered); export.launch("Fahrtenbuch-${LocalDate.now()}.csv") },
            Modifier.fillMaxWidth(), enabled = filtered.isNotEmpty())
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground) }
    }
}

private const val TRIPS_PER_PAGE = 50

/** Jahr und Monat nebeneinander; die Liste klappt darunter in voller Breite auf. */
@Composable
private fun LogbookPeriodFilter(year: String, years: List<String>, month: String, onYear: (String) -> Unit, onMonth: (String) -> Unit) {
    val yearMenu = rememberUi2Menu()
    val monthMenu = rememberUi2Menu()
    fun monthName(value: String) = value.toIntOrNull()?.let { java.time.Month.of(it).getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, java.util.Locale.GERMAN) } ?: "Alle Monate"
    Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            Ui2ChoiceCard(yearMenu.open, Modifier.weight(1f)) {
                Ui2ChoiceHeader(Ui2MenuIcons.calendar, year.ifBlank { "Alle Jahre" }, "logbook_year", "Jahr wählen", yearMenu.open, onToggle = yearMenu::toggle)
            }
            Ui2ChoiceCard(monthMenu.open, Modifier.weight(1f)) {
                Ui2ChoiceHeader(Ui2MenuIcons.calendar, monthName(month), "logbook_month", "Monat wählen", monthMenu.open, onToggle = monthMenu::toggle)
            }
        }
        if (yearMenu.open) Ui2ChoiceCard(true) {
            Ui2ChoiceList((listOf("") + years).map { Ui2Option(it, it.ifBlank { "Alle Jahre" }, Ui2MenuIcons.calendar) }, year, "logbook_year") { yearMenu.close(); onYear(it) }
        }
        if (monthMenu.open) Ui2ChoiceCard(true) {
            Ui2ChoiceList((listOf("") + (1..12).map { it.toString().padStart(2, '0') }).map { Ui2Option(it, monthName(it), Ui2MenuIcons.calendar) },
                month, "logbook_month") { monthMenu.close(); onMonth(it) }
        }
    }
}

@Composable
internal fun LogbookManageActions(trip: LogbookTrip, viewModel: ReceiptViewModel) {
    val dateFields = rememberDateFieldValidation()
    val scope = rememberCoroutineScope()
    var action by remember { mutableStateOf<String?>(null) }
    var date by remember(trip.updatedAt) { mutableStateOf(trip.date) }
    var time by remember(trip.updatedAt) { mutableStateOf(trip.time) }
    var purpose by remember(trip.updatedAt) { mutableStateOf(trip.purpose) }
    var km by remember(trip.updatedAt) { mutableStateOf(NumberFieldInput.prefill(trip.taxDistanceKm)) }
    var reason by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    if (trip.cancelledAt.isBlank()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Ui2SecondaryButton("Korrigieren", { action = "Korrigieren"; confirmed = false; reason = ""; message = null })
        Ui2SecondaryButton("Stornieren", { action = "Stornieren"; confirmed = false; reason = ""; message = null })
    }
    val history = runCatching { JSONArray(trip.historyJson) }.getOrDefault(JSONArray())
    if (history.length() > 0) Ui2Section("Änderungsverlauf") {
        for (index in 0 until history.length()) {
            val record = history.getJSONObject(index)
            if (index > 0) Ui2RowDivider()
            Text("${DateFormatUtils.displayText(record.optString("at"))} · ${record.optString("action")}: ${record.optString("reason")}", style = MaterialTheme.typography.bodyMedium)
            Text("Vorher: ${DateFormatUtils.safeFormat(record.optString("date"))} · ${record.optString("purpose")} · ${record.optDouble("km").germanKm()}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    action?.let { currentAction ->
        AlertDialog(onDismissRequest = { if (!busy) action = null }, title = { Text("Fahrt ${currentAction.lowercase()}") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (currentAction == "Korrigieren") {
                    AppDateField(value = date, onValueChange = { date = it }, label = "Datum", required = true, onValidityChange = { dateFields.update("date", it) })
                    OutlinedTextField(time, { time = it }, label = { Text("Fahrtzeit (optional, HH:mm)") }, singleLine = true)
                    OutlinedTextField(purpose, { purpose = it }, label = { Text("Zweck") })
                    OutlinedTextField(km, { km = it }, label = { Text("Geprüfte Gesamtstrecke (km)") }, singleLine = true)
                }
                OutlinedTextField(reason, { reason = it }, label = { Text("Grund") })
                Text(if (currentAction == "Korrigieren") "Die Fahrt und ihr Kostenbeleg werden gemeinsam geändert. Die bisherige Fassung bleibt im Änderungsverlauf erhalten."
                    else "Die Fahrt bleibt als storniert erhalten. Ihr Kostenbeleg wird aus den aktiven Buchungen entfernt.")
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(confirmed, role = Role.Checkbox) { confirmed = it }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Checkbox(confirmed, null); Text("Angaben geprüft und Änderung bestätigen")
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(enabled = confirmed && reason.isNotBlank() && !busy, onClick = {
                if (currentAction == "Korrigieren" && !dateFields.isValid) return@TextButton
                busy = true
                scope.launch {
                    val result = if (currentAction == "Stornieren") viewModel.cancelLogbookTrip(trip.id, reason.trim())
                        else viewModel.correctLogbookTrip(trip.id, date.trim(), purpose.trim(), NumberFieldInput.nonNegative(km, positive = true).value ?: Double.NaN, reason.trim(), time.trim())
                    busy = false
                    result.fold({ message = null; action = null }, { message = it.message ?: "Änderung fehlgeschlagen." })
                }
            }) { Text(currentAction) }
        }, dismissButton = { TextButton(enabled = !busy, onClick = { action = null }) { Text("Abbrechen") } })
    }
}
