package com.example.ui

import android.content.Context
import com.example.app.assistent.*
import com.example.app.gehirn.Notiz
import com.example.app.gehirn.Wiederkehrend
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import com.example.app.uebersicht.Zahlung
import com.example.app.uebersicht.Zahlungsart
import com.example.data.*
import java.time.LocalDate
import java.time.YearMonth
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Stand des Bestands für eine Frage, mit denselben Zahlen wie auf Startseite und Mietseiten. Liest nur. */
internal suspend fun assistentBestand(
    context: Context, database: AppDatabase, immobilien: List<PropertyMetadata>, einheitenVon: (PropertyMetadata) -> List<WohneinheitStatus>,
    notizen: List<Notiz>, gelerntes: List<LearnedVendorRule>,
    wiederkehrend: suspend (List<Receipt>, List<BankTransaction>, List<BankReceiptLink>, List<BankRentAssignment>, List<BankLoanAssignment>) -> List<Wiederkehrend>
): AssistentDaten = withContext(Dispatchers.IO) {
    val belege = database.receiptDao().getAllReceiptsList()
    val buchungen = database.bankDao().getAllTransactions()
    val links = database.bankDao().getAllLinks()
    val mieten = database.bankRentAssignmentDao().getAll()
    val raten = database.bankLoanAssignmentDao().getAll()
    val dokumente = database.managedDocumentDao().getAll().map { Dokument(it.title.ifBlank { it.originalFilename }.ifBlank { "Dokument" }, it.propertyId, it.documentDate) }
    val einheiten = immobilien.associateWith(einheitenVon)
    val aktive = immobilien.filter { it.status != IMMOBILIE_ARCHIVIERT }
    val aufgaben = aktive.flatMap { haus -> PropertyTaskStore.load(context, haus.propertyId).filterNot { it.done }.map { Termin(it.title, CalendarInput.parseIsoDate(it.dueDate), haus.propertyId) } }
    val zahlungen = DashboardPresentation.payments(belege, mieten, links, buchungen, raten)
    val regelmaessig = wiederkehrend(belege, buchungen, links, mieten, raten)
    val haendler = (zahlungen.filter { it.art == Zahlungsart.AUSGABE }.map { it.name } + belege.filterNot(LedgerPresentation::isIncome).map { it.aussteller }).filterTo(mutableSetOf()) { it.isNotBlank() }
    val buch = Woerterbuch(immobilien.map { Woerterbuch.Immobilie(it.propertyId, it.name.ifBlank { it.adresse }, it.adresse) },
        einheiten.flatMap { (haus, liste) -> liste.map { Woerterbuch.Einheit(haus.propertyId, PropertyUnitScopedData.stableUnitId(haus.propertyId, it), it.name, it.mieter) } },
        ReceiptCategories.subCategoriesMap, zahlungen.mapTo(mutableSetOf()) { it.kategorie }.filterTo(mutableSetOf()) { it.isNotBlank() }, haendler,
        (zahlungen.filter { it.art == Zahlungsart.EINNAHME }.map { it.name }).filterTo(mutableSetOf()) { it.isNotBlank() && it !in haendler })

    object : AssistentDaten {
        override val heute: LocalDate = LocalDate.now()
        override suspend fun woerterbuch() = buch
        override suspend fun zahlungen(): List<Zahlung> = zahlungen
        override suspend fun offeneMieten(monate: List<YearMonth>) = aktive.flatMap { haus ->
            val alle = einheiten.getValue(haus); val eigene = ImmobilienManagerProjection.receipts(haus, alle, belege)
            monate.flatMap { monat -> alle.map { einheit ->
                val id = PropertyUnitScopedData.stableUnitId(haus.propertyId, einheit)
                DashboardUnit(haus.name, unitMonthRow(einheit, id, "", RentTrackingLogic.month(context, haus.propertyId, einheit, eigene, monat, mieten, links, buchungen, alle), monat, YearMonth.from(heute)))
            }.let(DashboardPresentation::openRents).map { OffeneMiete(it.name, haus.propertyId, it.row.unitId, monat, it.row.missing, it.row.expected, it.row.actual) } }
        }
        override suspend fun wiederkehrend() = regelmaessig
        override suspend fun aufgaben() = aufgaben
        override suspend fun belege() = belege
        override suspend fun buchungen() = buchungen
        override suspend fun offeneBuchungen() = BankCompactUiPolicy.counts(buchungen).open
        override suspend fun dokumente() = dokumente
        override suspend fun notizen() = notizen
        override suspend fun gelerntes() = gelerntes
    }
}

