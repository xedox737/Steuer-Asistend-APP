package com.example.ui


import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Receipt
import java.time.LocalDate
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

internal fun isRentalIncomeReceipt(receipt: Receipt): Boolean {
    val sub = receipt.unterkategorie.trim()
    if (receipt.hauptkategorie == "Miete, Nebenkosten & Kaution") {
        return sub !in setOf("Kaution", "Einzahlung Kaution", "Rückzahlung Kaution")
    }
    return receipt.hauptkategorie == "Sonstige Einnahmen" &&
        (sub.contains("Betriebskosten", true) || sub.contains("Miete", true))
}

// The receipt's accounting/DATEV release is independent of payment confirmation.
internal fun isConfirmedRentalIncomeReceipt(receipt: Receipt): Boolean =
    isRentalIncomeReceipt(receipt) && receipt.pruefstatus in setOf("GEPRUEFT", "KORRIGIERT") &&
        receipt.exportStatus !in setOf("ENTWURF", "KI_VORSCHLAG", "ZU_PRUEFEN", "AUSGESCHLOSSEN") &&
        receipt.deletionStatus in setOf("", "ACTIVE") && receipt.bruttobetrag.isFinite()

internal enum class RentPaymentComponent { RENT, UTILITIES, COMBINED }

internal fun rentPaymentComponent(paymentType: String): RentPaymentComponent =
    if (paymentType == com.example.data.BankSplitPaymentType.RENT) RentPaymentComponent.RENT
    else RentPaymentComponent.UTILITIES

internal fun rentPaymentComponent(receipt: Receipt): RentPaymentComponent {
    val sub = receipt.unterkategorie
    val utilities = sub.contains("Nebenkosten", true) || sub.contains("Betriebskosten", true)
    val rent = sub.contains("Miete", true)
    return when {
        utilities && !rent -> RentPaymentComponent.UTILITIES
        !utilities && rent && !sub.contains("Warm", true) && !sub.contains("Pauschal", true) &&
            !sub.contains("Gesamt", true) -> RentPaymentComponent.RENT
        else -> RentPaymentComponent.COMBINED
    }
}

