package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.ManagedDocument
import com.example.ui.theme.ImmoPalette
import com.example.util.DateFormatUtils
import java.time.YearMonth

internal enum class UnitDetailTab(val label: String) { INFO("Übersicht"), HISTORY("Mieterverlauf"), DOCUMENTS("Dokumente") }

internal data class UnitMonthState(val month: YearMonth, val state: UnitPaymentState)

/** Zahlungsstand des laufenden Monats. Ohne Mietverhältnis steht stattdessen die letzte Mieterzahlung. */
internal data class UnitPaymentInfo(
    val month: YearMonth,
    val expected: Double,
    val actual: Double,
    val missing: Double,
    val state: UnitPaymentState,
    val lastPayment: String?,
    val lastPaymentDate: String?,
    val recentMonths: List<UnitMonthState>
)

internal class UnitDetailActions(
    val onBack: () -> Unit,
    val onEditUnit: () -> Unit,
    val onEditRental: () -> Unit,
    val onEditContact: () -> Unit,
    val onCall: () -> Unit,
    val onMail: () -> Unit,
    val onTenantChange: () -> Unit,
    val onStatus: () -> Unit,
    val onMonthlyCheck: () -> Unit,
    val onDocument: (ManagedDocument) -> Unit
)

/** Akte einer Einheit: Mieter, Miete, Zahlungen, Vertrag, Verlauf und Dokumente. */
@Composable
internal fun UnitDetailScreen(
    propertyName: String,
    facts: UnitProfile,
    payment: UnitPaymentInfo,
    history: List<UnitHistoryEntry>,
    documents: List<ManagedDocument>,
    documentChecks: List<Pair<String, Boolean>>,
    historyError: String?,
    actions: UnitDetailActions
) {
    var tab by rememberSaveable(facts.unitId) { mutableStateOf(UnitDetailTab.INFO) }
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    val top: @Composable ColumnScope.() -> Unit = {
        UnitHero(facts, actions)
        UnitActionTiles(facts.rented, actions)
        Ui2SegmentedControl(UnitDetailTab.entries.map { it.label }, tab.ordinal, { tab = UnitDetailTab.entries[it] },
            Modifier.testTag("unit_detail_tabs"))
        when (tab) {
            UnitDetailTab.INFO -> {
                if (facts.rented) UnitRentCard(facts, payment)
                UnitPaymentCard(facts, payment, actions.onMonthlyCheck)
            }
            UnitDetailTab.HISTORY -> UnitHistoryCard(history, actions.onTenantChange)
            UnitDetailTab.DOCUMENTS -> UnitDocumentsCards(facts, documents, documentChecks, actions.onDocument)
        }
    }
    val info: @Composable ColumnScope.() -> Unit = {
        if (facts.leaseId != null) UnitInfoCard("Kontakt", listOf("Telefon" to facts.phone.ifBlank { NOT_SET }, "E-Mail" to facts.email.ifBlank { NOT_SET })) {
            Ui2SecondaryButton("Kontakt bearbeiten", actions.onEditContact, Modifier.fillMaxWidth().testTag("unit_edit_contact"))
        }
        if (facts.rented) UnitInfoCard("Mietvertrag", unitContractFacts(facts, withPayment = false))
        UnitInfoCard("Wohnung", unitHomeFacts(facts)) {
            Ui2SecondaryButton("Status ändern", actions.onStatus, Modifier.fillMaxWidth().testTag("unit_change_status"))
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        Column(Modifier.fillMaxSize().padding(horizontal = margin)) {
            Ui2PageHeader(facts.title, propertyName, actions.onBack, "unit_detail_back")
            historyError?.let {
                Text(it, Modifier.testTag("unit_history_read_error").padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            LazyColumn(Modifier.fillMaxSize().testTag("unit_detail_list"), contentPadding = PaddingValues(top = 4.dp, bottom = Ui2.screenPadding)) {
                item {
                    if (twoColumns) Ui2Columns(top, info)
                    else Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                        top()
                        if (tab == UnitDetailTab.INFO) info()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnitHero(facts: UnitProfile, actions: UnitDetailActions) {
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(unitHeroBrush).padding(16.dp).testTag("unit_hero"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(Modifier.size(48.dp), shape = CircleShape, color = Color.White, contentColor = ImmoPalette.OnBlueContainer) {
                Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    if (facts.rented && LocalDensity.current.fontScale <= 1.3f)
                        Text(tenantInitials(facts.tenant), style = MaterialTheme.typography.titleMedium)
                    else Icon(Icons.Outlined.Person, null)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(if (facts.rented) "Aktueller Mieter" else "Mietverhältnis", style = MaterialTheme.typography.bodySmall, color = Color.White)
                Text(facts.tenant, style = MaterialTheme.typography.titleLarge, color = Color.White)
            }
            if (facts.phone.isNotBlank()) HeroIcon(Icons.Outlined.Call, "Mieter anrufen", "unit_call", actions.onCall)
            if (facts.email.isNotBlank()) HeroIcon(Icons.Outlined.Email, "E-Mail an Mieter schreiben", "unit_mail", actions.onMail)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Dieselben Angaben stehen darunter ausführlich; die Marken werden als ein Hinweis vorgelesen.
            unitHeroFacts(facts).forEach { text ->
                Surface(Modifier.clearAndSetSemantics { contentDescription = "Kurzangabe $text" }, shape = MaterialTheme.shapes.small,
                    color = Color.White.copy(alpha = .18f), contentColor = Color.White) {
                    Text(text, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
            // „Vermietet“ ist der Normalfall und steht unten bei der Wohnung; alles andere fällt hier auf.
            if (facts.status.isNotBlank() && facts.status != UNIT_STATUS_RENTED)
                Surface(Modifier.testTag("unit_status"), shape = MaterialTheme.shapes.small, color = Color.White,
                    contentColor = ImmoPalette.OnBlueContainer) {
                    Text(facts.status, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                }
        }
    }
}

@Composable
private fun HeroIcon(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) =
    IconButton(onClick, Modifier.testTag(tag), colors = IconButtonDefaults.iconButtonColors(Color.White.copy(alpha = .18f), Color.White)) { Icon(icon, label) }

private class UnitTile(val label: String, val icon: ImageVector, val tag: String, val onClick: () -> Unit)

@Composable
private fun UnitActionTiles(rented: Boolean, actions: UnitDetailActions) {
    val tiles = listOf(
        UnitTile("Einheit bearbeiten", Icons.Outlined.Edit, "unit_edit", actions.onEditUnit),
        UnitTile("Mietdaten bearbeiten", Icons.Outlined.Payments, "unit_edit_rental", actions.onEditRental),
        UnitTile(if (rented) "Mieterwechsel" else "Neu vermieten", Icons.Outlined.SwapHoriz, "unit_tenant_change", actions.onTenantChange)
    )
    UnitEqualRow(tiles) { tile, modifier ->
        Surface(tile.onClick, modifier.testTag(tile.tag), shape = Ui2.shape, color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val tone = Ui2Tone.Info.colors
                Surface(shape = Ui2.iconShape, color = tone.container, contentColor = tone.content) {
                    Icon(tile.icon, null, Modifier.padding(7.dp).size(18.dp))
                }
                Text(tile.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnitRentCard(facts: UnitProfile, payment: UnitPaymentInfo) {
    val parts = listOf(
        Triple("Kaltmiete", facts.coldRent, MaterialTheme.colorScheme.primary),
        Triple("Nebenkosten", facts.utilities, ImmoPalette.Orange),
        Triple("Sonstiges", facts.other, MaterialTheme.colorScheme.tertiary)
    ).filter { it.second.isFinite() && it.second > 0.0 }
    Ui2Card(Modifier.testTag("unit_rent")) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Miete", Modifier.padding(end = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            when (payment.state) {
                UnitPaymentState.PAID -> Ui2Badge("Bezahlt", Ui2Tone.Success, Modifier.align(Alignment.CenterVertically))
                UnitPaymentState.OPEN -> Ui2Badge("${unitMoney(payment.missing)} offen", Ui2Tone.Warning, Modifier.align(Alignment.CenterVertically))
                else -> Unit
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(unitMoney(facts.totalRent), style = MaterialTheme.typography.headlineMedium)
            Text("Gesamtmiete pro Monat", Modifier.align(Alignment.Bottom).padding(bottom = 4.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (parts.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                parts.forEach { (_, amount, color) -> Box(Modifier.weight(amount.toFloat().coerceAtLeast(Float.MIN_VALUE)).fillMaxHeight().background(color)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                parts.forEach { (label, amount, color) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(10.dp).clip(MaterialTheme.shapes.extraSmall).background(color))
                        Text(label, style = MaterialTheme.typography.bodySmall)
                        Text(unitMoney(amount), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Column {
            (listOfNotNull(facts.coldRentPerSquareMeter?.let { "Kaltmiete je m²" to unitMoney(it) }) + unitPaymentFacts(facts))
                .forEach { (label, value) -> Ui2RowDivider(); Ui2FactRow(label, value) }
        }
    }
}

@Composable
private fun UnitPaymentCard(facts: UnitProfile, payment: UnitPaymentInfo, onCheck: () -> Unit) {
    val month = monthLabel(payment.month)
    val open = payment.state == UnitPaymentState.OPEN
    if (open) Ui2PrimaryButton("Zahlung prüfen · ${unitMoney(payment.missing)} offen", onCheck,
        Modifier.fillMaxWidth().testTag("unit_check_payment"), icon = Icons.Default.Check)
    Ui2Card {
        Text("Zahlungen", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            payment.recentMonths.forEach { (value, state) ->
                val tone = state.tone().colors
                val (symbol, meaning) = when (state) {
                    UnitPaymentState.PAID -> Icons.Default.Check to "bezahlt"
                    UnitPaymentState.OPEN -> Icons.Default.PriorityHigh to "offen"
                    else -> Icons.Default.Remove to "kein Soll"
                }
                Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = "${monthLabel(value)}: $meaning" },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = tone.container, contentColor = tone.content) {
                        Icon(symbol, null, Modifier.padding(vertical = 5.dp).size(16.dp))
                    }
                    Text(shortMonthLabel(value), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Column(Modifier.testTag("unit_payment_status")) {
            Text(month, Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
            if (facts.rented) Ui2FactRow("Ist bestätigt", unitMoney(payment.actual))
            else {
                Ui2FactRow("Letzte Mieterzahlung", payment.lastPayment ?: "–")
                Text(payment.lastPaymentDate?.let { "am $it" } ?: "keine Zahlung", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Ui2RowDivider()
            Ui2FactRow("Offener Betrag", unitMoney(payment.missing))
            Ui2RowDivider()
            Ui2FactRow("Status", when (payment.state) {
                UnitPaymentState.OPEN -> "Offen"
                UnitPaymentState.PAID -> "Bezahlt"
                else -> "Kein Soll"
            })
        }
        if (!open) Ui2SecondaryButton("Monatscheck", onCheck, Modifier.fillMaxWidth().testTag("unit_check_payment"))
    }
}

@Composable
private fun UnitHistoryCard(history: List<UnitHistoryEntry>, onEdit: () -> Unit) {
    Ui2Card(Modifier.testTag("unit_history")) {
        Text("Mieterverlauf", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        if (history.isEmpty()) Text("Noch keine Mietverhältnisse gespeichert.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        history.forEachIndexed { index, entry ->
            if (index > 0) Ui2RowDivider()
            when (entry) {
                is UnitHistoryEntry.Vacancy -> UnitHistoryRow("–", Ui2Tone.Warning, "Leerstand",
                    "${DateFormatUtils.format(entry.from)} – ${entry.to?.let(DateFormatUtils::format) ?: "heute"}", listOf(entry.length))
                is UnitHistoryEntry.Lease -> with(entry.period) {
                    UnitHistoryRow(
                        tenantInitials(tenantName), if (active) Ui2Tone.Info else Ui2Tone.Neutral, tenantName.ifBlank { "Mieter ohne Namen" },
                        "${DateFormatUtils.safeFormat(startDate).ifBlank { "Start unbekannt" }} – ${DateFormatUtils.safeFormat(endDate).ifBlank { "heute" }}",
                        listOf("Kalt ${unitMoney(kaltmiete)} · NK ${unitMoney(nebenkosten)} · Sonstiges ${unitMoney(sonstige)}",
                            "Monatliches Soll ${unitMoney(monatSoll)}")
                    )
                }
            }
        }
        Ui2SecondaryButton("Mieterwechsel / Verlauf bearbeiten", onEdit, Modifier.fillMaxWidth().testTag("unit_history_edit"))
    }
}

@Composable
private fun UnitHistoryRow(initials: String, tone: Ui2Tone, title: String, period: String, lines: List<String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = CircleShape, color = tone.colors.container, contentColor = tone.colors.content) {
            Box(Modifier.defaultMinSize(40.dp, 40.dp).padding(4.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                Text(initials, style = MaterialTheme.typography.labelLarge)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            (listOf(period) + lines).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnitDocumentsCards(
    facts: UnitProfile, documents: List<ManagedDocument>, checks: List<Pair<String, Boolean>>, onOpen: (ManagedDocument) -> Unit
) {
    Ui2Card(Modifier.testTag("unit_documents")) {
        Text("Dateien zu ${facts.title}", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        if (documents.isEmpty()) Text("Noch keine Dokumente dieser Wohneinheit.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        documents.forEachIndexed { index, document ->
            if (index > 0) Ui2RowDivider()
            Ui2ListRow(document.title.ifBlank { document.originalFilename }.ifBlank { documentTypeLabel(document) },
                Modifier.testTag("unit_document_${document.documentId}"),
                subtitle = listOf(documentTypeLabel(document), DateFormatUtils.safeFormat(document.documentDate))
                    .filter { it.isNotBlank() }.joinToString(" · "),
                icon = Icons.Outlined.Description, onClick = { onOpen(document) })
        }
    }
    if (facts.rented) Ui2Card(Modifier.testTag("unit_document_checks")) {
        Text("Vollständigkeit", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Column {
            checks.forEachIndexed { index, (label, present) ->
                if (index > 0) Ui2RowDivider()
                FlowRow(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium)
                    if (present) Ui2Badge("vorhanden", Ui2Tone.Success) else Ui2Badge("nicht gefunden", Ui2Tone.Neutral)
                }
            }
        }
    }
}
