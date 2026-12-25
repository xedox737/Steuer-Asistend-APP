@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.nebenkosten.Abrechnungsablage
import com.example.app.nebenkosten.Abrechnungsdaten
import com.example.app.nebenkosten.GespeicherteAbrechnung
import com.example.app.nebenkosten.Kostenbeleg
import com.example.app.nebenkosten.Nebenkostenabrechnung
import com.example.app.nebenkosten.Umlage
import com.example.app.nebenkosten.Verbrauchsangabe
import com.example.data.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

private fun count(number: Int, one: String, many: String) = "$number ${if (number == 1) one else many}"

/** Stellt die gespeicherten Daten für die Nebenkostenabrechnung zusammen; ändert nichts. */
internal object UtilityStatementSource {
    const val MAIN_CATEGORY = "Betriebs- / Nebenkosten"

    data class Costs(val receipts: List<Kostenbeleg>, val unchecked: Int, val unclearUnit: Int)
    data class Prepayments(val paid: Double, val unclear: Double)

    private fun day(value: String): LocalDate? = CalendarInput.parseIsoDate(value)

    /** Mietverhältnisse der Einheit, die in das Jahr reichen; ohne Mietverlauf zählt der aktuelle Stand der Einheit. */
    fun periods(context: Context, propertyId: String, unit: WohneinheitStatus, year: Int): List<TenantPeriod> {
        val stored = TenantHistoryStore.load(context, propertyId, PropertyUnitScopedData.stableUnitId(propertyId, unit), unit.name)
        val all = stored.ifEmpty {
            if (!unitIsLet(unit.status) || unit.mieter.isBlank()) emptyList() else listOf(TenantPeriod(
                -PropertyUnitScopedData.stableUnitId(propertyId, unit).hashCode().toLong(), unit.name, unit.mieter, unit.mietvertragsstart, "",
                unit.kaltmiete, PropertyUnitScopedData.rentValue(context, propertyId, unit, "nk"), PropertyUnitScopedData.rentValue(context, propertyId, unit, "other")))
        }
        val first = LocalDate.of(year, 1, 1); val last = LocalDate.of(year, 12, 31)
        return all.filter { (day(it.startDate) ?: LocalDate.MIN) <= last && (day(it.endDate) ?: LocalDate.MAX) >= first }
    }

    fun costs(propertyId: String, units: List<WohneinheitStatus>, receipts: List<Receipt>, year: Int): Costs {
        val candidates = receipts.filter { it.propertyId == propertyId && it.hauptkategorie == MAIN_CATEGORY &&
            it.deletionStatus in setOf("", "ACTIVE") && day(it.datum)?.year == year && it.exportStatus != "AUSGESCHLOSSEN" }
        val (checked, unchecked) = candidates.partition { it.pruefstatus in setOf("GEPRUEFT", "KORRIGIERT") &&
            it.exportStatus !in setOf("ENTWURF", "KI_VORSCHLAG", "ZU_PRUEFEN") }
        var unclear = 0
        val costs = checked.mapNotNull { receipt ->
            val unit = units.firstOrNull { ReceiptUnitResolver.belongs(receipt, propertyId, it, units) }
            when {
                unit != null -> Kostenbeleg(receipt.id, receipt.unterkategorie, receipt.bruttobetrag, PropertyUnitScopedData.stableUnitId(propertyId, unit))
                receipt.unitId.isBlank() && ReceiptUnitResolver.isGeneral(receipt.wohneinheit) -> Kostenbeleg(receipt.id, receipt.unterkategorie, receipt.bruttobetrag)
                else -> { unclear++; null }
            }
        }
        return Costs(costs, unchecked.size, unclear)
    }

