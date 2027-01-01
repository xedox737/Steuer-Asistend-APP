@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.BankAccount
import com.example.data.BankLastMonthAssignmentPolicy
import com.example.data.BankLoanAssignment
import com.example.data.BankLastMonthAssignmentSuggestion
import com.example.data.BankMatchSuggestion
import com.example.data.BankReceiptLink
import com.example.data.BankReconciliationStatus
import com.example.data.BankRentAssignment
import com.example.data.BankReviewState
import com.example.data.BankSplitPaymentType
import com.example.data.BankTransaction
import com.example.data.BankTransactionClassification
import com.example.data.BankTransferSuggestion
import com.example.data.PersistentPreferenceInventory
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import kotlinx.coroutines.delay

/** Zuordnung einer Buchung in Worten, z. B. „Miete“ oder die Kategorie des verknüpften Belegs. */
internal fun bankTransactionCategory(transaction: BankTransaction, assignments: List<BankRentAssignment>, receipts: List<Receipt>, loan: BankLoanAssignment? = null): String = when {
    transaction.classification == BankTransactionClassification.PRIVATE_IGNORED -> "Privat / ignoriert"
    transaction.classification == BankTransactionClassification.TRANSFER -> "Umbuchung zwischen eigenen Konten"
    else -> (listOfNotNull(loan?.let { "Darlehen" }) + assignments.map { BankSplitPaymentType.label(it.paymentType) } + receipts.map { it.unterkategorie.ifBlank { it.hauptkategorie } })
        .filter(String::isNotBlank).distinct().joinToString(", ")
        .ifBlank { transaction.category.ifBlank { "Noch nicht festgelegt" } }
}

