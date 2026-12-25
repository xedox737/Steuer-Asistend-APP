package com.example.ui

import com.example.util.DateFormatUtils

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.*
import com.example.util.PdfExporter
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> ReviewDropdown(label: String, value: T?, choices: List<T>, text: (T) -> String,
    modifier: Modifier = Modifier, enabled: Boolean = true, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { if (enabled) expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(value = value?.let(text).orEmpty(), onValueChange = {}, readOnly = true, enabled = enabled,
            label = { Text(label) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = modifier.menuAnchor().fillMaxWidth())
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { choice -> DropdownMenuItem(text = { Text(text(choice)) }, onClick = { onSelect(choice); expanded = false }) }
        }
    }
}

/** Shared explicit ID-based context for capture and measures. No global selection mutation. */
@Composable
internal fun ReceiptObjectContextPicker(properties: List<PropertyMetadata>, propertyId: String,
    units: List<WohneinheitStatus>, unitId: String, onProperty: (String) -> Unit, onUnit: (String) -> Unit,
    tagPrefix: String = "capture") {
    Ui2Section("Objektzuordnung") {
        ReviewDropdown("Immobilie", properties.firstOrNull { it.propertyId == propertyId }, properties,
            { it.name.ifBlank { it.adresse } }, Modifier.fillMaxWidth().testTag("${tagPrefix}_property")) { onProperty(it.propertyId) }
        val choices = listOf("" to "Gesamtobjekt / Allgemein") + units.map { it.unitId to it.name }
        ReviewDropdown("Einheit (optional)", choices.firstOrNull { it.first == unitId }, choices, { it.second },
            Modifier.fillMaxWidth().testTag("${tagPrefix}_unit"), properties.any { it.propertyId == propertyId }) { onUnit(it.first) }
        if (properties.none { it.propertyId == propertyId }) Text("Bitte vor dem Speichern eine Immobilie wählen.", color = Ui2Tone.Warning.colors.content)
        if (unitId.isNotBlank() && units.none { it.unitId == unitId }) Text("Die Einheit ist nicht mehr verfügbar. Bitte erneut auswählen.", color = Ui2Tone.Warning.colors.content)
    }
}

@Composable
internal fun RenovationErrorDialog(viewModel: ReceiptViewModel) {
    val error by viewModel.renovationError.collectAsStateWithLifecycle()
    error?.let { AlertDialog(onDismissRequest = viewModel::clearRenovationError,
        title = { Text("Sanierungsprüfung") }, text = { Text(it) },
        confirmButton = { TextButton(onClick = viewModel::clearRenovationError) { Text("OK") } }) }
}

private fun dateOrOpen(value: String) = receiptDisplayDate(value).ifBlank { "Offen" }

