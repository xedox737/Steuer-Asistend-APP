package com.example.ui

import android.app.Application
import com.example.data.AppDatabase
import com.example.data.RenovationMeasure
import com.example.data.RenovationReceiptRelation
import com.example.data.RenovationReviewStore
import com.example.data.RenovationReviewCalculator
import com.example.ui.WohneinheitStatus
import com.example.data.PropertyMetadata
import com.example.util.PdfExporter
import com.example.util.RenovationAdvisorReport
import java.io.File

/**
 * Extracted renovation domain actions. ReceiptViewModel keeps the StateFlow/UI orchestration
 * and delegates the durable work to this use-case.
 */
class RenovationActions(
    private val application: Application,
    private val database: AppDatabase,
    private val renovationStore: RenovationReviewStore,
    private val wohneinheitenForProperty: (PropertyMetadata) -> List<com.example.ui.WohneinheitStatus>
) {
    suspend fun saveMeasure(measure: RenovationMeasure): String? {
        return try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val property = requireNotNull(database.propertyDao().getPropertyByPropertyId(measure.propertyId)) {
                    "Bitte eine gültige Immobilie wählen."
                }
                require(measure.unitId.isBlank() || wohneinheitenForProperty(property).any { it.unitId == measure.unitId }) {
                    "Die Einheit gehört nicht zur gewählten Immobilie."
                }
                val documents = database.managedDocumentDao().getAll().associateBy { it.documentId }
                val existingRefs = renovationStore.snapshot.value.measures.firstOrNull { it.id == measure.id }?.evidence.orEmpty()
                require(measure.evidence.all { it in existingRefs || documents[it.documentId]?.propertyId == property.propertyId }) {
                    "Ein Nachweis fehlt oder gehört zu einem anderen Objekt."
                }
                renovationStore.saveMeasure(measure)
            }
            null
        } catch (e: Exception) {
            e.message ?: "Die Maßnahme konnte nicht gespeichert werden."
        }
    }

    suspend fun saveRelation(relation: RenovationReceiptRelation): String? {
        return try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val receipt = database.receiptDao().getAllReceiptsList().singleOrNull { it.internalId == relation.receiptInternalId }
                require(receipt?.propertyId == relation.propertyId) {
                    "Beleg und Immobilie passen nicht zusammen. Bitte die Zuordnung erneut prüfen."
                }
                val measure = renovationStore.snapshot.value.measures.firstOrNull { it.id == relation.renovationMeasureId }
                require(measure?.unitId.isNullOrBlank() || measure?.unitId == receipt?.unitId) {
                    "Beleg und Maßnahme gehören zu unterschiedlichen Einheiten."
                }
                require(relation.confirmedNetAmount == null || relation.confirmedNetAmount <= kotlin.math.abs(receipt!!.bruttobetrag) + 0.01) {
                    "Der Nettobetrag darf den Bruttobetrag nicht übersteigen."
                }
                renovationStore.saveRelation(relation)
            }
            null
        } catch (e: Exception) {
            e.message ?: "Die Belegzuordnung konnte nicht gespeichert werden."
        }
    }

    suspend fun exportReport(propertyId: String): Result<File> {
        return try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                renovationStore.refresh()
                val property = requireNotNull(database.propertyDao().getPropertyByPropertyId(propertyId)) {
                    "Die Immobilie ist nicht verfügbar."
                }
                val summary = RenovationReviewCalculator.calculate(
                    property,
                    database.receiptDao().getAllReceiptsList(),
                    renovationStore.snapshot.value,
                    database.managedDocumentDao().getAll()
                )
                val lines = RenovationAdvisorReport.lines(
                    summary,
                    wohneinheitenForProperty(property).associate { it.unitId to it.name },
                    database.managedDocumentDao().getAll()
                )
                val folder = File(application.cacheDir, "reports").apply { mkdirs() }
                val file = File(folder, "Sanierungspruefung-${java.util.UUID.randomUUID()}.pdf")
                file.writeBytes(PdfExporter.createRenovationReviewPdf(lines))
                Result.success(file)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
