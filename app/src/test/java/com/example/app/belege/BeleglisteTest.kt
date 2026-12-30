package com.example.app.belege

import com.example.data.BankReceiptLink
import com.example.data.BankTransaction
import com.example.data.Receipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeleglisteTest {
    private fun beleg(id: Int, datum: String, betrag: Double = 10.0, uhrzeit: String = "", internalId: String = "b$id") = Receipt(id = id, internalId = internalId,
        aussteller = "Hausmeisterservice", datum = datum, uhrzeit = uhrzeit, bruttobetrag = betrag, hauptkategorie = "Betriebs- / Nebenkosten",
        unterkategorie = "", kontoNr = "", beschreibung = "")
    private fun buchung(id: String, betrag: Double, datum: String, name: String = "Hausmeisterservice") =
        BankTransaction(id, "konto", datum, amount = betrag, counterparty = name, purpose = "Rechnung")

    @Test fun belegeStehenNachMonatenUndOhneDatumImmerAmEnde() {
        val belege = listOf(beleg(1, "2026-10-28", 64.2), beleg(2, "kein Datum"), beleg(3, "2026-11-05", 85.0), beleg(4, "2026-11-11", -61.57),
            beleg(5, "2025-11-30"), beleg(6, "2026-11-11", uhrzeit = "09:00"))
        val neueste = Belegliste.monate(belege, BelegSortierung.NEUESTE)
        assertEquals(listOf("November 2026", "Oktober 2026", "November 2025", "Ohne Datum"), neueste.map { it.titel })
        assertEquals(listOf(6, 4, 3), neueste.first().belege.map { it.id })
        assertEquals(33.43, neueste.first().summe, 0.001)
        assertEquals(listOf(5, 1, 3, 4, 6, 2), Belegliste.sortiert(belege, BelegSortierung.AELTESTE).map { it.id })
        assertTrue(Belegliste.monate(emptyList(), BelegSortierung.NEUESTE).isEmpty())
    }

    @Test fun nurVerbindbareBuchungenWerdenAngebotenUndSchonVerbundeneNicht() {
        val beleg = beleg(1, "2026-11-05", 85.0)
        val buchungen = listOf(buchung("fern", -85.0, "2026-11-20", "Unbekannt"), buchung("passt", -85.0, "2026-11-06"), buchung("eingang", 85.0, "2026-11-06"))
        assertEquals("passt", Belegbuchungen.passende(beleg, emptyList(), buchungen).first().transactionId)
        assertTrue(Belegbuchungen.passende(beleg, emptyList(), buchungen).none { it.transactionId == "eingang" })
        val link = BankReceiptLink("l", "passt", 1, "b1", 85.0)
        assertTrue(Belegbuchungen.passende(beleg, listOf(link), buchungen).none { it.transactionId == "passt" })
        assertEquals(listOf("fern"), Belegbuchungen.suchen(buchungen, "unbekannt").map { it.transactionId })
        assertEquals(3, Belegbuchungen.suchen(buchungen, "85,00").size)
    }

    @Test fun doppelteInterneIdOrdnetKeineFremdeBuchungZu() {
        val eins = beleg(1, "2026-11-05", internalId = "gleich"); val zwei = beleg(2, "2026-11-05", internalId = "gleich")
        val link = BankReceiptLink("l", "tx", 1, "gleich", 10.0); val tx = listOf(buchung("tx", -10.0, "2026-11-05"))
        assertEquals(1, Belegbuchungen.verknuepft(eins, listOf(eins, zwei), listOf(link), tx).size)
        assertTrue(Belegbuchungen.verknuepft(zwei, listOf(eins, zwei), listOf(link), tx).isEmpty())
        assertEquals(1, Belegbuchungen.verknuepft(zwei, listOf(zwei), listOf(link), tx).size)
    }
}
