@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.util.DateFormatUtils
import java.time.LocalDate

/** „Mietverlauf“ einer Einheit: Vertrag, vorheriger Zeitraum und Mietanpassung. Regeln: [RentPlanInput]. */
@Composable
internal fun RentPlanPage(
    unit: WohneinheitStatus,
    propertyName: String,
    nebenkostenInitial: Double,
    sonstigeInitial: Double,
    periods: List<TenantPeriod>,
    onDismiss: () -> Unit,
    onSave: (ValidRentPlan) -> Unit,
    storeError: String? = null,
    incomeBreakdown: Map<String, Double> = emptyMap()
) {
    BackHandler(onBack = onDismiss)
    val previous = periods.filterNot { it.active }.maxByOrNull { RentOverviewPresentation.date(it.endDate) ?: LocalDate.MIN }
    val previousEnd = periods.filterNot { it.active }.mapNotNull { RentOverviewPresentation.date(it.endDate) }.maxOrNull()
    val dateFields = rememberDateFieldValidation()
    var mode by rememberSaveable { mutableStateOf(RentPlanEditMode.CORRECT_EXISTING) }
    var kalt by rememberSaveable { mutableStateOf(GermanNumberInput.formatForInput(unit.kaltmiete)) }
    var nk by rememberSaveable { mutableStateOf(GermanNumberInput.formatForInput(nebenkostenInitial)) }
    var other by rememberSaveable { mutableStateOf(GermanNumberInput.formatForInput(sonstigeInitial)) }
    var correctionStart by rememberSaveable { mutableStateOf(unit.mietvertragsstart) }
    var changeDate by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var largeChange by remember { mutableStateOf<ValidRentPlan?>(null) }
    val correcting = mode == RentPlanEditMode.CORRECT_EXISTING
    val date = if (correcting) correctionStart else changeDate

    fun save() {
        if (!dateFields.isValid) { error = DateFormatUtils.INPUT_ERROR; return }
        error = RentPlanInput.error(kalt, nk, other, date, previousEnd, mode)
        if (error != null) return
        val plan = ValidRentPlan(RentPlanInput.amount(kalt)!!, RentPlanInput.amount(nk)!!, RentPlanInput.amount(other)!!, date.trim(), mode)
        val suspicious = !correcting && (RentPlanInput.needsLargeChangeConfirmation(unit.kaltmiete, plan.kalt) ||
            RentPlanInput.needsLargeChangeConfirmation(nebenkostenInitial, plan.nk) ||
            RentPlanInput.needsLargeChangeConfirmation(sonstigeInitial, plan.other))
        if (suspicious) largeChange = plan else onSave(plan)
    }

    Ui2Page("Mietverlauf", listOf(propertyName, unit.label).filter(String::isNotBlank).joinToString(" · "), onDismiss, "rent_plan") { twoColumns ->
        val overview: @Composable ColumnScope.() -> Unit = {
            Ui2Card(Modifier.testTag("rent_plan_current")) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Aktueller Mietvertrag", style = MaterialTheme.typography.titleMedium)
                    val let = unitIsLet(unit.status)
                    Ui2Badge(if (let) "Laufend" else unit.status.ifBlank { "Leerstand" }, if (let) Ui2Tone.Success else Ui2Tone.Neutral)
                }
                RentPeriodRow(unit.mieter.ifBlank { "Mieter nicht hinterlegt" },
                    unit.mietvertragsstart.ifBlank { null }?.let { "Seit ${DateFormatUtils.safeFormat(it)}" } ?: "Mietbeginn nicht hinterlegt",
                    unit.kaltmiete, nebenkostenInitial + sonstigeInitial, Ui2Tone.Success)
            }
            if (previous != null) Ui2Card(Modifier.testTag("rent_plan_previous")) {
                Text("Vorheriger Mietzeitraum", style = MaterialTheme.typography.titleMedium)
                val last = previous.amountsAt(RentOverviewPresentation.date(previous.endDate) ?: LocalDate.now())
                RentPeriodRow(previous.tenantName.ifBlank { "Mieter nicht hinterlegt" }, "Bis ${DateFormatUtils.safeFormat(previous.endDate)}",
                    last.kaltmiete, last.nebenkosten + last.sonstige, Ui2Tone.Neutral)
            }
            if (incomeBreakdown.isNotEmpty()) Ui2Card {
                Text("Ist-Aufteilung im ausgewählten Jahr", style = MaterialTheme.typography.titleMedium)
                incomeBreakdown.forEach { (category, amount) -> Ui2FactRow(category, unitMoney(amount)) }
            }
        }
        val editor: @Composable ColumnScope.() -> Unit = {
            Ui2Card {
                Text("Mietanpassung", style = MaterialTheme.typography.titleMedium)
                Column(Modifier.selectableGroup()) {
                    RentModeRow("Neue Miete ab Datum", "Frühere Monate bleiben unverändert.", Icons.Outlined.CalendarMonth, !correcting, "rent_plan_mode_change") {
                        mode = RentPlanEditMode.CHANGE_FROM_DATE; error = null
                    }
                    Ui2RowDivider()
                    RentModeRow("Angaben korrigieren", "Berichtigt den laufenden Mietabschnitt, z. B. nach einer Fehleingabe.", Icons.Outlined.Edit, correcting, "rent_plan_mode_correction") {
                        mode = RentPlanEditMode.CORRECT_EXISTING; error = null
                    }
                }
                RentAmountField(kalt, "Kaltmiete / Monat €", "rent_plan_cold") { kalt = it; error = null }
                RentAmountField(nk, "Nebenkostenvorauszahlung / Monat €", "rent_plan_utilities") { nk = it; error = null }
                RentAmountField(other, "Sonstige Mietbestandteile / Monat €", "rent_plan_other") { other = it; error = null }
                AppDateField(date, { if (correcting) correctionStart = it else changeDate = it; error = null },
                    label = if (correcting) "Mietbeginn" else "Miete gültig ab*", modifier = Modifier.fillMaxWidth().testTag("rent_plan_start"),
                    required = !correcting, onValidityChange = { dateFields.update("dateValue", it) })
                Text(if (correcting) "Ohne Mietbeginn gilt der vorhandene Jahres-Sollansatz." else "Mietänderungen sind aktuell nur zum Monatsersten zulässig.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val tone = Ui2Tone.Success.colors
                Surface(shape = Ui2.controlShape, color = tone.container, contentColor = tone.content) {
                    FlowRow(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Outlined.Payments, null, Modifier.size(20.dp))
                            Text(if (correcting || changeDate.isBlank()) "Monatliches Soll" else "Monatliches Soll ab ${DateFormatUtils.safeFormat(changeDate)}", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(unitMoney(listOf(kalt, nk, other).sumOf { RentPlanInput.amount(it) ?: 0.0 }), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            (error ?: storeError)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            Ui2PrimaryButton("Änderung speichern", ::save, Modifier.fillMaxWidth().testTag("rent_plan_save"))
            Text("Sollwerte für die Mietkontrolle. Vorhandene Belege bleiben unverändert.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (twoColumns) Ui2Columns(overview, editor) else { overview(); editor() }
    }

    largeChange?.let { plan ->
        AlertDialog(
            onDismissRequest = { largeChange = null }, shape = Ui2.shape,
            title = { Text("Ungewöhnlich große Mietänderung") },
            text = { Text("Der neue Mietbetrag weicht sehr stark vom bisherigen Wert ab. Bitte prüfen Sie die Eingabe, bevor Sie die Änderung speichern.") },
            confirmButton = { Button({ largeChange = null; onSave(plan) }) { Text("Trotzdem speichern") } },
            dismissButton = { TextButton({ largeChange = null }) { Text("Eingabe prüfen") } }
        )
    }
}

@Composable
private fun RentPeriodRow(tenant: String, time: String, cold: Double, extra: Double, tone: Ui2Tone) =
    Ui2ListRow(tenant, subtitle = time, icon = Icons.Outlined.PersonOutline, tone = tone) {
        Column(horizontalAlignment = Alignment.End) {
            Text(unitMoney(cold), style = MaterialTheme.typography.titleSmall)
            if (extra > 0.0) Text("+ ${unitMoney(extra)} NK", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

@Composable
private fun RentModeRow(title: String, detail: String, icon: ImageVector, active: Boolean, tag: String, onSelect: () -> Unit) =
    Ui2ListRow(title, Modifier.selectable(active, role = Role.RadioButton, onClick = onSelect).testTag(tag), detail, icon, Ui2Tone.Success) {
        RadioButton(active, null)
    }

@Composable
private fun RentAmountField(value: String, label: String, tag: String, onValue: (String) -> Unit) =
    OutlinedTextField(value, onValue, Modifier.fillMaxWidth().testTag(tag), label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
