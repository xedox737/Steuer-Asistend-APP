package com.example.ui

import com.example.util.DateFormatUtils

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.saveable.rememberSaveable
import com.example.app.belege.BelegPruefung
import com.example.data.Receipt
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.graphics.Color
import com.example.data.BankReceiptLink
import com.example.data.BankTransaction
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
private fun rememberReceiptPdfSave(receipt: Receipt, viewModel: ReceiptViewModel, report: (String) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    var pending by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val selected = pending
        pending = null
        if (uri != null && selected == "${receipt.id}:${receipt.internalId}") scope.launch {
            try {
                viewModel.saveReceiptPdf(uri, receipt.id, receipt.internalId)
                report("Beleg als PDF gespeichert.")
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { report("PDF konnte nicht gespeichert werden. Bitte Originale und Speicherort prüfen.") }
        }
    }
    return {
        pending = "${receipt.id}:${receipt.internalId}"
        save.launch(com.example.data.UserDocumentExport.receiptPath(receipt, 0, 1, "pdf").substringAfterLast('/'))
    }
}

/** The only receipt detail entry point. Editor and additional data live on this page. */
@Composable
fun ReceiptDetailDialog(receipt: Receipt, viewModel: ReceiptViewModel, onDismiss: () -> Unit) {
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val current = receipts.firstOrNull { it.id == receipt.id } ?: receipt
    val links by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val transactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val downloads by viewModel.documentDownloadStatus.collectAsStateWithLifecycle()
    val uniqueInternalId = current.internalId.isNotBlank() && receipts.count { it.internalId == current.internalId } == 1
    val entries = links.filter {
        it.receiptId == current.id || (uniqueInternalId && it.receiptInternalId == current.internalId)
    }.mapNotNull { link -> transactions.firstOrNull { it.transactionId == link.transactionId }?.let { link to it } }
    val status = downloads[current.id]
    val paths = com.example.data.ReceiptOriginalChain.paths(status?.localPath ?: current.imageUrl).filter { it.isNotBlank() }
    var selectedFile by remember(current.id) { mutableIntStateOf(0) }
    val path = paths.getOrNull(selectedFile) ?: paths.firstOrNull()
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var fullScreen by remember { mutableStateOf(false) }
    var editing by remember(current.id) { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var deletionRequested by remember { mutableStateOf(false) }
    var pendingRepair by remember { mutableStateOf<Pair<File, FileValidationResult>?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savePdf = rememberReceiptPdfSave(current, viewModel) { message = it }
    val replace = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File.createTempFile("receipt_replacement_", ".tmp", context.cacheDir)
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    }
                    file to viewModel.validateFileForRepair(context, file)
                }
            }
            result.onSuccess { pair ->
                if (pair.second.isValid) pendingRepair = pair
                else message = pair.second.errorMessage ?: "Ungültiges Dokument"
            }.onFailure { message = "Datei konnte nicht gelesen werden: ${it.localizedMessage}" }
        }
    }
    LaunchedEffect(current.id, current.internalId, current.imageUrl) { viewModel.checkDocumentStatus(current) }
    LaunchedEffect(receipts, deletionRequested) {
        if (deletionRequested && receipts.none { it.id == receipt.id }) onDismiss()
    }
    LaunchedEffect(path, status) {
        bitmap = null
        loading = true
        bitmap = withContext(Dispatchers.IO) { path?.let { receiptDetailBitmap(it) } }
        loading = false
    }
    fun navigate(screen: AppScreen) { onDismiss(); viewModel.setScreen(screen) }

    Dialog(
        onDismissRequest = { if (editing) editing = false else onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(Modifier.fillMaxSize()) {
                ReceiptDetailLayout(
            receipt = current,
            propertyName = properties.firstOrNull { it.propertyId == current.propertyId }?.name ?: "Nicht zugeordnet",
            entries = entries,
            bitmap = bitmap,
            loading = loading || status?.state == DocumentState.DOWNLOADING,
            previewMessage = status?.message ?: "Keine Vorschau verfügbar",
            message = message,
            fileIndex = selectedFile, fileCount = paths.size,
            editing = editing,
            onEditingChange = { editing = it },
            onFileChange = { selectedFile = it },
            onBack = onDismiss,
            onNavigate = ::navigate,
            onShare = {
                runCatching {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Beleg ${current.getEffectiveDisplayId()}")
                        putExtra(Intent.EXTRA_TEXT, "${current.aussteller}\n${receiptDisplayDate(current.datum)}\n${NumberFormatter.format(current.bruttobetrag)}\n${current.beschreibung}")
                    }
                    context.startActivity(Intent.createChooser(intent, "Beleg teilen"))
                }.onFailure { message = "Teilen nicht möglich: ${it.localizedMessage}" }
            },
            onFullScreen = { fullScreen = true },
            onDownload = savePdf,
            onReplace = { replace.launch(arrayOf("image/*", "application/pdf")) },
            onDelete = { delete = true },
            onUnlink = { link, transaction -> viewModel.removeBankReceiptLink(link.linkId, transaction.transactionId) },
            editor = { done -> ReceiptInlineEditor(current, viewModel, done) },
            renovationCard = { RenovationReceiptCard(viewModel, current) },
            additionalData = { ReceiptAdditionalData(current, viewModel) }
        )
        if (fullScreen && bitmap != null) FullScreenReceiptPreviewDialog(bitmap!!) { fullScreen = false }
        if (delete) ReceiptDeleteConfirmationDialog({ delete = false }, {
            delete = false; deletionRequested = true; viewModel.deleteReceipt(current.id)
        })
                pendingRepair?.let { (file, validation) ->
                    ConfirmRepairDocumentDialog(current, file, validation, viewModel) { pendingRepair = null }
                }
            }
        }
    }
}

