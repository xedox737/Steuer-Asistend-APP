package com.example.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.belege.BelegPruefung
import com.example.data.Receipt
import com.example.util.DateFormatUtils

internal enum class ReceiptReviewFilter(val label: String) {
    ALL("Alle"), REVIEW("Zu prüfen"), CONFIRMED("Bestätigt");

    fun matches(receipt: Receipt): Boolean = this == ALL || BelegPruefung.istZuPruefen(receipt) == (this == REVIEW)
}

/** Anzeigename und gespeicherte Hauptkategorie. */
internal val receiptCategoryFilters: List<Pair<String, String?>> = listOf(
    "Alle Kategorien" to null,
    "Anschaffung" to "Anschaffungskosten",
    "Finanzierung" to "Finanzierung, Kredite & Versicherungen",
    "Renovierung" to "Renovierungs- / Reparaturkosten & Investitionen",
    "Betriebskosten" to "Betriebs- / Nebenkosten",
    "Miete & Kaution" to "Miete, Nebenkosten & Kaution",
    "Sonst. Ausgaben" to "Sonstige Ausgaben",
    "Sonst. Einnahmen" to "Sonstige Einnahmen"
)

/** Erklärt, warum die Liste leer ist, und sagt immer dazu, dass nichts verloren ging. */
internal fun receiptNoHitText(query: String, status: ReceiptReviewFilter, category: String?, ai: Boolean): String {
    val categoryLabel = receiptCategoryFilters.firstOrNull { category != null && it.second == category }?.first ?: category
    val places = listOfNotNull(status.label.takeIf { status != ReceiptReviewFilter.ALL }, categoryLabel).joinToString(" und ") { "„$it“" }
    val subject = listOfNotNull(query.trim().takeIf { it.isNotEmpty() }?.let { "Für „$it“" }, places.takeIf { it.isNotEmpty() }?.let { "unter $it" })
        .joinToString(" ").replaceFirstChar { it.uppercase() }.ifEmpty { if (ai) "Für die KI-Suche" else "Für diese Auswahl" }
    return "$subject gibt es keinen Beleg. Deine Belege sind weiterhin vorhanden."
}

private enum class ReceiptView(val label: String, val tag: String) {
    LIST("Liste", "receipts_list"), GRID("Raster", "receipts_grid"), TABLE("Tabelle", "receipts_table")
}

/**
 * Belege nach Vorlage: Suche, Prüfstand, Filter und Liste. Auf dem Tablet steht rechts eine Vorschau des
 * gewählten Belegs, auf dem Handy öffnet ein Tipp direkt den Beleg.
 */