@Composable
fun RentIncomeOverviewScreen(
    viewModel: ReceiptViewModel,
    propertyScoped: Boolean = false,
    historyVersion: Int = 0,
    onMonthlyCheck: () -> Unit = {},
    onTenantHistory: (String, WohneinheitStatus) -> Unit = { _, _ -> },
    onPlanOpen: (Boolean) -> Unit = {},
    header: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val units by viewModel.wohneinheitenStatus.collectAsStateWithLifecycle()
    val metadata by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val bankAssignments by viewModel.bankRentAssignments.collectAsStateWithLifecycle()
    val bankLinks by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val bankTransactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    val bankSuggestions by viewModel.bankRentSuggestions.collectAsStateWithLifecycle()
    var showReview by rememberSaveable { mutableStateOf(false) }
    var prefsVersion by remember { mutableIntStateOf(0) }
    val groups = remember(properties, units, metadata, propertyScoped, historyVersion, prefsVersion) {
        val visible = if (propertyScoped) listOfNotNull(metadata) else properties
        visible.map { property -> RentPropertyUnits(property,
            if (property.propertyId == metadata?.propertyId) units else viewModel.getWohneinheitenForProperty(property)) }
    }
    val scopedReceipts = remember(receipts, groups, propertyScoped) {
        RentOverviewPresentation.scopedReceipts(groups, receipts, propertyScoped)
    }
    val years = remember(groups, scopedReceipts, bankAssignments, historyVersion, prefsVersion) {
        RentOverviewPresentation.years(context, groups, scopedReceipts, bankAssignments = bankAssignments)
    }
    var selectedYear by rememberSaveable(if (propertyScoped) metadata?.propertyId else "all") { mutableIntStateOf(LocalDate.now().year) }
    val yearMenu = rememberUi2Menu()
    val overview = remember(
        groups, scopedReceipts, selectedYear, prefsVersion, historyVersion,
        bankAssignments, bankLinks, bankTransactions, bankSuggestions
    ) {
        RentOverviewPresentation.year(
            context, groups, scopedReceipts, selectedYear,
            bankAssignments, bankLinks, bankTransactions, bankSuggestions
        )
    }
    var editing by remember { mutableStateOf<RentOverviewUnit?>(null) }
    // Nach dem Drehen des Geräts bleibt die Seite offen: die Kennung überlebt, die Zeile kommt aus der Übersicht.
    var editingKey by rememberSaveable { mutableStateOf<String?>(null) }
    var originalProperty by rememberSaveable { mutableStateOf<String?>(null) }
    if (editing == null) editingKey?.let { key -> overview.rows.firstOrNull { it.key == key }?.let { editing = it } }
    var pendingPlan by remember { mutableStateOf<ValidRentPlan?>(null) }
    var storeError by remember { mutableStateOf<String?>(null) }
    fun dismissEditor() {
        editing = null
        editingKey = null
        pendingPlan = null
        originalProperty?.let(viewModel::selectProperty)
        originalProperty = null
    }
    // Existing updateWohneinheit writes the selected property. Wait for that existing
    // selection to become active before saving, then restore the global overview context.
    LaunchedEffect(pendingPlan, metadata?.propertyId) {
        val row = editing
        val plan = pendingPlan
        if (row != null && plan != null && metadata?.propertyId == row.property.propertyId) {
            val propertyId = row.property.propertyId
            val unitId = PropertyUnitScopedData.stableUnitId(propertyId, row.unit)
            if (TenantHistoryStore.read(context, propertyId, unitId, row.unit.name).damaged) {
                storeError = StoredListRead.ERROR
                pendingPlan = null
                return@LaunchedEffect
            }
            val stored = TenantHistoryStore.ensureCurrentPeriod(
                context, row.unit, row.nebenkosten, row.sonstige, propertyId
            )
            val active = stored.lastOrNull { it.active && it.tenantName == row.unit.mieter }
                ?: stored.lastOrNull { it.active }
            val updated = if (active == null) {
                stored
            } else when (plan.mode) {
                RentPlanEditMode.CORRECT_EXISTING -> stored.map { period ->
                    if (period.id == active.id) period.copy(
                        kaltmiete = plan.kalt,
                        nebenkosten = plan.nk,
                        sonstige = plan.other,
                        startDate = plan.date
                    ) else period
                }
                RentPlanEditMode.CHANGE_FROM_DATE -> stored.map { period ->
                    if (period.id != active.id) period else period.copy(
                        rentChanges = (period.rentChanges.filterNot { it.effectiveDate == plan.date } +
                            RentAmountChange(plan.date, plan.kalt, plan.nk, plan.other))
                            .sortedBy { it.effectiveDate }
                    )
                }
            }
            if (active != null) {
                if (!TenantHistoryStore.save(context, propertyId, unitId, row.unit.name, updated)) {
                    storeError = StoredListRead.ERROR
                    pendingPlan = null
                    return@LaunchedEffect
                }
            }

            val currentPeriod = updated.lastOrNull { it.active && it.tenantName == row.unit.mieter }
                ?: updated.lastOrNull { it.active }
            val currentAmounts = currentPeriod?.amountsAt(LocalDate.now())
                ?: RentAmounts(plan.kalt, plan.nk, plan.other)
            PropertyUnitScopedData.setRentValues(
                context, propertyId, row.unit, currentAmounts.nebenkosten, currentAmounts.sonstige
            )
            viewModel.updateWohneinheit(
                row.unit.copy(
                    kaltmiete = currentAmounts.kaltmiete,
                    mietvertragsstart = if (plan.mode == RentPlanEditMode.CORRECT_EXISTING) plan.date else row.unit.mietvertragsstart
                )
            )
            prefsVersion++
            dismissEditor()
        }
    }

    val leftList = rememberLazyListState()
    val rightList = rememberLazyListState()
    val planOpen = editing != null
    LaunchedEffect(planOpen) { onPlanOpen(planOpen) }
    editing?.let { row ->
        val units = groups.firstOrNull { it.property.propertyId == row.property.propertyId }?.units.orEmpty()
        key(row.key) {
            RentPlanPage(row.unit, row.property.name.ifBlank { row.property.adresse }, row.nebenkosten, row.sonstige,
                periods = TenantHistoryStore.load(context, row.property.propertyId,
                    PropertyUnitScopedData.stableUnitId(row.property.propertyId, row.unit), row.unit.name),
                onDismiss = { storeError = null; dismissEditor() }, onSave = { plan -> pendingPlan = plan }, storeError = storeError,
                incomeBreakdown = scopedReceipts.filter { ReceiptUnitResolver.belongs(it, row.property.propertyId, row.unit, units) &&
                    RentOverviewPresentation.date(it.datum)?.year == selectedYear && isRentalIncomeReceipt(it) }
                    .groupBy { it.unterkategorie.ifBlank { "Sonstige Mieteinnahmen" } }.mapValues { (_, values) -> values.sumOf { it.bruttobetrag } })
        }
        return
    }
    RentColumns("rent_overview", leftList, rightList, left = {
        storeError?.let { error -> item { Text(error, color = Ui2Tone.Danger.colors.content) } }
        item { header() }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { selectedYear-- }, modifier = Modifier.testTag("rent_year_previous")) {
                        Icon(Icons.Default.ChevronLeft, "Vorheriges Mietjahr", tint = MaterialTheme.colorScheme.primary)
                    }
                    OutlinedButton(onClick = { yearMenu.toggle() }, shape = Ui2.shape,
                        border = BorderStroke(1.dp, if (yearMenu.open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant), colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.testTag("rent_year"), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)) {
                        Text(selectedYear.toString(), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Icon(if (yearMenu.open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { selectedYear++ }, modifier = Modifier.testTag("rent_year_next")) {
                        Icon(Icons.Default.ChevronRight, "Nächstes Mietjahr", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                if (yearMenu.open) Ui2ChoiceCard(true) {
                    Ui2ChoiceList(years.map { Ui2Option(it, it.toString(), Ui2MenuIcons.calendar) }, selectedYear, "rent_year") { yearMenu.close(); selectedYear = it }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("rent_metrics")) {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RentMetric("Ist-Einnahmen", overview.actual, Icons.AutoMirrored.Filled.TrendingUp, Ui2Tone.Success.colors.content, "Zugeordnet · $selectedYear", Modifier.weight(1f), "actual")
                    RentMetric("Soll-Miete", overview.expected, Icons.Default.CalendarMonth, MaterialTheme.colorScheme.primary, "Jahres-Soll · $selectedYear", Modifier.weight(1f), "expected")
                }
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RentMetric("Nebenkosten", overview.utilities, Icons.Default.Payments, Ui2Tone.Warning.colors.content, "Eindeutige Einnahmen", Modifier.weight(1f), "utilities")
                    RentMetric("Offen", overview.missing, Icons.Default.Warning,
                        if (overview.missing > .01) Ui2Tone.Danger.colors.content else Ui2Tone.Success.colors.content, "Zum Jahres-Soll", Modifier.weight(1f), "missing")
                }
            }
        }
        item { RentYearChart(overview, onMonthlyCheck) }
        if (overview.reviews.isNotEmpty()) item {
            RentCard(Modifier.testTag("rent_unassigned")) {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, null, tint = Ui2Tone.Warning.colors.content, modifier = Modifier.size(24.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val count = overview.reviews.size
                        val unassignedReceiptsOnly = overview.reviews.all { it.receipt?.let(::isConfirmedRentalIncomeReceipt) == true }
                        Text(if (unassignedReceiptsOnly) "$count Mietzahlung${if (count == 1) "" else "en"} nicht zugeordnet"
                            else "$count Zahlung${if (count == 1) "" else "en"} zu prüfen", fontSize = 13.sp, lineHeight = 17.sp,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Text("${NumberFormatter.format(overview.reviews.sumOf { it.amount })} müssen geprüft werden",
                            fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = { showReview = true }, modifier = Modifier.testTag("rent_review_payments"), contentPadding = PaddingValues(0.dp)) {
                    Text("Zahlungen prüfen", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, lineHeight = 16.sp)
                    Icon(Icons.Default.ChevronRight, null, Modifier.size(16.dp))
                }
            }
        }
    }, right = {
        item { Text("Wohneinheiten", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) }
        if (overview.rows.isEmpty() || (overview.actual == 0.0 && overview.expected == 0.0 && overview.reviews.isEmpty())) item {
            RentCard(Modifier.testTag("rent_empty")) {
                Icon(Icons.Default.HomeWork, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                Text("Noch keine Mieteingänge vorhanden", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text("Hinterlege Mietdaten bei deinen Wohneinheiten und ordne eingehende Zahlungen zu.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(overview.rows, key = { it.key }) { row ->
            RentUnitCard(row, selectedYear, !propertyScoped, onEdit = {
                originalProperty = viewModel.selectedPropertyId.value
                editing = row
                editingKey = row.key
                viewModel.selectProperty(row.property.propertyId)
            }, onHistory = { onTenantHistory(row.property.propertyId, row.unit) })
        }
    })
    if (showReview) RentPaymentReviewDialog(overview.reviews, viewModel) { showReview = false }
}

@Composable
private fun RentCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape = Ui2.shape) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
    }
}

@Composable
private fun RentMetric(title: String, value: Double, icon: ImageVector, color: Color, subtitle: String, modifier: Modifier, tag: String) {
    Card(modifier.fillMaxHeight().heightIn(min = 100.dp).testTag("rent_metric_$tag"), shape = Ui2.shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(28.dp).background(color.copy(alpha = .1f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
                }
                Text(title, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(NumberFormatter.format(value), fontSize = if (NumberFormatter.format(value).length > 14) 17.sp else 20.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = color)
            Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RentYearChart(year: RentOverviewYear, onMonthlyCheck: () -> Unit) {
    val months = year.months
    val upper = months.maxOf { maxOf(it.first, it.second, 0.0) }.coerceAtLeast(1.0)
    val lower = months.minOf { minOf(it.first, it.second, 0.0) }
    val range = upper - lower
    RentCard(Modifier.testTag("rent_chart")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Mietverlauf ${year.year}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            listOf("Soll" to MaterialTheme.colorScheme.primary, "Ist" to Ui2Tone.Success.colors.content).forEach { (label, color) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.size(5.dp).background(color, CircleShape))
                    Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(7.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(84.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.width(47.dp).height(66.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                listOf(upper, (upper + lower) / 2, lower).forEach { value ->
                    Text(if (abs(value) >= 1_000_000) NumberFormat.getNumberInstance(Locale.GERMANY).apply { maximumFractionDigits = 1 }.format(value / 1_000_000) + " Mio. €"
                        else NumberFormat.getIntegerInstance(Locale.GERMANY).format(value) + " €", fontSize = 8.sp, lineHeight = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.weight(1f)) {
                Column(Modifier.fillMaxWidth().height(66.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    repeat(3) { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    months.forEachIndexed { index, (expected, actual) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(Modifier.height(66.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                listOf(Triple(expected, MaterialTheme.colorScheme.primary, "expected"), Triple(actual, Ui2Tone.Success.colors.content, "actual")).forEach { (value, color, kind) ->
                                    Box(Modifier.weight(1f).height(66.dp)) {
                                        Box(Modifier.fillMaxWidth().offset(y = ((upper - maxOf(value, 0.0)) / range * 66).toFloat().dp)
                                            .height((abs(value) / range * 66).toFloat().dp).background(color, RoundedCornerShape(2.dp))
                                            .testTag("rent_bar_${kind}_${index + 1}"))
                                    }
                                }
                            }
                            Text(listOf("Jan", "Feb", "Mär", "Apr", "Mai", "Jun", "Jul", "Aug", "Sep", "Okt", "Nov", "Dez")[index],
                                fontSize = 9.sp, lineHeight = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Jahres-Soll inkl. künftiger Monate", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = onMonthlyCheck, modifier = Modifier.testTag("rent_monthly_check"), contentPadding = PaddingValues(0.dp)) {
                Text("Monatscheck", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun RentUnitCard(row: RentOverviewUnit, year: Int, showProperty: Boolean, onEdit: () -> Unit, onHistory: () -> Unit) {
    val status = when { row.expected <= .01 -> "Kein Soll"; row.missing > .01 -> "${NumberFormatter.format(row.missing)} offen"; else -> "Bezahlt" }
    val statusColor = when { row.expected <= .01 -> MaterialTheme.colorScheme.onSurfaceVariant; row.missing > .01 -> Ui2Tone.Danger.colors.content; else -> Ui2Tone.Success.colors.content }
    RentCard(Modifier.clickable(onClick = onEdit).testTag("rent_unit_${row.key}")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = .1f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.HomeWork, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.unit.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(row.tenants, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Surface(color = if (row.unit.status == "Vermietet") Ui2Tone.Success.colors.content.copy(alpha = .1f) else MaterialTheme.colorScheme.background, shape = RoundedCornerShape(8.dp)) {
                Text(row.unit.status, fontSize = 12.sp, lineHeight = 16.sp, color = if (row.unit.status == "Vermietet") Ui2Tone.Success.colors.content else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(5.dp))
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(32.dp).testTag("rent_edit_${row.key}")) {
                Icon(Icons.Default.Edit, "Mietplan bearbeiten", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
        }
        if (showProperty) Text(row.property.name.ifBlank { row.property.adresse.ifBlank { "Immobilie" } }, fontSize = 12.sp, lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Soll $year", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(NumberFormatter.format(row.expected), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text("Ist $year", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(NumberFormatter.format(row.actual), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ui2Tone.Success.colors.content)
            }
        }
        Text("Monatlich ${NumberFormatter.format(row.monthly)} · Kalt ${NumberFormatter.format(row.unit.kaltmiete)} · NK ${NumberFormatter.format(row.nebenkosten)}",
            fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(if (row.expected <= .01) Icons.Default.Remove else if (row.missing > .01) Icons.Default.Warning else Icons.Default.CheckCircle,
                    null, tint = statusColor, modifier = Modifier.size(15.dp))
                Text(status, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = statusColor, modifier = Modifier.testTag("rent_status_${row.key}"))
            }
            TextButton(onClick = onHistory, modifier = Modifier.testTag("rent_history_${row.key}"), contentPadding = PaddingValues(0.dp)) {
                Icon(Icons.Default.SwapHoriz, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                Text("Mieterwechsel", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