/** Receipt details rendered as a normal app screen inside the main app Scaffold. */
@Composable
fun ReceiptDetailScreen(viewModel: ReceiptViewModel, receiptId: Int, onBack: () -> Unit) {
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val current = receipts.firstOrNull { it.id == receiptId }
    if (current == null) {
        LaunchedEffect(receiptId) { onBack() }
        return
    }

    val links by viewModel.bankReceiptLinks.collectAsStateWithLifecycle()
    val transactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val downloads by viewModel.documentDownloadStatus.collectAsStateWithLifecycle()
    val uniqueInternalId = current.internalId.isNotBlank() && receipts.count { it.internalId == current.internalId } == 1
    val entries = links.filter {
        it.receiptId == current.id || (uniqueInternalId && it.receiptInternalId == current.internalId)
    }.mapNotNull { link ->
        transactions.firstOrNull { it.transactionId == link.transactionId }?.let { link to it }
    }
    val status = downloads[current.id]
    val paths = com.example.data.ReceiptOriginalChain.paths(status?.localPath ?: current.imageUrl).filter { it.isNotBlank() }
    var selectedFile by remember(current.id) { mutableIntStateOf(0) }
    val path = paths.getOrNull(selectedFile) ?: paths.firstOrNull()
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var fullScreen by remember { mutableStateOf(false) }
    var editing by remember(current.id) { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var deletionRequested by remember { mutableStateOf(false) }
    var pendingRepair by remember { mutableStateOf<Pair<File, FileValidationResult>?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // „Beleg prüfen“ ist die erste Seite, wenn der Beleg darüber geöffnet wurde, sonst eine Unterseite der Details.
    val directReview = viewModel.receiptReviewId.collectAsStateWithLifecycle().value == receiptId
    var reviewing by rememberSaveable(receiptId) { mutableStateOf(directReview) }
    var leaveAfterReview by rememberSaveable(receiptId) { mutableStateOf(directReview) }
    var savingReview by remember { mutableStateOf(false) }
    var reviewError by remember { mutableStateOf<String?>(null) }
    val closeReview = { if (leaveAfterReview) onBack() else reviewing = false }
    BackHandler(enabled = !editing) { if (reviewing) closeReview() else onBack() }

    val savePdf = rememberReceiptPdfSave(current, viewModel) { message = it }
    val replace = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File.createTempFile("receipt_replacement_", ".tmp", context.cacheDir)
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    }
                    file to viewModel.validateFileForRepair(context, file)
                }
            }
            result.onSuccess { pair ->
                if (pair.second.isValid) pendingRepair = pair
                else message = pair.second.errorMessage ?: "Ungültiges Dokument"
            }.onFailure { message = "Datei konnte nicht gelesen werden: ${it.localizedMessage}" }
        }
    }

    LaunchedEffect(current.id, current.internalId, current.imageUrl) { viewModel.checkDocumentStatus(current) }
    LaunchedEffect(receipts, deletionRequested) {
        if (deletionRequested && receipts.none { it.id == receiptId }) onBack()
    }
    LaunchedEffect(path, status) {
        bitmap = null
        loading = true
        bitmap = withContext(Dispatchers.IO) { path?.let { receiptDetailBitmap(it) } }
        loading = false
    }

    val propertyName = properties.firstOrNull { it.propertyId == current.propertyId }?.name
    if (reviewing && !editing) ReceiptReviewPage(
        current, propertyName, BelegPruefung.hinweise(current, propertyName != null, LocalDate.now()), bitmap,
        loading || status?.state == DocumentState.DOWNLOADING, status?.message ?: "Keine Vorschau verfügbar", savingReview, reviewError,
        ReceiptReviewActions(closeReview, { fullScreen = true }, { reviewError = null; editing = true },
            { reviewing = false; leaveAfterReview = false }) {
            savingReview = true
            reviewError = null
            viewModel.confirmReceiptData(current.id) { problem ->
                savingReview = false
                reviewError = problem
                // Wer inzwischen woanders ist, bleibt dort.
                if (problem == null && viewModel.selectedReceiptDetailId.value == current.id) closeReview()
            }
        }
    ) else ReceiptDetailLayout(
        receipt = current,
        propertyName = propertyName ?: "Nicht zugeordnet",
        entries = entries,
        bitmap = bitmap,
        loading = loading || status?.state == DocumentState.DOWNLOADING,
        previewMessage = status?.message ?: "Keine Vorschau verfügbar",
        message = message,
        fileIndex = selectedFile,
        fileCount = paths.size,
        editing = editing,
        onEditingChange = { editing = it },
        onFileChange = { selectedFile = it },
        onBack = onBack,
        onNavigate = { screen -> viewModel.setScreen(screen) },
        onShare = {
            runCatching {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Beleg ${current.getEffectiveDisplayId()}")
                    putExtra(
                        Intent.EXTRA_TEXT,
                        "${current.aussteller}\n${receiptDisplayDate(current.datum)}\n${NumberFormatter.format(current.bruttobetrag)}\n${current.beschreibung}"
                    )
                }
                context.startActivity(Intent.createChooser(intent, "Beleg teilen"))
            }.onFailure { message = "Teilen nicht möglich: ${it.localizedMessage}" }
        },
        onFullScreen = { fullScreen = true },
        onDownload = savePdf,
        onReplace = { replace.launch(arrayOf("image/*", "application/pdf")) },
        onDelete = { delete = true },
        onUnlink = { link, transaction -> viewModel.removeBankReceiptLink(link.linkId, transaction.transactionId) },
        editor = { done -> ReceiptInlineEditor(current, viewModel, done) },
        renovationCard = {
            if (BelegPruefung.istZuPruefen(current)) Ui2Card(Modifier.testTag("receipt_review_hint")) {
                Text("Angaben noch nicht bestätigt", style = MaterialTheme.typography.titleSmall)
                Ui2PrimaryButton("Beleg prüfen", { reviewing = true }, Modifier.fillMaxWidth().testTag("receipt_review_open"))
            }
            RenovationReceiptCard(viewModel, current)
        },
        additionalData = { ReceiptAdditionalData(current, viewModel) },
        embeddedInAppScaffold = true
    )

    if (fullScreen && bitmap != null) FullScreenReceiptPreviewDialog(bitmap!!) { fullScreen = false }
    if (delete) {
        ReceiptDeleteConfirmationDialog(
            onDismiss = { delete = false },
            onConfirm = {
                delete = false
                deletionRequested = true
                viewModel.deleteReceipt(current.id)
            }
        )
    }
    pendingRepair?.let { (file, validation) ->
        ConfirmRepairDocumentDialog(current, file, validation, viewModel) { pendingRepair = null }
    }
}

