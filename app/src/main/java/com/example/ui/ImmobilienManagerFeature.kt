package com.example.ui

import com.example.util.DateFormatUtils

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.HomeWork
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import com.example.data.ManagedDocument
import com.example.data.Loan
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal data class PropertyManagerSummary(
    val unitCount: Int,
    val rentedCount: Int,
    val vacantCount: Int,
    val expectedRent: Double,
    val actualRent: Double,
    val outstandingRent: Double
)

internal object ImmobilienManagerProjection {
    fun receipts(property: PropertyMetadata, units: List<WohneinheitStatus>, all: List<Receipt>): List<Receipt> {
        if (property.id == 1) {
            return all.filter {
                it.propertyId == property.propertyId ||
                    it.propertyId == com.example.data.StableDocumentIdentity.LEGACY_PROPERTY_ID
            }
        }
        // Never infer a new property's ownership from a display/unit name. Legacy
        // receipts remain on property-1 until the user explicitly assigns them.
        return all.filter { it.propertyId == property.propertyId }
    }

    fun documents(property: PropertyMetadata, all: List<ManagedDocument>): List<ManagedDocument> =
        all.filter { it.propertyId == property.propertyId }

    fun loans(property: PropertyMetadata, all: List<Loan>): List<Loan> = all.filter {
        it.propertyId == property.propertyId ||
            (property.id == 1 && it.propertyId == com.example.data.StableDocumentIdentity.LEGACY_PROPERTY_ID)
    }

    fun summary(units: List<WohneinheitStatus>, receipts: List<Receipt>, month: YearMonth = YearMonth.now()): PropertyManagerSummary {
        val active = units.filter { it.status == "Vermietet" }
        val actual = receipts.filter {
            it.datum.startsWith(month.toString()) && isRentalIncomeReceipt(it)
        }.sumOf { it.bruttobetrag }
        return PropertyManagerSummary(
            unitCount = units.size,
            rentedCount = active.size,
            vacantCount = units.count { it.status != "Vermietet" },
            expectedRent = active.sumOf { it.kaltmiete },
            actualRent = actual,
            outstandingRent = units.sumOf { unit ->
                val unitActual = receipts.filter { receipt ->
                    receipt.datum.startsWith(month.toString()) && isRentalIncomeReceipt(receipt) &&
                        (receipt.unitId == unit.unitId && unit.unitId.isNotBlank() ||
                            receipt.unitId.isBlank() && receipt.wohneinheit == unit.name)
                }.sumOf { it.bruttobetrag }
                RentTrackingLogic.outstanding(if (unit.status == "Vermietet") unit.kaltmiete else 0.0, unitActual)
            }
        )
    }

    fun summary(
        context: android.content.Context,
        property: PropertyMetadata,
        units: List<WohneinheitStatus>,
        receipts: List<Receipt>,
        bankAssignments: List<com.example.data.BankRentAssignment>,
        bankLinks: List<com.example.data.BankReceiptLink>,
        bankTransactions: List<com.example.data.BankTransaction>,
        month: YearMonth = YearMonth.now()
    ): PropertyManagerSummary {
        val rows = units.map { unit ->
            RentTrackingLogic.month(
                context, property.propertyId, unit, receipts, month,
                bankAssignments, bankLinks, bankTransactions, units
            )
        }
        return PropertyManagerSummary(
            unitCount = units.size,
            rentedCount = units.count { it.status == "Vermietet" },
            vacantCount = units.count { it.status != "Vermietet" },
            expectedRent = rows.sumOf { it.expected },
            actualRent = rows.sumOf { it.actual },
            outstandingRent = rows.sumOf { it.missing }
        )
    }
}

internal enum class PropertySection { DASHBOARD, UNITS, RENT, RECEIPTS, FINANCE, RENOVATIONS, DOCUMENTS, TAX, TASKS, UTILITIES_PREP, DATA }

