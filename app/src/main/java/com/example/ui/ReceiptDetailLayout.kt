package com.example.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.app.belege.OffenerSchritt
import com.example.data.BankReceiptLink
import com.example.data.BankTransaction
import com.example.data.Receipt
import com.example.data.ReceiptItem

/**
 * Belegdetails nach Vorlage: Kopf mit Betrag, großer Beleg, Aktionen, Angaben und Bankbuchungen.
 * Ohne [onBack] steht die Seite neben der Liste und hat keinen Zurück-Pfeil. [openSteps] steht ganz oben und nennt nur, was noch fehlt.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReceiptDetailLayout(
    receipt: Receipt,
    propertyName: String,
    entries: List<Pair<BankReceiptLink, BankTransaction>>,
    bitmap: Bitmap?,
    loading: Boolean = false,
    previewMessage: String = "Keine Vorschau verfügbar",
    message: String? = null,
    fileIndex: Int = 0,
    fileCount: Int = 1,
    editing: Boolean,
    onEditingChange: (Boolean) -> Unit,
    onFileChange: (Int) -> Unit = {},
    onBack: (() -> Unit)?,
    onReview: () -> Unit = {},
    onShare: () -> Unit,
    onFullScreen: () -> Unit,
    onDownload: () -> Unit,
    onReplace: () -> Unit,
    onDelete: () -> Unit,
    onUnlink: (BankReceiptLink, BankTransaction) -> Unit,
    editor: @Composable (() -> Unit) -> Unit,
    bankPicker: @Composable (close: () -> Unit) -> Unit = {},
    renovation: @Composable () -> Unit = {},
    openSteps: List<OffenerSchritt> = emptyList(),
    categoryPicker: @Composable (close: () -> Unit) -> Unit = {},
    datevRelease: @Composable (close: () -> Unit) -> Unit = {},
    bankWarnings: List<String> = emptyList(),
    notice: @Composable () -> Unit = {},
    documentCheck: @Composable () -> Unit = {},
    knowledge: @Composable () -> Unit = {},
    additionalData: @Composable () -> Unit
) {
    var additionalExpanded by remember(receipt.id) { mutableStateOf(false) }
    var checkingDocument by remember(receipt.id) { mutableStateOf(false) }
    BackHandler(enabled = editing) { onEditingChange(false) }
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    // Der Editor beginnt oben; danach steht die Seite wieder an der vorherigen Stelle.
    val detailScroll = rememberScrollState()
    val edit = { onEditingChange(true) }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("receipt_detail_screen")) {
        val content = maxWidth - margin * 2
        val twoColumns = content.value >= 600f * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val page = Modifier.fillMaxSize()
        val padding = Modifier.padding(start = margin, end = margin, bottom = Ui2.screenPadding)
        if (editing) Column(page.verticalScroll(rememberScrollState()).then(padding), Arrangement.spacedBy(Ui2.spacing)) {
            Ui2PageHeader("Beleg bearbeiten", receipt.getEffectiveDisplayId(), { onEditingChange(false) }, "receipt_detail_back")
            Ui2Card { editor { onEditingChange(false) } }
        } else Column(page.testTag("receipt_detail_scroll").verticalScroll(detailScroll).then(padding), Arrangement.spacedBy(Ui2.spacing)) {
            val trash = @Composable { Ui2IconButton(Icons.Outlined.DeleteOutline, "Beleg löschen", Modifier.testTag("receipt_detail_delete"), onClick = onDelete) }
            if (onBack != null) Ui2PageHeader("Belegdetails", "Beleg und Zuordnung", onBack, "receipt_detail_back") { trash() }
            else Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Belegdetails", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                trash()
            }
            ReceiptHero(receipt)
            val steps = @Composable { notice(); ReceiptOpenSteps(openSteps, onReview, categoryPicker, bankPicker, datevRelease) }
            val document: @Composable ColumnScope.() -> Unit = {
                // Ohne Belegbild bleibt nur Platz für den Hinweis.
                val height = if (bitmap == null && !loading) Modifier.heightIn(min = 120.dp) else if (twoColumns) Modifier.height(420.dp) else Modifier.height(230.dp)
                ReceiptPhoto(bitmap, loading, previewMessage, height, onFullScreen) { checkingDocument = !checkingDocument }
                // Suche nach dem Original und technische Angaben braucht nur, wer das Dokument nicht sehen kann.
                if (checkingDocument && bitmap == null && !loading) Ui2Card { documentCheck() }
                if (fileCount > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ onFileChange(fileIndex - 1) }, enabled = fileIndex > 0) { Text("Vorherige") }
                    Text("Datei ${fileIndex + 1}/$fileCount", style = MaterialTheme.typography.bodySmall)
                    TextButton({ onFileChange(fileIndex + 1) }, enabled = fileIndex < fileCount - 1) { Text("Nächste") }
                }
                ReceiptQuickActions(pdf = bitmap != null, edit, onShare, onDownload, onReplace)
                message?.let { Text(it, Modifier.testTag("receipt_detail_message"), style = MaterialTheme.typography.bodyMedium) }
            }
            val facts: @Composable ColumnScope.() -> Unit = {
                ReceiptFacts(receipt, propertyName, OffenerSchritt.KATEGORIE in openSteps, edit)
                knowledge()
                ReceiptBankCard(receipt.id, entries, bankWarnings, OffenerSchritt.BANKBUCHUNG !in openSteps, bankPicker, onUnlink)
                receipt.getPositionenList().let { if (it.isNotEmpty()) ReceiptItemsCard(it) }
                Ui2Card {
                    renovation()
                    ReceiptExpandRow("Mehr", "Beschreibung und DATEV-Stand", Icons.Outlined.Info, Ui2Tone.Neutral, additionalExpanded,
                        Modifier.testTag("receipt_more_data")) { additionalExpanded = !additionalExpanded }
                    if (additionalExpanded) additionalData()
                }
            }
            if (twoColumns) Ui2Columns(document) { steps(); facts() } else { steps(); document(); facts() }
        }
    }
}

@Composable
private fun ReceiptHero(receipt: Receipt) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(unitHeroBrush).padding(16.dp).testTag("receipt_detail_hero"),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically
) {
    val large = LocalDensity.current.fontScale > 1.3f
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(receiptDisplayDate(receipt.datum), style = MaterialTheme.typography.bodySmall, color = Color.White)
            Text(receipt.getEffectiveDisplayId(), style = MaterialTheme.typography.bodySmall, color = Color.White)
        }
        Text(receipt.aussteller.ifBlank { "Unbekannter Aussteller" }, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = Color.White)
        Text(NumberFormatter.format(receipt.bruttobetrag), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
        if (large) ReceiptReviewBadge(receipt)
    }
    if (!large) ReceiptReviewBadge(receipt)
}

/** Der Beleg selbst, groß genug zum Lesen der wichtigsten Angaben; ein Tipp öffnet das Vollbild. */
@Composable
private fun ReceiptPhoto(bitmap: Bitmap?, loading: Boolean, previewMessage: String, modifier: Modifier, onFullScreen: () -> Unit, onCheckDocument: () -> Unit) =
    Surface(modifier.fillMaxWidth().testTag("receipt_detail_photo"), shape = Ui2.shape, color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Box(contentAlignment = Alignment.Center) {
            when {
                bitmap != null -> {
                    Image(bitmap.asImageBitmap(), "Belegvorschau, erste Seite",
                        Modifier.fillMaxSize().clickable(onClickLabel = "Vollbild öffnen", onClick = onFullScreen).padding(10.dp), contentScale = ContentScale.Fit)
                    Surface(onFullScreen, Modifier.align(Alignment.TopEnd).padding(6.dp).testTag("receipt_detail_full"), shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            Icon(Icons.Default.Fullscreen, null, Modifier.size(18.dp)); Text("Vollbild", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                loading -> CircularProgressIndicator()
                else -> Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(previewMessage, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    TextButton(onCheckDocument) { Text("Dokument prüfen") }
                }
            }
        }
    }

@Composable
private fun ReceiptQuickActions(pdf: Boolean, onEdit: () -> Unit, onShare: () -> Unit, onDownload: () -> Unit, onReplace: () -> Unit) = Ui2QuickActions(listOf(
    Ui2QuickAction("Bearbeiten", "Beleg bearbeiten", Icons.Outlined.Edit, "edit_receipt_button", onClick = onEdit),
    Ui2QuickAction("Teilen", "Beleg teilen", Icons.Outlined.Share, "receipt_detail_share", onClick = onShare),
    Ui2QuickAction("PDF", "Als PDF speichern", Icons.Outlined.PictureAsPdf, "receipt_detail_pdf", enabled = pdf, onClick = onDownload),
    Ui2QuickAction("Ersetzen", "Beleg ersetzen", Icons.Outlined.Autorenew, "receipt_detail_replace", onClick = onReplace)
))

/** Angaben als Kacheln; ein Tipp öffnet das Formular. */
@Composable
private fun ReceiptFacts(receipt: Receipt, propertyName: String, categoryMissing: Boolean, onEdit: () -> Unit) = Ui2FactTiles(listOf(
    Ui2Fact("Kategorie", receipt.unterkategorie.ifBlank { receipt.hauptkategorie }, Ui2MenuIcons.category, "receipt_fact_category", missing = categoryMissing),
    Ui2Fact("Zahlungsart", receipt.zahlungsart, Icons.Outlined.CreditCard, "receipt_fact_payment"),
    Ui2Fact("Immobilie", propertyName, Icons.Outlined.Home, "receipt_fact_property"),
    Ui2Fact("Einheit", receipt.wohneinheit.ifBlank { "Gesamtobjekt / Allgemein" }, Ui2MenuIcons.unit, "receipt_fact_unit")
), onEdit)

/** Verbundene Buchungen mit „Verknüpfung lösen“; die Auswahl weiterer Buchungen klappt direkt darunter auf. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReceiptBankCard(receiptId: Int, entries: List<Pair<BankReceiptLink, BankTransaction>>, warnings: List<String>,
    assignable: Boolean, picker: @Composable (() -> Unit) -> Unit,
    onUnlink: (BankReceiptLink, BankTransaction) -> Unit) {
    // Steht das Zuordnen schon oben unter den offenen Schritten, braucht es diese Karte nicht.
    if (entries.isEmpty() && !assignable) return
    var openLink by remember(receiptId) { mutableStateOf<String?>(null) }
    val menu = rememberUi2Menu()
    val pickerTarget = remember { BringIntoViewRequester() }
    // Die Auswahl wächst, sobald die Buchungen gefunden sind; sie soll dann ganz zu sehen sein.
    var pickerSize by remember { mutableIntStateOf(0) }
    LaunchedEffect(menu.open, pickerSize) { if (menu.open && pickerSize > 0) pickerTarget.bringIntoView() }
    Ui2Card(Modifier.testTag("receipt_bank_links_card")) {
        if (entries.isNotEmpty()) Text("Zugeordnete Buchungen (${entries.size})", style = MaterialTheme.typography.titleSmall)
        warnings.forEach { Text("Bankzuordnung prüfen: $it", Modifier.testTag("receipt_bank_classification_conflict"),
            style = MaterialTheme.typography.bodySmall, color = Ui2Tone.Danger.colors.content) }
        entries.forEach { (link, transaction) ->
            val open = openLink == link.linkId
            Ui2ListRow(transaction.counterparty.ifBlank { transaction.purpose.ifBlank { "Bankbuchung" } },
                Modifier.testTag("receipt_bank_link_${link.linkId}").semantics { stateDescription = if (open) "Aufgeklappt" else "Zugeklappt" },
                receiptDisplayDate(transaction.bookingDate), Ui2MenuIcons.account, Ui2Tone.Success, onClick = { openLink = if (open) null else link.linkId }, trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(bankAmount(transaction), style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
                        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(20.dp))
                    }
                })
            if (open) {
                if (transaction.purpose.isNotBlank()) Text(transaction.purpose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Zugeordnet: ${NumberFormatter.format(link.allocatedAmount)}", style = MaterialTheme.typography.bodySmall)
                TextButton({ onUnlink(link, transaction) }, colors = ButtonDefaults.textButtonColors(contentColor = Ui2Tone.Danger.colors.content)) { Text("Verknüpfung lösen") }
            }
            Ui2RowDivider()
        }
        ReceiptExpandRow(if (entries.isEmpty()) "Bankbuchung zuordnen" else "Weitere Buchung zuordnen",
            if (entries.isEmpty()) "Noch keine Buchung zugeordnet" else "Zum Beispiel bei einer Teilzahlung",
            Ui2MenuIcons.account, Ui2Tone.Neutral, menu.open, Modifier.testTag("receipt_bank_assign"), menu::toggle)
        if (menu.open) Box(Modifier.bringIntoViewRequester(pickerTarget).onSizeChanged { pickerSize = it.height }) { picker(menu::close) }
    }
}

/** Nur Anzeige; geändert werden Positionen im Formular. */
@Composable
private fun ReceiptItemsCard(items: List<ReceiptItem>) = Ui2Card(Modifier.testTag("receipt_items_card")) {
    Text("Positionen (${items.size})", style = MaterialTheme.typography.titleSmall)
    if (items.isEmpty()) Text("Keine einzelnen Positionen erfasst.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    items.forEachIndexed { index, item ->
        if (index > 0) Ui2RowDivider()
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.bezeichnung.ifBlank { "Position ${index + 1}" }, style = MaterialTheme.typography.bodyMedium)
                Text("${GermanNumberInput.formatForInput(item.menge).removeSuffix(",00")} × ${NumberFormatter.format(item.einzelpreis)}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(NumberFormatter.format(item.gesamtpreis), style = MaterialTheme.typography.titleSmall)
        }
    }
}

/** Zeile, die ihren Inhalt direkt darunter aufklappt. */
@Composable
internal fun ReceiptExpandRow(title: String, subtitle: String, icon: ImageVector, tone: Ui2Tone, open: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) =
    Ui2ListRow(title, modifier.semantics { stateDescription = if (open) "Aufgeklappt" else "Zugeklappt" }, subtitle, icon, tone, onClick = onToggle,
        trailing = { Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(20.dp)) })

/** Passende Bankbuchungen; [candidates] ist null, solange noch gesucht wird. */
@Composable
internal fun ReceiptBankChoices(candidates: List<BankTransaction>?, query: String, onQuery: (String) -> Unit, onSelect: (BankTransaction) -> Unit) =
    Column(Modifier.fillMaxWidth().testTag("receipt_bank_assign_choices"), Arrangement.spacedBy(Ui2.spacing)) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        if (candidates == null) { Text("Passende Buchungen werden gesucht …", style = MaterialTheme.typography.bodyMedium, color = muted); return@Column }
        OutlinedTextField(query, onQuery, Modifier.fillMaxWidth().testTag("receipt_bank_search"), singleLine = true, shape = Ui2.controlShape,
            placeholder = { Text("Name, Zweck oder Betrag") }, leadingIcon = { Icon(Icons.Outlined.Search, null) })
        if (candidates.isEmpty()) Text(if (query.isBlank()) "Keine Bankbuchung gefunden, die sich mit diesem Beleg verbinden lässt."
            else "Keine passende Buchung zu dieser Suche.", style = MaterialTheme.typography.bodyMedium, color = muted)
        else Text("Beste Treffer zuerst", style = MaterialTheme.typography.bodySmall, color = muted)
        candidates.take(MAX_CHOICES).forEachIndexed { index, transaction ->
            if (index > 0) Ui2RowDivider()
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Mit dem Beleg verbinden", role = Role.Button) { onSelect(transaction) }
                .testTag("receipt_bank_choice_${transaction.transactionId}").heightIn(min = 48.dp).padding(vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(BankCompactUiPolicy.compactTitle(transaction), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(receiptDisplayDate(transaction.bookingDate) + transaction.purpose.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                        style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(bankAmount(transaction), style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
            }
        }
        if (candidates.size > MAX_CHOICES) Text("Weitere ${candidates.size - MAX_CHOICES} über die Suche.", style = MaterialTheme.typography.bodySmall, color = muted)
    }

private const val MAX_CHOICES = 6