/** Stateless data inputs let the actual mobile layout be rendered in Compose UI tests. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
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
    onBack: () -> Unit,
    onNavigate: (AppScreen) -> Unit,
    onShare: () -> Unit,
    onFullScreen: () -> Unit,
    onDownload: () -> Unit,
    onReplace: () -> Unit,
    onDelete: () -> Unit,
    onUnlink: (BankReceiptLink, BankTransaction) -> Unit,
    editor: @Composable (() -> Unit) -> Unit,
    additionalData: @Composable () -> Unit,
    renovationCard: @Composable () -> Unit = {},
    embeddedInAppScaffold: Boolean = false
) {
    var additionalExpanded by remember(receipt.id) { mutableStateOf(false) }
    var selectedLink by remember(receipt.id) { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val editorTarget = remember { BringIntoViewRequester() }
    val linksTarget = remember { BringIntoViewRequester() }
    val extraTarget = remember { BringIntoViewRequester() }
    LaunchedEffect(editing) { if (editing) editorTarget.bringIntoView() }
    LaunchedEffect(additionalExpanded) { if (additionalExpanded) extraTarget.bringIntoView() }
    BackHandler(enabled = editing) { onEditingChange(false) }
    val blue = MaterialTheme.colorScheme.primary
    val navy = MaterialTheme.colorScheme.onSurface
    val slate = MaterialTheme.colorScheme.onSurfaceVariant
    val paleBlue = MaterialTheme.colorScheme.primaryContainer
    Scaffold(
        modifier = Modifier.fillMaxSize().testTag("receipt_detail_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                if (!embeddedInAppScaffold) AppHeader(tablet = false)
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    title = {
                        Text(
                            if (editing) "Beleg bearbeiten" else "Belegdetails",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = navy
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (editing) onEditingChange(false) else onBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = navy)
                        }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Default.MoreVert, "Weitere Belegfunktionen", tint = navy)
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Weitere Belegdaten") },
                                    onClick = { menu = false; additionalExpanded = true }
                                )
                            }
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (!embeddedInAppScaffold) NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .testTag("receipt_detail_bottom_navigation")
            ) {
                listOf(
                    Triple(AppScreen.DASHBOARD, Icons.Default.Home, "Start"),
                    Triple(AppScreen.RECEIPTS_LIST, Icons.Default.ReceiptLong, "Belege"),
                    Triple(AppScreen.ADD_RECEIPT, Icons.Default.Add, "Scannen"),
                    Triple(AppScreen.PROPERTIES, Icons.Default.Apartment, "Immobilien"),
                    Triple(AppScreen.MORE, Icons.Default.GridView, "Mehr")
                ).forEach { (screen, icon, label) ->
                    NavigationBarItem(selected = screen == AppScreen.RECEIPTS_LIST,
                        onClick = { onNavigate(screen) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = blue, selectedTextColor = blue,
                            unselectedIconColor = slate, unselectedTextColor = slate, indicatorColor = paleBlue),
                        icon = {
                            if (screen == AppScreen.ADD_RECEIPT) Surface(color = blue, shape = RoundedCornerShape(50)) {
                                Icon(icon, null, Modifier.padding(8.dp).size(28.dp), tint = MaterialTheme.colorScheme.onPrimary)
                            } else Icon(icon, null, Modifier.size(24.dp))
                        }, label = { Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1) })
                }
            }
        }
    ) { insets ->
        Column(Modifier.padding(insets).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("receipt_detail_scroll"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!editing) ReceiptDetailCard {
                val expandedText = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = if (expandedText) 1 else 2) {
                    Surface(Modifier.width(100.dp).height(132.dp), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        if (bitmap != null) Image(bitmap.asImageBitmap(), "Beleg-Miniatur", contentScale = ContentScale.Fit)
                        else Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Description, "Keine Miniatur verfügbar", tint = slate) }
                    }
                    Column(if (expandedText) Modifier.fillMaxWidth() else Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(receipt.aussteller.ifBlank { "Beleg" }, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = navy)
                        Text(receipt.getEffectiveDisplayId(), fontSize = 12.sp, color = slate)
                        Text(receiptDisplayDate(receipt.datum), fontSize = 12.sp, color = slate)
                        Text(NumberFormatter.format(receipt.bruttobetrag), fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, color = navy)
                        ReceiptAssignmentBadge(entries.isNotEmpty())
                    }
                }
                if (!editing) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReceiptDetailAction("Bearbeiten", Icons.Default.Edit, Modifier.weight(1f).testTag("edit_receipt_button")) { onEditingChange(true) }
                    ReceiptDetailAction("Teilen", Icons.Default.Share, Modifier.weight(1f), onClick = onShare)
                }
            }
            if (!editing) renovationCard()
            if (editing) ReceiptDetailCard {
                Column(Modifier.bringIntoViewRequester(editorTarget)) {
                    editor { onEditingChange(false) }
                }
            }
            if (!editing) ReceiptDetailCard {
                ReceiptReferenceRow("Kategorie", receipt.unterkategorie.ifBlank { receipt.hauptkategorie }, Icons.Default.Description) { onEditingChange(true) }
                ReceiptDetailDivider()
                ReceiptReferenceRow("Lieferant", receipt.aussteller, Icons.Default.PersonOutline) { onEditingChange(true) }
                ReceiptDetailDivider()
                ReceiptReferenceRow("Zahlungsart", receipt.zahlungsart, Icons.Default.CreditCard) { onEditingChange(true) }
                ReceiptDetailDivider()
                ReceiptReferenceRow("Immobilie", propertyName, Icons.Default.Home) { onEditingChange(true) }
                ReceiptDetailDivider()
                ReceiptReferenceRow("Zuordnung", when (entries.size) { 0 -> "Keine Buchung"; 1 -> "1 Buchung"; else -> "${entries.size} Buchungen" }, Icons.Default.Link) {
                    selectedLink = entries.firstOrNull()?.first?.linkId
                    scope.launch { linksTarget.bringIntoView() }
                }
            }
            if (!editing) ReceiptLineItemsCard(receipt.getPositionenList(), navy, slate)
            if (!editing) ReceiptDetailCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Beleg", Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = navy)
                    TextButton(onClick = onFullScreen, enabled = bitmap != null, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Icon(Icons.Default.Fullscreen, null, Modifier.size(20.dp)); Spacer(Modifier.width(4.dp)); Text("Vollbild", fontSize = 13.sp)
                    }
                }
                Surface(Modifier.fillMaxWidth().height(140.dp), color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        if (bitmap != null) Image(bitmap.asImageBitmap(), "Belegvorschau, erste Seite",
                            Modifier.fillMaxSize().clickable(onClick = onFullScreen), contentScale = ContentScale.Fit)
                        else if (loading) CircularProgressIndicator()
                        else Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(previewMessage, fontSize = 12.sp, color = slate)
                            TextButton(onClick = { additionalExpanded = true }) { Text("Dokument prüfen") }
                        }
                    }
                }
                if (fileCount > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onFileChange(fileIndex - 1) }, enabled = fileIndex > 0) { Text("Zurück") }
                    Text("Datei ${fileIndex + 1}/$fileCount", fontSize = 12.sp)
                    TextButton(onClick = { onFileChange(fileIndex + 1) }, enabled = fileIndex < fileCount - 1) { Text("Weiter") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReceiptDetailAction("Als PDF speichern", Icons.Default.PictureAsPdf, Modifier.weight(1f), enabled = bitmap != null, onClick = onDownload)
                    ReceiptDetailAction("Beleg ersetzen", Icons.Default.Refresh, Modifier.weight(1f), onClick = onReplace)
                }
                message?.let { Text(it, fontSize = 12.sp) }
            }
            if (!editing) ReceiptDetailCard {
                Column(Modifier.bringIntoViewRequester(linksTarget).testTag("receipt_bank_links_card"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Zugeordnete Buchungen (${entries.size})", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = navy)
                    if (entries.isEmpty()) Text("Noch keine Buchung zugeordnet.", fontSize = 12.sp, color = slate)
                    entries.forEach { (link, transaction) ->
                        ReceiptDetailDivider()
                        Row(Modifier.fillMaxWidth().clickable { selectedLink = if (selectedLink == link.linkId) null else link.linkId }
                            .heightIn(min = 48.dp).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, null, tint = Ui2Tone.Success.colors.content, modifier = Modifier.size(24.dp))
                            Column(Modifier.weight(1f)) {
                                Text(receiptDisplayDate(transaction.bookingDate), fontSize = 12.sp, color = navy)
                                Text(transaction.counterparty.ifBlank { transaction.purpose }, fontSize = 12.sp, color = slate)
                            }
                            Text(NumberFormatter.format(transaction.amount), fontSize = 13.sp, color = navy)
                            Icon(if (selectedLink == link.linkId) Icons.Default.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = slate)
                        }
                        if (selectedLink == link.linkId) {
                            Text(transaction.purpose, fontSize = 12.sp, color = slate)
                            Text("Zugeordnet: ${NumberFormatter.format(link.allocatedAmount)}", fontSize = 12.sp)
                            TextButton(onClick = { onUnlink(link, transaction) }) { Text("Verknüpfung lösen", color = CrimsonRed) }
                        }
                    }
                }
            }
            if (!editing) ReceiptDetailCard {
                Column(Modifier.bringIntoViewRequester(extraTarget)) {
                    Row(Modifier.fillMaxWidth().clickable { additionalExpanded = !additionalExpanded }
                        .heightIn(min = 44.dp).testTag("receipt_more_data"), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Description, null, tint = slate, modifier = Modifier.size(24.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Weitere Belegdaten", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = navy)
                            Text("Steuerdaten, DATEV und Dokumentdiagnose", fontSize = 12.sp, lineHeight = 16.sp, color = slate)
                        }
                        Icon(if (additionalExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            if (additionalExpanded) "Zuklappen" else "Aufklappen", tint = slate)
                    }
                    if (additionalExpanded) additionalData()
                }
            }
            if (!editing) OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = Ui2Tone.Danger.colors.container, contentColor = Ui2Tone.Danger.colors.content)) {
                Icon(Icons.Default.DeleteOutline, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text("Beleg löschen", fontSize = 13.sp)
            }
        }
    }
}

/** Read-only itemized receipt view. Changes are made exclusively in the edit form. */
@Composable
private fun ReceiptLineItemsCard(
    items: List<com.example.data.ReceiptItem>,
    navy: Color,
    slate: Color
) {
    ReceiptDetailCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.List, null, Modifier.size(22.dp), tint = Ui2Tone.Success.colors.content)
            Spacer(Modifier.width(8.dp))
            Text("Einzelne Positionen / Artikel (${items.size})", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = navy)
        }
        if (items.isEmpty()) {
            Text("Keine einzelnen Positionen erfasst.", fontSize = 12.sp, color = slate)
        } else {
            items.forEachIndexed { index, item ->
                if (index > 0) ReceiptDetailDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.bezeichnung.ifBlank { "Position ${index + 1}" }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = navy)
                        Text("${item.menge} × ${NumberFormatter.format(item.einzelpreis)}", fontSize = 12.sp, color = slate)
                    }
                    Text(NumberFormatter.format(item.gesamtpreis), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = navy)
                }
            }
        }
    }
}

