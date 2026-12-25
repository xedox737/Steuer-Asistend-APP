package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.mietverhaeltnis.Mieterkontakt
import com.example.data.ManagedDocument
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import java.time.YearMonth

/** Verbindet Einheitenübersicht und Einheit-Detail mit gespeicherten Daten. Darstellung: UnitsOverviewScreen, UnitDetailScreen. */
@Composable
internal fun UnifiedPropertyUnitsScreen(
    viewModel: ReceiptViewModel,
    property: PropertyMetadata,
    units: List<WohneinheitStatus>,
    receipts: List<Receipt>,
    documents: List<ManagedDocument>,
    onBackToProperty: () -> Unit
) = UnifiedPropertyUnitsScreen(viewModel, property, units, receipts, documents,
    onAnnualDetails = { viewModel.setScreen(AppScreen.RENT_OVERVIEW) }, onBackToProperty = onBackToProperty)

@Composable
internal fun UnifiedPropertyUnitsScreen(
    viewModel: ReceiptViewModel,
    property: PropertyMetadata,
    units: List<WohneinheitStatus>,
    receipts: List<Receipt>,
    documents: List<ManagedDocument>,
    onAnnualDetails: () -> Unit,
    onBackToProperty: () -> Unit
) {
    val context = LocalContext.current
    val identityError = viewModel.unitIdentityError(property)
    if (identityError != null) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("property_units_overview")
            .padding(horizontal = Ui2.screenPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Ui2PageHeader("Einheiten prüfen", property.name, onBackToProperty, "units_back")
            Text(identityError, Modifier.testTag("unit_identity_error"), color = MaterialTheme.colorScheme.error)
        }
        return
    }
    val bankAssignments by viewModel.bankRentAssignments.collectAsStateWithLifecycle()
    val bankLinks by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val bankTransactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    var selectedUnitId by rememberSaveable(property.propertyId) { mutableStateOf<String?>(null) }
    var monthText by rememberSaveable(property.propertyId) { mutableStateOf(YearMonth.now().toString()) }
    val month = YearMonth.parse(monthText)
    var quickMonthId by remember { mutableStateOf<String?>(null) }
    var quickTenantId by remember { mutableStateOf<String?>(null) }
    var showInitialBatch by remember { mutableStateOf(false) }
    var historyVersion by remember { mutableIntStateOf(0) }
    fun idOf(unit: WohneinheitStatus) = PropertyUnitScopedData.stableUnitId(property.propertyId, unit)

    val selected = units.firstOrNull { idOf(it) == selectedUnitId }
    if (selected != null) {
        UnifiedUnitDetailScreen(
            viewModel = viewModel,
            property = property,
            unit = selected,
            units = units,
            receipts = receipts,
            documents = documents,
            bankAssignments = bankAssignments,
            bankLinks = bankLinks,
            bankTransactions = bankTransactions,
            onBack = { selectedUnitId = null }
        )
        return
    }

    val rows = remember(property.propertyId, units, receipts, month, historyVersion, bankAssignments, bankLinks, bankTransactions) {
        units.map { unit ->
            unitMonthRow(
                unit, idOf(unit), UnitRentalDetailStore.load(context, property.propertyId, idOf(unit)).rooms,
                RentTrackingLogic.month(context, property.propertyId, unit, receipts, month,
                    bankAssignments, bankLinks, bankTransactions, units),
                month
            )
        }
    }
    val annual = remember(property.propertyId, units, receipts, month.year, historyVersion, bankAssignments, bankLinks, bankTransactions) {
        val years = RentTrackingLogic.year(context, property.propertyId, units, receipts, month.year,
            bankAssignments, bankLinks, bankTransactions)
        UnitYearTotals(month.year, years.sumOf { it.expected }, years.sumOf { it.actual }, years.sumOf { it.outstanding })
    }

    if (showInitialBatch) InitialRentBatchDialog(property, units, viewModel,
        onSaved = { historyVersion++ }, onDismiss = { showInitialBatch = false })
    rows.firstOrNull { it.unitId == quickMonthId }?.let { row ->
        UnitMonthlyCheckDialog(row.label, monthLabel(month), row.expected, row.actual, row.missing,
            onDismiss = { quickMonthId = null })
    }
    units.firstOrNull { idOf(it) == quickTenantId }?.let { unit ->
        TenantHistoryDialog(unit, PropertyUnitScopedData.rentValue(context, property.propertyId, unit, "nk"),
            PropertyUnitScopedData.rentValue(context, property.propertyId, unit, "other"),
            onDismiss = { quickTenantId = null },
            onCurrentTenantChanged = {},
            onHistoryChanged = { historyVersion++; viewModel.refreshPropertyUnits(property.propertyId) },
            propertyId = property.propertyId, initiallyShowChange = true)
    }

    UnitsOverviewScreen(
        propertyName = property.name,
        rows = rows,
        month = month,
        annual = annual,
        factsOf = { unitId ->
            units.firstOrNull { idOf(it) == unitId }?.let { unit ->
                loadUnitFacts(context, property.propertyId, unit,
                    TenantHistoryStore.load(context, property.propertyId, unitId, unit.name))
            }
        },
        actions = UnitsOverviewActions(
            onMonth = { monthText = it.toString() },
            onOpen = { selectedUnitId = it },
            onMonthlyCheck = { quickMonthId = it },
            onTenantChange = { quickTenantId = it },
            onBatch = { showInitialBatch = true },
            onAnnualDetails = onAnnualDetails,
            onBack = onBackToProperty
        )
    )
}