    /** Bestätigte Nebenkosten-Vorauszahlungen; bei Mieterwechsel zählt der gespeicherte Mietbezug, sonst der einzige Mieter des Monats. */
    fun prepayments(
        propertyId: String, unit: WohneinheitStatus, units: List<WohneinheitStatus>, period: TenantPeriod, periods: List<TenantPeriod>, year: Int,
        receipts: List<Receipt>, assignments: List<BankRentAssignment>, links: List<BankReceiptLink>, transactions: List<BankTransaction>
    ): Prepayments {
        val unitId = PropertyUnitScopedData.stableUnitId(propertyId, unit)
        val sources = RentPaymentProjection.project(receipts, assignments, links, transactions,
            assignmentScope = { it.propertyId == propertyId && it.unitId == unitId },
            receiptScope = { ReceiptUnitResolver.belongs(it, propertyId, unit, units) })
        fun owners(month: YearMonth) = periods.filter { (day(it.startDate) ?: LocalDate.MIN) <= month.atEndOfMonth() && (day(it.endDate) ?: LocalDate.MAX) >= month.atDay(1) }
        var paid = 0.0; var unclear = 0.0
        fun add(month: YearMonth?, amount: Double, tenant: (TenantPeriod) -> Boolean) {
            if (month?.year != year) return
            val possible = owners(month)
            when (possible.singleOrNull() ?: possible.singleOrNull(tenant)) { null -> unclear += amount; period -> paid += amount; else -> Unit }
        }
        sources.bankPayments.filter { it.paymentType in setOf(BankSplitPaymentType.UTILITIES_PREPAYMENT, RentPaymentType.NEBENKOSTEN) }.forEach { payment ->
            add(runCatching { YearMonth.parse(payment.rentMonth) }.getOrNull(), payment.allocatedAmount) { payment.tenantReference == "tenant-${it.id}" }
        }
        sources.receiptPayments.filter { rentPaymentComponent(it.receipt) == RentPaymentComponent.UTILITIES &&
            !it.receipt.unterkategorie.contains("abrechnung", true) }.forEach { payment ->
            add(day(payment.receipt.datum)?.let(YearMonth::from), payment.amount) { it.tenantName.equals(payment.receipt.mieter, true) }
        }
        return Prepayments(paid, unclear)
    }

    /** Vereinbarte Vorauszahlungen laut Mietverlauf bis heute, in angebrochenen Monaten tageweise. */
    fun agreed(period: TenantPeriod, year: Int, today: LocalDate = LocalDate.now()): Double =
        (1..12).map { YearMonth.of(year, it) }.filter { it <= YearMonth.from(today) }.sumOf { month ->
            val from = maxOf(month.atDay(1), day(period.startDate) ?: LocalDate.MIN)
            val to = minOf(month.atEndOfMonth(), day(period.endDate) ?: LocalDate.MAX)
            if (to < from) 0.0 else period.amountsAt(month.atDay(1)).nebenkosten * (ChronoUnit.DAYS.between(from, to) + 1) / month.lengthOfMonth()
        }
}

/** „Nebenkostenabrechnung“ nach Vorlage: Jahr, Wohneinheit, Eckdaten, dann Ergebnis und Anschreiben-Entwurf. */
@Composable
internal fun UtilityStatementScreen(
    viewModel: ReceiptViewModel, property: PropertyMetadata, units: List<WohneinheitStatus>, onProperty: (String) -> Unit, onBack: () -> Unit
) {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val stored = remember(property.propertyId, version) { Abrechnungsablage.laden(context, property.propertyId) }
    var openId by rememberSaveable(property.propertyId) { mutableStateOf<String?>(null) }
    stored.abrechnungen.firstOrNull { it.id == openId }?.let { saved ->
        SavedStatementPage(saved, property.name, onBack = { openId = null }) {
            if (Abrechnungsablage.loeschen(context, saved.id)) { openId = null; version++; viewModel.syncAllToDriveAutomatically() }
        }
        return
    }
    UtilityStatementPage(viewModel, property, units, onProperty, onBack, stored, version, { version++; viewModel.syncAllToDriveAutomatically() }) { openId = it }
}

