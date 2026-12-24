package com.example.app.uebersicht

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class MonatsuebersichtTest {
    private fun zahlung(datum: String, betrag: Double, art: Zahlungsart, kategorie: String = "") =
        Zahlung(LocalDate.parse(datum), betrag, art, kategorie)
    private val oktober = YearMonth.of(2026, 10)
    private val november = YearMonth.of(2026, 11)
    private val uebersicht = Monatsuebersicht(listOf(
        zahlung("2026-10-01", 7500.0, Zahlungsart.EINNAHME), zahlung("2026-10-31", 1860.0, Zahlungsart.KREDITRATE),
        zahlung("2026-11-01", 7400.0, Zahlungsart.EINNAHME), zahlung("2026-11-30", 1515.0, Zahlungsart.KREDITRATE),
        zahlung("2026-11-12", 245.0, Zahlungsart.AUSGABE, "Handwerker"), zahlung("2026-11-13", 330.0, Zahlungsart.AUSGABE, "Hausmeister")
    ))

    @Test fun monatTrenntAusgabenUndKreditraten() {
        val werte = uebersicht.monat(november)
        assertEquals(7400.0, werte.einnahmen, .001); assertEquals(575.0, werte.ausgaben, .001)
        assertEquals(1515.0, werte.kreditraten, .001); assertEquals(2090.0, werte.abfluss, .001)
        assertEquals(5310.0, werte.cashflow, .001)
    }
    @Test fun verlaufIstLueckenlosUeberDenJahreswechsel() {
        val verlauf = uebersicht.verlauf(YearMonth.of(2027, 1), 4)
        assertEquals(listOf("2026-10", "2026-11", "2026-12", "2027-01"), verlauf.map { it.monat.toString() })
        assertEquals(listOf(5640.0, 5310.0, 0.0, 0.0), verlauf.map { it.cashflow })
    }
    @Test fun veraenderungVergleichtMitVormonatUndFehltImErstenMonat() {
        assertEquals(-330.0, uebersicht.veraenderung(november)!!, .001)
        assertNull(uebersicht.veraenderung(oktober))
        assertNull(Monatsuebersicht(emptyList()).veraenderung(oktober))
        assertEquals(0.0, uebersicht.veraenderung(YearMonth.of(2027, 1))!!, .001)
    }
    @Test fun jahressummeBleibtImKalenderjahr() {
        assertEquals(10950.0, uebersicht.jahresCashflow(november), .001)
        assertEquals(5640.0, uebersicht.jahresCashflow(oktober), .001)
        assertEquals(0.0, uebersicht.jahresCashflow(YearMonth.of(2027, 3)), .001)
    }
    @Test fun kategorienSindSortiertUndDerRestBleibtInDerSumme() {
        assertEquals(listOf("Kreditraten", "Hausmeister", "Handwerker"), uebersicht.ausgabenNachKategorie(november).map { it.kategorie })
        val viele = Monatsuebersicht((1..9).map { zahlung("2026-11-0$it", it * 10.0, Zahlungsart.AUSGABE, "K$it") })
        val zeilen = viele.ausgabenNachKategorie(november)
        assertEquals(6, zeilen.size)
        assertEquals(Kategoriesumme("Weitere 4 Kategorien", 100.0), zeilen.last())
        assertEquals(viele.monat(november).abfluss, zeilen.sumOf { it.betrag }, .001)
    }
}
