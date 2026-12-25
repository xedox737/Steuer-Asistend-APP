package com.example.ui


import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.HomeWork
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import com.example.data.ManagedDocument
import com.example.data.Loan
import com.example.data.PropertyMetadata
import com.example.data.Receipt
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
