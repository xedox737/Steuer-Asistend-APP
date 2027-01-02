package com.example.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.DocumentFieldDecision
import com.example.data.ManagedDocument
import com.example.data.ManagedDocumentType
import com.example.util.DateFormatUtils
import com.example.util.DiagnosticLog
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.launch

/** Übersicht, Hinzufügen und Papierkorb. Auf dem Tablet steht rechts das gewählte Dokument, auf dem Handy öffnet ein Tipp es als Seite. */
@Composable
internal fun DocumentManagementScreen(
    viewModel: ReceiptViewModel,
    propertyScoped: Boolean = false,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val documents by viewModel.managedDocuments.collectAsStateWithLifecycle()
    val operationStatus by viewModel.documentOperationStatus.collectAsStateWithLifecycle()
    val duplicate by viewModel.pendingDocumentDuplicate.collectAsStateWithLifecycle()
    val reviewState by viewModel.documentAiReviewState.collectAsStateWithLifecycle()
    val migrationPreview by viewModel.documentMigrationPreview.collectAsStateWithLifecycle()
    val units by viewModel.wohneinheitenStatus.collectAsStateWithLifecycle()
    val property by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    // Nur Ansichtsfilter: Die in der App gewählte Immobilie bleibt unverändert.
    var filterPropertyId by rememberSaveable { mutableStateOf("") }
    var importPropertyId by rememberSaveable { mutableStateOf("") }
    val importProperty = properties.firstOrNull { it.propertyId == importPropertyId }
    val importUnits = importProperty?.let(viewModel::getWohneinheitenForProperty).orEmpty()
    var importUnitId by rememberSaveable { mutableStateOf("") }
    var assignmentRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDocumentId by rememberSaveable { mutableStateOf<String?>(null) }
    // Nur neben der Übersicht gebraucht; als eigene Seite verwaltet das Dokument beides selbst.
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var receiptId by rememberSaveable { mutableStateOf<Int?>(null) }
    var trashOpen by rememberSaveable { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            viewModel.importManagedDocument(it, importUnitId.ifBlank { null }, importPropertyId)
        }
    }
    val mlKitScannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val files = scannedFiles(scanResult?.pdf?.uri, scanResult?.pages?.map { it.imageUri }.orEmpty(), java.time.LocalDateTime.now())
            if (files.isEmpty()) viewModel.setDocumentOperationStatus("Der Scan wurde ohne Dokument abgeschlossen.")
            files.forEach { (uri, name) -> viewModel.importManagedDocument(uri, importUnitId.ifBlank { null }, importPropertyId, name) }
        }
    }
    val startDocumentScanner: () -> Unit = {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(10)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG, GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        if (activity != null) {
            GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
                .addOnSuccessListener { intentSender -> mlKitScannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build()) }
                .addOnFailureListener { error ->
                    DiagnosticLog.e("DocumentScanner", "ML Kit scanner could not start")
                    viewModel.setDocumentOperationStatus("Scanner konnte nicht gestartet werden. Bitte Datei importieren.")
                }
        } else {
            viewModel.setDocumentOperationStatus("Scanner ist in dieser Ansicht nicht verfügbar.")
        }
        Unit
    }

    val propertyFilter = if (propertyScoped) property?.propertyId.orEmpty() else filterPropertyId
    val scopedProperty = if (propertyScoped) property else properties.firstOrNull { it.propertyId == propertyFilter }
    val scopeName = scopedProperty?.let { it.name.ifBlank { it.adresse } } ?: if (propertyScoped) "Immobilie" else "Alle Immobilien"
    val propertyDocuments = remember(documents, propertyFilter) { documents.filter { propertyFilter.isBlank() || it.propertyId == propertyFilter } }
    val unitsByProperty = remember(properties, property, units) {
        (properties + listOfNotNull(property)).distinctBy { it.propertyId }.associate { it.propertyId to viewModel.getWohneinheitenForProperty(it) }
    }
    val entries = remember(propertyDocuments, properties, property, unitsByProperty) { propertyDocuments.map { document ->
        val owner = DocumentReviewPresentation.propertyFor(document, properties, property)
        val unit = unitsByProperty[document.propertyId].orEmpty()
            .firstOrNull { !document.unitId.isNullOrBlank() && PropertyUnitScopedData.stableUnitId(document.propertyId, it) == document.unitId }
        com.example.app.dokumente.Dokumenteintrag(document, documentDisplayTitle(document, owner), owner?.let { it.name.ifBlank { it.adresse } }.orEmpty(),
            unit?.let { it.label.ifBlank { it.name } }.orEmpty(), unit?.mieter.orEmpty())
    } }

    val requested by viewModel.documentToOpen.collectAsStateWithLifecycle()
    LaunchedEffect(requested, documents) {
        // Gleich nach dem Start ist die Liste noch leer.
        if (requested != null && documents.any { it.documentId == requested }) { selectedDocumentId = requested; trashOpen = false; viewModel.documentToOpen.value = null }
    }
    val systemBack = rememberSystemBack()
    val listState = rememberLazyListState()
    val window = LocalConfiguration.current
    val rail = usesNavigationRail(window.screenWidthDp, window.screenHeightDp)
    val margin = if (rail) Ui2.screenPaddingTablet else Ui2.screenPadding
    if (trashOpen) { DocumentTrashScreen(viewModel) { trashOpen = false }; return }
    receiptId?.let { id -> BelegeModul.Details(viewModel, id) { receiptId = null }; return }
    editId?.let { id -> DocumentEditRoute(viewModel, id) { editId = null }; return }
    val actions = DocumentOverviewActions(
        onBack = onBack ?: systemBack, onQuery = { query = it }, onProperty = { filterPropertyId = it },
        onScan = { importPropertyId = propertyFilter.ifBlank { property?.propertyId.orEmpty() }; importUnitId = ""; assignmentRequest = "scan" },
        onImport = { importPropertyId = propertyFilter.ifBlank { property?.propertyId.orEmpty() }; importUnitId = ""; assignmentRequest = "import" },
        onFolder = { folder = it }, onDocument = { viewModel.setDocumentOperationStatus(""); selectedDocumentId = it }, onTrash = { trashOpen = true })
    val selected = selectedDocumentId?.takeIf { id -> documents.any { it.documentId == id } }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val split = rail && usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale) && entries.isNotEmpty()
        if (selected != null && !split) { DocumentDetailRoute(viewModel, selected) { selectedDocumentId = null }; return@BoxWithConstraints }
        BackHandler(folder != null) { folder = null }
        val visible = if (folder != null) documentFolderEntries(entries, folder!!) else com.example.app.dokumente.Dokumentliste.suche(entries, query)
        val shown = if (!split) null else selected
            ?: (documentFolderEntries(visible, DOCUMENTS_TO_CHECK).firstOrNull() ?: visible.maxByOrNull { it.dokument.documentDate } ?: entries.firstOrNull())?.dokument?.documentId
        val status = operationStatus?.takeIf { shown == null || it != reviewState.messages[shown] }
        val overview: @Composable (Modifier) -> Unit = { modifier ->
            DocumentOverview(entries, if (propertyScoped) emptyList() else properties, filterPropertyId, scopeName, query, folder, shown, status, margin, listState, modifier, actions)
        }
        if (shown != null) Row(Modifier.fillMaxSize()) {
            overview(Modifier.width((this@BoxWithConstraints.maxWidth * .4f).coerceIn(340.dp, 460.dp)).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                key(shown) { DocumentDetailPane(viewModel, shown, null, { editId = shown }, { receiptId = it }) }
            }
        } else overview(Modifier.fillMaxSize())
        propertyDocuments.firstOrNull { document ->
            reviewState.pending[document.documentId]?.matches(document) == true && document.documentId !in reviewState.dismissed
        }?.let { document ->
            val reviewProperty = DocumentReviewPresentation.propertyFor(document, properties, property)
            DocumentAiReviewDialog(document, reviewState.pending.getValue(document.documentId), unitsByProperty[document.propertyId].orEmpty(), reviewProperty, viewModel, reviewState)
        }
    }

    assignmentRequest?.let { request ->
        AlertDialog(
            onDismissRequest = { assignmentRequest = null },
            shape = Ui2.shape,
            title = { Text("Dokument zuordnen") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Ui2Dropdown("Immobilie", importProperty, properties.filter { !propertyScoped || it.propertyId == property?.propertyId }, { it.name.ifBlank { it.adresse } },
                        "document_import_property", Ui2MenuIcons.property) { importPropertyId = it.propertyId; importUnitId = "" }
                    Text("Wähle, ob das Dokument zum Gesamtobjekt oder zu einer Wohnung gehört.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val importChoices = listOf("" to "Gesamtobjekt") + importUnits.map { PropertyUnitScopedData.stableUnitId(importPropertyId, it) to it.label.ifBlank { it.name } }
                    Ui2Dropdown("Zuordnung", importChoices.firstOrNull { it.first == importUnitId }, importChoices, { it.second },
                        "document_import_unit", Ui2MenuIcons.unit) { importUnitId = it.first }
                }
            },
            confirmButton = {
                Button(onClick = {
                    assignmentRequest = null
                    if (request == "import") {
                        launcher.launch(arrayOf("*/*"))
                    } else {
                        startDocumentScanner()
                    }
                }, enabled = importProperty != null, shape = Ui2.controlShape) { Text(if (request == "import") "Datei auswählen" else "Scanner starten") }
            },
            dismissButton = { TextButton(onClick = { assignmentRequest = null }) { Text("Abbrechen") } }
        )
    }
    duplicate?.let { pair ->
        AlertDialog(
            onDismissRequest = { viewModel.resolvePossibleDocumentDuplicate(false) },
            shape = Ui2.shape,
            title = { Text("Mögliche Dublette gefunden") },
            text = { Text("${pair.first.originalFilename} ähnelt dem vorhandenen Dokument ${pair.second.title}. Das Original wird nicht automatisch dupliziert.") },
            confirmButton = { TextButton(onClick = { viewModel.resolvePossibleDocumentDuplicate(true) }) { Text("Vorhandenes verwenden") } },
            dismissButton = { Row { TextButton(onClick = { viewModel.resolvePossibleDocumentDuplicate(false, true) }) { Text("Separat übernehmen") }; TextButton(onClick = { viewModel.resolvePossibleDocumentDuplicate(false) }) { Text("Abbrechen") } } }
        )
    }
    migrationPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = viewModel::dismissDocumentMigrationPreview,
            shape = Ui2.shape,
            title = { Text("Dokumentenablage aktualisieren") },
            text = { Text("Insgesamt geprüft: ${preview.found}\nKorrekt abgelegt: ${preview.alreadyNew}\nLegacy-Struktur: ${preview.inventoryItems.count { it.status == com.example.data.DriveDocumentInventoryStatus.LEGACY_LAYOUT }}\nWerden verschoben: ${preview.willMove}\nWerden umbenannt: ${preview.willRename}\nMögliche Dubletten: ${preview.possibleDuplicates}\nVerwaiste App-Dateien: ${preview.orphanedAppFiles}\nFehlende lokale Referenzen: ${preview.missingLocalReferences}\nIndex-Konflikte: ${preview.indexConflicts}\nManuell prüfen: ${preview.manualReview}\n\nEs werden keine Originale gelöscht oder kopiert. Unklare Dateien bleiben unverändert. Drive-Datei-ID und Inhalt werden nach jeder bestätigten Änderung geprüft.") },
            confirmButton = { Button(onClick = viewModel::confirmDocumentStorageMigration, modifier = Modifier.testTag("confirm_document_migration"), shape = Ui2.controlShape) { Text("Migration bestätigen") } },
            dismissButton = { TextButton(onClick = viewModel::dismissDocumentMigrationPreview) { Text("Abbrechen") } }
        )
    }
}

