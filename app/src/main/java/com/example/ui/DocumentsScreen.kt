@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.DocumentReviewStatus
import com.example.data.LocalOriginalPath
import com.example.data.ManagedDocument
import com.example.data.PropertyMetadata
import com.example.util.DateFormatUtils

internal val documentFilters = listOf("Alle", "Exposés", "Mietverträge", "Rechnungen", "Unterlagen")

internal fun documentReviewed(document: ManagedDocument): Boolean =
    document.reviewStatus == DocumentReviewStatus.GEPRUEFT.name || document.reviewStatus == DocumentReviewStatus.UEBERNOMMEN.name

private fun driveSynced(document: ManagedDocument) = !document.driveFileId.isNullOrBlank() && document.migrationStatus == "SYNCED"

internal fun documentStorageLabel(document: ManagedDocument): String = when {
    driveSynced(document) -> "In Drive gesichert"
    !document.driveFileId.isNullOrBlank() -> "Drive wird aktualisiert"
    else -> "Nur lokal"
}

/** „Dokumentenakte“ nach Vorlage; auf breiten Tablets stehen Auswahl und Suche links, die Dokumente rechts. */
@Composable
internal fun DocumentList(
    title: String, subtitle: String, properties: List<PropertyMetadata>, onProperty: (String) -> Unit,
    query: String, onQuery: (String) -> Unit, filter: String, onFilter: (String) -> Unit,
    status: String?, documents: List<ManagedDocument>, hasDocuments: Boolean, onReset: () -> Unit,
    onImport: () -> Unit, onScan: () -> Unit, onBack: () -> Unit, card: @Composable (ManagedDocument) -> Unit
) {
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    val header = @Composable { Ui2PageHeader("Dokumentenakte", "Alle Unterlagen zum Objekt", onBack, "documents_back") }
    val scope = @Composable { DocumentScope(title, subtitle, properties, onProperty) }
    val search = @Composable {
        OutlinedTextField(query, onQuery, Modifier.fillMaxWidth().testTag("document_search_query"), placeholder = { Text("Unterlagen durchsuchen …") },
            leadingIcon = { Icon(Icons.Default.Search, "Dokumente durchsuchen") }, singleLine = true, shape = Ui2.controlShape)
    }
    val filters = @Composable {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            documentFilters.forEach { Ui2Choice(it, it == filter, Modifier.testTag("document_filter_$it"), 14.dp) { onFilter(it) } }
        }
    }
    val add = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            Ui2PrimaryButton("Dokument hinzufügen", onImport, Modifier.fillMaxWidth().testTag("document_import_button"), icon = Icons.Default.Add)
            Ui2SecondaryButton("Dokument scannen", onScan, Modifier.fillMaxWidth().testTag("document_scan_button"), icon = Icons.Outlined.CameraAlt)
        }
    }
    val empty = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            Text(if (hasDocuments) "Keine Dokumente für diese Suche oder Filter." else "Noch keine Dokumente vorhanden.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (query.isNotBlank() || filter != "Alle") TextButton(onReset) { Text("Suche/Filter zurücksetzen") }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        val padding = PaddingValues(start = margin, end = margin, bottom = Ui2.screenPadding)
        if (twoColumns) Row(Modifier.fillMaxSize().padding(horizontal = margin), Arrangement.spacedBy(16.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(bottom = Ui2.screenPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { header() }; item { scope() }; item { search() }; item { filters() }
                status?.let { item { DocumentStatus(it) } }
                item { add() }
            }
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("documents_list"), contentPadding = PaddingValues(vertical = Ui2.screenPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (documents.isEmpty()) item { empty() } else items(documents, key = { it.documentId }) { card(it) }
            }
        } else LazyColumn(Modifier.fillMaxSize().testTag("documents_list"), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            item { header() }; item { scope() }; item { search() }; item { filters() }
            // Über der Liste, damit die Knöpfe auch bei vielen Dokumenten sofort erreichbar sind.
            item { add() }
            status?.let { item { DocumentStatus(it) } }
            if (documents.isEmpty()) item { empty() } else items(documents, key = { it.documentId }) { card(it) }
        }
    }
}

