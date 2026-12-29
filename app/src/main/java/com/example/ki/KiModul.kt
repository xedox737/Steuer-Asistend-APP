package com.example.ki

import android.content.Context
import androidx.compose.runtime.Composable
import com.example.api.AiProviderState
import com.example.ui.KiVertrag
import com.example.ui.ReceiptViewModel

/**
 * Das KI-Modul: Anbieter, Einstellungen, Belegsuche und Auswertungen. Alles dazu steht in diesem Paket; die App kennt nur
 * `KiAnschluss`. Entfernen: Paket `ki` (auch bei den Tests) löschen und in `KiAnschluss` das Modul auf `null` setzen.
 */
internal object KiModul : KiVertrag {
    override fun lesen(context: Context, state: AiProviderState) = KiAnbieter.reading(context, state)
    override fun auswerten(context: Context) = KiAnbieter.evaluation(context)
    override suspend fun formulieren(context: Context, state: AiProviderState, auftrag: String) = KiAnbieter.formulate(context, state, auftrag)
    override fun kurzstand(state: AiProviderState) = kiKurzstand(state)

    @Composable
    override fun Einstellungen(viewModel: ReceiptViewModel, onBack: () -> Unit) = KiSettingsScreen(viewModel, onBack)

    @Composable
    override fun Belegsuche(viewModel: ReceiptViewModel, expanded: Boolean, onToggle: () -> Unit) = AiSearchCard(viewModel, expanded, onToggle)

    @Composable
    override fun Zentrale(viewModel: ReceiptViewModel, onDismiss: () -> Unit) = KiPowerCenterDialog(viewModel, onDismiss)
}
