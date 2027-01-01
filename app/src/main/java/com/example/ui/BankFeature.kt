package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.unit.Dp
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
private data class BankVisibleRows(val days: List<BankDateGroup> = emptyList(), val count: Int = 0, val summary: BankCompactSummary = BankCompactUiPolicy.summary(emptyList()))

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
            BankVisibleRows(BankCompactUiPolicy.days(rows, listState.sort), rows.size, BankCompactUiPolicy.summary(rows))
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

    fun toggled(id: String) = if (id in selectedIds) selectedIds - id else selectedIds + id
    fun reset() { search = ""; filter = BankCompactFilter.ALL; accountId = null }

    companion object {
        val Saver = androidx.compose.runtime.saveable.listSaver<BankListState, String>(
            save = { listOf(it.search, it.filter.name, it.sort.name) + listOfNotNull(it.accountId) },
            restore = { BankListState(it[0], BankCompactFilter.valueOf(it[1]), BankSort.valueOf(it[2]), it.getOrNull(3)) })
    }
}

/** Umsatzliste nach Vorlage; auf breiten Tablets stehen Konto, Suche und Auswahl links neben den Umsätzen. */
@Composable
private fun BankTransactionList(
    viewModel: ReceiptViewModel, state: BankListState, transactions: List<BankTransaction>, accounts: List<BankAccount>,
    links: List<BankReceiptLink>, receipts: List<Receipt>, counts: BankCompactCounts, visible: BankVisibleRows,
    rowsState: LazyListState, controlsState: LazyListState, onOpen: (String) -> Unit
) {
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importBankFile(uri)
    }
    // Android führt CSV je nach Quelle unter vielen Dateitypen und sperrt alles, was nicht genannt ist.
    // Darum ist jede Datei wählbar; der Import prüft den Inhalt.
    val import = { importLauncher.launch(arrayOf("*/*")) }
    val systemBack = rememberSystemBack()
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    BoxWithConstraints {
        val twoColumns = usesTwoColumns((maxWidth - margin * 2).value, LocalDensity.current.fontScale)
        BankTransactionListContent(viewModel, state, transactions, accounts, links, receipts, counts, visible, rowsState, controlsState, twoColumns, margin, import, systemBack, onOpen)
    }
}

@Composable
private fun BankTransactionListContent(
    viewModel: ReceiptViewModel, state: BankListState, transactions: List<BankTransaction>, accounts: List<BankAccount>,
    links: List<BankReceiptLink>, receipts: List<Receipt>, counts: BankCompactCounts, visible: BankVisibleRows,
    rowsState: LazyListState, controlsState: LazyListState, twoColumns: Boolean, margin: Dp,
    import: () -> Unit, systemBack: () -> Unit, onOpen: (String) -> Unit
) {
    var openMenu by rememberSaveable { mutableStateOf<String?>(null) }
    val selecting = state.selectedIds.isNotEmpty()
    val select = { ids: Set<String> ->
        // Auf dem Handy verschwinden Kopf und Filter während der Auswahl; die Umsätze bleiben dabei an ihrer Stelle.
        val change = if (twoColumns || ids.isEmpty() == state.selectedIds.isEmpty()) 0 else if (ids.isEmpty()) CONTROL_COUNT else -CONTROL_COUNT
        val index = rowsState.firstVisibleItemIndex; val offset = rowsState.firstVisibleItemScrollOffset
        if (change < 0) rowsState.requestScrollToItem((index + change).coerceAtLeast(0), if (index + change >= 0) offset else 0)
        if (change > 0) rowsState.requestScrollToItem(if (index == 0) 0 else index + change, offset)
        if (change < 0) openMenu = null
        state.selectedIds = ids
    }
    BackHandler(enabled = openMenu != null) { openMenu = null }
    BackHandler(enabled = selecting) { select(emptySet()) }

    val toggleMenu = { menu: String -> openMenu = if (openMenu == menu) null else menu }

    val controls: LazyListScope.() -> Unit = {
        control("head") {
            Ui2PageHeader("Bank & Kontoauszüge", "Importieren und zuordnen", systemBack, "bank_back") { BankImportButton(import) }
        }
        control("account") {
            fun iban(value: String) = maskedIban(value).ifBlank { "IBAN nicht hinterlegt" }
            val options = listOf(Ui2Option<String?>(null, "Alle Konten", Icons.Outlined.AccountBalance, Ui2Tone.Info, "Alle importierten Bankkonten")) +
                accounts.map { Ui2Option<String?>(it.accountId, it.displayName.ifBlank { "Bankkonto" }, Icons.Outlined.AccountBalance, Ui2Tone.Success, iban(it.iban)) }
            val chosen = options.firstOrNull { it.value == state.accountId } ?: options.first()
            Ui2ChoiceField(Icons.Default.AccountBalance, chosen.title, BANK_ACCOUNT, "Konto wählen", options, chosen.value, openMenu == BANK_ACCOUNT,
                { toggleMenu(BANK_ACCOUNT) }, subtitle = chosen.subtitle) { state.accountId = it; openMenu = null }
        }
        control("search") { BankSearchField(state.search) { state.search = it } }
        control("filter") {
            BankFilterRow(state.filter, counts, state.sort, openMenu, toggleMenu, { state.filter = it; openMenu = null }) { state.sort = it; openMenu = null }
        }
    }
    val summary: LazyListScope.() -> Unit = { if (visible.count > 0) item(key = "summary") { BankSummaryLine(visible.count, visible.summary) } }
    val rows: LazyListScope.() -> Unit = {
        if (visible.days.isEmpty()) item(key = "empty") {
            if (transactions.isEmpty()) Ui2EmptyState(Icons.Default.AccountBalance, "Noch keine Bankbuchungen vorhanden",
                "Importiere einen Kontoauszug als CSV, CAMT V8 oder ZIP.", "Kontoauszug importieren", import, Modifier.testTag("bank_empty"))
            else Ui2EmptyState(Icons.Outlined.Search, "Kein Umsatz gefunden", "Keine Buchung passt zu Suche, Status und Konto.", "Filter zurücksetzen",
                state::reset, Modifier.testTag("bank_no_hit"))
        }
        visible.days.forEach { day ->
            item(key = "day-${day.key}", contentType = "bank-day") { BankDayHeader(day.label) }
            itemsIndexed(day.transactions, key = { _, it -> "transaction-${it.transactionId}" }, contentType = { _, _ -> "bank-transaction" }) { index, transaction ->
                BankCompactTransactionRow(
                    transaction = transaction,
                    first = index == 0,
                    last = index == day.transactions.lastIndex,
                    selected = transaction.transactionId in state.selectedIds,
                    selectionMode = state.selectedIds.isNotEmpty(),
                    onClick = { if (state.selectedIds.isEmpty()) onOpen(transaction.transactionId) else select(state.toggled(transaction.transactionId)) },
                    onLongClick = { select(state.toggled(transaction.transactionId)) }
                )
            }
        }
    }
    val padding = PaddingValues(bottom = Ui2.screenPadding)
    val list = @Composable { modifier: Modifier, content: LazyListScope.() -> Unit ->
        Column(modifier) {
            if (selecting) Box(Modifier.padding(bottom = 6.dp)) { BankSelectionActions(viewModel, state, visible, transactions, links, receipts, select) }
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("bank_transaction_list"), state = rowsState, contentPadding = padding, content = content)
        }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = margin)) {
        if (twoColumns) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("bank_controls"), state = controlsState, contentPadding = padding) { controls(); summary() }
            list(Modifier.weight(1f).fillMaxHeight(), rows)
        } else list(Modifier.fillMaxSize()) {
            if (!selecting) controls()
            summary(); rows()
        }
    }
}

