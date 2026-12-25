@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.darlehen.RestschuldVorschau
import com.example.app.darlehen.Sondertilgung
import com.example.data.AppDatabase
import com.example.data.Loan
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** „Darlehen“ einer Immobilie: Restschuld mit Vorschau, Darlehen, Schuldzinsen und Zinsbelege. */
@Composable
internal fun LoansScreen(viewModel: ReceiptViewModel, propertyId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val database = remember(context) { AppDatabase.getDatabase(context.applicationContext, scope) }
    val allLoans by database.loanDao().getAllLoansFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val allReceipts by database.receiptDao().getAllReceipts().collectAsStateWithLifecycle(initialValue = emptyList())
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val property = properties.firstOrNull { it.propertyId == propertyId }
    val loans = property?.let { ImmobilienManagerProjection.loans(it, allLoans) } ?: allLoans.filter { it.propertyId == propertyId }
    val receipts = allReceipts.filter { it.propertyId == propertyId }
    val assignmentPrefs = remember(context) { com.example.data.PersistentPreferenceInventory.open(context, "loan_interest_assignments") }

    // 0 = neues Darlehen, null = Übersicht.
    var editingId by rememberSaveable(propertyId) { mutableStateOf<Int?>(null) }
    var pendingDelete by remember(propertyId) { mutableStateOf<Loan?>(null) }
    var receiptToAssign by remember(propertyId) { mutableStateOf<Receipt?>(null) }
    var taxYear by rememberSaveable(propertyId) { mutableIntStateOf(LocalDate.now().year) }
    var assignmentVersion by remember(propertyId) { mutableIntStateOf(0) }
    val assignments = remember(loans, receipts, assignmentVersion) {
        receipts.mapNotNull { receipt -> assignmentPrefs.getInt("receipt_${receipt.id}", 0).takeIf { it > 0 }?.let { receipt.id to it } }.toMap()
    }

    fun assignReceipt(receiptId: Int, loanId: Int?) {
        val editor = assignmentPrefs.edit()
        if (loanId == null) editor.remove("receipt_$receiptId") else editor.putInt("receipt_$receiptId", loanId)
        editor.apply()
        assignmentVersion++
        viewModel.syncAllToDriveAutomatically()
    }

    val editing = editingId?.let { id -> if (id == 0) Loan(propertyId = propertyId) else loans.firstOrNull { it.id == id } }
    if (editing != null) {
        LoanEditPage(editing, if (editing.id == 0) "Darlehen hinzufügen" else "Darlehen bearbeiten", property?.name.orEmpty(),
            onDismiss = { editingId = null },
            onSave = { loan -> scope.launch { database.loanDao().upsertLoan(loan); viewModel.syncAllToDriveAutomatically() }; editingId = null },
            onDelete = if (editing.id == 0) null else ({ pendingDelete = editing }))
    } else {
        val active = loans.filter { it.aktiv }
        val interest = LoanInterest(loans, receipts, assignments, taxYear)
        Ui2Page("Darlehen", "${property?.name?.ifBlank { property.adresse } ?: "Immobilie"} · ${loans.size} Darlehen", onBack, "loans") { twoColumns ->
            val add: @Composable () -> Unit = {
                Ui2PrimaryButton("Darlehen hinzufügen", { editingId = 0 }, Modifier.fillMaxWidth().testTag("add_loan_button"), icon = Icons.Default.Add)
            }
            val empty: @Composable () -> Unit = {
                Ui2Card {
                    Text("Keine Darlehen vorhanden.", style = MaterialTheme.typography.titleMedium)
                    LoanNote("Lege das erste Darlehen an, um Restschuld und Schuldzinsen zu sehen.")
                }
            }
            val left: @Composable ColumnScope.() -> Unit = {
                if (active.isNotEmpty()) LoanBalanceCard(property?.name.orEmpty(), active)
                if (loans.isEmpty()) empty()
                LoanInterestCard(interest, { taxYear = it }) { receiptToAssign = it }
            }
            val right: @Composable ColumnScope.() -> Unit = {
                loans.forEachIndexed { index, loan -> LoanCard(loan, interest, loanColor(active.indexOf(loan).takeIf { it >= 0 } ?: index)) { editingId = loan.id } }
                val interestEnd = RestschuldVorschau.naechstesZinsende(loans)
                val currentYear = java.time.LocalDate.now().year
                val special = Sondertilgung.offen(loans, currentYear)
                if (interestEnd != null || special.isNotEmpty()) Ui2Card(Modifier.testTag("loan_next_step")) {
                    Text("Als Nächstes", style = MaterialTheme.typography.titleMedium)
                    interestEnd?.let { (loan, end) ->
                        Text("${loanName(loan)}: Zinsbindung endet ${end.format(monthYear)}", style = MaterialTheme.typography.titleSmall)
                        LoanNote("Anschlussfinanzierung rechtzeitig prüfen")
                    }
                    special.forEachIndexed { index, (loan, amount) ->
                        if (index > 0 || interestEnd != null) Ui2RowDivider()
                        Text("Sondertilgung $currentYear – ${loanName(loan)}", style = MaterialTheme.typography.titleSmall)
                        LoanNote("Noch ${unitMoney(amount)} möglich" + (loan.sondertilgungGeplant.takeIf { it > 0.0 }?.let { planned ->
                            " · geplant ${unitMoney(planned)}" + (CalendarInput.parseIsoDate(loan.sondertilgungGeplantAm)?.let { " am ${DateFormatUtils.format(it)}" } ?: "")
                        } ?: ""))
                    }
                }
                add()
            }
            if (twoColumns) Ui2Columns(left, right) else {
                if (active.isNotEmpty()) LoanBalanceCard(property?.name.orEmpty(), active)
                if (loans.isEmpty()) empty()
                right()
                LoanInterestCard(interest, { taxYear = it }) { receiptToAssign = it }
            }
        }
    }

    receiptToAssign?.let { receipt ->
        val currentLoanId = assignments[receipt.id]
        AlertDialog(
            onDismissRequest = { receiptToAssign = null }, shape = Ui2.shape,
            title = { Text("Zinsbeleg zuordnen") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text("${DateFormatUtils.safeFormat(receipt.datum)} · ${unitMoney(receipt.bruttobetrag)}", style = MaterialTheme.typography.titleSmall)
                        LoanNote(receipt.aussteller)
                    }
                    items(loans.filter { it.aktiv }, key = { "assign_${it.id}" }) { loan ->
                        Ui2Choice(loanName(loan), currentLoanId == loan.id, Modifier.fillMaxWidth()) { assignReceipt(receipt.id, loan.id); receiptToAssign = null }
                    }
                    if (currentLoanId != null) item {
                        TextButton({ assignReceipt(receipt.id, null); receiptToAssign = null }, Modifier.fillMaxWidth()) {
                            Text("Zuordnung entfernen", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ receiptToAssign = null }) { Text("Abbrechen") } }
        )
    }

    pendingDelete?.let { loan ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null }, shape = Ui2.shape,
            title = { Text("Darlehen löschen?") },
            text = { Text("„${loanName(loan)}“ wird dauerhaft aus der App entfernt. Bereits zugeordnete Zinsbelege bleiben erhalten, sind danach aber nicht mehr mit diesem Darlehen verknüpft.") },
            confirmButton = {
                Button({
                    assignments.filterValues { it == loan.id }.keys.forEach { assignReceipt(it, null) }
                    scope.launch { database.loanDao().deleteLoan(loan.id); viewModel.syncAllToDriveAutomatically() }
                    pendingDelete = null; editingId = null
                }, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text("Löschen") }
            },
            dismissButton = { TextButton({ pendingDelete = null }) { Text("Abbrechen") } }
        )
    }
}