@Composable
fun ReceiptsListScreen(viewModel: ReceiptViewModel) {
    val allReceipts by viewModel.receipts.collectAsStateWithLifecycle()
    val found by viewModel.filteredReceipts.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val category by viewModel.selectedCategoryFilter.collectAsStateWithLifecycle()
    val status by viewModel.receiptReviewFilter.collectAsStateWithLifecycle()
    val aiSearch by viewModel.aiSearchState.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val bankLinks by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val assignments = remember(bankLinks) { ReceiptBankAssignmentIndex(bankLinks) }
    val shown = remember(found, status) { found.filter(status::matches) }

    var view by rememberSaveable { mutableStateOf(ReceiptView.LIST) }
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var aiOpen by rememberSaveable { mutableStateOf(false) }
    var ascending by rememberSaveable { mutableStateOf(false) }
    var previewId by rememberSaveable { mutableStateOf<Int?>(null) }
    var zoom by remember { mutableStateOf<Bitmap?>(null) }
    var toDelete by remember { mutableStateOf<Receipt?>(null) }
    var recycleBin by rememberSaveable { mutableStateOf(false) }

    zoom?.let { FullScreenReceiptPreviewDialog(it) { zoom = null } }
    toDelete?.let { pending ->
        ReceiptDeleteConfirmationDialog({ toDelete = null }) { toDelete = null; viewModel.deleteReceipt(pending.id) }
    }

    fun open(receipt: Receipt) {
        if (BelegPruefung.istZuPruefen(receipt)) viewModel.openReceiptReview(receipt.id, AppScreen.RECEIPTS_LIST)
        else viewModel.openReceiptDetail(receipt.id, AppScreen.RECEIPTS_LIST)
    }

    val window = LocalConfiguration.current
    val scale = LocalDensity.current.fontScale
    val rail = usesNavigationRail(window.screenWidthDp, window.screenHeightDp)
    val margin = if (rail) Ui2.screenPaddingTablet else Ui2.screenPadding
    val listState = rememberLazyListState()
    val tableScroll = rememberScrollState()
    // Erst nach allen gemerkten Werten, damit Filter und Scrollstand beim Zurückkehren erhalten bleiben.
    if (recycleBin) { RecycleBinScreen(viewModel) { recycleBin = false }; return }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val split = rail && usesTwoColumns(maxWidth.value, scale) && view == ReceiptView.LIST && allReceipts.isNotEmpty()
        val preview = if (split) shown.firstOrNull { it.id == previewId } ?: shown.firstOrNull() else null
        val noHit: @Composable () -> Unit = {
            Ui2EmptyState(Icons.Outlined.Search, "Kein Treffer für diesen Filter",
                receiptNoHitText(query, status, category, aiSearch.result != null), "Filter zurücksetzen",
                viewModel::resetReceiptFilters, Modifier.testTag("receipts_no_hit"))
        }
        val list: @Composable (Modifier, Int) -> Unit = { modifier, gridColumns ->
            LazyColumn(modifier.testTag(view.tag), state = listState,
                contentPadding = PaddingValues(start = margin, end = margin, bottom = if (rail) margin else 88.dp),
                verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                item(key = "head") {
                    ReceiptsHeader(onScan = if (rail) ({ viewModel.setScreen(AppScreen.ADD_RECEIPT) }) else null) { recycleBin = true }
                }
                item(key = "search") { ReceiptSearchField(query, viewModel::setSearchQuery) }
                item(key = "status") {
                    ReceiptStatusRow(status, found, counts = rail, filterOpen, activeFilters = if (category == null) 0 else 1,
                        onStatus = viewModel::setReceiptReviewFilter) { filterOpen = !filterOpen }
                }
                if (filterOpen) item(key = "filter") {
                    Ui2Card(Modifier.testTag("receipts_filter_panel")) {
                        Text("Ansicht", style = MaterialTheme.typography.titleSmall)
                        Ui2SegmentedControl(ReceiptView.entries.map { it.label }, view.ordinal, { view = ReceiptView.entries[it] })
                        Text("Kategorie", style = MaterialTheme.typography.titleSmall)
                        ReceiptCategoryChoices(category, viewModel::setCategoryFilter)
                        UserDocumentExportControl(viewModel, shown.map { it.id })
                    }
                }
                item(key = "ai") { AiSearchCard(viewModel, aiOpen) { aiOpen = !aiOpen } }
                if (allReceipts.isEmpty()) item(key = "empty") {
                    Ui2EmptyState(Icons.Outlined.Description, "Noch keine Belege",
                        "Scanne deinen ersten Beleg oder lade eine Datei hoch.", "Beleg scannen",
                        { viewModel.setScreen(AppScreen.ADD_RECEIPT) }, Modifier.testTag("receipts_empty"))
                } else {
                    if (shown.isNotEmpty()) item(key = "sum") { ReceiptsSummary(shown) }
                    if (view == ReceiptView.TABLE) item(key = "categories") { ReceiptCategorySums(allReceipts) }
                    if (shown.isEmpty()) { if (!split) item(key = "nohit") { noHit() } }
                    else when (view) {
                        ReceiptView.LIST -> items(shown, key = { it.id }) { receipt ->
                            ReceiptRowItem(receipt, { if (split) previewId = receipt.id else open(receipt) }, { toDelete = receipt },
                                { zoom = it }, assignments.isAssigned(receipt), selected = receipt.id == preview?.id)
                        }
                        ReceiptView.GRID -> items(shown.chunked(gridColumns), key = { "grid-${it.first().id}" }) { group ->
                            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                                group.forEach { receipt ->
                                    ReceiptGridCard(receipt, { open(receipt) }, { toDelete = receipt }, { zoom = it },
                                        Modifier.weight(1f).fillMaxHeight(), assignments.isAssigned(receipt))
                                }
                                repeat(gridColumns - group.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        ReceiptView.TABLE -> receiptTable(shown, ascending, { ascending = !ascending }, tableScroll,
                            assignments::isAssigned, ::open, viewModel::syncReceiptManually)
                    }
                }
            }
        }
        if (split) Row(Modifier.fillMaxSize()) {
            list(Modifier.width((this@BoxWithConstraints.maxWidth * .4f).coerceIn(340.dp, 460.dp)).fillMaxHeight(), 2)
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 20.dp)) {
                if (preview == null) noHit()
                else ReceiptPreviewPane(preview, properties.firstOrNull { it.propertyId == preview.propertyId }?.name,
                    assignments.isAssigned(preview), { zoom = it }) { open(preview) }
            }
        } else {
            list(Modifier.fillMaxSize(), (maxWidth.value / (170f * scale)).toInt().coerceIn(1, 5))
            if (!rail) FloatingActionButton({ viewModel.setScreen(AppScreen.ADD_RECEIPT) },
                Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("receipts_scan"), shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                Icon(Icons.Default.Add, "Beleg scannen")
            }
        }
    }
}

