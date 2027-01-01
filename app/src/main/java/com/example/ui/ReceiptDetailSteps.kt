package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
    Ui2OpenSteps(steps, "receipt_open_steps") { number, step ->
        when (step) {
            OffenerSchritt.KATEGORIE -> Ui2Step(number, "Kategorie auswählen", "Fehlt noch", "receipt_step_category", content = category)
            OffenerSchritt.BANKBUCHUNG -> Ui2Step(number, "Bankbuchung zuordnen", "Noch keine Buchung zugeordnet", "receipt_bank_assign", content = bank)
            OffenerSchritt.BESTAETIGEN -> Ui2Step(number, "Angaben bestätigen", "Kurz ansehen, ob alles stimmt", "receipt_review_open", onClick = onReview)
            OffenerSchritt.DATEV -> Ui2Step(number, "Für DATEV freigeben", if (OffenerSchritt.KATEGORIE in steps) "Nach der Kategorie möglich" else "Buchung ansehen und freigeben",
                "receipt_step_datev", enabled = OffenerSchritt.KATEGORIE !in steps, content = datev)
        }
    }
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
