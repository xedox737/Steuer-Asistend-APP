package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import com.example.app.uebersicht.Monatsuebersicht
import com.example.app.uebersicht.Monatswerte
import com.example.data.Receipt
import com.example.ui.theme.LocalStatusColors
import com.example.util.DateFormatUtils
import java.time.YearMonth

/** Startseite nach Vorlage: Cashflow, Mieteingang, Vermietung, offene Aufgaben, Ausgaben und letzte Belege. */
@Composable
fun DashboardScreen(viewModel: ReceiptViewModel) {
    val context = LocalContext.current
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val bankTransactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    val learnedRules by viewModel.learnedRulesCount.collectAsStateWithLifecycle()
    val statement by viewModel.bankStatementResult.collectAsStateWithLifecycle()
    val bankLinks by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val rentAssignments by viewModel.bankRentAssignments.collectAsStateWithLifecycle()
    val loanAssignments by viewModel.bankLoanAssignments.collectAsStateWithLifecycle()
    val loans by viewModel.allLoans.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()

    val recurring by viewModel.wiederkehrend.collectAsStateWithLifecycle()
    var showRecurring by rememberSaveable { mutableStateOf(false) }
    val today = YearMonth.now()
    var chosenMonth by rememberSaveable { mutableStateOf<String?>(null) }
    val month = chosenMonth?.let(YearMonth::parse) ?: today
    var showBankAlerts by remember { mutableStateOf(false) }
    if (showBankAlerts) KiAnschluss.modul?.Zentrale(viewModel) { showBankAlerts = false }

    // Große Bankbestände: nicht im Hauptthread rechnen. Bis zum Ergebnis bleibt der letzte Stand sichtbar,
    // auch nach der Rückkehr von einer anderen Seite. Sonst springt der Inhalt unter dem Finger weg.
    val shown = viewModel.dashboardSnapshot
    val figures by produceState(shown.figures, receipts, bankTransactions, bankLinks, rentAssignments,
        loanAssignments, loans, properties) {
        value = calculateInBackground {
            DashboardFigures(
                Monatsuebersicht(DashboardPresentation.payments(receipts, rentAssignments, bankLinks, bankTransactions, loanAssignments)),
                properties.count { it.status != IMMOBILIE_ARCHIVIERT },
                DashboardReviewPresentation.counts(receipts, bankTransactions, bankLinks, rentAssignments),
                BankCompactUiPolicy.counts(bankTransactions).open,
                loans.any { it.aktiv && it.monatlicheRate > 0.0 }
            )
        }
        shown.figures = value
    }
    val units by produceState(shown.units, receipts, bankTransactions, bankLinks,
        rentAssignments, properties, month) {
        value = calculateInBackground {
            setOf(month, today).associateWith { at ->
                properties.filter { it.status != IMMOBILIE_ARCHIVIERT }.flatMap { property ->
                    val propertyUnits = viewModel.getWohneinheitenForProperty(property)
                    val scoped = ImmobilienManagerProjection.receipts(property, propertyUnits, receipts)
                    propertyUnits.map { unit ->
                        DashboardUnit(property.name, unitMonthRow(unit,
                            PropertyUnitScopedData.stableUnitId(property.propertyId, unit), "",
                            RentTrackingLogic.month(context, property.propertyId, unit, scoped, at,
                                rentAssignments, bankLinks, bankTransactions, propertyUnits), at, today))
                    }
                }
            }
        }
        shown.units = value
    }

    // Erst hier, damit gewählter Monat und Scrollstand beim Zurückgehen erhalten bleiben.
    val scroll = rememberScrollState()
    if (showRecurring) return WiederkehrendPage(viewModel) { showRecurring = false }

    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet
        else Ui2.screenPadding
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        Column(
            Modifier.fillMaxSize().testTag("dashboard").verticalScroll(scroll)
                .padding(start = margin, end = margin, bottom = Ui2.screenPadding),
            verticalArrangement = Arrangement.spacedBy(Ui2.spacing)
        ) {
            Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                Text("Übersicht", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground)
            }
            val charts: @Composable ColumnScope.() -> Unit = {
                val current = figures
                if (current == null) Ui2Card { DashboardNote("Zahlen werden berechnet …") }
                else CashflowCard(current, today, month) { chosenMonth = it.takeIf { it != today }?.toString() }
                units[month]?.let { DashboardRings(it, month) }
            }
            val tasks: @Composable ColumnScope.() -> Unit = {
                figures?.let { current ->
                    DashboardTasks(current, statement?.rentArrearsCount ?: 0,
                        DashboardPresentation.openRents(units[today].orEmpty()), missingRecurring(recurring), { showRecurring = true },
                        { viewModel.setReceiptReviewFilter(ReceiptReviewFilter.REVIEW); viewModel.setScreen(AppScreen.RECEIPTS_LIST) },
                        viewModel::setScreen) { showBankAlerts = true }
                    SpendingCard(current.overview, month)
                    Ui2Card(Modifier.testTag("dashboard_year")) {
                        Ui2FactRow(if (month.monthValue == 1) "Cashflow Januar ${month.year}"
                            else "Cashflow Januar bis ${DashboardPresentation.longMonth(month)} ${month.year}",
                            DashboardPresentation.euro(current.overview.jahresCashflow(month), sign = true))
                    }
                }
                RecentReceipts(receipts, { viewModel.openReceiptDetail(it.id, AppScreen.DASHBOARD) }) {
                    viewModel.setScreen(AppScreen.RECEIPTS_LIST)
                }
            }
            if (twoColumns) Ui2Columns({ charts(); QuickActions(learnedRules, viewModel::setScreen) }, tasks)
            else {
                charts(); tasks(); QuickActions(learnedRules, viewModel::setScreen)
            }
        }
    }
}

