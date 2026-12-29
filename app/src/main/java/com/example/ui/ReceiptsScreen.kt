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
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.belege.BelegPruefung
import com.example.app.belege.BelegSortierung
import com.example.app.belege.Belegliste
import com.example.app.belege.Belegmonat
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import java.time.format.DateTimeFormatter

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
 * Belege nach Vorlage: Suche, Status, Reihenfolge und Liste nach Monaten. Auf dem Tablet stehen rechts die Details des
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
    val propertyNames = remember(properties) { properties.associate { it.propertyId to it.name } }

    var view by rememberSaveable { mutableStateOf(ReceiptView.LIST) }
    var sort by rememberSaveable { mutableStateOf(BelegSortierung.NEUESTE) }
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var aiOpen by rememberSaveable { mutableStateOf(false) }
    var previewId by rememberSaveable { mutableStateOf<Int?>(null) }
    var editId by rememberSaveable { mutableStateOf<Int?>(null) }
    var zoom by remember { mutableStateOf<Bitmap?>(null) }
    var toDelete by remember { mutableStateOf<Receipt?>(null) }
    var recycleBin by rememberSaveable { mutableStateOf(false) }
    val months = remember(found, status, sort) { Belegliste.monate(found.filter(status::matches), sort) }
    val shown = remember(months) { months.flatMap { it.belege } }

    zoom?.let { FullScreenReceiptPreviewDialog(it) { zoom = null } }
    toDelete?.let { pending ->
        ReceiptDeleteDialog(pending, bankLinks, { toDelete = null }) { toDelete = null; viewModel.deleteReceipt(pending.id) }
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
    // Bearbeitet wird auch auf dem Tablet auf einer eigenen Seite: Ein Tipp in die Liste darf keine Eingaben verwerfen.
    editId?.let { id -> ReceiptDetailScreen(viewModel, id, { editId = null }, startEditing = true); return }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val split = rail && usesTwoColumns(maxWidth.value, scale) && view == ReceiptView.LIST && allReceipts.isNotEmpty()
        val preview = if (split) shown.firstOrNull { it.id == previewId } ?: shown.firstOrNull() else null
        val noHit: @Composable () -> Unit = {
            Ui2EmptyState(Icons.Outlined.Search, "Kein Treffer für diesen Filter",
                receiptNoHitText(query, status, category, aiSearch.result != null), "Filter zurücksetzen",
                viewModel::resetReceiptFilters, Modifier.testTag("receipts_no_hit"))
        }
        val list: @Composable (Modifier, Int) -> Unit = { modifier, gridColumns ->
            LazyColumn(modifier.testTag(view.tag), state = listState, contentPadding = PaddingValues(start = margin, end = margin, bottom = margin)) {
                block("head") {
                    ReceiptsHeader(shown, filterOpen, filtered = category != null || view != ReceiptView.LIST, { filterOpen = !filterOpen }) { recycleBin = true }
                }
                if (filterOpen) block("filter") {
                    Ui2Card(Modifier.testTag("receipts_filter_panel")) {
                        Text("Ansicht", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Ui2SegmentedControl(ReceiptView.entries.map { it.label }, view.ordinal, { view = ReceiptView.entries[it] })
                        Ui2Dropdown("Kategorie", receiptCategoryFilters.firstOrNull { it.second == category }, receiptCategoryFilters, { it.first },
                            "receipts_category", Ui2MenuIcons.category) { viewModel.setCategoryFilter(it.second) }
                        if (shown.isNotEmpty()) ReceiptsSummary(shown)
                        UserDocumentExportControl(viewModel, shown.map { it.id })
                    }
                }
                block("search") { ReceiptSearchField(query, viewModel::setSearchQuery) { aiOpen = !aiOpen } }
                // Eine laufende Suche, ihre Antwort und Fehler bleiben immer sichtbar.
                if (aiOpen || aiSearch.isLoading || aiSearch.result != null || aiSearch.error != null)
                    block("ai") { KiAnschluss.modul?.Belegsuche(viewModel, aiOpen) { aiOpen = !aiOpen } }
                block("status") { ReceiptFilterRow(status, found, sort, viewModel::setReceiptReviewFilter) { sort = it } }
                if (allReceipts.isEmpty()) item(key = "empty") {
                    Ui2EmptyState(Icons.Outlined.Description, "Noch keine Belege",
                        "Scanne deinen ersten Beleg oder lade eine Datei hoch.", "Beleg scannen",
                        { viewModel.setScreen(AppScreen.ADD_RECEIPT) }, Modifier.testTag("receipts_empty"))
                } else {
                    if (view == ReceiptView.TABLE) block("categories") { ReceiptCategorySums(allReceipts) }
                    if (shown.isEmpty()) { if (!split) item(key = "nohit") { noHit() } }
                    else when (view) {
                        ReceiptView.LIST -> months.forEach { month ->
                            item(key = "month-${month.monat}", contentType = "month") { ReceiptMonthHeader(month) }
                            itemsIndexed(month.belege, key = { _, it -> it.id }, contentType = { _, _ -> "receipt" }) { index, receipt ->
                                ReceiptRowItem(receipt, { if (split) previewId = receipt.id else open(receipt) }, propertyNames[receipt.propertyId].orEmpty(),
                                    first = index == 0, last = index == month.belege.lastIndex, { zoom = it }, assignments.isAssigned(receipt), selected = receipt.id == preview?.id)
                            }
                        }
                        ReceiptView.GRID -> items(shown.chunked(gridColumns), key = { "grid-${it.first().id}" }) { group ->
                            Row(Modifier.padding(bottom = Ui2.spacing).height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                                group.forEach { receipt ->
                                    ReceiptGridCard(receipt, { open(receipt) }, { toDelete = receipt }, { zoom = it },
                                        Modifier.weight(1f).fillMaxHeight(), assignments.isAssigned(receipt))
                                }
                                repeat(gridColumns - group.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        ReceiptView.TABLE -> receiptTable(shown, sort == BelegSortierung.AELTESTE,
                            { sort = if (sort == BelegSortierung.NEUESTE) BelegSortierung.AELTESTE else BelegSortierung.NEUESTE }, tableScroll,
                            assignments::isAssigned, ::open, viewModel::syncReceiptManually)
                    }
                }
            }
        }
        if (split) Row(Modifier.fillMaxSize()) {
            list(Modifier.width((this@BoxWithConstraints.maxWidth * .4f).coerceIn(340.dp, 460.dp)).fillMaxHeight(), 2)
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxHeight().testTag("receipt_preview")) {
                if (preview == null) Box(Modifier.padding(horizontal = margin)) { noHit() }
                else key(preview.id) {
                    ReceiptDetailPane(viewModel, preview.id, { editId = preview.id }) { viewModel.openReceiptReview(preview.id, AppScreen.RECEIPTS_LIST) }
                }
            }
        } else list(Modifier.fillMaxSize(), (maxWidth.value / (170f * scale)).toInt().coerceIn(1, 5))
    }
}

/** Baustein über der Liste mit Abstand nach unten; die Belegzeilen selbst liegen ohne Lücke aneinander. */
private fun LazyListScope.block(key: String, content: @Composable () -> Unit) =
    item(key = key) { Box(Modifier.padding(bottom = Ui2.spacing)) { content() } }

@Composable
private fun ReceiptsHeader(shown: List<Receipt>, filterOpen: Boolean, filtered: Boolean, onFilter: () -> Unit, onRecycleBin: () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Belege", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
            val review = shown.count(BelegPruefung::istZuPruefen)
            Text((if (shown.size == 1) "1 Beleg" else "${shown.size} Belege") + if (review > 0) " · $review zu prüfen" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Ui2IconButton(Icons.Outlined.DeleteOutline, "Papierkorb", Modifier.testTag("list_open_recycle_bin_button"), onClick = onRecycleBin)
        Ui2IconButton(Icons.Outlined.Tune, if (filtered) "Filter und Ansicht, geändert" else "Filter und Ansicht",
            Modifier.testTag("receipts_filter").semantics { stateDescription = if (filterOpen) "aufgeklappt" else "zugeklappt" },
            active = filterOpen || filtered, onClick = onFilter)
    }
}

@Composable
private fun ReceiptSearchField(query: String, onQuery: (String) -> Unit, onAi: () -> Unit) = OutlinedTextField(
    query, onQuery, Modifier.fillMaxWidth().testTag("search_field"),
    placeholder = { Text("Belege suchen …") },
    leadingIcon = { Icon(Icons.Outlined.Search, null) },
    trailingIcon = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (query.isNotEmpty()) IconButton({ onQuery("") }) { Icon(Icons.Default.Clear, "Suche leeren") }
            if (KiAnschluss.vorhanden) TextButton(onAi, Modifier.testTag("receipts_ai").semantics { contentDescription = "Mit KI suchen" },
                colors = ButtonDefaults.textButtonColors(contentColor = Ui2Tone.Ai.colors.content), contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("KI")
            }
        }
    },
    singleLine = true, shape = Ui2.controlShape,
    colors = OutlinedTextFieldDefaults.colors(
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface)
)

