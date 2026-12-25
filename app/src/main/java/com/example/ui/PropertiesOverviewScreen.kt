package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import com.example.data.PropertyMetadata
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Kurzbeschreibung der Belegung, z. B. „8 Einheiten · 1 frei“. */
internal fun propertyOccupancyLabel(units: List<WohneinheitStatus>): String {
    if (units.isEmpty()) return "Keine Einheiten"
    val count = if (units.size == 1) "1 Einheit" else "${units.size} Einheiten"
    val vacant = units.count { it.status == "Leerstand" }
    val renovating = units.count { it.status == "Renovierung" }
    val other = units.count { !unitIsLet(it.status) } - vacant - renovating
    val open = listOfNotNull(
        "$vacant frei".takeIf { vacant > 0 },
        "$renovating in Renovierung".takeIf { renovating > 0 },
        "$other nicht vermietet".takeIf { other > 0 }
    )
    return (listOf(count) + open.ifEmpty { listOf("vermietet") }).joinToString(" · ")
}

/** Immobilienübersicht nach Vorlage: Aktiv/Archiv, Karten mit Mietstand des Monats, „Immobilie hinzufügen“. */
@Composable
internal fun PropertiesOverviewScreen(
    properties: List<PropertyMetadata>,
    unitsOf: (PropertyMetadata) -> List<WohneinheitStatus>,
    summaryOf: (PropertyMetadata, List<WohneinheitStatus>, YearMonth) -> PropertyManagerSummary,
    onOpen: (PropertyMetadata) -> Unit,
    onReactivate: (PropertyMetadata) -> Unit,
    onAdd: () -> Unit,
    onUtilities: (() -> Unit)? = null
) {
    var showArchive by rememberSaveable { mutableStateOf(false) }
    val (archived, active) = properties.partition { it.status == IMMOBILIE_ARCHIVIERT }
    val shown = if (showArchive) archived else active
    val month = YearMonth.now()
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet
        else Ui2.screenPadding

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        val halfWidth = if (twoColumns) Modifier.fillMaxWidth(.5f).padding(end = 8.dp) else Modifier.fillMaxWidth()
        val fullLine: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan =
            { GridItemSpan(maxLineSpan) }
        LazyVerticalGrid(
            GridCells.Fixed(if (twoColumns) 2 else 1),
            Modifier.fillMaxSize().testTag("properties_overview"),
            contentPadding = PaddingValues(start = margin, end = margin, bottom = Ui2.screenPadding),
            verticalArrangement = Arrangement.spacedBy(if (twoColumns) 12.dp else Ui2.spacing),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(span = fullLine) {
                Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                    Text("Immobilien", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground)
                }
            }
            item(span = fullLine) {
                // Die Box hebt die feste Zeilenbreite des Rasters auf, damit die halbe Breite wirkt.
                Box {
                    Ui2SegmentedControl(
                        listOf("Aktiv (${active.size})", "Archiv (${archived.size})"),
                        selected = if (showArchive) 1 else 0,
                        onSelect = { showArchive = it == 1 },
                        modifier = halfWidth.testTag("properties_filter")
                    )
                }
            }
            if (shown.isEmpty()) item(span = fullLine) {
                Text(if (showArchive) "Keine archivierten Immobilien." else "Noch keine Immobilie vorhanden.",
                    Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(shown, key = { it.propertyId }) { property ->
                val units = unitsOf(property)
                if (showArchive) ArchivedPropertyCard(property, units) { onReactivate(property) }
                else PropertyOverviewCard(property, units, summaryOf(property, units, month), month) { onOpen(property) }
            }
            if (!showArchive && onUtilities != null) item(span = fullLine) {
                Ui2Card(Modifier.fillMaxWidth()) {
                    Ui2ListRow("Nebenkostenabrechnung", Modifier.testTag("open_utility_statement"), "Jahresabrechnung je Einheit",
                        Icons.Outlined.Description, onClick = onUtilities)
                }
            }
            if (!showArchive) item(span = fullLine) {
                Box {
                    Ui2PrimaryButton("Immobilie hinzufügen", onAdd, halfWidth.testTag("add_property_button"),
                        icon = Icons.Default.Add)
                }
            }
        }
    }
}

