package com.example.ui

import android.content.Context
import androidx.compose.runtime.Composable
import com.example.api.AiEvaluation
import com.example.api.AiProvider
import com.example.api.AiProviderSettings
import com.example.api.AiProviderState
import com.example.api.DisabledProvider
import com.example.api.NoEvaluation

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
    fun auswerten(context: Context): AiEvaluation = modul?.auswerten(context) ?: NoEvaluation
}
