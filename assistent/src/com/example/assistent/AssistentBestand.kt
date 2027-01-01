package com.example.assistent

import android.content.Context
import com.example.ui.*
import com.example.api.AiAnalysisException
import com.example.api.ReceiptAnalysisProvider
import com.example.assistent.regeln.*
import com.example.app.belege.BelegEinheit
import com.example.app.belege.BelegErkennen
import com.example.app.belege.BelegObjekt
import com.example.app.gehirn.GehirnSpeicher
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
    notizen: List<Notiz>, gelerntes: List<LearnedVendorRule>, freiheiten: Map<Aufgabe, Freiheit>,
    wiederkehrend: suspend (List<Receipt>, List<BankTransaction>, List<BankReceiptLink>, List<BankRentAssignment>, List<BankLoanAssignment>) -> List<Wiederkehrend>
): AssistentDaten = withContext(Dispatchers.IO) {
    val belege = database.receiptDao().getAllReceiptsList()
    val buchungen = database.bankDao().getAllTransactions()
    val links = database.bankDao().getAllLinks()
    val mieten = database.bankRentAssignmentDao().getAll()
    val raten = database.bankLoanAssignmentDao().getAll()
    val dokumente = database.managedDocumentDao().getAll().filterNot(com.example.data.DocumentTrash::isDeleted).map { Dokument(it.title.ifBlank { it.originalFilename }.ifBlank { "Dokument" },
        // Dokumente aus der Zeit vor mehreren Immobilien gehören zur ersten.
        if (it.propertyId == StableDocumentIdentity.LEGACY_PROPERTY_ID) immobilien.firstOrNull { haus -> haus.id == 1 }?.propertyId ?: it.propertyId else it.propertyId, it.documentDate,
        it.documentId, it.unitId.orEmpty(), it.documentType, it.ocrText, !it.receiptInternalId.isNullOrBlank()) }
    val einheiten = immobilien.associateWith(einheitenVon)
    val aktive = immobilien.filter { it.status != IMMOBILIE_ARCHIVIERT }
    val aufgabenIds = immobilien.flatMap { haus -> PropertyTaskStore.load(context, haus.propertyId).map { it.id } }.toSet()
    val aufgaben = aktive.flatMap { haus -> PropertyTaskStore.load(context, haus.propertyId).filterNot { it.done }.map { Termin(it.title, CalendarInput.parseIsoDate(it.dueDate), haus.propertyId) } }
    val zahlungen = DashboardPresentation.payments(belege, mieten, links, buchungen, raten)
    val regelmaessig = wiederkehrend(belege, buchungen, links, mieten, raten)
    val haendler = (zahlungen.filter { it.art == Zahlungsart.AUSGABE }.map { it.name } + belege.filterNot(LedgerPresentation::isIncome).map { it.aussteller }).filterTo(mutableSetOf()) { it.isNotBlank() }
    val buch = Woerterbuch(immobilien.map { Woerterbuch.Immobilie(it.propertyId, it.name.ifBlank { it.adresse }, it.adresse, it.wohnort) },
        einheiten.flatMap { (haus, liste) -> liste.map { Woerterbuch.Einheit(haus.propertyId, PropertyUnitScopedData.stableUnitId(haus.propertyId, it), it.name, it.mieter) } },
        ReceiptCategories.subCategoriesMap, zahlungen.mapTo(mutableSetOf()) { it.kategorie }.filterTo(mutableSetOf()) { it.isNotBlank() }, haendler,
        (zahlungen.filter { it.art == Zahlungsart.EINNAHME }.map { it.name }).filterTo(mutableSetOf()) { it.isNotBlank() && it !in haendler },
        (buchungen.map { it.counterparty } + gelerntes.map { it.aussteller } + immobilien.flatMap { listOf(it.hausmeister, it.verwaltung) }).filterTo(mutableSetOf()) { it.isNotBlank() },
        // Auch frühere Mieter dürfen nicht an eine Cloud-KI gehen.
        (belege.map { it.mieter } + einheiten.flatMap { (haus, liste) -> liste.flatMap { TenantHistoryStore.load(context, haus.propertyId, PropertyUnitScopedData.stableUnitId(haus.propertyId, it), it.name).map { zeit -> zeit.tenantName } } }).filterTo(mutableSetOf()) { it.isNotBlank() })

    val erkennen = BelegErkennen(ReceiptCategories::getSuggestedKonto)
    val buchungVon = links.groupBy({ it.receiptId }, { it.transactionId })
    val buchungNachId = buchungen.associateBy { it.transactionId }
    val bekannt by lazy {
        BelegErkennen.Eingabe(emptyList(), LocalDate.now(), gelerntes.map { it.alsBelegRegel() }, belege, aktive.map { haus ->
            BelegObjekt(haus.propertyId, haus.name, haus.adresse, haus.wohnort, einheiten.getValue(haus).map { BelegEinheit(PropertyUnitScopedData.stableUnitId(haus.propertyId, it), it.name, it.label, it.mieter) })
        }, buchungen)
    }
    val haeuser = immobilien.mapTo(mutableSetOf()) { it.propertyId }
    // Belege aus der Zeit vor mehreren Immobilien gehören zur ersten.
    if (immobilien.any { it.id == 1 }) haeuser += StableDocumentIdentity.LEGACY_PROPERTY_ID

    val konten = database.bankDao().getAllAccounts(); val darlehen = database.loanDao().getAllLoans(); val bankregeln = database.bankLearningRuleDao().getAllRules()
    val bankwissen by lazy { BuchungswissenQuelle(belege, buchungen, links, konten, darlehen, bankregeln, (mieten.map { it.transactionId } + raten.map { it.transactionId }).toSet(), erkennen) { bekannt } }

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
        override suspend fun aufgabenIds() = aufgabenIds
        override suspend fun belege() = belege
        override suspend fun buchungen() = buchungen
        override suspend fun offeneBuchungen() = BankCompactUiPolicy.counts(buchungen).open
        override suspend fun dokumente() = dokumente
        override suspend fun notizen() = notizen
        override suspend fun gelerntes() = gelerntes
        override fun ohneImmobilie(beleg: Receipt) = beleg.propertyId !in haeuser
        override fun konto(hauptkategorie: String, unterkategorie: String) = ReceiptCategories.getSuggestedKonto(hauptkategorie, unterkategorie)
        override suspend fun zuordnung(beleg: Receipt) = erkennen.zuordnen(beleg, bekannt.copy(ausBuchung = buchungVon[beleg.id]?.singleOrNull()?.let(buchungNachId::get)))
        override fun istOffen(buchung: BankTransaction) = BankCompactUiPolicy.isOpen(buchung)
        override suspend fun buchungswissen(buchung: BankTransaction) = bankwissen.wissen(buchung)
        override fun erlaubt(aufgabe: Aufgabe) = freiheiten[aufgabe] != Freiheit.AUS
    }
}

