package com.example.app.objekt

import com.example.data.PropertyMetadata
import org.junit.Assert.*
import org.junit.Test

class ObjektangabenTest {
    private val objekt = PropertyMetadata(id = 4, propertyId = "haus", name = "Haus", wohneinheiten = "WE 01", heizung = "Gas", grundsteuerProJahr = 612.755)

    @Test fun jedeAngabeWirdGelesenWieSieEingetragenWurde() {
        val werte = Objektangabe.entries.associateWith {
            when (it.art) { Angabenart.TEXT -> "Text ${it.name}"; Angabenart.DATUM -> "2030-02-28"; Angabenart.ANZAHL -> "12"; Angabenart.BETRAG -> "1.234,50" }
        }
        val neu = Objektangaben.eintragen(PropertyMetadata(), werte)!!
        werte.filterKeys { it.art != Angabenart.BETRAG }.forEach { (angabe, wert) -> assertEquals(angabe.name, wert, angabe.lesen(neu)) }
        assertEquals(1_234.5, neu.grundsteuerProJahr, 0.0)
        assertEquals(PropertyMetadata(), Objektangaben.eintragen(neu, werte.mapValues { "" }))
    }

    @Test fun unveraendertesOeffnenUndSpeichernAendertNichts() {
        assertEquals(objekt, Objektangaben.eintragen(objekt, Objektangabe.entries.associateWith { it.lesen(objekt) }))
    }

    @Test fun ungueltigeEingabenAendernNichts() {
        listOf(Objektangabe.STELLPLAETZE to "zwei", Objektangabe.STELLPLAETZE to "-1", Objektangabe.GRUNDSTEUER to "-5", Objektangabe.GRUNDSTEUER to "abc",
            Objektangabe.ENERGIEAUSWEIS to "31.02.2030").forEach { (angabe, text) ->
            assertNotNull("$angabe $text", Objektangaben.fehler(angabe, text))
            assertNull(Objektangaben.eintragen(objekt, mapOf(angabe to text, Objektangabe.HEIZUNG to "Neu")))
        }
    }
}
