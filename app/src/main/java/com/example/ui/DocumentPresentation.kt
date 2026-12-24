package com.example.ui


import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.example.data.ManagedDocument
import com.example.data.ManagedDocumentType
import com.example.data.PropertyMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class DocumentPreviewState(val bitmap: Bitmap? = null, val pageCount: Int = 0)

internal data class DocumentReviewContextResult(
    val confirmedUnitId: String?,
    val error: String? = null
) {
    val allowed: Boolean get() = error == null
}

internal object DocumentReviewContextPolicy {
    fun validate(
        document: ManagedDocument,
        property: PropertyMetadata?,
        units: List<WohneinheitStatus>,
        requestedUnitId: String?
    ): DocumentReviewContextResult {
        if (property == null || property.propertyId != document.propertyId) {
            return DocumentReviewContextResult(
                confirmedUnitId = null,
                error = "Die zugehörige Immobilie ist nicht mehr verfügbar. Die Prüfung wurde nicht übernommen."
            )
        }
        val normalizedUnitId = requestedUnitId?.takeIf(String::isNotBlank)
        if (normalizedUnitId != null) {
            val validUnitIds = units.map {
                PropertyUnitScopedData.stableUnitId(document.propertyId, it)
            }.toSet()
            if (normalizedUnitId !in validUnitIds) {
                return DocumentReviewContextResult(
                    confirmedUnitId = null,
                    error = "Die zugehörige Wohneinheit ist nicht mehr verfügbar. Die Prüfung wurde nicht übernommen."
                )
            }
        }
        return DocumentReviewContextResult(normalizedUnitId)
    }
}

internal object DocumentReviewPresentation {
    fun isPendingFor(
        documentId: String,
        review: Pair<String, com.example.api.ManagedDocumentAiResult>?
    ): Boolean = review?.first == documentId

    fun shouldShowDialog(
        documentId: String,
        review: Pair<String, com.example.api.ManagedDocumentAiResult>?,
        dismissedDocumentIds: Set<String>
    ): Boolean = isPendingFor(documentId, review) && documentId !in dismissedDocumentIds

    fun propertyFor(
        document: ManagedDocument,
        properties: List<PropertyMetadata>,
        current: PropertyMetadata?
    ): PropertyMetadata? =
        properties.firstOrNull { it.propertyId == document.propertyId }
            ?: current?.takeIf { it.propertyId == document.propertyId }
}

@Composable
internal fun rememberDocumentPreview(document: ManagedDocument) =
    produceState(DocumentPreviewState(), document.localUri, document.updatedAt, document.mimeType) {
        value = withContext(Dispatchers.IO) { loadPreview(document) }
    }