private val monthYear = DateTimeFormatter.ofPattern("MM/yyyy")
internal fun loanName(loan: Loan): String = loan.bezeichnung.ifBlank { "Darlehen #${loan.id}" }

@Composable
private fun LoanNote(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Farbe folgt dem Darlehen, in fester Reihenfolge. */
@Composable
private fun loanColor(index: Int): Color = listOf(MaterialTheme.colorScheme.primary, Ui2Tone.Warning.colors.content,
    MaterialTheme.colorScheme.tertiary, Ui2Tone.Ai.colors.content).getOrElse(index) { MaterialTheme.colorScheme.outline }

private const val PREVIEW_YEARS = 10

@Composable
private fun LoanBalanceCard(propertyName: String, loans: List<Loan>) = Ui2Card(Modifier.testTag("loan_management_card")) {
    val year = LocalDate.now().year
    val balances = remember(loans) { loans.map { loan -> (0..PREVIEW_YEARS).map { RestschuldVorschau.restschuldNach(loan, it * 12) } } }
    val totals = (0..PREVIEW_YEARS).map { at -> balances.sumOf { it[at] } }
    LoanNote("Restschuld $propertyName".trim())
    Text(unitMoney(totals.first()), style = MaterialTheme.typography.headlineMedium)
    val top = totals.max().coerceAtLeast(1.0)
    if (top.isFinite()) Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
        contentDescription = "Restschuld heute ${unitMoney(totals.first())}, in $PREVIEW_YEARS Jahren voraussichtlich ${unitMoney(totals.last())}"
    }.testTag("loan_chart"), Arrangement.spacedBy(6.dp), Alignment.Bottom) {
        totals.indices.forEach { at ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.fillMaxWidth().height(112.dp), Arrangement.spacedBy(2.dp, Alignment.Bottom)) {
                    // Erstes Darlehen unten auf der Grundlinie.
                    balances.indices.reversed().forEach { index ->
                        val height = (balances[index][at] / top * 108).toFloat()
                        if (height > 0f) Box(Modifier.fillMaxWidth().height(height.dp)
                            .background(loanColor(index), if (index == balances.lastIndex) RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp) else RoundedCornerShape(0.dp)))
                    }
                }
                Text(if (at % 5 == 0) "${year + at}" else "", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible)
            }
        }
    }
    Ui2RowDivider()
    LoanTableRow("Darlehen", "Heute", "${year + PREVIEW_YEARS}", null, head = true)
    loans.forEachIndexed { index, loan ->
        LoanTableRow(loanName(loan), unitMoney(balances[index].first()), if (RestschuldVorschau.berechenbar(loan)) unitMoney(balances[index].last()) else "–", loanColor(index))
    }
    if (loans.size > 1) LoanTableRow("Gesamt", unitMoney(totals.first()), unitMoney(totals.last()), null, bold = true)
    LoanNote("Vorschau mit heutigem Zins, ohne Sondertilgung · Raten ${unitMoney(loans.sumOf(RestschuldVorschau::rate))} pro Monat")
    if (loans.any { !RestschuldVorschau.berechenbar(it) }) LoanNote("„–“: Rate oder Tilgung fehlt oder deckt den Zins nicht.")
}