@Composable
private fun RenovationNote(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun RenovationProgress(summary: RenovationReviewSummary) {
    Ui2Section("Sanierungs- & 15%-Prüfung", Modifier.testTag("renovation_progress")) {
        summary.usagePercent?.let { usage ->
            val color = when (summary.warning) {
                RenovationWarning.NEUTRAL -> Ui2Tone.Success
                RenovationWarning.HINWEIS -> Ui2Tone.Warning
                RenovationWarning.WARNUNG, RenovationWarning.GRENZE_ERREICHT -> Ui2Tone.Danger
            }.colors.content
            LinearProgressIndicator(progress = { (usage / 100).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = color)
            Text("${String.format(java.util.Locale.GERMANY, "%.1f", usage)} % der Grenze", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = color)
            if (summary.warning == RenovationWarning.GRENZE_ERREICHT) Text(RenovationReviewCalculator.RETROSPECTIVE_WARNING, style = MaterialTheme.typography.bodyMedium, color = color)
            else if (summary.warning == RenovationWarning.WARNUNG) Text("Grenze fast erreicht – steuerlich prüfen.", style = MaterialTheme.typography.bodyMedium, color = color)
            else if (summary.warning == RenovationWarning.HINWEIS) Text("Grenze nähert sich – Zuordnungen prüfen.", style = MaterialTheme.typography.bodyMedium, color = color)
        } ?: Text("Gebäude-Anschaffungskosten fehlen. Bitte die vorhandenen AfA-/Kaufdaten ergänzen.", style = MaterialTheme.typography.bodyMedium, color = Ui2Tone.Warning.colors.content)
        Box(Modifier.testTag("renovation_considered")) { Ui2FactRow("Bisher berücksichtigt (netto)", NumberFormatter.format(summary.consideredNet)) }
        Ui2FactRow("15%-Grenze", NumberFormatter.format(summary.basis.limit15Percent))
        Ui2FactRow("Rest bis Grenze", NumberFormatter.format(summary.remaining))
        Ui2FactRow("Gebäude-Anschaffungskosten", NumberFormatter.format(summary.basis.buildingAcquisitionCosts))
        RenovationNote("Quelle: bestehende AfA-Basis einschließlich anteiliger Erwerbsnebenkosten")
        if (summary.basis.allocationNeedsReview) Text("Kaufpreisaufteilung prüfen.", style = MaterialTheme.typography.bodyMedium, color = Ui2Tone.Warning.colors.content)
        Text(RenovationReviewCalculator.NO_TAX_DECISION, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        RenovationNote(RenovationReviewCalculator.PERIOD_NOTE)
    }
}

/** „Sanierung & Prüfung“ nach Vorlage. Objektseite und „Mehr“ nutzen dieselbe Seite. */
@Composable
internal fun RenovationReviewScreen(viewModel: ReceiptViewModel, property: PropertyMetadata, onProperty: (String) -> Unit, onBack: () -> Unit) {
    val summaries by viewModel.renovationSummaries.collectAsStateWithLifecycle()
    val documents by viewModel.managedDocuments.collectAsStateWithLifecycle()
    val summary = summaries[property.propertyId]
    var selectedMeasureId by rememberSaveable(property.propertyId) { mutableStateOf<String?>(null) }
    var casesOpen by rememberSaveable(property.propertyId) { mutableStateOf(false) }
    var editorOpen by remember { mutableStateOf(false) }
    var editingMeasure by remember { mutableStateOf<RenovationMeasure?>(null) }
    var receiptPicker by remember { mutableStateOf(false) }
    var evidencePicker by remember { mutableStateOf(false) }
    var confirmReviewed by remember { mutableStateOf(false) }
    var documentDetail by remember { mutableStateOf<ManagedDocument?>(null) }
    var assignmentReceipt by remember { mutableStateOf<Receipt?>(null) }
    var report by remember { mutableStateOf<File?>(null) }
    val selected = summary?.measures?.firstOrNull { it.id == selectedMeasureId }
    val back = {
        when {
            selected != null -> selectedMeasureId = null
            casesOpen -> casesOpen = false
            else -> onBack()
        }
    }
    BackHandler(onBack = back)
    RenovationErrorDialog(viewModel)
    if (editorOpen) RenovationMeasureDialog(viewModel, property, editingMeasure, onDismiss = { editorOpen = false }) { editorOpen = false }
    if (receiptPicker && selected != null) RenovationReceiptPicker(viewModel, selected, onDismiss = { receiptPicker = false }) {
        assignmentReceipt = it; receiptPicker = false
    }
    assignmentReceipt?.let { receipt -> RenovationAssignmentDialog(viewModel, receipt, selected?.id, onDismiss = { assignmentReceipt = null }) }
    if (evidencePicker && selected != null) RenovationEvidenceDialog(viewModel, selected, documents, onDismiss = { evidencePicker = false })
    documentDetail?.let { DocumentDetailDialog(it, viewModel) { documentDetail = null } }
    if (confirmReviewed && selected != null) AlertDialog(onDismissRequest = { confirmReviewed = false },
        title = { Text("Steuerberater-Prüfung bestätigen") },
        text = { Text("Nur bestätigen, wenn der Steuerberater die Einordnung dieser Maßnahme geprüft hat. Belegfreigaben und Buchungen bleiben separat.") },
        confirmButton = { TextButton(onClick = {
            viewModel.saveRenovationMeasure(selected.copy(taxStatus = RenovationTaxStatus.STEUERBERATER_BESTAETIGT, status = RenovationStatus.BESTAETIGT)) { confirmReviewed = false }
        }) { Text("Bestätigung speichern") } }, dismissButton = { TextButton(onClick = { confirmReviewed = false }) { Text("Abbrechen") } })
    report?.let { RenovationReportDialog(it) { report = null } }
    val export = { viewModel.exportRenovationReport(property.propertyId) { report = it } }
    when {
        summary == null -> Ui2Page(RENOVATION_TITLE, RENOVATION_SUBTITLE, back, "renovation_loading") { Text("Prüfung wird geladen …", style = MaterialTheme.typography.bodyMedium) }
        selected != null -> RenovationMeasurePage(viewModel, summary, selected, documents, back,
            onEdit = { editingMeasure = selected; editorOpen = true }, onReceipts = { receiptPicker = true }, onEvidence = { evidencePicker = true },
            onDocument = { documentDetail = it }, onExport = export, onReviewed = { confirmReviewed = true })
        casesOpen -> RenovationCasesPage(summary, back) { assignmentReceipt = it }
        else -> RenovationOverviewPage(viewModel, summary, onProperty, back, { casesOpen = true }, { selectedMeasureId = it },
            { editingMeasure = null; editorOpen = true }, export)
    }
}

private const val RENOVATION_TITLE = "Sanierung & Prüfung"
private const val RENOVATION_SUBTITLE = "Maßnahmen, Kosten und offene Prüffälle"

@Composable
private fun RenovationOverviewPage(
    viewModel: ReceiptViewModel, summary: RenovationReviewSummary, onProperty: (String) -> Unit, onBack: () -> Unit,
    onCases: () -> Unit, onMeasure: (String) -> Unit, onAdd: () -> Unit, onExport: () -> Unit
) = Ui2Page(RENOVATION_TITLE, RENOVATION_SUBTITLE, onBack, "renovation_overview") { twoColumns ->
    val open = summary.openCases.size + summary.errors.size
    val left: @Composable ColumnScope.() -> Unit = {
        PropertyPickerCard(viewModel, summary.property, viewModel.getWohneinheitenForProperty(summary.property), "renovation_property", onProperty)
        Ui2Card {
            Ui2ListRow("Prüfzeitraum", Modifier.testTag("renovation_period"),
                "${dateOrOpen(summary.basis.monitorStartDate)} – ${dateOrOpen(summary.basis.monitorEndDate)}", Icons.Outlined.CalendarMonth, Ui2Tone.Success)
            RenovationNote("Quelle: ${summary.startSource}")
        }
        if (open > 0) Ui2Notice(if (open == 1) "1 Prüffall offen" else "$open Prüffälle offen", Ui2Tone.Warning, Icons.Outlined.ErrorOutline, "renovation_open_cases", onCases)
        else Ui2Notice("Keine offenen Prüffälle", Ui2Tone.Success, Icons.Outlined.CheckCircle, "renovation_no_cases")
        Ui2Section("Maßnahmen") {
            if (summary.measures.isEmpty()) Text("Noch keine Maßnahmen. Reparaturbelege werden erst nach bewusster Zuordnung aufgenommen.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            summary.measures.forEachIndexed { index, measure ->
                if (index > 0) Ui2RowDivider()
                val net = summary.lines.filter { it.relation.renovationMeasureId == measure.id && it.included }.sumOf { it.netCost ?: 0.0 }
                Ui2ListRow(measure.name, Modifier.testTag("renovation_measure_${measure.id}"),
                    "${measure.status.label} · ${measure.taxStatus.label}\n${NumberFormatter.format(net)} berücksichtigt", Icons.Outlined.Build, Ui2Tone.Success,
                    onClick = { onMeasure(measure.id) })
            }
        }
    }
    val right: @Composable ColumnScope.() -> Unit = {
        RenovationProgress(summary)
        Ui2PrimaryButton("Maßnahme anlegen", onAdd, Modifier.fillMaxWidth().testTag("renovation_add_measure"), icon = Icons.Outlined.Add)
        Ui2SecondaryButton("Steuerberater-Bericht exportieren", onExport, Modifier.fillMaxWidth())
    }
    if (twoColumns) Ui2Columns(left, right) else { left(); right() }
}

@Composable
private fun RenovationCasesPage(summary: RenovationReviewSummary, onBack: () -> Unit, onAssign: (Receipt?) -> Unit) =
    Ui2Page("Prüffälle", "${summary.property.name} · ${summary.openCases.size + summary.errors.size} offen", onBack, "renovation_cases") {
        if (summary.openCases.isEmpty() && summary.errors.isEmpty()) Ui2Notice("Keine offenen Prüffälle", Ui2Tone.Success, Icons.Outlined.CheckCircle, "renovation_no_cases")
        summary.errors.forEach { Ui2Notice(it, Ui2Tone.Danger, Icons.Outlined.ErrorOutline, "renovation_error") }
        if (summary.openCases.isNotEmpty()) RenovationReceiptLines(summary.openCases) { onAssign(it.receipt) }
    }

@Composable
private fun RenovationMeasurePage(
    viewModel: ReceiptViewModel, summary: RenovationReviewSummary, measure: RenovationMeasure, documents: List<ManagedDocument>, onBack: () -> Unit,
    onEdit: () -> Unit, onReceipts: () -> Unit, onEvidence: () -> Unit, onDocument: (ManagedDocument?) -> Unit, onExport: () -> Unit, onReviewed: () -> Unit
) = Ui2Page(measure.name, summary.property.name, onBack, "renovation_measure_detail") { twoColumns ->
    val lines = summary.lines.filter { it.relation.renovationMeasureId == measure.id }
    val units = viewModel.getWohneinheitenForProperty(summary.property)
    val left: @Composable ColumnScope.() -> Unit = {
        Ui2Section("Maßnahme") {
            Ui2FactRow("Einheit", units.firstOrNull { it.unitId == measure.unitId }?.name ?: if (measure.unitId.isBlank()) "Gesamtobjekt / Allgemein" else "Einheit nicht verfügbar")
            Ui2FactRow("Zeitraum", "${dateOrOpen(measure.startDate)} – ${dateOrOpen(measure.endDate)}")
            Ui2FactRow("Status", measure.status.label)
            Ui2FactRow("Summe brutto", NumberFormatter.format(lines.sumOf { it.grossCost }))
            if (measure.description.isNotBlank()) Text(measure.description, style = MaterialTheme.typography.bodyMedium)
            Ui2SecondaryButton("Maßnahme bearbeiten", onEdit, Modifier.fillMaxWidth())
        }
        Ui2Section("Steuerliche Einordnung") {
            Ui2FactRow("Prüfzeitraum", "${dateOrOpen(summary.basis.monitorStartDate)} – ${dateOrOpen(summary.basis.monitorEndDate)}")
            Ui2FactRow("Prüfstatus", measure.taxStatus.label)
            Ui2FactRow("Bruttokosten", NumberFormatter.format(lines.filter { it.grossCost >= 0 }.sumOf { it.grossCost }))
            Ui2FactRow("Erstattungen / Gutschriften", NumberFormatter.format(kotlin.math.abs(lines.filter { it.grossCost < 0 }.sumOf { it.grossCost })))
            Ui2FactRow("Berücksichtigte Nettokosten", NumberFormatter.format(lines.filter { it.included }.sumOf { it.netCost ?: 0.0 }))
            Ui2FactRow("Steuerberater-Notiz", measure.advisorNote.ifBlank { "Keine Notiz" })
            RenovationNote(RenovationReviewCalculator.NO_TAX_DECISION)
            if (measure.endDate.isNotBlank() && summary.basis.monitorEndDate.isNotBlank() && measure.startDate <= summary.basis.monitorEndDate && measure.endDate > summary.basis.monitorEndDate)
                Text("Maßnahme über Prüfzeitraum: zeitanteilige Kosten bitte steuerlich prüfen.", style = MaterialTheme.typography.bodyMedium, color = Ui2Tone.Warning.colors.content)
        }
    }
    val right: @Composable ColumnScope.() -> Unit = {
        if (lines.isEmpty()) Ui2Section("Belege") {
            Text("Noch keine Belege zugeordnet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else RenovationReceiptLines(lines) { line -> line.receipt?.let { viewModel.openReceiptDetail(it.id, viewModel.currentScreen.value) } }
        if (measure.evidence.isNotEmpty()) Ui2Section("Nachweise") {
            measure.evidence.forEachIndexed { index, evidence ->
                if (index > 0) Ui2RowDivider()
                val doc = documents.firstOrNull { it.documentId == evidence.documentId && it.propertyId == summary.property.propertyId }
                Ui2ListRow(doc?.originalFilename ?: "Dokument nicht verfügbar", subtitle = evidence.role.label, icon = Icons.Outlined.Description,
                    enabled = doc != null, onClick = { onDocument(doc) })
            }
        }
        Ui2PrimaryButton("Belege zuordnen", onReceipts, Modifier.fillMaxWidth())
        Ui2SecondaryButton("Nachweise referenzieren", onEvidence, Modifier.fillMaxWidth())
        Ui2SecondaryButton("Steuerberater-Bericht exportieren", onExport, Modifier.fillMaxWidth())
        Ui2SecondaryButton("Als geprüft markieren", onReviewed, Modifier.fillMaxWidth())
    }
    if (twoColumns) Ui2Columns(left, right) else { left(); right() }
}

@Composable
private fun RenovationReceiptLines(lines: List<RenovationReviewLine>, onClick: (RenovationReviewLine) -> Unit) = Ui2Section("Belege") {
    lines.forEachIndexed { index, line ->
        if (index > 0) Ui2RowDivider()
        RenovationReceiptLine(line) { onClick(line) }
    }
}

@Composable
private fun RenovationReceiptLine(line: RenovationReviewLine, onClick: () -> Unit) =
    Ui2ListRow(line.receipt?.aussteller ?: "Beleg nicht verfügbar", Modifier.testTag("renovation_line_${line.relation.receiptInternalId}"),
        "${line.receipt?.getEffectiveDisplayId() ?: line.relation.receiptInternalId}\n${line.periodLabel} · ${line.relation.taxStatus.label}\n${line.issue ?: if (line.included) "Netto berücksichtigt: ${NumberFormatter.format(line.netCost)}" else "Nicht in Prüfsumme"}",
        Icons.Outlined.ReceiptLong, if (line.issue != null) Ui2Tone.Warning else Ui2Tone.Info, onClick = onClick)

@Composable
internal fun RenovationReceiptCard(viewModel: ReceiptViewModel, receipt: Receipt) {
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val review by viewModel.renovationReview.collectAsStateWithLifecycle()
    val summaries by viewModel.renovationSummaries.collectAsStateWithLifecycle()
    val property = properties.firstOrNull { it.propertyId == receipt.propertyId }
    val relation = review.relations.firstOrNull { it.receiptInternalId == receipt.internalId }
    if (property == null && relation == null) return
    var assign by remember { mutableStateOf(false) }
    val line = summaries[receipt.propertyId]?.lines?.firstOrNull { it.relation.receiptInternalId == receipt.internalId }
    RenovationErrorDialog(viewModel)
    if (assign) RenovationAssignmentDialog(viewModel, receipt, onDismiss = { assign = false })
    Ui2Section("Sanierungs- & 15%-Prüfung", Modifier.testTag("receipt_renovation_card")) {
        Text(line?.periodLabel ?: summaries[receipt.propertyId]?.basis?.let { RenovationReviewCalculator.periodLabel(receipt, it) } ?: "Prüfzeitraum offen")
        Text("Maßnahme: ${review.measures.firstOrNull { it.id == relation?.renovationMeasureId }?.name ?: "Keine"}")
        Text("Prüfstatus: ${relation?.taxStatus?.label ?: "Nicht geprüft"}")
        Text(if (line?.included == true) "Für 15%-Prüfung berücksichtigt: ${NumberFormatter.format(line.netCost)} netto" else "Nicht in Prüfsumme")
        summaries[receipt.propertyId]?.usagePercent?.let { Text("Objekt: ${String.format(java.util.Locale.GERMANY, "%.1f", it)} % der Grenze") }
        line?.issue?.let { Text(it, color = Ui2Tone.Warning.colors.content) }
        if (relation != null && relation.propertyId != receipt.propertyId) Text("Die Sanierungszuordnung gehört zum bisherigen Objekt. Bitte erneut zuordnen.", color = Ui2Tone.Warning.colors.content)
        if (relation?.advisorMarked == true) Text("Steuerberater-Vormerkung gespeichert", Modifier.testTag("renovation_advisor_marked"))
        Text(RenovationReviewCalculator.NO_TAX_DECISION, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { assign = true }, enabled = property != null && receipt.internalId.isNotBlank(), modifier = Modifier.fillMaxWidth().testTag("renovation_assign")) { Text("Maßnahme zuordnen") }
        TextButton(onClick = { viewModel.saveRenovationRelation((relation ?: RenovationReceiptRelation(receipt.internalId, receipt.propertyId)).copy(advisorMarked = true)) },
            enabled = property != null && receipt.internalId.isNotBlank(), modifier = Modifier.fillMaxWidth().testTag("renovation_mark_advisor")) { Text("Steuerberater vormerken") }
    }
}

@Composable
private fun RenovationAssignmentDialog(viewModel: ReceiptViewModel, receipt: Receipt, suggestedMeasureId: String? = null, onDismiss: () -> Unit) {
    val review by viewModel.renovationReview.collectAsStateWithLifecycle()
    val original = review.relations.firstOrNull { it.receiptInternalId == receipt.internalId }
    var measureId by remember { mutableStateOf(suggestedMeasureId ?: original?.renovationMeasureId.orEmpty()) }
    var taxStatus by remember { mutableStateOf(original?.taxStatus ?: RenovationTaxStatus.NICHT_GEPRUEFT) }
    var net by remember { mutableStateOf(original?.confirmedNetAmount?.let { GermanNumberInput.formatForInput(it) }.orEmpty()) }
    var advisor by remember { mutableStateOf(original?.advisorMarked == true) }
    var error by remember { mutableStateOf<String?>(null) }
    val measures = review.measures.filter { it.propertyId == receipt.propertyId && (it.unitId.isBlank() || it.unitId == receipt.unitId) }
    val choices = listOf("" to "Keine Maßnahme") + measures.map { it.id to it.name }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Sanierungsprüfung zuordnen") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            Text(receipt.aussteller); Text("Ein Beleg wird nur einmal berücksichtigt. Wechsel ersetzt die bisherige Zuordnung.")
            ReviewDropdown("Maßnahme", choices.firstOrNull { it.first == measureId }, choices, { it.second }, Modifier.testTag("renovation_assignment_measure")) { measureId = it.first }
            ReviewDropdown("Steuerlicher Prüfstatus", taxStatus, RenovationTaxStatus.entries, { it.label }, Modifier.testTag("renovation_assignment_status")) { taxStatus = it }
            OutlinedTextField(net, { net = it }, label = { Text("Bestätigter Nettobetrag € (optional)") }, supportingText = {
                Text("Ohne Eingabe werden belastbare Positions-/MwSt.-Daten verwendet. Gutschriften zieht die App ab.") }, modifier = Modifier.fillMaxWidth().testTag("renovation_assignment_net"))
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(advisor, { advisor = it }); Text("Steuerberater vormerken", Modifier.weight(1f)) }
            if (measures.isEmpty()) Text("Eine Maßnahme kann in der Objektansicht unter Sanierung & Prüfung angelegt werden.")
            Text(RenovationReviewCalculator.NO_TAX_DECISION)
            error?.let { Text(it, color = Ui2Tone.Danger.colors.content) }
        }
    }, confirmButton = { TextButton(onClick = {
        val parsed = if (net.isBlank()) null else GermanNumberInput.parseNonNegative(net)
        if (net.isNotBlank() && parsed == null) { error = "Bitte einen gültigen positiven Nettobetrag eingeben."; return@TextButton }
        if (parsed != null && parsed > kotlin.math.abs(receipt.bruttobetrag) + 0.01) { error = "Der Nettobetrag darf den Bruttobetrag nicht übersteigen."; return@TextButton }
        viewModel.saveRenovationRelation(RenovationReceiptRelation(receipt.internalId, receipt.propertyId, measureId, taxStatus, advisor, parsed), onDismiss)
    }, modifier = Modifier.testTag("renovation_assignment_save")) { Text("Zuordnung speichern") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } })
}

@Composable
private fun RenovationMeasureDialog(viewModel: ReceiptViewModel, property: PropertyMetadata, initial: RenovationMeasure?, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val dateFields = rememberDateFieldValidation()
    val seed = remember { initial ?: RenovationMeasure(propertyId = property.propertyId, name = "") }
    val units = remember(property) { viewModel.getWohneinheitenForProperty(property) }
    var name by remember { mutableStateOf(seed.name) }; var description by remember { mutableStateOf(seed.description) }
    var unitId by remember { mutableStateOf(seed.unitId) }; var start by remember { mutableStateOf(seed.startDate) }
    var end by remember { mutableStateOf(seed.endDate) }; var status by remember { mutableStateOf(seed.status) }
    var taxStatus by remember { mutableStateOf(seed.taxStatus) }; var note by remember { mutableStateOf(seed.advisorNote) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (initial == null) "Maßnahme anlegen" else "Maßnahme bearbeiten") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            Text(property.name, fontWeight = FontWeight.Bold)
            OutlinedTextField(name, { name = it }, label = { Text("Name der Maßnahme") }, modifier = Modifier.fillMaxWidth().testTag("renovation_measure_name"))
            val choices = listOf("" to "Gesamtobjekt / Allgemein") + units.map { it.unitId to it.name }
            ReviewDropdown("Einheit (optional)", choices.firstOrNull { it.first == unitId }, choices, { it.second }) { unitId = it.first }
            OutlinedTextField(description, { description = it }, label = { Text("Beschreibung (optional)") }, modifier = Modifier.fillMaxWidth())
            AppDateField(value = start, onValueChange = { start = it }, label = "Startdatum (optional)", testTag = "renovation_start", modifier = Modifier.fillMaxWidth(), required = false, onValidityChange = { dateFields.update("start", it) })
            AppDateField(value = end, onValueChange = { end = it }, label = "Enddatum (optional)", testTag = "renovation_end", modifier = Modifier.fillMaxWidth(), required = false, onValidityChange = { dateFields.update("end", it) })
            ReviewDropdown("Maßnahmenstatus", status, RenovationStatus.entries, { it.label }) { status = it }
            ReviewDropdown("Steuerlicher Prüfstatus", taxStatus, RenovationTaxStatus.entries, { it.label }) { taxStatus = it }
            Text("Belege werden einzeln bewusst vorgemerkt. Dieser Status erteilt keine DATEV-Freigabe.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(note, { note = it }, label = { Text("Steuerberater-Notiz (optional)") }, modifier = Modifier.fillMaxWidth().testTag("renovation_measure_note"))
            error?.let { Text(it, color = Ui2Tone.Danger.colors.content) }
        }
    }, confirmButton = { TextButton(onClick = {
        if (!dateFields.isValid) { error = DateFormatUtils.INPUT_ERROR; return@TextButton }
        val measure = seed.copy(name = name, description = description, unitId = unitId, startDate = start.trim(), endDate = end.trim(), status = status, taxStatus = taxStatus, advisorNote = note)
        runCatching { RenovationReviewStore.validateMeasure(measure) }.onSuccess { viewModel.saveRenovationMeasure(measure, onSaved) }.onFailure { error = it.message }
    }, modifier = Modifier.testTag("renovation_measure_save")) { Text("Speichern") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } })
}