@Composable
private fun DashboardNote(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun DashboardHeading(text: String) =
    Text(text, Modifier.padding(top = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground)

// ---------- Cashflow ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CashflowCard(figures: DashboardFigures, today: YearMonth, month: YearMonth, onMonth: (YearMonth) -> Unit) {
    val history = remember(figures, today) { figures.overview.verlauf(today) }
    val values = figures.overview.monat(month)
    val colors = LocalStatusColors.current
    Ui2Card(Modifier.testTag("dashboard_cashflow")) {
        Text("Cashflow ${DashboardPresentation.longMonth(month)} · alle Immobilien (${figures.propertyCount})",
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(DashboardPresentation.euro(values.cashflow, sign = true), Modifier.padding(end = 8.dp).testTag("dashboard_cashflow_amount"),
                style = MaterialTheme.typography.headlineLarge)
            val change = figures.overview.veraenderung(month)
            if (change != null || values.einnahmen != 0.0 || values.abfluss != 0.0) Ui2Badge(DashboardPresentation.changeLabel(change, month),
                if (change != null && change <= -.5) Ui2Tone.Warning else Ui2Tone.Info, Modifier.align(Alignment.Bottom))
        }
        CashflowChart(history, month, onMonth)
        Ui2RowDivider()
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            LegendValue("Einnahmen", values.einnahmen, colors.chartIncome)
            LegendValue("Ausgaben", values.ausgaben, colors.chartExpense)
            LegendValue("Kreditraten", values.kreditraten, colors.chartExpense)
        }
        if (figures.hasLoanRates && values.kreditraten == 0.0)
            DashboardNote("Kreditraten zählen, sobald die Bankbuchung einem Darlehen zugeordnet ist.")
    }
}

@Composable
private fun LegendValue(label: String, value: Double, color: Color) {
    Column(Modifier.padding(end = 12.dp).semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(9.dp).background(color, RoundedCornerShape(3.dp)))
            DashboardNote(label)
        }
        Text(DashboardPresentation.euro(value), style = MaterialTheme.typography.titleSmall)
    }
}

private val ChartHeight = 110.dp

