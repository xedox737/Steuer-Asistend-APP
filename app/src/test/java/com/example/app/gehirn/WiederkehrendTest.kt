package com.example.app.gehirn

import com.example.app.Gefahrenstufe
import com.example.data.BankTransaction
import com.example.data.BankTransactionClassification
import com.example.data.Receipt
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class WiederkehrendTest {
    private var id = 0
    private fun beleg(name: String, datum: String, betrag: Double, haus: String = "a", kategorie: String = "Laufende Kosten", text: String = "") =
        Receipt(id = ++id, internalId = "b$id", aussteller = name, datum = datum, uhrzeit = "", bruttobetrag = betrag, hauptkategorie = kategorie,
            unterkategorie = "", kontoNr = "", beschreibung = text, propertyId = haus)
    private fun buchung(name: String, datum: String, betrag: Double, haus: String = "", art: String = BankTransactionClassification.NORMAL) =
        BankTransaction("t${++id}", "konto", datum, amount = betrag, counterparty = name, propertyId = haus, classification = art)
    private fun finde(belege: List<Receipt>, buchungen: List<BankTransaction> = emptyList(), heute: String = "2026-12-29", verbunden: List<Pair<String, String>> = emptyList(),
        anderweitig: Set<String> = emptySet(), archiviert: Set<String> = emptySet(), ruhend: Set<String> = emptySet()) =
        WiederkehrendErkennen().erkennen(WiederkehrendErkennen.Eingabe(belege, buchungen, verbunden, anderweitig, archiviert, ruhend, LocalDate.parse(heute)))
    private val versicherung get() = listOf(beleg("Muster Versicherung AG", "2024-03-10", 400.0), beleg("Muster Versicherung", "2025-03-14", 420.0))

    @Test fun yearlyBillIsExpectedThenMissingThenOver() {
        with(finde(versicherung, heute = "2026-02-01").single()) {
            assertEquals(Rhythmus.JAEHRLICH, rhythmus); assertEquals(WiederkehrendStand.ERWARTET, stand); assertFalse(fehlt)
            assertEquals(LocalDate.of(2026, 3, 14), naechste); assertEquals(410.0, ueblich, .001)
        }
        assertEquals(WiederkehrendStand.ERWARTET, finde(versicherung, heute = "2026-04-13").single().stand)
        assertTrue(finde(versicherung, heute = "2026-04-14").single().fehlt)
        assertEquals(WiederkehrendStand.BEENDET, finde(versicherung, heute = "2027-03-15").single().stand)
        assertEquals(Gefahrenstufe.LESEN, WiederkehrendErkennen().stufe)
    }

    @Test fun rhythmsNeedEnoughSimilarEvidence() {
        fun monate(vararg tage: String, betrag: (Int) -> Double = { 80.0 }) = finde(tage.mapIndexed { i, tag -> beleg("Hausmeister", tag, betrag(i)) })
        assertEquals(Rhythmus.MONATLICH, monate("2026-10-01", "2026-11-03", "2026-12-01").single().rhythmus)
        assertEquals(Rhythmus.VIERTELJAEHRLICH, monate("2026-02-15", "2026-05-15", "2026-08-15", "2026-11-15").single().rhythmus)
        assertEquals(Rhythmus.HALBJAEHRLICH, monate("2026-01-10", "2026-07-12").single().rhythmus)
        assertTrue("Zwei Monate sind noch kein Muster", monate("2026-11-01", "2026-12-01").isEmpty())
        assertTrue("Unregelmäßig", monate("2026-01-01", "2026-01-09", "2026-06-20", "2026-08-02").isEmpty())
        assertTrue("Einkäufe mit ganz verschiedenen Beträgen", monate("2026-09-01", "2026-10-02", "2026-11-01", "2026-12-01") { listOf(12.0, 340.0, 55.0, 900.0)[it] }.isEmpty())
        assertEquals("Ein ausgelassener Monat stört nicht", Rhythmus.MONATLICH,
            monate("2026-06-01", "2026-07-01", "2026-08-01", "2026-10-01", "2026-11-01").single().rhythmus)
    }

    @Test fun twoContractsOfOneVendorAreSeparatedByAmount() {
        val funde = finde(listOf(beleg("Muster", "2024-01-15", 480.0), beleg("Muster", "2024-07-15", 120.0), beleg("Muster", "2025-01-15", 490.0),
            beleg("Muster", "2025-07-15", 120.0), beleg("Muster", "2026-01-15", 500.0), beleg("Muster", "2026-07-15", 125.0)))
        assertEquals(listOf(490.0, 120.0), funde.map { it.ueblich }); assertTrue(funde.all { it.rhythmus == Rhythmus.JAEHRLICH })
    }

    @Test fun propertiesIncomeAndLogbookStayApart() {
        assertTrue(finde(listOf(beleg("Muster", "2025-03-01", 100.0, "a"), beleg("Muster", "2026-03-01", 100.0, "b"))).isEmpty())
        assertTrue(finde(listOf("2025-03-01", "2026-03-01").map { beleg("Mieter", it, 100.0, kategorie = "Miete, Nebenkosten & Kaution") }).isEmpty())
        assertTrue(finde(listOf("2025-03-01", "2026-03-01").map { beleg("Fahrt", it, 100.0, text = "Fahrtenbuch: Haus A") }).isEmpty())
        assertTrue(finde(listOf("2025-03-01", "2026-03-01").map { beleg("Unbekannter Aussteller", it, 100.0) }).isEmpty())
        assertTrue(finde(versicherung, archiviert = setOf("a")).isEmpty())
    }

    @Test fun bankPaymentsCountOnceAndOnlyUpToTheLastImport() {
        val belege = listOf("2026-08-01", "2026-09-01", "2026-10-01").map { beleg("Stadtwerke", it, 90.0) }
        val zahlungen = listOf("2026-08-04", "2026-09-03", "2026-10-02", "2026-11-03").map { buchung("Stadtwerke GmbH", it, -90.0) }
        with(finde(belege, zahlungen).single()) {
            assertEquals("Beleg und Buchung sind dieselbe Zahlung", 4, this.zahlungen.size)
            assertEquals("Danach kam kein Import mehr", WiederkehrendStand.ERWARTET, stand); assertNull(letzte.belegId)
        }
        assertTrue(finde(belege, zahlungen + buchung("Sonstiges", "2026-12-20", 5.0)).single().fehlt)
        val verbunden = finde(belege, zahlungen, verbunden = zahlungen.take(3).mapIndexed { i, z -> z.transactionId to belege[i].internalId })
        assertEquals(4, verbunden.single().zahlungen.size)
    }

    @Test fun privateAssignedAndUnknownPaymentsAreIgnored() {
        fun reihe(haus: String = "", betrag: Double = -20.0, art: String = BankTransactionClassification.NORMAL) =
            listOf("2026-10-01", "2026-11-01", "2026-12-01").map { buchung("Streaming", it, betrag, haus, art) }
        assertTrue("Ohne Zuordnung vielleicht privat", finde(emptyList(), reihe()).isEmpty())
        assertEquals(1, finde(emptyList(), reihe("a")).size)
        assertTrue(finde(emptyList(), reihe("a", 20.0)).isEmpty())
        assertTrue(finde(emptyList(), reihe("a", art = BankTransactionClassification.PRIVATE_IGNORED)).isEmpty())
        reihe("a").let { raten -> assertTrue(finde(emptyList(), raten, anderweitig = raten.map { it.transactionId }.toSet()).isEmpty()) }
    }

    @Test fun unusualAmountsComparePreviousPaymentsOnly() {
        val belege = listOf(400.0, 410.0, 500.0, 415.0).mapIndexed { i, betrag -> beleg("Muster", "${2023 + i}-03-01", betrag) }
        val fund = finde(belege).single()
        assertNull("Zum ersten gibt es keinen Vergleich", fund.auffaellig(belege[0].id)); assertNull(fund.auffaellig(belege[1].id))
        assertEquals(Auffaellig(405.0, 23), fund.auffaellig(belege[2].id)); assertNull(fund.auffaellig(belege[3].id)); assertNull(fund.auffaellig(-1))
    }

    @Test fun quietEntriesStayVisibleButDoNotRemind() {
        val still = finde(versicherung, heute = "2026-06-01", ruhend = setOf(WiederkehrendErkennen.schluessel("Muster Versicherung AG", "a"))).single()
        assertEquals(WiederkehrendStand.FEHLT, still.stand); assertFalse(still.fehlt)
    }
}
