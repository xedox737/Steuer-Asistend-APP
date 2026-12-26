package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.*

/** Das Bankmodul meldet hier Menüeintrag und Seite an; seine Aktionen stehen in `app/bank`. */
internal object BankModul {
    val bereich = AppScreen.BANK
    val menue = Menueeintrag("Bank & Kontoauszüge", "Konten und Umsätze", Icons.Outlined.AccountBalance, Ui2Tone.Success)

    @Composable
    fun Seite(viewModel: ReceiptViewModel, onDetailVisibilityChanged: (Boolean) -> Unit) = BankScreen(viewModel, onDetailVisibilityChanged)
}

/** Eintrag eines Moduls unter „Mehr“. */
internal data class Menueeintrag(val titel: String, val untertitel: String, val icon: ImageVector, val tone: Ui2Tone)

private data class BankAccountRows(val transactions: List<BankTransaction>, val counts: BankCompactCounts)
private data class BankVisibleRows(val months: List<BankMonthGroup> = emptyList(), val count: Int = 0, val summary: BankCompactSummary = BankCompactUiPolicy.summary(emptyList()))

@Composable
fun BankScreen(viewModel: ReceiptViewModel, onDetailVisibilityChanged: (Boolean) -> Unit = {}) {
    val transactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    val accounts by viewModel.bankAccounts.collectAsStateWithLifecycle()
    val links by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val importStatus by viewModel.bankImportStatus.collectAsStateWithLifecycle()
    val importResult by viewModel.bankImportResult.collectAsStateWithLifecycle()
    val pendingAccountImports by viewModel.pendingBankAccountImports.collectAsStateWithLifecycle()
    val returnToTransactionId by viewModel.bankTransactionDetailsReturnId.collectAsStateWithLifecycle()

    var selectedTransactionId by rememberSaveable { mutableStateOf<String?>(null) }
    // Außerhalb der Liste gemerkt: Nach den Buchungsdetails steht die Liste wieder an derselben Stelle.
    val listState = rememberSaveable(saver = BankListState.Saver) { BankListState() }
    val rowsState = rememberLazyListState()
    val controlsState = rememberLazyListState()
    val selectedTransaction = selectedTransactionId?.let { id -> transactions.firstOrNull { it.transactionId == id } }

    LaunchedEffect(selectedTransaction != null) { onDetailVisibilityChanged(selectedTransaction != null) }
    LaunchedEffect(returnToTransactionId, transactions) {
        val transactionId = returnToTransactionId
        if (!transactionId.isNullOrBlank() && transactions.any { it.transactionId == transactionId }) {
            selectedTransactionId = transactionId
            viewModel.consumeBankTransactionDetailsReturn()
        }
    }
    fun closeDetails() {
        if (!viewModel.closeBankTransactionDetailsEntry()) selectedTransactionId = null
    }
    BackHandler(enabled = selectedTransaction != null) { closeDetails() }

    // Auch hier außerhalb der Liste: Sonst wäre sie nach den Buchungsdetails kurz leer und verlöre ihre Position.
    val accountData by produceState(BankAccountRows(emptyList(), BankCompactUiPolicy.counts(emptyList())), transactions, listState.accountId) {
        value = calculateInBackground {
            val rows = BankCompactUiPolicy.account(transactions, listState.accountId)
            BankAccountRows(rows, BankCompactUiPolicy.counts(rows))
        }
    }
    val visible by produceState(BankVisibleRows(), accountData, listState.filter, listState.search, listState.sort) {
        // A superseded search cannot publish results after its replacement.
        value = calculateInBackground {
            val rows = BankCompactUiPolicy.search(BankCompactUiPolicy.filter(accountData.transactions, listState.filter), listState.search)
            BankVisibleRows(BankCompactUiPolicy.months(rows, listState.sort), rows.size, BankCompactUiPolicy.summary(rows))
        }
    }

    // Der Hinweis bekommt eigenen Platz unter der Seite, damit er dort keinen Knopf verdeckt.
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            if (selectedTransaction != null)
                BankTransactionDetailsRoute(viewModel, selectedTransaction, transactions, accounts, links, receipts, ::closeDetails)
            else BankTransactionList(viewModel, listState, transactions, accounts, links, receipts, accountData.counts, visible, rowsState, controlsState) { selectedTransactionId = it }
        }
        BankMessages(viewModel)
    }

    if (pendingAccountImports.isNotEmpty()) key(pendingAccountImports) { BankAccountChoiceDialog(viewModel, accounts, importStatus) }
    else importResult?.let { BankImportResultDialog(it, viewModel::dismissBankImportResult) }
}

