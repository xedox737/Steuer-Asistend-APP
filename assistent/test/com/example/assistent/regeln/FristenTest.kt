package com.example.assistent.regeln

import com.example.app.belege.Belegzuordnung
import com.example.app.gehirn.GehirnEintrag
import com.example.app.gehirn.GehirnSpeicher
import com.example.app.gehirn.Notiz
import com.example.app.gehirn.Wiederkehrend
import com.example.app.uebersicht.Zahlung
import com.example.data.BankTransaction
import com.example.data.Receipt
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

internal object KeineAufgaben : Aufgabenablage {
    override suspend fun aufgabe(propertyId: String, id: String): Aufgabenstand? = null
    override suspend fun anlegen(aufgabe: Fristaufgabe) = error("nicht hier")
    override suspend fun entfernen(propertyId: String, id: String) = error("nicht hier")
}

/** Fristen aus Dokumenten: finden, vorschlagen, eintragen und zurücknehmen. Alle Texte sind erfunden. */
class FristenTest {
    private val heute = LocalDate.of(2026, 11, 20)
    private val buch = Woerterbuch(listOf(Woerterbuch.Immobilie("a", "Haus A", "Musterweg 1"), Woerterbuch.Immobilie("b", "Haus B", "Beispielstraße 2")), listOf(Woerterbuch.Einheit("a", "a1", "WE01"), Woerterbuch.Einheit("b", "b1", "WE02")), emptyMap(), emptySet(), emptySet())
    private fun finde(text: String) = FristenFinden.finden(text).map { it.art to it.datum.toString() }

    @Test fun `liest Zahlungstermine auch als Aufzählung und in Worten`() {
        assertEquals(listOf(Fristart.ZAHLUNG to "2027-01-15"), finde("Rechnungsdatum: 02.12.2026\nBitte überweisen Sie den Betrag. Zahlbar bis zum 15.01.2027 ohne Abzug."))
        assertEquals(listOf("2027-02-15", "2027-05-15", "2027-08-15", "2027-11-15").map { Fristart.ZAHLUNG to it }, finde("Die Grundsteuer ist fällig am 15.02., 15.05., 15.08. und 15.11.2027."))
        assertEquals(listOf(Fristart.ZAHLUNG to "2027-03-01"), finde("Der Beitrag ist am 1. März 2027 fällig."))
        assertEquals(listOf(Fristart.ABGABE to "2027-01-31"), finde("Der Nachweis ist bis zum 31.01.27 einzureichen."))
    }

    @Test fun `rechnet Einspruch und Kündigung vorsichtig`() {
        val bescheid = FristenFinden.finden("Musterstadt, den 02.12.2026\nGrundsteuerbescheid\nGegen diesen Bescheid kann innerhalb eines Monats nach Bekanntgabe Einspruch eingelegt werden.").single()
        assertEquals(Fristart.EINSPRUCH to LocalDate.of(2027, 1, 2), bescheid.art to bescheid.datum); assertTrue(bescheid.hinweis, "02.12.2026" in bescheid.hinweis); assertTrue("innerhalb eines Monats" in bescheid.fundstelle)
        assertTrue("Ohne Datum des Schreibens keine Frist", finde("Einspruch ist innerhalb eines Monats möglich.").isEmpty())
        assertEquals(listOf(Fristart.KUENDIGUNG to "2027-09-30", Fristart.VERTRAGSENDE to "2027-12-31"), finde("Der Vertrag läuft bis zum 31.12.2027. Er kann mit einer Frist von drei Monaten zum Ablauf gekündigt werden."))
        assertEquals("Der Tag, zu dem gekündigt wird, ist nicht die Frist", listOf(Fristart.KUENDBAR to "2027-06-30"), finde("Eine Kündigung ist erstmals zum 30.06.2027 möglich."))
        assertEquals(listOf(Fristart.KUENDIGUNG to "2027-03-31"), finde("Die Kündigung muss bis zum 31.03.2027 schriftlich vorliegen."))
        assertEquals(listOf(Fristart.VERTRAGSENDE to "2036-05-31"), finde("Die Zinsbindung endet am 31.05.2036."))
        assertEquals(listOf(Fristart.VERTRAGSENDE to "2028-12-31"), finde("Mietzeit: vom 01.01.2027 bis 31.12.2028"))
    }