private fun loadUnitFacts(
    context: android.content.Context, propertyId: String, unit: WohneinheitStatus, periods: List<TenantPeriod>
): UnitProfile {
    val unitId = PropertyUnitScopedData.stableUnitId(propertyId, unit)
    return unitFacts(unit, unitId, periods,
        PropertyUnitScopedData.rentValue(context, propertyId, unit, "nk"),
        PropertyUnitScopedData.rentValue(context, propertyId, unit, "other"),
        UnitRentalDetailStore.load(context, propertyId, unitId))
}

@Composable
private fun UnifiedUnitDetailScreen(
    viewModel: ReceiptViewModel,
    property: PropertyMetadata,
    unit: WohneinheitStatus,
    units: List<WohneinheitStatus>,
    receipts: List<Receipt>,
    documents: List<ManagedDocument>,
    bankAssignments: List<com.example.data.BankRentAssignment>,
    bankLinks: List<com.example.data.BankReceiptLink>,
    bankTransactions: List<com.example.data.BankTransaction>,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val reviewState by viewModel.documentAiReviewState.collectAsStateWithLifecycle()
    var showHistory by remember { mutableStateOf(false) }
    var showMonthCheck by remember { mutableStateOf(false) }
    var selectedDocumentId by remember { mutableStateOf<String?>(null) }
    var editUnit by remember { mutableStateOf(false) }
    var editRentalDetails by remember { mutableStateOf(false) }
    var editContact by rememberSaveable { mutableStateOf(false) }
    var showStatusDialog by remember { mutableStateOf(false) }
    var detailsVersion by remember { mutableIntStateOf(0) }

    val unitId = PropertyUnitScopedData.stableUnitId(property.propertyId, unit)
    var historyReadError by remember(unitId, detailsVersion) { mutableStateOf(TenantHistoryStore.read(context, property.propertyId, unitId, unit.name).error) }
    val unitDocs = documents.filter { it.unitId == unitId }
    val periods = remember(unitId, unit, detailsVersion) {
        TenantHistoryStore.ensureCurrentPeriod(
            context = context,
            unit = unit,
            nebenkosten = PropertyUnitScopedData.rentValue(context, property.propertyId, unit, "nk"),
            sonstige = PropertyUnitScopedData.rentValue(context, property.propertyId, unit, "other"),
            propertyId = property.propertyId
        )
    }
    val activePeriod = TenantHistoryStore.currentAt(periods)
    val latestPeriod = periods.maxByOrNull { it.startDate }
    val facts = remember(unit, periods, detailsVersion) { loadUnitFacts(context, property.propertyId, unit, periods) }
    val currentMonth = YearMonth.now()
    val recentMonths = remember(property.propertyId, unit, units, receipts, detailsVersion, periods, currentMonth, bankAssignments, bankLinks, bankTransactions) {
        (5 downTo 0).map { back ->
            val value = currentMonth.minusMonths(back.toLong())
            value to RentTrackingLogic.month(context, property.propertyId, unit, receipts, value,
                bankAssignments, bankLinks, bankTransactions, units)
        }
    }
    val lastPayment = remember(property.propertyId, unitId, receipts, bankAssignments, bankLinks, bankTransactions) {
        LedgerPaymentPresentation.lastRentalPayment(property.propertyId, unitId, receipts,
            bankAssignments, bankLinks, bankTransactions)
    }
    val monthStates = recentMonths.map { (value, projection) ->
        UnitMonthState(value, unitPaymentState(facts.rented, projection.expected, projection.missing, value, currentMonth))
    }
    val current = recentMonths.last().second
    val payment = UnitPaymentInfo(currentMonth, current.expected, current.actual, current.missing, monthStates.last().state,
        lastPayment?.let { unitMoney(it.amount) }, lastPayment?.date?.let(DateFormatUtils::safeFormat), monthStates)

    val selectedDocument = selectedDocumentId?.let { id -> unitDocs.firstOrNull { it.documentId == id } }
    if (selectedDocument != null) {
        LaunchedEffect(selectedDocument.documentId) { viewModel.ensureManagedDocumentReady(selectedDocument.documentId) }
        val selectedReview = reviewState.pending[selectedDocument.documentId]?.takeIf { it.matches(selectedDocument) }
        // Die Dokumentseite wird mit Schritt 11c neu gestaltet und behält bis dahin ihre Höchstbreite.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 900.dp).fillMaxSize()) {
                ManagedDocumentDetailScreen(
                    document = selectedDocument,
                    property = property,
                    units = listOf(unit),
                    onBack = { selectedDocumentId = null },
                    onAnalyze = { viewModel.analyzeManagedDocument(selectedDocument.documentId) },
                    onDownload = { viewModel.downloadManagedDocument(selectedDocument.documentId) },
                    onSync = { viewModel.syncManagedDocumentNow(selectedDocument.documentId) },
                    onUpdatePresentation = { title, description ->
                        viewModel.updateManagedDocumentPresentation(selectedDocument.documentId, title, description)
                    },
                    hasPendingReview = selectedReview != null,
                    onReviewPending = { viewModel.showDocumentAiReview(selectedDocument.documentId) },
                    operationStatus = reviewState.messages[selectedDocument.documentId]
                )
            }
        }
        selectedReview?.let { review ->
            if (selectedDocument.documentId !in reviewState.dismissed) {
                DocumentAiReviewDialog(
                    selectedDocument,
                    review,
                    listOf(unit),
                    property,
                    viewModel,
                    reviewState
                )
            }
        }
        return
    }

    if (showHistory) {
        TenantHistoryDialog(
            unit = unit,
            nebenkostenCurrent = activePeriod?.nebenkosten ?: latestPeriod?.nebenkosten ?: PropertyUnitScopedData.rentValue(context, property.propertyId, unit, "nk"),
            sonstigeCurrent = activePeriod?.sonstige ?: latestPeriod?.sonstige ?: PropertyUnitScopedData.rentValue(context, property.propertyId, unit, "other"),
            onDismiss = { showHistory = false },
            onCurrentTenantChanged = { newPeriod ->
                PropertyUnitScopedData.setRentValues(
                    context,
                    property.propertyId,
                    unit,
                    newPeriod.nebenkosten,
                    newPeriod.sonstige
                )
                viewModel.updateWohneinheit(
                    unit.copy(
                        status = "Vermietet",
                        mieter = newPeriod.tenantName,
                        kaltmiete = newPeriod.kaltmiete,
                        mietvertragsstart = newPeriod.startDate
                    )
                )
            },
            onHistoryChanged = { detailsVersion++; viewModel.refreshPropertyUnits(property.propertyId) },
            propertyId = property.propertyId
        )
    }

    if (showMonthCheck) {
        UnitMonthlyCheckDialog(facts.title, monthLabel(currentMonth), payment.expected, payment.actual, payment.missing,
            onDismiss = { showMonthCheck = false })
    }

    if (showStatusDialog) {
        UnitStatusDialog(
            unit = unit,
            periods = periods,
            onDismiss = { showStatusDialog = false },
            onSave = { status, effectiveDate ->
                com.example.data.OfflineBackupCoordinator.shared.writing {
                    if (TenantHistoryStore.read(context, property.propertyId, unitId, unit.name).damaged) {
                        historyReadError = StoredListRead.ERROR
                    } else {
                    val endsCurrentLease = status in setOf(
                        "Leerstand",
                        "Renovierung",
                        "Vermarktung / Inseriert",
                        "Neuvermietung geplant"
                    )
                    if (endsCurrentLease) {
                        val updatedPeriods = periods.map { period ->
                            if (period.id == activePeriod?.id) period.copy(endDate = effectiveDate) else period
                        }
                        if (TenantHistoryStore.save(context, property.propertyId, unitId, unit.name, updatedPeriods)) {
                        viewModel.updateWohneinheit(
                            unit.copy(
                                status = status,
                                mieter = "",
                                mietvertragsstart = ""
                            )
                        )
                        detailsVersion++
                        } else historyReadError = StoredListRead.ERROR
                    } else {
                        viewModel.updateWohneinheit(unit.copy(status = status))
                    }
                    if (historyReadError == null) UnitStatusMetaStore.save(context, property.propertyId, unitId, status, effectiveDate)
                    }
                }
                showStatusDialog = false
            }
        )
    }

    if (editUnit) {
        UnitEditDialog(unit, facts.rental.rooms, onDismiss = { editUnit = false }, onSave = { area, rooms ->
            if (area != unit.wohnflaeche) viewModel.updateWohneinheit(unit.copy(wohnflaeche = area))
            UnitRentalDetailStore.save(context, property.propertyId, unitId, facts.rental.copy(rooms = rooms))
            detailsVersion++
            editUnit = false
        })
    }

    if (editRentalDetails) {
        UnitRentalDetailsDialog(
            initial = facts.rental,
            onDismiss = { editRentalDetails = false },
            onSave = { updated ->
                UnitRentalDetailStore.save(context, property.propertyId, unitId, updated)
                detailsVersion++
                editRentalDetails = false
            }
        )
    }

    val leaseId = facts.leaseId
    if (editContact && leaseId != null) {
        UnitContactDialog(facts.tenant, facts.phone, facts.email, onDismiss = { editContact = false }) { phone, email ->
            Mieterkontakt.speichern(context, property.propertyId, unitId, unit.name, leaseId, phone, email).also { problem ->
                if (problem == null) { detailsVersion++; editContact = false; viewModel.syncAllToDriveAutomatically() }
            }
        }
    }
    fun openContact(action: String, address: String) {
        runCatching { context.startActivity(android.content.Intent(action, android.net.Uri.parse(address))) }.onFailure {
            android.widget.Toast.makeText(context, "Dafür ist keine passende App installiert.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    UnitDetailScreen(
        propertyName = property.name,
        facts = facts,
        payment = payment,
        history = remember(periods) { unitHistory(periods) },
        documents = unitDocs,
        documentChecks = unitDocumentChecks(unitDocs, documents),
        historyError = historyReadError,
        actions = UnitDetailActions(
            onBack = onBack,
            onEditUnit = { editUnit = true },
            onEditRental = { editRentalDetails = true },
            onEditContact = { editContact = true },
            onCall = { openContact(android.content.Intent.ACTION_DIAL, "tel:" + android.net.Uri.encode(facts.phone)) },
            onMail = { openContact(android.content.Intent.ACTION_SENDTO, "mailto:" + android.net.Uri.encode(facts.email, "@")) },
            onTenantChange = { showHistory = true },
            onStatus = { showStatusDialog = true },
            onMonthlyCheck = { showMonthCheck = true },
            onDocument = { selectedDocumentId = it.documentId }
        )
    )
}