@Composable
internal fun ImmobilienManagerScreen(
    viewModel: ReceiptViewModel,
    propertyDraft: androidx.compose.runtime.MutableState<com.example.app.immobilien.ImmobilienEntwurf> = rememberPropertyDraft()
) {
    val context = LocalContext.current
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val allReceipts by viewModel.receipts.collectAsStateWithLifecycle()
    val selected by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val bankAssignments by viewModel.bankRentAssignments.collectAsStateWithLifecycle()
    val bankLinks by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val bankTransactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    var openedPropertyId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var section by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(PropertySection.DASHBOARD) }
    var showWizard by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val opened = properties.firstOrNull { it.propertyId == openedPropertyId && it.status != IMMOBILIE_ARCHIVIERT }

    if (showWizard) {
        PropertyCreationWizard(
            onDismiss = { showWizard = false },
            onSave = { metadata, units, loan ->
                viewModel.createProperty(metadata, units, loan)
                openedPropertyId = metadata.propertyId
                section = PropertySection.DASHBOARD
                showWizard = false
            },
            draftState = propertyDraft
        )
        return
    }

    if (opened == null) {
        PropertiesOverviewScreen(
            properties,
            unitsOf = viewModel::getWohneinheitenForProperty,
            summaryOf = { property, units, month ->
                ImmobilienManagerProjection.summary(
                    context, property, units, ImmobilienManagerProjection.receipts(property, units, allReceipts),
                    bankAssignments, bankLinks, bankTransactions, month
                )
            },
            onOpen = { property ->
                viewModel.selectProperty(property.propertyId)
                openedPropertyId = property.propertyId
                section = PropertySection.DASHBOARD
            },
            onReactivate = { viewModel.reactivateProperty(it.propertyId) },
            onAdd = { showWizard = true }
        )
    } else {
        LaunchedEffect(opened.propertyId) {
            if (selected?.propertyId != opened.propertyId) viewModel.selectProperty(opened.propertyId)
        }
        PropertyDetailHost(
            viewModel, opened, section,
            bankAssignments, bankLinks, bankTransactions,
            { section = it },
            // Objektwechsel innerhalb einer Unterseite: Bereich bleibt, Objekt wechselt.
            onProperty = { viewModel.selectProperty(it); openedPropertyId = it }
        ) { openedPropertyId = null }
    }
}

