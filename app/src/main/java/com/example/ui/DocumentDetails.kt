package com.example.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.dokumente.DokumentDatum
import com.example.app.dokumente.DokumentOffen
import com.example.app.dokumente.DokumentSchritt
import com.example.app.dokumente.DokumentSpeichern
import com.example.app.dokumente.Dokumentart
import com.example.app.dokumente.Dokumentliste
import com.example.data.ManagedDocument
import com.example.data.ManagedDocumentType
import com.example.data.PropertyMetadata
import com.example.util.DateFormatUtils
import java.time.LocalDate
import kotlinx.coroutines.launch

/** Ein Dokument als eigene Seite, mit Bearbeiten und einem daraus vorbereiteten Beleg. */
@Composable
internal fun DocumentDetailRoute(viewModel: ReceiptViewModel, documentId: String, onBack: () -> Unit) {
    var editing by rememberSaveable(documentId) { mutableStateOf(false) }
    var receiptId by rememberSaveable(documentId) { mutableStateOf<Int?>(null) }
    val scroll = rememberSaveable(documentId, saver = ScrollState.Saver) { ScrollState(0) }
    BackHandler(onBack = onBack)
    receiptId?.let { id -> BelegeModul.Details(viewModel, id) { receiptId = null }; return }
    if (editing) { DocumentEditRoute(viewModel, documentId) { editing = false }; return }
    DocumentDetailPane(viewModel, documentId, onBack, { editing = true }, { receiptId = it }, scroll, fallbackStatus = true)
}

/** Ohne [onBack] steht das Dokument neben der Übersicht. Bearbeiten und Belege öffnen dann über die ganze Breite. */
@Composable
internal fun DocumentDetailPane(viewModel: ReceiptViewModel, documentId: String, onBack: (() -> Unit)?, onEdit: () -> Unit, onReceipt: (Int) -> Unit,
    scroll: ScrollState = rememberScrollState(), fallbackStatus: Boolean = false) {
    val documents by viewModel.managedDocuments.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val current by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val unitStatus by viewModel.wohneinheitenStatus.collectAsStateWithLifecycle()
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val reviewState by viewModel.documentAiReviewState.collectAsStateWithLifecycle()
    val operationStatus by viewModel.documentOperationStatus.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val document = documents.firstOrNull { it.documentId == documentId }
    if (document == null) {
        // Gleich nach dem Start ist die Liste noch leer.
        LaunchedEffect(documents) { if (documents.isNotEmpty()) onBack?.invoke() }
        return
    }
    LaunchedEffect(documentId) { viewModel.ensureManagedDocumentReady(documentId) }
    DisposableEffect(documentId) {
        viewModel.shownDocumentId.value = documentId
        onDispose { if (viewModel.shownDocumentId.value == documentId) viewModel.shownDocumentId.value = null }
    }
    val property = DocumentReviewPresentation.propertyFor(document, properties, current)
    val units = remember(property, unitStatus) { property?.let(viewModel::getWohneinheitenForProperty).orEmpty() }
    val review = reviewState.pending[documentId]?.takeIf { it.matches(document) }
    val receipt = document.receiptInternalId?.takeIf(String::isNotBlank)?.let { id -> receipts.firstOrNull { it.internalId == id } }
    var trash by rememberSaveable(documentId) { mutableStateOf(false) }

    DocumentDetailLayout(document, property, units, onBack, DocumentDetailActions(
        onEdit = onEdit, onTrash = { trash = true },
        onDate = { viewModel.setDocumentDate(documentId, it) }, onConfirm = { viewModel.confirmDocument(documentId) },
        onAnalyze = { viewModel.analyzeManagedDocument(documentId) }, onReview = { viewModel.showDocumentAiReview(documentId) },
        onDownload = { viewModel.downloadManagedDocument(documentId) },
        onOcr = { viewModel.runDocumentOcr(documentId) }, onOpen = { openManagedDocument(context, document) }, onShare = { shareManagedDocument(context, document) },
        onReceipt = receipt?.let { { onReceipt(it.id) } },
        onPrepareBooking = { scope.launch { viewModel.prepareManagedDocumentBooking(documentId)?.let(onReceipt) } }),
        hasReview = review != null, scroll = scroll, message = (reviewState.messages[documentId] ?: operationStatus?.takeIf { fallbackStatus })?.takeIf(String::isNotBlank))

    if (onBack != null && review != null && documentId !in reviewState.dismissed)
        DocumentAiReviewDialog(document, review, units, property, viewModel, reviewState)
    if (trash) AlertDialog(onDismissRequest = { trash = false }, shape = Ui2.shape,
        icon = { Icon(Icons.Outlined.DeleteOutline, null) }, title = { Text("In den Papierkorb?") },
        text = { Text("„${documentDisplayTitle(document, property)}“ verschwindet aus Dokumente. Die Datei bleibt gespeichert und lässt sich im Papierkorb wiederherstellen.") },
        confirmButton = { Button({ trash = false; viewModel.moveDocumentToTrash(documentId) { if (it == null) onBack?.invoke() } },
            Modifier.testTag("document_trash_confirm"), shape = Ui2.controlShape) { Text("In den Papierkorb") } },
        dismissButton = { TextButton({ trash = false }) { Text("Abbrechen") } })
}

