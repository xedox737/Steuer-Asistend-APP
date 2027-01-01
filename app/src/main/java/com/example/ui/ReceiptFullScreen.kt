package com.example.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class ReceiptPage(val path: String, val index: Int)

/** Alle Seiten aller Dateien eines Belegs. Eine unlesbare Datei zählt als eine Seite, damit sie nicht unbemerkt fehlt. */
private fun receiptPages(paths: List<String>): List<ReceiptPage> = paths.flatMap { path ->
    val count = runCatching {
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { file -> PdfRenderer(file).use { it.pageCount } }
    }.getOrDefault(1)
    List(count.coerceAtLeast(1)) { ReceiptPage(path, it) }
}

/** Vollbild mit Zoom; mehrseitige Belege lassen sich durchblättern. [first] ist die schon geladene Seite [page] von [path]. */
@Composable
internal fun ReceiptFullScreen(paths: List<String>, path: String?, first: Bitmap, page: Int = 0, onDismiss: () -> Unit) {
    var pages by remember(paths) { mutableStateOf(emptyList<ReceiptPage>()) }
    var index by remember(paths) { mutableIntStateOf(0) }
    var shown by remember(first) { mutableStateOf<Bitmap?>(first) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(paths) {
        val found = withContext(Dispatchers.IO) { receiptPages(paths) }
        index = found.indexOfFirst { it.path == path && it.index == page }.coerceAtLeast(0)
        pages = found
    }
    LaunchedEffect(pages, index) {
        val next = pages.getOrNull(index) ?: return@LaunchedEffect
        if (next.path == path && next.index == page) { shown = first; return@LaunchedEffect }
        loading = true
        shown = withContext(Dispatchers.IO) { receiptDetailBitmap(next.path, next.index) }
        loading = false
    }
    FullScreenReceiptPreviewDialog(shown, if (loading) "Seite wird geladen …" else "Diese Seite lässt sich nicht anzeigen.", onDismiss = onDismiss, footer = {
        if (pages.size > 1) Surface(Modifier.align(Alignment.BottomCenter).padding(16.dp).navigationBarsPadding(), shape = Ui2.shape) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ index-- }, Modifier.testTag("receipt_full_previous"), enabled = index > 0) { Text("Zurück") }
                Text("Seite ${index + 1} von ${pages.size}", Modifier.testTag("receipt_full_page"), style = MaterialTheme.typography.bodyMedium)
                TextButton({ index++ }, Modifier.testTag("receipt_full_next"), enabled = index < pages.lastIndex) { Text("Weiter") }
            }
        }
    })
}
