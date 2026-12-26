@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

/** Ein Umsatz: Datum, Richtung, Gegenpartei, Verwendungszweck, Betrag und Stand. Langes Tippen wählt mehrere aus. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BankCompactTransactionRow(
    transaction: BankTransaction,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
) {
    val visual = bankTransactionVisual(transaction)
    val colors = MaterialTheme.colorScheme
    // Bei großer Schrift steht das Datum über dem Namen, sonst bliebe für den Text zu wenig Platz.
    val largeFont = LocalDensity.current.fontScale > 1.3f
    val date = DateFormatUtils.safeFormat(transaction.bookingDate)
    val dateLabel = @Composable {
        // Das Jahr steht in der Monatsüberschrift; vorgelesen wird das ganze Datum.
        Text(if (date.length == 10) date.take(6) else date, Modifier.widthIn(min = 38.dp).semantics { contentDescription = date },
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
    Surface(
        Modifier.fillMaxWidth().clip(Ui2.shape).combinedClickable(onClick = onClick, onLongClick = onLongClick).testTag("bank_row_${transaction.transactionId}")
            .semantics { if (selectionMode) this.selected = selected },
        shape = Ui2.shape, color = if (selected) Ui2Tone.Info.colors.container else colors.surface, contentColor = colors.onSurface,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant)
    ) {
        Row(Modifier.padding(Ui2.padding), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (!largeFont) dateLabel()
            if (selectionMode) Box(Modifier.size(32.dp), Alignment.Center) { Checkbox(checked = selected, onCheckedChange = null) }
            else Surface(Modifier.size(32.dp), shape = Ui2.iconShape, color = visual.tone.colors.container, contentColor = visual.tone.colors.content) {
                Box(contentAlignment = Alignment.Center) { Icon(visual.icon, null, Modifier.size(20.dp)) }
            }
            // Bei großer Schrift rutscht der Betrag unter den Text, statt ihn abzuschneiden.
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(Modifier.align(Alignment.CenterVertically).weight(1f).widthIn(min = 100.dp)) {
                    if (largeFont) dateLabel()
                    Text(BankCompactUiPolicy.compactTitle(transaction), style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(BankCompactUiPolicy.compactSubtitle(transaction), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(Modifier.align(Alignment.CenterVertically).padding(start = if (largeFont) 0.dp else 8.dp),
                    horizontalAlignment = if (largeFont) Alignment.Start else Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(bankAmount(transaction), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        color = if (transaction.amount >= 0) Ui2Tone.Success.colors.content else colors.onSurface, maxLines = 1)
                    BankPrimaryStatusBadge(transaction)
                }
            }
        }
    }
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

/** Auswahlkarte für Konto, Status und Sortierung; die Möglichkeiten stehen in einem Blatt von unten. */
@Composable
internal fun <T> BankSelector(
    icon: ImageVector, title: String, tag: String, sheetTitle: String, options: List<Ui2Option<T>>, selected: T,
    modifier: Modifier = Modifier, subtitle: String = "", label: String = "", onSelect: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface({ open = true }, modifier.fillMaxWidth().testTag(tag).semantics { role = Role.DropdownList }, shape = Ui2.controlShape,
        color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp))
            if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.bodyMedium, color = muted)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp))
        }
    }
    if (open) Ui2ChoiceSheet(sheetTitle, options, selected, "${tag}_choices", { open = false }) { open = false; onSelect(it) }
}

/** Status und Sortierung stehen nebeneinander, solange beide Texte hineinpassen. */
@Composable
internal fun BankFilterRow(filter: BankCompactFilter, counts: BankCompactCounts, sort: BankSort, onFilter: (BankCompactFilter) -> Unit, onSort: (BankSort) -> Unit) =
    BoxWithConstraints {
        val status = @Composable { modifier: Modifier ->
            BankSelector(Icons.Default.FilterList, if (filter == BankCompactFilter.ALL) "Alle Status" else BankCompactUiPolicy.filterLabel(filter), "bank_filter",
                "Status wählen", BankCompactFilter.entries.map { bankFilterOption(it, counts) }, filter, modifier, onSelect = onFilter)
        }
        val order = @Composable { modifier: Modifier ->
            BankSelector(Icons.Default.SwapVert, sort.label, "bank_sort", "Umsätze sortieren", BankSort.entries.map {
                Ui2Option(it, it.label, if (it == BankSort.NEWEST) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward)
            }, sort, modifier, onSelect = onSort)
        }
        if (maxWidth.value >= 280f * LocalDensity.current.fontScale) Row(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            status(Modifier.weight(.46f)); order(Modifier.weight(.54f))
        } else Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) { status(Modifier); order(Modifier) }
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
