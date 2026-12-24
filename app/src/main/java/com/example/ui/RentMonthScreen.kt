@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalStatusColors
import java.time.YearMonth

/** Eine Einheit im gewählten Monat, eindeutig über Immobilie und stabile Einheiten-ID. */
internal data class RentMonthUnit(val propertyId: String, val propertyName: String, val row: UnitMonthRow, val tenantChange: Boolean) {
    val key: String get() = "$propertyId:${row.unitId}"
}

internal class RentMonthState(
    val month: YearMonth, val units: List<RentMonthUnit>, /** Gedeckter Anteil je Monat, älteste zuerst; null ohne Miet-Soll. */ val history: List<Pair<YearMonth, Float?>>,
    val reviewCount: Int, val reviewAmount: Double
) {
    val summary = unitMonthSummary(units.map { it.row })
    /** Offene Beträge zuerst, danach unverändert die Reihenfolge der Einheiten. */
    val due = units.filter { it.row.expected > 0.01 || it.row.actual > 0.01 }.sortedByDescending { it.row.missing > 0.01 }
    val open = units.filter { it.row.state == UnitPaymentState.OPEN }.sortedByDescending { it.row.missing }
}

/** Zeigt eine Liste einspaltig oder auf breiten Tablets in zwei getrennt rollenden Spalten. */
@Composable
internal fun RentColumns(tag: String, leftState: LazyListState = rememberLazyListState(), rightState: LazyListState = rememberLazyListState(), left: LazyListScope.() -> Unit, right: LazyListScope.() -> Unit) {
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    val spacing = Arrangement.spacedBy(Ui2.spacing)
    val padding = PaddingValues(bottom = Ui2.screenPadding)
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = margin)) {
        if (usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag(tag), leftState, contentPadding = padding, verticalArrangement = spacing, content = left)
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("${tag}_right"), rightState, contentPadding = padding, verticalArrangement = spacing, content = right)
        } else LazyColumn(Modifier.fillMaxSize().testTag(tag), leftState, contentPadding = padding, verticalArrangement = spacing) { left(); right() }
    }
}