/** [antwort] ist null, solange gesucht wird. [zuletzt] steht nur im Arbeitsspeicher und wird nirgends gespeichert. */
internal data class AssistentStand(val offen: Boolean = false, val propertyId: String = "", val frage: String? = null, val antwort: Antwort? = null, val zuletzt: List<String> = emptyList(),
    /** Die Antwort ohne KI, solange die KI noch überlegt. */ val vorlaeufig: Antwort? = null, /** Welche KI gerade überlegt. */ val wartetAuf: ReceiptAnalysisProvider? = null,
    /** Diese Cloud-KI könnte helfen, wenn der Nutzer es will. */ val angebot: ReceiptAnalysisProvider? = null,
    /** Was an [angebot] gesendet würde. Gesendet wird erst mit [AssistentGespraech.senden]. */ val vorschau: Vorschau? = null,
    /** Was beim Fragen offen war. */ val offenes: Offenes = Offenes(),
    /** Je Beleg oder Buchung der Protokolleintrag einer übernommenen Änderung. */ val erledigt: Map<String, String> = emptyMap(), val fehler: Map<String, String> = emptyMap(), val laeuft: Boolean = false,
    val protokollOffen: Boolean = false)

private fun AssistentStand.eingabe(frage: String) = AssistentFragen.Eingabe(frage, propertyId, offenes.belegId, offenes.buchungId, offenes.dokumentId)

/** Beleg, Bankbuchung oder Dokument auf der Seite hinter dem Assistenten. */
internal data class Offenes(val belegId: Int? = null, val buchungId: String? = null, val dokumentId: String? = null)

