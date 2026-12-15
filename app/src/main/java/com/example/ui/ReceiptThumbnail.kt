package com.example.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/** Local preview for the list and its zoom dialog. Never persist a rendered page. */
internal fun receiptThumbnail(file: File): Bitmap? {
    if (!file.isFile || !file.canRead()) return null
    return try {
        val header = ByteArray(5)
        val pdf = file.inputStream().use { it.read(header) == header.size && header.contentEquals("%PDF-".toByteArray()) }
        if (pdf || file.extension.equals("pdf", true)) {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    if (renderer.pageCount == 0) return null
                    renderer.openPage(0).use { page ->
                        val scale = 1024f / maxOf(page.width, page.height).coerceAtLeast(1)
                        Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1),
                            (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(android.graphics.Color.WHITE)
                            page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                }
            }
        } else {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            options.inSampleSize = 1
            while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1280) options.inSampleSize *= 2
            options.inJustDecodeBounds = false
            BitmapFactory.decodeFile(file.path, options)
        }
    } catch (_: Exception) {
        null
    }
}
