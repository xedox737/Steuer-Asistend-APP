@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import com.example.util.DateFormatUtils

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ManagedDocument
import com.example.data.PropertyMetadata
import com.example.data.TaxPhase1Summary
import com.example.data.TaxPropertyCalculator
import com.example.data.AfaForecastYear
import java.time.LocalDate
import java.time.YearMonth
import androidx.compose.ui.platform.testTag

internal const val AFA_CUTOFF_MONTH_NOTE = "Der Stichtagsmonat gilt als abgeschlossen. Die Monatsprognose beginnt im Folgemonat."

/** Confirmed history includes the cutoff month; planning starts in the next month. */
internal fun afaForecast(summary: TaxPhase1Summary, confirmed: ConfirmedAfaValues?): List<AfaForecastYear> {
    val firstMonth = if (confirmed == null) null else (runCatching {
        YearMonth.from(LocalDate.parse(confirmed.cutoffDate)).plusMonths(1)
    }.getOrNull() ?: return emptyList())
    return TaxPropertyCalculator.forecast(summary, firstMonth, confirmed?.remainingBookValue)
}

/** AfA navigation uses the existing property records. It never creates a second building. */
@Composable
internal fun AfaPortfolioScreen(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val documents by viewModel.managedDocuments.collectAsStateWithLifecycle()
    var propertyId by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var editProperty by remember { mutableStateOf(false) }
    var showBreakdown by remember { mutableStateOf(false) }
    var editConfirmedAfa by remember { mutableStateOf(false) }
    var confirmedRevision by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val property = properties.firstOrNull { it.propertyId == propertyId }
    val confirmedAfa = remember(propertyId, confirmedRevision) {
        propertyId?.let { ConfirmedAfaValuesStore.read(context, it) }
    }
    val back: () -> Unit = { if (propertyId != null) { propertyId = null; tab = 0 } else onBack() }
    BackHandler(onBack = back)
    val summary = property?.let {
        TaxPropertyCalculator.calculate(it, ImmobilienManagerProjection.receipts(it, viewModel.getWohneinheitenForProperty(it), receipts))
    }

    if (property != null && editProperty) {
        PropertyMetadataFormDialog(viewModel, property, onDismiss = { editProperty = false })
    }
    if (property != null && editing) {
        AfaDurationDialog(property, documents.filter { it.propertyId == property.propertyId },
            onDismiss = { editing = false }, onSave = { viewModel.updatePropertyMetadata(it); editing = false })
    }
    if (property != null && editConfirmedAfa) {
        ConfirmedAfaValuesDialog(
            current = confirmedAfa,
            onDismiss = { editConfirmedAfa = false },
            onSave = { verified ->
                if (ConfirmedAfaValuesStore.write(context, property.propertyId, verified)) {
                    confirmedRevision++
                    editConfirmedAfa = false
                }
            }
        )
    }
    if (summary != null && showBreakdown) {
        AlertDialog(onDismissRequest = { showBreakdown = false }, title = { Text("Kaufpreisaufteilung") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AfaValueRow("Gesamtkaufpreis", NumberFormatter.format(summary.purchasePrice))
                    AfaValueRow("Gebäudeanteil", NumberFormatter.format(summary.buildingPurchaseShare))
                    AfaValueRow("Grund und Boden", NumberFormatter.format(summary.landPurchaseShare))
                    AfaValueRow("Anteilige Anschaffungsnebenkosten", NumberFormatter.format(summary.buildingAncillaryShare))
                    AfaValueRow("AfA-Bemessungsgrundlage", NumberFormatter.format(summary.buildingAcquisitionCosts), true)
                    Text("Quelle: ${summary.allocationSource.ifBlank { "Nicht angegeben" }}", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }, confirmButton = { TextButton(onClick = { showBreakdown = false }) { Text("Schließen") } })
    }

    Ui2Page("AfA Gebäude", if (property == null) "Alle Immobilien" else "Steuerliche Abschreibung", back, "afa_portfolio") { twoColumns ->
        if (property == null) {
            Ui2Section("Gebäude abschreiben") { Text("Alle vorhandenen Immobilien und ihre AfA auf einen Blick.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (properties.isEmpty()) {
                AfaCard { Text("Noch keine Immobilie angelegt. Lege sie im Bereich Immobilien an.") }
            } else {
                val cards: @Composable (List<PropertyMetadata>) -> Unit = { shown -> shown.forEach { building ->
                    val data = TaxPropertyCalculator.calculate(building,
                        ImmobilienManagerProjection.receipts(building, viewModel.getWohneinheitenForProperty(building), receipts))
                    Card(onClick = { propertyId = building.propertyId; tab = 0 }, modifier = Modifier.fillMaxWidth().testTag("afa_property_${building.propertyId}"), shape = Ui2.shape,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AfaPhoto(building, Modifier.size(68.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(building.name, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(building.adresse, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                                    Text(building.status, fontSize = 12.sp, lineHeight = 16.sp, color = if (building.status == "Aktiv") Ui2Tone.Success.colors.content else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            data.acquisitionBasisError?.let { Text(it, color = Ui2Tone.Danger.colors.content, fontSize = 12.sp, lineHeight = 16.sp) }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AfaMetric("Baujahr", building.baujahr.takeIf { it > 0 }?.toString() ?: "–", Modifier.weight(1f))
                                AfaMetric("AfA-Satz", if (data.afaRatePercent > 0) "${GermanNumberInput.formatQuantity(data.afaRatePercent, minimumDecimals = 1)} %" else "–", Modifier.weight(1f))
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AfaMetric("Grundlage", NumberFormatter.format(data.buildingAcquisitionCosts), Modifier.weight(1f))
                                AfaMetric("AfA / Jahr", NumberFormatter.format(data.annualAfa), Modifier.weight(1f))
                            }
                        }
                    }
                } }
                if (twoColumns) Ui2Columns({ cards(properties.filterIndexed { index, _ -> index % 2 == 0 }) }, { cards(properties.filterIndexed { index, _ -> index % 2 == 1 }) })
                else cards(properties)
            }
            Ui2SecondaryButton("Immobilie hinzufügen", { viewModel.setScreen(AppScreen.PROPERTIES) }, Modifier.fillMaxWidth(), icon = Icons.Default.Add)
        } else if (summary != null) {
            val head: @Composable () -> Unit = { AfaCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AfaPhoto(property, Modifier.size(92.dp))
                    Column(Modifier.weight(1f)) {
                        Text(property.name, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2)
                        Text(property.adresse, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(property.status, fontSize = 12.sp, lineHeight = 16.sp, color = Ui2Tone.Success.colors.content)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                summary.acquisitionBasisError?.let { Text(it, color = Ui2Tone.Danger.colors.content, fontSize = 12.sp, lineHeight = 16.sp) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AfaMetric("Einheiten", viewModel.getWohneinheitenForProperty(property).size.toString(), Modifier.weight(1f))
                    AfaMetric("Wohnfläche", "${GermanNumberInput.formatQuantity(property.wohnflaeche)} m²", Modifier.weight(1f))
                    AfaMetric("Grundstück", "${GermanNumberInput.formatQuantity(property.grundstuecksgroesse)} m²", Modifier.weight(1f))
                }
            } }
            val tabs: @Composable () -> Unit = { Ui2SegmentedControl(listOf("Stammdaten", "AfA Berechnung", "Verlauf"), tab, { tab = it }, Modifier.testTag("afa_tabs")) }
            val formula: @Composable () -> Unit = { AfaFormula(summary) }
            val links: @Composable () -> Unit = {
                Ui2Card {
                    Ui2ListRow("Rechenweg", subtitle = "Aufteilung & Nebenkosten", icon = Icons.Outlined.Description, tone = Ui2Tone.Success, onClick = { showBreakdown = true })
                    Ui2RowDivider()
                    Ui2ListRow("Bestätigte Vorjahreswerte", Modifier.testTag("afa_confirmed"),
                        confirmedAfa?.let { "Stand ${DateFormatUtils.safeFormat(it.cutoffDate)}: ${NumberFormatter.format(it.cumulativeAfa)}" } ?: "Noch nicht erfasst",
                        Icons.Outlined.Layers, Ui2Tone.Info, onClick = { editConfirmedAfa = true })
                    Ui2RowDivider()
                    Ui2ListRow("Methode und Nachweis", subtitle = if (summary.shorterMethodActive) "Kürzere Nutzungsdauer (bestätigt)" else "Lineare AfA, reguläre Nutzungsdauer",
                        icon = Icons.Outlined.Shield, tone = Ui2Tone.Warning, onClick = { editing = true })
                }
            }
            val detail: @Composable () -> Unit = {
            when (tab) {
                0 -> AfaCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Stammdaten", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        TextButton(onClick = { editing = true }) { Icon(Icons.Default.Edit, null, Modifier.size(16.dp)); Text("AfA-Methode") }
                    }
                    AfaValueRow("Adresse", property.adresse)
                    AfaValueRow("Baujahr", property.baujahr.toString())
                    AfaValueRow("Kaufdatum", DateFormatUtils.safeFormat(property.notariellesKaufdatum))
                    AfaValueRow("Nutzen und Lasten", DateFormatUtils.safeFormat(property.uebergangNutzenLasten))
                    AfaValueRow("Kaufpreis", NumberFormatter.format(property.gesamtKaufpreis))
                    AfaValueRow("Gebäudeanteil", NumberFormatter.format(summary.buildingPurchaseShare))
                    AfaValueRow("Grund und Boden", NumberFormatter.format(summary.landPurchaseShare))
                    AfaValueRow("Anschaffungsnebenkosten (Gebäude)", NumberFormatter.format(summary.buildingAncillaryShare))
                    AfaValueRow("AfA-Methode", if (summary.shorterMethodActive) "Kürzere Nutzungsdauer" else "Regulär")
                    if (property.afaShorterYears > 0) AfaValueRow("Geplante Restnutzungsdauer", "${property.afaShorterYears} Jahre")
                    if (property.afaShorterYears > 0) AfaValueRow("Status", if (summary.shorterMethodActive) "Bestätigt" else "Szenario – nicht übernommen")
                    TextButton(onClick = { showBreakdown = true }) { Text("Kaufpreisaufteilung ansehen") }
                    TextButton(onClick = { editProperty = true }) {
                        Text("Immobilien-Stammdaten bearbeiten")
                    }
                }
                1 -> AfaCard {
                    Text("Berechnung", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Row(Modifier.fillMaxWidth().background(Ui2Tone.Info.colors.container, Ui2.controlShape).padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Assessment, null, tint = MaterialTheme.colorScheme.primary)
                        Text(if (summary.shorterMethodActive) "Bestätigte kürzere Nutzungsdauer" else "Lineare Gebäude-AfA",
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    AfaValueRow("Gebäude-Kaufpreisanteil", NumberFormatter.format(summary.buildingPurchaseShare))
                    AfaValueRow("+ Anteilige Nebenkosten", NumberFormatter.format(summary.buildingAncillaryShare))
                    AfaValueRow("AfA-Bemessungsgrundlage", NumberFormatter.format(summary.buildingAcquisitionCosts), true)
                    AfaValueRow("Reguläre AfA / volles Jahr", NumberFormatter.format(summary.standardAnnualAfa))
                    if (summary.shorterAnnualAfa > 0) {
                        AfaValueRow("Szenario (${property.afaShorterYears} Jahre)", NumberFormatter.format(summary.shorterAnnualAfa))
                        Text(if (summary.shorterMethodActive) "Bestätigt und für diese Berechnung verwendet."
                             else "Szenario – die reguläre AfA bleibt maßgeblich.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AfaValueRow("Jährliche AfA (volles Jahr)", NumberFormatter.format(summary.annualAfa), true)
                    AfaValueRow("Erstes Jahr ab ${DateFormatUtils.safeFormat(summary.afaStartDate).ifBlank { "unbekannt" }}", NumberFormatter.format(summary.firstYearAfa))
                    if (summary.allocationNeedsReview) Text("Kaufpreisaufteilung prüfen: Differenz ${NumberFormatter.format(summary.allocationDifference)}", color = Ui2Tone.Danger.colors.content, fontSize = 12.sp, lineHeight = 16.sp)
                    TextButton(onClick = { showBreakdown = true }) { Text("Aufteilung & Nebenkosten") }
                }
                else -> AfaCard {
                    Text("AfA planen", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    TextButton(onClick = { editConfirmedAfa = true }) { Text(if (confirmedAfa == null) "Bestätigte Vorjahreswerte erfassen" else "Bestätigte Vorjahreswerte bearbeiten") }
                    if (confirmedAfa != null) {
                        Text("Bestätigt durch externe Quelle – getrennt von ImmoPilot-Planwerten", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        AfaValueRow("Stichtag", DateFormatUtils.safeFormat(confirmedAfa.cutoffDate))
                        AfaValueRow("Bestätigte AfA kumuliert", NumberFormatter.format(confirmedAfa.cumulativeAfa))
                        AfaValueRow("Bestätigter Restbuchwert", NumberFormatter.format(confirmedAfa.remainingBookValue), true)
                        AfaValueRow("Quelle", confirmedAfa.source)
                    }
                    Text("Prognose für 10 Jahre · keine verbuchten Steuerwerte", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val forecast = afaForecast(summary, confirmedAfa)
                    if (forecast.isEmpty()) {
                        Text("Für die Prognose fehlen AfA-Beginn oder Bemessungsgrundlage.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val chartMax = forecast.maxOf { it.amount }.coerceAtLeast(1.0)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.Bottom) {
                            forecast.forEach { (year, _, amount) ->
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Box(Modifier.fillMaxWidth().height(94.dp), contentAlignment = Alignment.BottomCenter) {
                                        Box(Modifier.fillMaxWidth(0.8f)
                                            .height(((amount / chartMax) * 90).toInt().coerceAtLeast(2).dp)
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.75f), RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                                    }
                                    Text((year % 100).toString().padStart(2, '0'), fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        Text("Jahreswerte", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        forecast.forEach { (year, months, amount) ->
                            AfaValueRow(if (months == 12) year.toString() else "$year ($months Monate)",
                                NumberFormatter.format(amount), modifier = Modifier.testTag("afa_forecast_$year"))
                        }
                    }
                    HorizontalDivider()
                    if (confirmedAfa == null) Text("Bestätigte Vorjahreswerte können separat erfasst werden.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text("Unverbindliche Vorschau; steuerliche Angaben prüfen.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            }
            if (twoColumns) Ui2Columns({ head(); tabs(); formula(); links() }, { detail() }) else { head(); tabs(); formula(); detail(); links() }
        }
    }
}

/** Grundlage × Satz = AfA im vollen Jahr. */
@Composable private fun AfaFormula(summary: TaxPhase1Summary) {
    val tone = Ui2Tone.Success.colors
    Surface(Modifier.fillMaxWidth().testTag("afa_formula"), shape = Ui2.shape, color = tone.container, contentColor = tone.content) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (summary.shorterMethodActive) "Bestätigte kürzere Nutzungsdauer" else "Lineare Gebäude-AfA", style = MaterialTheme.typography.titleSmall)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val rate = if (summary.buildingAcquisitionCosts > 0) summary.annualAfa / summary.buildingAcquisitionCosts * 100 else 0.0
                listOf(NumberFormatter.format(summary.buildingAcquisitionCosts) to "Grundlage", "×" to "",
                    (if (rate > 0) "${GermanNumberInput.formatQuantity(Math.round(rate * 100) / 100.0)} %" else "–") to "AfA-Satz", "=" to "",
                    NumberFormatter.format(summary.annualAfa) to "AfA / Jahr").forEach { (value, label) ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(value, style = MaterialTheme.typography.titleMedium)
                        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable private fun AfaCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), shape = Ui2.shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable private fun AfaMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        Text(value, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2)
    }
}

@Composable private fun AfaValueRow(label: String, value: String, emphasized: Boolean = false, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1.25f), fontSize = 12.sp, lineHeight = 16.sp, color = if (emphasized) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value.ifBlank { "–" }, Modifier.weight(0.85f), fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.End,
            fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal, color = MaterialTheme.colorScheme.onSurface)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable private fun AfaPhoto(property: PropertyMetadata, modifier: Modifier) {
    val bitmap = remember(property.bildPfad) {
        runCatching { property.bildPfad.takeIf { it.isNotBlank() }?.let {
            BitmapFactory.decodeFile(com.example.data.LocalOriginalPath.resolveCurrent(it).absolutePath)
        } }.getOrNull()
    }
    Box(modifier.background(Ui2Tone.Info.colors.container, Ui2.iconShape), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Default.AccountBalance, null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable private fun AfaDurationDialog(
    property: PropertyMetadata,
    documents: List<ManagedDocument>,
    onDismiss: () -> Unit,
    onSave: (PropertyMetadata) -> Unit
) {
    val dateFields = rememberDateFieldValidation()
    var years by remember(property.propertyId) { mutableStateOf(property.afaShorterYears.takeIf { it > 0 }?.toString().orEmpty()) }
    var start by remember(property.propertyId) { mutableStateOf(property.afaShorterStartDate) }
    var reason by remember(property.propertyId) { mutableStateOf(property.afaShorterReason) }
    var documentId by remember(property.propertyId) { mutableStateOf(property.afaShorterDocumentId) }
    var confirmed by remember(property.propertyId) { mutableStateOf(property.afaShorterConfirmed) }
    val regularRate = when { property.baujahr <= 0 -> 0.0; property.baujahr < 1925 -> 2.5; property.baujahr < 2023 -> 2.0; else -> 3.0 }
    val expectedStart = property.uebergangNutzenLasten.ifBlank { property.notariellesKaufdatum }
    val enteredYears = years.toIntOrNull() ?: 0
    val valid = regularRate > 0 && enteredYears in 1..100 && enteredYears < 100.0 / regularRate &&
        runCatching { LocalDate.parse(start) }.getOrNull() == runCatching { LocalDate.parse(expectedStart) }.getOrNull() &&
        reason.isNotBlank() && documents.any { it.documentId == documentId }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("AfA-Methode", fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text("Regulär bleibt voreingestellt. Eine kürzere Nutzungsdauer kann zunächst als Szenario gespeichert werden.", fontSize = 12.sp, lineHeight = 16.sp) }
                item { OutlinedTextField(years, { years = it.filter(Char::isDigit).take(3); confirmed = false }, label = { Text("Kürzere Dauer in Jahren") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
                item { AppDateField(value = start, onValueChange = { start = it; confirmed = false }, label = "Beginn", modifier = Modifier.fillMaxWidth(), required = false, onValidityChange = { dateFields.update("start", it) }) }
                item { Text("Für eine Bestätigung muss der Beginn derzeit ${DateFormatUtils.safeFormat(expectedStart).ifBlank { "dem Erwerbsdatum" }} entsprechen. Spätere Methodenwechsel bleiben ein Szenario.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item { OutlinedTextField(reason, { reason = it; confirmed = false }, label = { Text("Begründung") }, modifier = Modifier.fillMaxWidth(), minLines = 2) }
                item { Text("Nachweis aus der Dokumentenakte zuordnen", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold) }
                if (documents.isEmpty()) item { Text("Noch kein Dokument vorhanden. Importiere den Nachweis in der Dokumentenakte.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(documents, key = { it.documentId }) { document ->
                    TextButton(onClick = { documentId = document.documentId; confirmed = false }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (documentId == document.documentId) "✓ " else "○ ")
                        Text(document.title.ifBlank { document.originalFilename }.ifBlank { document.documentId }, maxLines = 2, modifier = Modifier.weight(1f))
                    }
                }
                if (years.isNotBlank()) item { Text(if (valid) "Nachweis und Angaben vollständig. Bestätigung möglich."
                    else "Für eine Bestätigung fehlen gültige Jahre, Beginn, Begründung oder ein Dokument.",
                    fontSize = 12.sp, lineHeight = 16.sp, color = if (valid) Ui2Tone.Success.colors.content else MaterialTheme.colorScheme.onSurfaceVariant) }
                item {
                    TextButton(onClick = { confirmed = !confirmed }, enabled = valid && years.isNotBlank()) {
                        Icon(Icons.Default.CheckCircle, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (confirmed) "Bestätigt – für AfA verwenden" else "Nach fachlicher Prüfung bestätigen")
                    }
                }
                item { Text("Eine Bestätigung ändert die AfA-Berechnung für dieses Objekt. Bitte die Voraussetzungen vor Verwendung prüfen.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }, confirmButton = {
            Button(onClick = {
                if (!dateFields.isValid) return@Button
                onSave(property.copy(afaShorterYears = enteredYears, afaShorterStartDate = start.trim(),
                    afaShorterReason = reason.trim(), afaShorterDocumentId = documentId,
                    afaShorterConfirmed = confirmed && valid))
            }, enabled = years.isBlank() || (enteredYears in 1..100 && (regularRate == 0.0 || enteredYears < 100.0 / regularRate))) { Text("Speichern") }
        }, dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } })
}

@Composable
internal fun ConfirmedAfaValuesDialog(
    current: ConfirmedAfaValues?,
    onDismiss: () -> Unit,
    onSave: (ConfirmedAfaValues) -> Unit
) {
    val dateFields = rememberDateFieldValidation()
    var cutoff by remember(current) { mutableStateOf(current?.cutoffDate.orEmpty()) }
    var depreciation by remember(current) { mutableStateOf(current?.cumulativeAfa?.let(NumberFieldInput::prefill).orEmpty()) }
    var bookValue by remember(current) { mutableStateOf(current?.remainingBookValue?.let(NumberFieldInput::prefill).orEmpty()) }
    var source by remember(current) { mutableStateOf(current?.source.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    fun amount(raw: String): Double? = GermanNumberInput.parseNonNegative(raw)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bestätigte AfA-Vorjahreswerte") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Nur nach Steuerberaterunterlagen oder Steuerbescheid übernehmen. ImmoPilot-Planwerte bleiben unverändert.")
                Text(AFA_CUTOFF_MONTH_NOTE)
                AppDateField(value = cutoff, onValueChange = { cutoff = it }, label = "Stichtag", modifier = Modifier.fillMaxWidth(), required = true, onValidityChange = { dateFields.update("cutoff", it) })
                OutlinedTextField(depreciation, { depreciation = it }, label = { Text("Bisherige AfA kumuliert (€)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(bookValue, { bookValue = it }, label = { Text("Bestätigter Restbuchwert (€)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(source, { source = it }, label = { Text("Quelle / Notiz") }, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = Ui2Tone.Danger.colors.content) }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (!dateFields.isValid) { error = DateFormatUtils.INPUT_ERROR; return@Button }
                val date = runCatching { LocalDate.parse(cutoff.trim()) }.getOrNull()
                val cumulated = amount(depreciation)
                val remaining = amount(bookValue)
                if (date == null || cumulated == null || remaining == null || source.isBlank()) {
                    error = "Bitte Stichtag, beide nicht negativen Beträge und Quelle prüfen."
                } else {
                    onSave(ConfirmedAfaValues(date.toString(), cumulated, remaining, source.trim()))
                }
            }) { Text("Bestätigte Werte speichern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}
