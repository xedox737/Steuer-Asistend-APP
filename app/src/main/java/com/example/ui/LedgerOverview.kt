@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.ui.semantics.stateDescription
import com.example.util.DateFormatUtils

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun LedgerOverview(
    receipts: List<Receipt>, properties: List<PropertyMetadata>,
    bankAssignments: List<com.example.data.BankRentAssignment> = emptyList(),
    bankLinks: List<com.example.data.BankReceiptLink> = emptyList(),
    bankTransactions: List<com.example.data.BankTransaction> = emptyList(),
    bankLoanAssignments: List<com.example.data.BankLoanAssignment> = emptyList(),
    onBank: (com.example.data.BankTransaction) -> Unit = {},
    scopedPropertyId: String? = null,
    onBack: (() -> Unit)? = null,
    onReceipt: (Receipt) -> Unit
) {
    var view by rememberSaveable { mutableStateOf(LedgerView.PAYMENTS) }
    val entries = remember(receipts, bankAssignments, bankLinks, bankTransactions, bankLoanAssignments, view) {
        LedgerPaymentPresentation.entries(receipts, bankAssignments, bankLinks, bankTransactions, view, bankLoanAssignments)
    }
    val years = remember(entries) {
        entries.mapNotNull { CalendarInput.parseIsoDate(it.date)?.year }.distinct().sortedDescending()
            .ifEmpty { listOf(java.time.LocalDate.now().year) }
    }
    var selectedYear by rememberSaveable { mutableIntStateOf(years.first()) }
    // Receipts arrive asynchronously; start with the newest available year unless the user chose one.
    var yearChosen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(years) { if (!yearChosen || selectedYear !in years) selectedYear = years.first() }
    var kind by rememberSaveable { mutableStateOf(LedgerKind.ALL) }
    var propertyId by rememberSaveable { mutableStateOf<String?>(null) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var period by rememberSaveable { mutableStateOf(LedgerPeriod.YEAR) }
    var month by rememberSaveable { mutableStateOf<Int?>(null) }
    var receiptsOnly by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val yearMenu = rememberUi2Menu(); val propertyMenu = rememberUi2Menu(); val categoryMenu = rememberUi2Menu(); val periodMenu = rememberUi2Menu()
    val effectivePropertyId = scopedPropertyId ?: propertyId
    val filters = LedgerFilters(selectedYear, kind, effectivePropertyId, category, period, query, month, receiptsOnly)
    val knownPropertyIds = properties.map { it.propertyId }.toSet()
    val yearEntries = remember(entries, selectedYear) { entries.filter { CalendarInput.parseIsoDate(it.date)?.year == selectedYear } }
    val filtered = remember(entries, filters, knownPropertyIds) {
        LedgerPaymentPresentation.filter(entries, filters, knownPropertyIds = knownPropertyIds)
    }
    val totals = remember(filtered) { LedgerPaymentPresentation.totals(filtered) }
    val previous = remember(entries, filters, knownPropertyIds) {
        LedgerPaymentPresentation.totals(LedgerPaymentPresentation.filter(entries, filters.copy(year = selectedYear - 1),
            today = java.time.LocalDate.now().minusYears(1), knownPropertyIds = knownPropertyIds))
    }
    val propertyOptions = remember(properties) {
        properties.map { it.propertyId to it.name.ifBlank { it.adresse.ifBlank { "Immobilie" } } }
    }
    val categories = remember(entries) { entries.map { it.category }.distinct().sorted() }

    val controls: LazyListScope.() -> Unit = {
        ledgerSection {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) IconButton(onBack, Modifier.offset(x = (-12).dp).testTag("ledger_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = MaterialTheme.colorScheme.onBackground)
                }
                Column(Modifier.weight(1f)) {
                    Text("Einnahmen & Ausgaben", Modifier.testTag("ledger_title").semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground, maxLines = if (LocalDensity.current.fontScale > 1.3f) 2 else 1, overflow = TextOverflow.Ellipsis)
                    Text(propertyOptions.firstOrNull { it.first == effectivePropertyId }?.second ?: "Alle Immobilien",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LedgerDropdown(selectedYear.toString(), "ledger_year", yearMenu, Modifier.width((76 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp))
            }
            LedgerChoices(yearMenu, "ledger_year", Ui2MenuIcons.calendar, years.map { it to it.toString() }, selectedYear) { selectedYear = it; yearChosen = true }
        }
        ledgerSection {
            Ui2SegmentedControl(LedgerView.entries.map { it.label }, view.ordinal, { view = LedgerView.entries[it] }, Modifier.testTag("ledger_view"))
            Text(if (view == LedgerView.PAYMENTS) "Erfasste Belege und bestätigte Immobilienzahlungen · steuerliche Freigabe separat"
                else "Ausdrücklich freigegebene Belegbuchungen", Modifier.padding(top = 4.dp), fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ledgerSection {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LedgerKind.entries.forEach { option ->
                    LedgerChip(option.label, !receiptsOnly && kind == option, "ledger_kind_${option.name}") { kind = option; receiptsOnly = false }
                }
                LedgerChip("Belege", receiptsOnly, "ledger_receipts_only") { kind = LedgerKind.ALL; receiptsOnly = true }
            }
        }
        ledgerSection {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LedgerDropdown(propertyOptions.firstOrNull { it.first == effectivePropertyId }?.second
                    ?: if (effectivePropertyId == "") "Nicht zugeordnet" else "Immobilie", "ledger_property", propertyMenu, Modifier.weight(1f), effectivePropertyId != null)
                LedgerDropdown(category ?: "Kategorie", "ledger_category", categoryMenu, Modifier.weight(1f), category != null)
                LedgerDropdown(month?.let(::ledgerMonth) ?: if (period == LedgerPeriod.YEAR) "Zeitraum" else period.label, "ledger_period", periodMenu,
                    Modifier.weight(1f), month != null || period != LedgerPeriod.YEAR)
            }
            LedgerChoices(propertyMenu, "ledger_property", Ui2MenuIcons.property,
                if (scopedPropertyId == null) listOf<Pair<String?, String>>(null to "Alle Immobilien", "" to "Nicht zugeordnet") + propertyOptions
                else propertyOptions.filter { it.first == scopedPropertyId }, effectivePropertyId) { if (scopedPropertyId == null) propertyId = it }
            LedgerChoices(categoryMenu, "ledger_category", Ui2MenuIcons.category, listOf<Pair<String?, String>>(null to "Alle Kategorien") + categories.map { it to it }, category) { category = it }
            LedgerChoices(periodMenu, "ledger_period", Ui2MenuIcons.calendar,
                LedgerPeriod.entries.map { (it to null as Int?) to it.label } + (1..12).map { (LedgerPeriod.YEAR to it as Int?) to ledgerMonth(it) },
                period to month) { period = it.first; month = it.second }
        }
        ledgerSection {
            Surface(Modifier.fillMaxWidth(), shape = Ui2.shape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    androidx.compose.foundation.text.BasicTextField(query, { query = it },
                        Modifier.weight(1f).heightIn(min = 40.dp).testTag("ledger_search"), singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) Text("Buchungen suchen …", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                inner()
                            }
                        })
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, "Suche löschen", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        ledgerSection {
            fun compare(now: Double, before: Double) = LedgerPresentation.comparison(now, before, selectedYear - 1) ?: "Kein Vorjahresvergleich"
            Ui2Card {
                LedgerMetric("Einnahmen", LedgerPresentation.money(totals.income), Icons.Outlined.Payments, Ui2Tone.Success, compare(totals.income, previous.income))
                Ui2RowDivider()
                LedgerMetric("Ausgaben", LedgerPresentation.money(totals.expense), Icons.Outlined.Shield, Ui2Tone.Warning, compare(totals.expense, previous.expense))
                Ui2RowDivider()
                LedgerMetric("Ergebnis", LedgerPresentation.money(totals.result), Icons.AutoMirrored.Filled.TrendingUp,
                    if (totals.result >= 0) Ui2Tone.Success else Ui2Tone.Danger, "Einnahmen minus Ausgaben")
                Ui2RowDivider()
                LedgerMetric("Buchungen", totals.count.toString(), Icons.AutoMirrored.Filled.ReceiptLong, Ui2Tone.Info, "Mit den gewählten Filtern")
            }
        }
        ledgerSection { LedgerYearChart(filtered, selectedYear) }
        ledgerSection { LedgerCategorySummary(filtered) }
    }
    val bookings: LazyListScope.() -> Unit = {
        item {
            Surface(Modifier.fillMaxWidth().testTag("ledger_bookings"), color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Buchungen", fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    if (filtered.isEmpty()) {
                        LedgerIcon(Icons.AutoMirrored.Filled.ReceiptLong, MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (yearEntries.isEmpty()) "Noch keine Einnahmen oder Ausgaben vorhanden" else "Keine passenden Buchungen",
                            fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Text(if (yearEntries.isEmpty()) "Erfasse einen Beleg oder importiere Buchungen, um deine Finanzübersicht aufzubauen."
                            else "Passe die Filter oder den Suchbegriff an.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        // Contiguous white rows form one visual list card while retaining lazy composition for large datasets.
        itemsIndexed(filtered, key = { _, row -> row.key }) { index, receipt ->
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp)) {
                LedgerBooking(receipt, propertyOptions.firstOrNull { it.first == receipt.propertyId }?.second
                    ?: "Nicht zugeordnet") {
                    receipt.receipt?.let(onReceipt) ?: receipt.transaction?.let(onBank)
                }
                if (index < filtered.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
            }
        }
        item {
            Box(Modifier.testTag("ledger_end").fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surface,
                RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)))
            Spacer(Modifier.height(10.dp))
        }

    }
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = margin)) {
        if (usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("ledger_overview"), content = controls)
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("ledger_list"), content = bookings)
        } else LazyColumn(Modifier.fillMaxSize().testTag("ledger_overview")) { controls(); bookings() }
    }
}