@Composable
private fun PropertyDetailHost(
    viewModel: ReceiptViewModel,
    property: PropertyMetadata,
    section: PropertySection,
    bankAssignments: List<com.example.data.BankRentAssignment>,
    bankLinks: List<com.example.data.BankReceiptLink>,
    bankTransactions: List<com.example.data.BankTransaction>,
    onSection: (PropertySection) -> Unit,
    onProperty: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val documents by viewModel.managedDocuments.collectAsStateWithLifecycle()
    val loans by viewModel.loans.collectAsStateWithLifecycle()
    val units by viewModel.wohneinheitenStatus.collectAsStateWithLifecycle()
    val propertyReceipts = ImmobilienManagerProjection.receipts(property, units, receipts)
    val propertyDocuments = ImmobilienManagerProjection.documents(property, documents)
    val propertyLoans = ImmobilienManagerProjection.loans(property, loans)
    val currentRentSummary = remember(
        property.propertyId, units, propertyReceipts,
        bankAssignments, bankLinks, bankTransactions
    ) {
        ImmobilienManagerProjection.summary(
            context, property, units, propertyReceipts,
            bankAssignments, bankLinks, bankTransactions
        )
    }
    var deleteRequested by remember(property.propertyId) { mutableStateOf(false) }
    var annualDetailsFromUnits by androidx.compose.runtime.saveable.rememberSaveable(property.propertyId) { mutableStateOf(false) }
    // „Mietverlauf“ bringt einen eigenen Seitenkopf mit.
    var rentPlanOpen by remember(property.propertyId, section) { mutableStateOf(false) }
    fun goBack() {
        if (section == PropertySection.RENT && annualDetailsFromUnits) {
            annualDetailsFromUnits = false
            onSection(PropertySection.UNITS)
        } else if (section == PropertySection.DASHBOARD) onBack() else onSection(PropertySection.DASHBOARD)
    }
    BackHandler { goBack() }
    Column(Modifier.fillMaxSize()) {
        // Mieteingänge und Einnahmen/Ausgaben teilen sich ihre Seite mit „Mehr“ und erhalten hier den Objektkopf.
        val headline = when (section) {
            PropertySection.RENT -> "Mieteingänge".takeIf { !rentPlanOpen }
            PropertySection.RECEIPTS -> "Einnahmen / Ausgaben"
            PropertySection.UTILITIES_PREP -> "Nebenkosten"
            else -> null
        }
        headline?.let { subtitle ->
            Box(Modifier.padding(horizontal = Ui2.screenPadding)) {
                Ui2PageHeader(property.name, subtitle, { goBack() }, "property_section_back")
            }
        }
        when (section) {
            PropertySection.DASHBOARD -> PropertyObjectScreen(
                viewModel, property, units, currentRentSummary, propertyDocuments.size, propertyLoans.size,
                { goBack() }, { deleteRequested = true }, onSection
            )
            PropertySection.UNITS -> UnifiedPropertyUnitsScreen(viewModel, property, units, propertyReceipts, propertyDocuments, onAnnualDetails = { annualDetailsFromUnits = true; onSection(PropertySection.RENT) }, onBackToProperty = { onSection(PropertySection.DASHBOARD) })
            PropertySection.RENT -> RentIncomeWithTenantHistoryScreen(viewModel, propertyScoped = true, startWithYear = annualDetailsFromUnits, onPlanOpen = { rentPlanOpen = it })
            PropertySection.RECEIPTS -> androidx.compose.runtime.key(property.propertyId) {
                LedgerScreen(viewModel, propertyId = property.propertyId)
            }
            PropertySection.FINANCE -> LoansScreen(viewModel, property.propertyId) { onSection(PropertySection.DASHBOARD) }
            PropertySection.RENOVATIONS -> RenovationReviewScreen(viewModel, property, onProperty) { onSection(PropertySection.DASHBOARD) }
            PropertySection.DOCUMENTS -> DocumentManagementScreen(viewModel, propertyScoped = true, onBack = { onSection(PropertySection.DASHBOARD) })
            PropertySection.TAX -> PropertyTaxAssistant(viewModel) { onSection(PropertySection.DASHBOARD) }
            PropertySection.TASKS -> PropertyTasksScreen(viewModel, property, units, onProperty) { goBack() }
            PropertySection.UTILITIES_PREP -> PropertyUtilitiesPreparation()
            PropertySection.DATA -> PropertyDataScreen(viewModel, property, units.size) { goBack() }
        }
    }
    if (deleteRequested) AlertDialog(
        onDismissRequest = { deleteRequested = false },
        title = { Text("Immobilie archivieren?", fontWeight = FontWeight.Bold) },
        text = { Text("Das Objekt wird aus der aktiven Übersicht entfernt. Belege, Unterlagen, Buchungen und die stabile Objekt-ID bleiben vollständig erhalten.") },
        confirmButton = { Button(onClick = { viewModel.deleteProperty(property); deleteRequested = false; onBack() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Archivieren") } },
        dismissButton = { TextButton(onClick = { deleteRequested = false }) { Text("Abbrechen") } }
    )
}

@Composable internal fun PropertyCoverImage(property: PropertyMetadata, modifier: Modifier = Modifier) {
    val bitmap = remember(property.bildPfad) { property.bildPfad.takeIf { it.isNotBlank() }?.let {
        runCatching { BitmapFactory.decodeFile(com.example.data.LocalOriginalPath.resolveCurrent(it).absolutePath) }.getOrNull()
    } }
    Card(modifier, shape = RoundedCornerShape(10.dp), colors = CardDefaults.cardColors(containerColor = Ui2Tone.Info.colors.container)) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), "Foto von ${property.name}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Default.HomeWork, null, Modifier.size(40.dp), tint = Ui2Tone.Info.colors.content)
            Text("Noch kein Objektbild", style = MaterialTheme.typography.bodySmall, color = Ui2Tone.Info.colors.content, maxLines = 1)
        }
    }
}