internal class DocumentDetailActions(
    val onEdit: () -> Unit = {}, val onTrash: () -> Unit = {}, val onDate: (String) -> Unit = {}, val onConfirm: () -> Unit = {},
    val onAnalyze: () -> Unit = {}, val onReview: () -> Unit = {}, val onDownload: () -> Unit = {}, val onOcr: () -> Unit = {},
    val onOpen: () -> Unit = {}, val onShare: () -> Unit = {}, val onReceipt: (() -> Unit)? = null, val onPrepareBooking: () -> Unit = {}
)

/** Dokumentdetails nach Vorlage, gleicher Aufbau wie die Belegdetails: Kopf, was noch fehlt, das Dokument, Aktionen und Angaben. */
@Composable
internal fun DocumentDetailLayout(document: ManagedDocument, property: PropertyMetadata?, units: List<WohneinheitStatus>, onBack: (() -> Unit)?,
    actions: DocumentDetailActions, hasReview: Boolean = false, message: String? = null, scroll: ScrollState = rememberScrollState()) {
    if (onBack != null) BackHandler(onBack = onBack)
    val context = LocalContext.current
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    var page by rememberSaveable(document.documentId) { mutableIntStateOf(0) }
    var full by remember(document.documentId) { mutableStateOf<Bitmap?>(null) }
    val preview by rememberDocumentPage(document, page)
    val file = remember(document.localUri, document.updatedAt) { documentFile(context, document) }
    val original = Dokumentliste.istBelegoriginal(document)
    val art = Dokumentart.bezeichnung(document)
    val house = property?.let { it.name.ifBlank { it.adresse } }.orEmpty()
    val title = documentDisplayTitle(document, property)
    full?.let { bitmap -> if (file != null) ReceiptFullScreen(listOf(file.path), file.path, bitmap, page) { full = null } }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("document_detail")) {
        val twoColumns = (maxWidth - margin * 2).value >= 600f * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(Modifier.fillMaxSize().testTag("document_detail_scroll").verticalScroll(scroll).padding(start = margin, end = margin, bottom = Ui2.screenPadding),
            Arrangement.spacedBy(Ui2.spacing)) {
            val trash = @Composable { if (!original) Ui2IconButton(Icons.Outlined.DeleteOutline, "In den Papierkorb", Modifier.testTag("document_trash"), onClick = actions.onTrash) }
            val pages = documentPages(preview.pageCount)
            if (onBack != null) {
                Ui2PageHeader("Dokument", "Ansehen und zuordnen", onBack, "document_detail_back") { trash() }
                DocumentHero(listOf(art, house), title, listOf(pages, documentDate(document)), document)
            } else Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                    Text(listOf(art, house, pages).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DocumentBadge(document); trash()
            }
            val status: @Composable ColumnScope.() -> Unit = {
                message?.let { Ui2Notice(it, Ui2Tone.Neutral, Icons.Outlined.Info, "document_detail_operation_status") }
                DocumentSteps(document, hasReview, actions)
            }
            val view: @Composable ColumnScope.() -> Unit = {
                DocumentPreview(preview, page, available = file != null, twoColumns, { page = it }) { full = preview.bitmap }
                DocumentActions(document, original, file != null, hasReview, actions)
            }
            val details: @Composable ColumnScope.() -> Unit = {
                Ui2FactTiles(listOf(
                    Ui2Fact("Art", art, Ui2MenuIcons.category, "document_fact_type"),
                    Ui2Fact("Datum", documentDate(document), Ui2MenuIcons.calendar, "document_fact_date", missing = DokumentSchritt.DATUM in DokumentOffen.schritte(document)),
                    Ui2Fact("Immobilie", house, Icons.Outlined.Home, "document_fact_property"),
                    Ui2Fact("Gehört zu", documentAssignmentLabel(document, property, units), Ui2MenuIcons.unit, "document_fact_unit")
                ), if (original) actions.onReceipt ?: {} else actions.onEdit)
                if (original) Ui2Card {
                    Ui2ListRow("Original eines Belegs", subtitle = if (actions.onReceipt != null) "Angaben änderst du am Beleg." else "Der Beleg liegt im Papierkorb oder ist nicht mehr da.",
                        icon = Icons.Outlined.Receipt, tone = Ui2Tone.Neutral)
                    actions.onReceipt?.let { Ui2SecondaryButton("Beleg öffnen", it, Modifier.fillMaxWidth().testTag("document_open_receipt")) }
                } else if (Dokumentart.istRechnung(document)) Ui2Card {
                    Ui2SecondaryButton("Als Buchungsbeleg vorbereiten", actions.onPrepareBooking, Modifier.fillMaxWidth().testTag("prepare_document_booking"))
                    DocumentNote("Die Dokumentprüfung ist keine Buchungs- oder DATEV-Freigabe. Betrag und Kontierung werden am Buchungsbeleg geprüft.")
                }
                DocumentMore(document, file != null, hasReview, actions)
            }
            if (twoColumns) Ui2Columns(view) { status(); details() } else { status(); view(); details() }
        }
    }
}

