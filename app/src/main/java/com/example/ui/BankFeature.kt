package com.example.ui

import com.example.util.DateFormatUtils

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.example.data.BankMatchSuggestion
import com.example.data.BankReceiptLink
import com.example.data.BankReceiptMatcher
import com.example.data.BankTransaction
import com.example.data.BankTransactionClassification
import com.example.data.Receipt
import java.time.LocalDate
import java.util.Locale

internal enum class BankToolsMode { NONE, RULES, RENT, LOAN_RECURRING, REVIEW_COMBINATIONS, REVERSE_RECEIPT, DATEV_PRECHECK }

private data class BankAccountListState(
    val transactions: List<BankTransaction>,
    val counts: BankCompactCounts,
    val summary: BankCompactSummary
)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BankScreen(viewModel: ReceiptViewModel, onDetailVisibilityChanged: (Boolean) -> Unit = {}) {
    val transactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    val accounts by viewModel.bankAccounts.collectAsStateWithLifecycle()
    val links by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val assignments by viewModel.bankRentAssignments.collectAsStateWithLifecycle()
    val units by viewModel.wohneinheitenStatus.collectAsStateWithLifecycle()
    val importStatus by viewModel.bankImportStatus.collectAsStateWithLifecycle()
    val importResult by viewModel.bankImportResult.collectAsStateWithLifecycle()
    val pendingAccountImports by viewModel.pendingBankAccountImports.collectAsStateWithLifecycle()
    val learningRules by viewModel.bankLearningRules.collectAsStateWithLifecycle()
    val undoNotice by viewModel.bankUndoNotice.collectAsStateWithLifecycle()
    val returnToTransactionId by viewModel.bankTransactionDetailsReturnId.collectAsStateWithLifecycle()

    var searchText by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var filter by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(BankCompactFilter.ALL) }
    var selectedAccountId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTransactionId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var receiptPickerFor by remember { mutableStateOf<BankTransaction?>(null) }
    var bankPickerForReceipt by remember { mutableStateOf<Receipt?>(null) }
    var noReceiptFor by remember { mutableStateOf<BankTransaction?>(null) }
    var accountMenuOpen by remember { mutableStateOf(false) }
    var toolsMenuOpen by remember { mutableStateOf(false) }
    var toolsMode by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(BankToolsMode.NONE) }
    var showImportDetails by remember { mutableStateOf(false) }
    var selectedTransactionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingBatchAction by remember { mutableStateOf<String?>(null) }
    var pendingPropertyChoice by remember { mutableStateOf(false) }
    var pendingCategoryChoice by remember { mutableStateOf(false) }
    var pendingCategoryAssignment by remember { mutableStateOf<Pair<String, String>?>(null) }

    // Außerhalb der Liste gemerkt: Nach den Buchungsdetails steht die Liste wieder an derselben Stelle.
    val listState = rememberLazyListState()
    val controlsState = rememberLazyListState()

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importBankFile(uri)
    }

    if (pendingAccountImports.isNotEmpty()) {
        var newAccountName by remember(pendingAccountImports) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = viewModel::cancelBankAccountImport,
            title = { Text("Konto für den Import wählen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Die Datei enthält keine eindeutige Kontozuordnung. Wähle das zugehörige Konto.")
                    accounts.forEach { account ->
                        TextButton(onClick = { viewModel.confirmBankAccountImport(account.accountId) }) {
                            Text(account.displayName)
                        }
                    }
                    OutlinedTextField(value = newAccountName, onValueChange = { newAccountName = it },
                        label = { Text("Name für ein neues Konto") }, singleLine = true)
                    importStatus?.takeIf { it.startsWith("Import fehlgeschlagen") }?.let { Text(it) }
                }
            },
            confirmButton = {
                TextButton(enabled = newAccountName.isNotBlank(), onClick = {
                    viewModel.confirmBankAccountImport(newAccountName = newAccountName)
                }) { Text("Neues Konto anlegen und importieren") }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelBankAccountImport) { Text("Abbrechen") } }
        )
    }

    val accountData by produceState(
        initialValue = BankAccountListState(emptyList(), BankCompactUiPolicy.counts(emptyList()), BankCompactUiPolicy.summary(emptyList())),
        transactions, selectedAccountId
    ) {
        value = calculateInBackground {
            val rows = BankCompactUiPolicy.account(transactions, selectedAccountId)
            BankAccountListState(rows, BankCompactUiPolicy.counts(rows), BankCompactUiPolicy.summary(rows))
        }
    }
    val accountTransactions = accountData.transactions
    val counts = accountData.counts
    val summary = accountData.summary
    val today = LocalDate.now()
    val groups by produceState(emptyList<BankDateGroup>(), accountTransactions, filter, searchText, today) {
        // A superseded search cannot publish results after its replacement.
        value = calculateInBackground {
            BankCompactUiPolicy.group(
                BankCompactUiPolicy.search(BankCompactUiPolicy.filter(accountTransactions, filter), searchText), today
            )
        }
    }
    val selectedTransactions = remember(transactions, selectedTransactionIds) { transactions.filter { it.transactionId in selectedTransactionIds } }
    val linksByTransaction = remember(links) { links.groupBy { it.transactionId } }
    val assignmentsByTransaction = remember(assignments) { assignments.groupBy { it.transactionId } }
    val receiptById = remember(receipts) { receipts.associateBy { it.id } }
    val accountById = remember(accounts) { accounts.associateBy { it.accountId } }
    val selectedTransaction = selectedTransactionId?.let { id -> transactions.firstOrNull { it.transactionId == id } }
    val selectedTransferSuggestion = selectedTransaction?.takeIf {
        it.classification == BankTransactionClassification.TRANSFER && it.linkedTransferTransactionId.isBlank()
    }?.let { com.example.data.BankTransferMatcher.suggestions(it, transactions).firstOrNull() }
    val selectedSuggestedTransferCounterpart = selectedTransferSuggestion?.let { suggestion ->
        transactions.firstOrNull { it.transactionId == suggestion.counterTransactionId }
    }
    val selectedTransferCounterpart = selectedTransaction?.linkedTransferTransactionId
        ?.takeIf { it.isNotBlank() }
        ?.let { id -> transactions.firstOrNull { it.transactionId == id } }
    val lastMonthSuggestion = remember(selectedTransaction, transactions, links, receipts) {
        selectedTransaction?.let { transaction ->
            com.example.data.BankLastMonthAssignmentPolicy.suggest(
                target = transaction,
                transactions = transactions,
                links = links,
                receipts = receipts
            )
        }
    }

    LaunchedEffect(selectedTransaction != null) {
        onDetailVisibilityChanged(selectedTransaction != null)
    }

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

    if (selectedTransaction != null) {
        // Suggestions are used by details; the rental tools subscribe independently.
        val suggestions by viewModel.bankMatchSuggestions.collectAsStateWithLifecycle()
        val rentSuggestions by viewModel.bankRentSuggestions.collectAsStateWithLifecycle()
        BankTransactionDetailsScreen(
            viewModel = viewModel,
            transaction = selectedTransaction,
            account = accountById[selectedTransaction.accountId],
            suggestion = suggestions[selectedTransaction.transactionId],
            lastMonthSuggestion = lastMonthSuggestion,
            transferSuggestion = selectedTransferSuggestion,
            suggestedTransferCounterpart = selectedSuggestedTransferCounterpart,
            transferCounterpart = selectedTransferCounterpart,
            linkedLinks = linksByTransaction[selectedTransaction.transactionId].orEmpty(),
            assignments = assignmentsByTransaction[selectedTransaction.transactionId].orEmpty(),
            receiptById = receiptById,
            rentSuggestion = rentSuggestions[selectedTransaction.transactionId].orEmpty().firstOrNull(),
            units = units,
            onBack = { closeDetails() },
            onPickReceipt = { receiptPickerFor = selectedTransaction },
            onNoReceipt = { noReceiptFor = selectedTransaction },
            onReceiptDetails = { receipt ->
                viewModel.openReceiptDetail(
                    receiptId = receipt.id,
                    returnTo = AppScreen.BANK,
                    bankTransactionId = selectedTransaction.transactionId
                )
            }
        )
    } else if (toolsMode == BankToolsMode.RULES) {
        BankRulesPage(viewModel, learningRules, accounts, properties) { toolsMode = BankToolsMode.NONE }
    } else {
        val systemBack = rememberSystemBack()
        val import = {
            // Android führt CSV je nach Quelle unter vielen Dateitypen und sperrt alles, was nicht genannt ist.
            // Darum ist jede Datei wählbar; der Import prüft den Inhalt.
            importLauncher.launch(arrayOf("*/*"))
        }
        // Suche, Konto, Status und Werkzeuge; auf breiten Tablets stehen sie links neben den Umsätzen.
        val controls: LazyListScope.() -> Unit = {
            item(key = "head") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Ui2PageHeader("Bank & Kontoauszüge", "Umsätze importieren und zuordnen", systemBack, "bank_back") }
                    BankImportButton(import)
                }
            }
            item(key = "account") {
                val account = selectedAccountId?.let(accountById::get)
                BankSelector(Icons.Default.AccountBalance, account?.displayName?.ifBlank { "Bankkonto" } ?: "Alle Konten",
                    account?.iban?.let(::maskedIban).orEmpty().ifBlank { if (account == null) "Alle importierten Bankkonten" else "IBAN nicht hinterlegt" },
                    "bank_account", listOf<Pair<String?, String>>(null to "Alle Konten") +
                        accounts.map { it.accountId to "${it.displayName.ifBlank { "Bankkonto" }} • ${maskedIban(it.iban)}" }) { selectedAccountId = it }
            }
            item(key = "search") {
                OutlinedTextField(searchText, { searchText = it }, Modifier.fillMaxWidth().testTag("bank_search"), singleLine = true, shape = Ui2.controlShape,
                    placeholder = { Text("Buchungen durchsuchen …") }, leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Suche") })
            }
            item(key = "filter") {
                Ui2Grid(listOf(true, false)) { status, modifier ->
                    Box(modifier) {
                        if (status) BankSelector(Icons.Default.FilterList, "${BankCompactUiPolicy.filterLabel(filter)} (${BankCompactUiPolicy.countFor(counts, filter)})", "",
                            "bank_filter", BankCompactFilter.entries.map { it to "${BankCompactUiPolicy.filterLabel(it)} (${BankCompactUiPolicy.countFor(counts, it)})" }) { filter = it }
                        else BankToolsButton(importStatus, onImportDetails = { showImportDetails = true }, onImport = import) { toolsMode = it }
                    }
                }
            }
            if (selectedTransactionIds.isNotEmpty()) item(key = "selection") {
                Ui2Section("${selectedTransactionIds.size} ausgewählt", Modifier.testTag("bank_selection")) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            com.example.data.BankBatchAction.PRIVATE to "Privat",
                            com.example.data.BankBatchAction.TRANSFER to "Umbuchung",
                            com.example.data.BankBatchAction.NO_RECEIPT_REQUIRED to "Kein Beleg",
                            com.example.data.BankBatchAction.REVIEW_DONE to "Erledigt",
                            com.example.data.BankBatchAction.REVIEW_OPEN to "Wieder öffnen"
                        ).forEach { (action, label) ->
                            OutlinedButton(onClick = { pendingBatchAction = action }) { Text(label) }
                        }
                        OutlinedButton(onClick = { pendingPropertyChoice = true }) { Text("Immobilie") }
                        OutlinedButton(onClick = { pendingCategoryChoice = true }) { Text("Kategorie") }
                        TextButton(onClick = { selectedTransactionIds = emptySet() }) { Text("Abbrechen") }
                    }
                }
            }
            item(key = "summary") { BankSummaryCard(summary) }
            if (toolsMode != BankToolsMode.NONE) item(key = "tool-$toolsMode") {
                BankToolCard(toolsMode.label, onClose = { toolsMode = BankToolsMode.NONE }) {
                    when (toolsMode) {
                        BankToolsMode.RENT -> BankRentPanel(viewModel)
                        BankToolsMode.LOAN_RECURRING -> BankPhase2CPanel(viewModel)
                        BankToolsMode.REVIEW_COMBINATIONS -> BankPhase2DReviewPanel(viewModel)
                        BankToolsMode.DATEV_PRECHECK -> BankDatevPrecheckPanel(accountTransactions)
                        BankToolsMode.REVERSE_RECEIPT -> BankReverseReceiptPanel(
                            transactions = accountTransactions,
                            receipts = receipts,
                            links = links,
                            onConfirm = { txId, receiptId -> viewModel.confirmBankReceiptLink(txId, receiptId) },
                            onChooseOther = { bankPickerForReceipt = it },
                            onUnlink = { viewModel.removeBankReceiptLink(it.linkId, it.transactionId) }
                        )
                        BankToolsMode.RULES, BankToolsMode.NONE -> Unit
                    }
                }
            }
        }
        val rows: LazyListScope.() -> Unit = {
            if (groups.isEmpty()) item(key = "empty") {
                if (transactions.isEmpty()) Ui2EmptyState(Icons.Default.AccountBalance, "Noch keine Bankbuchungen vorhanden",
                    "Importiere CSV, CAMT.052/053 V8 oder ZIP-CAMT.", "Kontoauszug importieren", import, Modifier.testTag("bank_empty"))
                else Ui2EmptyState(Icons.Default.Search, "Kein Umsatz gefunden", "Keine Buchung passt zu Suche, Status und Konto.", "Filter zurücksetzen",
                    { searchText = ""; filter = BankCompactFilter.ALL; selectedAccountId = null }, Modifier.testTag("bank_no_hit"))
            }
            groups.forEach { group ->
                item(key = "date-${group.key}") {
                    Text(group.label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(group.transactions, key = { "transaction-${it.transactionId}" }, contentType = { "bank-transaction" }) { transaction ->
                    BankCompactTransactionRow(
                        transaction = transaction,
                        selected = transaction.transactionId in selectedTransactionIds,
                        selectionMode = selectedTransactionIds.isNotEmpty(),
                        onClick = {
                            if (selectedTransactionIds.isEmpty()) selectedTransactionId = transaction.transactionId
                            else selectedTransactionIds = selectedTransactionIds.toggle(transaction.transactionId)
                        },
                        onLongClick = { selectedTransactionIds = selectedTransactionIds.toggle(transaction.transactionId) }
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
                LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("bank_transaction_list"), state = listState, contentPadding = padding, verticalArrangement = spacing, content = rows)
            } else LazyColumn(Modifier.fillMaxSize().testTag("bank_transaction_list"), state = listState, contentPadding = padding, verticalArrangement = spacing) {
                controls(); rows()
            }
        }
    }

    receiptPickerFor?.let { transaction ->
        BankReceiptPickerDialog(
            transaction = transaction,
            receipts = receipts,
            links = links,
            onDismiss = { receiptPickerFor = null },
            onSelect = { receipt ->
                viewModel.confirmBankReceiptLink(transaction.transactionId, receipt.id)
                receiptPickerFor = null
            }
        )
    }
    bankPickerForReceipt?.let { receipt ->
        BankTransactionPickerDialog(
            receipt = receipt,
            transactions = accountTransactions,
            links = links,
            onDismiss = { bankPickerForReceipt = null },
            onSelect = { selectedIds ->
                viewModel.confirmManyBankTransactionsForReceipt(selectedIds, receipt.id)
                bankPickerForReceipt = null
            }
        )
    }
    noReceiptFor?.let { transaction ->
        NoReceiptReasonDialog(
            onDismiss = { noReceiptFor = null },
            onSelect = { reason ->
                viewModel.applyBankBatchAction(
                    setOf(transaction.transactionId),
                    com.example.data.BankBatchAction.NO_RECEIPT_REQUIRED,
                    noReceiptReason = reason,
                    overwriteProtected = false
                )
                noReceiptFor = null
            }
        )
    }
    val importMessage = importResult ?: importStatus?.takeIf { showImportDetails && it.isNotBlank() }
    if (importMessage != null && pendingAccountImports.isEmpty()) {
        val close = { showImportDetails = false; viewModel.dismissBankImportResult() }
        AlertDialog(
            modifier = Modifier.testTag("bank_import_result"),
            onDismissRequest = close,
            shape = Ui2.shape,
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text(when {
                importResult == null -> "Importdetails"
                importMessage.startsWith("Import fehlgeschlagen") -> "Import fehlgeschlagen"
                else -> "Import abgeschlossen"
            }, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    Text(importMessage.removePrefix("Import fehlgeschlagen: "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = close) { Text("Schließen") }
            }
        )
    }
    pendingBatchAction?.let { action ->
        val preview = com.example.data.BankBatchActionPolicy.preview(
            selectedTransactions,
            links.filter { it.transactionId in selectedTransactionIds },
            action,
            category = pendingCategoryAssignment?.first.orEmpty(),
            subcategory = pendingCategoryAssignment?.second.orEmpty()
        )
        BankBatchConfirmDialog(
            selected = preview.selected,
            protected = preview.protected,
            onDismiss = { pendingBatchAction = null; pendingCategoryAssignment = null },
            onApply = { overwrite ->
                viewModel.applyBankBatchAction(
                    selectedTransactionIds,
                    action,
                    category = pendingCategoryAssignment?.first.orEmpty(),
                    subcategory = pendingCategoryAssignment?.second.orEmpty(),
                    overwriteProtected = overwrite
                )
                selectedTransactionIds = emptySet()
                pendingBatchAction = null
                pendingCategoryAssignment = null
            }
        )
    }
    if (pendingPropertyChoice) {
        val selectableProperties = properties.sortedWith(compareBy({ it.name }, { it.adresse }))
        AlertDialog(
            onDismissRequest = { pendingPropertyChoice = false },
            shape = Ui2.shape,
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Immobilie zuweisen", fontWeight = FontWeight.Bold) },
            text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) { selectableProperties.forEach { property -> TextButton(onClick = {
                viewModel.applyBankBatchAction(selectedTransactionIds, com.example.data.BankBatchAction.PROPERTY, property.propertyId)
                selectedTransactionIds = emptySet(); pendingPropertyChoice = false
            }, modifier = Modifier.fillMaxWidth()) { Text("${property.name.ifBlank { "Immobilie" }} · ${property.adresse}") } }; if (selectableProperties.isEmpty()) Text("Noch keine Immobilie vorhanden.") } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { pendingPropertyChoice = false }) { Text("Abbrechen") } }
        )
    }
    if (pendingCategoryChoice) {
        val favorites = remember(transactions, receipts) {
            com.example.data.BankAssignmentFavoritesPolicy.categories(transactions, receipts)
        }
        AlertDialog(
            onDismissRequest = { pendingCategoryChoice = false },
            shape = Ui2.shape,
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Kategorie zuweisen", fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    if (favorites.isEmpty()) item { Text("Noch keine Kategorien aus bestätigten Belegen vorhanden.") }
                    items(favorites, key = { "${it.category}|${it.subcategory}" }) { favorite ->
                        TextButton(onClick = {
                            pendingCategoryAssignment = favorite.category to favorite.subcategory
                            pendingBatchAction = com.example.data.BankBatchAction.CATEGORY
                            pendingCategoryChoice = false
                        }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(favorite.category, fontWeight = FontWeight.SemiBold)
                                Text(
                                    listOf(favorite.subcategory.takeIf { it.isNotBlank() }, "${favorite.useCount}× verwendet").filterNotNull().joinToString(" • "),
                                    fontSize = 12.sp, lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { pendingCategoryChoice = false }) { Text("Abbrechen") } }
        )
    }
    if (undoNotice.id != 0L) {
        Popup(alignment = Alignment.BottomCenter, properties = PopupProperties(focusable = false)) {
            Snackbar(
                modifier = Modifier.padding(12.dp),
                action = { TextButton(onClick = viewModel::undoLastBankBatchAction) { Text("Rückgängig") } }
            ) { Text(undoNotice.message) }
        }
    }
}

