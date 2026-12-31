package com.example.assistent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ui.*
import com.example.assistent.regeln.*
import com.example.app.bank.*
import com.example.app.belege.*
import com.example.app.gehirn.GehirnEintrag
import com.example.app.gehirn.GehirnSpeicher
import com.example.app.gehirn.Notiz
import com.example.app.gehirn.Wiederkehrend
import com.example.app.uebersicht.Zahlung
import com.example.data.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Vorschläge für Bankbuchungen mit echter Datenbank und den echten Aktionen des Bankmoduls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistentBuchungenTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
    private val bestand = object : Belegbestand {
        override suspend fun beleg(id: Int) = db.receiptDao().getReceiptById(id)
        override suspend fun speichern(beleg: Receipt) { db.receiptDao().insertReceipt(beleg) }
        override fun unitId(beleg: Receipt) = beleg.unitId
    }
    private var gemeldet = 0
    private val ablage = BankVorschlagsablage(db, Bankbuchungen(db, bestand), bestand) { gemeldet++ }
    private val prefs = ProtokollPrefsSpeicher(ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("protokoll-test", Context.MODE_PRIVATE))
    private var kaputt = false
    private val protokoll = object : ProtokollSpeicher {
        override fun eintrag(id: String) = prefs.eintrag(id)
        override fun sichern(eintrag: Protokolleintrag) { check(!kaputt); prefs.sichern(eintrag) }
        override fun entfernen(id: String) = prefs.entfernen(id)
    }
    private val keineBelege = object : Belegablage {
        override suspend fun beleg(id: Int, internalId: String): Receipt? = null
        override suspend fun speichern(beleg: Receipt) = error("Belege gehören hier dem Bankmodul")
    }
    private val keineAufgaben = object : Aufgabenablage { override suspend fun aufgabe(propertyId: String, id: String): Aufgabenstand? = null; override suspend fun anlegen(aufgabe: Fristaufgabe) = error("nicht hier"); override suspend fun entfernen(propertyId: String, id: String) = error("nicht hier") }
    private val keinGehirn = object : GehirnSpeicher { override fun aendern(aussteller: String, aenderung: (GehirnEintrag?) -> GehirnEintrag?) = error("Buchungen lernen über das Bankmodul") }

    private val reparatur = "Renovierungs- / Reparaturkosten & Investitionen"; private val betrieb = "Betriebs- / Nebenkosten"
    private val buch = Woerterbuch(listOf(Woerterbuch.Immobilie("a", "Haus A", "Musterweg 1"), Woerterbuch.Immobilie("b", "Haus B", "Beispielstraße 2")), listOf(Woerterbuch.Einheit("a", "a1", "WE01"), Woerterbuch.Einheit("b", "b1", "WE01")),
        mapOf(betrieb to listOf("Gartenpflege", "Hausmeister"), reparatur to listOf("Sanitär", "Dach")), emptySet(), setOf("Dach Muster GmbH"), setOf("Erika Beispiel"), setOf("Garten Muster", "Supermarkt Muster", "Musterbank", "Eigenes Konto", "Doppelt AG"))

    private fun tx(id: String, betrag: Double, partner: String, tag: String = "2026-03-03", konto: String = "giro", zweck: String = "", haus: String = "", haupt: String = "", unter: String = "", iban: String = "") =
        BankTransaction(id, konto, tag, amount = betrag, counterparty = partner, purpose = zweck, propertyId = haus, category = haupt, subcategory = unter, counterpartyIban = iban)
    private fun beleg(id: Int, name: String, betrag: Double, frei: String = "OFFEN") = Receipt(id = id, internalId = "beleg-$id", aussteller = name, datum = "2026-03-02", uhrzeit = "", bruttobetrag = betrag, hauptkategorie = reparatur, unterkategorie = "Dach",
        kontoNr = "4800", beschreibung = "", propertyId = "b", unitId = "b1", zahlungsart = "Überweisung", zahlungsartQuelle = "KI", zahlungsartConfidence = .4, freigabestatus = frei)

    @Before fun start() = runBlocking {
        db.bankDao().upsertAccount(BankAccount(accountId = "giro", displayName = "Giro", iban = "DE00 0000 0000 0000 0000 01")); db.bankDao().upsertAccount(BankAccount(accountId = "spar", displayName = "Sparen", iban = "DE00 0000 0000 0000 0000 02"))
        db.bankDao().insertTransactions(listOf(
            tx("g1", -80.0, "Garten Muster", "2026-01-03", haus = "a", haupt = betrieb, unter = "Gartenpflege"), tx("g2", -80.0, "Garten Muster", "2026-02-03", haus = "a", haupt = betrieb, unter = "Gartenpflege"), tx("g3", -85.0, "Garten Muster"),
            tx("dach", -500.0, "Dach Muster GmbH"), tx("markt", -23.4, "Supermarkt Muster"), tx("miete", 700.0, "Erika Beispiel", zweck = "Miete"), tx("rate", -900.0, "Musterbank", "2026-03-30", zweck = "Darlehen Hauskredit"),
            tx("raus", -300.0, "Eigenes Konto", "2026-03-10", iban = "DE00000000000000000002"), tx("rein", 300.0, "Eigenes Konto", "2026-03-10", "spar", iban = "DE00000000000000000001"), tx("doppelt", -60.0, "Doppelt AG", "2026-03-02")))
        listOf(beleg(7, "Dach Muster GmbH", 500.0), beleg(8, "Doppelt AG", 60.0), beleg(9, "Doppelt AG", 60.0)).forEach { db.receiptDao().insertReceipt(it) }
        db.loanDao().upsertLoan(Loan(id = 3, bezeichnung = "Hauskredit", bank = "Musterbank", restschuld = 100_000.0, sollzinsProzent = 3.0, monatlicheRate = 900.0, propertyId = "a", startDatum = "2025-01-30"))
        Unit
    }
    @After fun ende() = db.close()

    private suspend fun daten() : AssistentDaten {
        val belege = db.receiptDao().getAllReceiptsList(); val buchungen = db.bankDao().getAllTransactions(); val erkennen = BelegErkennen { _, _ -> "" }; val tag = LocalDate.of(2026, 11, 20)
        val eingabe = BelegErkennen.Eingabe(emptyList(), tag, emptyList(), belege, buch.immobilien.map { haus -> BelegObjekt(haus.id, haus.name, haus.adresse, "", buch.einheiten.filter { it.propertyId == haus.id }.map { BelegEinheit(it.unitId, it.name, "", "") }) }, emptyList())
        val quelle = BuchungswissenQuelle(belege, buchungen, db.bankDao().getAllLinks(), db.bankDao().getAllAccounts(), db.loanDao().getAllLoans(), db.bankLearningRuleDao().getAllRules(), emptySet(), erkennen) { eingabe }
        return object : AssistentDaten {
            override val heute = tag
            override suspend fun woerterbuch() = buch
            override suspend fun zahlungen() = emptyList<Zahlung>()
            override suspend fun offeneMieten(monate: List<YearMonth>) = emptyList<OffeneMiete>()
            override suspend fun wiederkehrend() = emptyList<Wiederkehrend>()
            override suspend fun aufgaben() = emptyList<Termin>()
            override suspend fun aufgabenIds() = emptySet<String>()
            override suspend fun belege() = belege
            override suspend fun buchungen() = buchungen
            override suspend fun offeneBuchungen() = buchungen.count(::istOffen)
            override suspend fun dokumente() = emptyList<Dokument>()
            override suspend fun notizen() = emptyList<Notiz>()
            override suspend fun gelerntes() = emptyList<GehirnEintrag>()
            override fun ohneImmobilie(beleg: Receipt) = beleg.propertyId.isBlank()
            override fun konto(hauptkategorie: String, unterkategorie: String) = ""
            override suspend fun zuordnung(beleg: Receipt) = Belegzuordnung()
            override fun istOffen(buchung: BankTransaction) = BankCompactUiPolicy.isOpen(buchung)
            override suspend fun buchungswissen(buchung: BankTransaction) = quelle.wissen(buchung)
        }
    }
    private fun frage(text: String, offen: String? = null) = runBlocking { AssistentFragen(daten()).ausfuehren(AssistentFragen.Eingabe(text, buchungId = offen)) }
    private fun vorschlag(text: String, offen: String) = frage(text, offen).let { it.buchungsvorschlaege.singleOrNull() ?: throw AssertionError("$text: ${it.text} ${it.zeilen}") }
    private fun Buchungsvorschlag.zeilen() = aenderungen.map { "${it.angabe.titel}: ${it.alt.ifEmpty { "leer" }} > ${it.neu}" }
    private fun uebernehmen(v: Buchungsvorschlag) = runBlocking { BuchungsvorschlagUebernehmen(ablage, protokoll) { LocalDateTime.of(2026, 11, 20, 10, 0) }.ausfuehren(v) }
    private fun zurueck(id: String) = runBlocking { AenderungZuruecknehmen(keineBelege, protokoll, keinGehirn, ablage, keineAufgaben).ausfuehren(id) }
    private fun jetzt(id: String) = runBlocking { db.bankDao().getTransaction(id)!! }.copy(updatedAt = "")
    private fun links() = runBlocking { db.bankDao().getAllLinks() }
    private fun belegJetzt(id: Int) = runBlocking { db.receiptDao().getReceiptById(id)!! }

    @Test fun `schlägt nur vor, was es begründen kann`() {
        val antwort = frage("Vorschläge für offene Buchungen"); val nach = antwort.buchungsvorschlaege.associateBy { it.transactionId }
        assertEquals(setOf("g3", "dach", "raus", "rein", "doppelt"), nach.keys); assertEquals("Zwei gleich gute Belege: nur Immobilie und Kategorie", Buchungsart.ZUORDNEN, nach.getValue("doppelt").art)
        nach.getValue("g3").let { assertEquals(listOf("Immobilie: leer > Haus A", "Kategorie: leer > Gartenpflege"), it.zeilen()); assertEquals(2, it.gruende.size) }
        nach.getValue("dach").let { assertEquals(Buchungsart.BELEG to 7, it.art to it.belegId); assertTrue(it.gruende.single(), "Betrag stimmt exakt" in it.gruende.single()) }
        nach.getValue("raus").let { assertEquals(Buchungsart.UMBUCHUNG to "rein", it.art to it.gegenbuchungId); assertTrue("IBAN" in it.gruende.single()) }
        assertTrue("Der Rest wird genannt", antwort.zeilen.single().titel.contains("ohne Vorschlag"))
        assertTrue("Kreditrate", "Hauskredit" in frage("Diese Buchung zuordnen", "rate").zeilen.single().untertitel)
        assertTrue("Miete", "Geldeingänge" in frage("Diese Buchung zuordnen", "miete").zeilen.single().untertitel)
        assertTrue("Zwei gleich gute Belege", "keinen eindeutig" in frage("Verbinde sie mit dem Beleg", "doppelt").zeilen.single().untertitel)
        assertEquals("Vorschläge für offene Buchungen", frage("Welche Rechnungen fehlen?").weiter)
    }

    @Test fun `versteht Aufträge und fragt bei Unklarem zurück`() {
        assertEquals(listOf("Immobilie: leer > Haus B", "Wohnung: leer > WE01", "Kategorie: leer > Hausmeister"), vorschlag("Ordne sie WE01 in Haus B als Hausmeister zu", "markt").zeilen())
        assertEquals(Buchungsart.PRIVAT, vorschlag("Diese Buchung ist privat", "markt").art)
        assertEquals(Buchungsart.PRIVAT, frage("Markiere die Buchung von Supermarkt Muster als privat").buchungsvorschlaege.single().art)
        assertEquals(Buchungsart.UMBUCHUNG, vorschlag("Das ist eine Umbuchung", "markt").let { assertNull(it.gegenbuchungId); it.art })
        listOf("Ordne die Buchung Haus A zu" to "Welche Buchung", "Ordne die Buchung Raumschiff zu" to "Raumschiff", "Markiere alle Buchungen als privat" to "Buchung für Buchung", "Lösche die Buchung" to "Löschen").forEach { (text, antwort) ->
            frage(text).let { assertTrue("$text: ${it.text}", antwort in it.text && it.buchungsvorschlaege.isEmpty()) } }
        listOf("Welche Buchungen sind als privat markiert?", "Welche Rechnungen fehlen?", "Sind Umbuchungen dabei?").forEach { assertNull(it, AuftragVerstehen.verstehen(it, LocalDate.of(2026, 11, 20), buch, true)) }
        assertFalse("Ein genannter Beleg bleibt ein Beleg", AuftragVerstehen.verstehen("Ordne den Beleg Haus A zu", LocalDate.of(2026, 11, 20), buch, true)!!.bank)
    }

    @Test fun `ordnet zu, bleibt offen und nimmt genau zurück`() {
        val vorher = jetzt("g3"); val v = vorschlag("Diese Buchung zuordnen", "g3"); assertEquals("Ein Vorschlag ändert nichts", vorher, jetzt("g3"))
        val ergebnis = uebernehmen(v); assertEquals("", ergebnis.fehler); assertEquals(1, gemeldet)
        jetzt("g3").let { assertEquals(listOf("a", "Gartenpflege", BankReconciliationStatus.OPEN), listOf(it.propertyId, it.subcategory, it.reconciliationStatus)) }
        assertEquals("inzwischen geändert", true, "inzwischen geändert" in uebernehmen(v).fehler)
        assertEquals("", zurueck(ergebnis.protokollId).fehler); assertEquals(vorher, jetzt("g3")); assertEquals("zweimal schadet nicht", "", zurueck(ergebnis.protokollId).fehler)
    }

    @Test fun `verbindet den Beleg und löst ihn samt Zahlungsart wieder`() {
        val vorher = jetzt("dach"); val beleg = belegJetzt(7); val ergebnis = uebernehmen(vorschlag("Verbinde sie mit dem Beleg", "dach"))
        assertEquals(7, links().single().receiptId); assertEquals(listOf(BankReconciliationStatus.MATCHED, "b", "b1"), jetzt("dach").let { listOf(it.reconciliationStatus, it.propertyId, it.unitId) }); assertEquals("BANKABGLEICH", belegJetzt(7).zahlungsartQuelle)
        assertTrue("Verbundenes bleibt in Ruhe", "schon zugeordnet" in frage("Ordne sie Haus A zu", "dach").zeilen.single().untertitel)
        assertEquals("", zurueck(ergebnis.protokollId).fehler); assertTrue(links().isEmpty()); assertEquals(vorher, jetzt("dach")); assertEquals(beleg, belegJetzt(7).copy(displayId = beleg.displayId))
    }

    private fun selbst(vararg ids: String) = runBlocking { SelbstVorschlagen(daten()).ausfuehren(SelbstVorschlagen.Eingabe(buchungen = ids.map(::jetzt))).filterIsInstance<Buchungsvorschlag>() }

    @Test fun `erledigt selbst nur Eindeutiges und lernt nicht daraus`() {
        // Kategorie wie früher ist eine Vermutung; zwei Belege, Miete, Rate und Unbekanntes sowieso.
        assertEquals(listOf("dach", "raus"), selbst("g3", "dach", "raus", "doppelt", "miete", "rate", "markt").map { it.transactionId })
        val vorher = jetzt("dach"); val beleg = belegJetzt(7)
        val ergebnis = runBlocking { BuchungsvorschlagUebernehmen(ablage, protokoll, selbst = true).ausfuehren(selbst("dach").single()) }; assertEquals("", ergebnis.fehler)
        assertEquals(BankLinkSource.AUTO_VORSCHLAG to BankLinkStatus.CONFIRMED, links().single().let { it.source to it.status }); assertTrue(prefs.eintrag(ergebnis.protokollId)!!.selbst)
        assertTrue("Kein Beispiel für Lernregeln", db.query("SELECT * FROM bank_rule_evidence", null).use { it.count == 0 })
        assertEquals("", zurueck(ergebnis.protokollId).fehler); assertEquals(vorher, jetzt("dach")); assertEquals(beleg, belegJetzt(7).copy(displayId = beleg.displayId))
        uebernehmen(vorschlag("Verbinde sie mit dem Beleg", "dach")); assertEquals(BankLinkSource.NUTZER_BESTAETIGT, links().single().source); assertTrue(db.query("SELECT * FROM bank_rule_evidence", null).use { it.count == 1 })
    }

    @Test fun `lässt die Finger davon, wenn zwei Buchungen zum selben Beleg passen`() {
        runBlocking { db.bankDao().insertTransactions(listOf(tx("dach2", -500.0, "Dach Muster GmbH", "2026-03-04"))) }; assertTrue(selbst("dach", "dach2").isEmpty()); assertEquals("Vorschlagen geht weiter", 7, vorschlag("Verbinde sie mit dem Beleg", "dach").belegId)
        // Vielleicht eine Umbuchung: ohne IBAN nur ein Vorschlag.
        runBlocking { db.bankDao().insertTransactions(listOf(tx("weg", -410.0, "Eigenes Konto", "2026-04-10"), tx("da", 410.0, "Eigenes Konto", "2026-04-10", "spar"))) }; assertTrue(selbst("weg", "da").isEmpty())
    }

    @Test fun `verbindet beide Seiten einer Umbuchung und trennt beide`() {
        val raus = jetzt("raus"); val rein = jetzt("rein"); val ergebnis = uebernehmen(vorschlag("Diese Buchung zuordnen", "raus")); assertEquals("", ergebnis.fehler)
        assertEquals("rein" to "raus", jetzt("raus").linkedTransferTransactionId to jetzt("rein").linkedTransferTransactionId)
        assertEquals("", zurueck(ergebnis.protokollId).fehler); assertEquals(raus, jetzt("raus")); assertEquals(rein, jetzt("rein"))
    }

    @Test fun `ändert ohne Protokoll nichts und überschreibt nichts Späteres`() {
        val vorher = jetzt("dach"); val beleg = belegJetzt(7); val v = vorschlag("Verbinde sie mit dem Beleg", "dach"); kaputt = true
        assertTrue("Protokoll" in uebernehmen(v).fehler); assertEquals(vorher, jetzt("dach")); assertTrue(links().isEmpty()); assertEquals(beleg, belegJetzt(7)); assertEquals(0, gemeldet); kaputt = false
        val privat = uebernehmen(vorschlag("Das ist privat", "markt")); runBlocking { db.bankDao().upsertTransaction(jetzt("markt").copy(classification = BankTransactionClassification.NORMAL, propertyId = "b")) }
        assertTrue("danach" in zurueck(privat.protokollId).fehler); assertEquals("b", jetzt("markt").propertyId)
    }

    @Test fun `rührt freigegebene Belege nicht an`() {
        val v = vorschlag("Verbinde sie mit dem Beleg", "dach"); val ergebnis = uebernehmen(v)
        runBlocking { db.receiptDao().insertReceipt(belegJetzt(7).copy(freigabestatus = "FREIGEGEBEN")) }
        assertTrue("DATEV" in zurueck(ergebnis.protokollId).fehler); assertEquals(1, links().size)
    }

    @Test fun `löst nichts, wenn später ein zweiter Beleg dazukam`() {
        val ergebnis = uebernehmen(vorschlag("Verbinde sie mit dem Beleg", "dach")); val stand = jetzt("dach")
        runBlocking { db.bankDao().upsertLink(links().single().copy(linkId = "zweiter", receiptId = 8, receiptInternalId = "beleg-8", allocatedAmount = 1.0)) }
        assertTrue("danach" in zurueck(ergebnis.protokollId).fehler); assertEquals("alles bleibt, auch die erste Verbindung", 2, links().size); assertEquals(stand, jetzt("dach"))
    }

    @Test fun `liest alte und neue Protokolleinträge`() {
        val speicher = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("protokoll-test", Context.MODE_PRIVATE)
        val stand = """{"propertyId":"a","unitId":"","einheit":"","hauptkategorie":"x","unterkategorie":"y","kontoNr":"1","pruefstatus":"GEPRUEFT","exportStatus":"ENTWURF"}"""
        speicher.edit().putString("protokoll_alt", """{"zeit":"2026-11-01T10:00:00","name":"Alt","belegId":5,"internalId":"r5","alt":$stand,"neu":$stand,"aenderungen":[{"angabe":"IMMOBILIE","alt":"","neu":"Haus A"}],"zurueckgenommen":""}""").commit()
        assertEquals(5, (prefs.eintrag("alt")!!.eingriff as Belegeingriff).belegId)
        val id = uebernehmen(vorschlag("Verbinde sie mit dem Beleg", "dach")).protokollId; val eintrag = prefs.eintrag(id)!!.eingriff as Buchungseingriff
        assertEquals(Zahlungsartstand("Überweisung", "KI", .4), eintrag.verbindung!!.zahlungsart); assertEquals(BankReconciliationStatus.MATCHED, eintrag.wechsel.single().neu.status)
    }

    @Test fun `die KI hilft auch bei der offenen Buchung`() {
        fun gedeutet(text: String, offen: String, ki: String) = runBlocking { AssistentFragen(daten()).mitDeutung(AssistentFragen.Eingabe(text, buchungId = offen), ki, "Lokale KI") }
        assertEquals(Buchungsart.PRIVAT, gedeutet("Das war mein Wocheneinkauf", "markt", """{"woerter":{"Wocheneinkauf":"EGAL"},"tun":"PRIVAT"}""")!!.buchungsvorschlaege.single().art)
        assertEquals("rein", gedeutet("Das ging nur aufs Sparbuch", "raus", """{"woerter":{"Sparbuch":"EGAL"},"tun":"UMBUCHUNG"}""")!!.buchungsvorschlaege.single().gegenbuchungId)
        assertEquals(7, gedeutet("Dazu gibt es schon eine Rechnung", "dach", """{"woerter":{"Dazu":"EGAL"},"tun":"VERBINDEN"}""")!!.buchungsvorschlaege.single().belegId)
        gedeutet("Das war der Rasenmäher", "markt", """{"woerter":{"Rasenmäher":"Gartenpflege"},"tun":"FERTIG"}""")!!.buchungsvorschlaege.single().let { assertEquals(listOf("Kategorie: leer > Gartenpflege"), it.zeilen()) }
    }
}