@Composable
private fun RenovationReceiptPicker(viewModel: ReceiptViewModel, measure: RenovationMeasure, onDismiss: () -> Unit, onSelect: (Receipt) -> Unit) {
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Beleg wählen") }, text = {
        Column {
            OutlinedTextField(query, { query = it }, label = { Text("Beleg suchen") }, modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(receipts.filter { it.propertyId == measure.propertyId && it.internalId.isNotBlank() &&
                    (measure.unitId.isBlank() || it.unitId == measure.unitId) && (query.isBlank() || "${it.aussteller} ${it.beschreibung} ${it.getEffectiveDisplayId()}".contains(query, true)) }, key = { it.id }) { receipt ->
                    TextButton(onClick = { onSelect(receipt) }, modifier = Modifier.fillMaxWidth().testTag("renovation_pick_receipt_${receipt.id}")) { Text("${receipt.aussteller}\n${receipt.getEffectiveDisplayId()} · ${receiptDisplayDate(receipt.datum)}") }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } })
}

@Composable
private fun RenovationEvidenceDialog(viewModel: ReceiptViewModel, measure: RenovationMeasure, documents: List<ManagedDocument>, onDismiss: () -> Unit) {
    var role by remember { mutableStateOf(RenovationEvidenceRole.RECHNUNG) }
    var evidence by remember { mutableStateOf(measure.evidence) }
    var query by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Vorhandene Nachweise") }, text = {
        Column {
            Text("Originale bleiben in der bestehenden Dokumentenakte. Nur die Referenz wird gespeichert.")
            evidence.filter { ref -> documents.none { it.documentId == ref.documentId && it.propertyId == measure.propertyId } }.forEach { missing ->
                TextButton(onClick = { evidence = evidence.filterNot { it.documentId == missing.documentId } }) {
                    Text("Fehlende Referenz entfernen: ${missing.role.label}")
                }
            }
            ReviewDropdown("Rolle für neue Auswahl", role, RenovationEvidenceRole.entries, { it.label }) { role = it }
            OutlinedTextField(query, { query = it }, label = { Text("Dokument suchen") }, modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(documents.filter { it.propertyId == measure.propertyId && (query.isBlank() || it.originalFilename.contains(query, true)) }, key = { it.documentId }) { doc ->
                    val current = evidence.firstOrNull { it.documentId == doc.documentId }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(current != null, { checked -> evidence = evidence.filterNot { it.documentId == doc.documentId } + if (checked) listOf(RenovationEvidence(doc.documentId, role)) else emptyList() })
                        Text("${doc.originalFilename}\n${current?.role?.label.orEmpty()}", Modifier.weight(1f))
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { viewModel.saveRenovationMeasure(measure.copy(evidence = evidence), onDismiss) }) { Text("Referenzen speichern") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } })
}