@Composable
private fun DocumentStatus(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun DocumentScope(title: String, subtitle: String, properties: List<PropertyMetadata>, onProperty: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Ui2Card {
            Ui2ListRow(title, Modifier.testTag("document_property_filter"), subtitle, Icons.Outlined.Home, Ui2Tone.Info,
                onClick = if (properties.isEmpty()) null else ({ open = true }),
                trailing = if (properties.isEmpty()) null else ({ Icon(Icons.Default.ExpandMore, "Immobilie wählen") }))
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Alle Immobilien") }, { open = false; onProperty("") })
            properties.forEach { property ->
                DropdownMenuItem({ Text(property.name.ifBlank { property.adresse }) }, { open = false; onProperty(property.propertyId) })
            }
        }
    }
}

@Composable
internal fun ManagedDocumentCard(document: ManagedDocument, property: PropertyMetadata?, units: List<WohneinheitStatus>, onClick: () -> Unit) {
    val assignment = documentAssignmentLabel(document, property, units)
    val reviewed = documentReviewed(document)
    Ui2Card(Modifier.clip(Ui2.shape).clickable(onClick = onClick).testTag("document_card_${document.documentId}")) {
        Ui2ListRow(documentDisplayTitle(document, property),
            subtitle = listOf(documentTypeLabel(document), assignment, DateFormatUtils.safeFormat(document.documentDate).ifBlank { "ohne Datum" }).joinToString(" · "),
            icon = Icons.Outlined.Description, tone = if (reviewed) Ui2Tone.Success else Ui2Tone.Ai)
        Text(documentDisplayDescription(document, property, assignment), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        DocumentBadges(document)
    }
}

@Composable
private fun DocumentBadges(document: ManagedDocument) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    if (documentReviewed(document)) Ui2Badge("Geprüft", Ui2Tone.Success) else Ui2Badge("Noch zu prüfen", Ui2Tone.Warning)
    Ui2Badge(documentStorageLabel(document), if (driveSynced(document)) Ui2Tone.Success else Ui2Tone.Neutral)
}