@Composable
private fun DocumentNote(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

internal fun documentDate(document: ManagedDocument): String =
    if (DokumentOffen.datumFehlt(document)) "ohne Datum" else DateFormatUtils.safeFormat(document.documentDate)

@Composable
internal fun DocumentBadge(document: ManagedDocument) {
    if (Dokumentliste.istBelegoriginal(document)) return
    if (Dokumentliste.istGeprueft(document)) Ui2Badge("Geprüft", Ui2Tone.Success) else Ui2Badge("Zu prüfen", Ui2Tone.Warning)
}

@Composable
private fun DocumentHero(above: List<String>, title: String, below: List<String>, document: ManagedDocument) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(unitHeroBrush).padding(16.dp).testTag("document_hero"),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically
) {
    val large = LocalDensity.current.fontScale > 1.3f
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
        Text(above.filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Color.White)
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = Color.White)
        Text(below.filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Color.White)
        if (large) DocumentBadge(document)
    }
    if (!large) DocumentBadge(document)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DocumentSteps(document: ManagedDocument, hasReview: Boolean, actions: DocumentDetailActions) {
    val steps = DokumentOffen.schritte(document)
    val found = remember(document.ocrText) { DokumentDatum.vorschlaege(document.ocrText, LocalDate.now()).map(LocalDate::toString) }
    Ui2OpenSteps(steps, "document_open_steps") { number, step ->
        when (step) {
            DokumentSchritt.DATUM -> Ui2Step(number, "Datum eintragen",
                found.firstOrNull()?.let { "Im Text gefunden: ${DateFormatUtils.safeFormat(it)}" } ?: "Im Text wurde kein Datum gefunden", "document_step_date") { close ->
                var date by rememberSaveable { mutableStateOf("") }
                var valid by remember { mutableStateOf(true) }
                Column(Modifier.testTag("document_step_date_choices"), Arrangement.spacedBy(Ui2.spacing)) {
                    if (found.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        found.forEach { Ui2Choice(DateFormatUtils.safeFormat(it), false, Modifier.testTag("document_date_$it"), 14.dp) { close(); actions.onDate(it) } }
                    }
                    AppDateField(date, { date = it }, "Anderes Datum", Modifier.fillMaxWidth(), testTag = "document_date_field", onValidityChange = { valid = it })
                    Ui2PrimaryButton("Datum übernehmen", { close(); actions.onDate(date) }, Modifier.fillMaxWidth().testTag("document_date_save"), enabled = valid && date.isNotBlank())
                }
            }
            DokumentSchritt.BESTAETIGEN -> if (hasReview) Ui2Step(number, "Angaben bestätigen", "Vorschläge der KI ansehen", "document_step_confirm", onClick = actions.onReview)
                else Ui2Step(number, "Angaben bestätigen", "Kurz ansehen, ob alles stimmt", "document_step_confirm") { close ->
                    Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                        DocumentNote(if (DokumentSchritt.DATUM in steps) "Ohne Datum wird das Dokument als „ohne Datum“ geführt. Du kannst es später ergänzen."
                            else "Art, Datum und Zuordnung stehen in den Kacheln auf dieser Seite.")
                        Ui2PrimaryButton("Alles richtig", { close(); actions.onConfirm() }, Modifier.fillMaxWidth().testTag("document_confirm"))
                        Ui2SecondaryButton("Ändern", { close(); actions.onEdit() }, Modifier.fillMaxWidth())
                    }
                }
        }
    }
}

