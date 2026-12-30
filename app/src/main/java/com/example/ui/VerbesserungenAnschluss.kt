package com.example.ui

import androidx.compose.runtime.Composable
import com.example.BuildConfig

/** Was das Modul „Verbesserungen“ der Test-App anbietet. */
internal interface VerbesserungenVertrag {
    val menue: Menueeintrag
    /** Läuft im Hintergrund mit und merkt sich, wie die App benutzt wird. */
    @Composable fun Beobachten(viewModel: ReceiptViewModel)
    /** Meldet eine geöffnete Unterseite. [kennung] ist eine feste Kennung aus dem Quelltext, nie ein Titel oder Name. */
    @Composable fun Unterseite(kennung: String)
    /** Meldet eine leere Trefferliste. [hinweis] ist ein fester Text aus dem Quelltext. */
    @Composable fun OhneTreffer(hinweis: String)
    @Composable fun Seite(viewModel: ReceiptViewModel, onBack: () -> Unit)
}

/**
 * Die einzige Stelle, an der die App das Modul „Verbesserungen“ kennt. Es liegt im Ordner `verbesserungen/` und wird nur mit
 * `-Pimmopilot.testApp=true` in Debug-Builds eingebaut; sonst ist [modul] `null` und nichts wird aufgezeichnet.
 */
internal object VerbesserungenAnschluss {
    var modul: VerbesserungenVertrag? = if (BuildConfig.TEST_APP) laden() else null
        @androidx.annotation.VisibleForTesting set

    // Nur über den Namen: Kunden-Builds enthalten die Klasse nicht.
    @androidx.annotation.VisibleForTesting
    fun laden(): VerbesserungenVertrag? = runCatching {
        Class.forName("com.example.verbesserungen.VerbesserungenModul").getField("INSTANCE").get(null) as VerbesserungenVertrag
    }.getOrNull()
}
