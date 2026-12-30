package com.example.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.belege.BelegOffen
import com.example.app.belege.BelegPruefung
import com.example.app.belege.Belegbuchungen
import com.example.data.BankLinkedReceiptDatevPolicy
import com.example.data.BankReceiptDeletionPolicy
import com.example.data.BankReceiptLink
import com.example.data.BankTransaction
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import com.example.util.DatevMappingService
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

/** Belegdetails als eigene Seite. Mit [startEditing] beginnt sie im Formular und kehrt danach sofort zurück. */
@Composable
fun ReceiptDetailScreen(viewModel: ReceiptViewModel, receiptId: Int, onBack: () -> Unit, startEditing: Boolean = false) =
    ReceiptDetails(viewModel, receiptId, onBack, startEditing, pane = null)

/** Belegdetails neben der Liste (Tablet). Formular und Prüfung öffnen sich über [onEdit] und [onReview] als eigene Seite. */
@Composable
internal fun ReceiptDetailPane(viewModel: ReceiptViewModel, receiptId: Int, onEdit: () -> Unit, onReview: () -> Unit) =
    ReceiptDetails(viewModel, receiptId, onBack = {}, startEditing = false, pane = ReceiptPane(onEdit, onReview))

private class ReceiptPane(val onEdit: () -> Unit, val onReview: () -> Unit)

