package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.example.util.DatevOriginalAttachment
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Single PDFs retain their original bytes. Mixed attachments become one visual PDF. */
internal suspend fun writeReceiptPdf(parts: List<DatevOriginalAttachment>, output: OutputStream) {
    require(parts.isNotEmpty())
    if (parts.size == 1 && parts.first().extension == "pdf") {
        parts.first().file.inputStream().use { it.copyTo(output) }
        return
    }
    val pdf = PdfDocument()
    var pages = 0
    fun append(bitmap: Bitmap) {
        try {
            val scale = 842f / maxOf(bitmap.width, bitmap.height)
            val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(w, h, ++pages).create())
            try {
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawBitmap(bitmap, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            } finally { pdf.finishPage(page) }
        } finally { bitmap.recycle() }
    }
    try {
        for (part in parts) {
            currentCoroutineContext().ensureActive()
            if (part.extension == "pdf") {
                ParcelFileDescriptor.open(part.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        require(renderer.pageCount > 0)
                        repeat(renderer.pageCount) { index ->
                            currentCoroutineContext().ensureActive()
                            renderer.openPage(index).use { page ->
                                val scale = 2480f / maxOf(page.width, page.height)
                                val image = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1),
                                    (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                                image.eraseColor(Color.WHITE)
                                page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                append(image)
                            }
                        }
                    }
                }
            } else {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(part.file.path, options)
                options.inSampleSize = 1
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 3508) options.inSampleSize *= 2
                options.inJustDecodeBounds = false
                append(requireNotNull(BitmapFactory.decodeFile(part.file.path, options)))
            }
        }
        pdf.writeTo(output)
    } finally { pdf.close() }
}
