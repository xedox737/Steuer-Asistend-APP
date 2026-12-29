package com.example.ui

import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.app.belege.BelegAngabe
import com.example.app.belege.BelegBankbuchung
import com.example.app.belege.BelegVorschlag
import com.example.data.LocalOriginalPath
import com.example.data.ReceiptItem
import com.example.data.ReceiptItemConverter
import com.example.data.ReceiptOriginalChain
import com.example.data.ReceiptOriginalStorage
import com.example.data.RenovationReviewCalculator
import com.example.util.DiagnosticLog
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val GENERAL_UNIT = "Gesamtobjekt / Allgemein"
private const val DEFAULT_CATEGORY = "Renovierungs- / Reparaturkosten & Investitionen"
private val previewBackground = Color(0xFF1E293B)
private val receiptMimeTypes = arrayOf("image/*", "application/pdf", "application/xml", "text/xml")

/**
 * Noch nicht gespeicherte Eingaben der Belegerfassung. Sie überstehen eine Drehung des
 * Geräts samt laufendem Import; beim Verlassen der Seite werden sie verworfen.
 */
internal class ReceiptCaptureDraft : ViewModel() {
    var reviewing by mutableStateOf(false)
    var files by mutableStateOf<List<SelectedFile>>(emptyList())
    var importing by mutableStateOf(false)
        private set
    var importError by mutableStateOf<String?>(null)
    var vendor by mutableStateOf("")
    var date by mutableStateOf("")
    var time by mutableStateOf("")
    var amount by mutableStateOf("")
    var category by mutableStateOf(DEFAULT_CATEGORY)
    var subcategory by mutableStateOf("Baukosten")
    var account by mutableStateOf("4830")
    var purpose by mutableStateOf("")
    var ownWork by mutableStateOf(false)
    var propertyId by mutableStateOf<String?>(null)
    var unitId by mutableStateOf("")
    var unitName by mutableStateOf(GENERAL_UNIT)
    var tenant by mutableStateOf("")
    var paymentMethod by mutableStateOf("Unbekannt")
    var items by mutableStateOf<List<ReceiptItem>>(emptyList())
    /** Angaben, die nach dem Lesen ohne KI noch angesehen werden sollen, mit Grund. */
    var hints by mutableStateOf<Map<BelegAngabe, String>>(emptyMap())
    var readOnDevice by mutableStateOf(false)
        private set
    var fromEInvoice by mutableStateOf(false)
        private set
    var possibleDuplicate by mutableStateOf(false)
        private set
    var bankMatch by mutableStateOf<BelegBankbuchung?>(null)
        private set
    var linkBankMatch by mutableStateOf(false)
    /** Bereits übernommenes Analyseergebnis; ein zweites Übernehmen würde Korrekturen überschreiben. */
    private var appliedScan: ScanUiState.Success? = null
    private var generation = 0

    fun reset() {
        generation++
        reviewing = false; files = emptyList(); importing = false; importError = null
        vendor = ""; date = ""; time = ""; amount = ""
        category = DEFAULT_CATEGORY; subcategory = "Baukosten"; account = "4830"
        purpose = ""; ownWork = false; propertyId = null; unitId = ""; unitName = GENERAL_UNIT
        tenant = ""; paymentMethod = "Unbekannt"; items = emptyList(); appliedScan = null
        clearSuggestion()
    }

    private fun clearSuggestion() { hints = emptyMap(); readOnDevice = false; fromEInvoice = false; possibleDuplicate = false; bankMatch = null; linkBankMatch = false }
    fun checked(field: BelegAngabe) { hints = hints - field }

