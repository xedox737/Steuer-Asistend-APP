package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowOutward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tonality
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import com.example.data.BankBatchAction
import com.example.data.BankReconciliationStatus
import com.example.data.BankReviewState
import com.example.data.BankTransaction
import com.example.data.BankTransactionClassification
import com.example.util.DateFormatUtils
import kotlinx.coroutines.delay

private data class BankTransactionVisual(val icon: ImageVector, val tone: Ui2Tone)

private fun bankTransactionVisual(transaction: BankTransaction): BankTransactionVisual = when {
    transaction.classification == BankTransactionClassification.PRIVATE_IGNORED -> BankTransactionVisual(Icons.Outlined.Person, Ui2Tone.Neutral)
    transaction.classification == BankTransactionClassification.TRANSFER -> BankTransactionVisual(Icons.Outlined.SwapHoriz, Ui2Tone.Info)
    transaction.reconciliationStatus == BankReconciliationStatus.PARTIAL -> BankTransactionVisual(Icons.Outlined.Tonality, Ui2Tone.Warning)
    transaction.amount >= 0 -> BankTransactionVisual(Icons.AutoMirrored.Outlined.ArrowForward, Ui2Tone.Success)
    else -> BankTransactionVisual(Icons.Outlined.ArrowOutward, Ui2Tone.Warning)
}

/** Eingänge tragen ein Plus, damit die Richtung nicht nur an der Farbe hängt. */
internal fun bankAmount(transaction: BankTransaction): String =
    (if (transaction.amount > 0) "+" else "") + NumberFormatter.format(transaction.amount)

