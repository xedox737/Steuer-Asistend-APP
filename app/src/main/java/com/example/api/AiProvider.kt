package com.example.api

import android.content.Context
import android.graphics.Bitmap
import com.example.data.Receipt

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

/** Einzige Stelle, die entscheidet, welcher Anbieter arbeitet. Oberfläche und Fachlogik kennen nur die Schnittstellen. */
object AiProviders {
    fun reading(context: Context, state: AiProviderState = AiProviderSettings.loadState(context)): AiProvider = if (!state.aiEnabled) DisabledProvider(state.provider) else when (state.provider) {
        ReceiptAnalysisProvider.GEMINI -> GeminiProvider { AiProviderSettings.getGeminiKey(context) }
        ReceiptAnalysisProvider.OPENAI -> OpenAiProvider(state.openAiModel) { AiProviderSettings.getOpenAiKey(context) }
    }

    /** Die Auswertungen gibt es bisher nur bei Gemini, unabhängig vom gewählten Anbieter für Belege. */
    fun evaluation(context: Context): AiEvaluation = GeminiProvider {
        if (AiProviderSettings.loadState(context).aiEnabled) AiProviderSettings.getGeminiKey(context) else null
    }
}

class AiDisabledException : AiAnalysisException("KI ist ausgeschaltet. Du kannst sie unter Mehr → Einstellungen wieder einschalten.", "AI_DISABLED")

private class DisabledProvider(override val kind: ReceiptAnalysisProvider) : AiProvider {
    override suspend fun readReceipt(text: String?, pages: List<Bitmap>, learnedRules: String?) = throw AiDisabledException()
    override suspend fun readDocument(ocrText: String, propertyContext: String) = throw AiDisabledException()
}

/** Der Schlüssel liegt nur für die Dauer einer Anfrage im Speicher und wird danach überschrieben. */
private suspend fun <T> CharArray.useOnce(block: suspend (CharArray) -> T): T = try { block(this) } finally { fill('\u0000') }

internal class GeminiProvider(private val key: () -> CharArray?) : AiProvider, AiEvaluation {
    override val kind = ReceiptAnalysisProvider.GEMINI

    private suspend fun <T> required(block: suspend (CharArray) -> T): T = (key() ?: throw GeminiAnalysisException.KeyMissing()).useOnce(block)
    private suspend fun <T> optional(block: suspend (CharArray) -> T?): T? = key()?.useOnce(block)

    override suspend fun readReceipt(text: String?, pages: List<Bitmap>, learnedRules: String?) = required {
        GeminiClient.analyzeReceipt(receiptText = text, bitmaps = pages, userLearnedRulesContext = learnedRules, apiKeyOverride = it)
    }
    override suspend fun readDocument(ocrText: String, propertyContext: String) = required {
        GeminiClient.analyzeManagedDocument(ocrText, propertyContext = propertyContext, apiKeyOverride = it)
    }
    override suspend fun answerQuestion(question: String, receipts: List<Receipt>) = optional {
        GeminiClient.answerNaturalLanguageQuery(question, receipts, apiKeyOverride = it)
    }
    override suspend fun checkTaxPlausibility(receipts: List<Receipt>, buildingValue: Double, purchaseDate: String) = optional {
        GeminiClient.analyzeTaxPlausibility(receipts, buildingValue, purchaseDate, apiKeyOverride = it)
    }
    override suspend fun optimizeRent(location: String, unitsInfo: String, receipts: List<Receipt>) = optional {
        GeminiClient.optimizeRentAndYield(location, unitsInfo, receipts, apiKeyOverride = it)
    }
    override suspend fun assessDamage(photo: Bitmap, description: String) = optional {
        GeminiClient.assessDamagePhoto(photo, description, apiKeyOverride = it)
    }
    override suspend fun analyzeContract(photo: Bitmap?, text: String?) = optional {
        GeminiClient.analyzeContractDocument(photo, text, apiKeyOverride = it)
    }
    override suspend fun matchStatement(statement: String, receipts: List<Receipt>, tenantsInfo: String) = optional {
        GeminiClient.matchBankStatement(statement, receipts, tenantsInfo, apiKeyOverride = it)
    }
    override suspend fun estimateDistance(start: String, via: String, end: String, routeType: String) = optional {
        GeminiClient.estimateRouteDistance(start, via, end, routeType, apiKeyOverride = it)
    }
}

internal class OpenAiProvider(private val model: String, private val key: () -> CharArray?) : AiProvider {
    override val kind = ReceiptAnalysisProvider.OPENAI

    private suspend fun <T> required(block: suspend (CharArray) -> T): T = (key() ?: throw OpenAiAnalysisException(
        "Bitte in den KI-Anbieter-Einstellungen einen OpenAI-API-Schlüssel speichern.", "KEY_MISSING")).useOnce(block)

    override suspend fun readReceipt(text: String?, pages: List<Bitmap>, learnedRules: String?): ExtractedReceipt? = required {
        OpenAiClient.analyzeReceipt(it, model, receiptText = text, bitmaps = pages, userLearnedRulesContext = learnedRules)
    }
    override suspend fun readDocument(ocrText: String, propertyContext: String): ManagedDocumentAiResult? = required {
        OpenAiClient.analyzeManagedDocument(it, model, ocrText, propertyContext = propertyContext)
    }
}
