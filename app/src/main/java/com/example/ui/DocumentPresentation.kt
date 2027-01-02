package com.example.ui


import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.ManagedDocument
import com.example.data.PropertyMetadata
import org.json.JSONObject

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

internal fun documentDisplayTitle(document: ManagedDocument, property: PropertyMetadata?): String {
    val raw = document.title.ifBlank { document.originalFilename.substringBeforeLast('.') }.trim()
    val type = documentTypeLabel(document)
    if (type == "Exposé" && (raw.startsWith("PDF-Exposé", true) || raw.matches(Regex(".*#\\d+.*")))) {
        val propertyName = property?.name?.substringBefore(" (")?.takeIf(String::isNotBlank)
        return listOfNotNull("Exposé", propertyName).joinToString(" ")
    }
    return raw.ifBlank { type }
}

internal fun documentTypeLabel(document: ManagedDocument): String = com.example.app.dokumente.Dokumentart.bezeichnung(document)

internal fun documentAssignmentLabel(document: ManagedDocument, property: PropertyMetadata?, units: List<WohneinheitStatus>): String {
    val id = document.unitId?.takeIf(String::isNotBlank) ?: return "Gesamtobjekt"
    return units.firstOrNull {
        it.unitId == id || PropertyUnitScopedData.stableUnitId(property?.propertyId.orEmpty(), it) == id
    }?.label?.takeIf(String::isNotBlank)
        ?: units.firstOrNull { it.unitId == id }?.name
        ?: "Wohneinheit"
}

/** Nur was der Nutzer selbst geschrieben hat. */
internal fun customDocumentDescription(document: ManagedDocument): String? = runCatching {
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
            if (value.isNotBlank()) result += (com.example.app.dokumente.DokumentFelder.name(key) ?: prettyFieldLabel(key)) to value
        }
    }
    if (result.isNotEmpty()) return result.distinctBy { it.first.lowercase() }

    // Ohne bestätigte Werte und ohne KI: was die Regeln im Text finden.
    val art = com.example.app.dokumente.Dokumentart.von(document)
    return com.example.app.dokumente.DokumentLesen.lesen(document.ocrText, java.time.LocalDate.now(), art).angaben
        .map { (if (it.sicher) it.name else "${it.name} (bitte prüfen)") to it.wert }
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

internal fun shareManagedDocument(context: Context, document: ManagedDocument) {
    val file = documentFile(context, document) ?: return
    val uri = FileProvider.getUriForFile(context, context.packageName + ".provider", file)
    val intent = Intent(Intent.ACTION_SEND).setType(document.mimeType.ifBlank { "*/*" }).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(Intent.createChooser(intent, "Dokument teilen")) }
}