@Composable
private fun ReceiptDetails(viewModel: ReceiptViewModel, receiptId: Int, onBack: () -> Unit, startEditing: Boolean, pane: ReceiptPane?) {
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
    val entries = remember(current, receipts, links, transactions) { Belegbuchungen.verknuepft(current, receipts, links, transactions) }
    val status = downloads[current.id]
    val paths = com.example.data.ReceiptOriginalChain.paths(status?.localPath ?: current.imageUrl).filter { it.isNotBlank() }
    var selectedFile by remember(current.id) { mutableIntStateOf(0) }
    val path = paths.getOrNull(selectedFile) ?: paths.firstOrNull()
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var fullScreen by remember { mutableStateOf(false) }
    var editing by remember(current.id) { mutableStateOf(startEditing) }
    var delete by remember { mutableStateOf(false) }
    var deletionRequested by remember { mutableStateOf(false) }
    var pendingRepair by remember { mutableStateOf<Pair<File, FileValidationResult>?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // „Beleg prüfen“ ist die erste Seite, wenn der Beleg darüber geöffnet wurde, sonst eine Unterseite der Details.
    val directReview = pane == null && !startEditing && viewModel.receiptReviewId.collectAsStateWithLifecycle().value == receiptId
    var reviewing by rememberSaveable(receiptId) { mutableStateOf(directReview) }
    var leaveAfterReview by rememberSaveable(receiptId) { mutableStateOf(directReview) }
    var savingReview by remember { mutableStateOf(false) }
    var reviewError by remember { mutableStateOf<String?>(null) }
    val closeReview = { if (leaveAfterReview) onBack() else reviewing = false }
    BackHandler(enabled = pane == null && !editing) { if (reviewing) closeReview() else onBack() }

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

    val profile by viewModel.activeDatevProfile.collectAsStateWithLifecycle()
    val datevRows = remember(current, profile) { DatevMappingService.buildDatevBookingRows(current, profile) }
    val exclusions = remember(current, links, transactions) { BankLinkedReceiptDatevPolicy.exclusions(current, links, transactions) }
    val datevStand = BelegOffen.datevStand(current, datevRows, exclusions)
    val propertyName = properties.firstOrNull { it.propertyId == current.propertyId }?.name
    if (reviewing && !editing) ReceiptReviewPage(
        current, propertyName, BelegPruefung.hinweise(current, propertyName != null, LocalDate.now()), bitmap,
        loading || status?.state == DocumentState.DOWNLOADING, status?.message ?: "Keine Vorschau verfügbar", savingReview, reviewError,
        knowledge = { GehirnModul.Belegwissen(viewModel, current) }, actions = ReceiptReviewActions(closeReview, { fullScreen = true }, { reviewError = null; editing = true },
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
    ) else Column(Modifier.fillMaxSize()) { Box(Modifier.weight(1f)) { ReceiptDetailLayout(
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
        onEditingChange = { wanted ->
            when {
                wanted && pane != null -> pane.onEdit()
                !wanted && startEditing -> onBack()
                else -> editing = wanted
            }
        },
        onFileChange = { selectedFile = it },
        onBack = onBack.takeIf { pane == null },
        onReview = pane?.onReview ?: { reviewing = true },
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
        onUnlink = { link, _ -> viewModel.removeBankReceiptLink(link.linkId) },
        editor = { done -> ReceiptInlineEditor(current, viewModel, done) },
        bankPicker = { close ->
            ReceiptBankPicker(current, links, transactions) { close(); viewModel.confirmBankReceiptLink(it.transactionId, current.id) }
        },
        renovation = { RenovationReceiptSection(viewModel, current) },
        openSteps = BelegOffen.schritte(current, entries.isNotEmpty(), transactions.isNotEmpty(), datevStand),
        categoryPicker = { close ->
            ReceiptCategoryChoices { main, sub ->
                close()
                viewModel.updateReceipt(current.copy(hauptkategorie = main, unterkategorie = sub, kontoNr = ReceiptCategories.getSuggestedKonto(main, sub)))
            }
        },
        datevRelease = { close -> ReceiptDatevRelease(current, datevRows) { close(); viewModel.updateReceipt(it) } },
        bankWarnings = exclusions.map { it.message },
        notice = { ReceiptDuplicateIdHint(current, viewModel) },
        documentCheck = { ReceiptPreviewSection(current, viewModel) },
        knowledge = { GehirnModul.Belegwissen(viewModel, current) },
        additionalData = { ReceiptMoreData(current, datevStand, datevRows) }
    ) }
        // Verbinden und Lösen melden hier Erfolg oder Ablehnung.
        BankMessages(viewModel)
    }

    if (fullScreen && bitmap != null) ReceiptFullScreen(paths, path, bitmap!!) { fullScreen = false }
    if (delete) {
        ReceiptDeleteDialog(current, links,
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

@Composable
internal fun ReceiptAssignmentBadge() = Ui2Badge("Zugeordnet", Ui2Tone.Success)

/** Fragt vor dem Löschen nach. Ein Beleg mit Bankbuchung lässt sich nicht löschen; der Hinweis sagt, warum. */
@Composable
internal fun ReceiptDeleteDialog(receipt: Receipt, links: List<BankReceiptLink>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val decision = BankReceiptDeletionPolicy.decide(receipt.id, links)
    if (decision.allowed) ReceiptDeleteConfirmationDialog(onDismiss, onConfirm)
    else AlertDialog(onDismiss, title = { Text("Beleg ist noch verknüpft") }, text = { Text(decision.reason.orEmpty()) },
        confirmButton = { TextButton(onDismiss) { Text("Verstanden") } })
}

/** Sucht passende Buchungen im Hintergrund; bei vielen Umsätzen dauert der Vergleich einen Moment. */
@Composable
private fun ReceiptBankPicker(receipt: Receipt, links: List<BankReceiptLink>, transactions: List<BankTransaction>, onSelect: (BankTransaction) -> Unit) {
    var query by rememberSaveable(receipt.id) { mutableStateOf("") }
    val candidates by produceState<List<BankTransaction>?>(null, receipt, links, transactions) {
        value = calculateInBackground { Belegbuchungen.passende(receipt, links, transactions) }
    }
    ReceiptBankChoices(remember(candidates, query) { candidates?.let { Belegbuchungen.suchen(it, query) } }, query, { query = it }, onSelect)
}

internal fun receiptDisplayDate(value: String): String = DateFormatUtils.safeFormat(value)

/** Accept both existing decimal-dot values and German amount input without silently saving zero. */
internal fun parseReceiptEditAmount(value: String): Double? =
    ReceiptInputValidation.amount(value)

/** Bounded rendering of one page, off the UI thread. */
internal fun receiptDetailBitmap(path: String, pageIndex: Int = 0): Bitmap? = runCatching {
    val file = File(path)
    val pdf = file.inputStream().use { input ->
        val header = ByteArray(5)
        input.read(header) == 5 && String(header, Charsets.US_ASCII) == "%PDF-"
    }
    if (pdf) ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
            renderer.openPage(pageIndex).use { page ->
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
