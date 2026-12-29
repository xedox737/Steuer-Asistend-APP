package com.example.app.assistent

import com.example.app.gehirn.*
import com.example.app.uebersicht.Zahlung
import com.example.app.uebersicht.Zahlungsart
import com.example.data.BankTransaction
import com.example.data.Receipt
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AssistentTest {
    private val heute = LocalDate.of(2026, 11, 20)
    private val buch = Woerterbuch(
        listOf(Woerterbuch.Immobilie("a", "Haus A", "Musterweg 1"), Woerterbuch.Immobilie("b", "Haus Mai", "Beispielstraße 2")),
        listOf(Woerterbuch.Einheit("a", "a1", "WE01", "Erika Beispiel"), Woerterbuch.Einheit("b", "b1", "WE01")),
        mapOf("Betriebs- / Nebenkosten" to listOf("Gebäudeversicherung", "Grundsteuer", "Hauswart/Hausmeister"),
            "Renovierungs- / Reparaturkosten & Investitionen" to listOf("Sanitär", "Bad"), "Miete, Nebenkosten & Kaution" to listOf("Kaltmiete")),
        setOf("Miete", "Nebenkosten"), setOf("Muster Versicherung AG", "Versicherung", "Sanitär Beispiel GmbH", "Hausmeister Test"), setOf("Erika Beispiel"))
    private fun frage(text: String) = FrageVerstehen.verstehen(text, heute, buch)

    private fun zahlung(datum: String, betrag: Double, art: Zahlungsart, kategorie: String, name: String, haus: String = "a", id: Int? = null, einheit: String = "") =
        Zahlung(LocalDate.parse(datum), betrag, art, kategorie, name, "", haus, einheit, id, if (id == null) "tx-$datum" else null)
    private fun beleg(id: Int, name: String, haus: String = "a", kategorie: String = "Betriebs- / Nebenkosten", geprueft: Boolean = true) = Receipt(id = id, internalId = "r$id", aussteller = name, datum = "2026-03-12", uhrzeit = "",
        bruttobetrag = 50.0, hauptkategorie = kategorie, unterkategorie = "", kontoNr = "", beschreibung = "", propertyId = haus, pruefstatus = if (geprueft) "GEPRUEFT" else "PRUEFEN", exportStatus = if (geprueft) "EXPORTBEREIT" else "ENTWURF")

    private inner class Daten(val zahlungen: List<Zahlung> = emptyList(), val belege: List<Receipt> = emptyList(), val regelmaessig: List<Wiederkehrend> = emptyList(), val aufgaben: List<Termin> = emptyList(),
        val notizen: List<Notiz> = emptyList(), val offen: Int = 0, val mieten: List<OffeneMiete> = emptyList(), val gelernt: List<GehirnEintrag> = emptyList()) : AssistentDaten {
        var monate = emptyList<YearMonth>()
        override val heute = this@AssistentTest.heute
        override suspend fun woerterbuch() = buch
        override suspend fun zahlungen() = zahlungen
        override suspend fun offeneMieten(monate: List<YearMonth>) = mieten.filter { it.monat in monate }.also { this.monate = monate }
        override suspend fun wiederkehrend() = regelmaessig
        override suspend fun aufgaben() = aufgaben
        override suspend fun belege() = belege
        override suspend fun buchungen() = emptyList<BankTransaction>()
        override suspend fun offeneBuchungen() = offen
        override suspend fun dokumente() = listOf(Dokument("Mietvertrag WE01", "a", "2024-01-01"))
        override suspend fun notizen() = notizen
        override suspend fun gelerntes() = gelernt
    }
    private fun Daten.antwort(text: String, haus: String = "") = runBlocking { AssistentFragen(this@antwort).ausfuehren(AssistentFragen.Eingabe(text, haus)) }

    @Test fun `erkennt häufige Fragen`() {
        mapOf("Welche Mieten sind offen?" to Thema.OFFENE_MIETEN, "Wer hat die Miete noch nicht bezahlt?" to Thema.OFFENE_MIETEN, "Mietrückstände" to Thema.OFFENE_MIETEN,
            "Was habe ich 2026 für Versicherung ausgegeben?" to Thema.AUSGABEN, "Was kostet mich Haus A im Monat?" to Thema.AUSGABEN, "Welche Rechnungen fehlen?" to Thema.FEHLENDE_RECHNUNGEN,
            "Was steht als Nächstes an?" to Thema.ANSTEHENDES, "Welche Belege muss ich prüfen?" to Thema.ZU_PRUEFEN, "Belege ohne Zuordnung" to Thema.OHNE_ZUORDNUNG,
            "Mieteinnahmen 2025" to Thema.EINNAHMEN, "Cashflow letztes Jahr" to Thema.CASHFLOW, "Kreditraten 2026" to Thema.KREDITRATEN, "Sanitär Beispiel" to Thema.SUCHE)
            .forEach { (text, thema) -> assertEquals(text, thema, frage(text).thema) }
    }

    @Test fun `versteht Zeiträume und nennt nie einen Monat in der Zukunft`() {
        fun zeit(text: String) = frage("Ausgaben $text").zeitraum!!.let { it.von.toString() to it.bis.toString() }
        assertEquals("2026-01" to "2026-12", zeit("")); assertEquals("2025-01" to "2025-12", zeit("letztes Jahr")); assertEquals("2024-01" to "2024-12", zeit("2024"))
        assertEquals("2026-03" to "2026-03", zeit("im März")); assertEquals("2025-12" to "2025-12", zeit("Dezember")); assertEquals("2024-03" to "2024-03", zeit("März 2024"))
        assertEquals("2026-10" to "2026-10", zeit("letzten Monat")); assertEquals("2025-04" to "2025-06", zeit("2. Quartal 2025"))
        assertNull(frage("Was habe ich insgesamt für Versicherung ausgegeben?").zeitraum)
    }

    @Test fun `ordnet Kategorien, Händler und Immobilien zu`() {
        frage("Was habe ich 2026 für Versicherungen in Haus A ausgegeben?").let { assertEquals(setOf("Gebäudeversicherung"), it.kategorien); assertEquals(setOf("a"), it.immobilien); assertTrue(it.haendler.isEmpty() && it.suchwoerter.isEmpty()) }
        assertEquals(setOf("Muster Versicherung AG"), frage("Wie viel habe ich an Muster Versicherung bezahlt?").haendler)
        frage("Ausgaben Haus Mai").let { assertEquals(setOf("b"), it.immobilien); assertEquals("2026", it.zeitraum!!.text) }
        assertTrue(frage("Was habe ich für Reparaturen ausgegeben?").kategorien.containsAll(setOf("Sanitär", "Bad")))
        assertEquals("gleicher Einheitenname in zwei Häusern", setOf("a1"), frage("Ausgaben WE01 Haus A").einheiten)
        assertEquals(Thema.EINNAHMEN, frage("Was hat Erika Beispiel 2026 bezahlt?").thema)
        frage("Wie viel Miete bekomme ich im Monat?").let { assertEquals(Thema.EINNAHMEN, it.thema); assertTrue("Miete" in it.kategorien && it.suchwoerter.isEmpty() && it.proMonat) }
        frage("Was zahle ich für Grundsteuer?").let { assertEquals(Thema.AUSGABEN, it.thema); assertEquals(setOf("Grundsteuer"), it.kategorien); assertTrue(it.suchwoerter.isEmpty()) }
        assertTrue("Nebenkosten" in frage("Einnahmen Nebenkosten").kategorien)
        assertEquals(listOf("schwimmbad"), frage("Ausgaben Schwimmbad").suchwoerter.filter { it == "schwimmbad" })
    }

    @Test fun `rechnet Summen und führt zu den Belegen`() {
        val daten = Daten(listOf(zahlung("2026-03-12", 689.50, Zahlungsart.AUSGABE, "Sanitär", "Sanitär Beispiel GmbH", id = 1), zahlung("2026-06-04", 350.0, Zahlungsart.AUSGABE, "Bad", "Bad Muster"),
            zahlung("2025-06-04", 999.0, Zahlungsart.AUSGABE, "Bad", "Bad Muster"), zahlung("2026-07-01", 48.90, Zahlungsart.AUSGABE, "Bad", "Baumarkt", haus = "", id = 3),
            zahlung("2026-01-05", 700.0, Zahlungsart.EINNAHME, "Miete", "Erika Beispiel"), zahlung("2026-02-01", 500.0, Zahlungsart.KREDITRATE, "", "Bank")))
        daten.antwort("Was habe ich 2026 für Reparaturen in Haus A ausgegeben?").let {
            assertEquals(1039.50, it.zahl!!, .001); assertEquals(listOf(Ziel.Buchung("tx-2026-06-04"), Ziel.Beleg(1)), it.zeilen.map(Zeile::ziel))
            assertEquals("1 Zahlung ohne Immobilie", it.hinweise.single().titel); assertEquals(Ziel.Beleg(3), it.hinweise.single().ziel); assertTrue("Haus A" in it.verstanden && "2026" in it.verstanden)
        }
        daten.antwort("Ausgaben 2026").let { assertEquals(1088.40, it.zahl!!, .001); assertTrue(it.fuss, "Kreditraten von 500,00" in it.fuss) }
        assertEquals(-888.40, daten.antwort("Cashflow 2026").zahl!!, .001)
        assertEquals("elf Monate bis heute", 1088.40 / 11, daten.antwort("Was kosten die Häuser 2026 pro Monat").let { it.zahl ?: daten.antwort("Ausgaben 2026 pro Monat").zahl!! }, .001)
        assertEquals("gewählte Immobilie", 1039.50, daten.antwort("Ausgaben 2026", "a").zahl!!, .001)
        daten.antwort("Ausgaben Schwimmbad 2026").let { assertNull("Unbekanntes darf nie die Gesamtsumme ergeben", it.zahl); assertTrue("„schwimmbad“" in it.verstanden) }
    }

    @Test fun `offene Mieten im laufenden Monat oder im genannten Zeitraum`() {
        val daten = Daten(mieten = listOf(OffeneMiete("Haus A · WE01", "a", "a1", YearMonth.of(2026, 11), 100.0, 600.0, 500.0), OffeneMiete("Haus A · WE01", "a", "a1", YearMonth.of(2026, 2), 600.0, 600.0, 0.0)))
        assertEquals(100.0, daten.antwort("Welche Mieten sind offen?").zahl!!, .001)
        assertEquals(700.0, daten.antwort("Welche Mieten sind 2026 offen?").zahl!!, .001); assertEquals("Zukunft zählt nicht", YearMonth.of(2026, 11), daten.monate.last())
        assertEquals("Es ist nichts offen.", daten.antwort("Offene Mieten Haus Mai").text)
    }

    @Test fun `nennt Fehlendes und Anstehendes`() {
        fun eintrag(name: String, naechste: LocalDate, stand: WiederkehrendStand, erinnern: Boolean = true) = Wiederkehrend("$name|a", name, "a", Rhythmus.MONATLICH, listOf(Zahlungspunkt(naechste.minusMonths(1), 85.0, 7, false)), naechste, stand, erinnern)
        val daten = Daten(regelmaessig = listOf(eintrag("Hausmeister Test", LocalDate.of(2026, 11, 5), WiederkehrendStand.FEHLT), eintrag("Wasser", LocalDate.of(2026, 12, 5), WiederkehrendStand.ERWARTET),
            eintrag("Ruhend", LocalDate.of(2026, 11, 5), WiederkehrendStand.FEHLT, false), eintrag("Alt", LocalDate.of(2025, 1, 1), WiederkehrendStand.BEENDET)),
            aufgaben = listOf(Termin("Heizung warten", LocalDate.of(2026, 11, 1), "a"), Termin("Irgendwann", null, "a"), Termin("Weit weg", LocalDate.of(2027, 8, 1), "a")), offen = 3)
        daten.antwort("Welche Rechnungen fehlen?").let { assertEquals(listOf("Hausmeister Test"), it.zeilen.map(Zeile::titel)); assertEquals("3 Bankbuchungen ohne Beleg", it.hinweise.single().titel) }
        daten.antwort("Was steht als Nächstes an?").let { assertEquals(listOf("Heizung warten", "Hausmeister Test", "Wasser", "Irgendwann"), it.zeilen.map(Zeile::titel)); assertTrue("überfällig" in it.zeilen[0].untertitel) }
    }

    @Test fun `sucht überall und sagt ehrlich, wenn nichts passt`() {
        val daten = Daten(belege = listOf(beleg(1, "Muster Versicherung AG"), beleg(2, "Baumarkt", haus = "", kategorie = "", geprueft = false)), notizen = listOf(Notiz("n", "Zähler steht im Keller", "Baumarkt")),
            gelernt = listOf(GehirnEintrag("Baumarkt", "Sonstige Ausgaben", "Sonstiges", "")))
        assertEquals(setOf(Zeilenart.NOTIZ, Zeilenart.GELERNTES, Zeilenart.BELEG), daten.antwort("Baumarkt").zeilen.map(Zeile::art).toSet())
        assertEquals(Zeilenart.NOTIZ, daten.antwort("Wo ist der Zähler?").zeilen.single().art)
        assertEquals("Erika Beispiel", daten.antwort("Erika").zeilen.single().titel); assertEquals(Zeilenart.DOKUMENT, daten.antwort("Mietvertrag").zeilen.single().art)
        assertEquals(Zeilenart.VORWISSEN, daten.antwort("Grundsteuer").zeilen.first().art)
        assertEquals("Dazu habe ich nichts gefunden.", daten.antwort("Raumschiff").text)
        assertTrue("teilweise" in daten.antwort("Baumarkt Raumschiff").text); assertTrue("nicht verstanden" in daten.antwort("Hast du das?").text)
        assertEquals(Ziel.Beleg(2), daten.antwort("Welche Belege muss ich prüfen?").zeilen.single().ziel); assertEquals(Ziel.Beleg(2), daten.antwort("Belege ohne Zuordnung").zeilen.single().ziel)
    }
}
