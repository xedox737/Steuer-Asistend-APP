package com.example.app.nebenkosten

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class NebenkostenabrechnungTest {
    private fun daten(
        belege: List<Kostenbeleg>, beginn: LocalDate? = null, ende: LocalDate? = null, flaeche: Double = 62.0, gesamt: Double = 476.0,
        vorauszahlungen: Double = 1200.0, einbezogen: Set<String> = emptySet(), jahr: Int = 2025
    ) = Abrechnungsdaten(jahr, "Haus A", "Teststraße 1, Ulm", "WE01", "we-1", "A. Muster", beginn, ende, flaeche, gesamt, vorauszahlungen, true, belege, einbezogen)

    /** Beispiel aus der Vorlage; Heizung nur, weil sie hier ausdrücklich einbezogen ist. */
    private val vorlage = listOf(Kostenbeleg(1, "Grundsteuer", 1120.0), Kostenbeleg(2, "Frischwasser", 1980.0), Kostenbeleg(3, "Heizkosten", 4760.0),
        Kostenbeleg(4, "Müllbeseitigung", 640.0), Kostenbeleg(5, "Gebäudeversicherung", 1440.0), Kostenbeleg(6, "Hauswart/Hausmeister", 1020.0))

    @Test fun matchesTheExampleOfTheTemplate() {
        val ergebnis = Nebenkostenabrechnung.berechnen(daten(vorlage, einbezogen = setOf("Heizkosten")))
        assertEquals(mapOf("Grundsteuer" to 14588L, "Frischwasser" to 25790L, "Heizkosten" to 62000L, "Müllbeseitigung" to 8336L,
            "Gebäudeversicherung" to 18756L, "Hauswart/Hausmeister" to 13286L), ergebnis.positionen.associate { it.name to it.anteilCent })
        assertEquals(142756L, ergebnis.anteilCent); assertEquals(22756L, ergebnis.saldoCent)
        assertEquals("Nachzahlung Mieter: 227,56 €", Nebenkostenabrechnung.ergebnis(ergebnis))
    }

    @Test fun heatingOfTheWholeHouseIsNeverSplitByAreaWithoutConfirmation() {
        val ergebnis = Nebenkostenabrechnung.berechnen(daten(vorlage))
        assertTrue(ergebnis.positionen.none { it.name == "Heizkosten" })
        assertEquals(Umlage.PRUEFEN, ergebnis.offen.single().umlage); assertFalse(ergebnis.offen.single().einbezogen)
        assertEquals("Guthaben Mieter: 392,44 €", Nebenkostenabrechnung.ergebnis(ergebnis))
        val direkt = Nebenkostenabrechnung.berechnen(daten(listOf(Kostenbeleg(9, "Heizkosten", 700.0, "we-1"))))
        assertEquals(70000L, direkt.positionen.single().anteilCent); assertEquals("nur diese Wohnung", direkt.positionen.single().schluessel)
    }

    @Test fun landlordCostsStayOutEvenWhenSelected() {
        val ergebnis = Nebenkostenabrechnung.berechnen(daten(listOf(Kostenbeleg(1, "Hausverwaltungskosten", 500.0)), einbezogen = setOf("Hausverwaltungskosten")))
        assertTrue(ergebnis.positionen.isEmpty()); assertEquals(Umlage.NEIN, ergebnis.offen.single().umlage); assertFalse(ergebnis.offen.single().einbezogen)
    }

    @Test fun costsOfOtherUnitsNeverAppear() = assertTrue(
        Nebenkostenabrechnung.berechnen(daten(listOf(Kostenbeleg(1, "Frischwasser", 90.0, "we-2")))).let { it.positionen.isEmpty() && it.offen.isEmpty() })

    @Test fun partOfTheYearCountsByDaysIncludingLeapYears() {
        val ab = Nebenkostenabrechnung.berechnen(daten(listOf(Kostenbeleg(1, "Grundsteuer", 3650.0)), beginn = LocalDate.of(2025, 12, 1), flaeche = 100.0, gesamt = 100.0))
        assertEquals(31, ab.tage); assertEquals(31000L, ab.anteilCent)
        val schalt = Nebenkostenabrechnung.berechnen(daten(listOf(Kostenbeleg(1, "Grundsteuer", 3660.0)), ende = LocalDate.of(2024, 2, 29), flaeche = 100.0, gesamt = 100.0, jahr = 2024))
        assertEquals(366, schalt.jahrestage); assertEquals(60, schalt.tage); assertEquals(60000L, schalt.anteilCent)
        assertTrue(Nebenkostenabrechnung.anschreiben(schalt).contains("01.01.2024 bis 29.02.2024 (60 von 366 Tagen)"))
    }

    @Test fun creditNotesReduceTheCosts() = assertEquals(8000L, Nebenkostenabrechnung.berechnen(
        daten(listOf(Kostenbeleg(1, "Frischwasser", 100.0), Kostenbeleg(2, "Frischwasser", -20.0)), flaeche = 50.0, gesamt = 50.0)).anteilCent)

    @Test fun missingFoundationsAreNamedInsteadOfGuessed() {
        assertEquals("Für WE01 fehlt die Wohnfläche.", Nebenkostenabrechnung.hindernis(daten(vorlage, flaeche = 0.0)))
        assertNotNull(Nebenkostenabrechnung.hindernis(daten(vorlage, gesamt = 10.0)))
        assertNotNull(Nebenkostenabrechnung.hindernis(daten(vorlage, beginn = LocalDate.of(2026, 1, 1))))
        assertNotNull(Nebenkostenabrechnung.hindernis(daten(vorlage, vorauszahlungen = Double.NaN)))
        assertThrows(IllegalArgumentException::class.java) { Nebenkostenabrechnung.berechnen(daten(vorlage, flaeche = 0.0)) }
    }

    @Test fun letterNamesTotalsKeyShareAndPrepayments() {
        val text = Nebenkostenabrechnung.anschreiben(Nebenkostenabrechnung.berechnen(daten(vorlage)))
        listOf("Guten Tag A. Muster,", "62 m² Ihrer Wohnung von 476 m²", "Grundsteuer (nach Fläche): Gesamtkosten 1.120,00 €, Ihr Anteil 145,88 €",
            "Summe Ihrer Anteile: 807,56 €", "Abzüglich Ihrer Vorauszahlungen: 1.200,00 €", "Guthaben von 392,44 €").forEach { assertTrue(it, text.contains(it)) }
        assertEquals(LocalDate.of(2026, 12, 31), Nebenkostenabrechnung.frist(2025))
    }
}