@Composable
private fun LoanTableRow(name: String, today: String, later: String, color: Color?, head: Boolean = false, bold: Boolean = false) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        val style = if (head) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
        val weight = if (bold) FontWeight.Bold else FontWeight.Normal
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(color ?: Color.Transparent))
        Text(name, Modifier.weight(1.1f), style = style, fontWeight = weight)
        Text(today, Modifier.weight(1f), style = style, fontWeight = weight, textAlign = TextAlign.End)
        Text(later, Modifier.weight(1f), style = style, fontWeight = weight, textAlign = TextAlign.End)
    }

@Composable
private fun LoanCard(loan: Loan, interest: LoanInterest, color: Color, onOpen: () -> Unit) =
    Ui2Card(Modifier.clip(Ui2.shape).clickable(onClickLabel = "Darlehen bearbeiten", onClick = onOpen).testTag("loan_card_${loan.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(loanName(loan), style = MaterialTheme.typography.titleSmall)
                LoanNote(listOfNotNull(loan.bank.ifBlank { "Bank nicht angegeben" }, loan.darlehensnummer.takeIf { it.isNotBlank() }?.let { "Nr. $it" },
                    loan.faelligkeitstag.takeIf { it > 0 }?.let { "fällig am $it." }).joinToString(" · "))
            }
            if (!loan.aktiv) Ui2Badge("Beendet", Ui2Tone.Neutral)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Arrangement.spacedBy(6.dp)) {
            LoanFigure("Restschuld", unitMoney(loan.restschuld))
            LoanFigure("Sollzins", "${GermanNumberInput.formatQuantity(loan.sollzinsProzent, minimumDecimals = 2)} %")
            LoanFigure("Rate", RestschuldVorschau.rate(loan).takeIf { it > 0 }?.let(::unitMoney) ?: "–")
        }
        val repaid = RestschuldVorschau.getilgt(loan)
        if (repaid != null) Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth(repaid.toFloat()).fillMaxHeight().clip(CircleShape).background(color))
        }
        LoanNote(listOfNotNull(repaid?.let { "${DashboardPresentation.percent(it.toFloat())} von ${unitMoney(loan.darlehensbetrag)} getilgt" },
            CalendarInput.parseIsoDate(loan.zinsbindungBis)?.let { "Zinsbindung bis ${it.format(monthYear)}" }).joinToString(" · "))
        LoanNote("Zinsen ${interest.year}: Plan ${unitMoney(estimatedAnnualInterest(loan))} · Ist ${unitMoney(interest.actual(loan))} · Vermietungsanteil ${GermanNumberInput.formatQuantity(loan.vermietungsanteilProzent)} %")
    }

