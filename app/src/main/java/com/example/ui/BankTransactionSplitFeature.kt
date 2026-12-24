package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.BankManualSplitPosition
import com.example.data.BankRentAssignment
import com.example.data.BankSplitPaymentType
import com.example.data.BankTransaction
import com.example.data.BankTransactionSplitPolicy
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import kotlinx.coroutines.launch

internal data class BankSplitDraft(
    val amount: String = "",
    val paymentType: String = BankSplitPaymentType.RENT,
    val propertyId: String = "",
    val unitId: String = "",
    val tenant: String = "",
    val note: String = "",
    val receiptId: Int? = null
)

/** Eingegebene Teile überstehen eine Drehung des Geräts. */
internal val bankSplitDraftsSaver: Saver<List<BankSplitDraft>, Any> = listSaver(
    save = { drafts -> drafts.flatMap { listOf(it.amount, it.paymentType, it.propertyId, it.unitId, it.tenant, it.note, it.receiptId?.toString().orEmpty()) } },
    restore = { saved -> saved.chunked(7).map { BankSplitDraft(it[0], it[1], it[2], it[3], it[4], it[5], it[6].toIntOrNull()) } }
)

private fun splitIcon(paymentType: String) = when (paymentType) {
    BankSplitPaymentType.RENT, BankSplitPaymentType.DEPOSIT -> Icons.Outlined.Home
    BankSplitPaymentType.UTILITIES_PREPAYMENT, BankSplitPaymentType.UTILITIES_SETTLEMENT -> Icons.Outlined.WaterDrop
    BankSplitPaymentType.RECEIPT -> Icons.Outlined.Description
    else -> Icons.Outlined.Payments
}

private fun propertyName(properties: List<PropertyMetadata>, propertyId: String): String? =
    properties.firstOrNull { it.propertyId == propertyId }?.let { it.name.ifBlank { it.adresse } }

private fun receiptText(receipt: Receipt): String =
    "${DateFormatUtils.safeFormat(receipt.datum)} • ${receipt.aussteller} • ${NumberFormatter.format(receipt.bruttobetrag)}"