@Composable internal fun PropertyImagePicker(property: PropertyMetadata, viewModel: ReceiptViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) com.example.data.OfflineBackupCoordinator.shared.launch(scope, Dispatchers.IO) {
        try {
            viewModel.importPropertyImage(property, uri)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(context, "Objektbild konnte nicht übernommen werden. Bitte Datei prüfen.",
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    } }
    IconButton(onClick = { picker.launch("image/*") }, modifier = modifier.background(MaterialTheme.colorScheme.surface, androidx.compose.foundation.shape.CircleShape)) { Icon(Icons.Default.CameraAlt, "Objektbild hinzufügen", tint = Ui2Tone.Info.colors.content) }
}

@Composable private fun PropertyUtilitiesPreparation() {
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Nebenkosten", fontSize = 20.sp, fontWeight = FontWeight.Black, color = DarkNavy) }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, BorderColor)) {
                Column(Modifier.padding(14.dp), Arrangement.spacedBy(6.dp)) {
                    Text("Für spätere Erweiterung vorbereitet", fontWeight = FontWeight.Bold)
                    Text("In dieser Phase wird bewusst keine Nebenkostenabrechnung, kein Umlageschlüssel und keine Heizkostenberechnung erzeugt. Bestehende Beleg- und Mietlogik bleibt unverändert.", fontSize = 10.sp, color = SlateGray)
                }
            }
        }
    }
}

@Composable
fun MoreScreen(viewModel: ReceiptViewModel) {
    // Geöffnete Unterseiten in Reihenfolge; Zurück führt zur vorherigen, zuletzt ins Menü.
    var trail by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(listOf<String>()) }
    val pageStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    // Keep the menu state in composition even while a full-screen child replaces its list.
    val menuListState = rememberLazyListState()
    val open = { target: String -> if (target !in trail) trail = trail + target }
    val back = {
        trail.lastOrNull()?.let(pageStates::removeState)
        trail = trail.dropLast(1)
    }
    when (val page = trail.lastOrNull()) {
        "help" -> pageStates.SaveableStateProvider(page) {
            HelpFaqScreen(back, onOpenBackup = { open("backup") }, onOpenAbout = { open("about") })
        }
        "about" -> pageStates.SaveableStateProvider(page) {
            AboutImmoPilotScreen(back, onOpenSettings = { open("settings") }, onOpenBackup = { open("backup") })
        }
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = if (page == "backup") Dp.Unspecified else 900.dp).fillMaxSize()) {
                val previous = when (trail.getOrNull(trail.size - 2)) {
                    "help" -> "Zurück zur Hilfe"
                    "about" -> "Zurück zu Über ImmoPilot"
                    else -> "Zurück zu Mehr"
                }
                MoreMenuOrPage(viewModel, page, menuListState, previous, open, back)
            }
        }
    }
}