@Composable
private fun ReceiptsHeader(onScan: (() -> Unit)?, onRecycleBin: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Belege", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground)
        IconButton(onRecycleBin, Modifier.size(48.dp).testTag("list_open_recycle_bin_button")) {
            Icon(Icons.Outlined.DeleteOutline, "Papierkorb", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        onScan?.let { Ui2PrimaryButton("Beleg scannen", it, Modifier.testTag("receipts_scan"), icon = Icons.Default.Add) }
    }
}

@Composable
private fun ReceiptSearchField(query: String, onQuery: (String) -> Unit) = OutlinedTextField(
    query, onQuery, Modifier.fillMaxWidth().testTag("search_field"),
    placeholder = { Text("Belege suchen") },
    leadingIcon = { Icon(Icons.Outlined.Search, null) },
    trailingIcon = if (query.isEmpty()) null else ({ IconButton({ onQuery("") }) { Icon(Icons.Default.Clear, "Suche leeren") } }),
    singleLine = true, shape = Ui2.controlShape,
    colors = OutlinedTextFieldDefaults.colors(
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface)
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReceiptStatusRow(status: ReceiptReviewFilter, receipts: List<Receipt>, counts: Boolean, filterOpen: Boolean,
    activeFilters: Int, onStatus: (ReceiptReviewFilter) -> Unit, onFilter: () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ReceiptReviewFilter.entries.forEach { entry ->
                Ui2Choice(if (counts) "${entry.label} (${receipts.count(entry::matches)})" else entry.label, entry == status,
                    Modifier.testTag("receipts_status_${entry.name}"), horizontalPadding = 11.dp) { onStatus(entry) }
            }
        }
        Spacer(Modifier.weight(1f))
        Surface(onFilter, Modifier.heightIn(min = 48.dp).testTag("receipts_filter")
            .semantics { stateDescription = if (filterOpen) "aufgeklappt" else "zugeklappt" },
            shape = Ui2.controlShape, color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, if (filterOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp))
                Text(if (activeFilters > 0) "Filter ($activeFilters)" else "Filter", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReceiptCategoryChoices(selected: String?, onSelect: (String?) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        receiptCategoryFilters.forEach { (label, value) ->
            Ui2Choice(label, value == selected, horizontalPadding = 12.dp) { onSelect(value) }
        }
    }
}

@Composable
private fun ReceiptsSummary(receipts: List<Receipt>) = Text(
    "${if (receipts.size == 1) "1 Beleg" else "${receipts.size} Belege"} · ${receipts.count { it.imageUrl.isNotEmpty() }} Scans · Gesamt " +
        NumberFormatter.format(receipts.sumOf { it.bruttobetrag }),
    Modifier.testTag("receipts_summary"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun ReceiptReviewBadge(receipt: Receipt) =
    if (BelegPruefung.istZuPruefen(receipt)) Ui2Badge("Zu prüfen", Ui2Tone.Warning) else Ui2Badge("Bestätigt", Ui2Tone.Success)

private fun receiptPlace(receipt: Receipt): String = when {
    receipt.mieter.isNotBlank() -> "Mieter: ${receipt.mieter}"
    receipt.wohneinheit.isNotBlank() && receipt.wohneinheit != "Gesamtobjekt / Allgemein" -> receipt.wohneinheit
    else -> ""
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReceiptRowItem(
    receipt: Receipt,
    onItemClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onZoomClick: ((Bitmap) -> Unit)? = null,
    isBankAssigned: Boolean = false,
    selected: Boolean = false
) {
    Surface(
        onItemClick, Modifier.fillMaxWidth().testTag("receipt_item_${receipt.id}").then(if (selected) Modifier.semantics { this.selected = true } else Modifier),
        shape = Ui2.shape, contentColor = MaterialTheme.colorScheme.onSurface,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .45f) else MaterialTheme.colorScheme.surface,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val bilder = LocalDarstellung.current
            if (bilder.belegvorschauen) ReceiptThumbnailBox(receipt.imageUrl, receipt, Modifier.size(56.dp * bilder.groesse.faktor, 72.dp * bilder.groesse.faktor).testTag("receipt_thumbnail_${receipt.id}"), compact = true, onZoomClick = onZoomClick)
            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(receipt.aussteller.ifBlank { "Unbekannter Aussteller" }, style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(NumberFormatter.format(receipt.bruttobetrag), style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ReceiptReviewBadge(receipt)
                    if (isBankAssigned) ReceiptAssignmentBadge(assigned = true)
                }
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Text("${DateFormatUtils.safeFormat(receipt.datum)} · ${receipt.hauptkategorie}", style = MaterialTheme.typography.bodySmall,
                    color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                listOf(receiptPlace(receipt), receipt.beschreibung.ifEmpty { receipt.unterkategorie }).filter { it.isNotBlank() }.forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onDeleteClick, Modifier.size(48.dp).testTag("delete_receipt_${receipt.id}")) {
                Icon(Icons.Outlined.DeleteOutline, "Löschen", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun ReceiptGridCard(
    receipt: Receipt,
    onItemClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onZoomClick: (Bitmap) -> Unit,
    modifier: Modifier = Modifier,
    isBankAssigned: Boolean = false
) {
    Surface(onItemClick, modifier.fillMaxWidth().testTag("receipt_grid_item_${receipt.id}"), shape = Ui2.shape,
        color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column {
            val bilder = LocalDarstellung.current
            if (bilder.belegvorschauen) Box(Modifier.fillMaxWidth().height(96.dp * bilder.groesse.faktor).background(MaterialTheme.colorScheme.surfaceVariant).padding(5.dp)) {
                ReceiptThumbnailBox(receipt.imageUrl, receipt, Modifier.fillMaxSize(), onZoomClick = onZoomClick)
            }
            Column(Modifier.padding(start = 10.dp, top = 8.dp, end = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Text(receipt.aussteller.ifEmpty { "Unbekannter Aussteller" }, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(NumberFormatter.format(receipt.bruttobetrag), style = MaterialTheme.typography.bodyMedium)
                ReceiptReviewBadge(receipt)
                if (isBankAssigned) ReceiptAssignmentBadge(assigned = true)
                listOf(DateFormatUtils.safeFormat(receipt.datum), receipt.hauptkategorie,
                    receipt.beschreibung.ifEmpty { receipt.unterkategorie }, receiptPlace(receipt)).filter { it.isNotBlank() }.forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.align(Alignment.End)) {
                IconButton(onItemClick, Modifier.size(48.dp).testTag("preview_receipt_${receipt.id}")) {
                    Icon(Icons.Outlined.Info, "Details", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.tertiary)
                }
                IconButton(onDeleteClick, Modifier.size(48.dp).testTag("delete_receipt_${receipt.id}")) {
                    Icon(Icons.Outlined.DeleteOutline, "Löschen", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Kurzfassung des gewählten Belegs neben der Liste (Tablet). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReceiptPreviewPane(receipt: Receipt, propertyName: String?, assigned: Boolean, onZoom: (Bitmap) -> Unit, onOpen: () -> Unit) {
    Column(Modifier.fillMaxSize().testTag("receipt_preview").verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(unitHeroBrush).padding(20.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.padding(end = 12.dp)) {
                Text(DateFormatUtils.safeFormat(receipt.datum), style = MaterialTheme.typography.bodySmall, color = Color.White)
                Text(receipt.aussteller.ifBlank { "Unbekannter Aussteller" }, Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Text(NumberFormatter.format(receipt.bruttobetrag), style = MaterialTheme.typography.headlineSmall, color = Color.White)
            }
            Box(Modifier.align(Alignment.CenterVertically)) { ReceiptReviewBadge(receipt) }
        }
        val image: @Composable ColumnScope.() -> Unit = {
            Ui2Card { ReceiptThumbnailBox(receipt.imageUrl, receipt, Modifier.fillMaxWidth().height(260.dp), onZoomClick = onZoom) }
        }
        val facts: @Composable ColumnScope.() -> Unit = {
            Ui2Section("Angaben") {
                listOf(
                    "Immobilie" to (propertyName ?: "Nicht zugeordnet"),
                    "Einheit" to receipt.wohneinheit.ifBlank { "Gesamtobjekt / Allgemein" },
                    "Kategorie" to receipt.unterkategorie.ifBlank { receipt.hauptkategorie }.ifBlank { "Fehlt" },
                    "Zahlungsart" to receipt.zahlungsart.ifBlank { "Unbekannt" },
                    "Buchung" to if (assigned) "Zugeordnet" else "Offen"
                ).forEach { (label, value) -> Ui2FactRow(label, value) }
            }
            Ui2PrimaryButton(if (BelegPruefung.istZuPruefen(receipt)) "Beleg prüfen und bearbeiten" else "Beleg öffnen", onOpen,
                Modifier.fillMaxWidth().testTag("receipt_preview_open"))
        }
        BoxWithConstraints {
            if (maxWidth.value >= 480f * LocalDensity.current.fontScale) Ui2Columns(image, facts)
            else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { image(); facts() }
        }
    }
}

@Composable
private fun ReceiptCategorySums(receipts: List<Receipt>) {
    val sums = remember(receipts) {
        receipts.groupBy { it.hauptkategorie }.map { (name, list) -> name to list.sumOf { it.bruttobetrag } }.sortedByDescending { it.second }
    }
    Ui2Section("Summe pro Hauptkategorie") { sums.forEach { (name, total) -> Ui2FactRow(name, NumberFormatter.format(total)) } }
}

private val receiptTableColumns = listOf("Datum" to 105, "Aussteller" to 150, "Hauptkategorie" to 180, "Konto" to 80,
    "Beschreibung" to 180, "Betrag (Brutto)" to 120, "Archiv" to 104)

/** Tabelle nach Datum; alle Zeilen teilen sich [scroll] und bewegen sich gemeinsam seitwärts. */
private fun LazyListScope.receiptTable(receipts: List<Receipt>, ascending: Boolean, onSort: () -> Unit, scroll: ScrollState,
    assigned: (Receipt) -> Boolean, onOpen: (Receipt) -> Unit, onSync: (Receipt) -> Unit) {
    val byDate = compareBy<Receipt>({ it.datum }, { it.uhrzeit })
    val rows = receipts.sortedWith(if (ascending) byDate else byDate.reversed())
    item(key = "table-head") {
        val scale = LocalDensity.current.fontScale
        Column {
            Text("Beleg-Tabelle · Datum ${if (ascending) "aufsteigend" else "absteigend"}", Modifier.padding(bottom = 6.dp),
                style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(scroll).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                receiptTableColumns.forEachIndexed { index, (label, width) ->
                    Row(Modifier.width((width * scale).dp).then(if (index == 0) Modifier.clickable(onClickLabel = "Reihenfolge umkehren", onClick = onSort) else Modifier)
                        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, if (index == 5) Modifier.weight(1f) else Modifier, style = MaterialTheme.typography.labelMedium,
                            textAlign = if (index == 5) TextAlign.End else TextAlign.Start)
                        if (index == 0) Icon(if (ascending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward, "Sortieren", Modifier.size(16.dp))
                    }
                }
            }
        }
    }
    itemsIndexed(rows, key = { _, it -> "table-${it.id}" }) { index, receipt ->
        val scale = LocalDensity.current.fontScale
        fun width(column: Int) = Modifier.width((receiptTableColumns[column].second * scale).dp).padding(end = 8.dp)
        Row(Modifier.horizontalScroll(scroll).clickable { onOpen(receipt) }.testTag("receipt_table_${receipt.id}")
            .background(if (index % 2 == 0) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.background)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val small = MaterialTheme.typography.bodySmall
            Text(DateFormatUtils.safeFormat(receipt.datum), width(0), style = small)
            Column(width(1), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(receipt.aussteller, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (assigned(receipt)) ReceiptAssignmentBadge(assigned = true)
            }
            Text(receipt.hauptkategorie, width(2), style = small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(receipt.kontoNr, width(3), style = small)
            Text(receipt.beschreibung.ifEmpty { "-" }, width(4), style = small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(NumberFormatter.format(receipt.bruttobetrag), width(5), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End)
            Row(width(6), verticalAlignment = Alignment.CenterVertically) { ReceiptSyncCell(receipt) { onSync(receipt) } }
        }
    }
}

@Composable
private fun ReceiptSyncCell(receipt: Receipt, onSync: () -> Unit) {
    var error by remember { mutableStateOf(false) }
    @Composable fun button(icon: ImageVector, label: String, tag: String, tint: Color, onClick: () -> Unit) =
        IconButton(onClick, Modifier.size(48.dp).testTag("${tag}_${receipt.id}")) { Icon(icon, label, Modifier.size(20.dp), tint = tint) }
    val neutral = MaterialTheme.colorScheme.onSurface
    when (receipt.syncStatus) {
        "SYNCED" -> {
            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp), tint = Ui2Tone.Success.colors.content)
            Text("Gesichert", Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelSmall)
        }
        "PENDING" -> button(Icons.Default.Refresh, "Ausstehend, zum Synchronisieren tippen", "sync_pending_button", Ui2Tone.Warning.colors.content, onSync)
        "ERROR" -> {
            button(Icons.Outlined.ErrorOutline, "Fehler anzeigen", "show_sync_error_button", MaterialTheme.colorScheme.error) { error = true }
            button(Icons.Default.Refresh, "Wiederholen", "retry_sync_button", neutral, onSync)
        }
        else -> button(Icons.Default.Refresh, "Prüfung nötig, neu synchronisieren", "retry_review_sync_button", neutral, onSync)
    }
    if (error) AlertDialog({ error = false }, title = { Text("Synchronisationsfehler") },
        text = { Text(receipt.syncError ?: "Unbekannter Synchronisationsfehler.") },
        confirmButton = { TextButton({ error = false }) { Text("Schließen") } })
}
