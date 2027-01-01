package com.example.assistent

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistent.regeln.*
import com.example.data.BankTransaction
import com.example.data.Receipt
import com.example.ui.*
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/** [gesehenBis] ist die Zeit des neuesten Protokolleintrags, den der Nutzer angesehen hat. */
internal data class Selbststand(val freiheiten: Map<Aufgabe, Freiheit>, val gesehenBis: String = "") { fun darf(aufgabe: Aufgabe) = freiheiten[aufgabe] == Freiheit.SELBST }

/** Was der Assistent allein darf und was er schon angesehen hat. Bleibt auf diesem Gerät und kommt in keine Sicherung. */
internal class SelbstPrefs(private val prefs: SharedPreferences) {
    private val _stand = MutableStateFlow(laden())
    val stand = _stand.asStateFlow()

    private fun laden() = Selbststand(Aufgabe.entries.associateWith { aufgabe ->
        // Ohne KI-Modul fehlt die Seite zum Umstellen; dann bleibt es beim Vorschlagen.
        Freiheit.entries.firstOrNull { it.name == prefs.getString("freiheit_${aufgabe.name}", null) && KiAnschluss.vorhanden } ?: Freiheit.VORSCHLAGEN
    }, prefs.getString("gesehen_bis", null).orEmpty())

    /** Beim Einschalten zählt der jetzige Bestand als angesehen. */
    @Synchronized fun setzen(aufgabe: Aufgabe, freiheit: Freiheit) {
        if (stand.value.freiheiten[aufgabe] == freiheit) return
        prefs.edit().putString("freiheit_${aufgabe.name}", freiheit.name).remove(schluessel(aufgabe)).commit(); _stand.value = laden()
    }
    fun angesehen(zeit: String) { if (zeit > stand.value.gesehenBis) { prefs.edit().putString("gesehen_bis", zeit).apply(); _stand.update { it.copy(gesehenBis = zeit) } } }

    private fun schluessel(aufgabe: Aufgabe) = "bekannt_${aufgabe.name}"
    /** Null: Es ist noch nichts gemerkt. */
    @Synchronized fun bekannt(aufgabe: Aufgabe): Set<String>? = prefs.getStringSet(schluessel(aufgabe), null)?.toSet()
    /** [vorher] schützt davor, nach dem Umstellen oder einer Wiederherstellung einen alten Stand zurückzuschreiben. */
    @Synchronized fun merken(aufgabe: Aufgabe, vorher: Set<String>?, neu: Set<String>) { if (stand.value.darf(aufgabe) && bekannt(aufgabe) == vorher) prefs.edit().putStringSet(schluessel(aufgabe), vorher.orEmpty() + neu).commit() }
    @Synchronized fun vergessen() { prefs.edit().apply { Aufgabe.entries.forEach { remove(schluessel(it)) } }.commit() }

    companion object { const val PREFS = "assistant_autonomy_prefs" }
}

/**
 * Erledigt freigegebene Aufgaben, sobald etwas Neues dazukommt und solange die App offen ist. Jeder Beleg, jede Buchung und jedes Dokument
 * kommt nur einmal an die Reihe: Was der Nutzer danach ändert oder zurücknimmt, bleibt so.
 */
internal class Selbstlauf(private val app: AssistentZugang, val einstellungen: SelbstPrefs, private val aenderungen: () -> AssistentAenderungen, private val bestand: suspend () -> AssistentDaten) {
    @OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun starten() {
        app.scope.launch(Dispatchers.Default) {
            einstellungen.stand.map { it.freiheiten }.distinctUntilChanged().flatMapLatest { frei ->
                // Ohne Freigabe wird auch nichts beobachtet.
                if (frei.none { it.value == Freiheit.SELBST }) emptyFlow() else combine(app.lage, app.database.invalidationTracker.createFlow("receipts", "bank_transactions", "managed_documents")) { lage, _ -> lage }
            }.debounce(RUHE).collect { lage ->
                try { lauf(lage) } catch (e: CancellationException) { throw e } catch (e: Exception) { com.example.util.DiagnosticLog.e("Assistent", "Selbstständiges Erledigen ist fehlgeschlagen") }
            }
        }
    }

    private suspend fun lauf(lage: AssistentLage) {
        // Was aus einer Sicherung kommt, ist nicht neu.
        if (lage.wiederherstellung) return einstellungen.vergessen()
        if (!lage.eingeschaltet || app.immobilien.isEmpty()) return
        // Belege zuerst: Eine Buchung bekommt ihre Immobilie dann gleich vom Beleg.
        erledigen(Aufgabe.BELEGE, { app.database.receiptDao().getAllReceiptsList() }, ::schluessel, { it.aussteller.isNotBlank() && it.id != app.offenerBeleg }) { SelbstVorschlagen.Eingabe(belege = it) }
        erledigen(Aufgabe.BUCHUNGEN, { app.database.bankDao().getAllTransactions() }, BankTransaction::transactionId, { it.transactionId != app.offeneBuchung }) { SelbstVorschlagen.Eingabe(buchungen = it) }
        // Der Text kommt oft erst nach dem Dokument.
        erledigen(Aufgabe.FRISTEN, { app.database.managedDocumentDao().getAll().filterNot(com.example.data.DocumentTrash::isDeleted) }, { it.documentId }, { it.ocrText.isNotBlank() && it.documentId != app.offenesDokument }) { neue ->
            val ids = neue.map { it.documentId }.toSet(); SelbstVorschlagen.Eingabe(dokumente = daten.dokumente().filter { it.id in ids })
        }
    }