    /** Übernimmt nur Erkanntes; bereits eingetragene Werte bleiben sonst stehen. */
    private fun apply(suggestion: BelegVorschlag) {
        fun String.or(current: String) = ifBlank { current }
        vendor = suggestion.aussteller.or(vendor)
        date = suggestion.datum.or(date)
        time = suggestion.uhrzeit.or(time)
        suggestion.betragCent?.let { amount = GermanNumberInput.formatForInput(it / 100.0) }
        purpose = suggestion.beschreibung.or(purpose)
        paymentMethod = suggestion.zahlungsart.or(paymentMethod)
        // Die Vorgabe für die Eingabe von Hand wäre hier eine geratene Kategorie.
        val untouched = category == DEFAULT_CATEGORY && subcategory == "Baukosten"
        if (suggestion.hauptkategorie.isNotBlank() || untouched) {
            category = suggestion.hauptkategorie; subcategory = suggestion.unterkategorie; account = suggestion.kontoNr
        }
        if (suggestion.propertyId.isNotBlank() && suggestion.propertyId != propertyId) {
            propertyId = suggestion.propertyId; unitId = ""; unitName = GENERAL_UNIT
        }
        if (suggestion.unitId.isNotBlank()) { unitId = suggestion.unitId; unitName = suggestion.unitName }
        tenant = suggestion.mieter.or(tenant)
        if (suggestion.positionen.isNotEmpty()) items = suggestion.positionen
        readOnDevice = true
        fromEInvoice = suggestion.eRechnung
        possibleDuplicate = suggestion.schonErfasst
        bankMatch = suggestion.bankbuchung
        linkBankMatch = suggestion.bankbuchung?.eindeutig == true
        hints = suggestion.pruefen.filterNot { (field, _) -> field == BelegAngabe.KATEGORIE && suggestion.hauptkategorie.isBlank() && category.isNotBlank() }
        reviewing = true
    }

    fun apply(scan: ScanUiState.Success, units: List<WohneinheitStatus>) {
        if (scan === appliedScan) return
        appliedScan = scan
        scan.suggestion?.let { return apply(it) }
        clearSuggestion()
        val extracted = scan.receipt
        vendor = extracted.aussteller
        date = extracted.datum
        time = extracted.uhrzeit
        amount = GermanNumberInput.formatForInput(extracted.bruttobetrag)
        category = extracted.hauptkategorie
        subcategory = extracted.unterkategorie
        account = extracted.kontoNr
        purpose = extracted.beschreibung
        ownWork = extracted.isEigenleistungSanierung
        paymentMethod = extracted.zahlungsart
        if (extracted.mieter.isNotEmpty()) tenant = extracted.mieter
        if (extracted.wohneinheit.isNotEmpty() && unitId.isBlank()) {
            val proposed = units.singleOrNull {
                it.name.equals(extracted.wohneinheit, true) || it.label.equals(extracted.wohneinheit, true)
            }
            unitName = proposed?.name ?: GENERAL_UNIT
            unitId = proposed?.unitId.orEmpty()
        }
        items = extracted.positionen
        reviewing = true
    }

    /** Sichert die Originale zuerst im App-Speicher; erst danach erscheinen sie in der Auswahl. */
    fun importOriginals(context: Context, uris: List<Uri>) {
        if (importing || uris.isEmpty()) return
        val app = context.applicationContext
        val current = generation
        importing = true
        importError = null
        viewModelScope.launch {
            val failures = mutableListOf<String>()
            val imported = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    try {
                        val original = ReceiptOriginalStorage(app).importOriginal(uri)
                        val localUri = Uri.fromFile(LocalOriginalPath.resolve(app, original.localUri))
                        SelectedFile(uri = localUri, name = original.originalFilename,
                            isPdf = original.mimeType == "application/pdf",
                            bitmaps = loadBitmapsFromUri(app, localUri), original = original)
                    } catch (e: Exception) {
                        failures += e.message ?: "Das ausgewählte Original konnte nicht gesichert werden."
                        null
                    }
                }
            }
            if (current != generation) return@launch
            files = files + imported
            importing = false
            importError = failures.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }
    }
}