private fun Set<String>.toggle(id: String): Set<String> = if (id in this) this - id else this + id

@Composable
private fun BankBatchConfirmDialog(
    selected: Int,
    protected: Int,
    onDismiss: () -> Unit,
    onApply: (overwriteProtected: Boolean) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Massenänderung prüfen", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("$selected Bankbuchungen ausgewählt.")
                if (protected > 0) {
                    Text(
                        "$protected Buchungen besitzen bereits bestätigte Links oder manuelle Zuordnungen.",
                        fontWeight = FontWeight.SemiBold,
                        color = Ui2Tone.Danger.colors.content
                    )
                    Text("Du kannst nur unbelegte Buchungen ändern oder die vorhandenen Werte ausdrücklich überschreiben.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Die Änderung wird erst nach dieser Bestätigung gespeichert.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { Button(onClick = { onApply(false) }) { Text(if (protected > 0) "Nur unbelegte ändern" else "Ändern") } },
        dismissButton = {
            Row {
                if (protected > 0) TextButton(onClick = { onApply(true) }) { Text("Alle überschreiben") }
                TextButton(onClick = onDismiss) { Text("Abbrechen") }
            }
        }
    )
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

@Composable
internal fun BankActionCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    containerColor: Color,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Ui2ActionCard(Ui2Action(title, subtitle, icon, tint, onClick), modifier)
}

@Composable
private fun BankReverseReceiptPanel(
    transactions: List<BankTransaction>,
    receipts: List<Receipt>,
    links: List<BankReceiptLink>,
    onConfirm: (String, Int) -> Unit,
    onChooseOther: (Receipt) -> Unit,
    onUnlink: (BankReceiptLink) -> Unit
) {
    val suggestions by key(transactions, receipts, links) {
        produceState<Map<Int, BankMatchSuggestion>?>(null) {
            value = calculateInBackground {
                receipts.take(30).mapNotNull { receipt ->
                    BankReceiptMatcher.bestForReceipt(receipt, transactions, links)?.let { receipt.id to it }
                }.toMap()
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (suggestions == null) Text("Zuordnungsvorschläge werden gesucht …", color = MaterialTheme.colorScheme.onSurfaceVariant)
        receipts.take(30).forEach { receipt ->
            val receiptLinks = links.filter { it.receiptId == receipt.id || (receipt.internalId.isNotBlank() && it.receiptInternalId == receipt.internalId) }
            val suggestion = suggestions?.get(receipt.id)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.fillMaxWidth().padding(8.dp)) {
                    Text(receipt.aussteller.ifBlank { receipt.getEffectiveDisplayId() }, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Text("${formatDate(receipt.datum)} • ${NumberFormatter.format(receipt.bruttobetrag)}", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    receiptLinks.forEach { link ->
                        Text("${NumberFormatter.format(link.allocatedAmount)} bereits zugeordnet", fontSize = 12.sp, lineHeight = 16.sp, color = Ui2Tone.Success.colors.content)
                        TextButton(onClick = { onUnlink(link) }) { Text("Zuordnung lösen") }
                    }
                    if (receiptLinks.isEmpty() && suggestion != null) {
                        val tx = transactions.firstOrNull { it.transactionId == suggestion.transactionId }
                        if (tx != null) {
                            Text("Vorschlag: ${tx.counterparty.ifBlank { tx.purpose }} • ${suggestion.score}%", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { onConfirm(tx.transactionId, receipt.id) }) { Text("Treffer bestätigen") }
                        }
                    }
                    TextButton(onClick = { onChooseOther(receipt) }) { Text("Andere Buchung auswählen") }
                }
            }
        }
    }
}

@Composable
private fun BankReceiptPickerDialog(
    transaction: BankTransaction,
    receipts: List<Receipt>,
    links: List<BankReceiptLink>,
    onDismiss: () -> Unit,
    onSelect: (Receipt) -> Unit
) {
    val ranked = remember(transaction.transactionId, receipts, links) {
        BankReceiptMatcher.rankReceipts(transaction, receipts, links)
    }
    var query by remember(transaction.transactionId) { mutableStateOf("") }
    var selectedReceiptId by remember(transaction.transactionId) { mutableStateOf<Int?>(null) }
    val visible = remember(ranked, query, receipts) {
        val needle = query.trim().lowercase(Locale.GERMANY)
        if (needle.isBlank()) ranked else ranked.filter { suggestion ->
            receipts.firstOrNull { it.id == suggestion.receiptId }?.let { receipt ->
                listOf(
                    receipt.aussteller,
                    receipt.datum,
                    receipt.beschreibung,
                    receipt.bruttobetrag.toString()
                ).any { it.lowercase(Locale.GERMANY).contains(needle) }
            } == true
        }
    }
    val selectedReceipt = selectedReceiptId?.let { id -> receipts.firstOrNull { it.id == id } }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Vorhandenen Beleg zuordnen", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = Ui2.controlShape,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("Belege durchsuchen …") }
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 390.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    if (visible.isEmpty()) {
                        item { Text(if (query.isBlank()) "Keine passenden Belege gefunden." else "Kein Beleg passt zur Suche.") }
                    } else {
                        items(visible, key = { it.receiptId }) { suggestion ->
                            val receipt = receipts.firstOrNull { it.id == suggestion.receiptId }
                            if (receipt != null) {
                                val selected = receipt.id == selectedReceiptId
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedReceiptId = receipt.id },
                                    shape = Ui2.controlShape,
                                    border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surface
                                    )
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Description,
                                            contentDescription = null,
                                            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                receipt.aussteller.ifBlank { "Beleg" },
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "${formatDate(receipt.datum)} • ${NumberFormatter.format(receipt.bruttobetrag)}",
                                                fontSize = 12.sp, lineHeight = 16.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            "${suggestion.score}%",
                                            fontSize = 12.sp, lineHeight = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { selectedReceipt?.let(onSelect) },
                enabled = selectedReceipt != null
            ) { Text("Beleg zuordnen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

@Composable
private fun BankTransactionPickerDialog(
    receipt: Receipt,
    transactions: List<BankTransaction>,
    links: List<BankReceiptLink>,
    onDismiss: () -> Unit,
    onSelect: (Set<String>) -> Unit
) {
    val ranked by key(receipt, transactions, links) {
        produceState<List<BankMatchSuggestion>?>(null) {
            value = calculateInBackground {
                BankReceiptMatcher.rankTransactionsForReceipt(receipt, transactions, links)
            }
        }
    }
    var query by remember(receipt.id) { mutableStateOf("") }
    var selectedIds by remember(receipt.id) { mutableStateOf<Set<String>>(emptySet()) }
    val visible = remember(ranked, query, transactions) {
        val needle = query.trim().lowercase(Locale.GERMANY)
        val candidates = ranked.orEmpty()
        if (needle.isBlank()) candidates else candidates.filter { suggestion ->
            transactions.firstOrNull { it.transactionId == suggestion.transactionId }?.let { transaction ->
                listOf(transaction.bookingDate, transaction.counterparty, transaction.purpose, transaction.bankReference, transaction.amount.toString())
                    .any { it.lowercase(Locale.GERMANY).contains(needle) }
            } == true
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Weitere Bankbuchungen verknüpfen", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Offene Bankbuchungen durchsuchen") })
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ranked == null) item { Text("Zuordnungsvorschläge werden gesucht …") }
                    else if (visible.isEmpty()) item { Text(if (query.isBlank()) "Keine offene Bankbuchung ist für diesen Beleg verfügbar." else "Keine Buchung passt zur Suche.") }
                    else items(visible, key = { it.transactionId }) { suggestion ->
                        val transaction = transactions.firstOrNull { it.transactionId == suggestion.transactionId }
                        if (transaction != null) {
                            Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                                Column(Modifier.padding(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = transaction.transactionId in selectedIds,
                                            onCheckedChange = { selectedIds = selectedIds.toggle(transaction.transactionId) }
                                        )
                                        Column {
                                            Text(transaction.counterparty.ifBlank { transaction.purpose.ifBlank { "Bankbuchung" } }, fontWeight = FontWeight.SemiBold)
                                            Text("${formatDate(transaction.bookingDate)} • ${NumberFormatter.format(transaction.amount)} • ${suggestion.score}%", fontSize = 12.sp, lineHeight = 16.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSelect(selectedIds) }, enabled = ranked != null && selectedIds.isNotEmpty()) {
                Text("${selectedIds.size} verknüpfen • ${NumberFormatter.format(transactions.filter { it.transactionId in selectedIds }.sumOf { it.absoluteAmount })}")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Schließen") } }
    )
}

@Composable
private fun NoReceiptReasonDialog(onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    val reasons = com.example.data.BankNoReceiptReason.all
    var selectedReason by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Kein Beleg erforderlich", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Warum wird für diese Buchung kein Beleg benötigt?",
                    fontSize = 12.sp, lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                reasons.forEach { reason ->
                    val selected = selectedReason == reason
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedReason = reason },
                        shape = Ui2.controlShape,
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surface
                        ),
                        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.Description,
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                reason,
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { selectedReason?.let(onSelect) },
                enabled = selectedReason != null
            ) { Text("Bestätigen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

internal fun maskedIban(iban: String): String {
    val compact = iban.replace(" ", "").trim()
    if (compact.length <= 8) return compact
    return compact.take(4) + " •••• •••• " + compact.takeLast(4)
}

private fun formatDate(value: String): String = DateFormatUtils.safeFormat(value)

