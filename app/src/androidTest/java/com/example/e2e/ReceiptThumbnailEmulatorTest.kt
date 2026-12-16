package com.example.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.LocalOriginalPath
import com.example.data.ReceiptOriginalStorage
import com.example.ui.receiptThumbnail
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReceiptThumbnailEmulatorTest : EmulatorTestSupport() {
    @Test fun jpegAndTwoPagePdfHaveLocalPreviewsWithoutPersistentPageCopies() {
        val jpg = File.createTempFile("photo", ".jpg", context.cacheDir)
        val pdf = File.createTempFile("letter", ".pdf", context.cacheDir)
        val copies = mutableListOf<File>()
        try {
            val photo = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
            photo.eraseColor(Color.BLUE)
            jpg.outputStream().use { assertTrue(photo.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            val document = PdfDocument()
            try {
                listOf(Color.RED, Color.GREEN).forEachIndexed { index, color ->
                    val page = document.startPage(PdfDocument.PageInfo.Builder(300, 400, index + 1).create())
                    page.canvas.drawColor(color)
                    document.finishPage(page)
                }
                pdf.outputStream().use { document.writeTo(it) }
            } finally { document.close() }
            val storage = ReceiptOriginalStorage(context)
            for (file in listOf(jpg, pdf)) {
                val doc = storage.importOriginal(Uri.fromFile(file))
                copies.add(LocalOriginalPath.resolve(context, doc.localUri))
            }
            fun files() = context.filesDir.walkTopDown().filter { it.isFile && it.extension in setOf("jpg", "pdf") }.toSet()
            val before = files()
            repeat(2) {
                val image = requireNotNull(receiptThumbnail(copies[0]))
                assertTrue(Color.blue(image.getPixel(50, 50)) > 240)
                val page = requireNotNull(receiptThumbnail(copies[1]))
                assertEquals(Color.RED, page.getPixel(page.width / 2, page.height / 2))
            }
            val output = File.createTempFile("receipt-export", ".pdf", context.cacheDir)
            try {
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    val receipt = com.example.data.Receipt(id = 41, internalId = "export-41", propertyId = "house",
                        aussteller = "Test", datum = "2026-01-02", uhrzeit = "", bruttobetrag = 1.0,
                        hauptkategorie = "Kosten", unterkategorie = "Test", kontoNr = "4800", beschreibung = "")
                    for (selection in listOf(copies.take(1), copies.takeLast(1), copies)) {
                        val row = receipt.copy(imageUrl = com.example.data.ReceiptOriginalChain.encodePaths(selection.map { it.absolutePath }))
                        db.receiptDao().insertReceipt(row)
                        com.example.data.UserDocumentExport(context, db).writePdf(Uri.fromFile(output), row.id, row.internalId)
                        if (selection == copies.takeLast(1)) assertArrayEquals(pdf.readBytes(), output.readBytes())
                        android.os.ParcelFileDescriptor.open(output, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                            android.graphics.pdf.PdfRenderer(fd).use {
                                assertEquals(selection.sumOf { file -> if (file.extension == "pdf") 2L else 1L }, it.pageCount.toLong())
                            }
                        }
                    }
                }
            } finally { output.delete() }
            assertEquals(before, files())
            assertArrayEquals(jpg.readBytes(), copies[0].readBytes())
            assertArrayEquals(pdf.readBytes(), copies[1].readBytes())
        } finally {
            copies.forEach { it.delete() }
            jpg.delete()
            pdf.delete()
        }
    }
}
