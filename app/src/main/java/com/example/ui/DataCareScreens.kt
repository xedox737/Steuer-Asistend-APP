package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.belege.OriginalPruefung
import com.example.app.belege.OriginalStatus
import com.example.data.PermanentDeleteResult
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** „Dokumente & Datenpflege“ nach Vorlage: fehlende Originale, Mieter, Papierkorb, Altbelege und Zurücksetzen. */
@Composable
internal fun DataCareScreen(viewModel: ReceiptViewModel, onRecycleBin: () -> Unit, onBack: () -> Unit) {
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val downloads by viewModel.documentDownloadStatus.collectAsStateWithLifecycle()
    val property by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val units by viewModel.wohneinheitenStatus.collectAsStateWithLifecycle()
    // null, solange noch geprüft wird: Bis dahin wird kein Beleg als fehlend gemeldet.
    val states by produceState<Map<Int, OriginalStatus>?>(null, receipts, downloads) {
        value = withContext(Dispatchers.IO) {
            receipts.associate { receipt ->
                val download = downloads[receipt.id]?.state
                receipt.id to OriginalPruefung.status(OriginalPruefung.liegtLokal(receipt), receipt.driveFileId,
                    nichtAbrufbar = download == DocumentState.ERROR, unlesbar = download == DocumentState.UNSUPPORTED)
            }
        }
    }
    val missing = receipts.filter { states?.get(it.id) == OriginalStatus.FEHLT }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var showMissing by rememberSaveable { mutableStateOf(true) }
    var details by rememberSaveable { mutableStateOf(false) }
    val replace = rememberOriginalReplacement(viewModel, receipts)

    when (dialog) {
        "tenants" -> TenantManagementDialog(viewModel) { dialog = null }
        "property" -> PropertyMetadataFormDialog(viewModel) { dialog = null }
        "reset" -> ResetLocalDataDialog(onConfirm = { viewModel.resetLocalReceiptData(); dialog = null }, onDismiss = { dialog = null })
    }

    SettingsPage("Dokumente & Datenpflege", "Belege prüfen, ersetzen und Daten verwalten", onBack, "management", left = {
        Ui2Card {
            val let = units.count { unitIsLet(it.status) }
            Ui2ListRow((property ?: PropertyMetadata()).name.ifBlank { "Objekt-Stammdaten" }, Modifier.testTag("settings_row_property"),
                if (units.isEmpty()) "Stammdaten bearbeiten" else "Stammdaten · $let vermietet, ${units.size - let} frei",
                Icons.Outlined.Apartment, onClick = { dialog = "property" })
            Ui2RowDivider()
            Ui2ListRow("Mieter verwalten", Modifier.testTag("settings_row_tenants"), "Mieterdaten der vorhandenen Einheiten",
                Icons.Outlined.People, onClick = { dialog = "tenants" })
        }
        replace.error?.let { Ui2Notice(it, Ui2Tone.Danger, Icons.Outlined.ErrorOutline, "original_error") }
        when {
            states == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            receipts.isEmpty() -> Ui2Notice("Noch keine Belege gespeichert", Ui2Tone.Neutral, Icons.Outlined.Info, "originals_none")
            missing.isEmpty() -> Ui2Notice("Zu allen Belegen ist eine Originaldatei vorhanden", Ui2Tone.Success, Icons.Outlined.CheckCircle, "originals_ok")
            else -> {
                Ui2Notice(if (missing.size == 1) "1 Originaldatei prüfen" else "${missing.size} Originaldateien prüfen", Ui2Tone.Warning,
                    Icons.Outlined.ErrorOutline, "originals_missing") { showMissing = !showMissing }
                if (showMissing) MissingOriginals(missing, replace.start)
            }
        }
    }, right = {
        Ui2Notice("Papierkorb öffnen", Ui2Tone.Success, Icons.Outlined.DeleteOutline, "settings_row_recycle", onRecycleBin)
        LegacyReceiptCare(viewModel)
        Ui2Card {
            Ui2ListRow("Technische Details", Modifier.testTag("data_care_details"), icon = Icons.Outlined.Settings, tone = Ui2Tone.Neutral,
                onClick = { details = !details }, trailing = {
                    Icon(if (details) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (details) "Einklappen" else "Ausklappen")
                })
            if (details) {
                val counts = states?.values.orEmpty().groupingBy { it }.eachCount()
                Ui2FactRow("Belege gesamt", receipts.size.toString())
                Ui2FactRow("Original auf diesem Gerät", (counts[OriginalStatus.LOKAL] ?: 0).toString())
                Ui2FactRow("Original nur in Google Drive", (counts[OriginalStatus.DRIVE] ?: 0).toString())
                Ui2FactRow("Original fehlt", (counts[OriginalStatus.FEHLT] ?: 0).toString())
            }
        }
        Ui2Notice("Lokale Belegdaten zurücksetzen", Ui2Tone.Danger, Icons.Outlined.DeleteForever, "settings_row_reset") { dialog = "reset" }
    })
}

