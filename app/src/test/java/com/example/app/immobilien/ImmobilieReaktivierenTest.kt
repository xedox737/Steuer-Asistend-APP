package com.example.app.immobilien

import com.example.app.immobilien.ImmobilieReaktivieren.Ergebnis
import com.example.data.PropertyMetadata
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ImmobilieReaktivierenTest {
    private val stored = PropertyMetadata(id = 7, propertyId = "p7", name = "Haus", wohneinheiten = "WE 1,WE 2",
        gesamtKaufpreis = 500_000.0, bildPfad = "bild.jpg", notizen = "Notiz", status = IMMOBILIE_ARCHIVIERT)
    private val saved = mutableListOf<PropertyMetadata>()
    private fun run(property: PropertyMetadata?) = runBlocking {
        ImmobilieReaktivieren({ id -> property?.takeIf { it.propertyId == id } }, { saved += it })("p7")
    }

    @Test fun onlyStatusChanges() {
        assertEquals(Ergebnis.REAKTIVIERT, run(stored))
        assertEquals(listOf(stored.copy(status = IMMOBILIE_AKTIV)), saved)
    }

    @Test fun activeOrMissingPropertyIsNotWritten() {
        assertEquals(Ergebnis.NICHT_ARCHIVIERT, run(stored.copy(status = IMMOBILIE_AKTIV)))
        assertEquals(Ergebnis.NICHT_GEFUNDEN, run(null))
        assertTrue(saved.isEmpty())
    }
}