private fun LazyListScope.ledgerSection(content: @Composable ColumnScope.() -> Unit) {
    item { Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), content = content) }
}

@Composable
private fun LedgerCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth(), shape = Ui2.shape, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun LedgerIcon(icon: ImageVector, color: Color, size: androidx.compose.ui.unit.Dp = 32.dp) {
    Box(Modifier.size(size).background(color.copy(alpha = .10f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun LedgerMetric(title: String, value: String, icon: ImageVector, tone: Ui2Tone, subtitle: String) =
    Ui2ListRow(title, Modifier.testTag("ledger_metric_$title"), subtitle, icon, tone) { Ui2Badge(value, tone) }

@Composable
private fun LedgerChip(text: String, active: Boolean, tag: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.testTag(tag).clip(Ui2.controlShape).background(if (active) colors.secondaryContainer else colors.surface)
        .border(1.dp, if (active) colors.secondaryContainer else colors.outlineVariant, Ui2.controlShape)
        .selectable(active, role = Role.RadioButton, onClick = onClick).heightIn(min = 38.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (active) colors.onSecondaryContainer else colors.onSurface)
    }
}

private fun ledgerMonth(month: Int): String = java.time.Month.of(month).getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, Locale.GERMAN)

/** Kompaktes Auswahlfeld; die Möglichkeiten zeigt [LedgerChoices] darunter in voller Breite. */
@Composable
private fun LedgerDropdown(label: String, tag: String, menu: Ui2MenuState, modifier: Modifier = Modifier, selected: Boolean = false) =
    Surface(modifier, shape = Ui2.shape, color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected || menu.open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.testTag(tag).semantics { stateDescription = if (menu.open) "Aufgeklappt" else "Zugeklappt" }
            .clickable(role = Role.DropdownList, onClick = menu::toggle).heightIn(min = 40.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(if (menu.open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        }
    }

@Composable
private fun <T> LedgerChoices(menu: Ui2MenuState, tag: String, icon: ImageVector, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    if (menu.open) Ui2ChoiceCard(true, Modifier.padding(top = Ui2.spacing)) {
        Ui2ChoiceList(options.map { (value, text) -> Ui2Option(value, text, icon) }, selected, tag) { menu.close(); onSelect(it) }
    }
}

@Composable
private fun LedgerBooking(receipt: LedgerEntry, property: String, onClick: () -> Unit) {
    val income = receipt.income
    val color = if (income) Ui2Tone.Success.colors.content else Ui2Tone.Danger.colors.content
    val category = receipt.category
    val icon = when {
        income -> Icons.Outlined.Home
        category.contains("fahrt", true) -> Icons.Outlined.DirectionsCar
        category.contains("versicher", true) -> Icons.Outlined.Shield
        category.contains("instand", true) || category.contains("sanier", true) -> Icons.Outlined.Build
        else -> Icons.AutoMirrored.Filled.ReceiptLong
    }
    Row(Modifier.fillMaxWidth().testTag(receipt.tag).clickable(onClick = onClick)
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LedgerIcon(icon, if (income) Ui2Tone.Success.colors.content else MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(receipt.partner.ifBlank { receipt.description.ifBlank { "Beleg" } },
                    fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val signed = if (receipt.income) receipt.amount else -receipt.amount
                Text((if (signed >= 0) "+" else "−") + LedgerPresentation.money(abs(signed)), fontSize = 13.sp, lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold, color = color)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(DateFormatUtils.safeFormat(receipt.date), fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(category, fontSize = 12.sp, lineHeight = 16.sp, color = color, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                        .background(color.copy(alpha = .08f), Ui2.shape).padding(horizontal = 5.dp, vertical = 1.dp))
            }
            if (receipt.transaction != null) Text("Bankzahlung bestätigt · Buchungsfreigabe separat", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(Icons.Default.Apartment, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(10.dp))
                Text(property, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
    }
}

/** Ledger-only version: leave the existing shared chart and other screens unchanged. */
@Composable
private fun LedgerYearChart(receipts: List<LedgerEntry>, year: Int) {
    val monthly = remember(receipts) {
        (1..12).map { month -> LedgerPaymentPresentation.totals(receipts.filter { CalendarInput.parseIsoDate(it.date)?.monthValue == month }) }
    }
    val upper = monthly.maxOf { maxOf(0.0, it.income, it.expense) }.coerceAtLeast(1.0)
    val lower = monthly.minOf { minOf(0.0, it.income, it.expense) }
    val range = upper - lower
    val zeroY = (upper / range * 52).toFloat()
    val months = listOf("Jan", "Feb", "Mär", "Apr", "Mai", "Jun", "Jul", "Aug", "Sep", "Okt", "Nov", "Dez")
    LedgerCard(Modifier.testTag("ledger_chart")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Verlauf $year", fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            listOf("Einnahmen" to Ui2Tone.Success.colors.content, "Ausgaben" to Ui2Tone.Danger.colors.content).forEach { (label, color) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.size(5.dp).background(color, CircleShape))
                    Text(label, fontSize = 9.sp, lineHeight = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(66.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.width(48.dp).height(52.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                listOf(upper, (upper + lower) / 2, lower).forEach {
                    val label = if (abs(it) >= 1_000_000) {
                        val format = java.text.NumberFormat.getNumberInstance(Locale.GERMANY).apply { maximumFractionDigits = 1 }
                        format.format(it / 1_000_000) + " Mio. €"
                    } else java.text.NumberFormat.getIntegerInstance(Locale.GERMANY).format(it) + " €"
                    Text(label, fontSize = 8.sp, lineHeight = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.weight(1f)) {
                Column(Modifier.fillMaxWidth().height(52.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    repeat(3) { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f)) }
                }
                if (lower < 0) HorizontalDivider(Modifier.offset(y = zeroY.dp).testTag("ledger_chart_zero"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    monthly.forEachIndexed { index, total ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(Modifier.height(52.dp).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                listOf(Triple(total.income, Ui2Tone.Success.colors.content, "INCOME"), Triple(total.expense, Ui2Tone.Danger.colors.content, "EXPENSE"))
                                    .forEach { (value, color, kind) ->
                                    Box(Modifier.weight(1f).height(52.dp)) {
                                        Box(Modifier.fillMaxWidth()
                                            .offset(y = ((upper - maxOf(value, 0.0)) / range * 52).toFloat().dp)
                                            .height((abs(value) / range * 52).toFloat().dp)
                                            .testTag("ledger_bar_${kind}_${index + 1}")
                                            .background(color, if (value >= 0) RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)
                                                else RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp)))
                                    }
                                }
                            }
                            Text(months[index], fontSize = 9.sp, lineHeight = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}


/** Read-only category aggregation of the selected year's existing expense receipts. */
@Composable
private fun LedgerCategorySummary(receipts: List<LedgerEntry>) {
    val expenses = remember(receipts) {
        receipts.filterNot { it.income }.groupBy { it.category }
            .mapValues { (_, rows) -> rows.sumOf { it.amount } }.entries.sortedByDescending { it.value }
    }
    val total = expenses.sumOf { it.value }
    LedgerCard(Modifier.testTag("ledger_categories")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ausgaben nach Kategorie", fontSize = 15.sp, lineHeight = 19.sp,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text(LedgerPresentation.money(total), fontSize = 12.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
        if (expenses.isEmpty()) Text("Noch keine Ausgaben im ausgewählten Jahr", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        expenses.forEach { (category, value) ->
            Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val icon = when {
                    category.contains("instand", true) || category.contains("sanier", true) -> Icons.Outlined.Build
                    category.contains("fahrt", true) -> Icons.Outlined.DirectionsCar
                    category.contains("versicher", true) -> Icons.Outlined.Shield
                    else -> Icons.Outlined.Description
                }
                LedgerIcon(icon, MaterialTheme.colorScheme.onSurfaceVariant, 24.dp)
                Text(category, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.weight(1f).height(5.dp).background(MaterialTheme.colorScheme.outlineVariant, CircleShape)) {
                    val fraction = if (total > 0) (value / total).coerceIn(0.0, 1.0).toFloat() else 0f
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Ui2Tone.Danger.colors.content.copy(alpha = .75f), CircleShape))
                }
                Text(LedgerPresentation.money(value), fontSize = 12.sp, lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(if (total > 0 && value >= 0) "${(value / total * 100).toInt()} %" else "–",
                    fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false,
                    modifier = Modifier.widthIn(min = 28.dp))
            }
        }
    }
}
