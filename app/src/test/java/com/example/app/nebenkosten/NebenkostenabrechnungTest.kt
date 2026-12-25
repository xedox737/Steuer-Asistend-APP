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

    @Test fun heatingWithReadingsIsSplitByConsumptionAndArea() {
        val beleg = listOf(Kostenbeleg(4, "Heizkosten", 4_760.0))
        val angabe = Verbrauchsangabe(20_000.0, 3_000.0, 70, "kWh")
        val ganz = Nebenkostenabrechnung.berechnen(daten(beleg).copy(verbrauch = mapOf("Heizkosten" to angabe)))
        // 70 % × 3.000/20.000 = 499,80 € und 30 % × 62/476 = 186,00 €
        assertEquals(68_580L, ganz.positionen.single().anteilCent); assertTrue(ganz.offen.isEmpty())
        assertEquals("70 % nach Verbrauch, 3.000 von 20.000 kWh, 30 % nach Fläche", ganz.positionen.single().schluessel)
        assertTrue(Nebenkostenabrechnung.anschreiben(ganz).contains("Heizkosten (70 % nach Verbrauch, 3.000 von 20.000 kWh, 30 % nach Fläche): Gesamtkosten 4.760,00 €, Ihr Anteil 685,80 €"))
        // Der abgelesene Verbrauch gilt schon für die Mietzeit; nur der Flächenanteil zählt nach Tagen.
        val halb = Nebenkostenabrechnung.berechnen(daten(beleg, beginn = LocalDate.of(2025, 12, 1)).copy(verbrauch = mapOf("Heizkosten" to angabe)))
        assertEquals(49_980L + Math.round(18_600.0 * 31 / 365), halb.positionen.single().anteilCent)
        val ohneMieter = Nebenkostenabrechnung.berechnen(daten(beleg).copy(verbrauch = mapOf("Heizkosten" to angabe.copy(mieter = null))))
        assertTrue(ohneMieter.positionen.isEmpty()); assertEquals(Umlage.PRUEFEN, ohneMieter.offen.single().umlage)
    }

    @Test fun waterCanBeFullyMeteredAndLetterThenNeedsNoAreaKey() {
        val wasser = Nebenkostenabrechnung.berechnen(daten(listOf(Kostenbeleg(1, "Frischwasser", 500.0))).copy(verbrauch = mapOf("Frischwasser" to Verbrauchsangabe(200.0, 41.5, 100, "m³"))))
        assertEquals(10_375L, wasser.anteilCent); assertEquals("100 % nach Verbrauch, 41,5 von 200 m³", wasser.positionen.single().schluessel)
        assertFalse(Nebenkostenabrechnung.anschreiben(wasser).contains("Verteilerschlüssel"))
        val direkt = Nebenkostenabrechnung.berechnen(daten(listOf(Kostenbeleg(1, "Frischwasser", 50.0, "we-1"))).copy(verbrauch = mapOf("Frischwasser" to Verbrauchsangabe(200.0, 1.0, 100))))
        assertEquals("Kosten einer Wohnung bleiben direkt", 5_000L, direkt.anteilCent)
    }

    @Test fun allSharesTogetherNeverExceedTheTotal() {
        val beleg = listOf(Kostenbeleg(4, "Heizkosten", 1_000.01))
        val summe = listOf(30.0 to 700.0, 50.0 to 1_000.0, 20.0 to 300.0).sumOf { (flaeche, verbrauch) ->
            Nebenkostenabrechnung.berechnen(daten(beleg, flaeche = flaeche, gesamt = 100.0).copy(verbrauch = mapOf("Heizkosten" to Verbrauchsangabe(2_000.0, verbrauch, 60)))).anteilCent }
        assertTrue("$summe", kotlin.math.abs(summe - 100_001L) <= 1)
    }

    @Test fun invalidReadingsAreRejected() {
        val gut = Verbrauchsangabe(100.0, 10.0, 70)
        assertNull(Nebenkostenabrechnung.verbrauchFehler("Heizkosten", gut))
        listOf(gut.copy(gesamt = 0.0), gut.copy(gesamt = Double.NaN), gut.copy(mieter = null), gut.copy(mieter = 101.0), gut.copy(mieter = -1.0), gut.copy(prozent = 49), gut.copy(prozent = 101))
            .forEach { assertNotNull("$it", Nebenkostenabrechnung.verbrauchFehler("Heizkosten", it)) }
        assertNull(Nebenkostenabrechnung.verbrauchFehler("Frischwasser", gut.copy(prozent = 40))); assertNotNull(Nebenkostenabrechnung.verbrauchFehler("Grundsteuer", gut))
        assertNull(Nebenkostenabrechnung.verbrauchHinweis("Heizkosten", 70)); assertNotNull(Nebenkostenabrechnung.verbrauchHinweis("Heizkosten", 80))
        assertNotNull(Nebenkostenabrechnung.hindernis(daten(vorlage).copy(verbrauch = mapOf("Heizkosten" to gut.copy(prozent = 10)))))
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
