package com.example.verbesserungen

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.Menueeintrag
import com.example.ui.ReceiptViewModel
import com.example.ui.Ui2Tone
import com.example.ui.VerbesserungenVertrag
import com.example.util.DiagnosticLog
import java.io.File
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * „Verbesserungen“: merkt sich in der Test-App, wie sie benutzt wird, und leitet daraus Vorschläge ab. Nur für den Nutzer, der testet.
 * Aufgezeichnet werden feste Kennungen und Zahlen, nie Namen, Beträge, Texte oder Bilder.
 * Entfernen: siehe `verbesserungen/README.md`.
 */
internal object VerbesserungenModul : VerbesserungenVertrag {
    override val menue = Menueeintrag("Verbesserungen", "Nur für dich in der Test-App", Icons.Outlined.Lightbulb, Ui2Tone.Warning)

    private var aufzeichnung: Aufzeichnung? = null
    private val unterseiten = MutableStateFlow<List<Pair<Any, String>>>(emptyList())

    // Kein Teil der Android-Sicherung und nicht im Ordner, den die App-Sicherung liest.
    fun aufzeichnung(context: Context): Aufzeichnung = synchronized(this) {
        aufzeichnung ?: Aufzeichnung(File(context.applicationContext.noBackupFilesDir, "verbesserungen")).also {
            aufzeichnung = it
            DiagnosticLog.beiFehler = { bereich, meldung -> it.merken(Art.MELDUNG, "$bereich: $meldung") }
            abstuerzeMerken(it)
        }
    }

    /** Nur für Tests: vergisst den geöffneten Speicher. */
    internal fun neuBeginnen() = synchronized(this) { aufzeichnung = null; DiagnosticLog.beiFehler = null; unterseiten.value = emptyList() }

    private fun abstuerzeMerken(ziel: Aufzeichnung) {
        val bisher = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, fehler ->
            runCatching { ziel.merken(Art.ABSTURZ, absturzstelle(fehler), sofort = true) }
            bisher?.uncaughtException(thread, fehler)
        }
    }

    /** Nur Fehlerart und Programmstelle; die Fehlermeldung könnte Daten enthalten. */
    internal fun absturzstelle(fehler: Throwable): String {
        val ursache = generateSequence(fehler) { it.cause }.take(10).last()
        val stelle = (ursache.stackTrace.asSequence() + fehler.stackTrace.asSequence()).firstOrNull { it.className.startsWith("com.example.") }
        return ursache.javaClass.simpleName + stelle?.let { " in ${it.className.substringAfterLast('.').substringBefore('$')}:${it.lineNumber}" }.orEmpty()
    }

    @OptIn(FlowPreview::class)
    @Composable
    override fun Beobachten(viewModel: ReceiptViewModel) {
        val context = LocalContext.current
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val ziel = remember { aufzeichnung(context) }
        val belege = remember { Belegbeobachter({ art, wo, zahl -> ziel.merken(art, wo, zahl) }) }
        DisposableEffect(lifecycle) {
            val beobachter = LifecycleEventObserver { _, ereignis ->
                if (ereignis == Lifecycle.Event.ON_START) {
                    ziel.merken(Art.START)
                    ziel.merken(Art.SEITE, sichtbar(viewModel.currentScreen.value, unterseiten.value))
                } else if (ereignis == Lifecycle.Event.ON_STOP) ziel.merken(Art.PAUSE)
            }
            lifecycle.addObserver(beobachter)
            onDispose { lifecycle.removeObserver(beobachter) }
        }
        LaunchedEffect(viewModel) {
            // Kurz warten: Beim Wechsel schließt erst die alte Seite, dann öffnet die neue.
            launch {
                combine(viewModel.currentScreen, unterseiten, ::sichtbar).debounce(300).distinctUntilChanged().collect {
                    if (ziel.ereignisse().lastOrNull { e -> e.art == Art.SEITE }?.wo != it) ziel.merken(Art.SEITE, it)
                }
            }
            launch { viewModel.currentScreen.collect { belege.seite(Seiten.hauptseite(it)) } }
            launch { viewModel.scanState.collect(belege::gelesen) }
            launch { viewModel.selectedReceiptDetailId.collect(belege::beleggeoeffnet) }
            launch { viewModel.receipts.collect { belege.belege(it, !viewModel.isRestoring.value && !viewModel.isDriveSyncing.value) } }
            launch { viewModel.bankImportResult.drop(1).collect { if (it?.contains("fehlgeschlagen", ignoreCase = true) == true) ziel.merken(Art.FEHLER, "Bankimport") } }
        }
    }

    private fun sichtbar(screen: com.example.ui.AppScreen, offen: List<Pair<Any, String>>) = offen.lastOrNull()?.second ?: Seiten.hauptseite(screen)

    @Composable
    override fun Unterseite(kennung: String) = DisposableEffect(kennung) {
        val eintrag = Any() to kennung
        unterseiten.update { it + eintrag }
        onDispose { unterseiten.update { alle -> alle.filter { it !== eintrag } } }
    }

    @Composable
    override fun OhneTreffer(hinweis: String) {
        val context = LocalContext.current
        // „Noch keine …“ ist eine leere Liste, keine erfolglose Suche.
        if (hinweis.startsWith("Kein")) LaunchedEffect(hinweis) { delay(1_500); aufzeichnung(context).merken(Art.OHNE_TREFFER, hinweis) }
    }

    @Composable
    override fun Seite(viewModel: ReceiptViewModel, onBack: () -> Unit) = VerbesserungenSeite(viewModel, aufzeichnung(LocalContext.current), onBack)
}
