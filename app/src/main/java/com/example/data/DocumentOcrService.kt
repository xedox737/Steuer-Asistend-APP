package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.app.belege.BelegText
import com.example.app.belege.BelegTextStueck
import com.google.android.gms.tasks.Task
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.InflaterInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

data class DocumentTextResult(
    val text: String,
    val status: DocumentProcessingStatus,
    val source: String,
    val errorMessage: String = ""
)

/** Best-effort embedded text reader. It never rewrites the source PDF. */
object PdfEmbeddedTextExtractor {
    fun extract(bytes: ByteArray): String {
        if (bytes.size < 5 || !bytes.copyOfRange(0, 5).contentEquals("%PDF-".toByteArray())) return ""
        val raw = bytes.toString(Charsets.ISO_8859_1)
        val chunks = mutableListOf<String>()
        Regex("stream\\r?\\n([\\s\\S]*?)\\r?\\nendstream").findAll(raw).forEach { match ->
            val headerStart = (match.range.first - 300).coerceAtLeast(0)
            val header = raw.substring(headerStart, match.range.first)
            val streamBytes = match.groupValues[1].toByteArray(Charsets.ISO_8859_1)
            val content = if (header.contains("/FlateDecode")) inflate(streamBytes) else match.groupValues[1]
            extractTextOperators(content, chunks)
        }
        if (chunks.isEmpty()) extractTextOperators(raw, chunks)
        return chunks.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    fun isUsable(text: String): Boolean = text.count(Char::isLetterOrDigit) >= 24 && text.split(Regex("\\s+")).size >= 4

    private fun inflate(bytes: ByteArray): String = runCatching {
        InflaterInputStream(ByteArrayInputStream(bytes)).use { input ->
            ByteArrayOutputStream().use { output -> input.copyTo(output); output.toByteArray().toString(Charsets.ISO_8859_1) }
        }
    }.getOrDefault("")

    private fun extractTextOperators(content: String, target: MutableList<String>) {
        Regex("""\(((?:\\.|[^\\()])*)\)\s*Tj""").findAll(content).forEach { target += decodeLiteral(it.groupValues[1]) }
        Regex("\\[(.*?)]\\s*TJ", RegexOption.DOT_MATCHES_ALL).findAll(content).forEach { array ->
            Regex("""\(((?:\\.|[^\\()])*)\)""").findAll(array.groupValues[1]).forEach { target += decodeLiteral(it.groupValues[1]) }
        }
    }

    private fun decodeLiteral(value: String): String = value
        .replace("\\\\(", "(").replace("\\\\)", ")").replace("\\\\n", " ")
        .replace("\\\\r", " ").replace("\\\\t", " ").replace("\\\\\\\\", "\\")
}

class DocumentOcrService {
    suspend fun extract(file: File, mimeType: String): DocumentTextResult = try {
        when {
            !file.exists() || !file.isFile || file.length() == 0L -> fehler("NONE", "Datei fehlt oder ist leer.")
            mimeType.startsWith("text/") -> file.readText().let { if (it.isBlank()) fehler("TEXT", "Die Textdatei ist leer.") else DocumentTextResult(it, DocumentProcessingStatus.ERFOLGREICH, "TEXT") }
            mimeType.contains("pdf", ignoreCase = true) || file.extension.equals("pdf", true) -> pdf(file)
            else -> {
                val bitmap = bild(file)
                if (bitmap == null) fehler("OCR", "Bild konnte nicht gelesen werden.")
                else try { ergebnis(ReceiptTextReader().read(listOf(ReceiptTextSource(file, false, listOf(bitmap))))) } finally { bitmap.recycle() }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fehler("OCR", e.message ?: "Texterkennung fehlgeschlagen.")
    }

    /**
     * Gelesen wird die gezeigte Seite, auch wenn die Datei selbst Text enthält: Der liegt dort oft ohne Zeilen
     * und mit vertauschten Zeichen. Er hilft nur, wenn die Seiten nicht lesbar sind.
     */
    private suspend fun pdf(file: File): DocumentTextResult {
        val gelesen = try {
            ergebnis(ReceiptTextReader(MAX_PAGES).read(listOf(ReceiptTextSource(file, true, emptyList()))))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { fehler("OCR", e.message ?: "Texterkennung fehlgeschlagen.") }
        if (gelesen.status == DocumentProcessingStatus.ERFOLGREICH) return gelesen
        val embedded = PdfEmbeddedTextExtractor.extract(file.readBytes())
        return if (PdfEmbeddedTextExtractor.isUsable(embedded)) DocumentTextResult(embedded, DocumentProcessingStatus.ERFOLGREICH, "PDF_TEXT") else gelesen
    }

    private fun ergebnis(seiten: List<List<BelegTextStueck>>): DocumentTextResult {
        val text = DocumentPageText.join(seiten)
        return if (text.isBlank()) fehler("OCR", "Kein lesbarer Text erkannt.") else DocumentTextResult(text, DocumentProcessingStatus.ERFOLGREICH, "OCR")
    }

    private fun fehler(source: String, message: String) = DocumentTextResult("", DocumentProcessingStatus.FEHLGESCHLAGEN, source, message)

    /** Sehr große Fotos werden verkleinert geladen; die Schrift bleibt dabei groß genug. */
    private fun bild(file: File): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, size)
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / (sample * 2) >= LONG_SIDE) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private companion object { const val MAX_PAGES = 50; const val LONG_SIDE = 2400 }
}

/** Erkannter Text eines Dokuments: je Seite eine Überschrift „[Seite 1]“, darunter die Zeilen wie auf dem Papier. */
internal object DocumentPageText {
    private val current = Regex("""(?m)^\[Seite \d+]$""")

    fun join(pages: List<List<BelegTextStueck>>): String = pages.mapIndexedNotNull { index, page ->
        BelegText.zeilen(page, spalten = true).filter(String::isNotBlank).takeIf { it.isNotEmpty() }?.joinToString("\n", "[Seite ${index + 1}]\n")
    }.joinToString("\n")

    /** Früher gelesener Text hatte keine Zeilen; aus ihm lässt sich kaum etwas entnehmen. */
    fun isOutdated(document: ManagedDocument): Boolean = document.ocrText.isNotBlank() && !document.mimeType.startsWith("text/") && !current.containsMatchIn(document.ocrText)
}

internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
    addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
    addOnCanceledListener { continuation.cancel() }
}