/** Suche, Filter, Sortierung und Auswahl der Umsatzliste. Die Auswahl überlebt eine Drehung nicht, der Rest schon. */
private class BankListState(search: String = "", filter: BankCompactFilter = BankCompactFilter.ALL, sort: BankSort = BankSort.NEWEST, accountId: String? = null) {
    var search by mutableStateOf(search)
    var filter by mutableStateOf(filter)
    var sort by mutableStateOf(sort)
    var accountId by mutableStateOf(accountId)
    var selectedIds by mutableStateOf(emptySet<String>())

    fun toggle(id: String) { selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id }
    fun reset() { search = ""; filter = BankCompactFilter.ALL; accountId = null }

    companion object {
        val Saver = androidx.compose.runtime.saveable.listSaver<BankListState, String>(
            save = { listOf(it.search, it.filter.name, it.sort.name) + listOfNotNull(it.accountId) },
            restore = { BankListState(it[0], BankCompactFilter.valueOf(it[1]), BankSort.valueOf(it[2]), it.getOrNull(3)) })
    }
}

/** Umsatzliste nach Vorlage; auf breiten Tablets stehen Konto, Suche und Auswahl links neben den Umsätzen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BankTransactionList(
    viewModel: ReceiptViewModel, state: BankListState, transactions: List<BankTransaction>, accounts: List<BankAccount>,
    links: List<BankReceiptLink>, receipts: List<Receipt>, counts: BankCompactCounts, visible: BankVisibleRows,
    rowsState: androidx.compose.foundation.lazy.LazyListState,
    controlsState: androidx.compose.foundation.lazy.LazyListState, onOpen: (String) -> Unit
) {
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importBankFile(uri)
    }
    // Android führt CSV je nach Quelle unter vielen Dateitypen und sperrt alles, was nicht genannt ist.
    // Darum ist jede Datei wählbar; der Import prüft den Inhalt.
    val import = { importLauncher.launch(arrayOf("*/*")) }
    val systemBack = rememberSystemBack()

    val controls: LazyListScope.() -> Unit = {
        item(key = "head") {
            Ui2PageHeader("Bank & Kontoauszüge", "Importieren und zuordnen", systemBack, "bank_back") { BankImportButton(import) }
        }
        item(key = "account") {
            fun iban(value: String) = maskedIban(value).ifBlank { "IBAN nicht hinterlegt" }
            val options = listOf(Ui2Option<String?>(null, "Alle Konten", Icons.Outlined.AccountBalance, Ui2Tone.Info, "Alle importierten Bankkonten")) +
                accounts.map { Ui2Option<String?>(it.accountId, it.displayName.ifBlank { "Bankkonto" }, Icons.Outlined.AccountBalance, Ui2Tone.Success, iban(it.iban)) }
            val chosen = options.firstOrNull { it.value == state.accountId } ?: options.first()
            BankSelector(Icons.Default.AccountBalance, chosen.title, "bank_account", "Konto wählen", options, chosen.value, subtitle = chosen.subtitle, label = "Konto") {
                state.accountId = it
            }
        }
        item(key = "search") { BankSearchField(state.search) { state.search = it } }
        item(key = "filter") {
            BankFilterRow(state.filter, counts, state.sort, { state.filter = it }) { state.sort = it }
        }
        if (state.selectedIds.isNotEmpty()) item(key = "selection") {
            BankSelectionActions(viewModel, state, visible, transactions, links, receipts)
        }
        if (visible.count > 0) item(key = "summary") { BankSummaryLine(visible.count, visible.summary) }
    }
    val rows: LazyListScope.() -> Unit = {
        if (visible.months.isEmpty()) item(key = "empty") {
            if (transactions.isEmpty()) Ui2EmptyState(Icons.Default.AccountBalance, "Noch keine Bankbuchungen vorhanden",
                "Importiere einen Kontoauszug als CSV, CAMT V8 oder ZIP.", "Kontoauszug importieren", import, Modifier.testTag("bank_empty"))
            else Ui2EmptyState(Icons.Outlined.Search, "Kein Umsatz gefunden", "Keine Buchung passt zu Suche, Status und Konto.", "Filter zurücksetzen",
                state::reset, Modifier.testTag("bank_no_hit"))
        }
        visible.months.forEach { month ->
            item(key = "month-${month.key}") {
                Text(month.label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(month.transactions, key = { "transaction-${it.transactionId}" }, contentType = { "bank-transaction" }) { transaction ->
                BankCompactTransactionRow(
                    transaction = transaction,
                    selected = transaction.transactionId in state.selectedIds,
                    selectionMode = state.selectedIds.isNotEmpty(),
                    onClick = { if (state.selectedIds.isEmpty()) onOpen(transaction.transactionId) else state.toggle(transaction.transactionId) },
                    onLongClick = { state.toggle(transaction.transactionId) }
                )
            }
        }
    }
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    val spacing = Arrangement.spacedBy(Ui2.spacing)
    val padding = PaddingValues(bottom = Ui2.screenPadding)
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = margin)) {
        if (usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("bank_controls"), state = controlsState, contentPadding = padding, verticalArrangement = spacing, content = controls)
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("bank_transaction_list"), state = rowsState, contentPadding = padding, verticalArrangement = spacing, content = rows)
        } else LazyColumn(Modifier.fillMaxSize().testTag("bank_transaction_list"), state = rowsState, contentPadding = padding, verticalArrangement = spacing) {
            controls(); rows()
        }
    }
}

