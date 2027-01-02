package com.example.data

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import com.example.app.belege.BelegTextStueck
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/** Eine Belegdatei zum Lesen. [bilder] sind die gezeigten Seiten, bei Fotos mit dem Zuschnitt des Nutzers. */
internal class ReceiptTextSource(val file: File?, val isPdf: Boolean, val bilder: List<Bitmap>)

/** Liest Text mit der Texterkennung auf dem Gerät, für Belege und Dokumente. Es werden keine Bilder verschickt; Originale bleiben unverändert. */
internal class ReceiptTextReader(private val maxSeiten: Int = MAX_PAGES) {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Je Seite die erkannten Textstücke mit ihrer Lage. */
    suspend fun read(sources: List<ReceiptTextSource>): List<List<BelegTextStueck>> = sources.flatMap { source ->
        if (source.isPdf && source.file?.isFile == true) readPdf(source.file)
        else rotation(source.file).let { rotation -> source.bilder.map { recognize(it, rotation) } }
    }

    // Die Anzeige rendert PDF-Seiten mit 72 dpi, das ist für kleine Schrift zu grob.
    private suspend fun readPdf(file: File): List<List<BelegTextStueck>> =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                (0 until renderer.pageCount.coerceAtMost(maxSeiten)).map { index ->
                    renderer.openPage(index).use { page ->
                        val scale = LONG_SIDE / maxOf(page.width, page.height, 1)
                        val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(32), (page.height * scale).toInt().coerceAtLeast(32), Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            recognize(bitmap, 0)
                        } finally { bitmap.recycle() }
                    }
                }
            }
        }

    private suspend fun recognize(bitmap: Bitmap, rotation: Int): List<BelegTextStueck> =
        recognizer.process(InputImage.fromBitmap(bitmap, rotation)).await().textBlocks.flatMap { it.lines }.mapNotNull { line ->
            line.boundingBox?.let { box -> stueck(line.text, box, line.cornerPoints) }
        }

    /** Die Eckpunkte (oben links, dann im Uhrzeigersinn) folgen der Schrift, der Rahmen nicht. */
    private fun stueck(text: String, box: Rect, ecken: Array<Point>?): BelegTextStueck {
        val gerade = BelegTextStueck(text, box.left, box.top, box.right, box.bottom)
        if (ecken == null || ecken.size != 4) return gerade
        val breite = ecken[1].x - ecken[0].x
        val neigung = if (breite > 0) (ecken[1].y - ecken[0].y).toFloat() / breite else return gerade
        if (abs(neigung) > MAX_SLOPE) return gerade
        return gerade.copy(neigung = neigung, schrifthoehe = hypot((ecken[3].x - ecken[0].x).toFloat(), (ecken[3].y - ecken[0].y).toFloat()).toInt())
    }

    /** Handyfotos liegen oft quer in der Datei und tragen nur einen Drehhinweis. */
    private fun rotation(file: File?): Int = runCatching {
        when (ExifInterface(requireNotNull(file).absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }.getOrDefault(0)

    private companion object {
        const val MAX_PAGES = 5
        const val LONG_SIDE = 2400f
        /** Etwa 20 Grad; steiler steht nur Text, der nicht zur Seite gehört. */
        const val MAX_SLOPE = 0.36f
    }
}
