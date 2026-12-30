package com.example.app.einstellungen

import com.example.app.Gefahrenstufe
import com.example.data.OfflineBackupCoordinator
import com.example.data.OfflineBackupValidationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AppZuruecksetzenTest {
    private val sperre = OfflineBackupCoordinator()
    private var geloescht = 0
    private fun aktion(antwort: () -> Boolean = { true }) = AppZuruecksetzen(sperre) { geloescht++; antwort() }
    private fun AppZuruecksetzen.start(eingabe: String) = runBlocking { ausfuehren(eingabe) }

    @Test fun ohneBestaetigungswortWirdNichtsGeloescht() {
        listOf("", "ja", "LÖSCH", "LOESCHEN").forEach {
            assertEquals(ZuruecksetzenErgebnis.NICHT_BESTAETIGT, aktion().start(it))
        }
        assertEquals(0, geloescht)
        assertEquals(Gefahrenstufe.KRITISCH, aktion().stufe)
    }

    @Test fun mitBestaetigungswortWirdGenauEinmalGeloescht() {
        assertEquals(ZuruecksetzenErgebnis.GESTARTET, aktion().start(" löschen "))
        assertEquals(1, geloescht)
    }

    @Test fun laufendeSpeicherungWirdNichtAbgebrochen() {
        sperre.beginWrite().use {
            assertEquals(ZuruecksetzenErgebnis.BESCHAEFTIGT, aktion().start("LÖSCHEN"))
        }
        assertEquals(0, geloescht)
        assertEquals(ZuruecksetzenErgebnis.GESTARTET, aktion().start("LÖSCHEN"))
    }

    @Test fun waehrendDesLoeschensIstJedesSpeichernGesperrt() {
        aktion { assertThrows(OfflineBackupValidationException::class.java) { sperre.beginWrite() }; true }.start("LÖSCHEN")
        assertEquals(1, geloescht)
    }

    @Test fun ablehnungOderFehlerGibtDieAppWiederFrei() {
        assertEquals(ZuruecksetzenErgebnis.FEHLGESCHLAGEN, aktion { false }.start("LÖSCHEN"))
        assertEquals(ZuruecksetzenErgebnis.FEHLGESCHLAGEN, aktion { throw SecurityException() }.start("LÖSCHEN"))
        sperre.beginWrite().close()
    }
}
