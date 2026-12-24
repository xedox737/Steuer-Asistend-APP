package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ImmoPalette
import java.time.YearMonth

internal class UnitsOverviewActions(
    val onMonth: (YearMonth) -> Unit,
    val onOpen: (unitId: String) -> Unit,
    val onMonthlyCheck: (unitId: String) -> Unit,
    val onTenantChange: (unitId: String) -> Unit,
    val onBatch: () -> Unit,
    val onAnnualDetails: () -> Unit,
    val onBack: () -> Unit
)

/** Verlauf der blauen Kopfkarten; in beiden Farbschemata mit weißer Schrift. */
internal val unitHeroBrush = Brush.linearGradient(listOf(ImmoPalette.OnBlueContainer, ImmoPalette.Blue))

internal fun UnitPaymentState.tone(): Ui2Tone = when (this) {
    UnitPaymentState.PAID -> Ui2Tone.Success
    UnitPaymentState.OPEN -> Ui2Tone.Warning
    else -> Ui2Tone.Neutral
}

internal fun unitStateLabel(row: UnitMonthRow): String = when (row.state) {
    UnitPaymentState.PAID -> "Bezahlt"
    UnitPaymentState.OPEN -> "${unitMoney(row.missing)} offen"
    UnitPaymentState.UPCOMING -> "Noch nicht fällig"
    UnitPaymentState.NO_RENT -> "Kein Soll"
    UnitPaymentState.VACANT -> "Leer"
}

/**
 * Einheiten einer Immobilie mit Zahlungsstand des gewählten Monats. Auf dem Tablet steht rechts eine Vorschau
 * der gewählten Einheit, auf dem Handy öffnet ein Tipp direkt die Einheit.
 */
