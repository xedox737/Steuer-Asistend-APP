@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import com.example.app.objekt.Angabenart
import com.example.app.objekt.Angabengruppe
import com.example.app.objekt.Objektangabe
import com.example.data.PropertyMetadata
import com.example.util.DateFormatUtils
import java.time.YearMonth

private fun count(number: Int, one: String, many: String) = if (number == 1) "1 $one" else "$number $many"

/** Objektseite nach Vorlage: Bild, Belegung und die Bereiche des Objekts mit ihrem aktuellen Stand. */
@Composable
internal fun PropertyObjectScreen(
    viewModel: ReceiptViewModel,
    property: PropertyMetadata,
    units: List<WohneinheitStatus>,
    rent: PropertyManagerSummary,
    documentCount: Int,
    loanCount: Int,
    onBack: () -> Unit,
    onArchive: () -> Unit,
    onSection: (PropertySection) -> Unit
) = Ui2Page(property.name, "Übersicht und Verwaltung", onBack, "property_object") { twoColumns ->
    val context = LocalContext.current
    val renovations by viewModel.renovationSummaries.collectAsStateWithLifecycle()
    val openCases = renovations[property.propertyId]?.let { it.openCases.size + it.errors.size }
    val tasks = remember(property.propertyId) { PropertyTaskStore.read(context, property.propertyId).entries }
    val open = tasks.count { !it.done }
    val overdue = tasks.count { it.overdue }
    val left: @Composable ColumnScope.() -> Unit = {
        Box {
            PropertyCoverImage(property, Modifier.fillMaxWidth().height(190.dp))
            PropertyImagePicker(property, viewModel, Modifier.align(Alignment.BottomEnd).padding(8.dp))
        }
        PropertyOccupancyCard(units)
    }
    val right: @Composable ColumnScope.() -> Unit = {
        Ui2Card {
            Ui2ListRow("Einheiten", Modifier.testTag("property_units"), "${count(units.size, "Einheit", "Einheiten")} · Belegung und Details",
                Icons.Outlined.Home, Ui2Tone.Success, onClick = { onSection(PropertySection.UNITS) })
            Ui2RowDivider()
            Ui2ListRow("Mieteingänge", Modifier.testTag("property_rent"), "${monthLabel(YearMonth.now())} · ${NumberFormatter.format(rent.actualRent)} erhalten",
                Icons.Outlined.Euro, Ui2Tone.Success, onClick = { onSection(PropertySection.RENT) })
            Ui2RowDivider()
            Ui2ListRow("Einnahmen / Ausgaben", Modifier.testTag("property_ledger"), "Buchungen zu diesem Objekt",
                Icons.Outlined.SwapVert, onClick = { onSection(PropertySection.RECEIPTS) })
            Ui2RowDivider()
            Ui2ListRow("Finanzierung", Modifier.testTag("property_finance"),
                if (loanCount == 0) "Darlehen und Konditionen" else "$loanCount Darlehen · Konditionen",
                Icons.Outlined.Layers, onClick = { onSection(PropertySection.FINANCE) })
            Ui2RowDivider()
            Ui2ListRow("Unterlagen", Modifier.testTag("property_documents"),
                if (documentCount == 0) "Verträge, Rechnungen, Nachweise" else "${count(documentCount, "Dokument", "Dokumente")} · Verträge, Nachweise",
                Icons.Outlined.Description, Ui2Tone.Success, onClick = { onSection(PropertySection.DOCUMENTS) })
            Ui2RowDivider()
            Ui2ListRow("Stammdaten", Modifier.testTag("property_master_data"), "Adresse, Eckdaten, Notizen",
                Icons.Outlined.Info, onClick = { onSection(PropertySection.DATA) })
        }
        Ui2Card {
            Ui2ListRow("Aufgaben & Fristen", Modifier.testTag("property_tasks"),
                if (open == 0) "Keine offenen Aufgaben" else "$open offen" + if (overdue > 0) ", $overdue überfällig" else "",
                Icons.Outlined.CalendarMonth, if (overdue > 0) Ui2Tone.Warning else Ui2Tone.Info, onClick = { onSection(PropertySection.TASKS) })
            Ui2RowDivider()
            Ui2ListRow("Sanierung & Prüfung", Modifier.testTag("property_renovation"), when (openCases) {
                null -> "Maßnahmen und 15-%-Prüfung"
                0 -> "Keine offenen Prüffälle"
                else -> count(openCases, "Prüffall offen", "Prüffälle offen")
            }, Icons.Outlined.Build, if ((openCases ?: 0) > 0) Ui2Tone.Warning else Ui2Tone.Success, onClick = { onSection(PropertySection.RENOVATIONS) })
        }
        TextButton(onArchive, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("property_archive")) {
            Text("Immobilie archivieren", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
        }
    }
    if (twoColumns) Ui2Columns(left, right) else { left(); right() }
}

/** Je Einheit ein Feld: Haken für vermietet, Strich für nicht vermietet. */
@Composable
private fun PropertyOccupancyCard(units: List<WohneinheitStatus>) = Ui2Section("Belegung der Einheiten", Modifier.testTag("property_occupancy")) {
    if (units.isEmpty()) {
        Text("Noch keine Einheiten angelegt.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return@Ui2Section
    }
    val let = units.count { unitIsLet(it.status) }
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
        units.forEach { unit ->
            val rented = unitIsLet(unit.status)
            val tone = if (rented) Ui2Tone.Success.colors else Ui2Tone.Neutral.colors
            Surface(Modifier.size(26.dp).semantics { contentDescription = "${unit.name}: ${unit.status}" },
                shape = RoundedCornerShape(8.dp), color = if (rented) tone.content else tone.container,
                contentColor = if (rented) tone.container else tone.content) {
                Icon(if (rented) Icons.Outlined.Check else Icons.Outlined.Remove, null, Modifier.padding(5.dp))
            }
        }
        val rest = units.size - let
        val free = units.count { it.status == "Leerstand" }
        Text("• $let vermietet" + when {
            rest == 0 -> ""
            free == rest -> " · $free frei"
            else -> " · $rest nicht vermietet"
        }, Modifier.align(Alignment.CenterVertically).padding(start = 6.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Objektkarte über einer Seite; bei mehreren aktiven Immobilien öffnet ein Tipp die Auswahl. */
@Composable
internal fun PropertyPickerCard(
    viewModel: ReceiptViewModel, property: PropertyMetadata, units: List<WohneinheitStatus>, tag: String, onSelect: (String) -> Unit
) {
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val choices = properties.filter { it.status != IMMOBILIE_ARCHIVIERT || it.propertyId == property.propertyId }
    var open by remember { mutableStateOf(false) }
    val let = units.count { unitIsLet(it.status) }
    Box {
        Ui2Card {
            Ui2ListRow(property.name.ifBlank { "Keine Immobilie" }, Modifier.testTag(tag),
                if (units.isEmpty()) "Noch keine Einheiten" else "${count(units.size, "Einheit", "Einheiten")} · $let vermietet, ${units.size - let} leer",
                Icons.Outlined.Apartment, onClick = { open = true }.takeIf { choices.size > 1 },
                trailing = if (choices.size < 2) null else ({ Icon(Icons.Default.ExpandMore, "Immobilie wählen") }))
        }
        DropdownMenu(open, { open = false }) {
            choices.forEach { choice ->
                DropdownMenuItem({ Text(choice.name.ifBlank { choice.propertyId }) }, { open = false; onSelect(choice.propertyId) })
            }
        }
    }
}

/** „Stammdaten“ nach Vorlage. Gezeigt wird nur, was die App tatsächlich speichert. */
@Composable
internal fun PropertyDataScreen(viewModel: ReceiptViewModel, property: PropertyMetadata, unitCount: Int, onBack: () -> Unit) {
    var group by rememberSaveable(property.propertyId) { mutableStateOf<Angabengruppe?>(null) }
    group?.let { editing ->
        PropertyDetailsEditPage(property, editing, onDismiss = { group = null }) { updated ->
            if (updated != property) viewModel.updatePropertyMetadata(updated)
            group = null
        }
        return
    }
    Ui2Page("Stammdaten", property.name, onBack, "property_data") { twoColumns ->
        var edit by remember { mutableStateOf(false) }
        if (edit) PropertyMetadataFormDialog(viewModel = viewModel, property = property, onDismiss = { edit = false })
        val onEdit = { edit = true }
        val details: @Composable (Angabengruppe) -> Unit = { item ->
            PropertyFacts(item.titel, "property_edit_${item.name}", { group = item }, Objektangabe.entries.filter { it.gruppe == item }.map { field ->
                field.titel to when (field.art) {
                    Angabenart.DATUM -> field.lesen(property).date()
                    Angabenart.BETRAG -> property.grundsteuerProJahr.money()
                    else -> field.lesen(property)
                }
            })
        }
        val left: @Composable ColumnScope.() -> Unit = {
            PropertyCoverImage(property, Modifier.fillMaxWidth().height(170.dp))
            Ui2Grid(listOf(
                "Wohnfläche" to property.wohnflaeche.squareMetres(),
                "Einheiten gesamt" to unitCount.toString(),
                "Baujahr" to (property.baujahr.takeIf { it > 0 }?.toString() ?: "–"),
                "Grundstück" to property.grundstuecksgroesse.squareMetres()
            )) { (label, value), modifier -> PropertyFigure(label, value, modifier) }
            PropertyFacts("Adresse und Gebäude", "property_edit_address", onEdit, listOf(
                "Name" to property.name, "Adresse" to property.adresse, "Objektart" to property.objektart, "Status" to property.status,
                "Startadresse Fahrtenbuch" to property.wohnort))
            details(Angabengruppe.GEBAEUDE)
        }
        val right: @Composable ColumnScope.() -> Unit = {
            PropertyFacts("Kauf und Steuer", "property_edit_purchase", onEdit, listOf(
                "Notarielles Kaufdatum" to property.notariellesKaufdatum.date(),
                "Übergang Nutzen/Lasten" to property.uebergangNutzenLasten.date(),
                "Kaufpreis" to property.gesamtKaufpreis.money(),
                "Anteil Gebäude" to property.gebaeudewert.money(),
                "Anteil Grund und Boden" to property.grundUndBodenWert.money(),
                "Aufteilung" to when (property.kaufpreisAufteilungQuelle.uppercase()) {
                    "MANUELL" -> "Manuell"
                    "ABGELEITET" -> "Abgeleitet"
                    else -> property.kaufpreisAufteilungQuelle
                }))
            details(Angabengruppe.GRUNDBUCH)
            details(Angabengruppe.KONTAKTE)
            Ui2Card {
                PropertyFactsHeader("Notizen", "property_edit_notes", onEdit)
                Text(property.notizen.ifBlank { "Keine Notizen hinterlegt." }, style = MaterialTheme.typography.bodyMedium,
                    color = if (property.notizen.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            }
        }
        if (twoColumns) Ui2Columns(left, right) else { left(); right() }
    }
}

private fun Double.squareMetres() = if (this > 0) "${GermanNumberInput.formatQuantity(this)} m²" else "–"
private fun Double.money() = if (this > 0) NumberFormatter.format(this) else ""
private fun String.date() = if (isBlank()) "" else DateFormatUtils.safeFormat(this)

@Composable
private fun PropertyFigure(label: String, value: String, modifier: Modifier) {
    val tone = Ui2Tone.Success.colors
    Surface(modifier, shape = Ui2.shape, color = tone.container.copy(alpha = .55f)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun PropertyFactsHeader(title: String, editTag: String, onEdit: () -> Unit) =
    FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(title, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleMedium)
        TextButton(onEdit, Modifier.heightIn(min = 48.dp).testTag(editTag).semantics { contentDescription = "$title bearbeiten" }) { Text("Bearbeiten") }
    }

@Composable
private fun PropertyFacts(title: String, editTag: String, onEdit: () -> Unit, facts: List<Pair<String, String>>) = Ui2Card {
    PropertyFactsHeader(title, editTag, onEdit)
    facts.forEach { (label, value) -> Ui2RowDivider(); Ui2FactRow(label, value.ifBlank { "Nicht hinterlegt" }) }
}