    private fun schluessel(beleg: Receipt) = beleg.internalId.ifBlank { beleg.id.toString() }

    private class Umfeld(val daten: AssistentDaten)
    private suspend fun <T> erledigen(aufgabe: Aufgabe, alle: suspend () -> List<T>, schluessel: (T) -> String, bereit: (T) -> Boolean, eingabe: suspend Umfeld.(List<T>) -> SelbstVorschlagen.Eingabe) {
        if (!einstellungen.stand.value.darf(aufgabe)) return
        val jetzige = alle(); val bekannt = einstellungen.bekannt(aufgabe) ?: return einstellungen.merken(aufgabe, null, jetzige.map(schluessel).toSet())
        val neue = jetzige.filter { schluessel(it) !in bekannt && bereit(it) }.ifEmpty { return }
        val umfeld = Umfeld(bestand())
        // Das Protokoll fasst 200 Einträge. Bei mehr bliebe Selbst Erledigtes ohne „Rückgängig“; der Rest lässt sich vorschlagen.
        for (vorschlag in SelbstVorschlagen(umfeld.daten).ausfuehren(umfeld.eingabe(neue)).take(HOECHSTENS)) {
            if (!einstellungen.stand.value.darf(aufgabe) || einstellungen.bekannt(aufgabe) != bekannt || !aenderungen().selbst(vorschlag)) { nachladen(); return }
        }
        nachladen()
        einstellungen.merken(aufgabe, bekannt, neue.map(schluessel).toSet())
    }
    private fun nachladen() { aenderungen().neuLaden() }

    private companion object { const val RUHE = 1500L; const val HOECHSTENS = 100 }
}

/** Wie viel der Assistent selbst erledigt hat, seit der Nutzer zuletzt ins Protokoll gesehen hat. */
@Composable
internal fun selfDone(viewModel: ReceiptViewModel): Int {
    val seen = viewModel.assistentSelbst.stand.collectAsStateWithLifecycle().value.gesehenBis
    return viewModel.assistentAenderungen.eintraege.collectAsStateWithLifecycle().value.count { it.selbst && it.zurueckgenommen.isEmpty() && it.zeit > seen }
}
internal fun doneText(count: Int) = if (count == 1) "1 Änderung selbst erledigt" else "$count Änderungen selbst erledigt"

/** „Je Aufgabe“ nach der Vorlage `KI-Selbststaendigkeit`. „Texte schreiben“ fehlt, weil es das noch nicht gibt. */
@Composable
internal fun AutonomyChoices(viewModel: ReceiptViewModel) {
    val settings = viewModel.assistentSelbst
    val state by settings.stand.collectAsStateWithLifecycle()
    if (!LocalDarstellung.current.assistent) Ui2Notice("Der Assistent ist ausgeblendet. So lange erledigt er nichts selbst.", Ui2Tone.Warning, Icons.Outlined.Info, "autonomy_hidden")
    Ui2Section("Je Aufgabe") {
        Aufgabe.entries.forEachIndexed { index, task ->
            if (index > 0) Ui2RowDivider()
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
                Text(task.titel, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                Text(task.grenze, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Ui2SegmentedControl(Freiheit.entries.map { it.titel }, state.freiheiten.getValue(task).ordinal, { settings.setzen(task, Freiheit.entries[it]) }, Modifier.fillMaxWidth().testTag("autonomy_${task.name}"),
                    // Bei großer Schrift bräche „Vorschlagen“ sonst mitten im Wort um.
                    if (LocalDensity.current.fontScale > 1.2f) listOf(0.8f, 1.5f, 1f) else null)
            }
        }
        SettingsNote("„Selbst“ gilt für alles, was ab jetzt neu dazukommt, und nur solange die App offen ist. Vorhandenes schlägt der Assistent weiter vor.")
    }
}

@Composable
internal fun AutonomyLimits() {
    Ui2Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Braucht immer deine Bestätigung", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Icon(Icons.Outlined.Lock, null, Modifier.size(20.dp), tint = Ui2Tone.Warning.colors.content)
        }
        SettingsNote("Löschen · Senden · Steuer- und DATEV-Freigaben")
    }
    Ui2Notice("Alles, was der Assistent selbst erledigt, steht im Protokoll und lässt sich rückgängig machen.", Ui2Tone.Success, Icons.AutoMirrored.Outlined.Undo, "autonomy_undo")
}