@Composable
private fun ReceiptDetailCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun ReceiptDetailAction(label: String, icon: ImageVector, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 40.dp),
        shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
        Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.sp, lineHeight = 15.sp)
    }
}

@Composable
private fun ReceiptDetailDivider() { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }

@Composable
private fun ReceiptReferenceRow(label: String, value: String, icon: ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 38.dp).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value.ifBlank { "Nicht angegeben" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
            }
        } else {
            Text(label, Modifier.weight(0.8f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value.ifBlank { "Nicht angegeben" }, Modifier.weight(1.5f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
        }
        Icon(Icons.Default.Edit, "${label} bearbeiten", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun ReceiptAssignmentBadge(assigned: Boolean) {
    Surface(color = if (assigned) Ui2Tone.Success.colors.container else MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(6.dp)) {
        Row(Modifier.padding(horizontal = 7.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (assigned) Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp), tint = Ui2Tone.Success.colors.content)
            Text(if (assigned) "Zugeordnet" else "Offen", fontSize = 12.sp, color = if (assigned) Ui2Tone.Success.colors.content else MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

internal fun receiptDisplayDate(value: String): String = DateFormatUtils.safeFormat(value)

/** Accept both existing decimal-dot values and German amount input without silently saving zero. */
internal fun parseReceiptEditAmount(value: String): Double? =
    ReceiptInputValidation.amount(value)

/** Bounded first-page rendering, off the UI thread. Full document workflows remain available. */
private fun receiptDetailBitmap(path: String): Bitmap? = runCatching {
    val file = File(path)
    val pdf = file.inputStream().use { input ->
        val header = ByteArray(5)
        input.read(header) == 5 && String(header, Charsets.US_ASCII) == "%PDF-"
    }
    if (pdf) ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
            renderer.openPage(0).use { page ->
                val ratio = 1200f / maxOf(page.width, page.height)
                Bitmap.createBitmap((page.width * ratio).toInt().coerceAtLeast(1), (page.height * ratio).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(android.graphics.Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    } else {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1600) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        BitmapFactory.decodeFile(path, options)
    }
}.getOrNull()