@Composable
private fun MoreMenuOrPage(
    viewModel: ReceiptViewModel,
    page: String?,
    menuListState: LazyListState,
    backLabel: String,
    open: (String) -> Unit,
    back: () -> Unit
) {
    var showLearnedRules by remember { mutableStateOf(false) }
    val rules by viewModel.bankLearningRules.collectAsStateWithLifecycle()
    if (page == "settings") {
        AppSettingsScreen(viewModel, back)
        return
    }
    if (showLearnedRules) KiLearnedRulesDialog(viewModel) { showLearnedRules = false }
    if (page == "afa" || page == "monitor") {
        if (page == "afa") AfaPortfolioScreen(viewModel, onBack = back)
        else RenovationPortfolioScreen(viewModel, back)
        return
    }
    if (page == "rules") {
        val accounts by viewModel.bankAccounts.collectAsStateWithLifecycle()
        val properties by viewModel.properties.collectAsStateWithLifecycle()
        BankRulesPage(viewModel, rules, accounts, properties, onLearnedKnowledge = { showLearnedRules = true }, onBack = back)
        return
    }
    androidx.activity.compose.BackHandler(enabled = page != null, onBack = back)
    // Each list sub-page starts at its own top with its back action visible.
    val pageListState = remember(page) { LazyListState() }
    val window = LocalConfiguration.current
    val margin = if (page != "backup") 12.dp
        else if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    LazyColumn(
        Modifier.fillMaxSize().testTag("more_menu"),
        state = if (page == null) menuListState else pageListState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = margin, end = margin,
            top = if (page == "backup") 0.dp else 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(Ui2.spacing)
    ) {
        if (page != null) {
            if (page != "backup") item { TextButton(onClick = back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                Text(backLabel)
            } }
            if (page == "backup") {
                item {
                    val scope = rememberCoroutineScope()
                    OfflineBackupCard(viewModel, onExit = back, exitLabel = backLabel,
                        onPageChanged = { scope.launch { pageListState.scrollToItem(0) } })
                }
            }
        } else {
            // The More screen deliberately uses compact destination rows.  It mirrors the
            // reference navigation pattern while keeping every existing destination intact.
            item { MoreMenuGroup("Finanzen") {
                MoreMenuItem("Bank & Kontoauszüge", Icons.Default.AccountBalance, AccentBlue) { viewModel.setScreen(AppScreen.BANK) }
                MoreMenuItem("Einnahmen & Ausgaben", Icons.Default.Payments, CrimsonRed) { viewModel.setScreen(AppScreen.LEDGER) }
                MoreMenuItem("Mieteingänge", Icons.Default.HomeWork, AccentBlue) { viewModel.setScreen(AppScreen.RENT_OVERVIEW) }
            } }
            item { MoreMenuGroup("Steuern & Auswertung") {
                MoreMenuItem("Steuerliche Übersicht", Icons.Default.Assessment, WarmOrange) { viewModel.setScreen(AppScreen.TAX_CALCULATOR) }
                MoreMenuItem("AfA Gebäude", Icons.Default.Assessment, AccentBlue) { open("afa") }
                MoreMenuItem("Sanierungs-Monitor", Icons.Default.Build, EmeraldGreen) { open("monitor") }
                MoreMenuItem("DATEV Export", Icons.Default.Description, EmeraldGreen) { viewModel.openDatevExport() }
            } }
            item { MoreMenuGroup("Verwaltung") {
                MoreMenuItem("Dokumentenakte", Icons.Default.Description, AccentBlue) { viewModel.setScreen(AppScreen.DOCUMENTS) }
                MoreMenuItem("Fahrtenbuch", Icons.Default.DirectionsCar, AccentBlue) { viewModel.setScreen(AppScreen.LOGBOOK) }
            } }
            item { MoreMenuGroup("KI & Automatisierung") {
                MoreMenuItem("Gelernte Regeln", Icons.Default.Settings, Color(0xFF7C3AED)) { open("rules") }
            } }
            item { MoreMenuGroup("Daten & Sicherung") {
                MoreMenuItem("Backup & Cloud", Icons.Default.Cloud, EmeraldGreen) { open("backup") }
            } }
            item { MoreMenuGroup("Hilfe & Info") {
                MoreMenuItem("Hilfe & FAQ", Icons.Default.HelpOutline, AccentBlue) { open("help") }
                MoreMenuItem("Über ImmoPilot", Icons.Default.Info, SlateGray) { open("about") }
            } }
            item { MoreMenuGroup("Einstellungen") {
                MoreMenuItem("App-Einstellungen", Icons.Default.Settings, SlateGray) { open("settings") }
            } }
        }
    }
}

/** Compact navigation used only on the More screen. */
@Composable
private fun MoreMenuGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("more_group_$title"),
        shape = Ui2.shape,
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, BorderColor)
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 4.dp),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = DarkNavy
            )
            content()
        }
    }
}

@Composable
private fun MoreMenuItem(
    title: String,
    icon: ImageVector,
    iconTint: Color,
    onClick: () -> Unit
) {
    androidx.compose.material3.Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).testTag("more_item_$title"),
        shape = Ui2.controlShape,
        color = Color(0xFFF7F9FC)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp).testTag("more_icon_$title"))
            Text(title, modifier = Modifier.weight(1f), fontSize = 13.sp, color = DarkNavy)
            Icon(
                Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = SlateGray,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