/** Status und Reihenfolge nebeneinander, solange beide Texte hineinpassen; aufgeklappt wird darunter in voller Breite. */
@Composable
private fun ReceiptFilterRow(status: ReceiptReviewFilter, receipts: List<Receipt>, sort: BelegSortierung,
    onStatus: (ReceiptReviewFilter) -> Unit, onSort: (BelegSortierung) -> Unit) = BoxWithConstraints {
    val statusMenu = rememberUi2Menu(); val sortMenu = rememberUi2Menu()
    val statusTitle = if (status == ReceiptReviewFilter.ALL) "Alle Status" else status.label
    val statuses = ReceiptReviewFilter.entries.map { entry ->
        val (icon, tone) = when (entry) {
            ReceiptReviewFilter.ALL -> Icons.AutoMirrored.Outlined.List to Ui2Tone.Neutral
            ReceiptReviewFilter.REVIEW -> Icons.Outlined.Flag to Ui2Tone.Warning
            ReceiptReviewFilter.CONFIRMED -> Icons.Outlined.CheckCircle to Ui2Tone.Success
        }
        Ui2Option(entry, entry.label, icon, tone, count = receipts.count(entry::matches))
    }
    val sorts = BelegSortierung.entries.map {
        Ui2Option(it, it.label, if (it == BelegSortierung.NEUESTE) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward)
    }
    val chooseStatus = { it: ReceiptReviewFilter -> statusMenu.close(); onStatus(it) }
    val chooseSort = { it: BelegSortierung -> sortMenu.close(); onSort(it) }
    Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        if (this@BoxWithConstraints.maxWidth.value >= 280f * LocalDensity.current.fontScale) {
            Row(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                Ui2ChoiceCard(statusMenu.open, Modifier.weight(.46f)) {
                    Ui2ChoiceHeader(Icons.Default.FilterList, statusTitle, STATUS, "Status wählen", statusMenu.open, onToggle = statusMenu::toggle)
                }
                Ui2ChoiceCard(sortMenu.open, Modifier.weight(.54f)) {
                    Ui2ChoiceHeader(Icons.Default.SwapVert, sort.label, SORT, "Belege sortieren", sortMenu.open, onToggle = sortMenu::toggle)
                }
            }
            if (statusMenu.open) Ui2ChoiceCard(true) { Ui2ChoiceList(statuses, status, STATUS, chooseStatus) }
            if (sortMenu.open) Ui2ChoiceCard(true) { Ui2ChoiceList(sorts, sort, SORT, chooseSort) }
        } else {
            Ui2ChoiceField(Icons.Default.FilterList, statusTitle, STATUS, "Status wählen", statuses, status, statusMenu.open, statusMenu::toggle, onSelect = chooseStatus)
            Ui2ChoiceField(Icons.Default.SwapVert, sort.label, SORT, "Belege sortieren", sorts, sort, sortMenu.open, sortMenu::toggle, onSelect = chooseSort)
        }
    }
}