/** „Beleg erfassen“ nach Vorlage: erst Beleg holen, dann Buchungsdaten prüfen und speichern. */
@Composable
fun AddReceiptScreen(viewModel: ReceiptViewModel) {
    val draft: ReceiptCaptureDraft = viewModel()
    val scanState by viewModel.scanState.collectAsStateWithLifecycle()
    val pendingBankTransactionId by viewModel.pendingBankTransactionId.collectAsStateWithLifecycle()
    val aiProviderState by viewModel.aiProviderState.collectAsStateWithLifecycle()
    val availableProperties by viewModel.properties.collectAsStateWithLifecycle()
    val selectedPropertyId by viewModel.selectedPropertyId.collectAsStateWithLifecycle()
    val creationPropertyId by viewModel.receiptCreationPropertyId.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val busy = scanState is ScanUiState.Loading || scanState is ScanUiState.Reading
    val fromBank = !pendingBankTransactionId.isNullOrBlank()

    remember(draft) { if (draft.propertyId == null) draft.propertyId = creationPropertyId ?: selectedPropertyId; draft }
    DisposableEffect(draft) {
        onDispose { if (activity?.isChangingConfigurations != true) draft.reset() }
    }

    val activeProperties = availableProperties.filter { it.status != "Archiviert" }
    val property = activeProperties.firstOrNull { it.propertyId == draft.propertyId }
    val units = remember(property) { property?.let(viewModel::getWohneinheitenForProperty).orEmpty() }

    LaunchedEffect(scanState) { (scanState as? ScanUiState.Success)?.let { draft.apply(it, units) } }

    val systemBack = rememberSystemBack()
    fun discard() {
        if (fromBank) viewModel.returnFromBankReceiptCreation()
        else {
            draft.reset()
            viewModel.resetScanState()
            viewModel.setScreen(AppScreen.DASHBOARD)
        }
    }
    // Aus der Bankbuchung führt Zurück immer zur Buchung, sonst erst einen Schritt zurück.
    fun back() {
        if (fromBank) viewModel.returnFromBankReceiptCreation()
        else if (draft.reviewing) draft.reviewing = false
        else systemBack()
    }
    BackHandler(enabled = fromBank || draft.reviewing) { back() }

    val scannerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages
                ?.let { pages -> draft.importOriginals(context, pages.map { it.imageUri }) }
        }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        draft.importOriginals(context, uris)
    }
    val pickFile = { fileLauncher.launch(receiptMimeTypes) }
    val scan = {
        if (activity == null) pickFile() else {
            val options = GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setPageLimit(10)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG, GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()
            GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
                .addOnSuccessListener { scannerLauncher.launch(IntentSenderRequest.Builder(it).build()) }
                .addOnFailureListener {
                    DiagnosticLog.e("MLKitScanner", "ML Kit Scanner launch error")
                    pickFile()
                }
        }
        Unit
    }

    val read = { if (draft.files.isNotEmpty()) viewModel.recognizeReceipt(draft.files) }
    val analyze = {
        val pages = draft.files.flatMap { it.bitmaps }
        if (pages.isNotEmpty()) viewModel.analyzeReceipt(text = "", bitmaps = pages)
    }

    draft.importError?.let { message ->
        AlertDialog(
            onDismissRequest = {}, title = { Text("Original nicht gesichert") },
            text = { Text(message + "\nDer Beleg wird erst nach deiner Entscheidung gespeichert.") },
            confirmButton = { TextButton(onClick = pickFile) { Text("Erneut auswählen") } },
            dismissButton = { TextButton(onClick = { draft.importError = null }) {
                Text("Ohne die fehlenden Dateien fortfahren")
            } }
        )
    }
    if (scanState is ScanUiState.Loading) {
        Dialog({}, DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
            AiAnalysisLoadingContent(Modifier.fillMaxWidth(0.92f).padding(vertical = 12.dp),
                if (aiProviderState.provider == com.example.api.ReceiptAnalysisProvider.LOKAL) "Die lokale KI prüft deinen Beleg. Das kann eine Minute dauern." else "Die KI prüft deinen Beleg …")
        }
    }
    if (scanState is ScanUiState.Reading) {
        Dialog({}, DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Ui2Card(Modifier.testTag("receipt_reading")) {
                Row(Modifier.padding(8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                    Column {
                        Text("Beleg wird gelesen", style = MaterialTheme.typography.titleMedium)
                        Text("Nur auf diesem Gerät, ohne KI", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    (scanState as? ScanUiState.Error)?.let { error ->
        AlertDialog(
            onDismissRequest = viewModel::dismissScanError,
            title = { Text("Vorgang fehlgeschlagen") },
            text = { Text(error.message) },
            confirmButton = { TextButton(onClick = viewModel::dismissScanError) { Text("OK") } },
            dismissButton = if (draft.files.isNotEmpty()) {
                { TextButton(onClick = read) { Text("Beleg neu lesen") } }
            } else null
        )
    }

    Ui2Page(
        "Beleg erfassen",
        when {
            fromBank -> "Beleg zur Bankbuchung anlegen"
            draft.reviewing -> "Buchungsdaten prüfen und ergänzen"
            else -> "Scannen, importieren oder von Hand eingeben"
        },
        ::back, "receipt_capture"
    ) { twoColumns ->
        val steps = @Composable { StepProgress(listOf("Erfassen", "Prüfen", "Speichern"), if (draft.reviewing) 1 else 0) }
        val preview = @Composable { CapturePreview(draft, scan) }
        if (!draft.reviewing) {
            val actions = @Composable {
                CaptureActions(draft, !busy, scan, pickFile, read)
            }
            if (twoColumns) Ui2Columns({ steps(); preview() }, { actions() })
            else { steps(); preview(); actions() }
        } else {
            val assignment = @Composable {
                if (draft.readOnDevice) CaptureResult(draft)
                else if (scanState is ScanUiState.Success && !fromBank) CaptureNote("Extraktion erfolgreich! Bitte überprüfe die Werte vor dem Einbuchen.")
                ReceiptObjectContextPicker(activeProperties, draft.propertyId.orEmpty(), units, draft.unitId,
                    onProperty = { id ->
                        draft.checked(BelegAngabe.OBJEKT)
                        if (id != draft.propertyId) { draft.propertyId = id; draft.unitId = ""; draft.unitName = GENERAL_UNIT }
                    },
                    onUnit = { id -> draft.checked(BelegAngabe.OBJEKT); draft.unitId = id; draft.unitName = units.firstOrNull { it.unitId == id }?.name ?: GENERAL_UNIT })
                CaptureHint(draft, BelegAngabe.OBJEKT)
            }
            val form = @Composable {
                CaptureForm(viewModel, draft, saveEnabled = property != null &&
                    (draft.unitId.isBlank() || units.any { it.unitId == draft.unitId }) &&
                    !draft.importing && draft.importError == null && !busy, onDiscard = ::discard)
            }
            val files = @Composable {
                if (draft.files.isNotEmpty()) preview()
                Ui2Grid(listOf(true, false)) { camera, modifier ->
                    if (camera) Ui2SecondaryButton("Beleg scannen", scan, modifier.testTag("scan_camera_button"), !draft.importing, Icons.Outlined.CameraAlt)
                    else Ui2SecondaryButton("Datei importieren", pickFile, modifier.testTag("scan_upload_button"), !draft.importing, Icons.Outlined.Image)
                }
                if (draft.files.isNotEmpty()) {
                    Ui2SecondaryButton(if (draft.readOnDevice) "Beleg neu lesen" else "Beleg lesen", read, Modifier.fillMaxWidth().testTag("read_receipt_button"),
                        !draft.importing && !busy, Icons.Outlined.DocumentScanner)
                    if (KiAnschluss.vorhanden && aiProviderState.ready) Ui2SecondaryButton("Mit KI prüfen", analyze, Modifier.fillMaxWidth().testTag("trigger_gemini_analysis_button"),
                        !draft.importing && !busy, Icons.Default.AutoAwesome)
                }
            }
            if (twoColumns) Ui2Columns({ steps(); assignment(); files() }, { form() })
            else { steps(); assignment(); files(); form() }
        }
    }
}

@Composable
private fun CaptureNote(text: String) {
    val colors = Ui2Tone.Success.colors
    Surface(Modifier.fillMaxWidth(), Ui2.controlShape, colors.container.copy(alpha = 0.55f), MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, null, Modifier.size(20.dp), colors.content)
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Ergebnis des Lesens ohne KI: was noch anzusehen ist, ein möglicher Doppelbeleg und die passende Bankbuchung. */
@Composable
private fun CaptureResult(draft: ReceiptCaptureDraft) {
    val open = draft.hints.size
    val was = if (draft.fromEInvoice) "E-Rechnung" else "Beleg"
    Ui2Notice(when (open) {
        0 -> "$was gelesen. Bitte kurz mit dem Original vergleichen."
        1 -> "$was gelesen. Eine Angabe bitte prüfen."
        else -> "$was gelesen. $open Angaben bitte prüfen."
    }, if (open == 0) Ui2Tone.Success else Ui2Tone.Warning, if (open == 0) Icons.Default.Check else Icons.Outlined.Info, "receipt_read_result")
    if (draft.possibleDuplicate) Ui2Notice("Ein Beleg mit gleichem Aussteller, Datum und Betrag ist schon vorhanden.", Ui2Tone.Warning,
        Icons.Outlined.Info, "receipt_read_duplicate")
    draft.bankMatch?.let { match ->
        Ui2Card {
            Ui2ListRow("Mit Bankbuchung verbinden", Modifier.testTag("receipt_bank_match")
                .toggleable(draft.linkBankMatch, role = Role.Checkbox, onValueChange = { draft.linkBankMatch = it }),
                "${match.beschreibung} · " + if (match.eindeutig) "Betrag und IBAN oder Rechnungsnummer stimmen" else "Betrag und Name stimmen",
                Icons.Outlined.AccountBalance, Ui2Tone.Info, trailing = { Checkbox(draft.linkBankMatch, null) })
        }
    }
}

/** Hinweis direkt unter der Angabe; verschwindet, sobald der Nutzer sie ändert. */
@Composable
private fun CaptureHint(draft: ReceiptCaptureDraft, field: BelegAngabe) {
    val text = draft.hints[field] ?: return
    val color = Ui2Tone.Warning.colors.content
    Row(Modifier.fillMaxWidth().testTag("receipt_hint_${field.name}"), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(Icons.Outlined.WarningAmber, null, Modifier.size(18.dp), color)
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

/** Dunkle Fläche der Vorlage: ohne Datei der Einstieg zum Scannen, danach Vorschau der ersten Seite. */
@Composable
private fun CapturePreview(draft: ReceiptCaptureDraft, onScan: () -> Unit) {
    var openedUri by remember { mutableStateOf<Uri?>(null) }
    val opened = draft.files.firstOrNull { it.uri == openedUri }
    val first = draft.files.firstOrNull()
    Box(
        Modifier.fillMaxWidth().height(if (first == null) 320.dp else 280.dp).clip(Ui2.controlShape).background(previewBackground)
            .clickable(enabled = !draft.importing) { if (first == null) onScan() else openedUri = first.uri }
            .testTag("scan_preview"),
        contentAlignment = Alignment.Center
    ) {
        val page = first?.bitmaps?.firstOrNull()
        when {
            draft.importing -> CircularProgressIndicator(color = Color.White)
            page != null -> Image(page.asImageBitmap(), "Vorschau: ${first.name}", Modifier.fillMaxSize().padding(12.dp),
                contentScale = ContentScale.Fit)
            else -> Column(Modifier.padding(24.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Icon(if (first == null) Icons.Outlined.CameraAlt else Icons.Default.Description, null, Modifier.size(40.dp), Color.White)
                Text(first?.name ?: "Noch kein Beleg ausgewählt", color = Color.White, style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center)
                if (first == null) Text("Leg den Beleg glatt hin, vermeide Schatten und fotografiere flach von oben.",
                    color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        }
    }
    if (draft.files.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            draft.files.forEach { file ->
                InputChip(false, { openedUri = file.uri }, {
                    Text("${file.name} · ${if (file.isPdf) "PDF" else "${file.bitmaps.size} Seite(n)"}",
                        Modifier.widthIn(max = 220.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }, trailingIcon = {
                    IconButton({ draft.files = draft.files.filter { it.uri != file.uri } }, Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, "${file.name} entfernen", Modifier.size(18.dp))
                    }
                })
            }
        }
    }
    opened?.let { file -> CapturedFileDialog(file, { openedUri = null }) { cropped ->
        // Der Zuschnitt dient nur der Analyse, das gesicherte Original bleibt unverändert.
        draft.files = draft.files.map { if (it.uri == file.uri) it.copy(bitmaps = listOf(cropped)) else it }
        openedUri = null
    } }
}

@Composable
private fun CapturedFileDialog(file: SelectedFile, onClose: () -> Unit, onCropped: (android.graphics.Bitmap) -> Unit) {
    var cropping by remember(file.uri) { mutableStateOf(false) }
    val page = file.bitmaps.firstOrNull()
    if (cropping && page != null) {
        DocumentCropDialog(initialBitmap = page, onDismiss = { cropping = false }, onCropped = onCropped)
        return
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                page?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 360.dp), contentScale = ContentScale.Fit) }
                Text(if (file.isPdf) "PDF-Dokument bereit zum Lesen" else "${file.bitmaps.size} Seite(n) bereit zum Lesen")
            }
        },
        confirmButton = { TextButton(onClose) { Text("Schließen") } },
        dismissButton = if (!file.isPdf && page != null) {
            { TextButton({ cropping = true }) { Text("Zuschneiden & Optimieren") } }
        } else null
    )
}

@Composable
private fun CaptureActions(draft: ReceiptCaptureDraft, ready: Boolean, onScan: () -> Unit, onImport: () -> Unit, onRead: () -> Unit) {
    val hasFiles = draft.files.isNotEmpty()
    if (hasFiles) {
        Ui2PrimaryButton("Beleg lesen", onRead,
            Modifier.fillMaxWidth().testTag("read_receipt_button"), ready && !draft.importing, Icons.Outlined.DocumentScanner)
        Ui2SecondaryButton("Weitere Seite scannen", onScan, Modifier.fillMaxWidth().testTag("scan_camera_button"),
            !draft.importing, Icons.Outlined.CameraAlt)
    } else Ui2PrimaryButton("Beleg scannen", onScan, Modifier.fillMaxWidth().testTag("scan_camera_button"),
        !draft.importing, Icons.Outlined.CameraAlt)
    Ui2Grid(listOf(true, false)) { import, modifier ->
        if (import) Ui2SecondaryButton("Datei importieren", onImport, modifier.testTag("scan_upload_button"), !draft.importing, Icons.Outlined.Image)
        else Ui2SecondaryButton(if (hasFiles) "Selbst eintragen" else "Manuell erfassen", { draft.reviewing = true },
            modifier.testTag("scan_manual_button"), !draft.importing, Icons.Outlined.Edit)
    }
    CaptureNote("Das Original bleibt erhalten. Der Beleg wird sicher in ImmoPilot gespeichert.")
}

@Composable
private fun CaptureForm(viewModel: ReceiptViewModel, draft: ReceiptCaptureDraft, saveEnabled: Boolean, onDiscard: () -> Unit) {
    val dateFields = rememberDateFieldValidation()
    val renovationSummaries by viewModel.renovationSummaries.collectAsStateWithLifecycle()
    var amountError by remember { mutableStateOf(false) }
    var dateError by remember { mutableStateOf(false) }
    var itemsError by remember { mutableStateOf<String?>(null) }

    Ui2Section("Buchungsdaten für Beleg") {
        CaptureField("Aussteller / Zahlungspartner", draft.vendor, "edit_aussteller") { draft.vendor = it; draft.checked(BelegAngabe.AUSSTELLER) }
        CaptureHint(draft, BelegAngabe.AUSSTELLER)
        AppDateField(value = draft.date, onValueChange = { draft.date = it; dateError = false; draft.checked(BelegAngabe.DATUM) }, isError = dateError,
            supportingText = { if (dateError) Text("Bitte ein gültiges Datum eingeben.") }, label = "Datum",
            modifier = Modifier.fillMaxWidth().testTag("edit_datum"), required = true,
            onValidityChange = { dateFields.update("editDatum", it) })
        CaptureHint(draft, BelegAngabe.DATUM)
        CaptureField("Uhrzeit (HH:MM)", draft.time, "edit_uhrzeit") { draft.time = it }
        OutlinedTextField(
            value = draft.amount, onValueChange = { draft.amount = it; amountError = false; draft.checked(BelegAngabe.BETRAG) },
            isError = amountError, supportingText = { if (amountError) Text("Bitte einen gültigen Betrag eingeben.") },
            label = { Text("Bruttobetrag (€)") }, modifier = Modifier.fillMaxWidth().testTag("edit_betrag"),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), shape = Ui2.controlShape
        )
        CaptureHint(draft, BelegAngabe.BETRAG)
        CaptureField("Beschreibung (Zweck)", draft.purpose, "edit_beschreibung") { draft.purpose = it }
    }
    Ui2Section("Kategorie und Zahlung") {
        CaptureDropdown("Hauptkategorie", draft.category, ReceiptCategories.mainCategories, "edit_hauptkategorie") {
            draft.checked(BelegAngabe.KATEGORIE)
            draft.category = it
            draft.subcategory = ReceiptCategories.subCategoriesMap[it]?.firstOrNull().orEmpty()
            draft.account = ReceiptCategories.getSuggestedKonto(it, draft.subcategory)
        }
        CaptureDropdown("Unterkategorie", draft.subcategory, ReceiptCategories.subCategoriesMap[draft.category].orEmpty(), "edit_unterkategorie") {
            draft.checked(BelegAngabe.KATEGORIE)
            draft.subcategory = it
            draft.account = ReceiptCategories.getSuggestedKonto(draft.category, it)
        }
        CaptureHint(draft, BelegAngabe.KATEGORIE)
        CaptureField("DATEV Konto-Nr (Instandhaltung, Zinsen, etc.)", draft.account, "edit_konto") { draft.account = it }
        CaptureField("Mieter / Zahler (optional)", draft.tenant, "edit_receipt_mieter") { draft.tenant = it }
        OutlinedTextField(
            value = draft.paymentMethod, onValueChange = { draft.paymentMethod = it }, label = { Text("Zahlungsart") },
            supportingText = { Text("Bar, Girocard/EC, Kreditkarte, Überweisung, Lastschrift, PayPal oder Unbekannt") },
            modifier = Modifier.fillMaxWidth().testTag("scan_payment_method"), shape = Ui2.controlShape
        )
    }
    Ui2Section("Sanierungs- & 15%-Prüfung") {
        val summary = renovationSummaries[draft.propertyId]
        Text(if (summary?.basis?.monitorStartDate?.isNotBlank() == true)
            "Prüfzeitraum: ${receiptDisplayDate(summary.basis.monitorStartDate)} – ${receiptDisplayDate(summary.basis.monitorEndDate)}"
            else "Prüfzeitraum fehlt. Bitte Anschaffungsdaten im gewählten Objekt ergänzen.")
        summary?.let { Text("Quelle: ${it.startSource}", style = MaterialTheme.typography.bodySmall) }
        Text("Maßnahme und 15%-Vormerkung kannst du nach dem Speichern im Beleg zuordnen.", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(draft.ownWork, { draft.ownWork = it }, Modifier.testTag("edit_eigenleistung_checkbox"))
            Column(Modifier.weight(1f)) {
                Text("Eigenleistung (optional)", fontWeight = FontWeight.Bold)
                Text("Arbeitsleistung ohne Handwerkerrechnung; keine automatische Aufnahme in die 15%-Prüfung.", style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(RenovationReviewCalculator.NO_TAX_DECISION, style = MaterialTheme.typography.bodySmall)
    }
    itemsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    ReceiptPositionenEditor(positionen = draft.items, onPositionenChanged = { draft.items = it })

    if (amountError || dateError) Text("Bitte Datum und Betrag oben prüfen.", Modifier.testTag("scan_form_error"), color = MaterialTheme.colorScheme.error)
    Ui2PrimaryButton("Einbuchen", {
        val amount = ReceiptInputValidation.amount(draft.amount)
        amountError = amount == null
        dateError = !dateFields.isValid || ReceiptInputValidation.date(draft.date) == null
        val positions = ReceiptItemConverter.serialize(draft.items).getOrNull()
        itemsError = if (positions == null) ReceiptItemConverter.WRITE_ERROR else null
        if (amount != null && !dateError && positions != null) viewModel.saveReceipt(
            aussteller = draft.vendor, datum = draft.date, uhrzeit = draft.time, bruttobetrag = amount,
            hauptkategorie = draft.category, unterkategorie = draft.subcategory, kontoNr = draft.account,
            beschreibung = draft.purpose, isEigenleistung = draft.ownWork,
            imageUrl = ReceiptOriginalChain.encodePaths(draft.files.mapNotNull { it.original?.localUri }),
            originals = draft.files.mapNotNull { it.original },
            wohneinheit = draft.unitName, mieter = draft.tenant, zahlungsart = draft.paymentMethod,
            positionenJson = positions, propertyId = draft.propertyId, selectedUnitId = draft.unitId,
            linkBankTransactionId = draft.bankMatch?.transactionId?.takeIf { draft.linkBankMatch }
        )
    }, Modifier.fillMaxWidth().testTag("save_extracted_receipt_button"), saveEnabled, Icons.Default.Check)
    Ui2SecondaryButton("Verwerfen", onDiscard, Modifier.fillMaxWidth().testTag("scan_discard_button"))
}

@Composable
private fun CaptureField(label: String, value: String, tag: String, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth().testTag(tag), label = { Text(label) }, shape = Ui2.controlShape)

@Composable
private fun CaptureDropdown(label: String, value: String, options: List<String>, tag: String, onSelect: (String) -> Unit) =
    Ui2Dropdown(label, value, options, { it }, tag, Ui2MenuIcons.category, onSelect = onSelect)