/** „Buchungsdetails“ nach Vorlage: links Zahlung und Zuordnung, rechts die Bearbeitung. */
@Composable
internal fun BankTransactionDetailsScreen(
    viewModel: ReceiptViewModel,
    transaction: BankTransaction,
    account: BankAccount?,
    suggestion: BankMatchSuggestion?,
    lastMonthSuggestion: BankLastMonthAssignmentSuggestion?,
    transferSuggestion: BankTransferSuggestion?,
    suggestedTransferCounterpart: BankTransaction?,
    transferCounterpart: BankTransaction?,
    linkedLinks: List<BankReceiptLink>,
    assignments: List<BankRentAssignment>,
    receiptById: Map<Int, Receipt>,
    rentSuggestion: BankRentSuggestion?,
    suggestionsReady: Boolean,
    onBack: () -> Unit,
    onPickReceipt: () -> Unit,
    onNoReceipt: () -> Unit,
    onReceiptDetails: (Receipt) -> Unit
) {
    var splitting by rememberSaveable(transaction.transactionId) { mutableStateOf(false) }
    if (splitting) {
        BankTransactionSplitPage(viewModel, transaction) { splitting = false }
        return
    }
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    var checking by rememberSaveable(transaction.transactionId) { mutableStateOf(false) }
    val linkedReceipts = linkedLinks.mapNotNull { link -> receiptById[link.receiptId]?.let { link to it } }
    val normal = transaction.classification == BankTransactionClassification.NORMAL
    val loanAssignments by viewModel.bankLoanAssignments.collectAsStateWithLifecycle()
    val loans by viewModel.allLoans.collectAsStateWithLifecycle()
    val loanAssignment = loanAssignments.firstOrNull { it.transactionId == transaction.transactionId }
    val loanSuggestions = rememberLoanSuggestions(viewModel, transaction, loans, account)
    // Kommt ein Vorschlag erst nach dem Öffnen, schöbe er die Knöpfe unter dem Finger weg. Deshalb erscheinen sie erst mit ihm.
    var settled by rememberSaveable(transaction.transactionId) { mutableStateOf(false) }
    val ready = suggestionsReady && loanSuggestions != null
    LaunchedEffect(transaction.transactionId, ready) { if (!ready) delay(SUGGESTION_WAIT_MS); settled = true }
    // Ein Darlehen gilt für die ganze Zahlung, Belege und Mieten nur für ihren Teil.
    val allocation = BankCompactDetailPolicy.allocationSummary(transaction, linkedLinks, assignments).let {
        if (loanAssignment == null) it else it.copy(allocated = maxOf(it.allocated, loanAssignment.allocatedAmount), remaining = 0.0)
    }
    val open = normal && allocation.remaining > 0.005 && transaction.reconciliationStatus != BankReconciliationStatus.NO_RECEIPT_REQUIRED
    var assigningRent by rememberSaveable(transaction.transactionId) { mutableStateOf(false) }
    var choosingLoan by rememberSaveable(transaction.transactionId) { mutableStateOf(false) }

    val target = run {
        val receipt = linkedReceipts.firstOrNull()?.second
        val assignment = assignments.firstOrNull { it.propertyId.isNotBlank() }
        val propertyId = assignment?.propertyId ?: receipt?.propertyId?.takeIf(String::isNotBlank)
            ?: transaction.propertyId.ifBlank { loanAssignment?.propertyId.orEmpty() }
        val unitId = assignment?.unitId ?: receipt?.unitId?.takeIf(String::isNotBlank) ?: transaction.unitId
        val property = properties.firstOrNull { it.propertyId == propertyId }
        val unit = property?.let(viewModel::getWohneinheitenForProperty)?.firstOrNull { it.unitId == unitId }
        listOfNotNull(property?.let { it.name.ifBlank { it.adresse } }, unit?.name).joinToString(" · ").ifBlank { "Noch nicht zugeordnet" }
    }

    Ui2Page("Buchungsdetails", "Zahlung und Zuordnung", onBack, "bank_transaction_detail") { twoColumns ->
        val payment = @Composable {
            Ui2Card {
                Ui2ListRow("Bankkonto", subtitle = listOfNotNull(account?.displayName?.ifBlank { null } ?: "Konto",
                    account?.iban?.takeIf(String::isNotBlank)?.let(::maskedIban)).joinToString(" · "),
                    icon = Icons.Outlined.AccountBalance, tone = Ui2Tone.Success)
            }
            PaymentBand(transaction)
            Ui2Card {
                Ui2FactRow("Buchungsdatum", DateFormatUtils.safeFormat(transaction.bookingDate))
                if (transaction.valueDate.isNotBlank()) Ui2FactRow("Valutadatum", DateFormatUtils.safeFormat(transaction.valueDate))
                if (transaction.purpose.isNotBlank()) Ui2FactRow("Verwendungszweck", transaction.purpose)
                if (transaction.bankReference.isNotBlank()) Ui2FactRow("Referenz", transaction.bankReference)
                Ui2FactRow("Zuordnung", target)
            }
            if (!settled) Text("Vorschläge werden gesucht …", Modifier.testTag("bank_detail_searching"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val assigned = @Composable {
            if (open && rentSuggestion != null && transaction.amount > 0) {
                val unit = properties.firstOrNull { it.propertyId == rentSuggestion.propertyId }?.let(viewModel::getWohneinheitenForProperty)
                    ?.firstOrNull { PropertyUnitScopedData.stableUnitId(rentSuggestion.propertyId, it) == rentSuggestion.unitId }
                BankRentPayment(viewModel, transaction, rentSuggestion, unit, allocation.remaining)
            }
            if (loanAssignment != null) BankLoanAssigned(viewModel, loanAssignment, loans.firstOrNull { it.id == loanAssignment.loanId })
            else if (open && linkedLinks.isEmpty() && assignments.isEmpty()) loanSuggestions?.firstOrNull()?.let { proposal ->
                loans.firstOrNull { it.id == proposal.loanId }?.let { BankLoanProposal(viewModel, transaction, proposal, it) }
            }
            if (transaction.classification == BankTransactionClassification.TRANSFER)
                TransferCounterpart(viewModel, transaction, transferCounterpart, transferSuggestion, suggestedTransferCounterpart)
            LinkedReceipts(viewModel, transaction, linkedReceipts, onReceiptDetails)
            if (assignments.isNotEmpty()) BankTransactionAssignments(viewModel, transaction, assignments)
        }
        val editing = @Composable {
            ReceiptSuggestion(viewModel, transaction, suggestion, receiptById, linkedLinks, onReceiptDetails)
            LastMonthSuggestion(viewModel, transaction, lastMonthSuggestion)
            BankActions(viewModel, transaction, bankTransactionCategory(transaction, assignments, linkedReceipts.map { it.second }, loanAssignment),
                linkedReceipts.size, normal, onPickReceipt, onNoReceipt,
                onRent = if (open && transaction.amount > 0) ({ assigningRent = true }) else null,
                onLoan = if (open && loans.isNotEmpty() && linkedLinks.isEmpty() && assignments.isEmpty() && transaction.amount < 0) ({ choosingLoan = true }) else null
            ) { splitting = true }
            if (transaction.reconciliationStatus == BankReconciliationStatus.NO_RECEIPT_REQUIRED) Ui2Section("Kein Beleg erforderlich") {
                if (transaction.noReceiptReason.isNotBlank()) Text(transaction.noReceiptReason, style = MaterialTheme.typography.bodyMedium)
                Ui2SecondaryButton("Buchung wieder öffnen", { viewModel.reopenBankTransaction(transaction.transactionId) }, Modifier.fillMaxWidth())
            }
            if (transaction.reconciliationStatus == BankReconciliationStatus.REVIEW && loanAssignment == null)
                Ui2SecondaryButton("Prüfmarkierung entfernen", { viewModel.reopenBankTransaction(transaction.transactionId) }, Modifier.fillMaxWidth())
            BankNote(transaction)
            Ui2PrimaryButton("Zuordnung prüfen", { checking = true }, Modifier.fillMaxWidth().testTag("bank_detail_check"))
            if (normal) TextButton({ viewModel.markBankTransactionPrivateIgnored(transaction.transactionId) }, Modifier.fillMaxWidth()) {
                Text("Buchung ignorieren", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            }
        }
        if (twoColumns) Ui2Columns({ payment(); if (settled) assigned() }, { if (settled) editing() }) else { payment(); if (settled) { assigned(); editing() } }
    }

    if (assigningRent) BankRentAssignDialog(viewModel, transaction, rentSuggestion, allocation.remaining) { assigningRent = false }
    if (choosingLoan) BankLoanChoiceDialog(viewModel, transaction, loans) { choosingLoan = false }
    if (checking) {
        val done = transaction.reviewState == BankReviewState.DONE
        AlertDialog(
            onDismissRequest = { checking = false },
            title = { Text("Zuordnung prüfen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Ui2FactRow("Betrag", NumberFormatter.format(transaction.amount))
                    Ui2FactRow("Zugeordnet", NumberFormatter.format(allocation.allocated))
                    Ui2FactRow("Rest", NumberFormatter.format(allocation.remaining))
                    Ui2FactRow("Objekt", target)
                    Text(when {
                        done -> "Die Buchung ist bereits als erledigt markiert."
                        !normal || transaction.reconciliationStatus == BankReconciliationStatus.NO_RECEIPT_REQUIRED -> "Für diese Buchung ist kein Beleg nötig."
                        allocation.allocated <= 0.0 -> "Es ist noch nichts zugeordnet. Wähle einen Beleg oder teile die Buchung auf."
                        allocation.remaining > 0.005 -> "Ein Teil der Zahlung ist noch offen."
                        else -> "Die Zahlung ist vollständig zugeordnet."
                    }, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                Button({
                    viewModel.setBankTransactionDone(transaction.transactionId, !done)
                    checking = false
                }) { Text(BankDetailActionPolicy.labels(transaction).reviewAction) }
            },
            dismissButton = { TextButton({ checking = false }) { Text("Schließen") } }
        )
    }
}

/** So lange wartet die Seite höchstens auf Vorschläge. */
private const val SUGGESTION_WAIT_MS = 3_000L

@Composable
private fun PaymentBand(transaction: BankTransaction) {
    val colors = (if (transaction.amount >= 0) Ui2Tone.Success else Ui2Tone.Neutral).colors
    Surface(Modifier.fillMaxWidth(), Ui2.controlShape, colors.container.copy(alpha = 0.55f), MaterialTheme.colorScheme.onSurface) {
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.SpaceBetween, Arrangement.spacedBy(4.dp)) {
            Column(Modifier.padding(end = 12.dp)) {
                Text(transaction.counterparty.ifBlank { "Unbekannter Zahlungspartner" }, style = MaterialTheme.typography.titleMedium)
                BankPrimaryStatusBadge(transaction)
            }
            Text(bankAmount(transaction),
                Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun BankActions(
    viewModel: ReceiptViewModel, transaction: BankTransaction, category: String, receiptCount: Int, normal: Boolean,
    onPickReceipt: () -> Unit, onNoReceipt: () -> Unit, onRent: (() -> Unit)?, onLoan: (() -> Unit)?, onSplit: () -> Unit
) {
    var showMore by rememberSaveable(transaction.transactionId, normal) { mutableStateOf(!normal) }
    Ui2Card {
        Ui2ListRow("Kategorie", Modifier.testTag("bank_detail_category").semantics { stateDescription = if (showMore) "Aufgeklappt" else "Zugeklappt" },
            category, Icons.Outlined.Sell, Ui2Tone.Success, onClick = { showMore = !showMore },
            trailing = { Icon(if (showMore) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant) })
        if (showMore) BankMoreActions(viewModel, transaction)
        if (onRent != null) {
            Ui2RowDivider()
            Ui2ListRow("Miete zuordnen", Modifier.testTag("bank_detail_rent"), "Einheit, Monat und Mieter wählen", Icons.Outlined.HomeWork, Ui2Tone.Success, onClick = onRent)
        }
        if (onLoan != null) {
            Ui2RowDivider()
            Ui2ListRow("Darlehen zuordnen", Modifier.testTag("bank_detail_loan"), "Rate oder Sondertilgung", Icons.Outlined.AccountBalance, Ui2Tone.Success, onClick = onLoan)
        }
        if (normal) {
            Ui2RowDivider()
            Ui2ListRow("Beleg wählen", Modifier.testTag("bank_detail_pick_receipt"),
                if (receiptCount == 0) "Vorhandenen Beleg suchen" else "$receiptCount Beleg(e) verknüpft", Icons.Outlined.Description, Ui2Tone.Success, onClick = onPickReceipt)
            Ui2RowDivider()
            Ui2ListRow("Beleg anlegen", Modifier.testTag("bank_detail_create_receipt"), "Neuen Beleg zu dieser Zahlung erfassen", Icons.Outlined.Add, Ui2Tone.Success,
                onClick = { viewModel.startReceiptFromBankTransaction(transaction) })
            Ui2RowDivider()
            Ui2ListRow("Aufteilen", Modifier.testTag("bank_detail_split"), "Betrag z. B. in Kaltmiete und Nebenkosten", Icons.AutoMirrored.Outlined.CallSplit, Ui2Tone.Success, onClick = onSplit)
            if (transaction.reconciliationStatus != BankReconciliationStatus.NO_RECEIPT_REQUIRED) {
                Ui2RowDivider()
                Ui2ListRow("Kein Beleg erforderlich", Modifier.testTag("bank_detail_no_receipt"), "Mit Begründung abschließen", Icons.Outlined.CheckCircle, Ui2Tone.Success, onClick = onNoReceipt)
            }
        }
    }
}

/** Klappt direkt unter „Kategorie“ auf. */
@Composable
private fun BankMoreActions(viewModel: ReceiptViewModel, transaction: BankTransaction) {
    val id = transaction.transactionId
    val labels = BankDetailActionPolicy.labels(transaction)
    Surface(Modifier.fillMaxWidth().testTag("bank_detail_more"), shape = Ui2.controlShape, color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            // Ignorieren steht unten auf der Seite; hier wird es nur wieder aufgehoben.
            if (transaction.classification == BankTransactionClassification.PRIVATE_IGNORED) {
                Ui2ListRow(labels.privateAction, subtitle = "Wieder normal prüfen", icon = Icons.Outlined.Person, tone = Ui2Tone.Danger,
                    onClick = { viewModel.resetBankTransactionClassification(id) })
                Ui2RowDivider()
            }
            Ui2ListRow(labels.transferAction, subtitle = "Zwischen eigenen Konten", icon = Icons.Outlined.SwapHoriz, onClick = {
                if (transaction.classification == BankTransactionClassification.TRANSFER) viewModel.resetBankTransactionClassification(id)
                else viewModel.markBankTransactionTransfer(id)
            })
            Ui2RowDivider()
            Ui2ListRow(labels.reviewAction, subtitle = labels.reviewSubtitle, icon = Icons.Outlined.CheckCircle, tone = Ui2Tone.Success, onClick = {
                viewModel.setBankTransactionDone(id, transaction.reviewState != BankReviewState.DONE)
            })
            if (transaction.reconciliationStatus == BankReconciliationStatus.OPEN) {
                Ui2RowDivider()
                Ui2ListRow("Manuell prüfen", subtitle = "Zum späteren Bearbeiten markieren", icon = Icons.Outlined.Visibility, tone = Ui2Tone.Warning,
                    onClick = { viewModel.markBankTransactionForReview(id) })
            }
        }
    }
}

@Composable
private fun TransferCounterpart(viewModel: ReceiptViewModel, transaction: BankTransaction, counterpart: BankTransaction?, suggestion: BankTransferSuggestion?, candidate: BankTransaction?) {
    fun text(other: BankTransaction) = "${DateFormatUtils.safeFormat(other.bookingDate)} • ${other.counterparty.ifBlank { "Eigenes Konto" }} • ${NumberFormatter.format(other.amount)}"
    Ui2Section("Umbuchung / Gegenbuchung") {
        when {
            counterpart != null -> {
                Ui2Badge("Beidseitig verknüpft", Ui2Tone.Success)
                Text(text(counterpart), style = MaterialTheme.typography.bodyMedium)
                Ui2SecondaryButton("Gegenbuchungs-Verknüpfung lösen", { viewModel.unlinkBankTransferPair(transaction.transactionId) }, Modifier.fillMaxWidth())
            }
            suggestion != null -> {
                Ui2Badge("Mögliche Gegenbuchung • ${suggestion.score}%", Ui2Tone.Info)
                candidate?.let { Text(text(it), style = MaterialTheme.typography.bodyMedium) }
                Text(suggestion.reasons.joinToString(" • "), style = MaterialTheme.typography.bodySmall)
                Text("Die Verknüpfung erfolgt erst nach deiner Bestätigung.", style = MaterialTheme.typography.bodySmall)
                Ui2SecondaryButton("Als Gegenbuchung verknüpfen",
                    { viewModel.confirmBankTransferPair(transaction.transactionId, suggestion.counterTransactionId) }, Modifier.fillMaxWidth())
            }
            else -> Text("Keine ausreichend passende Gegenbuchung auf einem anderen importierten Konto gefunden.", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun LastMonthSuggestion(viewModel: ReceiptViewModel, transaction: BankTransaction, suggestion: BankLastMonthAssignmentSuggestion?) {
    if (suggestion == null) return
    Ui2Section("Wie letzten Monat zuordnen") {
        Ui2Badge("${suggestion.confidence}%", Ui2Tone.Ai)
        val target = listOf(suggestion.suggestedVendor, suggestion.suggestedCategory, suggestion.suggestedSubcategory, suggestion.suggestedUnit)
            .filter { it.isNotBlank() }.joinToString(" • ")
        if (target.isNotBlank()) Text(target, style = MaterialTheme.typography.bodyMedium)
        Text(suggestion.reasons.take(4).joinToString(" • "), style = MaterialTheme.typography.bodySmall)
        if (BankLastMonthAssignmentPolicy.hasAssignmentConflict(transaction, suggestion))
            Text("Bestehende Objekt-/Einheitszuordnung weicht ab. Es wird nichts überschrieben.", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium)
        else Ui2SecondaryButton("Zuordnung übernehmen und neuen Beleg prüfen", { viewModel.startReceiptLikeLastMonth(transaction, suggestion) }, Modifier.fillMaxWidth())
        Text("Der alte Monatsbeleg wird nicht übernommen oder erneut verknüpft.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LinkedReceipts(viewModel: ReceiptViewModel, transaction: BankTransaction, linked: List<Pair<BankReceiptLink, Receipt>>, onReceiptDetails: (Receipt) -> Unit) {
    if (linked.isEmpty()) return
    var changing by remember { mutableStateOf<BankReceiptLink?>(null) }
    Ui2Section("✓ Zugeordnet") {
        linked.forEachIndexed { index, (link, receipt) ->
            if (index > 0) Ui2RowDivider()
            Ui2ListRow(receipt.aussteller.ifBlank { "Beleg ${receipt.id}" },
                subtitle = "${receipt.getEffectiveDisplayId()} • ${NumberFormatter.format(link.allocatedAmount)}",
                icon = Icons.Outlined.Description, tone = Ui2Tone.Success, onClick = { onReceiptDetails(receipt) })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ viewModel.proposeBankRuleFromConfirmedReceipt(transaction.transactionId, receipt.id) }) { Text("Regel merken") }
                TextButton({ changing = link }) { Text("Teilbetrag ändern") }
                TextButton({ viewModel.removeBankReceiptLink(link.linkId) }) { Text("Lösen") }
            }
        }
    }
    changing?.let { link ->
        BankLinkAmountDialog(link, { changing = null }) { viewModel.changeBankReceiptAmount(link.linkId, it); changing = null }
    }
}

@Composable
private fun ReceiptSuggestion(viewModel: ReceiptViewModel, transaction: BankTransaction, suggestion: BankMatchSuggestion?, receiptById: Map<Int, Receipt>, links: List<BankReceiptLink>, onReceiptDetails: (Receipt) -> Unit) {
    val receipt = suggestion?.let { receiptById[it.receiptId] } ?: return
    if (links.any { it.receiptId == receipt.id }) return
    Ui2Section("KI-Vorschlag") {
        Ui2Badge("${suggestion.score}% • ${suggestion.confidence}", Ui2Tone.Ai)
        Text(receipt.aussteller, style = MaterialTheme.typography.titleSmall)
        Text("${receipt.getEffectiveDisplayId()} • ${NumberFormatter.format(receipt.bruttobetrag)} • ${DateFormatUtils.safeFormat(receipt.datum)}", style = MaterialTheme.typography.bodyMedium)
        if (suggestion.reasons.isNotEmpty()) Text(suggestion.reasons.take(3).joinToString(" • "), style = MaterialTheme.typography.bodySmall)
        Ui2Grid(listOf(true, false)) { assign, modifier ->
            if (assign) Ui2SecondaryButton("Beleg zuordnen", { viewModel.confirmBankReceiptLink(transaction.transactionId, receipt.id) }, modifier)
            else Ui2SecondaryButton("Details", { onReceiptDetails(receipt) }, modifier)
        }
    }
}

@Composable
private fun BankNote(transaction: BankTransaction) {
    val context = LocalContext.current
    val store = remember { PersistentPreferenceInventory.open(context, "bank_transaction_notes") }
    var note by remember(transaction.transactionId) { mutableStateOf(store.getString(transaction.transactionId, "").orEmpty()) }
    var editing by rememberSaveable(transaction.transactionId) { mutableStateOf(false) }
    Ui2Card {
        Ui2ListRow("Notizen", subtitle = if (editing) "" else note.ifBlank { "Notiz hinzufügen" }, icon = Icons.Outlined.Edit, tone = Ui2Tone.Neutral,
            onClick = { editing = !editing })
        if (editing) {
            OutlinedTextField(note, {
                note = it
                store.edit().putString(transaction.transactionId, it).apply()
            }, Modifier.fillMaxWidth(), placeholder = { Text("Notiz zur Buchung") }, minLines = 2, shape = Ui2.controlShape)
            TextButton({ editing = false }) { Text("Fertig") }
        }
    }
}