@Composable
private fun UtilityStatementPage(
    viewModel: ReceiptViewModel, property: PropertyMetadata, units: List<WohneinheitStatus>, onProperty: (String) -> Unit, onBack: () -> Unit,
    stored: Abrechnungsablage.Bestand, version: Int, onChanged: () -> Unit, onOpen: (String) -> Unit
) = Ui2Page("Nebenkostenabrechnung", property.name, onBack, "utility_statement") { twoColumns ->
    val context = LocalContext.current
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val assignments by viewModel.bankRentAssignments.collectAsStateWithLifecycle()
    val links by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val transactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    // Abgerechnet wird normalerweise das zuletzt abgeschlossene Jahr.
    var year by rememberSaveable { mutableIntStateOf(today.year - 1) }
    var unitId by rememberSaveable(property.propertyId) { mutableStateOf("") }
    val unit = units.firstOrNull { PropertyUnitScopedData.stableUnitId(property.propertyId, it) == unitId } ?: units.firstOrNull()
    var tenantId by rememberSaveable(property.propertyId, unitId, year) { mutableStateOf<Long?>(null) }
    val periods = remember(property.propertyId, unit, year) { unit?.let { UtilityStatementSource.periods(context, property.propertyId, it, year) }.orEmpty() }
    val period = periods.firstOrNull { it.id == tenantId } ?: periods.lastOrNull()
    val key = "${property.propertyId}|${unit?.let { PropertyUnitScopedData.stableUnitId(property.propertyId, it) }}|${period?.id}|$year"
    var included by rememberSaveable(key) { mutableStateOf(listOf<String>()) }
    var useAgreed by rememberSaveable(key) { mutableStateOf<Boolean?>(null) }
    var generated by rememberSaveable(key) { mutableStateOf(false) }

    val costs = remember(property.propertyId, units, receipts, year) { UtilityStatementSource.costs(property.propertyId, units, receipts, year) }
    val payments = remember(unit, units, period, periods, year, receipts, assignments, links, transactions) {
        if (unit == null || period == null) null
        else UtilityStatementSource.prepayments(property.propertyId, unit, units, period, periods, year, receipts, assignments, links, transactions)
    }
    val agreed = period?.let { UtilityStatementSource.agreed(it, year) } ?: 0.0
    val paid = payments?.paid ?: 0.0
    val showAgreed = useAgreed ?: (paid <= 0.0 && agreed > 0.0)
    val unitArea = units.sumOf { it.wohnflaeche.takeIf { area -> area.isFinite() && area > 0.0 } ?: 0.0 }
    val area = maxOf(unitArea, property.wohnflaeche.takeIf { it.isFinite() } ?: 0.0)
    val leaseUnit = unit?.let { PropertyUnitScopedData.stableUnitId(property.propertyId, it) }.orEmpty()
    val consumption = remember(property.propertyId, leaseUnit, period?.id, year, version) {
        period?.let { Abrechnungsablage.verbrauch(context, property.propertyId, year, leaseUnit, it.id) }.orEmpty()
    }
    var metering by rememberSaveable(key) { mutableStateOf<String?>(null) }
    val data = if (unit == null || period == null) null else Abrechnungsdaten(year, property.name, property.adresse, unit.label.ifBlank { unit.name },
        PropertyUnitScopedData.stableUnitId(property.propertyId, unit), period.tenantName, CalendarInput.parseIsoDate(period.startDate),
        CalendarInput.parseIsoDate(period.endDate), unit.wohnflaeche, area, if (showAgreed) agreed else paid, !showAgreed, costs.receipts, included.toSet(), consumption)
    val obstacle = data?.let(Nebenkostenabrechnung::hindernis)
    val statement = remember(data) { data?.takeIf { Nebenkostenabrechnung.hindernis(it) == null }?.let(Nebenkostenabrechnung::berechnen) }

    val selection: @Composable ColumnScope.() -> Unit = {
        PropertyPickerCard(viewModel, property, units, "utility_property", onProperty)
        val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedIconButton({ year-- }, Modifier.size(48.dp).testTag("utility_year_back"), shape = Ui2.controlShape, border = border) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Früheres Jahr")
            }
            Text("Abrechnungsjahr $year", Modifier.weight(1f).testTag("utility_year"), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            OutlinedIconButton({ year++ }, Modifier.size(48.dp).testTag("utility_year_next"), enabled = year < today.year, shape = Ui2.controlShape, border = border) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Späteres Jahr")
            }
        }
        if (units.isNotEmpty()) {
            Text("Wohneinheit", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                units.forEach { choice ->
                    val id = PropertyUnitScopedData.stableUnitId(property.propertyId, choice)
                    Ui2Choice(choice.name, choice == unit, Modifier.testTag("utility_unit_$id"), 14.dp) { unitId = id }
                }
            }
        }
        if (periods.size > 1) {
            Text("Mieter im Jahr $year", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                periods.forEach { choice ->
                    Ui2Choice(choice.tenantName.ifBlank { "Ohne Namen" }, choice == period, Modifier.testTag("utility_tenant_${choice.id}"), 14.dp) { tenantId = choice.id }
                }
            }
        }
    }
    val facts: @Composable ColumnScope.() -> Unit = {
        when {
            unit == null -> Ui2Notice("Diese Immobilie hat noch keine Einheiten.", Ui2Tone.Warning, Icons.Outlined.Info, "utility_blocked")
            period == null -> Ui2Notice("${unit.name} war $year nicht vermietet. Die Kosten dieser Zeit trägt der Vermieter.", Ui2Tone.Info, Icons.Outlined.Info, "utility_blocked")
            else -> {
                Ui2Card(Modifier.testTag("utility_facts")) {
                    Ui2FactRow("Mieter", period.tenantName.ifBlank { "Ohne Namen" })
                    if (statement != null && !statement.ganzesJahr) Ui2FactRow("Mietzeit",
                        "${Nebenkostenabrechnung.datum(statement.von)} – ${Nebenkostenabrechnung.datum(statement.bis)}")
                    Ui2FactRow("Wohnfläche", "${Nebenkostenabrechnung.zahl(unit.wohnflaeche)} m² von ${Nebenkostenabrechnung.zahl(area)} m²")
                    Ui2FactRow(if (showAgreed) "Vorauszahlungen (vereinbart)" else "Vorauszahlungen", unitMoney(if (showAgreed) agreed else paid))
                    if (paid > 0.0 && agreed > 0.0 && kotlin.math.abs(paid - agreed) >= 0.01) {
                        Ui2SegmentedControl(listOf("Gezahlt", "Vereinbart"), if (showAgreed) 1 else 0, { useAgreed = it == 1 },
                            Modifier.fillMaxWidth().testTag("utility_prepayment_mode"))
                        Text("Gezahlt ${unitMoney(paid)}, vereinbart ${unitMoney(agreed)}. Abgezogen werden in der Regel die gezahlten Beträge.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (showAgreed && paid <= 0.0) Ui2Notice("Keine Nebenkosten-Zahlungen bestätigt. Angesetzt ist der Betrag laut Mietvertrag; bitte mit dem Konto abgleichen.",
                    Ui2Tone.Warning, Icons.Outlined.Info, "utility_agreed_hint")
                if ((payments?.unclear ?: 0.0) > 0.0) Ui2Notice("${unitMoney(payments!!.unclear)} aus einem Monat mit Mieterwechsel sind keinem Mieter eindeutig zugeordnet und nicht enthalten.",
                    Ui2Tone.Warning, Icons.Outlined.Info, "utility_unclear_payment")
                if (obstacle != null) Ui2Notice(obstacle, Ui2Tone.Warning, Icons.Outlined.Info, "utility_blocked")
                Ui2PrimaryButton("Betriebskosten-Abrechnung generieren", { generated = true }, Modifier.fillMaxWidth().testTag("utility_generate"),
                    enabled = statement != null && costs.receipts.isNotEmpty())
                if (costs.receipts.isEmpty()) Ui2Notice("Für $year gibt es noch keine geprüften Belege unter „${UtilityStatementSource.MAIN_CATEGORY}“.",
                    Ui2Tone.Info, Icons.Outlined.Info, "utility_no_costs")
            }
        }
        if (costs.unchecked > 0) Ui2Notice("${count(costs.unchecked, "Beleg ist", "Belege sind")} noch nicht geprüft und nicht enthalten.",
            Ui2Tone.Warning, Icons.Outlined.Info, "utility_unchecked") {
            viewModel.setReceiptReviewFilter(ReceiptReviewFilter.REVIEW); viewModel.setScreen(AppScreen.RECEIPTS_LIST)
        }
        if (costs.unclearUnit > 0) Ui2Notice("${count(costs.unclearUnit, "Beleg hat", "Belege haben")} keine eindeutige Einheit und fehlen hier.",
            Ui2Tone.Warning, Icons.Outlined.Info, "utility_unclear_unit")
    }
    val result: @Composable ColumnScope.() -> Unit = {
        if (generated && statement != null && costs.receipts.isNotEmpty()) UtilityStatementResult(statement, year, today, property.wohnflaeche, unitArea,
            saved = period != null && stored.abrechnungen.any { it.mietverhaeltnisId == period.id && it.unitId == leaseUnit && it.jahr == year &&
                it.anschreiben == Nebenkostenabrechnung.anschreiben(statement) && it.positionen == statement.positionen },
            onSave = { if (period != null && Abrechnungsablage.speichern(context, property.propertyId, period.id, statement) != null) onChanged() },
            onMeter = { metering = it }) { name -> included = if (name in included) included - name else included + name }
    }
    val archive: @Composable ColumnScope.() -> Unit = {
        if (stored.abrechnungen.isNotEmpty() || stored.unlesbar > 0) Ui2Section("Gespeicherte Abrechnungen", Modifier.testTag("utility_saved")) {
            stored.abrechnungen.forEachIndexed { index, item ->
                if (index > 0) Ui2RowDivider()
                Ui2ListRow("${item.jahr} · ${item.einheit} · ${item.mieter.ifBlank { "Ohne Namen" }}", Modifier.testTag("utility_saved_${item.id}"),
                    "${Nebenkostenabrechnung.ergebnis(item.saldoCent)} · gespeichert am ${savedOn(item)}", Icons.Outlined.Description, onClick = { onOpen(item.id) })
            }
            if (stored.unlesbar > 0) Text("${count(stored.unlesbar, "Eintrag ist", "Einträge sind")} nicht lesbar und ${if (stored.unlesbar == 1) "bleibt" else "bleiben"} unverändert gespeichert.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
    metering?.let { name ->
        if (unit != null && period != null) ConsumptionDialog(name, unit.name, period.tenantName, consumption[name], onDismiss = { metering = null }) { value ->
            Abrechnungsablage.verbrauchSpeichern(context, property.propertyId, year, name, leaseUnit, period.id, value).also { problem ->
                if (problem == null) { metering = null; onChanged() }
            }
        }
    }
    if (twoColumns) Ui2Columns({ selection(); archive() }) { facts(); result() } else { selection(); facts(); result(); archive() }
}

@Composable
private fun UtilityStatementResult(
    statement: com.example.app.nebenkosten.Abrechnung, year: Int, today: LocalDate, buildingArea: Double, unitArea: Double,
    saved: Boolean, onSave: () -> Unit, onMeter: (String) -> Unit, onToggle: (String) -> Unit
) {
    val letter = remember(statement) { Nebenkostenabrechnung.anschreiben(statement) }
    fun euro(cent: Long) = Nebenkostenabrechnung.euro(cent)
    Ui2Card(Modifier.testTag("utility_result")) {
        Text("Ergebnis Nebenkostenabrechnung $year", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Ui2Badge(Nebenkostenabrechnung.ergebnis(statement), if (statement.saldoCent > 0) Ui2Tone.Warning else Ui2Tone.Success)
        Text("Kostenanteil ${euro(statement.anteilCent)} · Vorauszahlungen ${euro(statement.vorauszahlungenCent)}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val deadline = Nebenkostenabrechnung.frist(year)
        Ui2FactRow("Beim Mieter bis", Nebenkostenabrechnung.datum(deadline))
    }
    if (year >= today.year) Ui2Notice("Das Jahr ist noch nicht zu Ende. Das ist nur ein Zwischenstand.", Ui2Tone.Warning, Icons.Outlined.Info, "utility_preliminary")
    if (today > Nebenkostenabrechnung.frist(year)) Ui2Notice("Die Abrechnungsfrist ist abgelaufen. Eine Nachzahlung ist dann in der Regel ausgeschlossen, ein Guthaben nicht.",
        Ui2Tone.Warning, Icons.Outlined.Info, "utility_deadline")
    if (buildingArea > 0.0 && kotlin.math.abs(buildingArea - unitArea) > 1.0) Ui2Notice(
        "Stammdaten: ${Nebenkostenabrechnung.zahl(buildingArea)} m², Einheiten zusammen: ${Nebenkostenabrechnung.zahl(unitArea)} m². Gerechnet wird mit der größeren Fläche.",
        Ui2Tone.Info, Icons.Outlined.Info, "utility_area_hint")
    Ui2Section("Kostenaufschlüsselung", Modifier.testTag("utility_costs")) {
        if (statement.positionen.isEmpty()) Text("Keine umlegbaren Kosten in diesem Jahr.", style = MaterialTheme.typography.bodyMedium)
        statement.positionen.forEach { position ->
            Column(Modifier.testTag("utility_cost_${position.name}")) {
                Ui2FactRow("${position.name} · ${position.schluessel}", euro(position.anteilCent))
                Text("${count(position.belegIds.size, "Beleg", "Belege")}, gesamt ${euro(position.gesamtCent)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val metered = statement.daten.belege.filter { it.unitId == null && it.unterkategorie in Nebenkostenabrechnung.verbrauchsarten }.map { it.unterkategorie }.distinct().sorted()
    if (metered.isNotEmpty()) Ui2Section("Nach Verbrauch verteilen", Modifier.testTag("utility_metered")) {
        metered.forEachIndexed { index, name ->
            if (index > 0) Ui2RowDivider()
            val position = statement.positionen.firstOrNull { it.name == name && !it.direkt }
            val entered = statement.daten.verbrauch[name]?.mieter != null
            Ui2ListRow(name, Modifier.testTag("utility_meter_$name"),
                if (entered) position?.schluessel.orEmpty() else "Kein Verbrauch eingetragen" + if (position == null) "" else ", verteilt nach Fläche",
                Icons.Outlined.Speed, onClick = { onMeter(name) })
        }
    }
    if (statement.offen.isNotEmpty()) Ui2Section("Nicht automatisch umgelegt", Modifier.testTag("utility_open_costs")) {
        statement.offen.forEachIndexed { index, cost ->
            if (index > 0) Ui2RowDivider()
            val toggle: (() -> Unit)? = if (cost.umlage == Umlage.PRUEFEN) ({ onToggle(cost.name) }) else null
            Ui2ListRow("${cost.name} · ${euro(cost.gesamtCent)}", Modifier.testTag("utility_open_${cost.name}"), cost.grund, onClick = toggle,
                trailing = if (toggle == null) null else ({ Checkbox(cost.einbezogen, { toggle() }, Modifier.testTag("utility_include_${cost.name}")) }))
        }
        if (statement.offen.any { it.umlage == Umlage.PRUEFEN }) Text("Nach eigener Prüfung mit dem Haken in die Abrechnung übernehmen.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (saved) Ui2Notice("Diese Fassung ist gespeichert.", Ui2Tone.Success, Icons.Outlined.CheckCircle, "utility_is_saved")
    else Ui2PrimaryButton("Abrechnung speichern", onSave, Modifier.fillMaxWidth().testTag("utility_save"), icon = Icons.Outlined.Save)
    UtilityLetter("Anschreiben-Entwurf", letter, year)
}

private fun savedOn(item: GespeicherteAbrechnung): String = runCatching {
    Nebenkostenabrechnung.datum(java.time.Instant.parse(item.erstelltAm).atZone(java.time.ZoneId.systemDefault()).toLocalDate())
}.getOrDefault("unbekannt")

/** Gespeicherte Fassung; sie wird nur angezeigt und nie neu gerechnet. */
@Composable
private fun SavedStatementPage(item: GespeicherteAbrechnung, propertyName: String, onBack: () -> Unit, onDelete: () -> Unit) =
    Ui2Page("Abrechnung ${item.jahr}", "$propertyName · ${item.einheit}", onBack, "utility_saved_page") { twoColumns ->
        BackHandler(onBack = onBack)
        var deleting by rememberSaveable { mutableStateOf(false) }
        val left: @Composable ColumnScope.() -> Unit = {
            Ui2Card(Modifier.testTag("utility_saved_result")) {
                Text(item.mieter.ifBlank { "Ohne Namen" }, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Ui2Badge(Nebenkostenabrechnung.ergebnis(item.saldoCent), if (item.saldoCent > 0) Ui2Tone.Warning else Ui2Tone.Success)
                Text("Gespeichert am ${savedOn(item)}. Spätere Änderungen an Belegen ändern diese Fassung nicht.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                item.positionen.forEach { Ui2RowDivider(); Ui2FactRow("${it.name} · ${it.schluessel}", Nebenkostenabrechnung.euro(it.anteilCent)) }
                Ui2RowDivider(); Ui2FactRow("Vorauszahlungen", Nebenkostenabrechnung.euro(item.vorauszahlungenCent))
            }
            TextButton({ deleting = true }, Modifier.fillMaxWidth().testTag("utility_saved_delete")) { Text("Abrechnung löschen", color = MaterialTheme.colorScheme.error) }
        }
        if (twoColumns) Ui2Columns(left) { UtilityLetter("Anschreiben", item.anschreiben, item.jahr) } else { left(); UtilityLetter("Anschreiben", item.anschreiben, item.jahr) }
        if (deleting) AlertDialog(onDismissRequest = { deleting = false }, shape = Ui2.shape, title = { Text("Abrechnung löschen?") },
            text = { Text("Die gespeicherte Abrechnung ${item.jahr} für ${item.mieter.ifBlank { item.einheit }} wird gelöscht. Belege und Mietdaten bleiben erhalten.") },
            confirmButton = { Button({ deleting = false; onDelete() }, Modifier.testTag("utility_saved_delete_confirm"),
                colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text("Löschen") } },
            dismissButton = { TextButton({ deleting = false }) { Text("Abbrechen") } })
    }

/** Verbrauch einer Kostenart eintragen; [onSave] mit null entfernt ihn und liefert eine Meldung, wenn nichts gespeichert wurde. */
@Composable
private fun ConsumptionDialog(name: String, unit: String, tenant: String, current: Verbrauchsangabe?, onDismiss: () -> Unit, onSave: (Verbrauchsangabe?) -> String?) {
    var total by rememberSaveable { mutableStateOf(current?.gesamt?.let(::quantityInput).orEmpty()) }
    var own by rememberSaveable { mutableStateOf(current?.mieter?.let(::quantityInput).orEmpty()) }
    var measure by rememberSaveable { mutableStateOf(current?.einheit ?: if (Nebenkostenabrechnung.istHeizkosten(name)) "kWh" else "m³") }
    var percent by rememberSaveable { mutableStateOf((current?.prozent ?: Nebenkostenabrechnung.ueblicherAnteil(name)).toString()) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    AlertDialog(onDismissRequest = onDismiss, shape = Ui2.shape, title = { Text("Verbrauch: $name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                Text("$unit · ${tenant.ifBlank { "Ohne Namen" }}. Bei Mieterwechsel den Verbrauch laut Zwischenablesung eintragen.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(total, { total = it }, Modifier.fillMaxWidth().testTag("consumption_total"), label = { Text("Gesamtverbrauch Haus") }, singleLine = true, keyboardOptions = decimal)
                OutlinedTextField(own, { own = it }, Modifier.fillMaxWidth().testTag("consumption_own"), label = { Text("Verbrauch dieses Mieters") }, singleLine = true, keyboardOptions = decimal)
                OutlinedTextField(measure, { measure = it }, Modifier.fillMaxWidth(), label = { Text("Einheit") }, singleLine = true)
                OutlinedTextField(percent, { percent = it }, Modifier.fillMaxWidth().testTag("consumption_percent"), label = { Text("Anteil nach Verbrauch %") }, singleLine = true,
                    supportingText = { Text(percent.trim().toIntOrNull()?.let { Nebenkostenabrechnung.verbrauchHinweis(name, it) } ?: "Der Rest wird nach Wohnfläche verteilt.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                problem?.let { Text(it, Modifier.testTag("consumption_error"), color = MaterialTheme.colorScheme.error) }
                if (current?.mieter != null) TextButton({ problem = onSave(null) }, Modifier.testTag("consumption_remove")) { Text("Verbrauch entfernen", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button({
            problem = onSave(Verbrauchsangabe(GermanNumberInput.parse(total) ?: Double.NaN, GermanNumberInput.parse(own), percent.trim().toIntOrNull() ?: 0, measure))
        }, Modifier.testTag("consumption_save"), shape = Ui2.controlShape) { Text("Speichern") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } })
}

private fun quantityInput(value: Double): String = GermanNumberInput.formatForInput(value, value.toBigDecimal().scale().coerceAtLeast(0))

@Composable
private fun UtilityLetter(title: String, letter: String, year: Int) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var copied by remember(letter) { mutableStateOf(false) }
    Ui2Section(title, Modifier.testTag("utility_letter")) {
        SelectionContainer { Text(letter, style = MaterialTheme.typography.bodyMedium) }
        Ui2SecondaryButton(if (copied) "Kopiert" else "Anschreiben kopieren", { clipboard.setText(AnnotatedString(letter)); copied = true },
            Modifier.fillMaxWidth().testTag("utility_copy"), icon = Icons.Outlined.ContentCopy)
        Ui2SecondaryButton("Teilen", {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Betriebskostenabrechnung $year").putExtra(Intent.EXTRA_TEXT, letter), "Abrechnung teilen"))
        }, Modifier.fillMaxWidth().testTag("utility_share"), icon = Icons.Outlined.Share)
        Text("Entwurf bitte vor dem Versand prüfen. Maßgeblich ist, was im Mietvertrag vereinbart ist; Rechnungen zählen hier nach Belegdatum.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