/** „Dokumentdetail“ nach Vorlage: Vorschau, Original, KI-Angaben und Dokumentinformationen. */
@Composable
internal fun ManagedDocumentDetailScreen(
    document: ManagedDocument,
    property: PropertyMetadata?,
    units: List<WohneinheitStatus>,
    onBack: () -> Unit,
    onAnalyze: () -> Unit,
    onDownload: () -> Unit,
    onSync: () -> Unit,
    onUpdatePresentation: (String, String) -> Unit,
    hasPendingReview: Boolean = false,
    onReviewPending: () -> Unit = {},
    operationStatus: String? = null,
    onPrepareBooking: (() -> Unit)? = null
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val assignment = documentAssignmentLabel(document, property, units)
    val title = documentDisplayTitle(document, property)
    val description = documentDisplayDescription(document, property, assignment)
    val preview by rememberDocumentPreview(document)
    var editPresentation by rememberSaveable { mutableStateOf(false) }
    val localAvailable = remember(document.localUri, document.updatedAt) {
        runCatching { LocalOriginalPath.resolve(context, document.localUri).isFile }.getOrDefault(false)
    }
    val open = { if (localAvailable) openManagedDocument(context, document) else onDownload() }

    Ui2Page("Dokumentdetail", "Dokument anzeigen und prüfen", onBack, "document_detail") { twoColumns ->
        val view = @Composable {
            Ui2Card { Ui2ListRow(property?.let { it.name.ifBlank { it.adresse } } ?: "Keine Immobilie", subtitle = assignment, icon = Icons.Outlined.Home) }
            Surface(open, Modifier.fillMaxWidth().height(if (twoColumns) 420.dp else 240.dp).testTag("document_preview"), shape = Ui2.shape,
                color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(Modifier.padding(12.dp), Alignment.Center) {
                    preview.bitmap?.let { Image(it.asImageBitmap(), "Dokumentvorschau", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                        ?: Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.Description, null, Modifier.size(48.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Vorschau nicht verfügbar", style = MaterialTheme.typography.bodySmall)
                        }
                    if (preview.pageCount > 1) Ui2Badge("1 / ${preview.pageCount}", Ui2Tone.Neutral, Modifier.align(Alignment.TopEnd))
                }
            }
        }
        val details = @Composable {
            Text(title, style = MaterialTheme.typography.titleLarge)
            DocumentBadges(document)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            operationStatus?.let { DocumentStatus(it, Modifier.testTag("document_detail_operation_status")) }
            Ui2Grid(listOf(true, false)) { original, modifier ->
                if (original) Ui2SecondaryButton(if (localAvailable) "Original öffnen" else "Original laden", open, modifier.testTag("document_open"), icon = Icons.AutoMirrored.Outlined.OpenInNew)
                else {
                    val ai = Ui2Tone.Success.colors
                    Button(if (hasPendingReview) onReviewPending else onAnalyze,
                        modifier.heightIn(min = Ui2.buttonHeight).testTag(if (hasPendingReview) "review_managed_document_ai" else "analyze_managed_document"),
                        shape = Ui2.controlShape, colors = ButtonDefaults.buttonColors(ai.container, ai.content), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                        Text(if (hasPendingReview) "KI-Angaben prüfen" else "Mit KI prüfen", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            DocumentExpandable("Dokumentinformationen", Icons.Outlined.Info, "document_info") {
                Ui2FactRow("Dokumenttyp", documentTypeLabel(document))
                Ui2FactRow("Datum", DateFormatUtils.safeFormat(document.documentDate).ifBlank { "–" })
                Ui2FactRow("Zuordnung", assignment)
                Ui2FactRow("Speicherort", when {
                    driveSynced(document) && localAvailable -> "Drive + Lokal"
                    driveSynced(document) -> "Drive"
                    else -> "Nur lokal"
                })
                Ui2FactRow("Dateiname", document.originalFilename)
            }
            val fields = remember(document.extractedFieldsJson, document.ocrText) { extractedDocumentFields(document) }
            Ui2Section("Erkannte Eckdaten") {
                if (fields.isEmpty()) DocumentStatus("Noch keine strukturierten Eckdaten übernommen. Die KI-Analyse kann das Dokument erneut prüfen.")
                fields.take(8).forEach { Ui2FactRow(it.first, DateFormatUtils.displayText(it.second)) }
            }
            DocumentExpandable("Erkannter Text", Icons.Outlined.Notes, "document_text") {
                Text(document.ocrText.ifBlank { "Noch kein Text erkannt." }, style = MaterialTheme.typography.bodySmall)
            }
            if (hasPendingReview) Ui2SecondaryButton("Neu analysieren", onAnalyze, Modifier.fillMaxWidth().testTag("analyze_managed_document"), icon = Icons.Outlined.AutoAwesome)
            Ui2SecondaryButton("Beschreibung bearbeiten", { editPresentation = true }, Modifier.fillMaxWidth().testTag("document_edit_presentation"), icon = Icons.Outlined.Edit)
            if (documentTypeLabel(document) in setOf("Rechnung", "Kassenbon") && onPrepareBooking != null) {
                Ui2SecondaryButton("Als Buchungsbeleg vorbereiten", onPrepareBooking, Modifier.fillMaxWidth().testTag("prepare_document_booking"))
                DocumentStatus("Die Dokumentprüfung ist keine Buchungs- oder DATEV-Freigabe. Betrag und Kontierung werden am Buchungsbeleg geprüft.")
            }
            if (!driveSynced(document)) Ui2SecondaryButton("In Drive sichern", onSync, Modifier.fillMaxWidth().testTag("document_sync"), icon = Icons.Outlined.Cloud)
        }
        if (twoColumns) Ui2Columns({ view() }, { details() }) else { view(); details() }
    }

    if (editPresentation) {
        var editedTitle by rememberSaveable(title) { mutableStateOf(title) }
        var editedDescription by rememberSaveable(description) { mutableStateOf(description) }
        AlertDialog(
            onDismissRequest = { editPresentation = false },
            title = { Text("Darstellung bearbeiten") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                    OutlinedTextField(editedTitle, { editedTitle = it }, Modifier.fillMaxWidth(), label = { Text("Titel") }, shape = Ui2.controlShape)
                    OutlinedTextField(editedDescription, { editedDescription = it }, Modifier.fillMaxWidth(), label = { Text("Kurzbeschreibung") },
                        minLines = 3, shape = Ui2.controlShape)
                }
            },
            confirmButton = {
                Button({ onUpdatePresentation(editedTitle.trim(), editedDescription.trim()); editPresentation = false }) { Text("Speichern") }
            },
            dismissButton = { TextButton({ editPresentation = false }) { Text("Abbrechen") } }
        )
    }
}

@Composable
private fun DocumentExpandable(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Ui2Card {
        Ui2ListRow(title, Modifier.testTag(tag), icon = icon, tone = Ui2Tone.Neutral, onClick = { open = !open }) {
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (open) "Einklappen" else "Aufklappen")
        }
        if (open) content()
    }
}
