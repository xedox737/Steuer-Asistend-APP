package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.mieteingang.Mietziel
import com.example.data.*
import java.time.YearMonth

private fun parseMoney(value: String): Double? = NumberFieldInput.nonNegative(value, positive = true).value
private fun monthText(month: String): String = runCatching { monthLabel(YearMonth.parse(month)) }.getOrDefault(month)

private fun rentHint(rent: BankRentSuggestion): String? = when (rent.conflictState) {
    RentConflictState.MONTH_CONFLICT -> "Der Mietmonat ist nicht eindeutig. Bitte prüfen."
    RentConflictState.MULTIPLE_CANDIDATES -> "Die Zahlung passt auch zu einer anderen Einheit. Bitte prüfen."
    RentConflictState.OVERPAYMENT -> "Es wurde mehr bezahlt, als noch offen ist."
    RentConflictState.ALREADY_PAID -> "Die Miete für diesen Monat ist bereits bezahlt."
    RentConflictState.SPECIAL_PAYMENT -> "Das könnte eine Kaution oder Nachzahlung sein."
    RentConflictState.LARGE_AMOUNT_DIFFERENCE -> "Der Betrag weicht deutlich von der Miete ab."
    else -> null
}

/** Vorschlag, die Zahlung als Miete zu werten. Erst die Bestätigung ordnet sie zu; [rest] ist der noch freie Teil der Zahlung. */
@Composable
internal fun BankRentPayment(viewModel: ReceiptViewModel, transaction: BankTransaction, rent: BankRentSuggestion, unit: WohneinheitStatus?, rest: Double) {
    var partial by rememberSaveable(transaction.transactionId) { mutableStateOf(false) }
    Ui2Section("Mögliche Mietzahlung", Modifier.testTag("bank_rent")) {
        Text("${rent.tenantName.ifBlank { "Mieter nicht hinterlegt" }} · ${rent.unitName} · ${monthText(rent.rentMonth)}", style = MaterialTheme.typography.titleSmall)
        Text("${rent.score} % Übereinstimmung", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row {
            listOf("Erwartet" to rent.expectedAmount, "Erhalten" to transaction.amount).forEach { (label, amount) ->
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(NumberFormatter.format(amount), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        rentHint(rent)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Ui2Tone.Warning.colors.content) }
        Ui2PrimaryButton("Als Miete bestätigen", { viewModel.confirmBankRentSuggestion(rent, allocatedAmount = rest) },
            Modifier.fillMaxWidth().testTag("bank_rent_confirm"))
        Ui2SecondaryButton("Nur Teilbetrag bestätigen", { partial = true }, Modifier.fillMaxWidth())
        if (unit != null) Ui2SecondaryButton("Mietbeleg prüfen/anlegen", { viewModel.startRentReceiptFromBankTransaction(transaction, unit, rent.tenantName) }, Modifier.fillMaxWidth())
        TextButton({ viewModel.dismissBankRentSuggestion(transaction.transactionId) }) { Text("Das ist keine Miete") }
    }
    if (partial) PartialRentDialog(rent, { partial = false }) { amount ->
        viewModel.confirmBankRentSuggestion(rent, asPartial = true, allocatedAmount = amount)
        partial = false
    }
}

@Composable
internal fun PartialRentDialog(suggestion: BankRentSuggestion, onDismiss: () -> Unit, onConfirm: (Double) -> Unit) {
    var amount by remember(suggestion.transactionId) { mutableStateOf(NumberFieldInput.prefill(minOf(suggestion.actualAmount, suggestion.expectedAmount))) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Teilzahlung bestätigen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Offener Rest vor dieser Zahlung: ${NumberFormatter.format(suggestion.expectedAmount - (suggestion.expectedAmount - suggestion.remainingAmount - suggestion.actualAmount).coerceAtLeast(0.0))}", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(amount, { amount = it }, isError = NumberFieldInput.nonNegative(amount, positive = true).error != null, supportingText = { NumberFieldInput.nonNegative(amount, positive = true).error?.let { Text(it, modifier = Modifier.fillMaxWidth()) } }, label = { Text("Zuzuordnender Betrag €") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            }
        },
        confirmButton = { Button(onClick = { parseMoney(amount)?.let(onConfirm) }) { Text("Bestätigen") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

/** Miete selbst zuordnen: Immobilie, Einheit, Mietmonat und Mieter werden nur aus Vorhandenem gewählt. */
@Composable
internal fun BankRentAssignDialog(viewModel: ReceiptViewModel, transaction: BankTransaction, rent: BankRentSuggestion?, rest: Double, onDismiss: () -> Unit) {
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    var propertyId by rememberSaveable { mutableStateOf(rent?.propertyId ?: transaction.propertyId) }
    var unitId by rememberSaveable { mutableStateOf(rent?.unitId ?: transaction.unitId) }
    var monthValue by rememberSaveable { mutableStateOf(rent?.rentMonth ?: transaction.bookingDate.take(7)) }
    var tenant by rememberSaveable { mutableStateOf(rent?.tenantReference.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(NumberFieldInput.prefill(rest)) }
    val month = runCatching { YearMonth.parse(monthValue) }.getOrElse { YearMonth.now() }
    val property = properties.firstOrNull { it.propertyId == propertyId }
    val units = property?.let(viewModel::getWohneinheitenForProperty).orEmpty()
    val unit = units.firstOrNull { PropertyUnitScopedData.stableUnitId(propertyId, it) == unitId }
    val target by key(propertyId, unitId, month) {
        produceState<Mietziel?>(null) { if (unit != null) value = viewModel.rentTarget(propertyId, unitId, month) }
    }
    val tenants = target?.mietverhaeltnisse.orEmpty()
    val chosenTenant = tenants.singleOrNull() ?: tenants.firstOrNull { it.referenz == tenant }
    val entered = NumberFieldInput.nonNegative(amount, positive = true)
    val amountError = entered.error ?: "Höchstens ${NumberFormatter.format(rest)} sind noch frei.".takeIf { (entered.value ?: 0.0) > rest + BankAllocationPolicy.MONEY_TOLERANCE }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Miete zuordnen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("bank_rent_assign"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Ui2Dropdown("Immobilie", property, properties, { it.name.ifBlank { it.adresse } }, "bank_rent_property", Ui2MenuIcons.property) {
                    propertyId = it.propertyId; unitId = ""
                }
                Ui2Dropdown("Einheit", unit, units, { it.name }, "bank_rent_unit", Ui2MenuIcons.unit) { unitId = PropertyUnitScopedData.stableUnitId(propertyId, it) }
                UnitMonthPicker(month) { monthValue = it.toString() }
                if (tenants.size > 1) Ui2Dropdown("Mieter", chosenTenant, tenants, { it.name.ifBlank { "Ohne Namen" } }, "bank_rent_tenant", Ui2MenuIcons.person) { tenant = it.referenz }
                else chosenTenant?.name?.takeIf(String::isNotBlank)?.let { Ui2FactRow("Mieter", it) }
                target?.let {
                    if (it.soll > 0.01) Ui2FactRow("Miete im Monat", NumberFormatter.format(it.soll))
                    else Text("Für diesen Monat ist keine Miete hinterlegt.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedTextField(amount, { amount = it }, Modifier.fillMaxWidth().testTag("bank_rent_amount"), label = { Text("Betrag") }, suffix = { Text("€") },
                    isError = amountError != null, supportingText = amountError?.let { { Text(it) } }, singleLine = true, shape = Ui2.controlShape,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        },
        confirmButton = {
            Button({
                viewModel.confirmManualBankRentAssignment(transaction.transactionId, propertyId, unitId, month.toString(), chosenTenant!!.referenz, entered.value!!)
                onDismiss()
            }, enabled = unit != null && chosenTenant != null && (target?.soll ?: 0.0) > 0.01 && amountError == null && entered.value != null) { Text("Zuordnen") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } }
    )
}

private fun loanName(loan: Loan?, id: Int): String = loan?.let { it.bezeichnung.ifBlank { it.bank } }?.ifBlank { null } ?: "Darlehen $id"

private fun loanPaymentLabel(type: String): String = when (type) {
    BankLoanPaymentType.REGULAERE_RATE -> "Darlehensrate"
    BankLoanPaymentType.SONDERTILGUNG -> "Sondertilgung"
    BankLoanPaymentType.GEBUEHR -> "Gebühr"
    BankLoanPaymentType.KORREKTUR_ERSTATTUNG -> "Erstattung"
    else -> "Darlehenszahlung"
}

/**
 * Vorschläge je Buchung samt den Buchungen, für die sie berechnet wurden. So ist erkennbar, ob schon fertig gerechnet ist
 * oder ob noch ein älterer Stand dasteht.
 */
internal class BankVorschlaege<T>(treffer: Map<String, T>, private val buchungen: List<BankTransaction>?) : Map<String, T> by treffer {
    fun fertigFuer(aktuell: List<BankTransaction>) = buchungen === aktuell
}

/** Vorschläge für ein Darlehen; null, solange noch gerechnet wird. Der Vergleich mit früheren Buchungen läuft im Hintergrund und nur für die geöffnete Zahlung. */
@Composable
internal fun rememberLoanSuggestions(viewModel: ReceiptViewModel, transaction: BankTransaction, loans: List<Loan>, account: BankAccount?): List<BankLoanSuggestion>? {
    val transactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    val rules by viewModel.bankLearningRules.collectAsStateWithLifecycle()
    val found by key(transaction, loans, account, transactions, rules) {
        produceState<List<BankLoanSuggestion>?>(if (loans.isEmpty()) emptyList() else null) {
            if (loans.isNotEmpty()) value = calculateInBackground { BankLoanMatcher.suggestions(transaction, loans, account, transactions, rules) }
        }
    }
    return found
}

/** Vorgeschlagenes Darlehen; erst die Bestätigung ordnet die Zahlung zu. */
@Composable
internal fun BankLoanProposal(viewModel: ReceiptViewModel, transaction: BankTransaction, suggestion: BankLoanSuggestion, loan: Loan) {
    Ui2Section("Mögliche Darlehenszahlung", Modifier.testTag("bank_loan")) {
        Ui2ListRow(loanName(loan, loan.id), subtitle = "${loanPaymentLabel(suggestion.paymentType)} · ${suggestion.score} % Übereinstimmung",
            icon = Icons.Outlined.AccountBalance)
        Ui2FactRow("Rate laut Darlehen", NumberFormatter.format(suggestion.expectedAmount))
        Ui2PrimaryButton(if (suggestion.paymentType == BankLoanPaymentType.REGULAERE_RATE) "Als Darlehensrate bestätigen" else "Dem Darlehen zuordnen",
            { viewModel.confirmBankLoanAssignment(transaction.transactionId, loan.id) }, Modifier.fillMaxWidth().testTag("bank_loan_confirm"))
        if (suggestion.paymentType != BankLoanPaymentType.SONDERTILGUNG && !transaction.isIncome) Ui2SecondaryButton("Als Sondertilgung bestätigen",
            { viewModel.confirmBankLoanAssignment(transaction.transactionId, loan.id, BankLoanPaymentType.SONDERTILGUNG) }, Modifier.fillMaxWidth())
    }
}

/** Bestätigte Darlehenszahlung mit rechnerischer Aufteilung in Zins und Tilgung. */
@Composable
internal fun BankLoanAssigned(viewModel: ReceiptViewModel, assignment: BankLoanAssignment, loan: Loan?) {
    Ui2Section("Darlehen", Modifier.testTag("bank_loan_assigned")) {
        Ui2ListRow(loanName(loan, assignment.loanId), subtitle = listOf(loanPaymentLabel(assignment.paymentType), monthText(assignment.period)).filter(String::isNotBlank).joinToString(" · "),
            icon = Icons.Outlined.AccountBalance, tone = Ui2Tone.Success)
        Ui2FactRow("Zugeordnet", NumberFormatter.format(assignment.allocatedAmount))
        if (assignment.status != BankLoanAssignmentStatus.CONFIRMED)
            Text("Betrag oder Zeitraum weichen vom Darlehen ab. Bitte prüfen.", style = MaterialTheme.typography.bodyMedium, color = Ui2Tone.Warning.colors.content)
        val interest = assignment.proposedInterest
        val principal = assignment.proposedPrincipal
        if (interest != null && principal != null) {
            Ui2FactRow("Davon Zins (berechnet)", NumberFormatter.format(interest))
            Ui2FactRow("Davon Tilgung (berechnet)", NumberFormatter.format(principal))
            Text("Nur zur Orientierung. Für die Steuer zählt die Bescheinigung der Bank.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton({ viewModel.unlinkBankLoanAssignment(assignment.transactionId) }) { Text("Darlehenszuordnung lösen") }
    }
}

/** Darlehen selbst wählen, wenn kein Vorschlag passt. */
@Composable
internal fun BankLoanChoiceDialog(viewModel: ReceiptViewModel, transaction: BankTransaction, loans: List<Loan>, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Darlehen zuordnen") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            loans.forEachIndexed { index, loan ->
                if (index > 0) Ui2RowDivider()
                Ui2ListRow(loanName(loan, loan.id), subtitle = loan.bank, icon = Icons.Outlined.AccountBalance, onClick = {
                    viewModel.confirmBankLoanAssignment(transaction.transactionId, loan.id)
                    onDismiss()
                })
            }
        }
    },
    confirmButton = {},
    dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } }
)

/** Anderer Anteil der Zahlung für einen verknüpften Beleg. */
@Composable
internal fun BankLinkAmountDialog(link: BankReceiptLink, onDismiss: () -> Unit, onConfirm: (Double) -> Unit) {
    var amount by rememberSaveable(link.linkId) { mutableStateOf(NumberFieldInput.prefill(link.allocatedAmount)) }
    val entered = NumberFieldInput.nonNegative(amount, positive = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Teilbetrag ändern") },
        text = {
            OutlinedTextField(amount, { amount = it }, Modifier.fillMaxWidth().testTag("bank_link_amount"), label = { Text("Betrag für diesen Beleg") }, suffix = { Text("€") },
                isError = entered.error != null, supportingText = entered.error?.let { { Text(it) } }, singleLine = true, shape = Ui2.controlShape,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        },
        confirmButton = { Button({ entered.value?.let(onConfirm) }, enabled = entered.value != null) { Text("Übernehmen") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } }
    )
}