@Composable
private fun PropertyCardSurface(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) { Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content) }
}

@Composable
private fun PropertyHeadline(property: PropertyMetadata, units: List<WohneinheitStatus>, chevron: Boolean) {
    Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(property.name, style = MaterialTheme.typography.titleMedium, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(propertyOccupancyLabel(units), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (property.adresse.isNotBlank()) Text(property.adresse, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PropertyOverviewCard(
    property: PropertyMetadata,
    units: List<WohneinheitStatus>,
    summary: PropertyManagerSummary,
    month: YearMonth,
    onClick: () -> Unit
) {
    PropertyCardSurface(
        Modifier.clickable(role = Role.Button, onClickLabel = "Immobilie öffnen", onClick = onClick)
            .testTag("property_card_${property.propertyId}")
    ) {
        if (LocalDarstellung.current.immobilienbilder) PropertyCoverImage(property, Modifier.fillMaxWidth().height(112.dp))
        PropertyHeadline(property, units, chevron = true)
        Text("Miete " + month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.GERMAN)),
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        PropertyRentTiles(summary)
    }
}

/** Soll, Erhalten, Offen nebeneinander; bei großer Schrift oder wenig Platz untereinander, damit kein Betrag abgeschnitten wird. */
@Composable
private fun PropertyRentTiles(summary: PropertyManagerSummary) {
    val open = (if (summary.outstandingRent > 0) Ui2Tone.Warning else Ui2Tone.Success).colors
    val plain = MaterialTheme.colorScheme.background
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val values = listOf(summary.expectedRent, summary.actualRent, summary.outstandingRent).map(NumberFormatter::format)
    BoxWithConstraints {
        val charsPerTile = values.maxOf { it.length }
        // 15-sp-Ziffern sind knapp 9 dp breit, dazu 16 dp Innenabstand.
        val sideBySide = (maxWidth.value - 12f) / 3f >= charsPerTile * 8.6f * LocalDensity.current.fontScale + 16f
        val tile: @Composable (Int, Modifier) -> Unit = { index, modifier ->
            val isOpen = index == 2
            PropertyRentTile(
                listOf("Soll", "Erhalten", "Offen")[index], values[index],
                if (isOpen) open.container else plain, if (isOpen) open.content else muted,
                if (isOpen) open.content else ink, sideBySide,
                if (isOpen) modifier.testTag("property_outstanding") else modifier
            )
        }
        if (sideBySide) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(3) { tile(it, Modifier.weight(1f)) }
        } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(3) { tile(it, Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun PropertyRentTile(
    label: String, value: String, background: Color, labelColor: Color, valueColor: Color,
    stacked: Boolean, modifier: Modifier
) {
    val content: @Composable () -> Unit = {
        Text(label, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold, color = labelColor)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = valueColor)
    }
    Surface(modifier, shape = RoundedCornerShape(10.dp), color = background) {
        if (stacked) Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) { content() }
        else @OptIn(ExperimentalLayoutApi::class) FlowRow(Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween) { content() }
    }
}

/**
 * Archivierte Immobilien lassen sich erst nach dem Reaktivieren öffnen: Die Detailseiten arbeiten mit der
 * ausgewählten aktiven Immobilie und würden sonst Einheiten eines anderen Objekts zeigen.
 */
@Composable
private fun ArchivedPropertyCard(property: PropertyMetadata, units: List<WohneinheitStatus>, onReactivate: () -> Unit) {
    PropertyCardSurface(Modifier.testTag("archived_property_${property.propertyId}")) {
        if (LocalDarstellung.current.immobilienbilder) PropertyCoverImage(property, Modifier.fillMaxWidth().height(112.dp))
        PropertyHeadline(property, units, chevron = false)
        Text("Alle Belege, Unterlagen und Buchungen sind weiterhin gespeichert.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Ui2SecondaryButton("Wieder aktivieren", onReactivate,
            Modifier.fillMaxWidth().testTag("reactivate_property_${property.propertyId}"))
    }
}
