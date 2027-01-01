package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.dokumente.Dokumenteintrag
import com.example.app.dokumente.Dokumentliste
import com.example.app.dokumente.Dokumentordner
import com.example.data.DocumentTrash
import com.example.data.ManagedDocument
import com.example.data.PropertyMetadata
import com.example.util.DateFormatUtils

/** Kein Ordner, sondern alles, was noch zu prüfen ist. */
internal const val DOCUMENTS_TO_CHECK = "PRUEFEN"
private const val OPEN_SHOWN = 3

internal class DocumentOverviewActions(
    val onBack: () -> Unit, val onQuery: (String) -> Unit, val onProperty: (String) -> Unit, val onScan: () -> Unit, val onImport: () -> Unit,
    val onFolder: (String?) -> Unit, val onDocument: (String) -> Unit, val onTrash: () -> Unit
)

internal fun documentFolderEntries(entries: List<Dokumenteintrag>, folder: String): List<Dokumenteintrag> =
    (if (folder == DOCUMENTS_TO_CHECK) entries.filter { Dokumentliste.istZuPruefen(it.dokument) } else entries.filter { it.ordner.name == folder })
        .sortedByDescending { it.dokument.documentDate }

/** „Dokumente“ nach Vorlage: Offenes zuerst, darunter feste Ordner. Ein offener Ordner zeigt seine Dokumente als Liste. */
@Composable
internal fun DocumentOverview(
    entries: List<Dokumenteintrag>, properties: List<PropertyMetadata>, propertyId: String, scopeName: String, query: String, folder: String?,
    selectedId: String?, status: String?, margin: Dp, state: LazyListState, modifier: Modifier, actions: DocumentOverviewActions
) {
    val own = entries.filterNot { Dokumentliste.istBelegoriginal(it.dokument) }
    val open = remember(entries) { documentFolderEntries(entries, DOCUMENTS_TO_CHECK) }
    val padding = PaddingValues(start = margin, end = margin, bottom = margin)
    if (folder != null) {
        val inside = remember(entries, folder) { documentFolderEntries(entries, folder) }
        val title = if (folder == DOCUMENTS_TO_CHECK) "Zu prüfen" else Dokumentordner.valueOf(folder).titel
        LazyColumn(modifier.testTag("documents_folder"), contentPadding = padding) {
            block("head") { Ui2PageHeader(title, listOf(documentCount(inside.size), scopeName).filter(String::isNotBlank).joinToString(" · "), { actions.onFolder(null) }, "documents_folder_back") }
            if (inside.isEmpty()) item(key = "empty") { DocumentText("Hier liegt noch nichts. Die Art eines Dokuments bestimmt seinen Ordner.") }
            else documentRows(inside, selectedId, actions.onDocument)
        }
        return
    }
    val hits = remember(entries, query) { Dokumentliste.suche(entries, query).sortedByDescending { it.dokument.documentDate } }
    LazyColumn(modifier.testTag("documents_list"), state, contentPadding = padding) {
        block("head") {
            Ui2PageHeader("Dokumente", listOf(scopeName.takeIf { properties.isEmpty() }.orEmpty(), documentCount(own.size), if (open.isEmpty()) "" else "${open.size} zu prüfen")
                .filter(String::isNotBlank).joinToString(" · "), actions.onBack, "documents_back") {
                Ui2IconButton(Icons.Outlined.DeleteOutline, "Papierkorb", Modifier.testTag("documents_trash"), onClick = actions.onTrash)
            }
        }
        block("search") {
            OutlinedTextField(query, actions.onQuery, Modifier.fillMaxWidth().testTag("document_search_query"), placeholder = { Text("Titel, Inhalt oder Mieter suchen …") },
                leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true, shape = Ui2.controlShape,
                trailingIcon = if (query.isEmpty()) null else ({ IconButton({ actions.onQuery("") }) { Icon(Icons.Default.Clear, "Suche leeren") } }),
                colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface))
        }
        if (properties.size > 1) block("property") {
            val menu = rememberUi2Menu()
            Ui2ChoiceField(Ui2MenuIcons.property, scopeName, "document_property_filter", "Immobilie wählen",
                listOf(Ui2Option("", "Alle Immobilien", Ui2MenuIcons.property, Ui2Tone.Info)) + properties.map { Ui2Option(it.propertyId, it.name.ifBlank { it.adresse }, Ui2MenuIcons.property, Ui2Tone.Info) },
                propertyId, menu.open, menu::toggle) { menu.close(); actions.onProperty(it) }
        }
        block("add") {
            Ui2Grid(listOf(true, false)) { scan, cell ->
                if (scan) Ui2PrimaryButton("Scannen", actions.onScan, cell.testTag("document_scan_button"), icon = Icons.Outlined.PhotoCamera)
                else Ui2SecondaryButton("Datei wählen", actions.onImport, cell.testTag("document_import_button"), icon = Icons.Default.Add)
            }
        }
        if (!status.isNullOrBlank()) block("status") { Ui2Notice(status, Ui2Tone.Neutral, Icons.Outlined.Info, "documents_status") }
        when {
            query.isNotBlank() -> if (hits.isEmpty()) item(key = "nohit") {
                Ui2EmptyState(Icons.Outlined.Search, "Kein Treffer", "Für „${query.trim()}“ gibt es kein Dokument. Deine Dokumente sind weiterhin vorhanden.",
                    "Suche zurücksetzen", { actions.onQuery("") }, Modifier.testTag("documents_no_hit"))
            } else { block("hits") { DocumentHeading(if (hits.size == 1) "1 Treffer" else "${hits.size} Treffer") }; documentRows(hits, selectedId, actions.onDocument) }
            else -> {
                if (own.isEmpty()) block("empty") {
                    DocumentText(if (propertyId.isBlank()) "Noch keine Dokumente. Scanne dein erstes oder wähle eine Datei." else "Zu dieser Immobilie gibt es noch keine Dokumente.")
                }
                if (open.isNotEmpty()) block("open") { DocumentsToCheck(open, selectedId, actions) }
                block("folders") { DocumentFolders(entries, actions.onFolder) }
            }
        }
    }
}

