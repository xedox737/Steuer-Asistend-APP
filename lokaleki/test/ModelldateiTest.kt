package com.example.lokaleki.anschluss

import com.example.lokaleki.anschluss.Modelldatei.Ergebnis
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelldateiTest {
    @get:Rule val ordner = TemporaryFolder()
    private val inhalt = ByteArray(200_000) { (it * 7).toByte() }
    private val summe = MessageDigest.getInstance("SHA-256").digest(inhalt).joinToString("") { "%02x".format(it) }
    private val ziel get() = File(ordner.root, "ki")
    private val teil get() = File(ziel, "modell.teil")
    private val anfragen = mutableListOf<Long>()

    private fun datei(sha: String = summe, platz: Long = Long.MAX_VALUE, server: (Long) -> Modelldatei.Antwort) =
        Modelldatei(ziel, File(ordner.root, "cache"), "modell", inhalt.size.toLong(), sha, { platz }) { anfragen += it; server(it) }
    private fun rest(ab: Long, code: Int = if (ab > 0) 206 else 200) = Modelldatei.Antwort(code, { ByteArrayInputStream(inhalt, ab.toInt(), inhalt.size) })
    private fun Modelldatei.los(weiter: () -> Boolean = { true }) = laden({}, {}, weiter)
    /** Bricht nach [bytes] ab, wie eine verlorene Verbindung. */
    private fun abbruchNach(bytes: Int) = Modelldatei.Antwort(200, { object : InputStream() {
        private val quelle = ByteArrayInputStream(inhalt, 0, bytes)
        override fun read() = quelle.read().also { if (it < 0) throw IOException("weg") }
        override fun read(b: ByteArray, off: Int, len: Int) = quelle.read(b, off, len).also { if (it < 0) throw IOException("weg") }
    } })

    @Test fun completeDownloadIsCheckedAndGetsItsFinalName() {
        val staende = mutableListOf<Long>(); var geprueft = false
        val datei = datei { rest(it) }
        assertEquals(Ergebnis.Fertig, datei.laden({ staende += it }, { geprueft = true }, { true }))
        assertTrue(datei.vorhanden); assertTrue(geprueft); assertArrayEquals(inhalt, datei.datei.readBytes()); assertFalse(teil.exists())
        assertEquals(inhalt.size.toLong(), staende.last()); assertEquals(staende.sorted(), staende)
        assertEquals(Ergebnis.Fertig, datei.los()); assertEquals("Vorhandenes wird nicht noch einmal geladen", 1, anfragen.size)
    }

    @Test fun lostConnectionContinuesWhereItStopped() {
        var erster = true
        val datei = datei { ab -> if (erster) { erster = false; abbruchNach(90_000) } else rest(ab) }
        assertEquals(Ergebnis.Spaeter, datei.los()); assertFalse(datei.vorhanden); assertEquals(90_000L, datei.geladen)
        assertEquals(Ergebnis.Fertig, datei.los()); assertEquals(listOf(0L, 90_000L), anfragen); assertArrayEquals(inhalt, datei.datei.readBytes())
    }

    @Test fun serverThatStartsOverDoesNotDuplicateData() {
        ziel.mkdirs(); teil.writeBytes(inhalt.copyOf(50_000))
        val datei = datei { rest(0, 200) }
        assertEquals(Ergebnis.Fertig, datei.los()); assertArrayEquals(inhalt, datei.datei.readBytes())
    }

    @Test fun damagedFileIsNeverUsed() {
        val datei = datei(sha = "0".repeat(64)) { rest(it) }
        assertTrue(datei.los() is Ergebnis.Fehler); assertFalse(datei.vorhanden); assertFalse(teil.exists())
    }

    @Test fun serverAnswersDecideBetweenRetryAndStop() {
        assertEquals(Ergebnis.Spaeter, datei { Modelldatei.Antwort(503, { throw IOException() }) }.los())
        assertEquals(Ergebnis.Spaeter, datei { throw IOException("kein Netz") }.los())
        assertTrue(datei { Modelldatei.Antwort(404, { throw IOException() }) }.los() is Ergebnis.Fehler)
    }

    @Test fun stoppingKeepsThePartAndRemovingClearsEverything() {
        var schritte = 0
        val datei = datei { rest(it) }
        assertEquals(Ergebnis.Abgebrochen, datei.los { schritte++ < 1 }); assertTrue(datei.geladen > 0); assertFalse(datei.vorhanden)
        datei.zwischenspeicher.mkdirs(); File(datei.zwischenspeicher, "x").writeText("x")
        datei.loeschen(); assertEquals(0L, datei.geladen); assertFalse(datei.zwischenspeicher.exists())
    }

    @Test fun missingSpaceCountsWhatIsAlreadyThere() {
        val datei = datei(platz = 1_500_100_000L) { rest(it) }
        assertEquals(100_000L, datei.fehlenderPlatz())
        ziel.mkdirs(); teil.writeBytes(inhalt.copyOf(100_000)); assertEquals(0L, datei.fehlenderPlatz())
    }

    @Test fun olderModelVersionIsRemovedWhenANewOneIsLoaded() {
        ziel.mkdirs(); val alt = File(ziel, "altes-modell").apply { writeText("alt") }
        assertEquals(Ergebnis.Fertig, datei { rest(it) }.los()); assertFalse(alt.exists())
    }
}
