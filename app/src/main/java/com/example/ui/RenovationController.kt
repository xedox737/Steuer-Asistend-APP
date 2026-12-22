package com.example.ui

import com.example.data.AppDatabase
import com.example.data.PropertyMetadata
import com.example.data.RenovationReviewStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class RenovationController(
    private val database: AppDatabase,
    private val renovationStore: RenovationReviewStore,
    private val scope: CoroutineScope,
    private val getWohneinheitenForProperty: (PropertyMetadata) -> List<WohneinheitStatus>,
    private val reportDirectory: () -> File,
) {
    private val _renovationError = MutableStateFlow<String?>(null)
    val error = _renovationError.asStateFlow()

    fun clearRenovationError() { _renovationError.value = null }

    fun saveRenovationMeasure(measure: com.example.data.RenovationMeasure, onSaved: () -> Unit) {
        com.example.data.OfflineBackupCoordinator.shared.launch(scope) {
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val property = requireNotNull(database.propertyDao().getPropertyByPropertyId(measure.propertyId)) { "Bitte eine gültige Immobilie wählen." }
                    require(measure.unitId.isBlank() || getWohneinheitenForProperty(property).any { it.unitId == measure.unitId }) { "Die Einheit gehört nicht zur gewählten Immobilie." }
                    val documents = database.managedDocumentDao().getAll().associateBy { it.documentId }
                    val existingRefs = renovationStore.snapshot.value.measures.firstOrNull { it.id == measure.id }?.evidence.orEmpty()
                    require(measure.evidence.all { it in existingRefs || documents[it.documentId]?.propertyId == property.propertyId }) { "Ein Nachweis fehlt oder gehört zu einem anderen Objekt." }
                    renovationStore.saveMeasure(measure)
                }
                _renovationError.value = null
                onSaved()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _renovationError.value = e.message ?: "Die Maßnahme konnte nicht gespeichert werden." }
        }
    }

    fun saveRenovationRelation(relation: com.example.data.RenovationReceiptRelation, onSaved: () -> Unit) {
        com.example.data.OfflineBackupCoordinator.shared.launch(scope) {
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val receipt = database.receiptDao().getActiveCandidates(relation.receiptInternalId).singleOrNull()
                    require(receipt?.propertyId == relation.propertyId) { "Beleg und Immobilie passen nicht zusammen. Bitte die Zuordnung erneut prüfen." }
                    val measure = renovationStore.snapshot.value.measures.firstOrNull { it.id == relation.renovationMeasureId }
                    require(measure?.unitId.isNullOrBlank() || measure?.unitId == receipt?.unitId) { "Beleg und Maßnahme gehören zu unterschiedlichen Einheiten." }
                    require(relation.confirmedNetAmount == null || relation.confirmedNetAmount <= kotlin.math.abs(receipt!!.bruttobetrag) + 0.01) { "Der Nettobetrag darf den Bruttobetrag nicht übersteigen." }
                    renovationStore.saveRelation(relation)
                }
                _renovationError.value = null
                onSaved()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _renovationError.value = e.message ?: "Die Belegzuordnung konnte nicht gespeichert werden." }
        }
    }

    fun exportRenovationReport(propertyId: String, onCreated: (File) -> Unit) {
        com.example.data.OfflineBackupCoordinator.shared.launch(scope) {
            try {
                val file = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    renovationStore.refresh()
                    val property = requireNotNull(database.propertyDao().getPropertyByPropertyId(propertyId)) { "Die Immobilie ist nicht verfügbar." }
                    val documents = database.managedDocumentDao().getAll()
                    val summary = com.example.data.RenovationReviewCalculator.calculate(property,
                        database.receiptDao().getAllReceiptsList(), renovationStore.snapshot.value, documents)
                    val lines = com.example.util.RenovationAdvisorReport.lines(summary,
                        getWohneinheitenForProperty(property).associate { it.unitId to it.name }, documents)
                    val folder = reportDirectory().apply { mkdirs() }
                    File(folder, "Sanierungspruefung-${java.util.UUID.randomUUID()}.pdf").apply {
                        writeBytes(com.example.util.PdfExporter.createRenovationReviewPdf(lines))
                    }
                }
                onCreated(file)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _renovationError.value = e.message ?: "Der Bericht konnte nicht erstellt werden." }
        }
    }
}