/** Ein Scan ist ein Dokument, auch mit mehreren Seiten. Nur ohne PDF vom Scanner bleiben die Seiten einzeln, damit nichts verloren geht. */
internal fun scannedFiles(pdf: android.net.Uri?, pages: List<android.net.Uri>, at: java.time.LocalDateTime): List<Pair<android.net.Uri, String>> {
    val name = "Scan vom " + at.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH-mm"))
    return if (pdf != null) listOf(pdf to "$name.pdf") else pages.mapIndexed { index, page -> page to if (pages.size == 1) "$name.jpg" else "$name Seite ${index + 1}.jpg" }
}

@Composable
internal fun DocumentAiReviewDialog(document: ManagedDocument, review: PendingDocumentAiReview, units: List<WohneinheitStatus>, property: com.example.data.PropertyMetadata?, viewModel: ReceiptViewModel, reviewState: DocumentAiReviewState) {
    val dateFields = rememberDateFieldValidation()
    val result = review.result
    val targetUnitId = result.suggestedUnitId.ifBlank { document.unitId.orEmpty() }
    val currentUnit = units.firstOrNull {
        PropertyUnitScopedData.stableUnitId(document.propertyId, it) == targetUnitId
    }
    val currentValues = mapOf(
        "objektadresse" to property?.adresse.orEmpty(), "kaufpreis" to (property?.gesamtKaufpreis?.toString() ?: ""),
        "kaufvertragsdatum" to property?.notariellesKaufdatum.orEmpty(), "nutzen_lasten" to property?.uebergangNutzenLasten.orEmpty(),
        "grundstuecksflaeche" to (property?.grundstuecksgroesse?.toString() ?: ""), "baujahr" to (property?.baujahr?.toString() ?: ""),
        "mieter" to currentUnit?.mieter.orEmpty(), "kaltmiete" to (currentUnit?.kaltmiete?.toString() ?: ""),
        "wohnflaeche" to (currentUnit?.wohnflaeche?.toString() ?: ""), "vertragsbeginn" to currentUnit?.mietvertragsstart.orEmpty()
    )
    var proposals by remember(document.documentId, review.revision, property, currentUnit) { mutableStateOf(result.reviewFields(currentValues)) }
    var selectedType by remember(document.documentId, review.revision) { mutableStateOf(runCatching { ManagedDocumentType.valueOf(result.documentType) }.getOrDefault(ManagedDocumentType.SONSTIGES)) }
    var selectedDate by remember(document.documentId, review.revision) { mutableStateOf(result.documentDate.ifBlank { document.documentDate }) }
    var selectedUnitId by remember(document.documentId, review.revision) { mutableStateOf(result.suggestedUnitId.ifBlank { document.unitId.orEmpty() }) }
    val validUnitIds = units.map { PropertyUnitScopedData.stableUnitId(document.propertyId, it) }
    val selectedUnit = units.firstOrNull { PropertyUnitScopedData.stableUnitId(document.propertyId, it) == selectedUnitId }
    AlertDialog(
        onDismissRequest = { viewModel.dismissDocumentAiReview(document.documentId) },
        shape = Ui2.shape,
        title = { Text("Erkannte Daten prüfen") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                reviewState.messages[document.documentId]?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.fillMaxWidth().testTag("document_review_message")) }
                Text("KI-Vorschlag ${(result.confidence * 100).toInt()} %. Nichts wird ohne Auswahl übernommen.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Ui2Dropdown("Dokumenttyp", selectedType, ManagedDocumentType.entries, com.example.app.dokumente.Dokumentart::name, "document_review_type", Ui2MenuIcons.document) { selectedType = it }
                AppDateField(value = selectedDate, onValueChange = { selectedDate = it }, label = "Dokumentdatum", modifier = Modifier.fillMaxWidth(), required = false, onValidityChange = { dateFields.update("selectedDate", it) })
                val unitChoices = listOf("" to "Keine Wohneinheit") + units.map { PropertyUnitScopedData.stableUnitId(document.propertyId, it) to "${it.name} · ${it.label}" }
                Ui2Dropdown("Wohneinheit", unitChoices.firstOrNull { it.first == selectedUnitId } ?: unitChoices.first(), unitChoices, { it.second },
                    "document_review_unit", Ui2MenuIcons.unit) { selectedUnitId = it.first }
                proposals.forEachIndexed { index, proposal ->
                    Card(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape = Ui2.shape) {
                        Column(Modifier.padding(Ui2.padding), verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                            if (!proposal.confidence.isFinite() || proposal.confidence < 0.8) {
                                Text("Bitte besonders prüfen: unsicherer Vorschlag", color = Ui2Tone.Danger.colors.content, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp)
                            }
                            Text(proposal.label, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp)
                            Text("Erkannt: ${com.example.util.DateFormatUtils.displayText(proposal.detectedValue)} • ${(proposal.confidence * 100).toInt()} %${proposal.sourcePage.takeIf(String::isNotBlank)?.let { " • $it" }.orEmpty()}", fontSize = 12.sp, lineHeight = 16.sp)
                            if (proposal.currentValue.isNotBlank()) Text("Aktuell: ${com.example.util.DateFormatUtils.displayText(proposal.currentValue)}", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (com.example.app.dokumente.DokumentFelder.feld(proposal.key)?.art == com.example.app.dokumente.Feldart.DATUM) {
                                AppDateField(proposal.editedValue ?: proposal.detectedValue,
                                    { value -> proposals = proposals.toMutableList().also { it[index] = proposal.copy(editedValue = value) } },
                                    "Geprüfter Wert", modifier = Modifier.fillMaxWidth(),
                                    onValidityChange = { dateFields.update(proposal.key, proposal.decision != DocumentFieldDecision.UEBERNEHMEN || it) })
                            } else OutlinedTextField(proposal.editedValue ?: proposal.detectedValue, { value -> proposals = proposals.toMutableList().also { it[index] = proposal.copy(editedValue = value) } }, label = { Text("Geprüfter Wert") }, modifier = Modifier.fillMaxWidth(), shape = Ui2.controlShape)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(proposal.decision == DocumentFieldDecision.UEBERNEHMEN, { checked -> proposals = proposals.toMutableList().also { it[index] = proposal.copy(decision = if (checked) DocumentFieldDecision.UEBERNEHMEN else DocumentFieldDecision.AUSSTEHEND) } })
                                Text("Übernehmen", fontSize = 12.sp, lineHeight = 16.sp)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { proposals = proposals.toMutableList().also { it[index] = proposal.copy(decision = DocumentFieldDecision.IGNORIEREN) } }) { Text("Ignorieren") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { if (!dateFields.isValid) return@Button; viewModel.confirmManagedDocumentReview(document.documentId, selectedType, selectedDate, selectedUnitId.takeIf { it in validUnitIds }, proposals, review.revision) }, enabled = document.documentId !in reviewState.analyzing && document.documentId !in reviewState.confirming, modifier = Modifier.testTag("confirm_document_ai_review"), shape = Ui2.controlShape) { Text("Geprüfte Werte übernehmen") } },
        dismissButton = { TextButton(onClick = { viewModel.dismissDocumentAiReview(document.documentId) }) { Text("Abbrechen") } }
    )
}
