@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.math.abs

/** Steuerjahr einer Immobilie: Berechnung und Freigabe kommen unverändert aus dem Jahresassistenten. */
private class TaxYear(
    val property: PropertyMetadata,
    val units: List<WohneinheitStatus>,
    val year: Int,
    val summary: AnnualTaxSummary,
    val previous: AnnualTaxSummary,
    val unitSummaries: List<UnitAnnualSummary>,
    val rentRows: List<AnnualRentRow>,
    val checks: List<AnnualClosingCheck>,
    val approval: TaxApproval,
    val setYear: (Int) -> Unit
) {
    val preview = buildAnlageVPreview(summary, checks)
    val blocked = checks.count { it.state == ClosingCheckState.BLOCKED }
    val review = checks.count { it.state == ClosingCheckState.REVIEW }
    val open = blocked + review
}

private class TaxApproval(val current: Boolean, val wasSet: Boolean, val at: String, val approve: () -> Unit, val revoke: () -> Unit)

private class TaxDetail(val title: String, val amount: Double?, val note: String, val warning: Boolean, val receipts: List<Receipt>)

@Composable
private fun rememberTaxYear(viewModel: ReceiptViewModel): TaxYear {
    val context = LocalContext.current
    val receipts by viewModel.propertyReceipts.collectAsStateWithLifecycle()
    val propertyState by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val units by viewModel.wohneinheitenStatus.collectAsStateWithLifecycle()
    val loans by viewModel.loans.collectAsStateWithLifecycle()
    val metadata = propertyState ?: PropertyMetadata()
    val latestYear = remember(receipts) { receipts.mapNotNull { it.yearOrNull() }.maxOrNull() ?: LocalDate.now().year }
    var chosen by rememberSaveable { mutableStateOf<Int?>(null) }
    val year = chosen ?: latestYear
    var approvalVersion by remember { mutableIntStateOf(0) }

    val summary = remember(context, year, receipts, metadata, loans) { buildAnnualTaxSummary(context, year, receipts, metadata, loans) }
    val previous = remember(context, year, receipts, metadata, loans) { buildAnnualTaxSummary(context, year - 1, receipts, metadata, loans) }
    val unitSummaries = remember(year, receipts, units, metadata.propertyId) { buildUnitAnnualSummaries(year, receipts, units, metadata.propertyId) }
    val rentRows = remember(context, year, receipts, units, metadata.propertyId) { buildAnnualRentRows(context, year, receipts, units, metadata.propertyId) }
    val checks = remember(summary, rentRows, metadata, receipts) { buildAnnualClosingChecks(summary, rentRows, metadata, receipts) }

    val fingerprint = remember(summary, checks, rentRows, receipts, metadata, loans) {
        annualApprovalFingerprint(summary, checks, rentRows, receipts, metadata, loans)
    }
    val prefs = remember(context) { annualApprovalPrefs(context) }
    // Freigaben aus der Zeit vor mehreren Immobilien stehen nur unter dem Jahr und gelten weiter.
    val scope = metadata.propertyId.takeIf(String::isNotBlank)?.let { "${it}_$year" }
    fun stored(name: String) = (scope?.let { prefs.getString("${name}_$it", null) } ?: prefs.getString("${name}_$year", "")).orEmpty()
    val approval = remember(fingerprint, approvalVersion, scope, year) {
        val storedFingerprint = stored("fingerprint")
        TaxApproval(
            current = storedFingerprint.isNotBlank() && storedFingerprint == fingerprint,
            wasSet = storedFingerprint.isNotBlank(),
            at = stored("approved_at"),
            approve = {
                prefs.edit().putString("fingerprint_${scope ?: year}", fingerprint)
                    .putString("approved_at_${scope ?: year}", OffsetDateTime.now().toString()).apply()
                approvalVersion++
            },
            revoke = {
                prefs.edit().remove("fingerprint_${scope ?: year}").remove("approved_at_${scope ?: year}").apply()
                approvalVersion++
            }
        )
    }
    return TaxYear(metadata, units, year, summary, previous, unitSummaries, rentRows, checks, approval) { chosen = it }
}