@Composable
private fun BankSearchField(query: String, onQuery: (String) -> Unit) = OutlinedTextField(
    query, onQuery, Modifier.fillMaxWidth().testTag("bank_search"), placeholder = { Text("Umsätze suchen …") },
    leadingIcon = { Icon(Icons.Outlined.Search, null) },
    trailingIcon = if (query.isEmpty()) null else ({ IconButton({ onQuery("") }) { Icon(Icons.Default.Clear, "Suche leeren") } }),
    singleLine = true, shape = Ui2.controlShape,
    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface)
)

/** Änderungen für alle ausgewählten Umsätze; jede wird vor dem Speichern gezeigt oder lässt sich zurücknehmen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BankSelectionActions(
    viewModel: ReceiptViewModel, state: BankListState, visible: BankVisibleRows, transactions: List<BankTransaction>, links: List<BankReceiptLink>, receipts: List<Receipt>
) {
    var pendingAction by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf<BankAssignmentFavorite?>(null) }
    var propertyId by remember { mutableStateOf("") }
    var choosingProperty by remember { mutableStateOf(false) }
    var choosingCategory by remember { mutableStateOf(false) }
    val ids = state.selectedIds
    // „Alle“ meint, was Konto, Suche und Status gerade zeigen, nicht ausgeblendete Umsätze.
    val shownIds = remember(visible) { visible.months.flatMapTo(mutableSetOf()) { month -> month.transactions.map { it.transactionId } } }
    val buttonBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val buttonPadding = PaddingValues(horizontal = 14.dp)
    Ui2Section("${ids.size} ausgewählt", Modifier.testTag("bank_selection")) {
        val all = ids.containsAll(shownIds)
        Ui2SecondaryButton(if (all) "Auswahl aufheben" else "Alle ${shownIds.size} auswählen", { state.selectedIds = if (all) emptySet() else ids + shownIds },
            Modifier.fillMaxWidth().testTag("bank_select_all"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(BankBatchAction.PRIVATE to "Privat", BankBatchAction.TRANSFER to "Umbuchung", BankBatchAction.NO_RECEIPT_REQUIRED to "Kein Beleg",
                BankBatchAction.REVIEW_DONE to "Erledigt", BankBatchAction.REVIEW_OPEN to "Wieder öffnen").forEach { (action, label) ->
                OutlinedButton({ pendingAction = action }, shape = Ui2.controlShape, border = buttonBorder, contentPadding = buttonPadding) { Text(label) }
            }
            OutlinedButton({ choosingProperty = true }, shape = Ui2.controlShape, border = buttonBorder, contentPadding = buttonPadding) { Text("Immobilie") }
            OutlinedButton({ choosingCategory = true }, shape = Ui2.controlShape, border = buttonBorder, contentPadding = buttonPadding) { Text("Kategorie") }
            TextButton(onClick = { state.selectedIds = emptySet() }) { Text("Abbrechen") }
        }
    }
    pendingAction?.let { action ->
        val preview = BankBatchActionPolicy.preview(transactions.filter { it.transactionId in ids }, links.filter { it.transactionId in ids }, action, propertyId,
            category = category?.category.orEmpty(), subcategory = category?.subcategory.orEmpty())
        BankBatchConfirmDialog(preview.selected, preview.protected, onDismiss = { pendingAction = null; category = null; propertyId = "" }) { overwrite ->
            viewModel.applyBankBatchAction(ids, action, propertyId, category = category?.category.orEmpty(), subcategory = category?.subcategory.orEmpty(), overwriteProtected = overwrite)
            state.selectedIds = emptySet()
        }
    }
    if (choosingProperty) {
        val properties by viewModel.properties.collectAsStateWithLifecycle()
        BankPropertyDialog(properties, { choosingProperty = false }) {
            // Auch die Immobilie wird erst nach der Prüfung gesetzt, denn „Alle auswählen“ kann sehr viele Umsätze treffen.
            propertyId = it.propertyId; pendingAction = BankBatchAction.PROPERTY; choosingProperty = false
        }
    }
    if (choosingCategory) BankCategoryDialog(transactions, receipts, { choosingCategory = false }) {
        category = it; pendingAction = BankBatchAction.CATEGORY; choosingCategory = false
    }
}

/** Sammelt alles, was die Buchungsdetails über andere Buchungen und Belege wissen müssen. */
@Composable
private fun BankTransactionDetailsRoute(
    viewModel: ReceiptViewModel, transaction: BankTransaction, transactions: List<BankTransaction>, accounts: List<BankAccount>,
    links: List<BankReceiptLink>, receipts: List<Receipt>, onBack: () -> Unit
) {
    val assignments by viewModel.bankRentAssignments.collectAsStateWithLifecycle()
    val suggestions by viewModel.bankMatchSuggestions.collectAsStateWithLifecycle()
    val rentSuggestions by viewModel.bankRentSuggestions.collectAsStateWithLifecycle()
    var pickingReceipt by remember { mutableStateOf(false) }
    var choosingReason by remember { mutableStateOf(false) }
    val id = transaction.transactionId
    val receiptById = remember(receipts) { receipts.associateBy { it.id } }
    val transferSuggestion = transaction.takeIf { it.classification == BankTransactionClassification.TRANSFER && it.linkedTransferTransactionId.isBlank() }
        ?.let { BankTransferMatcher.suggestions(it, transactions).firstOrNull() }
    fun other(otherId: String?) = otherId?.takeIf(String::isNotBlank)?.let { wanted -> transactions.firstOrNull { it.transactionId == wanted } }
    BankTransactionDetailsScreen(
        viewModel = viewModel,
        transaction = transaction,
        account = accounts.firstOrNull { it.accountId == transaction.accountId },
        suggestion = suggestions[id],
        lastMonthSuggestion = remember(transaction, transactions, links, receipts) {
            BankLastMonthAssignmentPolicy.suggest(target = transaction, transactions = transactions, links = links, receipts = receipts)
        },
        transferSuggestion = transferSuggestion,
        suggestedTransferCounterpart = other(transferSuggestion?.counterTransactionId),
        transferCounterpart = other(transaction.linkedTransferTransactionId),
        linkedLinks = links.filter { it.transactionId == id },
        assignments = assignments.filter { it.transactionId == id },
        receiptById = receiptById,
        rentSuggestion = rentSuggestions[id].orEmpty().firstOrNull(),
        onBack = onBack,
        onPickReceipt = { pickingReceipt = true },
        onNoReceipt = { choosingReason = true },
        onReceiptDetails = { viewModel.openReceiptDetail(receiptId = it.id, returnTo = AppScreen.BANK, bankTransactionId = id) }
    )
    if (pickingReceipt) BankReceiptPickerDialog(transaction, receipts, links, { pickingReceipt = false }) {
        viewModel.confirmBankReceiptLink(id, it.id)
        pickingReceipt = false
    }
    if (choosingReason) NoReceiptReasonDialog({ choosingReason = false }) { reason ->
        viewModel.applyBankBatchAction(setOf(id), BankBatchAction.NO_RECEIPT_REQUIRED, noReceiptReason = reason, overwriteProtected = false)
        choosingReason = false
    }
}

internal fun maskedIban(iban: String): String {
    val compact = iban.replace(" ", "").trim()
    if (compact.length <= 8) return compact
    return compact.take(4) + " •••• •••• " + compact.takeLast(4)
}

@Composable
internal fun BankQuickAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = Ui2Tone.Info.colors.container
) {
    Ui2ActionCard(Ui2Action(label.replace('\n', ' '), "", icon, tint, onClick), modifier.fillMaxWidth())
}
