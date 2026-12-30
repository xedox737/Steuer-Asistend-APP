package com.example.ui

import android.content.Context
import androidx.compose.runtime.Composable
import com.example.api.AiEvaluation
import com.example.api.AiProvider
import com.example.api.AiProviderSettings
import com.example.api.AiProviderState
import com.example.api.DisabledProvider
import com.example.api.NoEvaluation
import com.example.api.ReceiptAnalysisProvider

/** Was das KI-Modul der App anbietet. */
internal interface KiVertrag {
    /** Liest Belege und Dokumente mit der gewählten KI. */
    fun lesen(context: Context, state: AiProviderState): AiProvider
    fun auswerten(context: Context): AiEvaluation
    /** Beantwortet einen kurzen Auftrag als Text. Der Aufrufer ist dafür verantwortlich, dass nichts Persönliches darin steht. */
    suspend fun formulieren(context: Context, state: AiProviderState, auftrag: String): String?
    /** Eine Zeile für die App-Einstellungen, z. B. „Aktiv: Gemini“. */
    fun kurzstand(state: AiProviderState): String
    @Composable fun Einstellungen(viewModel: ReceiptViewModel, onBack: () -> Unit)
    @Composable fun Belegsuche(viewModel: ReceiptViewModel, expanded: Boolean, onToggle: () -> Unit)
    @Composable fun Zentrale(viewModel: ReceiptViewModel, onDismiss: () -> Unit)
}

/** Die einzige Stelle, an der die App das KI-Modul kennt. Mit `null` läuft sie ohne KI: Alle KI-Einträge verschwinden, nichts wird gesendet. */
internal object KiAnschluss {
    var modul: KiVertrag? = com.example.ki.KiModul
        @androidx.annotation.VisibleForTesting set

    val vorhanden get() = modul != null
    fun lesen(context: Context, state: AiProviderState = AiProviderSettings.loadState(context)): AiProvider = modul?.lesen(context, state) ?: DisabledProvider(state.provider)
    suspend fun formulieren(context: Context, auftrag: String): String? = modul?.formulieren(context, AiProviderSettings.loadState(context), auftrag)
    /** Hilft beim Verstehen einer Frage an den Assistenten. Ohne Nachfrage nur mit der lokalen KI: Fragen können Namen enthalten. */
    fun hilftBeiFragen(state: AiProviderState) = modul != null && AssistentAnschluss.vorhanden && state.aiEnabled && state.provider == ReceiptAnalysisProvider.LOKAL && state.localReady
    suspend fun frageDeuten(context: Context, auftrag: String): String? = AiProviderSettings.loadState(context).let { state ->
        if (hilftBeiFragen(state)) modul?.formulieren(context, state, auftrag) else null
    }
    /** Die Cloud-KI, die bei Fragen helfen könnte. Sie bekommt nur, was der Nutzer in der Vorschau gesehen und selbst abgeschickt hat. */
    fun cloudFuerFragen(state: AiProviderState): ReceiptAnalysisProvider? = state.provider.takeIf { modul != null && AssistentAnschluss.vorhanden && state.ready && it != ReceiptAnalysisProvider.LOKAL }
    /** Sendet [auftrag] unverändert, aber nur an die KI, die in der Vorschau stand. */
    suspend fun frageSenden(context: Context, anbieter: ReceiptAnalysisProvider, auftrag: String): String? = AiProviderSettings.loadState(context).let { state ->
        if (cloudFuerFragen(state) == anbieter) modul?.formulieren(context, state, auftrag) else null
    }
    fun fuerFragen(context: Context, state: () -> AiProviderState) = object : AssistentKi {
        override fun helfer() = state().let { if (hilftBeiFragen(it)) ReceiptAnalysisProvider.LOKAL else cloudFuerFragen(it) }
        override suspend fun fragen(anbieter: ReceiptAnalysisProvider, auftrag: String) =
            if (anbieter == ReceiptAnalysisProvider.LOKAL) frageDeuten(context, auftrag) else frageSenden(context, anbieter, auftrag)
    }
    fun auswerten(context: Context): AiEvaluation = modul?.auswerten(context) ?: NoEvaluation
}