/** Steuerbereich: Übersicht, darunter Jahresassistent und Anlage-V-Vorschau. */
@Composable
fun TaxCalculatorScreen(viewModel: ReceiptViewModel) {
    val tax = rememberTaxYear(viewModel)
    // Der Weg zurück: Die Vorschau lässt sich aus der Übersicht und aus dem Assistenten öffnen.
    var path by rememberSaveable { mutableStateOf("") }
    val back = { path = path.dropLast(1) }
    BackHandler(path.isNotEmpty()) { back() }
    var detail by remember { mutableStateOf<TaxDetail?>(null) }
    when (path.lastOrNull()) {
        'A' -> TaxAssistantPage(tax, back, { path += "V" }) { detail = it }
        'V' -> AnlageVPreviewPage(tax, back)
        else -> TaxOverviewPage(viewModel, tax, onAssistant = { path = "A" }, onPreview = { path = "V" })
    }
    detail?.let { shown ->
        TaxDetailDialog(shown, onReceipt = { detail = null; viewModel.openReceiptDetail(it.id, AppScreen.TAX_CALCULATOR) }) { detail = null }
    }
}

/** Jahresassistent in der Immobilie; dort ist die Übersicht nicht nötig. */
@Composable
internal fun PropertyTaxAssistant(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val tax = rememberTaxYear(viewModel)
    var preview by rememberSaveable { mutableStateOf(false) }
    BackHandler(preview) { preview = false }
    var detail by remember { mutableStateOf<TaxDetail?>(null) }
    if (preview) AnlageVPreviewPage(tax) { preview = false } else TaxAssistantPage(tax, onBack, { preview = true }) { detail = it }
    detail?.let { shown ->
        TaxDetailDialog(shown, onReceipt = { detail = null; viewModel.openReceiptDetail(it.id, AppScreen.PROPERTIES) }) { detail = null }
    }
}

@Composable
private fun TaxOverviewPage(viewModel: ReceiptViewModel, tax: TaxYear, onAssistant: () -> Unit, onPreview: () -> Unit) {
    val name = tax.property.name.ifBlank { "Keine Immobilie" }
    Ui2Page("Steuerliche Übersicht", "$name · Steuerjahr ${tax.year}", rememberSystemBack(), "tax_overview") { twoColumns ->
        val main: @Composable ColumnScope.() -> Unit = {
            TaxPropertyCard(viewModel, tax)
            if (tax.open > 0) TaxNotice(if (tax.open == 1) "1 Prüfpunkt offen" else "${tax.open} Prüfpunkte offen",
                if (tax.blocked > 0) Ui2Tone.Danger else Ui2Tone.Warning, Icons.Outlined.WarningAmber, "tax_open", onAssistant)
            else TaxNotice("Keine offenen automatischen Prüfpunkte", Ui2Tone.Success, Icons.Outlined.CheckCircle, "tax_open")
            Ui2Card {
                TaxCheckRow("Belege zuordnen", tax.checks("Belege freigegeben", "Miet-/Belegzuordnungen vollständig", "Schuldzinsen zugeordnet", "Keine Dubletten"), "tax_receipts", onAssistant)
                Ui2RowDivider()
                val rent = tax.rentRows.filter { it.missing > 0.01 }
                TaxCheckRow("Mietdifferenz prüfen", tax.checks("Mieteinnahmen abgeglichen"), "tax_rent", onAssistant,
                    rent.singleOrNull()?.let { "${it.unit.label}: ${unitMoney(it.actual)} von ${unitMoney(it.expected)} erhalten" }
                        ?: rent.takeIf { it.isNotEmpty() }?.let { rows -> "${rows.size} Einheiten: ${unitMoney(rows.sumOf { it.missing })} offen" })
                Ui2RowDivider()
                TaxCheckRow("AfA und Sanierung prüfen", tax.checks("AfA-Grundlage plausibel", "15-%-Sanierungsmonitor"), "tax_afa", onAssistant)
            }
        }
        val side: @Composable ColumnScope.() -> Unit = {
            Ui2Card { Ui2ListRow("Anlage V – Vorschau", Modifier.testTag("tax_preview"), "Mieteinnahmen, Werbungskosten, AfA",
                Icons.Outlined.Description, Ui2Tone.Success, onClick = onPreview) }
            TaxApprovalNotice(tax, "tax_approval")
            Ui2PrimaryButton(if (tax.open > 0) "Prüfpunkte bearbeiten" else "Jahr prüfen und freigeben", onAssistant, Modifier.fillMaxWidth().testTag("tax_work"))
            Ui2Card { Ui2ListRow("Steuerrechner", Modifier.testTag("tax_assistant"), "Anlage-V-Jahresassistent", Icons.Outlined.Euro, onClick = onAssistant) }
        }
        if (twoColumns) Ui2Columns(main, side) else { main(); side() }
    }
}