@Composable
private fun MissingOriginals(receipts: List<Receipt>, onReplace: (Receipt) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    Ui2Card(Modifier.testTag("originals_list")) {
        (if (all) receipts else receipts.take(20)).forEachIndexed { index, receipt ->
            if (index > 0) Ui2RowDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(receipt.aussteller.ifBlank { "Unbekannter Aussteller" }, style = MaterialTheme.typography.titleSmall)
                    Text("${NumberFormatter.format(receipt.bruttobetrag)} · ${DateFormatUtils.safeFormat(receipt.datum)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Ui2Badge("Datei fehlt", Ui2Tone.Danger)
                }
                FilledTonalButton({ onReplace(receipt) }, Modifier.heightIn(min = 48.dp).testTag("replace_original_${receipt.id}"),
                    shape = Ui2.controlShape, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)) {
                    Text("Original\nersetzen", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (!all && receipts.size > 20) TextButton({ all = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Alle ${receipts.size} anzeigen") }
    }
}

private class OriginalReplacement(val error: String?, val start: (Receipt) -> Unit)

/** Datei auswählen, prüfen und erst nach Bestätigung zum Beleg übernehmen. */
@Composable
private fun rememberOriginalReplacement(viewModel: ReceiptViewModel, receipts: List<Receipt>): OriginalReplacement {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Als ID gemerkt, damit die Auswahl auch nach einem Neuaufbau der Seite zum richtigen Beleg gehört.
    var receiptId by rememberSaveable { mutableStateOf<Int?>(null) }
    var checked by remember { mutableStateOf<Pair<File, FileValidationResult>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) receiptId = null
        else scope.launch {
            try {
                val (file, validation) = withContext(Dispatchers.IO) {
                    val file = File(context.cacheDir, "overview_repair_${System.currentTimeMillis()}")
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input -> file.outputStream().use(input::copyTo) }
                    file to viewModel.validateFileForRepair(context, file)
                }
                if (validation.isValid) { checked = file to validation; error = null }
                else error = validation.errorMessage ?: "Ungültiges Dokument"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Die Datei konnte nicht gelesen werden."
            }
        }
    }
    val receipt = receipts.firstOrNull { it.id == receiptId }
    checked?.let { (file, validation) ->
        if (receipt != null) ConfirmRepairDocumentDialog(receipt = receipt, file = file, validation = validation, viewModel = viewModel,
            onDismiss = { checked = null; receiptId = null })
    }
    return OriginalReplacement(error) { target ->
        error = null; receiptId = target.id
        picker.launch(arrayOf("image/*", "application/pdf"))
    }
}

/** Nacherkennung für ältere Belege. Beides startet nur auf Tipp und ändert nur das genannte Feld. */
@Composable
private fun LegacyReceiptCare(viewModel: ReceiptViewModel) {
    val paymentRunning by viewModel.isBackfillingPaymentMethods.collectAsStateWithLifecycle()
    val paymentStatus by viewModel.paymentBackfillStatus.collectAsStateWithLifecycle()
    val descriptionRunning by viewModel.isBackfillingDescriptions.collectAsStateWithLifecycle()
    val descriptionStatus by viewModel.descriptionBackfillStatus.collectAsStateWithLifecycle()
    val candidates by viewModel.descriptionBackfillCandidates.collectAsStateWithLifecycle()
    var preview by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(false) }
    Ui2Card {
        Ui2ListRow("Altbelege ergänzen", Modifier.testTag("legacy_care"), "Beschreibung und Zahlungsart nacherkennen", Icons.Outlined.AutoFixHigh, Ui2Tone.Ai,
            onClick = { open = !open }, trailing = {
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (open) "Einklappen" else "Ausklappen")
            })
        if (open) {
            Ui2RowDivider()
            Text("Beschreibung nacherkennen", style = MaterialTheme.typography.titleSmall)
            CareNote(descriptionStatus ?: "Prüft nur leere oder offensichtlich durch Aussteller oder Adresse ersetzte Beschreibungen. Andere Belegdaten bleiben unverändert.")
            Ui2SecondaryButton(if (descriptionRunning) "Altbelege werden geprüft …" else "Altbelege prüfen", { viewModel.analyzeLegacyDescriptions() },
                Modifier.fillMaxWidth().testTag("legacy_description_backfill_button"), enabled = !descriptionRunning)
            if (candidates.isNotEmpty()) Ui2SecondaryButton("Vorschau (${candidates.size})", { preview = true },
                Modifier.fillMaxWidth().testTag("legacy_description_preview_button"))
            Ui2RowDivider()
            Text("Zahlungsarten bestehender Belege", style = MaterialTheme.typography.titleSmall)
            CareNote(paymentStatus ?: "Unbekannte Zahlungsarten können aus Belegtext und vorhandenen Originalbildern nacherkannt werden.")
            Ui2SecondaryButton(if (paymentRunning) "Nacherkennung läuft …" else "Zahlungsarten nacherkennen", { viewModel.backfillPaymentMethods() },
                Modifier.fillMaxWidth().testTag("existing_payment_backfill_button"), enabled = !paymentRunning)
        }
    }
    if (preview && candidates.isNotEmpty()) {
        var selected by remember(candidates) { mutableStateOf(candidates.filter { it.isSafe }.map { it.receiptId }.toSet()) }
        AlertDialog(
            onDismissRequest = { preview = false },
            title = { Text("Beschreibungen prüfen") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CareNote("Sichere Treffer sind vorausgewählt. Es wird ausschließlich das Feld Beschreibung/Zweck geändert.")
                    candidates.forEach { candidate ->
                        val chosen = candidate.receiptId in selected
                        Ui2Card {
                            Row(Modifier.toggleable(chosen, role = Role.Checkbox) {
                                selected = if (it) selected + candidate.receiptId else selected - candidate.receiptId
                            }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Checkbox(chosen, null, Modifier.size(48.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(candidate.displayId, style = MaterialTheme.typography.titleSmall)
                                    CareNote(candidate.aussteller)
                                }
                                Ui2Badge(if (candidate.isSafe) "Sicher" else "Prüfen", if (candidate.isSafe) Ui2Tone.Success else Ui2Tone.Warning)
                            }
                            CareNote("Grund: ${candidate.reason}")
                            CareNote("Alt: ${candidate.oldDescription.ifBlank { "(leer)" }}")
                            Text("Neu: ${candidate.newDescription}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                Button({ viewModel.applyDescriptionBackfill(selected); preview = false }, enabled = selected.isNotEmpty()) { Text("Ausgewählte übernehmen") }
            },
            dismissButton = { TextButton({ preview = false }) { Text("Abbrechen") } }
        )
    }
}

@Composable
private fun CareNote(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

private const val DELETE_PENDING = "DELETE_PENDING"

/** „Papierkorb“ nach Vorlage: Belege auswählen, dann wiederherstellen oder nach Rückfrage endgültig löschen. */
@Composable
internal fun RecycleBinScreen(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val receipts by viewModel.deletedReceipts.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableStateOf(listOf<Int>()) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val selected = receipts.filter { it.id in chosen }
    val restorable = selected.filter { it.syncStatus != DELETE_PENDING }
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { viewModel.loadPendingDuplicateCleanupOperations() }

    // Nacheinander, damit jeder Beleg sein eigenes Ergebnis hat und ein Fehler die übrigen nicht verdeckt.
    fun delete(rest: List<Receipt>, done: Int, errors: List<String>) {
        val next = rest.firstOrNull()
        if (next == null) {
            deleting = false
            val ok = when (done) { 0 -> null; 1 -> "1 Beleg endgültig gelöscht."; else -> "$done Belege endgültig gelöscht." }
            message = (listOfNotNull(ok) + errors.distinct()).joinToString("\n") to errors.isEmpty()
        } else viewModel.permanentlyDeleteReceipt(next) { result ->
            when (result) {
                is PermanentDeleteResult.Success -> delete(rest.drop(1), done + 1, errors)
                is PermanentDeleteResult.Error -> delete(rest.drop(1), done,
                    errors + "${next.aussteller.ifBlank { next.getEffectiveDisplayId() }}: ${result.message}")
            }
        }
    }

    DuplicateCleanupDialogs(viewModel)
    if (confirm && selected.isNotEmpty()) AlertDialog(
        onDismissRequest = { confirm = false },
        icon = { Icon(Icons.Outlined.WarningAmber, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("Endgültig löschen?") },
        text = {
            Text((if (selected.size == 1) "Der Beleg „${selected.single().aussteller.ifBlank { selected.single().getEffectiveDisplayId() }}“ wird"
                else "${selected.size} Belege werden") + " unwiderruflich gelöscht. Das lässt sich nicht rückgängig machen.\n\n" +
                "Zugehörige Dateien in Google Drive werden ebenfalls gelöscht. Lokale Bilder bleiben erhalten; nicht mehr zugeordnete Bilder " +
                "kannst du unter Mehr → Daten & Sicherung bei der Datenintegrität einzeln entfernen.")
        },
        confirmButton = {
            Button({ confirm = false; deleting = true; message = null; delete(selected, 0, emptyList()) },
                Modifier.testTag("confirm_permanent_delete_button"),
                colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text("Endgültig löschen") }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("Abbrechen") } }
    )

    val actions: @Composable ColumnScope.() -> Unit = {
        message?.let { (text, ok) -> Ui2Notice(text, if (ok) Ui2Tone.Success else Ui2Tone.Danger,
            if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, "recycle_message") }
        if (deleting) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (receipts.isNotEmpty()) {
            Ui2Notice("Originale und Zuordnung vor Wiederherstellung prüfen.", Ui2Tone.Success, Icons.Outlined.Info, "recycle_hint")
            val many = selected.size > 1
            Ui2Grid(listOf(true, false)) { restore, modifier ->
                val colors = (if (restore) Ui2Tone.Success else Ui2Tone.Danger).colors
                Button({ if (restore) { restorable.forEach(viewModel::restoreReceipt); chosen = emptyList(); message = null } else confirm = true },
                    modifier.heightIn(min = 52.dp).testTag(if (restore) "recycle_restore" else "recycle_delete"),
                    enabled = !deleting && (if (restore) restorable.isNotEmpty() else selected.isNotEmpty()), shape = Ui2.controlShape,
                    colors = ButtonDefaults.buttonColors(colors.container, colors.content),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                    Icon(if (restore) Icons.Outlined.Restore else Icons.Outlined.DeleteOutline, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (!restore) "Endgültig löschen" else if (many) "Belege wiederherstellen" else "Beleg wiederherstellen",
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    SettingsPage("Papierkorb", "Gelöschte Belege verwalten", onBack, "recycle", left = {
        val tone = Ui2Tone.Success.colors
        Surface(Modifier.fillMaxWidth(), shape = Ui2.shape, color = tone.container, contentColor = tone.content) {
            Row(Modifier.padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(24.dp))
                Column {
                    Text("Gelöschte Belege", style = MaterialTheme.typography.titleSmall)
                    Text("Hier findest du Belege, die du wiederherstellen oder endgültig löschen kannst.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (receipts.isEmpty()) Ui2Card(Modifier.testTag("recycle_empty")) {
            Ui2ListRow("Der Papierkorb ist leer", subtitle = "Gelöschte Belege erscheinen hier.", icon = Icons.Outlined.DeleteOutline, tone = Ui2Tone.Neutral)
        } else Ui2Card(Modifier.testTag("recycle_bin_list")) {
            receipts.forEachIndexed { index, receipt ->
                if (index > 0) Ui2RowDivider()
                RecycleRow(receipt, receipt.id in chosen, !deleting, onRetry = { viewModel.deleteReceipt(receipt.id) }) {
                    chosen = if (it) chosen + receipt.id else chosen - receipt.id
                }
            }
        }
    }, right = {
        actions()
        DuplicateCleanupSection(viewModel)
    })
}

@Composable
private fun RecycleRow(receipt: Receipt, chosen: Boolean, enabled: Boolean, onRetry: () -> Unit, onChange: (Boolean) -> Unit) {
    val pending = receipt.syncStatus == DELETE_PENDING
    Row(Modifier.fillMaxWidth().toggleable(chosen, enabled, role = Role.Checkbox, onValueChange = onChange).testTag("recycle_${receipt.id}")
        .heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Checkbox(chosen, null, Modifier.size(40.dp), enabled)
        val images = LocalDarstellung.current
        if (images.belegvorschauen) ReceiptThumbnailBox(receipt.imageUrl, receipt, Modifier.size(40.dp, 52.dp), compact = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(receipt.aussteller.ifBlank { "Unbekannter Aussteller" }, style = MaterialTheme.typography.titleSmall)
            Text(NumberFormatter.format(receipt.bruttobetrag), style = MaterialTheme.typography.titleSmall)
            CareNote("Beleg vom ${DateFormatUtils.safeFormat(receipt.datum)}")
            receipt.deletedAt?.takeIf { it.isNotBlank() }?.let { CareNote("Gelöscht am ${DateFormatUtils.safeFormat(it.take(10))}") }
            if (pending) Ui2Badge("Löschung ausstehend", Ui2Tone.Warning)
        }
        if (pending) TextButton(onRetry, Modifier.testTag("retry_delete_pending_button_${receipt.id}")) { Text("Erneut") }
    }
}

/** Mehrfach gespeicherte Belege: erst lesend prüfen, dann je Gruppe mit eigener Rückfrage bereinigen. */
@Composable
private fun DuplicateCleanupSection(viewModel: ReceiptViewModel) {
    val state by viewModel.duplicateCleanupState.collectAsStateWithLifecycle()
    Ui2Section("Dubletten") {
        CareNote("Sucht Belege, die mehrfach zur selben Datei gespeichert sind. Die Prüfung ändert nichts.")
        Ui2SecondaryButton("Dubletten prüfen", viewModel::analyzeReceiptDuplicates, Modifier.fillMaxWidth().testTag("analyze_receipt_duplicates_button"),
            enabled = state != DuplicateCleanupUiState.Loading)
        when (val current = state) {
            DuplicateCleanupUiState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is DuplicateCleanupUiState.PendingOperations -> {
                Ui2Notice("Abgebrochene Bereinigung gefunden", Ui2Tone.Warning, Icons.Outlined.WarningAmber, "duplicates_pending")
                current.operationIds.sorted().forEach { id ->
                    Ui2PrimaryButton("Bereinigung fortsetzen", { viewModel.resumeDuplicateCleanupOperation(id) }, Modifier.fillMaxWidth())
                }
            }
            is DuplicateCleanupUiState.Ready -> if (current.groups.isEmpty())
                Ui2Notice("Keine Dublettengruppen gefunden.", Ui2Tone.Success, Icons.Outlined.CheckCircle, "duplicates_none")
            else current.groups.forEach { group ->
                Ui2RowDivider()
                Text("Bleibt: ${group.canonical.displayId}", style = MaterialTheme.typography.titleSmall)
                CareNote(if (group.duplicatesToRemove.size == 1) "1 lokale Dublette" else "${group.duplicatesToRemove.size} lokale Dubletten")
                CareNote("Hauptdatei: ${group.mainDriveFileId} · wird beim Zusammenführen nicht gelöscht")
                Ui2SecondaryButton("Dubletten sicher zusammenführen", { viewModel.requestDuplicateMerge(group) },
                    Modifier.fillMaxWidth().testTag("safe_merge_duplicate_group_button"))
                TextButton({ viewModel.requestWholeDuplicateGroupDeletion(group) }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Gesamte Gruppe löschen") }
            }
            is DuplicateCleanupUiState.Completed -> Ui2Notice("Dublettenbereinigung abgeschlossen.", Ui2Tone.Success, Icons.Outlined.CheckCircle, "duplicates_done")
            is DuplicateCleanupUiState.Failed -> Ui2Notice(current.message, Ui2Tone.Danger, Icons.Outlined.ErrorOutline, "duplicates_failed")
            else -> Unit
        }
    }
}

@Composable
private fun DuplicateCleanupDialogs(viewModel: ReceiptViewModel) {
    val state by viewModel.duplicateCleanupState.collectAsStateWithLifecycle()
    when (val current = state) {
        is DuplicateCleanupUiState.MergeConfirmation -> AlertDialog(
            onDismissRequest = viewModel::dismissDuplicateCleanupState,
            title = { Text("Dubletten sicher zusammenführen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Erhalten bleibt: ${current.preview.canonical.displayId}")
                    Text("Entfernt werden: " + current.preview.duplicatesToRemove.joinToString { it.displayId })
                    Text("Die gemeinsame Hauptdatei wird nicht gelöscht.", color = Ui2Tone.Success.colors.content)
                    if (current.preview.metadataPlan.orphanMetadataFileIds.isNotEmpty()) Text("Verwaiste Metadatendateien nach Bestätigung: " +
                        current.preview.metadataPlan.orphanMetadataFileIds.joinToString())
                }
            },
            confirmButton = { Button(viewModel::confirmDuplicateMerge) { Text("Zusammenführen") } },
            dismissButton = { TextButton(viewModel::dismissDuplicateCleanupState) { Text("Abbrechen") } }
        )
        is DuplicateCleanupUiState.WholeGroupConfirmation -> AlertDialog(
            onDismissRequest = viewModel::dismissDuplicateCleanupState,
            title = { Text("Gesamte Dublettengruppe löschen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Alle Belegdatensätze und Metadaten werden gelöscht. Die gemeinsame Hauptdatei wird exakt einmal und zuletzt gelöscht.",
                        color = MaterialTheme.colorScheme.error)
                    ConfirmCheck("Ich habe die vollständige Gruppe geprüft.", current.firstConfirmation) {
                        viewModel.setWholeDuplicateGroupConfirmations(it, current.secondConfirmation)
                    }
                    ConfirmCheck("Ich bestätige die unwiderrufliche Löschung.", current.secondConfirmation) {
                        viewModel.setWholeDuplicateGroupConfirmations(current.firstConfirmation, it)
                    }
                }
            },
            confirmButton = {
                Button(viewModel::confirmWholeDuplicateGroupDeletion, enabled = current.firstConfirmation && current.secondConfirmation,
                    colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text("Gruppe endgültig löschen") }
            },
            dismissButton = { TextButton(viewModel::dismissDuplicateCleanupState) { Text("Abbrechen") } }
        )
        else -> Unit
    }
}

@Composable
private fun ConfirmCheck(text: String, checked: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.clickable(role = Role.Checkbox) { onChange(!checked) }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Checkbox(checked, onChange)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
