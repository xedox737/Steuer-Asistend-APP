package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.example.data.LocalOriginalPath
import com.example.data.ManagedDocument
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Seitenzahl 0 heißt: Die Datei ist nicht auf dem Gerät oder hat keine Seiten, die sich zeigen lassen. */
internal data class DocumentPage(val bitmap: Bitmap? = null, val pageCount: Int = 0, val loading: Boolean = true)

internal fun documentFile(context: Context, document: ManagedDocument): File? = document.localUri.takeIf(String::isNotBlank)
    ?.let { runCatching { LocalOriginalPath.resolve(context, it) }.getOrNull() }?.takeIf { it.isFile && it.canRead() }

private fun documentPageCount(document: ManagedDocument, file: File): Int = when {
    document.mimeType == "application/pdf" || file.extension.equals("pdf", true) -> runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor -> PdfRenderer(descriptor).use { it.pageCount } }
    }.getOrDefault(0)
    document.mimeType.startsWith("image/") -> 1
    else -> 0
}

@Composable
internal fun rememberDocumentPage(document: ManagedDocument, page: Int): State<DocumentPage> {
    val context = LocalContext.current
    return produceState(DocumentPage(), document.documentId, document.localUri, document.sha256, page) {
        value = value.copy(loading = true)
        value = withContext(Dispatchers.IO) {
            val file = documentFile(context, document) ?: return@withContext DocumentPage(loading = false)
            val count = documentPageCount(document, file)
            DocumentPage(if (count > 0) receiptDetailBitmap(file.path, page.coerceIn(0, count - 1)) else null, count, false)
        }
    }
}

/** Kleines Bild für Listen; ohne [image] wird nur die Seitenzahl gelesen. */
@Composable
internal fun rememberDocumentThumbnail(document: ManagedDocument, image: Boolean): State<DocumentPage> {
    val context = LocalContext.current
    return produceState(DocumentPage(), document.documentId, document.localUri, document.sha256, image) {
        value = withContext(Dispatchers.IO) {
            val file = documentFile(context, document) ?: return@withContext DocumentPage(loading = false)
            val count = documentPageCount(document, file)
            DocumentPage(if (image && count > 0) receiptThumbnail(file) else null, count, false)
        }
    }
}

internal fun documentPages(count: Int): String = when (count) { 0 -> ""; 1 -> "1 Seite"; else -> "$count Seiten" }