    @Test fun `hält andere Daten nicht für Fristen`() {
        listOf("Rechnung vom 05.01.2027", "Abrechnungszeitraum 01.01.2027 bis 31.12.2027", "Mietbeginn: 01.02.2027", "Die Miete ist ab dem 01.02.2027 zu zahlen.", "Gültig ab: 01.01.2027", "Übergabe am 03.02.2027 um 10 Uhr", "Betrag 1.500,00 EUR, Kapitel 3.2. Zahlung", "").forEach { assertEquals(it, emptyList<Any>(), finde(it)) }
        assertEquals("Seite und Fundstelle", 2, FristenFinden.finden("[Seite 1] Vertrag\n[Seite 2] Zahlbar bis zum 15.01.2027.").single().seite)
    }

    @Test fun `kommt mit lebensnahen Schreiben zurecht`() {
        assertEquals(listOf(Fristart.KUENDIGUNG to "2027-10-01", Fristart.VERTRAGSENDE to "2028-01-01"), finde("Versicherungsbeginn: 01.01.2027 Ablauf: 01.01.2028 Der Vertrag verlängert sich um ein Jahr, wenn er nicht spätestens drei Monate vor Ablauf gekündigt wird."))
        assertEquals(listOf(Fristart.ZAHLUNG to "2027-07-30", Fristart.VERTRAGSENDE to "2031-06-30"), finde("Sollzinsbindung bis 30.06.2031. Die erste Rate ist fällig am 30.07.2027."))
        assertEquals(listOf(Fristart.ZAHLUNG to "2026-12-16"), finde("Rechnungsdatum: 02.12.2026 Fälligkeitsdatum: 16.12.2026 Gesamtbetrag: 1.250,00 EUR"))
        assertEquals(listOf(Fristart.ZAHLUNG to "2026-12-16"), finde("Rechnungsdatum: 02.12.2026. Zahlbar innerhalb von 14 Tagen ohne Abzug."))
        assertEquals(listOf(Fristart.VERTRAGSENDE to "2027-03-31"), finde("Ihre Kündigung zum 31.03.2027 bestätigen wir."))
        assertTrue(finde("Das Mietverhältnis beginnt am 01.03.2027 und läuft auf unbestimmte Zeit. Die Kündigungsfrist beträgt drei Monate zum Monatsende. Die Miete ist bis zum 3. Werktag zu zahlen.").isEmpty())
        assertTrue(finde("Ihr Einspruch vom 03.12.2026 wurde am 05.01.2027 abgelehnt. Die nächste Ablesung ist am 10.01.2027.").isEmpty())
    }

