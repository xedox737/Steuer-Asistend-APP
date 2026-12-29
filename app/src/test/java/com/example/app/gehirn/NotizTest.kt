package com.example.app.gehirn

import com.example.app.Gefahrenstufe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class NotizTest {
    private val werte = mutableMapOf<String, Notiz>()
    private var voll = false
    private val speicher = object : NotizSpeicher {
        override fun notizSichern(notiz: Notiz) { check(!voll) { "voll" }; werte[notiz.id] = notiz }
        override fun notizEntfernen(id: String) { check(!voll) { "voll" }; werte.remove(id) }
    }
    private fun speichere(notiz: Notiz) = runBlocking { NotizSpeichern(speicher) { LocalDate.of(2026, 12, 29) }.ausfuehren(notiz) }

    @Test fun savingTrimsDatesAndReplacesById() {
        assertNull(speichere(Notiz("1", "  Kundennummer 4711\nZeile zwei ", " Muster GmbH ", "a")))
        assertEquals(Notiz("1", "Kundennummer 4711\nZeile zwei", "Muster GmbH", "a", "2026-12-29"), werte["1"]); assertEquals("Kundennummer 4711", werte["1"]!!.titel)
        assertNull(speichere(Notiz("1", "Neu"))); assertEquals(1, werte.size)
        assertEquals("Bitte einen Text eingeben.", speichere(Notiz("2", " \n"))); assertEquals(1, werte.size)
        voll = true; assertEquals("voll", speichere(Notiz("1", "X"))); assertEquals("Neu", werte["1"]!!.text)
        assertEquals("voll", runBlocking { NotizLoeschen(speicher).ausfuehren("1") }); assertEquals(Gefahrenstufe.KRITISCH, NotizLoeschen(speicher).stufe)
        voll = false; runBlocking { assertNull(NotizLoeschen(speicher).ausfuehren("1")) }; assertTrue(werte.isEmpty())
    }

    @Test fun onlyNotesOfTheVendorBelongToAReceipt() {
        val ueberall = Notiz("1", "x", "Muster GmbH"); val nurA = ueberall.copy(propertyId = "a")
        assertTrue(ueberall.gehoertZu("muster", "b")); assertTrue(nurA.gehoertZu("Muster GmbH & Co. KG", "a"))
        assertFalse(nurA.gehoertZu("Muster GmbH", "b")); assertFalse(ueberall.gehoertZu("Mustermann", "a"))
        assertFalse("Ohne Händler nicht an jedem Beleg", Notiz("2", "x", propertyId = "a").gehoertZu("", "a"))
    }
}