/** „Mieteingänge“ für einen Monat nach Vorlage. */
@Composable
internal fun RentMonthScreen(state: RentMonthState?, month: YearMonth, onMonth: (YearMonth) -> Unit, showProperty: Boolean, header: @Composable () -> Unit,
    onReview: () -> Unit, onOpenPayment: () -> Unit, onUnit: (RentMonthUnit) -> Unit) = RentColumns("rent_month",
    left = {
        item(key = "head") { header() }
        item(key = "month") { UnitMonthPicker(month, onMonth) }
        if (state != null) {
            item(key = "summary") { RentMonthSummary(state) }
            state.open.firstOrNull()?.let { first ->
                item(key = "open") {
                    RentNotice(if (state.open.size == 1) "${first.row.label} · ${unitMoney(first.row.missing)} offen"
                        else "${state.open.size} Einheiten · ${unitMoney(state.open.sumOf { it.row.missing })} offen", "Zahlung prüfen", "rent_month_open", onOpenPayment)
                }
            }
            if (state.reviewCount > 0) item(key = "review") {
                RentNotice("${unitMoney(state.reviewAmount)} in ${state.reviewCount} ungeklärten Zahlungen", "Zahlungen prüfen", "monthly_rent_review_payments", onReview)
            }
        }
    },
    right = {
        if (state != null) {
            if (state.due.isEmpty()) item(key = "empty") {
                Ui2Card(Modifier.testTag("rent_month_empty")) {
                    Ui2ListRow("Kein Miet-Soll in diesem Monat", subtitle = "Hinterlege Mietdaten bei deinen Wohneinheiten und ordne eingehende Zahlungen zu.",
                        icon = Icons.Outlined.HomeWork, tone = Ui2Tone.Neutral)
                }
            } else {
                item(key = "units") { Text("Einheiten", style = MaterialTheme.typography.titleMedium) }
                items(state.due, key = { it.key }) { unit -> RentMonthRow(unit, showProperty) { onUnit(unit) } }
            }
            item(key = "history") { RentHistory(state, onMonth) }
            item(key = "note") {
                Text("Erhalten = bestätigte Miet- und Nebenkosteneinnahmen aus Belegen und Bankzuordnungen. Verknüpfte Zahlungen zählen nur einmal; Kautionen zählen nicht als Mietzahlung.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    })

@Composable
private fun RentMonthSummary(state: RentMonthState) {
    val summary = state.summary
    val share = DashboardPresentation.rentShare(summary)
    Ui2Card(Modifier.testTag("rent_month_summary").semantics(mergeDescendants = true) {}) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RentRing(share, Modifier.size((92 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp))
            Column(Modifier.align(Alignment.CenterVertically)) {
                Text("Erhalten", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(unitMoney(summary.actual), style = MaterialTheme.typography.headlineMedium)
                Text("Erwartet ${unitMoney(summary.expected)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(summary.title, style = MaterialTheme.typography.titleSmall,
                    color = if (summary.due > 0 && summary.complete == summary.due) Ui2Tone.Success.colors.content else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun RentRing(share: Float?, modifier: Modifier) {
    val ring = LocalStatusColors.current.chartRing
    val track = if (share == null) MaterialTheme.colorScheme.surfaceVariant else Ui2Tone.Warning.colors.container
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = 11.dp.toPx(); val inset = Offset(width / 2, width / 2); val arc = Size(size.width - width, size.height - width)
            drawArc(track, 0f, 360f, false, inset, arc, style = Stroke(width))
            if (share != null && share > 0f) drawArc(ring, -90f, 360f * share, false, inset, arc, style = Stroke(width, cap = StrokeCap.Butt))
        }
        Text(share?.let(DashboardPresentation::percent) ?: "–", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun RentNotice(text: String, action: String, tag: String, onAction: () -> Unit) {
    val tone = Ui2Tone.Warning.colors
    Surface(Modifier.fillMaxWidth(), shape = Ui2.shape, color = tone.container, contentColor = tone.content) {
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.align(Alignment.CenterVertically).padding(end = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(20.dp)); Text(text, style = MaterialTheme.typography.titleSmall)
            }
            Ui2PrimaryButton(action, onAction, Modifier.testTag(tag))
        }
    }
}

@Composable
private fun RentMonthRow(unit: RentMonthUnit, showProperty: Boolean, onClick: () -> Unit) {
    val row = unit.row
    val (label, tone) = when {
        row.expected <= 0.01 -> "Kein Soll" to Ui2Tone.Neutral
        row.missing <= 0.01 -> "Vollständig" to Ui2Tone.Success
        row.state == UnitPaymentState.UPCOMING -> "Noch nicht fällig" to Ui2Tone.Neutral
        row.actual > 0.01 -> "Teilweise" to Ui2Tone.Warning
        else -> "Fehlt" to Ui2Tone.Danger
    }
    Ui2Card(Modifier.clip(Ui2.shape).clickable(onClickLabel = "Zahlungen im Jahr anzeigen", onClick = onClick).testTag("rent_month_${unit.key}")) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.label, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleSmall)
            Ui2Badge(label, tone)
        }
        Text(listOfNotNull(row.tenant.ifBlank { null }, unit.propertyName.takeIf { showProperty && it.isNotBlank() }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val share = if (row.expected > 0.01) ((row.expected - row.missing) / row.expected).coerceIn(0.0, 1.0).toFloat() else 0f
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(tone.colors.container)) {
            Box(Modifier.fillMaxWidth(share).fillMaxHeight().background(tone.colors.content))
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${unitMoney(row.actual)} von ${unitMoney(row.expected)}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            when {
                row.missing > 0.01 && row.state != UnitPaymentState.UPCOMING -> Text("Rückstand ${unitMoney(row.missing)}", style = MaterialTheme.typography.bodySmall, color = tone.colors.content)
                row.expected > 0.01 && row.actual - row.expected > 0.01 -> Text("Mehrzahlung ${unitMoney(row.actual - row.expected)}", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (unit.tenantChange) Text("Mieterwechsel in diesem Monat – Soll zeitanteilig berechnet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun RentHistory(state: RentMonthState, onMonth: (YearMonth) -> Unit) = Ui2Section("Verlauf 6 Monate", Modifier.testTag("rent_month_history")) {
    Text("${monthLabel(state.history.first().first)} – ${monthLabel(state.history.last().first)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
        state.history.forEach { (month, share) ->
            val text = share?.let(DashboardPresentation::percent) ?: "–"
            Column(Modifier.weight(1f).clickable(onClickLabel = "Monat anzeigen") { onMonth(month) }
                .semantics(mergeDescendants = true) { contentDescription = "${monthLabel(month)}: ${if (share == null) "kein Miet-Soll" else "$text bezahlt"}" }
                .testTag("rent_history_$month"), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight((share ?: 0f).coerceAtLeast(.03f)).clip(Ui2.controlShape)
                        .background(if (month == state.month) LocalStatusColors.current.chartRing else Ui2Tone.Success.colors.container))
                }
                Text(DashboardPresentation.shortMonth(month), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}