/** Führt Vorschläge aus. Nur hier ändert der Assistent etwas. */
internal class AssistentAenderungen(private val scope: CoroutineScope, private val belege: Belegablage, private val protokoll: ProtokollPrefsSpeicher, private val gehirn: GehirnSpeicher, private val buchungen: Buchungsablage, private val aufgaben: Aufgabenablage, private val danach: () -> Unit) {
    private val _eintraege = MutableStateFlow(protokoll.alle())
    val eintraege = _eintraege.asStateFlow()
    fun neuLaden() { _eintraege.value = protokoll.alle() }

    fun uebernehmen(vorschlag: Belegvorschlag, fertig: (Aenderungsergebnis) -> Unit) = ausfuehren(fertig) { VorschlagUebernehmen(belege, protokoll, gehirn).ausfuehren(vorschlag) }
    fun uebernehmen(vorschlag: Buchungsvorschlag, fertig: (Aenderungsergebnis) -> Unit) = ausfuehren(fertig) { BuchungsvorschlagUebernehmen(buchungen, protokoll).ausfuehren(vorschlag) }
    fun uebernehmen(vorschlag: Fristvorschlag, fertig: (Aenderungsergebnis) -> Unit) = ausfuehren(fertig) { FristUebernehmen(aufgaben, protokoll).ausfuehren(vorschlag) }
    fun zuruecknehmen(id: String, fertig: (Aenderungsergebnis) -> Unit) = ausfuehren(fertig) { AenderungZuruecknehmen(belege, protokoll, gehirn, buchungen, aufgaben).ausfuehren(id) }

