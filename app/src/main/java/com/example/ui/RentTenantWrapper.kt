package com.example.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.data.Receipt
import java.time.LocalDate
import java.time.YearMonth

private fun receiptMonth(receipt: Receipt): YearMonth? =
    runCatching { YearMonth.from(LocalDate.parse(receipt.datum)) }.getOrNull()

@Composable
fun RentIncomeWithTenantHistoryScreen(viewModel: ReceiptViewModel, propertyScoped: Boolean = false, startWithYear: Boolean = false, onPlanOpen: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val units by viewModel.wohneinheitenStatus.collectAsStateWithLifecycle()
    val metadata by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val bankAssignments by viewModel.bankRentAssignments.collectAsStateWithLifecycle()
    val bankLinks by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val bankTransactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    val bankSuggestions by viewModel.bankRentSuggestions.collectAsStateWithLifecycle()
    var yearView by rememberSaveable { mutableStateOf(startWithYear) }
    var month by rememberSaveable(stateSaver = Saver<YearMonth, String>(save = { it.toString() }, restore = { YearMonth.parse(it) })) {
        mutableStateOf(YearMonth.now())
    }
    var showReview by rememberSaveable { mutableStateOf(false) }
    var selectedUnit by remember { mutableStateOf<Pair<String, WohneinheitStatus>?>(null) }
    var originalProperty by remember { mutableStateOf<String?>(null) }
    var historyVersion by remember { mutableIntStateOf(0) }
    var pendingTenant by remember { mutableStateOf<TenantPeriod?>(null) }
    val groups = remember(properties, metadata, units, propertyScoped, historyVersion) {
        (if (propertyScoped) listOfNotNull(metadata) else properties).map { property ->
            RentPropertyUnits(property, if (property.propertyId == metadata?.propertyId) units else viewModel.getWohneinheitenForProperty(property))
        }
    }
    val scopedReceipts = remember(groups, receipts, propertyScoped) {
        RentOverviewPresentation.scopedReceipts(groups, receipts, propertyScoped)
    }
    LaunchedEffect(pendingTenant, metadata?.propertyId) {
        val selected = selectedUnit
        val period = pendingTenant
        if (selected != null && period != null && metadata?.propertyId == selected.first) {
            PropertyUnitScopedData.setRentValues(context, selected.first, selected.second, period.nebenkosten, period.sonstige)
            viewModel.updateWohneinheit(selected.second.copy(status = "Vermietet", mieter = period.tenantName,
                kaltmiete = period.kaltmiete, mietvertragsstart = period.startDate))
            pendingTenant = null
            historyVersion++
        }
    }
    val reviews = remember(groups, scopedReceipts, bankTransactions, bankAssignments, bankLinks, bankSuggestions, month) {
        RentPaymentReview.build(groups, scopedReceipts, bankTransactions, bankAssignments, bankLinks, bankSuggestions)
            .filter { runCatching { YearMonth.from(LocalDate.parse(it.date)) }.getOrNull() == month }
    }
    // Sechs Monate je Einheit: nicht im Hauptthread rechnen. Bis zum Ergebnis bleibt der letzte Stand sichtbar.
    val state by produceState<RentMonthState?>(null, groups, scopedReceipts, month, historyVersion, bankAssignments, bankLinks, bankTransactions, reviews) {
        value = calculateInBackground {
            fun units(shown: YearMonth) = groups.flatMap { group -> group.units.map { unit ->
                val projection = RentTrackingLogic.month(context, group.property.propertyId, unit, scopedReceipts, shown,
                    bankAssignments, bankLinks, bankTransactions)
                RentMonthUnit(group.property.propertyId, group.property.name.ifBlank { group.property.adresse },
                    unitMonthRow(unit, PropertyUnitScopedData.stableUnitId(group.property.propertyId, unit), "", projection, shown), projection.tenantChangeInMonth)
            } }
            RentMonthState(month, units(month), (5L downTo 0L).map { back -> month.minusMonths(back) }.map { shown ->
                shown to DashboardPresentation.rentShare(unitMonthSummary(units(shown).map { it.row }))
            }, reviews.size, reviews.sumOf { it.amount })
        }
    }
    val systemBack = rememberSystemBack()
    val header: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            if (!propertyScoped) Ui2PageHeader("Mieteingänge", "Zahlungseingänge und Übersicht", systemBack, "rent_back")
            Ui2SegmentedControl(listOf("Monat", "Jahr"), if (yearView) 1 else 0, { yearView = it == 1 }, Modifier.testTag("rent_view"))
        }
    }
    if (yearView) RentIncomeOverviewScreen(viewModel, propertyScoped, historyVersion,
        onMonthlyCheck = { yearView = false },
        onTenantHistory = { propertyId, unit ->
            originalProperty = viewModel.selectedPropertyId.value
            selectedUnit = propertyId to unit
            viewModel.selectProperty(propertyId)
        }, onPlanOpen = onPlanOpen, header = header)
    else RentMonthScreen(state, month, { month = it }, showProperty = !propertyScoped && groups.size > 1, header = header,
        onReview = { showReview = true }, onOpenPayment = { viewModel.setScreen(AppScreen.BANK) }, onUnit = { yearView = true })
    if (showReview) RentPaymentReviewDialog(reviews, viewModel) { showReview = false }
    selectedUnit?.let { (propertyId, unit) ->
        TenantHistoryDialog(unit, PropertyUnitScopedData.rentValue(context, propertyId, unit, "nk"),
            PropertyUnitScopedData.rentValue(context, propertyId, unit, "other"),
            onDismiss = {
                selectedUnit = null
                pendingTenant = null
                originalProperty?.let(viewModel::selectProperty)
                originalProperty = null
            },
            onCurrentTenantChanged = { pendingTenant = it },
            onHistoryChanged = { historyVersion++; viewModel.refreshPropertyUnits(propertyId) }, propertyId = propertyId)
    }
}
