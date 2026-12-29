package com.example.lokaleki.anschluss

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Gemma 4 E2B von Google (Lizenz Apache 2.0). Adresse, Größe und Prüfsumme gehören zu genau dieser Fassung. */
internal object Gemma {
    const val DATEI = "gemma-4-E2B-6e5c4f1e.litertlm"
    const val GROESSE = 2_588_147_712L
    const val SHA256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
    private const val ADRESSE = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/6e5c4f1e395deb959c494953478fa5cec4b8008f/gemma-4-E2B-it.litertlm"

    fun oeffnen(ab: Long): Modelldatei.Antwort {
        val verbindung = URL(ADRESSE).openConnection() as HttpURLConnection
        verbindung.connectTimeout = 20_000; verbindung.readTimeout = 30_000
        if (ab > 0) verbindung.setRequestProperty("Range", "bytes=$ab-")
        return Modelldatei.Antwort(verbindung.responseCode, { verbindung.inputStream }, verbindung::disconnect)
    }
}

/** Die Modelldatei auf dem Gerät: laden, fortsetzen, prüfen, löschen. Erst nach bestandener Prüfung trägt sie ihren endgültigen Namen. */
internal class Modelldatei(
    private val ordner: File, val zwischenspeicher: File, private val name: String = Gemma.DATEI,
    private val groesse: Long = Gemma.GROESSE, private val sha256: String = Gemma.SHA256,
    private val freierPlatz: () -> Long = { ordner.apply { mkdirs() }.usableSpace }, private val oeffnen: (ab: Long) -> Antwort = Gemma::oeffnen
) {
    class Antwort(val code: Int, val inhalt: () -> InputStream, val schliessen: () -> Unit = {})
    sealed interface Ergebnis {
        data object Fertig : Ergebnis
        /** Verbindung gestört; das Geladene bleibt für den nächsten Versuch. */
        data object Spaeter : Ergebnis
        data object Abgebrochen : Ergebnis
        data class Fehler(val text: String) : Ergebnis
    }

    val datei = File(ordner, name)
    private val teil = File(ordner, "$name.teil")

    val vorhanden get() = datei.length() == groesse
    val geladen get() = if (vorhanden) groesse else teil.length()

    /** Fehlender Speicherplatz in Bytes, 0 wenn es reicht. Beim ersten Start legt die KI einen Zwischenspeicher an. */
    fun fehlenderPlatz() = (groesse - geladen + RESERVE - freierPlatz()).coerceAtLeast(0)

    fun laden(fortschritt: (Long) -> Unit, pruefung: () -> Unit, weiter: () -> Boolean): Ergebnis {
        if (vorhanden) return Ergebnis.Fertig
        ordner.mkdirs()
        ordner.listFiles()?.filter { it != teil }?.forEach { it.delete() }
        if (teil.length() > groesse) teil.delete()
        if (teil.length() < groesse) try {
            val antwort = oeffnen(teil.length())
            try {
                when (antwort.code) {
                    200, 206 -> {}
                    408, 429, in 500..599 -> return Ergebnis.Spaeter
                    else -> return Ergebnis.Fehler("Das Modell ist beim Anbieter gerade nicht abrufbar (Antwort ${antwort.code}). Versuche es später noch einmal.")
                }
                antwort.inhalt().use { quelle ->
                    // Mit 200 beginnt der Server von vorn.
                    FileOutputStream(teil, antwort.code == 206).use { ziel ->
                        val puffer = ByteArray(1 shl 16)
                        var stand = if (antwort.code == 206) teil.length() else 0L
                        while (stand < groesse) {
                            if (!weiter()) return Ergebnis.Abgebrochen
                            val gelesen = quelle.read(puffer, 0, minOf(puffer.size.toLong(), groesse - stand).toInt())
                            if (gelesen < 0) break
                            ziel.write(puffer, 0, gelesen); stand += gelesen; fortschritt(stand)
                        }
                    }
                }
            } finally { antwort.schliessen() }
        } catch (_: IOException) {
            return if (fehlenderPlatz() > 0) Ergebnis.Fehler("Der Speicherplatz reicht nicht mehr.") else Ergebnis.Spaeter
        }
        if (!weiter()) return Ergebnis.Abgebrochen
        if (teil.length() < groesse) return Ergebnis.Spaeter
        pruefung()
        val summe = pruefsumme(weiter) ?: return Ergebnis.Abgebrochen
        if (summe != sha256) {
            teil.delete()
            return Ergebnis.Fehler("Die geladene Datei ist beschädigt und wurde gelöscht. Bitte noch einmal laden.")
        }
        return if (teil.renameTo(datei)) Ergebnis.Fertig else Ergebnis.Fehler("Das Modell konnte nicht gespeichert werden.")
    }

    fun loeschen() {
        ordner.listFiles()?.forEach { it.delete() }
        zwischenspeicher.deleteRecursively()
    }

    private fun pruefsumme(weiter: () -> Boolean): String? {
        val rechnen = MessageDigest.getInstance("SHA-256")
        val puffer = ByteArray(1 shl 20)
        FileInputStream(teil).use { quelle ->
            while (true) {
                if (!weiter()) return null
                val gelesen = quelle.read(puffer)
                if (gelesen < 0) break
                rechnen.update(puffer, 0, gelesen)
            }
        }
        return rechnen.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object { const val RESERVE = 1_500_000_000L }
}