    /** Ohne einzelne Bestätigung, weil der Nutzer die Aufgabe freigegeben hat. Falsch: gerade gesperrt, später noch einmal. */
    suspend fun selbst(vorschlag: Vorschlag): Boolean = try {
        OfflineBackupCoordinator.shared.launch(scope, Dispatchers.IO) {
            try {
                when (vorschlag) {
                    is Belegvorschlag -> VorschlagUebernehmen(belege, protokoll, gehirn, selbst = true).ausfuehren(vorschlag)
                    is Buchungsvorschlag -> BuchungsvorschlagUebernehmen(buchungen, protokoll, selbst = true).ausfuehren(vorschlag)
                    is Fristvorschlag -> FristUebernehmen(aufgaben, protokoll, selbst = true).ausfuehren(vorschlag)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { com.example.util.DiagnosticLog.e("Assistent", "Selbst Erledigtes konnte nicht gespeichert werden") }
        }.join()
        true
    } catch (e: OfflineBackupValidationException) { false }

    private fun ausfuehren(fertig: (Aenderungsergebnis) -> Unit, aktion: suspend () -> Aenderungsergebnis) {
        try {
            OfflineBackupCoordinator.shared.launch(scope) {
                val ergebnis = try { withContext(Dispatchers.IO) { aktion() } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    com.example.util.DiagnosticLog.e("Assistent", "Änderung konnte nicht gespeichert werden")
                    Aenderungsergebnis(fehler = "Das konnte nicht gespeichert werden. Bitte versuche es noch einmal.")
                }
                neuLaden(); danach(); fertig(ergebnis)
            }
        } catch (e: OfflineBackupValidationException) { fertig(Aenderungsergebnis(fehler = e.message.orEmpty())) }
    }
}

/** Das laufende Gespräch. Es übersteht Drehen und Seitenwechsel, aber nicht das Beenden der App. */
internal class AssistentGespraech(private val scope: CoroutineScope, private val ki: AssistentKi? = null, private val offen: () -> Offenes = { Offenes() }, val aenderungen: AssistentAenderungen? = null, private val bestand: suspend () -> AssistentDaten) {
    private val _stand = MutableStateFlow(AssistentStand())
    val stand = _stand.asStateFlow()
    private var suche: Job? = null
    /** Dieselbe Frage für eine andere Immobilie braucht die KI nicht noch einmal. */
    private data class Gemerkt(val frage: String, val offenes: Offenes, val anbieter: ReceiptAnalysisProvider, val antwort: String)
    @Volatile private var gemerkt: Gemerkt? = null
    private var fuerVorschau: AssistentFragen? = null
    private class Ergebnis(val antwort: Antwort, val angebot: ReceiptAnalysisProvider? = null)

    /** Beim Schließen verfällt eine offene Vorschau; gesendet ist dann nichts. */
    fun oeffnen(offen: Boolean) = _stand.update { it.copy(offen = offen, vorschau = null) }
    fun zumAnfang() { suche?.cancel(); _stand.update { it.copy(frage = null, antwort = null, vorlaeufig = null, wartetAuf = null, angebot = null, vorschau = null, protokollOffen = false) } }
    /** Eine schon beantwortete Frage gilt sofort für die neue Auswahl. */
    fun immobilie(id: String) { _stand.update { it.copy(propertyId = id) }; _stand.value.let { stand -> stand.frage?.let { fragen(it, stand.offenes) } } }

    fun fragen(text: String, offenes: Offenes = offen()) {
        val frage = text.trim().ifEmpty { return }
        _stand.update { it.copy(frage = frage, offenes = offenes, protokollOffen = false, zuletzt = (listOf(frage) + it.zuletzt.filterNot { alt -> alt.equals(frage, ignoreCase = true) }).take(5)) }
        starten(null) { beantworten(_stand.value.eingabe(frage)) }
    }

    private fun starten(vorlaeufig: Antwort?, wartetAuf: ReceiptAnalysisProvider? = null, arbeit: suspend () -> Ergebnis) {
        suche?.cancel()
        _stand.update { it.copy(antwort = null, vorlaeufig = vorlaeufig, wartetAuf = wartetAuf, angebot = null, vorschau = null, erledigt = emptyMap(), fehler = emptyMap()) }
        suche = scope.launch {
            val ergebnis = try { withContext(Dispatchers.Default) { arbeit() } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                com.example.util.DiagnosticLog.e("Assistent", "Frage konnte nicht beantwortet werden")
                Ergebnis(Antwort("", "Das hat nicht geklappt. Bitte versuche es noch einmal."))
            }
            _stand.update { it.copy(antwort = ergebnis.antwort, vorlaeufig = null, wartetAuf = null, angebot = ergebnis.angebot) }
        }
    }

    /** Nicht länger auf die KI warten. */
    fun ohneKi() { val antwort = _stand.value.vorlaeufig ?: return; suche?.cancel(); _stand.update { it.copy(antwort = antwort, vorlaeufig = null, wartetAuf = null) } }

    /** Zuerst die festen Regeln; eine KI nur, wenn sie nichts finden. Hilft auch sie nicht, bleibt die erste Antwort. */
    private suspend fun beantworten(eingabe: AssistentFragen.Eingabe): Ergebnis {
        val fragen = AssistentFragen(bestand())
        val ohneKi = fragen.ausfuehren(eingabe)
        val anbieter = ki?.helfer() ?: return Ergebnis(ohneKi)
        val auftrag = fragen.auftrag(eingabe, ohneKi) ?: return Ergebnis(ohneKi)
        gemerkt?.takeIf { it.frage == eingabe.text && it.offenes == Offenes(eingabe.belegId, eingabe.buchungId, eingabe.dokumentId) && it.anbieter == anbieter }?.let { return Ergebnis(fragen.mitDeutung(eingabe, it.antwort, anbieter.titel) ?: ohneKi) }
        if (anbieter != ReceiptAnalysisProvider.LOKAL) return Ergebnis(ohneKi, anbieter)
        _stand.update { if (it.frage == eingabe.text) it.copy(vorlaeufig = ohneKi, wartetAuf = anbieter) else it }
        return mitKi(fragen, eingabe, ohneKi, anbieter, auftrag)
    }

    private suspend fun mitKi(fragen: AssistentFragen, eingabe: AssistentFragen.Eingabe, ohneKi: Antwort, anbieter: ReceiptAnalysisProvider, auftrag: String): Ergebnis {
        fun hinweis(titel: String, text: String) = Ergebnis(ohneKi.copy(hinweise = ohneKi.hinweise.filterNot { it.titel == OHNE_KI } + Zeile(Zeilenart.HINWEIS, titel, text)),
            // Nach einem Fehler lässt sich eine Cloud-KI noch einmal fragen.
            anbieter.takeIf { titel == OHNE_KI && it != ReceiptAnalysisProvider.LOKAL })
        return try {
            val antwort = ki?.fragen(anbieter, auftrag) ?: return hinweis(OHNE_KI, "${anbieter.titel} hat nicht geantwortet.")
            gemerkt = Gemerkt(eingabe.text, Offenes(eingabe.belegId, eingabe.buchungId, eingabe.dokumentId), anbieter, antwort)
            fragen.mitDeutung(eingabe, antwort, anbieter.titel)?.let { Ergebnis(it) } ?: hinweis("Auch ${if (anbieter == ReceiptAnalysisProvider.LOKAL) "die lokale KI" else anbieter.titel} konnte nicht helfen", "Frag anders oder nenne einen Händler oder eine Kategorie.")
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            com.example.util.DiagnosticLog.e("Assistent", "Die KI konnte die Frage nicht deuten")
            hinweis(OHNE_KI, (e as? AiAnalysisException)?.message ?: if (e is java.io.IOException) "Keine Verbindung zu ${anbieter.titel}." else "${anbieter.titel} konnte gerade nicht helfen.")
        }
    }

    /** Zeigt, was gesendet würde. [verdeckt] sind Wörter, die der Nutzer zusätzlich ersetzt haben möchte. */
    fun vorschauen(verdeckt: Set<String> = emptySet()) {
        val stand = _stand.value; val frage = stand.frage ?: return
        if (stand.angebot == null) return
        suche?.cancel()
        suche = scope.launch {
            val vorschau = try {
                withContext(Dispatchers.Default) {
                    val fragen = fuerVorschau.takeIf { stand.vorschau != null } ?: AssistentFragen(bestand()).also { fuerVorschau = it }
                    fragen.vorschau(stand.eingabe(frage), verdeckt)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { com.example.util.DiagnosticLog.e("Assistent", "Vorschau konnte nicht erstellt werden"); null }
            _stand.update { if (it.frage == frage && it.offen) it.copy(vorschau = vorschau) else it }
        }
    }
    fun nichtSenden() { suche?.cancel(); _stand.update { it.copy(vorschau = null) } }

    /** Schickt genau den Text der Vorschau ab. */
    fun senden() {
        val stand = _stand.value; val frage = stand.frage ?: return
        val anbieter = stand.angebot ?: return; val vorschau = stand.vorschau ?: return; val ohneKi = stand.antwort ?: return
        starten(ohneKi, anbieter) {
            mitKi(AssistentFragen(bestand()), stand.eingabe(frage), ohneKi, anbieter, vorschau.auftrag)
        }
    }

    fun protokoll(offen: Boolean) = _stand.update { it.copy(protokollOffen = offen) }

    fun uebernehmen(vorschlag: Belegvorschlag) = aendern(vorschlag.belegId.toString()) { aktion, fertig -> aktion.uebernehmen(vorschlag, fertig) }
    fun uebernehmen(vorschlag: Buchungsvorschlag) = aendern(vorschlag.transactionId) { aktion, fertig -> aktion.uebernehmen(vorschlag, fertig) }
    fun uebernehmen(vorschlag: Fristvorschlag) = aendern(vorschlag.aufgabe.id) { aktion, fertig -> aktion.uebernehmen(vorschlag, fertig) }
    fun zuruecknehmen(eintrag: Protokolleintrag) = aendern(eintrag.eingriff.schluessel) { aktion, fertig -> aktion.zuruecknehmen(eintrag.id, fertig) }

    private fun aendern(schluessel: String, aktion: (AssistentAenderungen, (Aenderungsergebnis) -> Unit) -> Unit) {
        val ausfuehrer = aenderungen ?: return
        // Ein doppelter Tipp würde sonst als zweite Änderung gelten.
        if (_stand.value.laeuft) return
        _stand.update { it.copy(laeuft = true, fehler = it.fehler - schluessel) }
        aktion(ausfuehrer) { ergebnis -> _stand.update { stand ->
            val gilt = ausfuehrer.eintraege.value.any { it.id == ergebnis.protokollId && it.zurueckgenommen.isEmpty() }
            stand.copy(laeuft = false, fehler = if (ergebnis.fehler.isEmpty()) stand.fehler else stand.fehler + (schluessel to ergebnis.fehler),
                erledigt = if (ergebnis.fehler.isNotEmpty()) stand.erledigt else if (gilt) stand.erledigt + (schluessel to ergebnis.protokollId) else stand.erledigt - schluessel)
        } }
    }

    /** Der Nutzer ändert den Vorschlag, bevor er ihn übernimmt. */
    fun anpassen(vorschlag: Belegvorschlag, ziel: Belegziel) = anpassen(vorschlag.belegId.toString(), "Dieser Beleg ist nicht mehr vorhanden.",
        { daten -> daten.belege().firstOrNull { it.id == vorschlag.belegId }?.let { BelegVorschlagen(daten).ausfuehren(BelegVorschlagen.Eingabe(it, ziel)) } },
        { neu -> copy(vorschlaege = vorschlaege.map { if (it.belegId == neu.belegId) neu else it }) })
    fun anpassen(vorschlag: Buchungsvorschlag, ziel: Buchungsziel) = anpassen(vorschlag.transactionId, "Diese Buchung ist nicht mehr vorhanden.",
        { daten -> daten.buchungen().firstOrNull { it.transactionId == vorschlag.transactionId }?.let { BuchungVorschlagen(daten).ausfuehren(BuchungVorschlagen.Eingabe(it, ziel)) } },
        { neu -> copy(buchungsvorschlaege = buchungsvorschlaege.map { if (it.transactionId == neu.transactionId) neu else it }) })

    fun anpassen(vorschlag: Fristvorschlag, titel: String = vorschlag.aufgabe.titel, faellig: String = vorschlag.aufgabe.faellig) = _stand.update { stand ->
        val neu = vorschlag.copy(aufgabe = vorschlag.aufgabe.copy(titel = titel, faellig = faellig))
        stand.copy(antwort = stand.antwort?.copy(fristvorschlaege = stand.antwort.fristvorschlaege.map { if (it.aufgabe.id == neu.aufgabe.id) neu else it }), fehler = stand.fehler - neu.aufgabe.id)
    }

    private fun <T : Any> anpassen(schluessel: String, weg: String, vorschlagen: suspend (AssistentDaten) -> T?, einsetzen: Antwort.(T) -> Antwort) {
        val frage = _stand.value.frage
        scope.launch {
            val neu = try { withContext(Dispatchers.Default) { vorschlagen(bestand()) } } catch (e: CancellationException) { throw e } catch (e: Exception) { com.example.util.DiagnosticLog.e("Assistent", "Vorschlag konnte nicht angepasst werden"); null }
            _stand.update { stand ->
                if (stand.frage != frage || stand.antwort == null) stand
                else if (neu == null) stand.copy(fehler = stand.fehler + (schluessel to weg))
                else stand.copy(antwort = stand.antwort.einsetzen(neu), fehler = stand.fehler - schluessel)
            }
        }
    }

    private companion object { const val OHNE_KI = "Ohne KI beantwortet" }
}

/** Legt Fristen in derselben Liste ab wie die Seite „Aufgaben & Fristen“. */
internal class PropertyTaskAblage(private val context: Context) : Aufgabenablage {
    private fun lesen(propertyId: String) = PropertyTaskStore.read(context, propertyId).also { if (it.damaged) throw AenderungAbgelehnt("Die Aufgabenliste ist nicht vollständig lesbar. Es wurde nichts geändert.") }.entries
    override suspend fun aufgabe(propertyId: String, id: String) = lesen(propertyId).firstOrNull { it.id == id }?.let {
        Aufgabenstand(Fristaufgabe(it.id, it.propertyId, it.unitId, it.title, it.note, it.dueDate, it.category), it.done)
    }
    override suspend fun anlegen(aufgabe: Fristaufgabe) {
        val jetzt = java.time.Instant.now().toString()
        speichern(PropertyTaskStore.upsert(context, PropertyTask(aufgabe.id, aufgabe.propertyId, aufgabe.unitId, aufgabe.titel, aufgabe.notiz, aufgabe.faellig, aufgabe.kategorie, false, jetzt, jetzt)))
    }
    override suspend fun entfernen(propertyId: String, id: String) = speichern(PropertyTaskStore.remove(context, propertyId, id))
    private fun speichern(gelungen: Boolean) { if (!gelungen) throw AenderungAbgelehnt("Die Aufgabenliste konnte nicht gespeichert werden.") }
}