private fun LazyListScope.block(key: String, content: @Composable () -> Unit) = item(key = key) { Box(Modifier.padding(bottom = Ui2.spacing)) { content() } }

private fun documentCount(count: Int) = if (count == 1) "1 Dokument" else "$count Dokumente"

@Composable
private fun DocumentText(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun DocumentHeading(text: String) = Text(text, Modifier.padding(top = 6.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun DocumentsToCheck(open: List<Dokumenteintrag>, selectedId: String?, actions: DocumentOverviewActions) {
    val warning = Ui2Tone.Warning.colors
    Surface(Modifier.fillMaxWidth().testTag("documents_open"), shape = Ui2.shape, color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, warning.content.copy(alpha = .4f))) {
        Column {
            Text(if (open.size == 1) "1 Dokument zu prüfen" else "${open.size} Dokumente zu prüfen", Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall, color = warning.content)
            open.take(OPEN_SHOWN).forEachIndexed { index, entry ->
                if (index > 0) Ui2RowDivider()
                DocumentRow(entry, entry.dokument.documentId == selectedId) { actions.onDocument(entry.dokument.documentId) }
            }
            if (open.size > OPEN_SHOWN) {
                Ui2RowDivider()
                Ui2ListRow("Alle ${open.size} anzeigen", Modifier.testTag("documents_open_all").padding(horizontal = 12.dp), onClick = { actions.onFolder(DOCUMENTS_TO_CHECK) })
            }
        }
    }
}

private val Dokumentordner.icon: ImageVector get() = when (this) {
    Dokumentordner.MIETE -> Icons.Outlined.VpnKey
    Dokumentordner.KAUF -> Icons.Outlined.Home
    Dokumentordner.STEUERN -> Icons.Outlined.Shield
    Dokumentordner.DARLEHEN -> Icons.Outlined.AccountBalance
    Dokumentordner.BAU -> Icons.Outlined.Build
    Dokumentordner.SONSTIGES -> Icons.Outlined.Description
    Dokumentordner.BELEGE -> Icons.Outlined.Receipt
}

@Composable
private fun DocumentFolders(entries: List<Dokumenteintrag>, onFolder: (String?) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val counts = remember(entries) { entries.groupingBy { it.ordner }.eachCount() }
    DocumentHeading("Ordner")
    Ui2Card {
        Dokumentordner.entries.filter { it != Dokumentordner.BELEGE || it in counts }.forEachIndexed { index, folder ->
            if (index > 0) Ui2RowDivider()
            Ui2ListRow(folder.titel, Modifier.testTag("document_folder_${folder.name}"), folder.inhalt, folder.icon,
                if (folder == Dokumentordner.BELEGE) Ui2Tone.Neutral else Ui2Tone.Info, onClick = { onFolder(folder.name) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${counts[folder] ?: 0}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Ui2Chevron()
                }
            }
        }
    }
}

/** Die Zeilen bilden zusammen eine Karte, laden ihre Vorschau aber erst, wenn sie zu sehen sind. */
private fun LazyListScope.documentRows(rows: List<Dokumenteintrag>, selectedId: String?, onDocument: (String) -> Unit) =
    itemsIndexed(rows, key = { _, it -> it.dokument.documentId }, contentType = { _, _ -> "document" }) { index, entry ->
        val top = if (index == 0) 16.dp else 0.dp; val bottom = if (index == rows.lastIndex) 16.dp else 0.dp
        Surface(Modifier.fillMaxWidth().then(if (index == 0) Modifier else Modifier.overlapTop()), color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(top, top, bottom, bottom)) {
            DocumentRow(entry, entry.dokument.documentId == selectedId) { onDocument(entry.dokument.documentId) }
        }
    }

@Composable
internal fun DocumentRow(entry: Dokumenteintrag, selected: Boolean = false, onClick: () -> Unit) {
    val images = LocalDarstellung.current.belegvorschauen
    val preview by rememberDocumentThumbnail(entry.dokument, images)
    val large = LocalDensity.current.fontScale > 1.3f
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val pages = documentPages(preview.pageCount)
    Row(Modifier.fillMaxWidth().background(if (selected) Ui2Tone.Info.colors.container else MaterialTheme.colorScheme.surface).clickable(role = Role.Button, onClick = onClick)
        .testTag("document_card_${entry.dokument.documentId}").padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        DocumentThumbnail(preview, images)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(entry.titel, style = MaterialTheme.typography.titleSmall, maxLines = if (large) 4 else 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(entry.art, entry.immobilie, entry.einheit).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted)
            Text(documentDate(entry.dokument) + if (large && pages.isNotEmpty()) " · $pages" else "", style = MaterialTheme.typography.bodySmall, color = muted)
            if (large) DocumentBadge(entry.dokument)
        }
        if (!large) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DocumentBadge(entry.dokument)
            if (pages.isNotEmpty()) Text(pages, style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

@Composable
private fun DocumentThumbnail(preview: DocumentPage, images: Boolean) {
    val bitmap = preview.bitmap
    if (!images) { Ui2IconTile(Icons.Outlined.Description, Ui2Tone.Neutral.colors); return }
    Surface(Modifier.size(38.dp, 50.dp), shape = Ui2.iconShape, color = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurfaceVariant) {
        Box(contentAlignment = Alignment.Center) {
            if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            else if (!preview.loading) Icon(Icons.Outlined.Description, null, Modifier.size(20.dp))
        }
    }
}

/** Papierkorb der Dokumente. Endgültig gelöscht wird hier nichts. */
@Composable
internal fun DocumentTrashScreen(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val documents by viewModel.deletedManagedDocuments.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    SettingsPage("Papierkorb", "Gelöschte Dokumente", onBack, "document_trash", left = {
        Ui2Notice("Die Dateien bleiben gespeichert. Wiederherstellen bringt ein Dokument an seinen alten Platz zurück.", Ui2Tone.Neutral, Icons.Outlined.Info, "document_trash_hint")
        message?.let { Ui2Notice(it, Ui2Tone.Neutral, Icons.Outlined.Info, "document_trash_message") }
        Ui2Card(Modifier.testTag("document_trash_list")) {
            if (documents.isEmpty()) Ui2ListRow("Der Papierkorb ist leer", icon = Icons.Outlined.DeleteOutline, tone = Ui2Tone.Neutral)
            documents.forEachIndexed { index, document ->
                if (index > 0) Ui2RowDivider()
                DocumentTrashRow(document, properties.firstOrNull { it.propertyId == document.propertyId }) {
                    viewModel.restoreDocument(document.documentId) { message = it ?: "„${document.title.ifBlank { "Dokument" }}“ ist wieder da." }
                }
            }
        }
    })
}

@Composable
private fun DocumentTrashRow(document: ManagedDocument, property: PropertyMetadata?, onRestore: () -> Unit) {
    val deleted = DocumentTrash.deletedAt(document)?.take(10)?.let(DateFormatUtils::safeFormat).orEmpty()
    Column(Modifier.testTag("document_trash_${document.documentId}")) {
        Ui2ListRow(documentDisplayTitle(document, property), subtitle = listOf(documentTypeLabel(document), property?.let { it.name.ifBlank { it.adresse } }.orEmpty(),
            if (deleted.isBlank()) "" else "gelöscht am $deleted").filter(String::isNotBlank).joinToString(" · "), icon = Icons.Outlined.Description, tone = Ui2Tone.Neutral)
        TextButton(onRestore, Modifier.align(Alignment.End).testTag("document_restore_${document.documentId}")) { Text("Wiederherstellen") }
    }
}
