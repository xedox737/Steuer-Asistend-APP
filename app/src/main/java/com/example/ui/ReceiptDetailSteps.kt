package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.app.belege.BelegDatevFreigabe
import com.example.app.belege.DatevStand
import com.example.app.belege.OffenerSchritt
import com.example.data.Receipt
import com.example.data.BookingRecord

/** Was noch fehlt, ganz oben. Auswahl und Freigabe klappen direkt unter dem Schritt auf; Erledigtes verschwindet. */
@Composable
internal fun ReceiptOpenSteps(
    steps: List<OffenerSchritt>, onReview: () -> Unit,
    category: @Composable (close: () -> Unit) -> Unit, bank: @Composable (close: () -> Unit) -> Unit, datev: @Composable (close: () -> Unit) -> Unit
) {
    if (steps.isEmpty()) return
    val warning = Ui2Tone.Warning.colors
    Surface(Modifier.fillMaxWidth().testTag("receipt_open_steps"), shape = Ui2.shape, color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface, border = BorderStroke(1.dp, warning.content.copy(alpha = .4f))) {
        Column(Modifier.padding(Ui2.padding), Arrangement.spacedBy(Ui2.spacing)) {
            Text(if (steps.size == 1) "Noch eine Sache offen" else "Noch ${steps.size} Dinge offen", Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleSmall, color = warning.content)
            steps.forEachIndexed { index, step ->
                key(step) {
                    if (index > 0) Ui2RowDivider()
                    val number = index + 1
                    when (step) {
                        OffenerSchritt.KATEGORIE -> ReceiptStep(number, "Kategorie auswählen", "Fehlt noch", "receipt_step_category", content = category)
                        OffenerSchritt.BANKBUCHUNG -> ReceiptStep(number, "Bankbuchung zuordnen", "Noch keine Buchung zugeordnet", "receipt_bank_assign", content = bank)
                        OffenerSchritt.BESTAETIGEN -> ReceiptStep(number, "Angaben bestätigen", "Kurz ansehen, ob alles stimmt", "receipt_review_open", onClick = onReview)
                        OffenerSchritt.DATEV -> {
                            ReceiptStep(number, "Für DATEV freigeben", if (OffenerSchritt.KATEGORIE in steps) "Nach der Kategorie möglich" else "Buchung ansehen und freigeben",
                                "receipt_step_datev", enabled = OffenerSchritt.KATEGORIE !in steps, content = datev)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReceiptStep(number: Int, title: String, subtitle: String, tag: String, enabled: Boolean = true, onClick: (() -> Unit)? = null,
    content: (@Composable (close: () -> Unit) -> Unit)? = null) {
    val menu = rememberUi2Menu()
    val target = remember { BringIntoViewRequester() }
    var size by remember { mutableIntStateOf(0) }
    LaunchedEffect(menu.open, size) { if (menu.open && size > 0) target.bringIntoView() }
    val tone = Ui2Tone.Warning.colors
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else .6f).clickable(enabled, role = Role.Button, onClick = onClick ?: menu::toggle).testTag(tag)
        .then(if (content != null) Modifier.semantics { stateDescription = if (menu.open) "Aufgeklappt" else "Zugeklappt" } else Modifier)
        .heightIn(min = Ui2.rowMinHeight), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Surface(Modifier.sizeIn(minWidth = Ui2.iconTileSize, minHeight = Ui2.iconTileSize), shape = Ui2.iconShape, color = tone.container, contentColor = tone.content) {
            Box(contentAlignment = Alignment.Center) { Text("$number", style = MaterialTheme.typography.titleSmall) }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(if (content == null) Icons.AutoMirrored.Filled.KeyboardArrowRight else if (menu.open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (content != null && menu.open) Box(Modifier.bringIntoViewRequester(target).onSizeChanged { size = it.height }) { content(menu::close) }
}

/** Erst die Hauptkategorie, danach die Unterkategorie; der zweite Tipp speichert. */
@Composable
internal fun ReceiptCategoryChoices(onSelect: (main: String, sub: String) -> Unit) {
    var main by remember { mutableStateOf<String?>(null) }
    val chosen = main
    if (chosen == null) Ui2ChoiceList(ReceiptCategories.mainCategories.map { Ui2Option(it, it, Ui2MenuIcons.category) }, null, "receipt_step_category") { category ->
        if (ReceiptCategories.subCategoriesMap[category].isNullOrEmpty()) onSelect(category, "") else main = category
    } else Column {
        Text(chosen, style = MaterialTheme.typography.titleSmall)
        TextButton({ main = null }, Modifier.testTag("receipt_step_category_back")) { Text("Andere Hauptkategorie") }
        Ui2ChoiceList(ReceiptCategories.subCategoriesMap.getValue(chosen).map { Ui2Option(it, it, Ui2MenuIcons.category) }, null, "receipt_step_subcategory") { onSelect(chosen, it) }
    }
}

/** Buchungen, die mit der Freigabe in den DATEV-Export kommen. */
@Composable
internal fun ReceiptDatevRelease(receipt: Receipt, rows: List<BookingRecord>, onRelease: (Receipt) -> Unit) {
    var error by remember(receipt) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().testTag("receipt_datev_release"), Arrangement.spacedBy(Ui2.spacing)) {
        if (receipt.pruefstatus == "ZU_PRUEFEN") Text("Bitte prüfe die Buchung noch einmal.", style = MaterialTheme.typography.bodySmall, color = Ui2Tone.Warning.colors.content)
        ReceiptDatevRows(receipt, rows)
        Ui2PrimaryButton("Für DATEV freigeben", {
            BelegDatevFreigabe.freigeben(receipt, rows).onSuccess(onRelease).onFailure { error = it.message ?: BelegDatevFreigabe.NICHT_MOEGLICH }
        }, Modifier.fillMaxWidth().testTag("receipt_datev_confirm"), icon = Icons.Default.Check)
        error?.let { Text(it, Modifier.testTag("receipt_datev_error"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        Text("Erst danach kommt der Beleg in den DATEV-Export.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ReceiptDatevRows(receipt: Receipt, rows: List<BookingRecord>) = rows.forEach { row ->
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background, Ui2.controlShape).padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(row.beschreibung.trim().trimEnd(':').ifBlank { receipt.aussteller }, style = MaterialTheme.typography.titleSmall)
            Text(listOf(row.hauptkategorie, row.wohneinheitId.ifBlank { "Gesamtobjekt" }, "Konto ${row.sachkonto}").filter { it.isNotBlank() }.distinct().joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Die Zeilen tragen nur den Betrag ohne Vorzeichen; eine Gutschrift soll trotzdem als solche zu erkennen sein.
        Text(NumberFormatter.format(if (receipt.bruttobetrag < 0) -kotlin.math.abs(row.bruttobetrag) else row.bruttobetrag), style = MaterialTheme.typography.titleSmall)
    }
}

/** „Mehr“: Angaben, die sonst nirgends auf der Seite stehen, und der Stand der DATEV-Freigabe. */
@Composable
internal fun ReceiptMoreData(receipt: Receipt, stand: DatevStand, rows: List<BookingRecord>) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Ui2.spacing)) {
    if (receipt.beschreibung.isNotBlank()) Ui2FactRow("Beschreibung", receipt.beschreibung)
    if (receipt.uhrzeit.isNotBlank()) Ui2FactRow("Uhrzeit", "${receipt.uhrzeit} Uhr")
    if (receipt.mieter.isNotBlank()) Ui2FactRow("Mieter / Zahler", receipt.mieter)
    if (receipt.isEigenleistungSanierung) Ui2FactRow("Eigenleistung", "Ja, Sanierung")
    Text("DATEV-Freigabe: ${stand.text}", Modifier.testTag("receipt_approval_status"), style = MaterialTheme.typography.bodyMedium)
    if (stand == DatevStand.FREIGEGEBEN) ReceiptDatevRows(receipt, rows)
}