private fun TaxYear.checks(vararg titles: String) = checks.filter { it.title in titles }

/** Immobilie, für die gerechnet wird; bei mehreren öffnet ein Tipp die Auswahl. */
@Composable
private fun TaxPropertyCard(viewModel: ReceiptViewModel, tax: TaxYear) {
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val choices = properties.filter { it.status != IMMOBILIE_ARCHIVIERT || it.propertyId == tax.property.propertyId }
    var open by remember { mutableStateOf(false) }
    val let = tax.units.count { it.status == "Vermietet" }
    Box {
        Ui2Card { Ui2ListRow(tax.property.name.ifBlank { "Keine Immobilie" }, Modifier.testTag("tax_property"),
            if (tax.units.isEmpty()) "Noch keine Einheiten" else "${if (tax.units.size == 1) "1 Einheit" else "${tax.units.size} Einheiten"} · $let vermietet, ${tax.units.size - let} leer",
            Icons.Outlined.Apartment, onClick = { open = true }.takeIf { choices.size > 1 },
            trailing = if (choices.size < 2) null else ({ Icon(Icons.Default.ExpandMore, "Immobilie wählen") })) }
        DropdownMenu(open, { open = false }) {
            choices.forEach { property ->
                DropdownMenuItem({ Text(property.name.ifBlank { property.propertyId }) }, { open = false; viewModel.selectProperty(property.propertyId) })
            }
        }
    }
}

@Composable
private fun TaxCheckRow(title: String, checks: List<AnnualClosingCheck>, tag: String, onClick: () -> Unit, openText: String? = null) {
    val worst = checks.maxByOrNull { it.state } ?: return
    val done = worst.state == ClosingCheckState.OK
    val tone = worst.state.tone()
    Ui2ListRow(title, Modifier.testTag(tag), openText?.takeIf { !done } ?: worst.detail,
        if (done) Icons.Outlined.Check else Icons.Outlined.WarningAmber, tone, onClick = onClick,
        trailing = if (!done) null else ({ Icon(Icons.Outlined.CheckCircle, "Erledigt", tint = tone.colors.content) }))
}

private fun ClosingCheckState.tone() = when (this) {
    ClosingCheckState.OK -> Ui2Tone.Success
    ClosingCheckState.REVIEW -> Ui2Tone.Warning
    ClosingCheckState.BLOCKED -> Ui2Tone.Danger
}

@Composable
private fun TaxNotice(text: String, tone: Ui2Tone, icon: ImageVector, tag: String, onClick: (() -> Unit)? = null) {
    val colors = tone.colors
    Surface(Modifier.fillMaxWidth().testTag(tag).then(if (onClick != null) Modifier.clip(Ui2.shape).clickable(onClick = onClick) else Modifier),
        shape = Ui2.shape, color = colors.container, contentColor = colors.content) {
        Row(Modifier.heightIn(min = if (onClick != null) 48.dp else 40.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp))
        }
    }
}