@Composable
private fun DocumentPreview(preview: DocumentPage, page: Int, available: Boolean, tall: Boolean, onPage: (Int) -> Unit, onFull: () -> Unit) {
    val bitmap = preview.bitmap
    val height = if (bitmap == null && !preview.loading) Modifier.heightIn(min = 120.dp) else Modifier.height(if (tall) 420.dp else 240.dp)
    val dark = MaterialTheme.colorScheme.inverseSurface; val light = MaterialTheme.colorScheme.inverseOnSurface
    Surface(height.fillMaxWidth().testTag("document_preview"), shape = Ui2.shape, color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Box(contentAlignment = Alignment.Center) {
            when {
                bitmap != null -> {
                    val open = Modifier.clickable(onClickLabel = "Vollbild öffnen", onClick = onFull)
                    Image(bitmap.asImageBitmap(), "Dokumentvorschau, Seite ${page + 1}", Modifier.fillMaxSize().then(open)
                        .padding(start = 10.dp, top = 10.dp, end = 10.dp, bottom = if (preview.pageCount > 1) 58.dp else 10.dp), contentScale = ContentScale.Fit)
                    Surface(onFull, Modifier.align(Alignment.TopEnd).padding(6.dp).testTag("document_full"), shape = CircleShape, color = dark, contentColor = light) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            Icon(Icons.Default.Fullscreen, null, Modifier.size(18.dp)); Text("Vollbild", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                preview.loading -> CircularProgressIndicator()
                else -> Column(Modifier.padding(12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Description, null, Modifier.size(40.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (available) "Für diese Datei gibt es keine Vorschau. Mit „Öffnen“ zeigt sie eine andere App." else "Die Datei ist nicht auf diesem Gerät.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            if (preview.pageCount > 1) Surface(Modifier.align(Alignment.BottomCenter).padding(5.dp), shape = CircleShape, color = dark, contentColor = light) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ onPage(page - 1) }, Modifier.size(48.dp).testTag("document_page_previous"), enabled = page > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Vorherige Seite") }
                    Text("Seite ${page + 1} von ${preview.pageCount}", Modifier.testTag("document_page"), style = MaterialTheme.typography.labelLarge)
                    IconButton({ onPage(page + 1) }, Modifier.size(48.dp).testTag("document_page_next"), enabled = page < preview.pageCount - 1) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Nächste Seite") }
                }
            }
        }
    }
}

@Composable
private fun DocumentActions(document: ManagedDocument, original: Boolean, available: Boolean, hasReview: Boolean, actions: DocumentDetailActions) = Ui2QuickActions(buildList {
    if (!original) add(Ui2QuickAction("Bearbeiten", "Angaben bearbeiten", Icons.Outlined.Edit, "document_edit", onClick = actions.onEdit))
    if (available) add(Ui2QuickAction("Öffnen", "Dokument in einer anderen App öffnen", Icons.AutoMirrored.Outlined.OpenInNew, "document_open", onClick = actions.onOpen))
    else add(Ui2QuickAction("Laden", "Original aus Google Drive laden", Icons.Outlined.CloudDownload, "document_open", enabled = !document.driveFileId.isNullOrBlank(), onClick = actions.onDownload))
    add(Ui2QuickAction("Teilen", "Dokument teilen", Icons.Outlined.Share, "document_share", enabled = available, onClick = actions.onShare))
    if (hasReview) add(Ui2QuickAction("KI prüfen", "Vorschläge der KI prüfen", Icons.Outlined.AutoAwesome, "review_managed_document_ai", Ui2Tone.Ai, onClick = actions.onReview))
    else if (KiAnschluss.vorhanden) add(Ui2QuickAction("KI lesen", "Mit KI lesen", Icons.Outlined.AutoAwesome, "analyze_managed_document", Ui2Tone.Ai, onClick = actions.onAnalyze))
})

/** Was erkannt wurde und technische Angaben, zugeklappt. */
@Composable
private fun DocumentMore(document: ManagedDocument, available: Boolean, hasReview: Boolean, actions: DocumentDetailActions) = Ui2Card {
    var open by rememberSaveable(document.documentId) { mutableStateOf("") }
    val toggle = { name: String -> open = if (open == name) "" else name }
    // Bei vielen Seiten dauert das Lesen spürbar; die Seite soll dabei nicht stocken.
    val read by produceState<List<Pair<String, String>>?>(null, document.extractedFieldsJson, document.ocrText, document.documentType) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { extractedDocumentFields(document) }
    }
    val fields = read.orEmpty()
    ReceiptExpandRow("Erkannte Eckdaten", fields.take(2).joinToString(" · ") { "${it.first} ${DateFormatUtils.displayText(it.second)}" }.ifBlank { if (read == null) "Wird gelesen …" else "Noch nichts erkannt" },
        Icons.Outlined.Euro, Ui2Tone.Neutral, open == "fields", Modifier.testTag("document_fields")) { toggle("fields") }
    if (open == "fields") {
        if (read?.isEmpty() == true) DocumentNote(if (KiAnschluss.vorhanden) "„KI lesen“ kann Eckdaten aus dem Dokument vorschlagen." else "Im Text wurden keine Eckdaten gefunden.")
        fields.forEach { Ui2FactRow(it.first, DateFormatUtils.displayText(it.second)) }
    }
    Ui2RowDivider()
    ReceiptExpandRow("Erkannter Text", documentTextState(document), Icons.AutoMirrored.Outlined.Notes, Ui2Tone.Neutral, open == "text", Modifier.testTag("document_text")) { toggle("text") }
    if (open == "text") {
        if (document.ocrText.isNotBlank()) androidx.compose.foundation.text.selection.SelectionContainer { Text(document.ocrText, style = MaterialTheme.typography.bodySmall) }
        if (available) Ui2SecondaryButton("Text neu erkennen", actions.onOcr, Modifier.fillMaxWidth().testTag("document_ocr"))
    }
    Ui2RowDivider()
    ReceiptExpandRow("Mehr", "Dateiname, Speicherort, Beschreibung", Icons.Outlined.Info, Ui2Tone.Neutral, open == "info", Modifier.testTag("document_info")) { toggle("info") }
    if (open == "info") {
        Ui2FactRow("Dateiname", document.originalFilename.ifBlank { "–" })
        Ui2FactRow("Speicherort", documentStorageLabel(document, available))
        Ui2FactRow("Hinzugefügt am", DateFormatUtils.safeFormat(document.createdAt.take(10)).ifBlank { "–" })
        customDocumentDescription(document)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (hasReview && KiAnschluss.vorhanden) Ui2SecondaryButton("Neu mit KI lesen", actions.onAnalyze, Modifier.fillMaxWidth().testTag("analyze_managed_document"), icon = Icons.Outlined.AutoAwesome)
    }
}

private fun documentTextState(document: ManagedDocument): String {
    if (document.ocrText.isBlank()) return "Noch kein Text erkannt"
    val pages = Regex("\\[Seite \\d+]").findAll(document.ocrText).count()
    return if (pages > 0) "${documentPages(pages)} gelesen" else "Text gelesen"
}

private fun driveSynced(document: ManagedDocument) = !document.driveFileId.isNullOrBlank() && document.migrationStatus in setOf("SYNCED", "IDENTISCHES_ORIGINAL_VERKNUEPFT")

private fun documentStorageLabel(document: ManagedDocument, available: Boolean): String = when {
    document.driveFileId.isNullOrBlank() -> if (available) "Auf diesem Gerät" else "Datei fehlt auf diesem Gerät"
    !driveSynced(document) -> if (available) "Gerät, Google Drive wird aktualisiert" else "Google Drive, wird aktualisiert"
    else -> if (available) "Gerät und Google Drive" else "Google Drive"
}

/** Eigene Seite, damit ein Tipp in die Übersicht keine Eingaben verwirft. */
@Composable
internal fun DocumentEditRoute(viewModel: ReceiptViewModel, documentId: String, onClose: () -> Unit) {
    val documents by viewModel.managedDocuments.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    val document = documents.firstOrNull { it.documentId == documentId } ?: return
    val property = properties.firstOrNull { it.propertyId == document.propertyId }
    var title by rememberSaveable { mutableStateOf(documentDisplayTitle(document, property)) }
    var type by rememberSaveable { mutableStateOf(Dokumentart.von(document)) }
    var date by rememberSaveable { mutableStateOf(if (DokumentOffen.datumFehlt(document)) "" else document.documentDate) }
    var dateValid by remember { mutableStateOf(true) }
    var propertyId by rememberSaveable { mutableStateOf(document.propertyId) }
    var unitId by rememberSaveable { mutableStateOf(document.unitId.orEmpty()) }
    var description by rememberSaveable { mutableStateOf(customDocumentDescription(document).orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val chosen = properties.firstOrNull { it.propertyId == propertyId }
    val units = listOf("" to "Gesamtobjekt") + chosen?.let(viewModel::getWohneinheitenForProperty).orEmpty()
        .map { PropertyUnitScopedData.stableUnitId(propertyId, it) to it.label.ifBlank { it.name } }

    Ui2Page("Dokument bearbeiten", documentDisplayTitle(document, property), onClose, "document_edit_page") { twoColumns ->
        val main: @Composable ColumnScope.() -> Unit = {
            Ui2Card {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth().testTag("document_edit_title"), label = { Text("Titel") }, isError = title.isBlank(), shape = Ui2.controlShape)
                Ui2Dropdown("Art", type, ManagedDocumentType.entries, Dokumentart::name, "document_edit_type", Ui2MenuIcons.document) { type = it }
                AppDateField(date, { date = it }, "Datum des Dokuments", Modifier.fillMaxWidth(), testTag = "document_edit_date", onValidityChange = { dateValid = it })
            }
        }
        val place: @Composable ColumnScope.() -> Unit = {
            Ui2Card {
                val movable = document.driveFileId.isNullOrBlank() && document.loanId == null
                Ui2Dropdown("Immobilie", chosen, properties, { it.name.ifBlank { it.adresse } }, "document_edit_property", Ui2MenuIcons.property, enabled = movable) {
                    if (it.propertyId != propertyId) { propertyId = it.propertyId; unitId = "" }
                }
                if (!movable) DocumentNote(if (document.loanId != null) "Das Dokument gehört zu einem Darlehen dieser Immobilie." else "Fest, weil das Dokument schon in Google Drive liegt.")
                Ui2Dropdown("Gehört zu", units.firstOrNull { it.first == unitId }, units, { it.second }, "document_edit_unit", Ui2MenuIcons.unit) { unitId = it.first }
                OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth().testTag("document_edit_description"), label = { Text("Beschreibung (freiwillig)") },
                    minLines = 2, shape = Ui2.controlShape)
            }
            problem?.let { Ui2Notice(it, Ui2Tone.Danger, Icons.Outlined.ErrorOutline, "document_edit_problem") }
            Ui2PrimaryButton(if (saving) "Wird gespeichert …" else "Speichern", {
                saving = true; problem = null
                viewModel.saveDocumentDetails(DokumentSpeichern.Eingabe(documentId, title, type, date, propertyId, unitId.ifBlank { null }, description)) {
                    saving = false; problem = it; if (it == null) onClose()
                }
            }, Modifier.fillMaxWidth().testTag("document_edit_save"), enabled = !saving && dateValid && title.isNotBlank())
            Ui2SecondaryButton("Abbrechen", onClose, Modifier.fillMaxWidth())
        }
        if (twoColumns) Ui2Columns(main, place) else { main(); place() }
    }
}
