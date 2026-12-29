package com.example.api

import android.content.Context
import android.graphics.Bitmap
import com.example.data.Receipt
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

// Was die App von einer KI erwartet. Die Anbieter selbst stehen im Paket `ki` und werden nur über `KiAnschluss` erreicht.

/** Fehler eines KI-Anbieters. [userMessage] ist für die Anzeige gedacht und enthält keine Zugangsdaten. */
abstract class AiAnalysisException(val userMessage: String, val errorCode: String) : Exception(userMessage)

/**
 * Gemeinsame Schnittstelle aller KI-Anbieter zum Lesen von Belegen und Dokumenten. Das Ergebnis ist immer ein Vorschlag;
 * gespeichert wird erst nach der Prüfung. Ein fehlender Schlüssel wird als [AiAnalysisException] gemeldet.
 */
interface AiProvider {
    val kind: ReceiptAnalysisProvider
    suspend fun readReceipt(text: String?, pages: List<Bitmap>, learnedRules: String?): ExtractedReceipt?
    suspend fun readDocument(ocrText: String, propertyContext: String): ManagedDocumentAiResult?
}

/** Auswertungen über den eigenen Bestand. Ohne hinterlegten Schlüssel liefern alle Funktionen `null`. */
interface AiEvaluation {
    suspend fun answerQuestion(question: String, receipts: List<Receipt>): AiSearchResult?
    suspend fun checkTaxPlausibility(receipts: List<Receipt>, buildingValue: Double, purchaseDate: String): TaxPlausibilityReport?
    suspend fun optimizeRent(location: String, unitsInfo: String, receipts: List<Receipt>): RentYieldOptimizationReport?
    suspend fun assessDamage(photo: Bitmap, description: String): DamageAssessmentResult?
    suspend fun analyzeContract(photo: Bitmap?, text: String?): ContractAnalysisResult?
    suspend fun matchStatement(statement: String, receipts: List<Receipt>, tenantsInfo: String): BankStatementReconciliationResult?
    suspend fun estimateDistance(start: String, via: String, end: String, routeType: String): Double?
}

class AiDisabledException : AiAnalysisException("KI ist ausgeschaltet. Du kannst sie unter Mehr → Einstellungen → KI-Einstellungen wieder einschalten.", "AI_DISABLED")

/** Steht an der Stelle der KI, solange sie ausgeschaltet oder das Modul nicht eingebaut ist. */
internal class DisabledProvider(override val kind: ReceiptAnalysisProvider) : AiProvider {
    override suspend fun readReceipt(text: String?, pages: List<Bitmap>, learnedRules: String?) = throw AiDisabledException()
    override suspend fun readDocument(ocrText: String, propertyContext: String) = throw AiDisabledException()
}

/** Auswertungen ohne KI: Alle Funktionen liefern `null`, die App rechnet und sucht dann selbst. */
internal object NoEvaluation : AiEvaluation {
    override suspend fun answerQuestion(question: String, receipts: List<Receipt>): AiSearchResult? = null
    override suspend fun checkTaxPlausibility(receipts: List<Receipt>, buildingValue: Double, purchaseDate: String): TaxPlausibilityReport? = null
    override suspend fun optimizeRent(location: String, unitsInfo: String, receipts: List<Receipt>): RentYieldOptimizationReport? = null
    override suspend fun assessDamage(photo: Bitmap, description: String): DamageAssessmentResult? = null
    override suspend fun analyzeContract(photo: Bitmap?, text: String?): ContractAnalysisResult? = null
    override suspend fun matchStatement(statement: String, receipts: List<Receipt>, tenantsInfo: String): BankStatementReconciliationResult? = null
    override suspend fun estimateDistance(start: String, via: String, end: String, routeType: String): Double? = null
}

@JsonClass(generateAdapter = true)
data class ExtractedReceipt(
    @Json(name = "aussteller") val aussteller: String = "",
    @Json(name = "datum") val datum: String = "", // YYYY-MM-DD
    @Json(name = "uhrzeit") val uhrzeit: String = "", // HH:MM or empty
    @Json(name = "bruttobetrag") val bruttobetrag: Double = 0.0,
    @Json(name = "hauptkategorie") val hauptkategorie: String = "",
    @Json(name = "unterkategorie") val unterkategorie: String = "",
    @Json(name = "kontoNr") val kontoNr: String = "",
    @Json(name = "beschreibung") val beschreibung: String = "",
    @Json(name = "isEigenleistungSanierung") val isEigenleistungSanierung: Boolean = false,
    @Json(name = "wohneinheit") val wohneinheit: String = "",
    @Json(name = "mieter") val mieter: String = "",
    @Json(name = "zahlungsart") val zahlungsart: String = "Unbekannt",
    @Json(name = "positionen") val positionen: List<com.example.data.ReceiptItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AiSearchResult(
    @Json(name = "answer") val answer: String = "",
    @Json(name = "totalAmount") val totalAmount: Double? = null,
    @Json(name = "matchingReceiptIds") val matchingReceiptIds: List<Long> = emptyList()
)

@JsonClass(generateAdapter = true)
data class TaxFinding(
    @Json(name = "category") val category: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "description") val description: String = "",
    @Json(name = "severity") val severity: String = "INFO", // INFO, WARNUNG, GEFAHR
    @Json(name = "actionRecommendation") val actionRecommendation: String = ""
)