@Composable
private fun TaxApprovalNotice(tax: TaxYear, tag: String) {
    val (text, tone) = when {
        tax.blocked > 0 -> "Nicht freigebbar: kritische Punkte offen" to Ui2Tone.Danger
        tax.approval.current -> "Manuell geprüft: Freigabe aktuell" to Ui2Tone.Success
        tax.approval.wasSet -> "Freigabe veraltet: Jahresdaten wurden geändert" to Ui2Tone.Warning
        else -> "Fachliche Freigabe erforderlich" to Ui2Tone.Warning
    }
    TaxNotice(text, tone, Icons.Outlined.Shield, tag)
}

/** „Anlage-V-Jahresassistent“ nach Vorlage, ergänzt um Abschluss-Check, Mietprüfung und Einheiten. */
@Composable
private fun TaxAssistantPage(tax: TaxYear, onBack: () -> Unit, onPreview: () -> Unit, onDetail: (TaxDetail) -> Unit) = RentColumns("anlage_v_annual_assistant",
    left = {
        item(key = "head") { Ui2PageHeader("Anlage-V-Jahresassistent", tax.property.name.ifBlank { "Keine Immobilie" }, onBack, "tax_assistant_back") }
        item(key = "year") {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Ui2SecondaryIcon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Vorheriges Steuerjahr", "tax_year_previous") { tax.setYear(tax.year - 1) }
                Text("Steuerjahr ${tax.year}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                Ui2SecondaryIcon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Nächstes Steuerjahr", "tax_year_next") { tax.setYear(tax.year + 1) }
            }
        }
        item(key = "result") { TaxResultCard(tax.summary) }
        item(key = "status") {
            TaxNotice(when {
                tax.blocked > 0 -> "NICHT BEREIT · ${tax.blocked} kritische${if (tax.blocked == 1) "r Punkt" else " Punkte"} offen"
                tax.review > 0 -> "PRÜFEN · ${tax.review} ${if (tax.review == 1) "Punkt" else "Punkte"} vor Jahresabschluss"
                else -> "BEREIT · keine offenen automatischen Prüfpunkte"
            }, when { tax.blocked > 0 -> Ui2Tone.Danger; tax.review > 0 -> Ui2Tone.Warning; else -> Ui2Tone.Success },
                if (tax.open > 0) Icons.Outlined.WarningAmber else Icons.Outlined.CheckCircle, "annual_tax_review_status")
        }
        if (tax.summary.issues.isNotEmpty()) item(key = "issues") {
            Ui2Section("Offene Prüfpunkte", Modifier.testTag("annual_issues")) {
                tax.summary.issues.forEachIndexed { index, issue ->
                    if (index > 0) Ui2RowDivider()
                    val red = issue.severity == TaxIssueSeverity.RED
                    Ui2ListRow(issue.title, subtitle = issue.message, icon = if (red) Icons.Outlined.ErrorOutline else Icons.Outlined.WarningAmber,
                        tone = if (red) Ui2Tone.Danger else Ui2Tone.Warning, onClick = { onDetail(TaxDetail(issue.title, null, issue.message, red, issue.receipts)) })
                }
            }
        }
        item(key = "income") { TaxBucketCard("Einnahmen – Anlage V", tax.summary.incomeBuckets, "Noch keine freigegebenen Einnahmen in diesem Jahr.", onDetail) }
        item(key = "rent") { TaxRentCard(tax, onDetail) }
        item(key = "checks") {
            Ui2Section("Jahresabschluss-Check ${tax.year}", Modifier.testTag("annual_closing_check")) {
                tax.checks.forEach { TaxCheckLine(it) }
                Text(if (tax.open == 0) "Alle automatischen Prüfungen sind erfüllt. Die Werte bleiben eine Vorbereitungshilfe und sollten vor der Abgabe fachlich geprüft werden."
                    else "Offene Punkte zuerst im jeweiligen Bereich korrigieren. Der Stand aktualisiert sich automatisch.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    },
    right = {
        item(key = "expenses") { TaxBucketCard("Werbungskosten – Anlage V", tax.summary.expenseBuckets, "Noch keine freigegebenen Werbungskosten in diesem Jahr.", onDetail) }
        item(key = "comparison") {
            Ui2Section("Vorjahresvergleich ${tax.previous.year} → ${tax.year}", Modifier.testTag("annual_tax_year_comparison")) {
                listOf(Triple("Einnahmen", tax.previous.totalIncome, tax.summary.totalIncome),
                    Triple("Werbungskosten", tax.previous.totalExpenses, tax.summary.totalExpenses),
                    Triple("Ergebnis", tax.previous.result, tax.summary.result)).forEach { (label, before, now) ->
                    Ui2FactRow(label, "${unitMoney(before)} → ${unitMoney(now)}")
                }
            }
        }
        if (tax.unitSummaries.isNotEmpty()) item(key = "units") {
            Ui2Section("Wohneinheiten") {
                Text("Nur direkt zugeordnete Belege. AfA und allgemeine Kosten bleiben beim Gesamtobjekt.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                tax.unitSummaries.forEach { unit ->
                    val facts = "Einnahmen ${unitMoney(unit.income)} · Ausgaben ${unitMoney(unit.expenses)}"
                    TaxAmountRow(unit.label, facts, unitMoney(unit.result), unit.result < 0) {
                        onDetail(TaxDetail(unit.label, unit.result, facts, unit.result < 0, unit.receipts))
                    }
                }
            }
        }
        item(key = "preview") { Ui2Card { Ui2ListRow("Anlage V – Vorschau", Modifier.testTag("tax_preview"), "Werte mit Quelle und Prüfstand",
            Icons.Outlined.Description, Ui2Tone.Success, onClick = onPreview) } }
        item(key = "approval") { TaxApprovalCard(tax) }
        item(key = "hint") { TaxNotice("Vorbereitungshilfe, keine Steuerberatung.", Ui2Tone.Info, Icons.Outlined.Info, "tax_hint") }
    }
)

@Composable
private fun Ui2SecondaryIcon(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) =
    Surface(onClick, Modifier.size(48.dp).testTag(tag), shape = Ui2.controlShape, color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, tint = MaterialTheme.colorScheme.onSurface) }
    }

@Composable
private fun TaxResultCard(summary: AnnualTaxSummary) {
    Column(Modifier.fillMaxWidth().testTag("annual_result").clip(MaterialTheme.shapes.large).background(unitHeroBrush).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Vorläufiges Jahresergebnis", style = MaterialTheme.typography.bodySmall, color = Color.White)
        Text("${if (summary.result >= 0) "Überschuss" else "Verlust"} ${unitMoney(abs(summary.result))}", style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Text("Einnahmen ${unitMoney(summary.totalIncome)} · Werbungskosten ${unitMoney(summary.totalExpenses)}",
            style = MaterialTheme.typography.bodyMedium, color = Color.White)
    }
}

@Composable
private fun TaxBucketCard(title: String, buckets: List<TaxBucket>, empty: String, onDetail: (TaxDetail) -> Unit) = Ui2Section(title) {
    if (buckets.isEmpty()) Text(empty, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    buckets.forEach { bucket ->
        TaxAmountRow(bucket.title, bucket.note.takeIf { bucket.warning }.orEmpty(), unitMoney(bucket.amount), bucket.warning) {
            onDetail(TaxDetail(bucket.title, bucket.amount, bucket.note, bucket.warning, bucket.receipts))
        }
    }
}

/** Zeile mit Betrag; ein Tipp zeigt die Belege dahinter. */
@Composable
private fun TaxAmountRow(label: String, note: String, amount: String, warning: Boolean, onClick: () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().clip(Ui2.controlShape).clickable(onClickLabel = "Belege anzeigen", onClick = onClick).heightIn(min = 48.dp).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.Center) {
        Column(Modifier.align(Alignment.CenterVertically).padding(end = 10.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall,
                color = if (warning) Ui2Tone.Danger.colors.content else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(amount, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            color = if (warning) Ui2Tone.Danger.colors.content else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun TaxRentCard(tax: TaxYear, onDetail: (TaxDetail) -> Unit) = Ui2Section("Jahres-Mietprüfung ${tax.year}", Modifier.testTag("annual_rent_check")) {
    val missing = tax.rentRows.sumOf { it.missing }
    Ui2FactRow("Soll laut Mietverlauf", unitMoney(tax.rentRows.sumOf { it.expected }))
    Ui2FactRow("Ist laut Belegen", unitMoney(tax.rentRows.sumOf { it.actual }))
    Ui2FactRow("Offener Unterschied", unitMoney(missing))
    tax.rentRows.filter { abs(it.difference) > 0.01 || it.missingMonths.isNotEmpty() }.forEach { row ->
        val months = row.missingMonths.joinToString(", ") { it.toString().padStart(2, '0') }
        val facts = "Soll ${unitMoney(row.expected)} · Ist ${unitMoney(row.actual)}"
        TaxAmountRow(row.unit.label, facts + if (months.isEmpty()) "" else "\nUnterdeckung in: $months",
            (if (row.difference > 0) "+" else "") + unitMoney(row.difference), row.missing > 0.01 || months.isNotEmpty()) {
            onDetail(TaxDetail("Mietprüfung ${row.unit.label}", row.actual, facts + if (months.isEmpty()) "" else " · Auffällige Monate: $months",
                row.missing > 0.01, row.receipts))
        }
    }
    Text("Mieterwechsel zählen zeitanteilig. In die Anlage V gehen nur tatsächlich erfasste Zahlungen ein.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun TaxCheckLine(check: AnnualClosingCheck) {
    val (icon, label) = when (check.state) {
        ClosingCheckState.OK -> Icons.Filled.CheckCircle to "Erfüllt"
        ClosingCheckState.REVIEW -> Icons.Outlined.WarningAmber to "Prüfen"
        ClosingCheckState.BLOCKED -> Icons.Filled.Error to "Kritisch"
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        Icon(icon, label, Modifier.size(20.dp), tint = check.state.tone().colors.content)
        Column(Modifier.weight(1f)) {
            Text(check.title, style = MaterialTheme.typography.titleSmall)
            Text(check.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TaxApprovalCard(tax: TaxYear) = Ui2Section("Manuelle Jahres-Freigabe ${tax.year}", Modifier.testTag("annual_manual_approval")) {
    TaxApprovalNotice(tax, "annual_approval_status")
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (tax.approval.current && tax.approval.at.isNotBlank()) Text("Freigegeben: ${DateFormatUtils.displayText(tax.approval.at.replace('T', ' ').take(16))}",
        style = MaterialTheme.typography.bodySmall, color = muted)
    if (tax.blocked == 0 && tax.review > 0) Text("${tax.review} ${if (tax.review == 1) "Prüfpunkt bleibt" else "Prüfpunkte bleiben"} sichtbar. Die Freigabe bestätigt, dass du sie bewusst geprüft hast.",
        style = MaterialTheme.typography.bodySmall, color = muted)
    Text("Ändern sich danach Belege, Mieten, Objekt- oder Darlehensdaten des Jahres, wird die Freigabe automatisch ungültig.",
        style = MaterialTheme.typography.bodySmall, color = muted)
    if (tax.approval.current) Ui2SecondaryButton("Freigabe aufheben", tax.approval.revoke, Modifier.fillMaxWidth().testTag("annual_revoke"))
    else Ui2PrimaryButton(if (tax.approval.wasSet) "Erneut freigeben" else "Als geprüft freigeben", tax.approval.approve,
        Modifier.fillMaxWidth().testTag("annual_approve"), enabled = tax.blocked == 0)
}

@Composable
private fun AnlageVPreviewPage(tax: TaxYear, onBack: () -> Unit) =
    Ui2Page("Anlage V – Vorschau", "${tax.property.name.ifBlank { "Keine Immobilie" }} · Steuerjahr ${tax.year}", onBack, "anlage_v_preview") { twoColumns ->
        TaxNotice(when {
            tax.blocked > 0 -> "Kritische Punkte offen: nicht ungeprüft in ELSTER übernehmen"
            tax.review > 0 -> "Werte vor der Übernahme prüfen"
            else -> "Automatische Prüfungen ohne offenen Punkt"
        }, when { tax.blocked > 0 -> Ui2Tone.Danger; tax.review > 0 -> Ui2Tone.Warning; else -> Ui2Tone.Success },
            if (tax.open > 0) Icons.Outlined.WarningAmber else Icons.Outlined.CheckCircle, "anlage_v_status")
        val income: @Composable ColumnScope.() -> Unit = {
            PreviewCard("Einnahmen", tax.preview.first, "Keine auswertbaren Einnahmen erfasst.", "Einnahmen gesamt", tax.summary.totalIncome)
        }
        val expenses: @Composable ColumnScope.() -> Unit = {
            PreviewCard("Werbungskosten", tax.preview.second, "Keine auswertbaren Werbungskosten erfasst.", "Werbungskosten gesamt", tax.summary.totalExpenses)
        }
        if (twoColumns) Ui2Columns({ income(); TaxResultCard(tax.summary) }, expenses) else { income(); expenses(); TaxResultCard(tax.summary) }
        Text("Übernahmewerte aus den aktuellen App-Daten. Ohne feste ELSTER-Zeilennummern, weil sich die Formulare je Steuerjahr unterscheiden können.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
private fun PreviewCard(title: String, values: List<AnlageVPreviewValue>, empty: String, totalLabel: String, total: Double) = Ui2Section(title) {
    if (values.isEmpty()) Text(empty, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    values.forEach { value ->
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Ui2FactRow(value.label, unitMoney(value.amount))
            Text(listOf("Quelle: ${value.source}", value.note).filter(String::isNotBlank).joinToString("\n"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val (label, tone) = when (value.checkStatus) { "KRITISCH" -> "Kritisch" to Ui2Tone.Danger; "PRÜFEN" -> "Prüfen" to Ui2Tone.Warning; else -> "Geprüft" to Ui2Tone.Success }
            Ui2Badge(label, tone)
        }
        Ui2RowDivider()
    }
    Ui2FactRow(totalLabel, unitMoney(total))
}

@Composable
private fun TaxDetailDialog(detail: TaxDetail, onReceipt: (Receipt) -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(detail.title, Modifier.semantics { heading() }) },
    text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp).testTag("tax_detail"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (detail.amount != null) item { Text("Summe: ${unitMoney(detail.amount)}", style = MaterialTheme.typography.titleMedium) }
            if (detail.note.isNotBlank()) item { Text(detail.note, style = MaterialTheme.typography.bodyMedium,
                color = if (detail.warning) Ui2Tone.Danger.colors.content else MaterialTheme.colorScheme.onSurfaceVariant) }
            if (detail.receipts.isEmpty()) item { Text("Kein einzelner Beleg hinterlegt. Der Wert stammt aus Stammdaten oder einer Berechnung.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            // Doppelte Beleg-IDs sind selbst ein Prüfpunkt: Die Datenbank-ID bleibt eindeutig.
            items(detail.receipts, key = { it.id }) { receipt ->
                Ui2Card { Ui2ListRow(receipt.aussteller.ifBlank { receipt.getEffectiveDisplayId() }, Modifier.testTag("tax_receipt_${receipt.id}"),
                    listOf(DateFormatUtils.safeFormat(receipt.datum), receipt.unterkategorie, receipt.wohneinheit, unitMoney(receipt.bruttobetrag))
                        .filter(String::isNotBlank).joinToString(" · "), Icons.AutoMirrored.Outlined.ReceiptLong, onClick = { onReceipt(receipt) }) }
            }
        }
    },
    confirmButton = { TextButton(onDismiss) { Text("Schließen") } }
)