private fun loadPreview(document: ManagedDocument): DocumentPreviewState {
    if (document.localUri.isBlank()) return DocumentPreviewState()
    val file = runCatching { com.example.data.LocalOriginalPath.resolveCurrent(document.localUri) }.getOrNull() ?: return DocumentPreviewState()
    if (!file.isFile) return DocumentPreviewState()
    return try {
        if (document.mimeType == "application/pdf" || file.extension.equals("pdf", true)) {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(descriptor)
            try {
                if (renderer.pageCount == 0) return DocumentPreviewState()
                val page = renderer.openPage(0)
                try {
                    val width = 720
                    val height = (page.height * (width.toFloat() / page.width.toFloat())).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(AndroidColor.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    DocumentPreviewState(bitmap, renderer.pageCount)
                } finally {
                    page.close()
                }
            } finally {
                renderer.close()
                descriptor.close()
            }
        } else if (document.mimeType.startsWith("image/")) {
            DocumentPreviewState(BitmapFactory.decodeFile(file.absolutePath), 1)
        } else DocumentPreviewState()
    } catch (_: Exception) {
        DocumentPreviewState()
    }
}

internal fun documentDisplayTitle(document: ManagedDocument, property: PropertyMetadata?): String {
    val raw = document.title.ifBlank { document.originalFilename.substringBeforeLast('.') }.trim()
    val type = documentTypeLabel(document)
    if (type == "Exposé" && (raw.startsWith("PDF-Exposé", true) || raw.matches(Regex(".*#\\d+.*")))) {
        val propertyName = property?.name?.substringBefore(" (")?.takeIf(String::isNotBlank)
        return listOfNotNull("Exposé", propertyName).joinToString(" ")
    }
    return raw.ifBlank { type }
}

internal fun documentDisplayDescription(document: ManagedDocument, property: PropertyMetadata?, assignment: String): String {
    customDocumentDescription(document)?.takeIf(String::isNotBlank)?.let { return it }
    val type = documentTypeLabel(document)
    val compactOcr = document.ocrText
        .replace(Regex("\\[Seite \\d+]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    return when (type) {
        "Exposé" -> {
            val place = Regex("\\b\\d{5}\\s+[A-ZÄÖÜ][A-Za-zÄÖÜäöüß-]+").find(compactOcr)?.value
            val objectType = when {
                compactOcr.contains("Mehrfamilienhaus", true) -> "Mehrfamilienhaus"
                compactOcr.contains("Einfamilienhaus", true) -> "Einfamilienhaus"
                else -> property?.name?.substringBefore(" (") ?: "Immobilie"
            }
            if (compactOcr.isBlank()) {
                "Exposé für $objectType. Texterkennung wird vorbereitet."
            } else {
                buildString {
                    append(objectType)
                    place?.let { append(" in $it") }
                    append(". Objekt- und Eckdaten erkannt.")
                }
            }
        }
        "Mietvertrag" -> "Mietvertrag für $assignment mit erkannten Vertrags- und Mietdaten."
        "Rechnung" -> "Rechnung mit erkanntem Inhalt, Rechnungsdatum und relevanten Angaben."
        "Energieausweis" -> "Energieausweis mit erkannten Gebäude- und Energiedaten."
        "Grundriss" -> "Grundriss bzw. Planunterlage für $assignment."
        else -> compactOcr.take(150).takeIf(String::isNotBlank) ?: ("Dokument für " + (property?.name ?: "diese Immobilie") + ".")
    }
}

internal fun documentTypeLabel(document: ManagedDocument): String {
    val text = document.title + " " + document.originalFilename + " " + document.ocrText.take(600)
    if (text.contains("exposé", true) || text.contains("expose", true)) return "Exposé"
    return when (runCatching { ManagedDocumentType.valueOf(document.documentType) }.getOrDefault(ManagedDocumentType.SONSTIGES)) {
        ManagedDocumentType.KAUFVERTRAG -> "Kaufvertrag"
        ManagedDocumentType.NOTARUNTERLAGE -> "Notarunterlage"
        ManagedDocumentType.GRUNDBUCHAUSZUG -> "Grundbuchauszug"
        ManagedDocumentType.ENERGIEAUSWEIS -> "Energieausweis"
        ManagedDocumentType.MIETVERTRAG -> "Mietvertrag"
        ManagedDocumentType.UEBERGABEPROTOKOLL -> "Übergabeprotokoll"
        ManagedDocumentType.DARLEHENSVERTRAG -> "Darlehensvertrag"
        ManagedDocumentType.ZINSBESCHEINIGUNG -> "Zinsbescheinigung"
        ManagedDocumentType.VERSICHERUNGSPOLICE -> "Versicherung"
        ManagedDocumentType.GRUNDSTEUERDOKUMENT -> "Grundsteuer"
        ManagedDocumentType.KAUFPREISAUFTEILUNG -> "Kaufpreisaufteilung"
        ManagedDocumentType.RECHNUNG -> "Rechnung"
        ManagedDocumentType.KASSENBON -> "Kassenbon"
        ManagedDocumentType.SANIERUNGSUNTERLAGE -> "Sanierungsunterlage"
        ManagedDocumentType.BAUUNTERLAGE -> "Bauunterlage"
        ManagedDocumentType.GRUNDRISS -> "Grundriss"
        ManagedDocumentType.WOHNFLAECHENBERECHNUNG -> "Wohnflächenberechnung"
        ManagedDocumentType.PV_UNTERLAGE -> "PV-Unterlage"
        ManagedDocumentType.SONSTIGES -> "Unterlage"
    }
}

internal fun documentAssignmentLabel(document: ManagedDocument, property: PropertyMetadata?, units: List<WohneinheitStatus>): String {
    val id = document.unitId?.takeIf(String::isNotBlank) ?: return "Gesamtobjekt"
    return units.firstOrNull {
        it.unitId == id || PropertyUnitScopedData.stableUnitId(property?.propertyId.orEmpty(), it) == id
    }?.label?.takeIf(String::isNotBlank)
        ?: units.firstOrNull { it.unitId == id }?.name
        ?: "Wohneinheit"
}

private fun customDocumentDescription(document: ManagedDocument): String? = runCatching {
    JSONObject(document.extractedFieldsJson.ifBlank { "{}" }).optString("_displayDescription").takeIf(String::isNotBlank)
}.getOrNull()

internal fun extractedDocumentFields(document: ManagedDocument): List<Pair<String, String>> {
    val result = mutableListOf<Pair<String, String>>()
    val json = runCatching { JSONObject(document.extractedFieldsJson.ifBlank { "{}" }) }.getOrNull()

    val fields = json?.optJSONArray("fields")
    if (fields != null) {
        for (index in 0 until fields.length()) {
            val field = fields.optJSONObject(index) ?: continue
            val label = field.optString("label").ifBlank { field.optString("key") }
            val value = field.optString("value").ifBlank { field.optString("detectedValue") }
            if (label.isNotBlank() && value.isNotBlank()) result += label to value
        }
    } else if (json != null) {
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.startsWith("_")) continue
            val value = json.optString(key)
            if (value.isNotBlank()) result += prettyFieldLabel(key) to value
        }
    }
    if (result.isNotEmpty()) return result.distinctBy { it.first.lowercase() }

    val compact = document.ocrText.replace(Regex("\\s+"), " ").trim()
    if (compact.isBlank()) return emptyList()

    Regex("\\b(\\d{5}\\s+[A-ZÄÖÜ][A-Za-zÄÖÜäöüß-]+)")
        .find(compact)?.groupValues?.getOrNull(1)?.let { result += "Ort" to it }

    when {
        compact.contains("Mehrfamilienhaus", true) -> result += "Objektart" to "Mehrfamilienhaus"
        compact.contains("Einfamilienhaus", true) -> result += "Objektart" to "Einfamilienhaus"
    }

    Regex("Kaufpreis\\s*:?\\s*([0-9.]+(?:,[0-9]{1,2})?\\s*€?)", RegexOption.IGNORE_CASE)
        .find(compact)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)?.let { result += "Kaufpreis" to it.trim() }
    Regex("Wohnfläche\\s*:?\\s*(?:ca\\.?\\s*)?([0-9.,]+\\s*m²)", RegexOption.IGNORE_CASE)
        .find(compact)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)?.let { result += "Wohnfläche" to it.trim() }
    Regex("Zimmer\\s*:?\\s*([0-9]+)", RegexOption.IGNORE_CASE)
        .find(compact)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)?.let { result += "Zimmer" to it.trim() }
    Regex("(?:Wohnungen|Wohneinheiten)\\s*:?\\s*([0-9]+)", RegexOption.IGNORE_CASE)
        .find(compact)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)?.let { result += "Wohnungen" to it.trim() }
    Regex("Garagen\\s*:?\\s*([0-9]+)", RegexOption.IGNORE_CASE)
        .find(compact)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)?.let { result += "Garagen" to it.trim() }

    return result.distinctBy { it.first.lowercase() }
}

private fun prettyFieldLabel(key: String): String = key
    .replace("_", " ")
    .split(" ")
    .joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

internal fun openManagedDocument(context: Context, document: ManagedDocument) {
    if (document.localUri.isBlank()) return
    val file = com.example.data.LocalOriginalPath.resolve(context, document.localUri)
    if (!file.isFile) return
    val uri = FileProvider.getUriForFile(context, context.packageName + ".provider", file)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, document.mimeType.ifBlank { "*/*" })
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(intent) }
}