/** Balken je Monat, seitlich verschiebbar, wenn nicht alle passen. Antippen wählt den Monat. */
@Composable
private fun CashflowChart(history: List<Monatswerte>, selected: YearMonth, onSelect: (YearMonth) -> Unit) {
    val top = DashboardPresentation.axisTop(history.maxOf { maxOf(it.einnahmen, it.abfluss) })
    val scale = LocalDensity.current.fontScale
    // Platz für die halbe Zeile der obersten Skalenbeschriftung.
    val headroom = (8 * scale).dp
    Row(Modifier.fillMaxWidth().testTag("dashboard_chart")) {
        AxisLabels(top, headroom)
        BoxWithConstraints(Modifier.weight(1f)) {
            // Immer ganze Monate zeigen, damit am linken Rand keiner angeschnitten ist.
            val columnWidth = maxWidth / (maxWidth.value / (50 * scale)).toInt().coerceIn(1, history.size)
            // Umgekehrte Richtung: Der neueste Monat steht rechts und ist zuerst sichtbar.
            Row(Modifier.horizontalScroll(rememberScrollState(), reverseScrolling = true).selectableGroup()) {
                history.forEach { values ->
                    MonthColumn(values, top, headroom, values.monat == selected, Modifier.width(columnWidth)) { onSelect(values.monat) }
                }
            }
        }
    }
}