/** [antwort] ist null, solange gesucht wird. [zuletzt] steht nur im Arbeitsspeicher und wird nirgends gespeichert. */
internal data class AssistentStand(val offen: Boolean = false, val propertyId: String = "", val frage: String? = null, val antwort: Antwort? = null, val zuletzt: List<String> = emptyList(),
    /** Die Antwort ohne KI, solange die KI noch überlegt. */ val vorlaeufig: Antwort? = null)

/** Das laufende Gespräch. Es übersteht Drehen und Seitenwechsel, aber nicht das Beenden der App. */
internal class AssistentGespraech(private val scope: CoroutineScope, private val bestand: suspend () -> AssistentDaten,
    /** Fragt die KI oder liefert null, wenn keine helfen darf. */ private val ki: suspend (auftrag: String) -> String? = { null }, private val kiHilft: () -> Boolean = { false }) {
    private val _stand = MutableStateFlow(AssistentStand())
    val stand = _stand.asStateFlow()
    private var suche: Job? = null
    /** Dieselbe Frage für eine andere Immobilie braucht die KI nicht noch einmal. */
    private var gemerkt: Pair<String, String>? = null

    fun oeffnen(offen: Boolean) = _stand.update { it.copy(offen = offen) }
    fun zumAnfang() { suche?.cancel(); _stand.update { it.copy(frage = null, antwort = null, vorlaeufig = null) } }
    /** Eine schon beantwortete Frage gilt sofort für die neue Auswahl. */
    fun immobilie(id: String) { _stand.update { it.copy(propertyId = id) }; _stand.value.frage?.let(::fragen) }

    fun fragen(text: String) {
        val frage = text.trim().ifEmpty { return }
        suche?.cancel()
        _stand.update { it.copy(frage = frage, antwort = null, vorlaeufig = null, zuletzt = (listOf(frage) + it.zuletzt.filterNot { alt -> alt.equals(frage, ignoreCase = true) }).take(5)) }
        suche = scope.launch {
            val antwort = try {
                withContext(Dispatchers.Default) { beantworten(AssistentFragen.Eingabe(frage, _stand.value.propertyId)) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                com.example.util.DiagnosticLog.e("Assistent", "Frage konnte nicht beantwortet werden")
                Antwort("", "Das hat nicht geklappt. Bitte versuche es noch einmal.")
            }
            _stand.update { it.copy(antwort = antwort, vorlaeufig = null) }
        }
    }

    /** Nicht länger auf die KI warten. */
    fun ohneKi() { val antwort = _stand.value.vorlaeufig ?: return; suche?.cancel(); _stand.update { it.copy(antwort = antwort, vorlaeufig = null) } }

    /** Zuerst die festen Regeln; die KI nur, wenn sie nichts finden. Hilft auch sie nicht, bleibt die erste Antwort. */
    private suspend fun beantworten(eingabe: AssistentFragen.Eingabe): Antwort {
        val fragen = AssistentFragen(bestand())
        val ohneKi = fragen.ausfuehren(eingabe)
        val auftrag = (if (kiHilft()) fragen.auftrag(eingabe, ohneKi) else null) ?: return ohneKi
        return try {
            val deutung = gemerkt?.takeIf { it.first == auftrag }?.second ?: run {
                _stand.update { if (it.frage == eingabe.text) it.copy(vorlaeufig = ohneKi) else it }
                ki(auftrag)?.also { gemerkt = auftrag to it }
            }
            deutung?.let { fragen.mitDeutung(eingabe, it) } ?: ohneKi
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            com.example.util.DiagnosticLog.e("Assistent", "Die KI konnte die Frage nicht deuten")
            ohneKi.copy(hinweise = ohneKi.hinweise + com.example.app.assistent.Zeile(com.example.app.assistent.Zeilenart.HINWEIS, "Ohne KI beantwortet",
                (e as? com.example.api.AiAnalysisException)?.message ?: "Die lokale KI konnte gerade nicht helfen."))
        }
    }
}
