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
import com.example.api.LokaleKiAnschluss
import com.example.api.LokaleKiFehltException
import com.example.api.ManagedDocumentAiResult
import com.example.api.ReceiptAnalysisProvider
import com.example.api.RentYieldOptimizationReport
import com.example.api.TaxPlausibilityReport
import com.example.data.Receipt

/** Einzige Stelle, die entscheidet, welcher Anbieter arbeitet. */
internal object KiAnbieter {
    fun reading(context: Context, state: AiProviderState = AiProviderSettings.loadState(context)): AiProvider = if (!state.aiEnabled) DisabledProvider(state.provider) else when (state.provider) {
        ReceiptAnalysisProvider.GEMINI -> GeminiProvider { AiProviderSettings.getGeminiKey(context) }
        ReceiptAnalysisProvider.OPENAI, ReceiptAnalysisProvider.CLAUDE, ReceiptAnalysisProvider.GROK -> cloud(context, state)
        ReceiptAnalysisProvider.LOKAL -> LokaleKiAnschluss.modul?.anbieter(context) ?: LokaleKiFehlt
    }

    private fun cloud(context: Context, state: AiProviderState) = when (state.provider) {
        ReceiptAnalysisProvider.CLAUDE -> CloudProvider(state.provider, ClaudeClient) { AiProviderSettings.getClaudeKey(context) }
        ReceiptAnalysisProvider.GROK -> CloudProvider(state.provider, GrokClient) { AiProviderSettings.getGrokKey(context) }
        else -> CloudProvider(ReceiptAnalysisProvider.OPENAI, OpenAiClient, state.openAiModel) { AiProviderSettings.getOpenAiKey(context) }
    }

    /** Kurzer Text vom gewählten Anbieter. */
    suspend fun formulate(context: Context, state: AiProviderState, task: String): String? {
        if (!state.aiEnabled) throw AiDisabledException()
        return when (state.provider) {
            ReceiptAnalysisProvider.GEMINI -> (AiProviderSettings.getGeminiKey(context) ?: throw GeminiAnalysisException.KeyMissing()).useOnce { GeminiClient.answerText(it, task) }
            ReceiptAnalysisProvider.OPENAI, ReceiptAnalysisProvider.CLAUDE, ReceiptAnalysisProvider.GROK -> cloud(context, state).formulate(task)
            ReceiptAnalysisProvider.LOKAL -> (LokaleKiAnschluss.modul ?: throw LokaleKiFehltException()).formulieren(context, task)
        }
    }

    /**
     * Die Auswertungen gibt es bisher nur bei Gemini, auch wenn OpenAI für Belege gewählt ist. Wer die lokale KI, Claude oder Grok
     * gewählt hat, bekommt keine: Dann geht nichts unbemerkt an Gemini, auch wenn noch ein Schlüssel hinterlegt ist.
     */
    fun evaluation(context: Context): AiEvaluation = GeminiProvider { evaluationKey(context) }
    internal fun evaluationKey(context: Context): CharArray? {
        val state = AiProviderSettings.loadState(context)
        return if (state.aiEnabled && (state.provider == ReceiptAnalysisProvider.GEMINI || state.provider == ReceiptAnalysisProvider.OPENAI)) AiProviderSettings.getGeminiKey(context) else null
    }
}

private object LokaleKiFehlt : AiProvider {
    override val kind = ReceiptAnalysisProvider.LOKAL
    override suspend fun readReceipt(text: String?, pages: List<Bitmap>, learnedRules: String?) = throw LokaleKiFehltException()
    override suspend fun readDocument(ocrText: String, propertyContext: String) = throw LokaleKiFehltException()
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

/** OpenAI, Claude und Grok: gleiche Aufgaben, nur Adresse und Format unterscheiden sich (siehe [CloudClient]). */
internal class CloudProvider(override val kind: ReceiptAnalysisProvider, private val client: CloudClient, private val model: String = "", private val key: () -> CharArray?) : AiProvider {
    private suspend fun <T> required(block: suspend (CharArray) -> T): T = (key()
        ?: throw CloudAnalysisException("Bitte in den KI-Einstellungen einen API-Schlüssel für ${kind.titel} speichern.", "KEY_MISSING")).useOnce(block)

    override suspend fun readReceipt(text: String?, pages: List<Bitmap>, learnedRules: String?): ExtractedReceipt? = required {
        client.analyzeReceipt(it, model, receiptText = text, bitmaps = pages, userLearnedRulesContext = learnedRules)
    }
    override suspend fun readDocument(ocrText: String, propertyContext: String): ManagedDocumentAiResult? = required {
        client.analyzeManagedDocument(it, model, ocrText, propertyContext = propertyContext)
    }
    suspend fun formulate(task: String): String = required { client.answerText(it, model, task) }
}