    private val bescheid = Dokument("Grundsteuerbescheid 2027", "a", "2026-12-02", "d1", typ = "GRUNDSTEUERDOKUMENT", text = "Fällig am 15.02.2027 und 15.05.2027. Fällig am 15.02.2026.")
    private val vertrag = Dokument("Mietvertrag Muster", "b", "2025-01-01", "d2", "b1", "MIETVERTRAG", "Der Vertrag endet am 31.12.2028.")
    private inner class Daten(val dokumente: List<Dokument>, val ids: Set<String> = emptySet()) : AssistentDaten {
        override val heute = this@FristenTest.heute
        override suspend fun woerterbuch() = buch
        override suspend fun zahlungen() = emptyList<Zahlung>()
        override suspend fun offeneMieten(monate: List<YearMonth>) = emptyList<OffeneMiete>()
        override suspend fun wiederkehrend() = emptyList<Wiederkehrend>()
        override suspend fun aufgaben() = emptyList<Termin>()
        override suspend fun aufgabenIds() = ids
        override suspend fun belege() = emptyList<Receipt>()
        override suspend fun buchungen() = emptyList<BankTransaction>()
        override suspend fun offeneBuchungen() = 0
        override suspend fun dokumente() = dokumente
        override suspend fun notizen() = emptyList<Notiz>()
        override suspend fun gelerntes() = emptyList<GehirnEintrag>()
        override fun ohneImmobilie(beleg: Receipt) = false
        override suspend fun zuordnung(beleg: Receipt) = Belegzuordnung()
        override fun konto(hauptkategorie: String, unterkategorie: String) = ""
        override fun istOffen(buchung: BankTransaction) = false
        override suspend fun buchungswissen(buchung: BankTransaction) = Buchungswissen()
    }
    private fun Daten.frage(text: String, offen: String? = null, haus: String = "") = runBlocking { AssistentFragen(this@frage).ausfuehren(AssistentFragen.Eingabe(text, haus, dokumentId = offen)) }
    private fun Antwort.tage() = fristvorschlaege.map { it.aufgabe.faellig }

    @Test fun `schlägt Fristen für das offene, genannte oder jedes Dokument vor`() {
        val daten = Daten(listOf(bescheid, vertrag, vertrag.copy(titel = "Original", id = "d3", ausBeleg = true), vertrag.copy(titel = "Fremd", id = "d4", propertyId = "weg")))
        daten.frage("Fristen aus Dokumenten vorschlagen", "d1").let { assertEquals(listOf("2027-02-15", "2027-05-15", "2028-12-31"), it.tage()); assertTrue(it.text, "Eine liegt in der Vergangenheit" in it.text); assertTrue(it.auftrag) }
        assertEquals(listOf("2027-02-15", "2027-05-15"), daten.frage("Fristen in diesem Dokument", "d1").tage()); assertEquals(listOf("2028-12-31"), daten.frage("Welche Frist steht im Mietvertrag?").tage())
        assertEquals(listOf("2028-12-31"), daten.frage("Fristen aus Dokumenten Haus B vorschlagen").tage()); assertEquals(2, daten.frage("Fristen aus Dokumenten vorschlagen", haus = "a").tage().size)
        assertTrue("kein Dokument" in daten.frage("Welche Fristen stehen im Pachtvertrag?").text); assertTrue("nicht erkannt" in Daten(listOf(bescheid.copy(text = ""))).frage("Fristen in diesem Dokument", "d1").text)
        daten.frage("Was steht als Nächstes an?").let { assertTrue(it.fristvorschlaege.isEmpty()); assertEquals("Fristen aus Dokumenten vorschlagen", it.weiter) }
        assertEquals("", Daten(emptyList()).frage("Was steht als Nächstes an?").weiter)
        daten.frage("Fristen aus Dokumenten vorschlagen").fristvorschlaege.first().let { assertEquals(listOf("Steuer", "a", ""), it.aufgabe.let { a -> listOf(a.kategorie, a.propertyId, a.unitId) }); assertTrue(it.aufgabe.notiz, "Grundsteuerbescheid 2027" in it.aufgabe.notiz && "15.02.2027" in it.aufgabe.notiz) }
        assertNull("Dokumenttext geht an keine KI", runBlocking { AssistentFragen(daten).let { f -> AssistentFragen.Eingabe("Fristen im Pachtvertrag").let { e -> f.auftrag(e, f.ausfuehren(e)) } } })
    }

    @Test fun `findet Wörter im Text eines Dokuments`() {
        val daten = Daten(listOf(vertrag.copy(text = "Die Haltung eines Papageis ist erlaubt.")))
        daten.frage("Papagei").zeilen.single().let { assertEquals("Mietvertrag Muster", it.titel); assertTrue("Steht im Dokument" in it.untertitel); assertEquals(Ziel.Dokument("d2"), it.ziel) }
        assertTrue("Ein Teil der Wörter reicht im langen Text nicht", daten.frage("Papagei Raumschiff").zeilen.isEmpty())
    }