@Composable
private fun RenovationReportDialog(file: File, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Steuerberater-Bericht erstellt") },
        text = { Text("Separate PDF-Prüfübersicht mit Maßnahmen, Belegen, Gutschriften und Notizen. Keine Buchungsdatei und keine Steuerentscheidung.") },
        confirmButton = { TextButton(onClick = { PdfExporter.sharePdf(context, file) }) { Text("Bericht teilen") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Schließen") } })
}

/** Einstieg über „Mehr“: beginnt mit der zuletzt gewählten Immobilie; andere lassen sich oben auswählen. */
@Composable
internal fun RenovationPortfolioScreen(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val active = properties.filter { it.status != "Archiviert" }
    // Eigene Auswahl, damit ein Beleg aus einem anderen Objekt die Prüfung nicht umschaltet.
    var propertyId by rememberSaveable { mutableStateOf(viewModel.selectedPropertyId.value) }
    val property = active.firstOrNull { it.propertyId == propertyId } ?: active.firstOrNull()
    if (property != null) { RenovationReviewScreen(viewModel, property, { propertyId = it }, onBack); return }
    BackHandler(onBack = onBack)
    Ui2Page(RENOVATION_TITLE, RENOVATION_SUBTITLE, onBack, "renovation_overview") {
        Text("Bitte zuerst eine Immobilie anlegen.", style = MaterialTheme.typography.bodyMedium)
    }
}