private const val STATUS = "receipts_status"
private const val SORT = "receipts_sort"

@Composable
private fun ReceiptsSummary(receipts: List<Receipt>) = Text(
    "${if (receipts.size == 1) "1 Beleg" else "${receipts.size} Belege"} · ${receipts.count { it.imageUrl.isNotEmpty() }} Scans · Gesamt " +
        NumberFormatter.format(receipts.sumOf { it.bruttobetrag }),
    Modifier.testTag("receipts_summary"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Monat und Summe seiner gezeigten Belege; die Zeilen darunter bilden zusammen eine Karte. */
@Composable
private fun ReceiptMonthHeader(month: Belegmonat) = Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp)) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(month.titel, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = muted)
    Text(NumberFormatter.format(month.summe), style = MaterialTheme.typography.titleSmall, color = muted)
}

@Composable
internal fun ReceiptReviewBadge(receipt: Receipt) =
    if (BelegPruefung.istZuPruefen(receipt)) Ui2Badge("Zu prüfen", Ui2Tone.Warning) else Ui2Badge("Bestätigt", Ui2Tone.Success)

private fun receiptPlace(receipt: Receipt): String = when {
    receipt.mieter.isNotBlank() -> "Mieter: ${receipt.mieter}"
    receipt.wohneinheit.isNotBlank() && receipt.wohneinheit != "Gesamtobjekt / Allgemein" -> receipt.wohneinheit
    else -> ""
}

