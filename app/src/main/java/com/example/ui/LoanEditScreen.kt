package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.Loan
import com.example.util.DateFormatUtils
import java.time.LocalDate

/** „Darlehen bearbeiten“ und „Darlehen hinzufügen“. Regeln: [LoanInputValidation]. */
@Composable
internal fun LoanEditPage(
    initial: Loan,
    title: String,
    propertyName: String,
    onDismiss: () -> Unit,
    onSave: (Loan) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val dateFields = rememberDateFieldValidation()
    var bezeichnung by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.bezeichnung) }
    var bank by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.bank) }
    var darlehensbetrag by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(LoanInputValidation.prefill(initial.darlehensbetrag, blankZero = initial.id == 0)) }
    var restschuld by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(LoanInputValidation.prefill(initial.restschuld, blankZero = initial.id == 0)) }
    var sollzins by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(LoanInputValidation.prefill(initial.sollzinsProzent, blankZero = initial.id == 0)) }
    var tilgung by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(LoanInputValidation.prefill(initial.tilgungProzent, blankZero = true)) }
    var rate by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(LoanInputValidation.prefill(initial.monatlicheRate, blankZero = true)) }
    var startDatum by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.startDatum) }
    var zinsbindungBis by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.zinsbindungBis) }
    var laufzeitBis by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.laufzeitBis) }
    var vermietungsanteil by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(LoanInputValidation.prefill(initial.vermietungsanteilProzent, blankZero = false)) }
    var notiz by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.notiz) }
    var aktiv by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.aktiv) }
    var darlehensnummer by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.darlehensnummer) }
    var abbuchungskonto by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.abbuchungskonto) }
    var faelligAm by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.faelligkeitstag.takeIf { it > 0 }?.toString().orEmpty()) }
    var ersteRate by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.ersteRate) }
    val year = LocalDate.now().year
    var sonderErlaubt by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(LoanInputValidation.prefill(initial.sondertilgungProJahr, blankZero = true)) }
    var sonderGeleistet by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(if (initial.sondertilgungJahr == year) LoanInputValidation.prefill(initial.sondertilgungGeleistet, blankZero = true) else "") }
    val paidBefore = rememberSaveable(initial.id, initial.propertyId) { sonderGeleistet }
    var sonderGeplant by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(LoanInputValidation.prefill(initial.sondertilgungGeplant, blankZero = true)) }
    var sonderGeplantAm by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(initial.sondertilgungGeplantAm) }
    var validationError by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf<String?>(null) }
    var attemptedSave by rememberSaveable(initial.id, initial.propertyId) { mutableStateOf(false) }
    fun currentNumberResults() = mapOf(
        LoanInputValidation.Field.AMOUNT to LoanInputValidation.parse(darlehensbetrag, LoanInputValidation.Field.AMOUNT),
        LoanInputValidation.Field.BALANCE to LoanInputValidation.parse(restschuld, LoanInputValidation.Field.BALANCE),
        LoanInputValidation.Field.INTEREST to LoanInputValidation.parse(sollzins, LoanInputValidation.Field.INTEREST),
        LoanInputValidation.Field.REPAYMENT to LoanInputValidation.parse(tilgung, LoanInputValidation.Field.REPAYMENT),
        LoanInputValidation.Field.MONTHLY to LoanInputValidation.parse(rate, LoanInputValidation.Field.MONTHLY),
        LoanInputValidation.Field.RENTED to LoanInputValidation.parse(vermietungsanteil, LoanInputValidation.Field.RENTED),
        LoanInputValidation.Field.SPECIAL_ALLOWED to LoanInputValidation.parse(sonderErlaubt, LoanInputValidation.Field.SPECIAL_ALLOWED),
        LoanInputValidation.Field.SPECIAL_PAID to LoanInputValidation.parse(sonderGeleistet, LoanInputValidation.Field.SPECIAL_PAID),
        LoanInputValidation.Field.SPECIAL_PLANNED to LoanInputValidation.parse(sonderGeplant, LoanInputValidation.Field.SPECIAL_PLANNED)
    )
    val numberResults = currentNumberResults()
    fun fieldError(field: LoanInputValidation.Field): String? = numberResults.getValue(field).let {
        if (attemptedSave || it.status == LoanInputValidation.Status.INVALID_STORED) it.error else null
    }
    val chronologyErrors = LoanInputValidation.dateErrors(startDatum, zinsbindungBis, laufzeitBis, ersteRate, sonderGeplantAm)
    val chronologyWarning = LoanInputValidation.dateWarning(zinsbindungBis, laufzeitBis)

    val numericKeyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    val expandedNumbers = LocalDensity.current.fontScale >= 1.3f

    fun save() {
        attemptedSave = true
        // Validate the latest state at the write boundary, even before the next UI frame.
        val currentNumbers = currentNumberResults()
        val currentDateErrors = LoanInputValidation.dateErrors(startDatum, zinsbindungBis, laufzeitBis, ersteRate, sonderGeplantAm)
        val dueDay = LoanInputValidation.dueDay(faelligAm)
        if (!dateFields.isValid) { validationError = DateFormatUtils.INPUT_ERROR; return }
        if (currentNumbers.values.any { it.error != null } || currentDateErrors.isNotEmpty() || dueDay == null) {
            validationError = "Bitte die markierten Felder korrigieren."
            return
        }
        val original = requireNotNull(currentNumbers.getValue(LoanInputValidation.Field.AMOUNT).value)
        val balance = requireNotNull(currentNumbers.getValue(LoanInputValidation.Field.BALANCE).value)
        val interest = requireNotNull(currentNumbers.getValue(LoanInputValidation.Field.INTEREST).value)
        val repayment = requireNotNull(currentNumbers.getValue(LoanInputValidation.Field.REPAYMENT).value)
        val monthly = requireNotNull(currentNumbers.getValue(LoanInputValidation.Field.MONTHLY).value)
        val rented = requireNotNull(currentNumbers.getValue(LoanInputValidation.Field.RENTED).value)
        when {
            bezeichnung.isBlank() -> validationError = "Bitte eine Bezeichnung eingeben."
            else -> onSave(
                initial.copy(
                    bezeichnung = bezeichnung.trim(),
                    bank = bank.trim(),
                    darlehensbetrag = original,
                    restschuld = balance,
                    sollzinsProzent = interest,
                    tilgungProzent = repayment,
                    monatlicheRate = monthly,
                    startDatum = startDatum.trim(),
                    zinsbindungBis = zinsbindungBis.trim(),
                    laufzeitBis = laufzeitBis.trim(),
                    vermietungsanteilProzent = rented,
                    notiz = notiz.trim(),
                    aktiv = aktiv,
                    darlehensnummer = darlehensnummer.trim(),
                    abbuchungskonto = abbuchungskonto.trim(),
                    faelligkeitstag = dueDay,
                    ersteRate = ersteRate.trim(),
                    sondertilgungProJahr = requireNotNull(currentNumbers.getValue(LoanInputValidation.Field.SPECIAL_ALLOWED).value),
                    // Ein unverändertes Feld lässt auch die gespeicherte Zahlung eines Vorjahres stehen.
                    sondertilgungGeleistet = if (sonderGeleistet == paidBefore) initial.sondertilgungGeleistet
                        else requireNotNull(currentNumbers.getValue(LoanInputValidation.Field.SPECIAL_PAID).value),
                    sondertilgungJahr = if (sonderGeleistet == paidBefore) initial.sondertilgungJahr else year,
                    sondertilgungGeplant = requireNotNull(currentNumbers.getValue(LoanInputValidation.Field.SPECIAL_PLANNED).value),
                    sondertilgungGeplantAm = sonderGeplantAm.trim()
                )
            )
        }
    }

    Ui2Page(title, propertyName, onDismiss, "loan_editor") { twoColumns ->
        BackHandler(onBack = onDismiss)
        val money: @Composable (LoanInputValidation.Field, String, Modifier, (String) -> Unit) -> Unit = { field, value, modifier, onValue ->
            val problem = fieldError(field)
            OutlinedTextField(value, onValue, modifier.testTag("loan_field_${field.name}"), label = { Text(if (field == LoanInputValidation.Field.SPECIAL_PAID) "$year geleistet €" else field.label) }, isError = problem != null, singleLine = true,
                supportingText = problem?.let { { Text(it, Modifier.fillMaxWidth().testTag("loan_error_${field.name}")) } }, keyboardOptions = numericKeyboard)
        }
        val pair: @Composable (@Composable (Modifier) -> Unit, @Composable (Modifier) -> Unit) -> Unit = { first, second ->
            if (expandedNumbers) { first(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth()) }
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { first(Modifier.weight(1f)); second(Modifier.weight(1f)) }
        }
        val left: @Composable ColumnScope.() -> Unit = {
            Ui2Card {
                Text("Darlehen", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(bezeichnung, { bezeichnung = it }, Modifier.fillMaxWidth().testTag("loan_name"), label = { Text("Bezeichnung*") }, singleLine = true)
                OutlinedTextField(bank, { bank = it }, Modifier.fillMaxWidth(), label = { Text("Bank / Kreditgeber") }, singleLine = true)
                OutlinedTextField(darlehensnummer, { darlehensnummer = it }, Modifier.fillMaxWidth().testTag("loan_number"), label = { Text("Darlehensnummer") }, singleLine = true)
                OutlinedTextField(abbuchungskonto, { abbuchungskonto = it }, Modifier.fillMaxWidth().testTag("loan_account"), label = { Text("Abbuchungskonto") }, singleLine = true)
            }
            Ui2Card {
                Text("Betrag, Zins und Rate", style = MaterialTheme.typography.titleMedium)
                pair({ m -> money(LoanInputValidation.Field.AMOUNT, darlehensbetrag, m) { darlehensbetrag = it } },
                    { m -> money(LoanInputValidation.Field.BALANCE, restschuld, m) { restschuld = it } })
                pair({ m -> money(LoanInputValidation.Field.INTEREST, sollzins, m) { sollzins = it } },
                    { m -> money(LoanInputValidation.Field.REPAYMENT, tilgung, m) { tilgung = it } })
                val dayError = LoanInputValidation.DAY_ERROR.takeIf { attemptedSave && LoanInputValidation.dueDay(faelligAm) == null }
                pair({ m -> money(LoanInputValidation.Field.MONTHLY, rate, m) { rate = it } },
                    { m -> OutlinedTextField(faelligAm, { faelligAm = it }, m.testTag("loan_due_day"), label = { Text("Fällig am (Tag)") }, isError = dayError != null, singleLine = true,
                        supportingText = dayError?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) })
                money(LoanInputValidation.Field.RENTED, vermietungsanteil, Modifier.fillMaxWidth()) { vermietungsanteil = it }
            }
        }
        fun shown(key: String): String? = chronologyErrors[key]?.takeIf { attemptedSave }
        val right: @Composable ColumnScope.() -> Unit = {
            Ui2Card(Modifier.testTag("loan_special")) {
                Text("Sondertilgung", style = MaterialTheme.typography.titleMedium)
                pair({ m -> money(LoanInputValidation.Field.SPECIAL_ALLOWED, sonderErlaubt, m) { sonderErlaubt = it } },
                    { m -> money(LoanInputValidation.Field.SPECIAL_PAID, sonderGeleistet, m) { sonderGeleistet = it } })
                money(LoanInputValidation.Field.SPECIAL_PLANNED, sonderGeplant, Modifier.fillMaxWidth()) { sonderGeplant = it }
                AppDateField(sonderGeplantAm, { sonderGeplantAm = it }, "Geplant am", Modifier.fillMaxWidth(), isError = shown("planned") != null,
                    supportingText = shown("planned")?.let { { Text(it) } }, onValidityChange = { dateFields.update("sonderGeplantAm", it) })
                val allowed = numberResults.getValue(LoanInputValidation.Field.SPECIAL_ALLOWED).value
                val paid = numberResults.getValue(LoanInputValidation.Field.SPECIAL_PAID).value
                if (allowed != null && paid != null && allowed > 0.0) Ui2Badge(
                    if (paid > allowed) "$year ${unitMoney(paid - allowed)} mehr als vereinbart" else "$year noch ${unitMoney(allowed - paid)} Sondertilgung möglich",
                    if (paid > allowed) Ui2Tone.Warning else Ui2Tone.Success, Modifier.testTag("loan_special_left"))
            }
            Ui2Card {
                Text("Laufzeit und Termine", style = MaterialTheme.typography.titleMedium)
                AppDateField(startDatum, { startDatum = it }, "Start", Modifier.fillMaxWidth(), isError = shown("start") != null,
                    supportingText = shown("start")?.let { { Text(it) } }, onValidityChange = { dateFields.update("startDatum", it) })
                AppDateField(ersteRate, { ersteRate = it }, "Erste Rate", Modifier.fillMaxWidth(), isError = shown("first") != null,
                    supportingText = shown("first")?.let { { Text(it) } }, onValidityChange = { dateFields.update("ersteRate", it) })
                AppDateField(zinsbindungBis, { zinsbindungBis = it }, "Zinsbindung bis", Modifier.fillMaxWidth(), isError = shown("binding") != null,
                    supportingText = shown("binding")?.let { { Text(it) } }, onValidityChange = { dateFields.update("zinsbindungBis", it) })
                AppDateField(laufzeitBis, { laufzeitBis = it }, "Geplantes Laufzeitende", Modifier.fillMaxWidth(), isError = shown("end") != null,
                    supportingText = shown("end")?.let { { Text(it) } } ?: chronologyWarning?.let { { Text(it, color = Ui2Tone.Warning.colors.content) } },
                    onValidityChange = { dateFields.update("laufzeitBis", it) })
            }
            Ui2Card {
                OutlinedTextField(notiz, { notiz = it }, Modifier.fillMaxWidth(), label = { Text("Notiz") }, minLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Darlehen aktiv", style = MaterialTheme.typography.titleSmall)
                        Text("Deaktivieren, wenn abgelöst/beendet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(aktiv, { aktiv = it })
                }
            }
            validationError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall) }
            Ui2PrimaryButton("Darlehen speichern", ::save, Modifier.fillMaxWidth().testTag("save_loan_button"))
            Ui2SecondaryButton("Abbrechen", onDismiss, Modifier.fillMaxWidth().testTag("loan_cancel"))
            if (onDelete != null) TextButton(onDelete, Modifier.fillMaxWidth().testTag("loan_delete")) { Text("Darlehen löschen", color = MaterialTheme.colorScheme.error) }
        }
        if (twoColumns) Ui2Columns(left, right) else { left(); right() }
    }
}