/** Tagesüberschrift; die Umsätze darunter bilden zusammen eine Karte. */
@Composable
internal fun BankDayHeader(label: String) = Text(label, Modifier.padding(top = 6.dp, bottom = 6.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * Ein Umsatz: Richtung, Gegenpartei, Verwendungszweck, Betrag und Stand. Langes Tippen wählt mehrere aus.
 * Jede Zeile bleibt ein eigener Listeneintrag, damit auch sehr viele Umsätze eines Tages flüssig scrollen.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BankCompactTransactionRow(
    transaction: BankTransaction,
    first: Boolean = true,
    last: Boolean = true,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
) {
    val visual = bankTransactionVisual(transaction)
    val colors = MaterialTheme.colorScheme
    val corner = CornerSize(Ui2.cardRadius); val flat = CornerSize(0.dp)
    val shape = RoundedCornerShape(if (first) corner else flat, if (first) corner else flat, if (last) corner else flat, if (last) corner else flat)
    val title = @Composable { modifier: Modifier ->
        Text(BankCompactUiPolicy.compactTitle(transaction), modifier, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val subtitle = @Composable { modifier: Modifier ->
        Text(BankCompactUiPolicy.compactSubtitle(transaction), modifier, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val amount = @Composable {
        Text(bankAmount(transaction), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
            color = if (transaction.amount >= 0) Ui2Tone.Success.colors.content else colors.onSurface, maxLines = 1, softWrap = false)
    }
    Surface(
        // Ab der zweiten Zeile liegt der obere Rand auf dem unteren der Zeile davor; so entsteht genau eine Trennlinie.
        Modifier.fillMaxWidth().then(if (first) Modifier else Modifier.overlapTop())
            .clip(shape).combinedClickable(onClick = onClick, onLongClickLabel = "Mehrere auswählen", onLongClick = onLongClick)
            .testTag("bank_row_${transaction.transactionId}").semantics { if (selectionMode) this.selected = selected },
        shape = shape, color = if (selected) Ui2Tone.Info.colors.container else colors.surface, contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Row(Modifier.padding(horizontal = Ui2.padding, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            // Das Datum steht nur in der Tagesüberschrift; vorgelesen wird es bei jedem Umsatz.
            val spokenDate = Modifier.size(32.dp).semantics { contentDescription = DateFormatUtils.safeFormat(transaction.bookingDate) }
            if (selectionMode) Box(spokenDate, Alignment.Center) { Checkbox(checked = selected, onCheckedChange = null) }
            else Surface(spokenDate, shape = Ui2.iconShape, color = visual.tone.colors.container, contentColor = visual.tone.colors.content) {
                Box(contentAlignment = Alignment.Center) { Icon(visual.icon, null, Modifier.size(20.dp)) }
            }
            // Der Betrag steht immer ganz da; gekürzt wird nur der Text daneben. Bei großer Schrift steht der Betrag darunter.
            if (LocalDensity.current.fontScale > 1.3f) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                title(Modifier); subtitle(Modifier); amount(); BankPrimaryStatusBadge(transaction)
            } else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { title(Modifier.weight(1f)); amount() }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    subtitle(Modifier.weight(1f)); BankPrimaryStatusBadge(transaction)
                }
            }
        }
    }
}

internal fun Modifier.overlapTop() = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints); val line = 1.dp.roundToPx()
    layout(placeable.width, placeable.height - line) { placeable.place(0, -line) }
}

@Composable
internal fun BankPrimaryStatusBadge(transaction: BankTransaction) {
    when (transaction.classification) {
        BankTransactionClassification.PRIVATE_IGNORED -> Ui2Badge("Privat", Ui2Tone.Neutral)
        BankTransactionClassification.TRANSFER -> Ui2Badge("Umbuchung", Ui2Tone.Info)
        else -> BankStatusBadge(transaction.reconciliationStatus)
    }
    if (transaction.classification == BankTransactionClassification.NORMAL && transaction.reviewState == BankReviewState.DONE)
        Text("Erledigt", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun BankStatusBadge(status: String) = Ui2Badge(BankCompactUiPolicy.statusLabel(status), when (status) {
    BankReconciliationStatus.MATCHED -> Ui2Tone.Success
    BankReconciliationStatus.NO_RECEIPT_REQUIRED -> Ui2Tone.Neutral
    BankReconciliationStatus.REVIEW -> Ui2Tone.Ai
    else -> Ui2Tone.Warning
})

@Composable
internal fun BankImportButton(onImport: () -> Unit) {
    val tone = Ui2Tone.Success.colors
    Button(onImport, Modifier.heightIn(min = 48.dp).testTag("bank_import"), shape = Ui2.controlShape,
        colors = ButtonDefaults.buttonColors(tone.container, tone.content), contentPadding = PaddingValues(horizontal = 12.dp)) {
        Icon(Icons.Default.FileDownload, "Kontoauszug importieren", Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
        Text("Import", style = MaterialTheme.typography.labelLarge)
    }
}

/** Status und Sortierung stehen nebeneinander, solange beide Texte hineinpassen; aufgeklappt wird darunter in voller Breite. */
@Composable
internal fun BankFilterRow(
    filter: BankCompactFilter, counts: BankCompactCounts, sort: BankSort, openMenu: String?, onToggle: (String) -> Unit,
    onFilter: (BankCompactFilter) -> Unit, onSort: (BankSort) -> Unit
) = BoxWithConstraints {
    val filterTitle = if (filter == BankCompactFilter.ALL) "Alle Status" else BankCompactUiPolicy.filterLabel(filter)
    val filters = BankCompactFilter.entries.map { bankFilterOption(it, counts) }
    val sorts = BankSort.entries.map { Ui2Option(it, it.label, if (it == BankSort.NEWEST) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward) }
    val filterOpen = openMenu == BANK_FILTER; val sortOpen = openMenu == BANK_SORT
    Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        if (this@BoxWithConstraints.maxWidth.value >= 280f * LocalDensity.current.fontScale) {
            Row(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                Ui2ChoiceCard(filterOpen, Modifier.weight(.46f)) {
                    Ui2ChoiceHeader(Icons.Default.FilterList, filterTitle, BANK_FILTER, "Status wählen", filterOpen) { onToggle(BANK_FILTER) }
                }
                Ui2ChoiceCard(sortOpen, Modifier.weight(.54f)) {
                    Ui2ChoiceHeader(Icons.Default.SwapVert, sort.label, BANK_SORT, "Umsätze sortieren", sortOpen) { onToggle(BANK_SORT) }
                }
            }
            if (filterOpen) Ui2ChoiceCard(true) { Ui2ChoiceList(filters, filter, BANK_FILTER, onFilter) }
            if (sortOpen) Ui2ChoiceCard(true) { Ui2ChoiceList(sorts, sort, BANK_SORT, onSort) }
        } else {
            Ui2ChoiceField(Icons.Default.FilterList, filterTitle, BANK_FILTER, "Status wählen", filters, filter, filterOpen, { onToggle(BANK_FILTER) }, onSelect = onFilter)
            Ui2ChoiceField(Icons.Default.SwapVert, sort.label, BANK_SORT, "Umsätze sortieren", sorts, sort, sortOpen, { onToggle(BANK_SORT) }, onSelect = onSort)
        }
    }
}

internal const val BANK_ACCOUNT = "bank_account"
private const val BANK_FILTER = "bank_filter"
private const val BANK_SORT = "bank_sort"

private data class BankBulkAction(val action: String, val label: String, val icon: ImageVector)

private val bankBulkActions = listOf(
    BankBulkAction(BankBatchAction.PROPERTY, "Immobilie zuweisen", Icons.Outlined.HomeWork),
    BankBulkAction(BankBatchAction.CATEGORY, "Kategorie zuweisen", Icons.Outlined.Sell),
    BankBulkAction(BankBatchAction.REVIEW_DONE, "Als erledigt markieren", Icons.Outlined.CheckCircle),
    BankBulkAction(BankBatchAction.REVIEW_OPEN, "Wieder öffnen", Icons.AutoMirrored.Outlined.Undo),
    BankBulkAction(BankBatchAction.NO_RECEIPT_REQUIRED, "Kein Beleg erforderlich", Icons.Outlined.Description),
    BankBulkAction(BankBatchAction.TRANSFER, "Als Umbuchung markieren", Icons.Outlined.SwapHoriz),
    BankBulkAction(BankBatchAction.PRIVATE, "Als privat markieren", Icons.Outlined.Person)
)

/** Auswahlbox: bleibt über der Liste stehen, solange etwas ausgewählt ist. „Aktion wählen“ klappt die Aktionen darunter auf. */
@Composable
internal fun BankSelectionBox(count: Int, shown: Int, allSelected: Boolean, onClose: () -> Unit, onAll: () -> Unit, onAction: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().testTag("bank_selection"), shape = Ui2.shape, color = colors.surface, contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant), shadowElevation = 3.dp) {
        Column {
            Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.Default.Close, "Auswahl beenden") }
                Text("$count ausgewählt", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Row(Modifier.clip(Ui2.controlShape).toggleable(allSelected, role = Role.Checkbox) { onAll() }.testTag("bank_select_all")
                    .heightIn(min = 48.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Checkbox(allSelected, null)
                    Text("Alle $shown", style = MaterialTheme.typography.titleSmall, color = colors.primary)
                }
            }
            Ui2RowDivider()
            Row(Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { open = !open }.testTag("bank_actions")
                .semantics { stateDescription = if (open) "Aufgeklappt" else "Zugeklappt" }
                .heightIn(min = 48.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Aktion wählen", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = colors.primary)
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(20.dp), colors.primary)
            }
            if (open) {
                Ui2RowDivider()
                // Höchstens die halbe Bildschirmhöhe, damit die Umsätze darunter immer sichtbar bleiben.
                Column(Modifier.fillMaxWidth().background(colors.background).heightIn(max = (LocalConfiguration.current.screenHeightDp / 2).dp)
                    .verticalScroll(rememberScrollState()).testTag("bank_actions_choices").padding(horizontal = 6.dp)) {
                    bankBulkActions.forEachIndexed { index, item ->
                        if (index > 0) Ui2RowDivider()
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = false; onAction(item.action) }
                            .heightIn(min = 48.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Icon(item.icon, null, Modifier.size(18.dp), colors.primary)
                            Text(item.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

private fun bankFilterOption(filter: BankCompactFilter, counts: BankCompactCounts): Ui2Option<BankCompactFilter> {
    val (icon, tone) = when (filter) {
        BankCompactFilter.ALL -> Icons.AutoMirrored.Outlined.List to Ui2Tone.Neutral
        BankCompactFilter.TO_REVIEW -> Icons.Outlined.Flag to Ui2Tone.Warning
        BankCompactFilter.OPEN -> Icons.Outlined.RadioButtonUnchecked to Ui2Tone.Warning
        BankCompactFilter.MATCHED -> Icons.Outlined.Link to Ui2Tone.Success
        BankCompactFilter.PARTIAL -> Icons.Outlined.Tonality to Ui2Tone.Warning
        BankCompactFilter.REVIEW -> Icons.Outlined.Search to Ui2Tone.Ai
        BankCompactFilter.PRIVATE_IGNORED -> Icons.Outlined.Person to Ui2Tone.Neutral
        BankCompactFilter.TRANSFER -> Icons.Outlined.SwapHoriz to Ui2Tone.Info
        BankCompactFilter.NO_RECEIPT_REQUIRED -> Icons.Outlined.Description to Ui2Tone.Neutral
        BankCompactFilter.DONE -> Icons.Outlined.CheckCircle to Ui2Tone.Success
    }
    return Ui2Option(filter, BankCompactUiPolicy.filterLabel(filter), icon, tone, count = BankCompactUiPolicy.countFor(counts, filter))
}

/** Anzahl und Summen der gerade gezeigten Umsätze; das ist kein Kontostand. */
@Composable
internal fun BankSummaryLine(count: Int, summary: BankCompactSummary) {
    val rows = if (count == 1) "1 Umsatz" else "$count Umsätze"
    val incoming = NumberFormatter.format(summary.incoming).takeIf { summary.incoming != 0.0 }
    val outgoing = NumberFormatter.format(summary.outgoing).takeIf { summary.outgoing != 0.0 }
    val spoken = listOfNotNull(rows, incoming?.let { "Eingänge $it" }, outgoing?.let { "Ausgänge $it" }).joinToString(", ")
    // Kurz genug für eine Zeile; Vorzeichen statt Wörter, vorgelesen werden die Wörter.
    Text(listOfNotNull(rows, incoming?.let { "+$it" }, outgoing).joinToString(" · "), Modifier.testTag("bank_summary").semantics { contentDescription = spoken },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private const val MESSAGE_MILLIS = 5_000L
private const val UNDO_MILLIS = 12_000L

/** Blendet Ergebnis oder Ablehnung einer Aktion ein, damit nichts unbemerkt scheitert. */
@Composable
internal fun BankMessages(viewModel: ReceiptViewModel, modifier: Modifier = Modifier) {
    val undo by viewModel.bankUndoNotice.collectAsStateWithLifecycle()
    val message by viewModel.bankMessage.collectAsStateWithLifecycle()
    // Die neuere Meldung zählt.
    val undoable = undo.id > message.id
    val shown = if (undoable) undo else message
    if (shown.id == 0L) return
    val dismiss = { if (undoable) viewModel.dismissBankUndoNotice(shown.id) else viewModel.dismissBankMessage(shown.id) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(shown.id) {
        val base = if (undoable) UNDO_MILLIS else MESSAGE_MILLIS
        val total = accessibility?.calculateRecommendedTimeoutMillis(base, containsText = true, containsControls = true) ?: base
        // Entstand die Meldung auf einer anderen Seite, zählt die Zeit seitdem mit.
        val left = total - (System.nanoTime() - shown.id) / 1_000_000
        if (left > 0) delay(left)
        dismiss()
    }
    Snackbar(modifier.padding(12.dp).testTag("bank_message").semantics { liveRegion = LiveRegionMode.Polite },
        action = if (undoable) ({ TextButton(viewModel::undoLastBankBatchAction) { Text("Rückgängig", color = MaterialTheme.colorScheme.inversePrimary) } }) else null,
        dismissAction = { IconButton(dismiss) { Icon(Icons.Default.Close, "Hinweis schließen") } }) { Text(shown.message) }
}