/** Kopf und Filter vor den Umsätzen; während der Auswahl ersetzt sie auf dem Handy die Auswahlbox. */
private const val CONTROL_COUNT = 4
private fun LazyListScope.control(key: String, content: @Composable () -> Unit) =
    item(key = key) { Box(Modifier.padding(bottom = Ui2.spacing)) { content() } }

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
@Composable
private fun BankSelectionActions(
    viewModel: ReceiptViewModel, state: BankListState, visible: BankVisibleRows, transactions: List<BankTransaction>, links: List<BankReceiptLink>, receipts: List<Receipt>,
    onSelect: (Set<String>) -> Unit
) {
    var pendingAction by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf<BankAssignmentFavorite?>(null) }
    var propertyId by remember { mutableStateOf("") }
    var choosingProperty by remember { mutableStateOf(false) }
    var choosingCategory by remember { mutableStateOf(false) }
    val ids = state.selectedIds
    // „Alle“ meint, was Konto, Suche und Status gerade zeigen, nicht ausgeblendete Umsätze.
    val shownIds = remember(visible) { visible.days.flatMapTo(mutableSetOf()) { day -> day.transactions.map { it.transactionId } } }
    val all = ids.containsAll(shownIds)
    BankSelectionBox(ids.size, shownIds.size, all, { onSelect(emptySet()) }, { onSelect(if (all) emptySet() else ids + shownIds) }) { action ->
        when (action) {
            BankBatchAction.PROPERTY -> choosingProperty = true
            BankBatchAction.CATEGORY -> choosingCategory = true
            else -> pendingAction = action
        }
    }
    pendingAction?.let { action ->
        val preview = BankBatchActionPolicy.preview(transactions.filter { it.transactionId in ids }, links.filter { it.transactionId in ids }, action, propertyId,
            category = category?.category.orEmpty(), subcategory = category?.subcategory.orEmpty())
        BankBatchConfirmDialog(preview.selected, preview.protected, onDismiss = { pendingAction = null; category = null; propertyId = "" }) { overwrite ->
            viewModel.applyBankBatchAction(ids, action, propertyId, category = category?.category.orEmpty(), subcategory = category?.subcategory.orEmpty(), overwriteProtected = overwrite)
            onSelect(emptySet())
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
    DisposableEffect(transaction.transactionId) {
        viewModel.shownBankTransactionId.value = transaction.transactionId
        onDispose { viewModel.shownBankTransactionId.value = null }
    }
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
        suggestionsReady = suggestions.fertigFuer(transactions) && rentSuggestions.fertigFuer(transactions),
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