    private val aufgaben = mutableMapOf<String, Aufgabenstand>(); private val eintraege = mutableMapOf<String, Protokolleintrag>(); private var kaputt = false
    private val ablage = object : Aufgabenablage {
        override suspend fun aufgabe(propertyId: String, id: String) = aufgaben[id]
        override suspend fun anlegen(aufgabe: Fristaufgabe) { if (kaputt) throw AenderungAbgelehnt("voll"); aufgaben[aufgabe.id] = Aufgabenstand(aufgabe, false) }
        override suspend fun entfernen(propertyId: String, id: String) { aufgaben.remove(id) }
    }
    private val protokoll = object : ProtokollSpeicher {
        override fun eintrag(id: String) = eintraege[id]
        override fun sichern(eintrag: Protokolleintrag) { eintraege[eintrag.id] = eintrag }
        override fun entfernen(id: String) { eintraege.remove(id) }
    }
    private fun uebernehmen(v: Fristvorschlag) = runBlocking { FristUebernehmen(ablage, protokoll) { LocalDateTime.of(2026, 11, 20, 10, 0) }.ausfuehren(v) }
    private fun zurueck(id: String) = runBlocking {
        AenderungZuruecknehmen(object : Belegablage { override suspend fun beleg(id: Int, internalId: String): Receipt? = null; override suspend fun speichern(beleg: Receipt) = error("nicht hier") }, protokoll,
            object : GehirnSpeicher { override fun aendern(aussteller: String, aenderung: (GehirnEintrag?) -> GehirnEintrag?) = error("nicht hier") }, KeineBuchungen, ablage).ausfuehren(id)
    }

    @Test fun `trägt jede Frist einmal ein und nimmt sie nur unverändert zurück`() {
        val v = Daten(listOf(vertrag)).frage("Fristen aus Dokumenten vorschlagen").fristvorschlaege.single(); assertTrue("Ein Vorschlag ändert nichts", aufgaben.isEmpty())
        val erste = uebernehmen(v); assertEquals("", erste.fehler); assertEquals(v.aufgabe, aufgaben.values.single().aufgabe); assertTrue("schon" in uebernehmen(v).fehler); assertEquals(1, aufgaben.size)
        Daten(listOf(vertrag), aufgaben.keys).frage("Fristen aus Dokumenten vorschlagen").let { assertTrue(it.fristvorschlaege.isEmpty()); assertTrue("schon eingetragen" in it.text) }
        assertEquals("", zurueck(erste.protokollId).fehler); assertTrue(aufgaben.isEmpty())
        val zweite = uebernehmen(v.copy(aufgabe = v.aufgabe.copy(titel = " Verlängern? ", faellig = "2028-09-30"))); assertEquals("Verlängern?" to "2028-09-30", aufgaben.values.single().aufgabe.let { it.titel to it.faellig })
        aufgaben[v.aufgabe.id] = aufgaben.getValue(v.aufgabe.id).copy(erledigt = true); assertTrue("erledigt" in zurueck(zweite.protokollId).fehler); assertEquals(1, aufgaben.size)
        aufgaben.clear(); val vorher = eintraege.size; kaputt = true; assertEquals("voll", uebernehmen(v).fehler); assertEquals("Kein Eintrag ohne Aufgabe", vorher, eintraege.size); kaputt = false
        assertTrue("Datum" in uebernehmen(v.copy(aufgabe = v.aufgabe.copy(faellig = ""))).fehler); assertTrue("Titel" in uebernehmen(v.copy(aufgabe = v.aufgabe.copy(titel = " "))).fehler); assertTrue(aufgaben.isEmpty())
    }
}
