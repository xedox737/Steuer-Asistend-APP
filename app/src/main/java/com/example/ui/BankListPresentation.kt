@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.outlined.ArrowOutward
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tonality
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.BankReconciliationStatus
import com.example.data.BankReviewState
import com.example.data.BankTransaction
import com.example.data.BankTransactionClassification
import com.example.util.DateFormatUtils

internal val BankToolsMode.label: String
    get() = when (this) {
        BankToolsMode.RULES -> "Bankregeln"
        BankToolsMode.RENT -> "Mietabgleich"
        BankToolsMode.LOAN_RECURRING -> "Darlehen & Wiederkehrend"
        BankToolsMode.REVIEW_COMBINATIONS -> "Prüfwarteschlange & Sammelzahlungen"
        BankToolsMode.REVERSE_RECEIPT -> "Beleg → Bank-Zuordnung"
        BankToolsMode.DATEV_PRECHECK -> "DATEV-Vorprüfung"
        BankToolsMode.NONE -> ""
    }

private data class BankTransactionVisual(val icon: ImageVector, val tone: Ui2Tone)

private fun bankTransactionVisual(transaction: BankTransaction): BankTransactionVisual = when {
    transaction.classification == BankTransactionClassification.PRIVATE_IGNORED -> BankTransactionVisual(Icons.Outlined.Person, Ui2Tone.Neutral)
    transaction.classification == BankTransactionClassification.TRANSFER -> BankTransactionVisual(Icons.Outlined.SwapHoriz, Ui2Tone.Info)
    transaction.reconciliationStatus == BankReconciliationStatus.PARTIAL -> BankTransactionVisual(Icons.Outlined.Tonality, Ui2Tone.Warning)
    transaction.amount >= 0 -> BankTransactionVisual(Icons.AutoMirrored.Outlined.ArrowForward, Ui2Tone.Success)
    else -> BankTransactionVisual(Icons.Outlined.ArrowOutward, Ui2Tone.Warning)
}

/** Ein Umsatz: Richtung, Gegenpartei, Verwendungszweck, Betrag und Stand. Langes Tippen wählt mehrere aus. */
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
    Surface(
        Modifier.fillMaxWidth().clip(Ui2.shape).combinedClickable(onClick = onClick, onLongClick = onLongClick).testTag("bank_row_${transaction.transactionId}"),
        shape = Ui2.shape, color = if (selected) Ui2Tone.Info.colors.container else colors.surface, contentColor = colors.onSurface,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant)
    ) {
        Row(Modifier.padding(Ui2.padding), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (selectionMode) Checkbox(checked = selected, onCheckedChange = { onClick() })
            Surface(Modifier.size(36.dp), shape = Ui2.iconShape, color = visual.tone.colors.container, contentColor = visual.tone.colors.content) {
                Box(contentAlignment = Alignment.Center) { Icon(visual.icon, null, Modifier.size(20.dp)) }
            }
            // Bei großer Schrift rutscht der Betrag unter den Text, statt ihn abzuschneiden.
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(Modifier.align(Alignment.CenterVertically).weight(1f).widthIn(min = 120.dp)) {
                    Text(transaction.counterparty.ifBlank { "Unbekannter Zahlungspartner" }, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(BankCompactUiPolicy.compactSubtitle(transaction), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(DateFormatUtils.safeFormat(transaction.bookingDate), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Column(Modifier.align(Alignment.CenterVertically).padding(start = 8.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(NumberFormatter.format(transaction.amount), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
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
        colors = ButtonDefaults.buttonColors(tone.container, tone.content), contentPadding = PaddingValues(horizontal = 14.dp)) {
        Icon(Icons.Default.FileDownload, "Kontoauszug importieren", Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
        Text("Import", style = MaterialTheme.typography.labelLarge)
    }
}

/** Auswahlkarte mit Klappliste für Konto und Status. */
@Composable
internal fun <T> BankSelector(icon: ImageVector, title: String, subtitle: String, tag: String, options: List<Pair<T, String>>, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Ui2Card {
            Ui2ListRow(title, Modifier.testTag(tag), subtitle, icon, Ui2Tone.Neutral, onClick = { open = true },
                trailing = { Icon(Icons.Default.ExpandMore, "Auswahl öffnen", Modifier.size(20.dp)) })
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (value, label) -> DropdownMenuItem({ Text(label) }, { open = false; onSelect(value) }) }
        }
    }
}

@Composable
internal fun BankToolsButton(importStatus: String?, onImportDetails: () -> Unit, onImport: () -> Unit, onTool: (BankToolsMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Ui2Card {
            Ui2ListRow("Werkzeuge", Modifier.testTag("bank_tools"), icon = Icons.Default.Apps, tone = Ui2Tone.Neutral, onClick = { open = true },
                trailing = { Icon(Icons.Default.ExpandMore, "Weitere Funktionen", Modifier.size(20.dp)) })
        }
        DropdownMenu(open, { open = false }) {
            BankToolsMode.entries.filter { it != BankToolsMode.NONE }.forEach { tool -> DropdownMenuItem({ Text(tool.label) }, { open = false; onTool(tool) }) }
            if (!importStatus.isNullOrBlank()) DropdownMenuItem({ Text("Importdetails") }, { open = false; onImportDetails() })
            DropdownMenuItem({ Text("Kontoauszug importieren") }, { open = false; onImport() })
        }
    }
}

@Composable
internal fun BankSummaryCard(summary: BankCompactSummary) = Ui2Card(Modifier.testTag("bank_summary")) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Eingänge" to summary.incoming, "Ausgänge" to summary.outgoing, "Saldo" to summary.balance).forEach { (label, amount) ->
            Column {
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(NumberFormatter.format(amount), style = MaterialTheme.typography.titleSmall,
                    color = if (label == "Eingänge") Ui2Tone.Success.colors.content else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
internal fun BankToolCard(title: String, onClose: () -> Unit, content: @Composable () -> Unit) = Ui2Card(Modifier.testTag("bank_tool_card")) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = onClose) { Text("Schließen") }
    }
    content()
}