@Composable
private fun AxisLabels(top: Double, headroom: Dp) {
    Column(Modifier.padding(end = 6.dp).height(ChartHeight + headroom * 2).clearAndSetSemantics {},
        verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
        listOf(top, top / 2, 0.0).forEach { value ->
            Box(Modifier.height(headroom * 2), contentAlignment = Alignment.Center) {
                Text(DashboardPresentation.axisLabel(value), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MonthColumn(values: Monatswerte, top: Double, headroom: Dp, selected: Boolean,
    modifier: Modifier, onClick: () -> Unit) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val income = LocalStatusColors.current.chartIncome
    val expense = LocalStatusColors.current.chartExpense
    val description = "${DashboardPresentation.longMonth(values.monat)} ${values.monat.year}: " +
        "Einnahmen ${DashboardPresentation.euro(values.einnahmen)}, Ausgaben und Raten ${DashboardPresentation.euro(values.abfluss)}"
    Column(
        modifier.clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .testTag("dashboard_month_${values.monat}").semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(Modifier.fillMaxWidth().height(ChartHeight + headroom)) {
            val ceiling = headroom.toPx()
            val plot = size.height - ceiling
            listOf(0f, .5f, 1f).forEach { part ->
                val y = ceiling + plot * part
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            val gap = 2.dp.toPx()
            val bar = minOf(16.dp.toPx(), (size.width - gap) / 3f)
            listOf(values.einnahmen to income, values.abfluss to expense).forEachIndexed { index, (value, color) ->
                val height = (value / top).coerceIn(0.0, 1.0).toFloat() * plot
                if (height <= 0f) return@forEachIndexed
                val left = size.width / 2 + if (index == 0) -bar - gap / 2 else gap / 2
                val radius = CornerRadius(minOf(4.dp.toPx(), height))
                drawPath(Path().apply {
                    addRoundRect(RoundRect(Rect(left, size.height - height, left + bar, size.height),
                        topLeft = radius, topRight = radius))
                }, color)
            }
        }
        Text(DashboardPresentation.shortMonth(values.monat), Modifier.padding(vertical = 4.dp).clearAndSetSemantics {},
            style = MaterialTheme.typography.bodySmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------- Mieteingang und Vermietung ----------

@Composable
private fun DashboardRings(units: List<DashboardUnit>, month: YearMonth) {
    val rent = unitMonthSummary(units.map { it.row })
    val share = DashboardPresentation.rentShare(rent)
    val let = units.count { it.row.let }
    val vacant = units.size - let
    val rentCard: @Composable (Modifier) -> Unit = { modifier ->
        RingCard("Mieteingang ${DashboardPresentation.shortMonth(month)}", share,
            share?.let(DashboardPresentation::percent) ?: "–", DashboardPresentation.euro(rent.actual),
            if (share == null) "Kein Miet-Soll" else "von ${DashboardPresentation.euro(rent.expected)}",
            modifier.testTag("dashboard_rent"))
    }
    val letCard: @Composable (Modifier) -> Unit = { modifier ->
        RingCard("Vermietung", if (units.isEmpty()) null else let.toFloat() / units.size,
            if (units.isEmpty()) "–" else "$let/${units.size}",
            when { units.isEmpty() -> "Keine Einheiten"; vacant == 0 -> "Alle vermietet"; else -> "$vacant frei" },
            DashboardPresentation.vacantLabel(units), modifier.testTag("dashboard_letting"))
    }
    BoxWithConstraints {
        if (ui2GridColumns(maxWidth.value, LocalDensity.current.fontScale) == 2)
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                rentCard(Modifier.weight(1f).fillMaxHeight()); letCard(Modifier.weight(1f).fillMaxHeight())
            }
        else Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) { rentCard(Modifier); letCard(Modifier) }
    }
}

@Composable
private fun RingCard(title: String, share: Float?, center: String, value: String, detail: String, modifier: Modifier) {
    val ring = LocalStatusColors.current.chartRing
    val track = MaterialTheme.colorScheme.surfaceVariant
    Ui2Card(modifier.semantics(mergeDescendants = true) {}) {
        Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size((62 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val width = 8.dp.toPx()
                    val inset = Offset(width / 2, width / 2)
                    val arc = Size(size.width - width, size.height - width)
                    drawArc(track, 0f, 360f, false, inset, arc, style = Stroke(width))
                    if (share != null && share > 0f) drawArc(ring, -90f, 360f * share, false, inset, arc,
                        style = Stroke(width, cap = if (share < 1f) StrokeCap.Round else StrokeCap.Butt))
                }
                Text(center, style = MaterialTheme.typography.labelMedium)
            }
            Column(Modifier.weight(1f)) {
                Text(value, style = MaterialTheme.typography.titleSmall)
                if (detail.isNotBlank()) DashboardNote(detail)
            }
        }
    }
}

// ---------- Zu erledigen ----------

private const val VISIBLE_RENTS = 3

@Composable
private fun DashboardTasks(figures: DashboardFigures, statementArrears: Int, openRents: List<DashboardUnit>,
    recurring: Pair<String, String>?, onRecurring: () -> Unit, onReviewReceipts: () -> Unit, onScreen: (AppScreen) -> Unit, onBankAlerts: () -> Unit) {
    val review = figures.review
    val rows = buildList<@Composable () -> Unit> {
        if (review.receiptsToReview > 0) add {
            Ui2ListRow(if (review.receiptsToReview == 1) "1 Beleg prüfen" else "${review.receiptsToReview} Belege prüfen",
                Modifier.testTag("dashboard_task_receipts"), "Angaben noch nicht bestätigt", Icons.Outlined.Description,
                Ui2Tone.Warning, onClick = onReviewReceipts)
        }
        openRents.take(VISIBLE_RENTS).forEach { unit -> add {
            Ui2ListRow("${unit.name} · ${NumberFormatter.format(unit.row.missing)} offen",
                Modifier.testTag("dashboard_task_rent"),
                "${NumberFormatter.format(unit.row.actual)} von ${NumberFormatter.format(unit.row.expected)} erhalten",
                Icons.Outlined.WarningAmber, Ui2Tone.Warning, onClick = { onScreen(AppScreen.RENT_OVERVIEW) })
        } }
        val more = openRents.drop(VISIBLE_RENTS)
        if (more.isNotEmpty()) add {
            Ui2ListRow(if (more.size == 1) "1 weitere offene Miete" else "${more.size} weitere offene Mieten", Modifier.testTag("dashboard_task_more_rents"),
                "Zusammen ${NumberFormatter.format(more.sumOf { it.row.missing })}", Icons.Outlined.WarningAmber,
                Ui2Tone.Warning, onClick = { onScreen(AppScreen.RENT_OVERVIEW) })
        }
        recurring?.let { (title, detail) -> add {
            Ui2ListRow(title, Modifier.testTag("dashboard_task_recurring"), detail, Icons.Outlined.EventRepeat, Ui2Tone.Warning, onClick = onRecurring)
        } }
        if (figures.openBankEntries > 0 || review.uncheckedBankEntries > 0) add {
            Ui2ListRow("Offene Buchungen: ${figures.openBankEntries}", Modifier.testTag("dashboard_task_bank"),
                if (review.uncheckedBankEntries > 0) "${review.uncheckedBankEntries} ohne Kategorie, Belege dort noch nicht geprüft"
                else "Noch ohne Beleg oder Zuordnung", Icons.Outlined.AccountBalance, Ui2Tone.Warning,
                onClick = { onScreen(AppScreen.BANK) })
        }
        val alerts = review.missingBankReceipts + statementArrears
        if (alerts > 0) add {
            Ui2ListRow(if (alerts == 1) "1 Hinweis aus dem Bankabgleich" else "$alerts Hinweise aus dem Bankabgleich",
                Modifier.testTag("dashboard_task_alerts"),
                "Fehlende Bankbelege: ${review.missingBankReceipts} · Mietrückstände: $statementArrears",
                Icons.Outlined.WarningAmber, Ui2Tone.Warning, onClick = onBankAlerts)
        }
    }
    DashboardHeading("Zu erledigen")
    Ui2Card(Modifier.testTag("dashboard_tasks")) {
        if (rows.isEmpty()) DashboardNote("Zurzeit ist nichts offen.")
        rows.forEachIndexed { index, row -> if (index > 0) Ui2RowDivider(); row() }
    }
}

// ---------- Ausgaben ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpendingCard(overview: Monatsuebersicht, month: YearMonth) {
    val values = overview.monat(month)
    val spending = remember(overview, month) { overview.ausgabenNachKategorie(month) }
    val largest = spending.maxOfOrNull { it.betrag } ?: 0.0
    val color = LocalStatusColors.current.chartExpense
    Ui2Card(Modifier.testTag("dashboard_spending")) {
        Text("Wohin das Geld ging", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        if (spending.isEmpty()) DashboardNote("${monthLabel(month)}: keine Ausgaben erfasst.")
        else DashboardNote("${monthLabel(month)} · ${DashboardPresentation.euro(values.abfluss)}" +
            if (values.kreditraten != 0.0) " inklusive Kreditraten" else "")
        spending.forEach { item ->
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(item.kategorie, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodySmall)
                    Text(DashboardPresentation.euro(item.betrag), style = MaterialTheme.typography.labelMedium)
                }
                Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    val share = if (largest > 0) (item.betrag / largest).coerceIn(0.0, 1.0).toFloat() else 0f
                    Box(Modifier.fillMaxWidth(share).fillMaxHeight()
                        .background(color, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
                }
            }
        }
    }
}

// ---------- Belege und Aktionen ----------

@Composable
private fun RecentReceipts(receipts: List<Receipt>, onReceipt: (Receipt) -> Unit, onAll: () -> Unit) {
    val recent = remember(receipts) { receipts.sortedByDescending { it.datum }.take(5) }
    DashboardHeading("Aktuelle Belege")
    Ui2Card(Modifier.testTag("dashboard_receipts")) {
        if (recent.isEmpty()) DashboardNote("Noch keine Belege erfasst.")
        recent.forEachIndexed { index, receipt ->
            if (index > 0) Ui2RowDivider()
            val open = DashboardReviewPresentation.needsReview(receipt)
            Ui2ListRow(receipt.aussteller.ifBlank { receipt.getEffectiveDisplayId() },
                Modifier.testTag("dashboard_receipt_${receipt.id}"),
                "${NumberFormatter.format(receipt.bruttobetrag)} · ${DateFormatUtils.safeFormat(receipt.datum)}" +
                    if (open) "\nZu prüfen" else "",
                Icons.Outlined.Receipt, if (open) Ui2Tone.Warning else Ui2Tone.Info, onClick = { onReceipt(receipt) })
        }
        TextButton(onAll, Modifier.fillMaxWidth()) {
            Text(if (receipts.isEmpty()) "Alle Belege anzeigen" else "Alle Belege anzeigen (${receipts.size})", textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun QuickActions(learnedRules: Int, onScreen: (AppScreen) -> Unit) = Ui2Section("Schnellaktionen",
    Modifier.testTag("dashboard_actions")) {
    Ui2ActionGrid(
        listOf(
            Ui2Action("Beleg scannen", "", Icons.Default.PhotoCamera) { onScreen(AppScreen.ADD_RECEIPT) },
            Ui2Action("Kontoauszüge importieren", when (learnedRules) {
                0 -> ""; 1 -> "1 Regel aktiv"; else -> "$learnedRules Regeln aktiv"
            }, Icons.Default.AccountBalance) { onScreen(AppScreen.BANK) },
            Ui2Action("Neue Buchung", "", Icons.Default.AddCircle, EmeraldGreen) { onScreen(AppScreen.ADD_RECEIPT) },
            Ui2Action("Auswertung anzeigen", "", Icons.Default.Assessment, EmeraldGreen) { onScreen(AppScreen.LEDGER) }
        ),
        contentPadding = 8.dp, iconTextSpacing = 8.dp
    )
}