@Composable
private fun LoanFigure(label: String, value: String) = Column { LoanNote(label); Text(value, style = MaterialTheme.typography.titleSmall) }

@Composable
private fun LoanInterestCard(interest: LoanInterest, onYear: (Int) -> Unit, onAssign: (Receipt) -> Unit) = Ui2Card(Modifier.testTag("loan_interest_card")) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Schuldzinsen ${interest.year}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        IconButton({ onYear(interest.year - 1) }, Modifier.testTag("loan_year_previous")) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Vorheriges Steuerjahr") }
        IconButton({ onYear(interest.year + 1) }, Modifier.testTag("loan_year_next")) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Nächstes Steuerjahr") }
    }
    Ui2FactRow("Zins-Planwert/Jahr", unitMoney(interest.plan))
    Ui2FactRow("Tatsächlich gezahlte Schuldzinsen", unitMoney(interest.actual))
    Ui2FactRow("Abweichung Ist – Plan", unitMoney(interest.actual - interest.plan))
    LoanNote("Ist-Wert = zugeordnete Zinsbelege × Vermietungsanteil. Tilgung wird nicht als Schuldzins gerechnet.")
    if (interest.unmatched > 0) Ui2Badge("${interest.unmatched} Zinsbeleg${if (interest.unmatched == 1) "" else "e"} noch nicht zugeordnet", Ui2Tone.Warning)
    Ui2RowDivider()
    if (interest.receipts.isEmpty()) LoanNote("Keine Zinsbelege für ${interest.year} gefunden.")
    else LoanNote("Die App erkennt Belege der Kategorie Kreditzinsen. Du bestätigst nur das zugehörige Darlehen.")
    interest.receipts.forEach { receipt ->
        val loan = interest.loanOf(receipt)
        Ui2ListRow(receipt.aussteller.ifBlank { "Zinsbeleg" }, Modifier.testTag("loan_receipt_${receipt.id}"),
            "${DateFormatUtils.safeFormat(receipt.datum)} · ${loan?.let(::loanName) ?: "Noch nicht zugeordnet"}",
            Icons.AutoMirrored.Outlined.ReceiptLong, if (loan == null) Ui2Tone.Warning else Ui2Tone.Success, onClick = { onAssign(receipt) }) {
            Text(unitMoney(receipt.bruttobetrag), style = MaterialTheme.typography.titleSmall)
        }
    }
}