private val dayMonth = DateTimeFormatter.ofPattern("dd.MM.")

/** Belegzeile. Der Betrag ist immer vollständig, gekürzt wird nur der Text daneben. */
@Composable
internal fun ReceiptRowItem(
    receipt: Receipt,
    onItemClick: () -> Unit,
    propertyName: String = "",
    first: Boolean = true,
    last: Boolean = true,
    onZoomClick: ((Bitmap) -> Unit)? = null,
    isBankAssigned: Boolean = false,
    selected: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val corner = CornerSize(Ui2.cardRadius); val flat = CornerSize(0.dp)
    val large = LocalDensity.current.fontScale > 1.3f
    val amount = @Composable {
        Text(NumberFormatter.format(receipt.bruttobetrag), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
    Surface(
        // Ab der zweiten Zeile liegt der obere Rand auf dem unteren der Zeile davor; so entsteht genau eine Trennlinie.
        onItemClick, Modifier.fillMaxWidth().then(if (first) Modifier else Modifier.overlapTop()).testTag("receipt_item_${receipt.id}")
            .then(if (selected) Modifier.semantics { this.selected = true } else Modifier),
        shape = RoundedCornerShape(if (first) corner else flat, if (first) corner else flat, if (last) corner else flat, if (last) corner else flat),
        color = if (selected) Ui2Tone.Info.colors.container else colors.surface, contentColor = colors.onSurface, border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Row(Modifier.padding(horizontal = Ui2.padding, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val bilder = LocalDarstellung.current
            if (bilder.belegvorschauen) ReceiptThumbnailBox(receipt.imageUrl, receipt,
                Modifier.size(40.dp * bilder.groesse.faktor, 54.dp * bilder.groesse.faktor).testTag("receipt_thumbnail_${receipt.id}"), compact = true, onZoomClick = onZoomClick)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(receipt.aussteller.ifBlank { "Unbekannter Aussteller" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val category = receipt.unterkategorie.ifBlank { receipt.hauptkategorie }.ifBlank { receipt.beschreibung }
                listOf(category, propertyName).filter { it.isNotBlank() }.joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ReceiptDateLine(receipt, isBankAssigned)
                if (large) { amount(); ReceiptReviewBadge(receipt) }
            }
            if (!large) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) { amount(); ReceiptReviewBadge(receipt) }
        }
    }
}

/** Tag, Einheit oder Mieter und ob eine Bankbuchung verbunden ist; gekürzt wird nur der mittlere Teil. */
@Composable
private fun ReceiptDateLine(receipt: Receipt, assigned: Boolean) = Row(verticalAlignment = Alignment.CenterVertically) {
    val style = MaterialTheme.typography.bodySmall; val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val day = Belegliste.datum(receipt)?.format(dayMonth) ?: receipt.datum.ifBlank { "Ohne Datum" }
    Text(listOf(day, receiptPlace(receipt)).filter { it.isNotBlank() }.joinToString(" · "), Modifier.weight(1f, fill = false), style = style, color = muted,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (assigned) {
        Text(" · ", style = style, color = muted)
        Text("Bankbuchung", style = style, color = muted, maxLines = 1, softWrap = false)
        Icon(Icons.Default.Check, "zugeordnet", Modifier.padding(start = 3.dp).size(14.dp), tint = Ui2Tone.Success.colors.content)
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
                if (isBankAssigned) ReceiptAssignmentBadge()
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
    itemsIndexed(receipts, key = { _, it -> "table-${it.id}" }) { index, receipt ->
        val scale = LocalDensity.current.fontScale
        fun width(column: Int) = Modifier.width((receiptTableColumns[column].second * scale).dp).padding(end = 8.dp)
        Row(Modifier.horizontalScroll(scroll).clickable { onOpen(receipt) }.testTag("receipt_table_${receipt.id}")
            .background(if (index % 2 == 0) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.background)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val small = MaterialTheme.typography.bodySmall
            Text(DateFormatUtils.safeFormat(receipt.datum), width(0), style = small)
            Column(width(1), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(receipt.aussteller, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (assigned(receipt)) ReceiptAssignmentBadge()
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