/** „Buchung aufteilen“ nach Vorlage. Rechen- und Prüfregeln stehen in [BankTransactionSplitPolicy]. */
@Composable
internal fun BankTransactionSplitPage(viewModel: ReceiptViewModel, transaction: BankTransaction, onBack: () -> Unit) {
    val links by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val allAssignments by viewModel.bankRentAssignments.collectAsStateWithLifecycle()
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val selectedProperty by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val assignments = allAssignments.filter { it.transactionId == transaction.transactionId }
    val defaultPropertyId = transaction.propertyId.ifBlank { selectedProperty?.propertyId.orEmpty() }
    val scope = rememberCoroutineScope()

    fun newPart(tenant: String = "") = BankSplitDraft(
        paymentType = BankSplitPaymentType.all.first { BankSplitPaymentType.directionAllowed(it, transaction) },
        propertyId = defaultPropertyId, unitId = transaction.unitId, tenant = tenant)
    var drafts by rememberSaveable(transaction.transactionId, stateSaver = bankSplitDraftsSaver) {
        mutableStateOf(listOf(newPart(if (transaction.isIncome) transaction.counterparty else "")))
    }
    var openPart by rememberSaveable(transaction.transactionId) { mutableIntStateOf(0) }
    var receiptPickerFor by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }

    val positions = drafts.map { part ->
        BankManualSplitPosition(
            transactionId = transaction.transactionId,
            amount = NumberFieldInput.nonNegative(part.amount, positive = true).value ?: Double.NaN,
            paymentType = part.paymentType,
            propertyId = part.propertyId.trim(),
            unitId = part.unitId.trim(),
            tenantReference = part.tenant.trim(),
            rentMonth = transaction.bookingDate.take(7),
            note = part.note.trim(),
            receiptId = part.receiptId
        )
    }
    val preview = BankTransactionSplitPolicy.preview(transaction, links, assignments, positions)
    val already = BankTransactionSplitPolicy.allocatedAmount(transaction.transactionId, links, assignments)
    val entered = positions.sumOf { it.amount.takeIf(Double::isFinite) ?: 0.0 }
    val rest = transaction.absoluteAmount - already - entered

    BackHandler(onBack = onBack)
    Ui2Page("Buchung aufteilen", "Zahlung auf mehrere Bestandteile verteilen", onBack, "bank_split") { twoColumns ->
        val parts = @Composable {
            SplitSummary(transaction.absoluteAmount, already + entered, rest)
            drafts.forEachIndexed { index, part ->
                SplitPart(
                    index, part, transaction, properties,
                    units = properties.firstOrNull { it.propertyId == part.propertyId }?.let(viewModel::getWohneinheitenForProperty).orEmpty(),
                    receipt = receipts.firstOrNull { it.id == part.receiptId },
                    expanded = openPart == index,
                    onToggle = { openPart = if (openPart == index) -1 else index },
                    onChange = { changed -> drafts = drafts.toMutableList().also { it[index] = changed } },
                    onPickReceipt = { receiptPickerFor = index },
                    onRemove = if (drafts.size > 1) ({ drafts = drafts.filterIndexed { i, _ -> i != index }; openPart = -1 }) else null
                )
            }
        }
        val actions = @Composable {
            val add = Ui2Tone.Success.colors
            Button({ drafts = drafts + newPart(); openPart = drafts.lastIndex }, Modifier.fillMaxWidth().heightIn(min = Ui2.buttonHeight).testTag("bank_split_add"),
                shape = Ui2.controlShape, colors = ButtonDefaults.buttonColors(add.container, add.content)) {
                Icon(Icons.Default.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                Text("Teil hinzufügen", style = MaterialTheme.typography.labelLarge)
            }
            Ui2Section("Zahlung") {
                Ui2FactRow("Gegenpartei", transaction.counterparty.ifBlank { "–" })
                Ui2FactRow("Buchungsdatum", DateFormatUtils.safeFormat(transaction.bookingDate))
                Ui2FactRow("Verwendungszweck", transaction.purpose.ifBlank { "–" })
                if (already > 0) Ui2FactRow("Bereits zugeordnet", NumberFormatter.format(already))
            }
            val linked = links.filter { it.transactionId == transaction.transactionId }.mapNotNull { link -> receipts.firstOrNull { it.id == link.receiptId } }
            if (linked.isNotEmpty()) Ui2Section("Zugeordneter Beleg") { linked.forEach { Text(receiptText(it), style = MaterialTheme.typography.bodyMedium) } }
            if (!preview.valid && drafts.any { it.amount.isNotBlank() }) Text(preview.message, Modifier.testTag("bank_split_error"), color = MaterialTheme.colorScheme.error)
            Ui2PrimaryButton("Aufteilung speichern", { saveError = null; confirming = true },
                Modifier.fillMaxWidth().testTag("bank_split_save"), preview.valid)
        }
        if (twoColumns) Ui2Columns({ parts() }, { actions() }) else { parts(); actions() }
    }

    if (confirming) AlertDialog(
        onDismissRequest = { if (!saving) confirming = false },
        title = { Text("Aufteilung prüfen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                drafts.forEachIndexed { index, part -> Ui2FactRow(BankSplitPaymentType.label(part.paymentType), NumberFormatter.format(positions[index].amount.takeIf(Double::isFinite) ?: 0.0)) }
                Ui2RowDivider()
                Ui2FactRow("Verbleibender Rest", NumberFormatter.format(preview.remainingAmount))
                Ui2FactRow("Status danach", BankCompactUiPolicy.statusLabel(preview.statusAfter))
                saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button({
                saving = true
                scope.launch {
                    try {
                        val result = viewModel.bankPhase2DServiceForUi().confirmManualSplit(positions, true)
                        if (result.success) { confirming = false; onBack() } else saveError = result.message
                    } finally { saving = false }
                }
            }, enabled = preview.valid && !saving) { Text("Aufteilung bestätigen") }
        },
        dismissButton = { TextButton({ confirming = false }, enabled = !saving) { Text("Zurück") } }
    )

    receiptPickerFor?.let { index ->
        SplitReceiptPicker(receipts, properties, { receiptPickerFor = null }) { receipt ->
            if (index in drafts.indices) drafts = drafts.toMutableList().also { it[index] = it[index].copy(receiptId = receipt.id, propertyId = receipt.propertyId) }
            receiptPickerFor = null
        }
    }
}

@Composable
private fun SplitSummary(total: Double, allocated: Double, rest: Double) {
    val colors = (if (rest < -0.005) Ui2Tone.Danger else Ui2Tone.Success).colors
    Surface(Modifier.fillMaxWidth().testTag("bank_split_summary"), Ui2.controlShape, colors.container.copy(alpha = 0.55f), MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.padding(vertical = 12.dp, horizontal = 4.dp)) {
            listOf("Gesamt" to total, "Verteilt" to allocated, "Rest" to rest).forEach { (label, value) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, style = MaterialTheme.typography.bodySmall)
                    Text(NumberFormatter.format(value), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun SplitPart(
    index: Int,
    part: BankSplitDraft,
    transaction: BankTransaction,
    properties: List<PropertyMetadata>,
    units: List<WohneinheitStatus>,
    receipt: Receipt?,
    expanded: Boolean,
    onToggle: () -> Unit,
    onChange: (BankSplitDraft) -> Unit,
    onPickReceipt: () -> Unit,
    onRemove: (() -> Unit)?
) {
    val amount = NumberFieldInput.nonNegative(part.amount, positive = true)
    val unit = units.firstOrNull { it.unitId == part.unitId }?.let { it.label.ifBlank { it.name } }
    val target = listOfNotNull(propertyName(properties, part.propertyId), unit.takeIf { part.paymentType in BankSplitPaymentType.rentScoped })
        .joinToString(" · ").ifBlank { "Noch keine Immobilie gewählt" }
    Ui2Card(Modifier.testTag("bank_split_part_$index")) {
        Ui2ListRow(BankSplitPaymentType.label(part.paymentType), Modifier.testTag("bank_split_toggle_$index"),
            if (receipt != null) receiptText(receipt) else target, splitIcon(part.paymentType), Ui2Tone.Success, onClick = onToggle) {
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (expanded) "Teil einklappen" else "Teil bearbeiten")
        }
        OutlinedTextField(
            part.amount, { onChange(part.copy(amount = it)) }, Modifier.fillMaxWidth().testTag("bank_split_amount_$index"),
            label = { Text("Betrag") }, suffix = { Text("€") }, singleLine = true, shape = Ui2.controlShape,
            isError = part.amount.isNotBlank() && amount.error != null,
            supportingText = if (part.amount.isNotBlank()) amount.error?.let { { Text(it) } } else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )
        if (expanded) {
            SplitChoice("Kategorie: ${BankSplitPaymentType.label(part.paymentType)}",
                BankSplitPaymentType.all.filter { BankSplitPaymentType.directionAllowed(it, transaction) }, BankSplitPaymentType::label) { type ->
                onChange(part.copy(paymentType = type, receiptId = part.receiptId.takeIf { type == BankSplitPaymentType.RECEIPT }))
            }
            SplitChoice("Immobilie: ${propertyName(properties, part.propertyId) ?: "auswählen"}", properties, { it.name.ifBlank { it.adresse } }) {
                onChange(part.copy(propertyId = it.propertyId, unitId = "", receiptId = null))
            }
            if (part.paymentType in BankSplitPaymentType.rentScoped) {
                SplitChoice("Wohneinheit: ${unit ?: "auswählen"}", units, { it.label.ifBlank { it.name } }) { onChange(part.copy(unitId = it.unitId)) }
                OutlinedTextField(part.tenant, { onChange(part.copy(tenant = it)) }, Modifier.fillMaxWidth(),
                    label = { Text("Mieter / Mietverhältnis") }, shape = Ui2.controlShape)
            }
            if (part.paymentType == BankSplitPaymentType.RECEIPT) Ui2SecondaryButton(
                "Beleg: ${receipt?.let(::receiptText) ?: "auswählen"}", onPickReceipt, Modifier.fillMaxWidth())
            OutlinedTextField(part.note, { onChange(part.copy(note = it)) }, Modifier.fillMaxWidth(),
                label = { Text("Notiz (optional)") }, shape = Ui2.controlShape)
            onRemove?.let { TextButton(it, Modifier.testTag("bank_split_remove_$index")) { Text("Teil entfernen", color = MaterialTheme.colorScheme.error) } }
        }
    }
}

@Composable
private fun <T> SplitChoice(text: String, options: List<T>, label: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Ui2SecondaryButton(text, { open = true }, Modifier.fillMaxWidth())
        DropdownMenu(open, { open = false }) {
            options.forEach { option -> DropdownMenuItem({ Text(label(option)) }, { open = false; onSelect(option) }) }
        }
    }
}

@Composable
private fun SplitReceiptPicker(receipts: List<Receipt>, properties: List<PropertyMetadata>, onClose: () -> Unit, onPick: (Receipt) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(receipts, properties, query) {
        receipts.filter { receipt ->
            query.isBlank() || listOf(receipt.aussteller, receipt.datum, receipt.beschreibung, receipt.bruttobetrag.toString(),
                propertyName(properties, receipt.propertyId).orEmpty()).any { it.contains(query, true) }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Beleg auswählen") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Belege suchen") }, shape = Ui2.controlShape)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (matches.isEmpty()) item { Text("Keine passenden Belege.", Modifier.padding(top = 12.dp)) }
                    items(matches, key = { it.id }) { receipt ->
                        TextButton({ onPick(receipt) }) { Text("${receiptText(receipt)} • ${propertyName(properties, receipt.propertyId) ?: "Ohne Immobilie"}") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Schließen") } }
    )
}

/** Bereits gespeicherte Teile einer Buchung ändern oder lösen. */
@Composable
internal fun BankTransactionAssignments(viewModel: ReceiptViewModel, transaction: BankTransaction, assignments: List<BankRentAssignment>) {
    val links by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<BankRentAssignment?>(null) }
    var editAmount by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Ui2Section("Bestehende Aufteilung") {
        assignments.forEach { assignment ->
            val property = properties.firstOrNull { it.propertyId == assignment.propertyId }
            val unit = property?.let(viewModel::getWohneinheitenForProperty)?.firstOrNull { it.unitId == assignment.unitId }?.label
            Column {
                Ui2FactRow(BankSplitPaymentType.label(assignment.paymentType), NumberFormatter.format(assignment.allocatedAmount))
                listOfNotNull(
                    if (assignment.propertyId.isBlank()) null
                    else "${property?.name ?: "Nicht mehr vorhandene Immobilie"} · ${unit ?: "Einheit prüfen"}",
                    assignment.tenantReference.takeIf(String::isNotBlank)?.let { "Mieter/Mietverhältnis: $it" },
                    assignment.note.takeIf(String::isNotBlank)?.let { "Notiz: $it" }
                ).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ editing = assignment; error = null; editAmount = assignment.allocatedAmount.toString().replace('.', ',') }) { Text("Teilbetrag ändern") }
                    TextButton({ scope.launch { viewModel.bankPhase2DServiceForUi().unlinkManualSplitAssignment(assignment.assignmentId) } }) { Text("Zuordnung lösen") }
                }
            }
        }
        val allocated = BankTransactionSplitPolicy.allocatedAmount(transaction.transactionId, links, assignments)
        Text("Gesamt zugeordnet: ${NumberFormatter.format(allocated)} • Rest: ${NumberFormatter.format((transaction.absoluteAmount - allocated).coerceAtLeast(0.0))}",
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }

    editing?.let { assignment ->
        val amount = NumberFieldInput.nonNegative(editAmount, positive = true)
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Teilbetrag ändern") },
            text = {
                OutlinedTextField(editAmount, { editAmount = it; error = null }, label = { Text("Betrag") }, shape = Ui2.controlShape,
                    isError = amount.error != null || error != null, supportingText = { (amount.error ?: error)?.let { Text(it) } })
            },
            confirmButton = {
                Button({
                    amount.value?.let { value -> scope.launch {
                        val result = viewModel.bankPhase2DServiceForUi().changeManualSplitAssignment(assignment.assignmentId, value, true)
                        if (result.success) editing = null else error = result.message
                    } }
                }) { Text("Änderung bestätigen") }
            },
            dismissButton = { TextButton({ editing = null }) { Text("Abbrechen") } }
        )
    }
}
