package com.example.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import com.example.api.ReceiptAnalysisProvider
import com.example.app.bank.Bankbuchungen
import com.example.app.bank.Belegbestand
import com.example.app.gehirn.GehirnSpeicher
import com.example.app.gehirn.Notiz
import com.example.app.gehirn.Wiederkehrend
import com.example.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/** Was der Baustein „Assistent“ der App anbietet. */
internal interface AssistentVertrag {
    /** Einmal je ViewModel. */
    fun starten(zugang: AssistentZugang): AssistentSitzung
    /** Violetter Knopf im Kopfbereich jeder Seite. */
    @Composable fun Knopf(viewModel: ReceiptViewModel, tablet: Boolean)
    /** Der Assistent selbst, über oder neben der Seite. */
    @Composable fun Bereich(viewModel: ReceiptViewModel, screenWidthDp: Int, rail: Boolean)
    /** Was der Assistent je Aufgabe allein darf, für die KI-Einstellungen. */
    @Composable fun Selbststaendigkeit(viewModel: ReceiptViewModel)
    @Composable fun SelbststaendigkeitGrenzen(viewModel: ReceiptViewModel)
    /** Was der Assistent geändert hat, für die KI-Einstellungen. */
    @Composable fun Protokoll(viewModel: ReceiptViewModel)
}

internal interface AssistentSitzung {
    fun schliessen()
    /** Der gespeicherte Stand hat sich außerhalb des Assistenten geändert. */
    fun neuLaden()
    /** Der Bestand kommt aus einer Sicherung. Nichts davon ist neu im Sinne der Selbstständigkeit. */
    fun bestandErsetzt()
}

/** Wovon abhängt, ob der Assistent gerade selbst etwas tun darf. [offen] ist, was der Nutzer ansieht. */
internal data class AssistentLage(val eingeschaltet: Boolean, val wiederherstellung: Boolean, val offen: List<Any?>)

/** Alles, was der Assistent von der App bekommt. Mehr kennt er vom ViewModel nicht, außer was seine Seite anzeigt und öffnet. */
internal interface AssistentZugang {
    val scope: CoroutineScope
    val context: Context
    val database: AppDatabase
    val immobilien: List<PropertyMetadata>
    fun einheiten(immobilie: PropertyMetadata): List<WohneinheitStatus>
    val notizen: List<Notiz>
    val gelerntes: List<LearnedVendorRule>
    suspend fun wiederkehrendes(belege: List<Receipt>, buchungen: List<BankTransaction>, links: List<BankReceiptLink>, mieten: List<BankRentAssignment>, raten: List<BankLoanAssignment>): List<Wiederkehrend>

    /** Was auf der Seite dahinter gerade offen ist. */
    val offenerBeleg: Int?
    val offeneBuchung: String?
    val offenesDokument: String?

    val lage: Flow<AssistentLage>

    val ki: AssistentKi
    val gehirn: GehirnSpeicher
    /** Hier liegt das Gedächtnis; das Protokoll liegt daneben und ist damit in jeder Sicherung. */
    val lernspeicher: SharedPreferences
    val bankbuchungen: Bankbuchungen
    val bankbelege: Belegbestand
    suspend fun beleg(id: Int, internalId: String): Receipt?
    suspend fun belegSpeichern(beleg: Receipt)
    fun bankGeaendert()
    fun gelerntesNeuLaden()
}

/** Verbindung zur KI. Ohne eine bleibt es bei den festen Regeln. */
internal interface AssistentKi {
    /** Die KI, die bei Fragen helfen darf: die lokale sofort, eine Cloud-KI erst nach der Vorschau. */
    fun helfer(): ReceiptAnalysisProvider?
    suspend fun fragen(anbieter: ReceiptAnalysisProvider, auftrag: String): String?
}

/**
 * Die einzige Stelle, an der die App den Assistenten kennt. Er liegt im Ordner `assistent/`; ohne den Ordner ist [modul] `null`,
 * Knopf, Schalter und Protokoll verschwinden und alles andere läuft weiter.
 */
internal object AssistentAnschluss {
    // Nur über den Namen, damit die App auch ohne den Baustein gebaut werden kann.
    var modul: AssistentVertrag? = runCatching {
        Class.forName("com.example.assistent.AssistentModul").getField("INSTANCE").get(null) as AssistentVertrag
    }.getOrNull()
        @androidx.annotation.VisibleForTesting set

    val vorhanden get() = modul != null
    /** Beginn der Schlüssel des Protokolls. Bleibt auch ohne den Baustein bekannt, damit „Belege zurücksetzen“ es mit löscht. */
    const val PROTOKOLL = "protokoll_"
}