@Composable
internal fun UnitsOverviewScreen(
    propertyName: String,
    rows: List<UnitMonthRow>,
    month: YearMonth,
    annual: UnitYearTotals,
    factsOf: (unitId: String) -> UnitProfile?,
    actions: UnitsOverviewActions
) {
    val window = LocalConfiguration.current
    val rail = usesNavigationRail(window.screenWidthDp, window.screenHeightDp)
    val margin = if (rail) Ui2.screenPaddingTablet else Ui2.screenPadding
    var previewId by rememberSaveable { mutableStateOf<String?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val split = rail && usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        val preview = if (split) rows.firstOrNull { it.unitId == previewId } ?: rows.firstOrNull() else null
        val list: @Composable (Modifier) -> Unit = { modifier ->
            UnitsList(propertyName, rows, month, annual, actions, preview?.unitId,
                onSelect = { if (split) previewId = it else actions.onOpen(it) },
                pinBatch = window.screenHeightDp >= 480 && LocalDensity.current.fontScale <= 1.3f, modifier = modifier.padding(horizontal = margin))
        }
        if (preview == null) list(Modifier.fillMaxSize()) else Row(Modifier.fillMaxSize()) {
            list(Modifier.width((this@BoxWithConstraints.maxWidth * .38f).coerceIn(340.dp, 432.dp)).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            factsOf(preview.unitId)?.let { facts ->
                UnitPreview(facts, preview, month, { actions.onOpen(preview.unitId) },
                    Modifier.weight(1f).fillMaxHeight().padding(horizontal = 20.dp))
            }
        }
    }
}

@Composable
private fun UnitsList(
    propertyName: String,
    rows: List<UnitMonthRow>,
    month: YearMonth,
    annual: UnitYearTotals,
    actions: UnitsOverviewActions,
    selectedId: String?,
    onSelect: (String) -> Unit,
    pinBatch: Boolean,
    modifier: Modifier
) {
    var filter by rememberSaveable { mutableStateOf(UnitFilter.ALL) }
    val shown = rows.filter(filter::matches)
    val batchButton: @Composable () -> Unit = {
        Ui2PrimaryButton("Mietdaten gesammelt erfassen", actions.onBatch,
            Modifier.fillMaxWidth().testTag("rent_batch_open"), icon = Icons.Outlined.Folder)
    }
    Column(modifier) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("property_units_overview"),
            contentPadding = PaddingValues(bottom = Ui2.spacing),
            verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            item { Ui2PageHeader("Einheiten", "$propertyName · ${unitCountLabel(rows)}", actions.onBack, "units_back") }
            item { UnitMonthPicker(month, actions.onMonth) }
            item { UnitMonthSummaryCard(unitMonthSummary(rows), month) }
            item { UnitFilterRow(rows, filter) { filter = it } }
            if (shown.isEmpty()) item {
                Text(when (filter) {
                    UnitFilter.ALL -> "Noch keine Einheiten angelegt."
                    UnitFilter.OPEN -> "Keine offenen Zahlungen in diesem Monat."
                    UnitFilter.VACANT -> "Alle Einheiten sind vermietet."
                }, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(shown, key = { it.unitId }) { row ->
                UnitCard(row, row.unitId == selectedId, { onSelect(row.unitId) },
                    { actions.onMonthlyCheck(row.unitId) }, { actions.onTenantChange(row.unitId) })
            }
            item { UnitAnnualCard(annual, actions.onAnnualDetails) }
            if (!pinBatch) item { batchButton() }
        }
        if (pinBatch) Box(Modifier.padding(vertical = Ui2.spacing)) { batchButton() }
    }
}

/** Zeigt den Monat und klappt zur Auswahl von Jahr und Monat auf. */
@Composable
private fun UnitMonthPicker(month: YearMonth, onMonth: (YearMonth) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var year by rememberSaveable(month.year) { mutableIntStateOf(month.year) }
    Surface(shape = Ui2.shape, color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Monat wählen") { open = !open }
                    .semantics { stateDescription = if (open) "aufgeklappt" else "zugeklappt" }
                    .testTag("units_month").heightIn(min = 48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.tertiary)
                Text(monthLabel(month), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ year-- }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Vorheriges Jahr") }
                    Text("$year", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    IconButton({ year++ }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Nächstes Jahr") }
                }
                val columns = if (LocalDensity.current.fontScale > 1.3f) 3 else 4
                (1..12).chunked(columns).forEach { group ->
                    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        group.forEach { number ->
                            val value = YearMonth.of(year, number)
                            UnitChoice(shortMonthLabel(value), value == month,
                                Modifier.weight(1f).semantics { contentDescription = monthLabel(value) }) {
                                open = false
                                onMonth(value)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Gleichrangige Auswahl; die aktive ist in den Vorlagen grün. */
@Composable
private fun UnitChoice(text: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        modifier.clip(Ui2.controlShape).selectable(active, role = Role.RadioButton, onClick = onClick),
        shape = Ui2.controlShape,
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        contentColor = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun UnitFilterRow(rows: List<UnitMonthRow>, selected: UnitFilter, onSelect: (UnitFilter) -> Unit) {
    UnitEqualRow(UnitFilter.entries, Modifier.selectableGroup()) { entry, modifier ->
        UnitChoice("${entry.label} (${rows.count(entry::matches)})", entry == selected,
            modifier.testTag("units_filter_${entry.name}")) { onSelect(entry) }
    }
}

/** Gleich breite Elemente nebeneinander, bei großer Schrift untereinander. */
@Composable
internal fun <T> UnitEqualRow(entries: List<T>, modifier: Modifier = Modifier, content: @Composable (T, Modifier) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth.value >= 260f * LocalDensity.current.fontScale)
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                entries.forEach { content(it, Modifier.weight(1f).fillMaxHeight()) }
            }
        else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { entries.forEach { content(it, Modifier.fillMaxWidth()) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnitMonthSummaryCard(summary: UnitMonthSummary, month: YearMonth) {
    val open = summary.missing > 0.01 && !month.isAfter(YearMonth.now())
    val tone = when {
        open -> Ui2Tone.Warning
        summary.due == 0 || summary.missing > 0.01 -> Ui2Tone.Neutral
        else -> Ui2Tone.Success
    }
    Ui2Card(Modifier.testTag("units_month_summary")) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(Modifier.size(Ui2.iconTileSize), shape = Ui2.iconShape, color = tone.colors.container) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(if (open) Icons.Default.PriorityHigh else Icons.Default.Check, null, Modifier.size(20.dp), tint = tone.colors.content)
                    }
                }
                Column(Modifier.weight(1f, fill = false)) {
                    Text(summary.title, style = MaterialTheme.typography.titleSmall)
                    Text("${unitMoney(summary.actual)} von ${unitMoney(summary.expected)} erhalten",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (open) Ui2Badge("${unitMoney(summary.missing)} offen", Ui2Tone.Warning, Modifier.align(Alignment.CenterVertically))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnitCard(row: UnitMonthRow, selected: Boolean, onOpen: () -> Unit, onMonthlyCheck: () -> Unit, onTenantChange: () -> Unit) {
    val largeFont = LocalDensity.current.fontScale > 1.3f
    // Kurze Bezeichnungen passen in die Kachel, lange stehen als eigene Zeile über dem Mieter.
    val shortLabel = row.label.length <= 6 && !largeFont
    Surface(
        Modifier.fillMaxWidth().testTag("unit_card_${row.storedUnitId}").clip(Ui2.shape)
            .clickable(role = Role.Button, onClickLabel = "Einheit öffnen", onClick = onOpen)
            .semantics { this.selected = selected },
        shape = Ui2.shape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .35f) else MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column {
            Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!largeFont) {
                    val tone = (if (row.state == UnitPaymentState.NO_RENT) Ui2Tone.Info else row.state.tone()).colors
                    Surface(Modifier.widthIn(min = 40.dp).heightIn(min = 40.dp), shape = Ui2.iconShape, color = tone.container, contentColor = tone.content) {
                        Box(Modifier.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                            if (shortLabel) Text(row.label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            else Icon(Icons.Outlined.Home, null, Modifier.size(20.dp))
                        }
                    }
                }
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Column(Modifier.align(Alignment.CenterVertically).padding(end = 8.dp)) {
                        if (!shortLabel) Text(row.label, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(row.tenant, style = MaterialTheme.typography.titleSmall)
                        if (row.details.isNotBlank()) Text(row.details, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Ui2Badge(unitStateLabel(row), row.state.tone(), Modifier.align(Alignment.CenterVertically))
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                if (row.let) {
                    TextButton(onMonthlyCheck, Modifier.testTag("unit_monthly_${row.storedUnitId}")) { Text("Monatscheck") }
                    TextButton(onTenantChange, Modifier.testTag("unit_tenant_change_${row.storedUnitId}")) { Text("Mieterwechsel") }
                } else TextButton(onTenantChange, Modifier.testTag("unit_new_lease_${row.storedUnitId}")) { Text("Neu vermieten") }
            }
        }
    }
}

@Composable
private fun UnitAnnualCard(annual: UnitYearTotals, onDetails: () -> Unit) {
    Ui2Card(Modifier.testTag("unit_annual")) {
        Text("Jahresübersicht ${annual.year}", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Column {
            Ui2FactRow("Ist-Einnahmen", unitMoney(annual.actual))
            Ui2RowDivider()
            Ui2FactRow("Soll-Hochrechnung", unitMoney(annual.expected))
            Ui2RowDivider()
            Box(Modifier.testTag("unit_annual_outstanding")) { Ui2FactRow("Differenz / Rückstand", unitMoney(annual.outstanding)) }
        }
        Text("Steuerlich maßgeblich sind die tatsächlich zugeflossenen Einnahmen. Der Sollwert dient nur der Mietkontrolle.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Ui2SecondaryButton("Details anzeigen", onDetails, Modifier.fillMaxWidth().testTag("unit_annual_details"))
    }
}

/** Kurzfassung der gewählten Einheit neben der Liste (Tablet). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnitPreview(facts: UnitProfile, row: UnitMonthRow, month: YearMonth, onOpen: () -> Unit, modifier: Modifier) {
    Column(modifier.testTag("unit_preview").verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(unitHeroBrush).padding(20.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.padding(end = 12.dp)) {
                Text(facts.title, style = MaterialTheme.typography.bodySmall, color = Color.White)
                Text(facts.tenant, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Text(unitHeroFacts(facts).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = Color.White)
            }
            Button(onOpen, Modifier.align(Alignment.CenterVertically).heightIn(min = 48.dp).testTag("unit_open_file"), shape = Ui2.controlShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = ImmoPalette.OnBlueContainer)) {
                Text("Ganze Akte öffnen", style = MaterialTheme.typography.labelLarge)
            }
        }
        val rent: @Composable ColumnScope.() -> Unit = {
            UnitInfoCard("Miete", listOfNotNull(
                "Gesamtmiete" to unitMoney(facts.totalRent),
                "Kaltmiete" to unitMoney(facts.coldRent),
                "Nebenkosten" to unitMoney(facts.utilities),
                ("Sonstiges" to unitMoney(facts.other)).takeIf { facts.other > 0.0 },
                facts.coldRentPerSquareMeter?.let { "Kaltmiete je m²" to unitMoney(it) },
                "Erhalten im ${monthLabel(month)}" to unitMoney(row.actual)
            ))
        }
        val home: @Composable ColumnScope.() -> Unit = {
            if (facts.rented) UnitInfoCard("Mietvertrag", unitContractFacts(facts, withPayment = true))
            UnitInfoCard("Wohnung", unitHomeFacts(facts))
        }
        BoxWithConstraints {
            if (maxWidth.value >= 560f * LocalDensity.current.fontScale) Ui2Columns(rent, home)
            else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { rent(); home() }
        }
    }
}

@Composable
internal fun UnitInfoCard(title: String, facts: List<Pair<String, String>>, content: @Composable ColumnScope.() -> Unit = {}) {
    Ui2Card {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Column {
            facts.forEachIndexed { index, (label, value) ->
                if (index > 0) Ui2RowDivider()
                Ui2FactRow(label, value)
            }
        }
        content()
    }
}

private const val NOT_SET = "nicht erfasst"

internal fun unitHeroFacts(facts: UnitProfile): List<String> = listOfNotNull(
    facts.area,
    facts.rental.rooms.takeIf { it.isNotBlank() }?.let { "$it Zimmer" },
    facts.start.takeIf { it.isNotBlank() }?.let { "seit $it" }
)

internal fun unitContractFacts(facts: UnitProfile, withPayment: Boolean): List<Pair<String, String>> = listOfNotNull(
    "Mietbeginn" to facts.start.ifBlank { NOT_SET },
    ("Mietdauer" to facts.duration).takeIf { facts.duration.isNotBlank() },
    "Laufzeit" to facts.term,
    "Letzte Mietänderung" to facts.lastRentChange,
    "Kaution" to facts.rental.deposit.ifBlank { NOT_SET }
) + if (withPayment) unitPaymentFacts(facts) else emptyList()

internal fun unitPaymentFacts(facts: UnitProfile): List<Pair<String, String>> = listOf(
    "Fällig" to facts.rental.dueDate.ifBlank { NOT_SET },
    "Zahlart" to facts.rental.paymentMethod.ifBlank { NOT_SET }
)

internal fun unitHomeFacts(facts: UnitProfile): List<Pair<String, String>> = listOf(
    "Wohnfläche" to facts.area,
    "Zimmer" to facts.rental.rooms.ifBlank { NOT_SET },
    "Status" to facts.status.ifBlank { NOT_SET }
)
