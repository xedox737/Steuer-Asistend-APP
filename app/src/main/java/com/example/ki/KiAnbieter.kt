package com.example.ki

import android.content.Context
import android.graphics.Bitmap
import com.example.api.AiAnalysisException
import com.example.api.AiDisabledException
import com.example.api.AiEvaluation
import com.example.api.AiProvider
import com.example.api.AiProviderSettings
import com.example.api.AiProviderState
import com.example.api.AiSearchResult
import com.example.api.BankStatementReconciliationResult
import com.example.api.ContractAnalysisResult
import com.example.api.DamageAssessmentResult
import com.example.api.DisabledProvider
import com.example.api.ExtractedReceipt
import com.example.api.ManagedDocumentAiResult
import com.example.api.ReceiptAnalysisProvider
import com.example.api.RentYieldOptimizationReport
import com.example.api.TaxPlausibilityReport
import com.example.data.Receipt

/** Einzige Stelle, die entscheidet, welcher Anbieter arbeitet. */
internal object KiAnbieter {
    fun reading(context: Context, state: AiProviderState = AiProviderSettings.loadState(context)): AiProvider = if (!state.aiEnabled) DisabledProvider(state.provider) else when (state.provider) {
        ReceiptAnalysisProvider.GEMINI -> GeminiProvider { AiProviderSettings.getGeminiKey(context) }
        ReceiptAnalysisProvider.OPENAI -> OpenAiProvider(state.openAiModel) { AiProviderSettings.getOpenAiKey(context) }
    }

    /** Kurzer Text vom gewählten Anbieter. */
    suspend fun formulate(context: Context, state: AiProviderState, task: String): String? {
        if (!state.aiEnabled) throw AiDisabledException()
        return when (state.provider) {
            ReceiptAnalysisProvider.GEMINI -> (AiProviderSettings.getGeminiKey(context) ?: throw GeminiAnalysisException.KeyMissing()).useOnce { GeminiClient.answerText(it, task) }
            ReceiptAnalysisProvider.OPENAI -> (AiProviderSettings.getOpenAiKey(context) ?: throw openAiKeyMissing()).useOnce { OpenAiClient.answerText(it, state.openAiModel, task) }
        }
    }

    /** Die Auswertungen gibt es bisher nur bei Gemini, unabhängig vom gewählten Anbieter für Belege. */
    fun evaluation(context: Context): AiEvaluation = GeminiProvider {
        if (AiProviderSettings.loadState(context).aiEnabled) AiProviderSettings.getGeminiKey(context) else null
    }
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

private fun openAiKeyMissing() = OpenAiAnalysisException("Bitte in den KI-Einstellungen einen OpenAI-API-Schlüssel speichern.", "KEY_MISSING")

internal class OpenAiProvider(private val model: String, private val key: () -> CharArray?) : AiProvider {
    override val kind = ReceiptAnalysisProvider.OPENAI

    private suspend fun <T> required(block: suspend (CharArray) -> T): T = (key() ?: throw openAiKeyMissing()).useOnce(block)

    override suspend fun readReceipt(text: String?, pages: List<Bitmap>, learnedRules: String?): ExtractedReceipt? = required {
        OpenAiClient.analyzeReceipt(it, model, receiptText = text, bitmaps = pages, userLearnedRulesContext = learnedRules)
    }
    override suspend fun readDocument(ocrText: String, propertyContext: String): ManagedDocumentAiResult? = required {
        OpenAiClient.analyzeManagedDocument(it, model, ocrText, propertyContext = propertyContext)
    }
}