@JsonClass(generateAdapter = true)
data class TaxPlausibilityReport(
    @Json(name = "overallStatus") val overallStatus: String = "OK",
    @Json(name = "sanierungCostSum") val sanierungCostSum: Double = 0.0,
    @Json(name = "sanierungCostLimit") val sanierungCostLimit: Double = 0.0,
    @Json(name = "sanierungLimitPercentage") val sanierungLimitPercentage: Double = 0.0,
    @Json(name = "is15PercentLimitExceeded") val is15PercentLimitExceeded: Boolean = false,
    @Json(name = "findings") val findings: List<TaxFinding> = emptyList(),
    @Json(name = "summaryText") val summaryText: String = ""
)

@JsonClass(generateAdapter = true)
data class UnitRentOptimization(
    @Json(name = "unitName") val unitName: String = "",
    @Json(name = "currentRent") val currentRent: Double = 0.0,
    @Json(name = "suggestedRent") val suggestedRent: Double = 0.0,
    @Json(name = "reasoning") val reasoning: String = "",
    @Json(name = "legalBasis") val legalBasis: String = ""
)

@JsonClass(generateAdapter = true)
data class RentYieldOptimizationReport(
    @Json(name = "currentTotalRentNet") val currentTotalRentNet: Double = 0.0,
    @Json(name = "recommendedTotalRentNet") val recommendedTotalRentNet: Double = 0.0,
    @Json(name = "currentGrossYieldPct") val currentGrossYieldPct: Double = 0.0,
    @Json(name = "potentialGrossYieldPct") val potentialGrossYieldPct: Double = 0.0,
    @Json(name = "unitOptimizations") val unitOptimizations: List<UnitRentOptimization> = emptyList(),
    @Json(name = "summaryText") val summaryText: String = ""
)

@JsonClass(generateAdapter = true)
data class DamageAssessmentResult(
    @Json(name = "damageTitle") val damageTitle: String = "",
    @Json(name = "severity") val severity: String = "Mittel",
    @Json(name = "taxCategory") val taxCategory: String = "Erhaltungsaufwand",
    @Json(name = "estimatedRepairCostRange") val estimatedRepairCostRange: String = "",
    @Json(name = "urgency") val urgency: String = "Normal",
    @Json(name = "recommendedAction") val recommendedAction: String = "",
    @Json(name = "craftsmanDraftLetter") val craftsmanDraftLetter: String = ""
)

@JsonClass(generateAdapter = true)
data class ContractAnalysisResult(
    @Json(name = "contractType") val contractType: String = "Mietvertrag",
    @Json(name = "parties") val parties: String = "",
    @Json(name = "startDate") val startDate: String = "",
    @Json(name = "noticePeriod") val noticePeriod: String = "",
    @Json(name = "rentAdjustmentClause") val rentAdjustmentClause: String = "",
    @Json(name = "depositTerms") val depositTerms: String = "",
    @Json(name = "importantClauses") val importantClauses: List<String> = emptyList(),
    @Json(name = "riskFlags") val riskFlags: List<String> = emptyList(),
    @Json(name = "summary") val summary: String = ""
)

@JsonClass(generateAdapter = true)
data class BankStatementMatchItem(
    @Json(name = "date") val date: String = "",
    @Json(name = "counterparty") val counterparty: String = "",
    @Json(name = "amount") val amount: Double = 0.0,
    @Json(name = "isIncome") val isIncome: Boolean = false,
    @Json(name = "purpose") val purpose: String = "",
    @Json(name = "matchedReceiptId") val matchedReceiptId: Long? = null,
    @Json(name = "matchedTenantName") val matchedTenantName: String? = null,
    @Json(name = "status") val status: String = "MATCHED", // MATCHED, MISSING_RECEIPT, RENT_ARREARS, UNMATCHED
    @Json(name = "notes") val notes: String = ""
)

@JsonClass(generateAdapter = true)
data class BankStatementReconciliationResult(
    @Json(name = "period") val period: String = "",
    @Json(name = "totalIncoming") val totalIncoming: Double = 0.0,
    @Json(name = "totalOutgoing") val totalOutgoing: Double = 0.0,
    @Json(name = "matchedCount") val matchedCount: Int = 0,
    @Json(name = "missingReceiptsCount") val missingReceiptsCount: Int = 0,
    @Json(name = "rentArrearsCount") val rentArrearsCount: Int = 0,
    @Json(name = "items") val items: List<BankStatementMatchItem> = emptyList(),
    @Json(name = "summary") val summary: String = ""
)
