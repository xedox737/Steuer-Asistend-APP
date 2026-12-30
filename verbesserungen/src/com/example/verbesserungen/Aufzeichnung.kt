package com.example.verbesserungen

import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class Idee(val id: String, val zeit: Long, val seite: String, val text: String)

/** Entscheidung des Nutzers zu einem Vorschlag. [wichtig]: 0 egal, 1 gut, 2 wichtig. [ki]: von der KI ausgearbeiteter Text. */
internal data class Urteil(val imBericht: Boolean = false, val verworfen: Boolean = false, val wichtig: Int = 1, val ki: String = "")

internal data class Stand(val ideen: List<Idee> = emptyList(), val urteile: Map<String, Urteil> = emptyMap())

/**
 * Eigener kleiner Speicher im [ordner], getrennt von Datenbank, Sicherung und Gehirn. Mit dem Ordner ist alles weg.
 * Ereignisse werden zeilenweise angehängt, damit ein Absturz höchstens die letzte Zeile kostet.
 */
internal class Aufzeichnung(private val ordner: File, private val hoechstens: Int = 6_000, private val jetzt: () -> Long = System::currentTimeMillis) {
    private val datei get() = File(ordner, "ereignisse.jsonl")
    private val standDatei get() = File(ordner, "stand.json")
    private val schreiber = Executors.newSingleThreadExecutor { Thread(it, "verbesserungen").apply { isDaemon = true } }
    private val liste = ArrayDeque<Ereignis>()
    private val _anzahl = MutableStateFlow(0)
    /** Ändert sich mit jedem neuen Ereignis. */
    val anzahl = _anzahl.asStateFlow()
    private val _stand = MutableStateFlow(Stand())
    val stand = _stand.asStateFlow()

    init {
        runCatching { datei.forEachLine { zeile -> lesen(zeile)?.let(liste::add) } }
        if (liste.size > hoechstens) {
            while (liste.size > hoechstens * 3 / 4) liste.removeFirst()
            runCatching { ersetzen(datei, liste.joinToString("") { zeile(it) + "\n" }) }
        }
        _stand.value = runCatching { standLesen(standDatei.readText()) }.getOrDefault(Stand())
        _anzahl.value = liste.size
    }

    fun ereignisse(): List<Ereignis> = synchronized(liste) { liste.toList() }

    /** Von jedem Thread aus aufrufbar. [sofort] schreibt noch im Aufruf, z. B. bei einem Absturz. */
    fun merken(art: Art, wo: String = "", zahl: Int = 0, sofort: Boolean = false) {
        val ereignis = Ereignis(jetzt(), art, kennung(wo), zahl)
        synchronized(liste) { liste += ereignis; _anzahl.value += 1 }
        val schreiben = Runnable { runCatching { ordner.mkdirs(); datei.appendText(zeile(ereignis) + "\n") } }
        if (sofort) schreiben.run() else schreiber.execute(schreiben)
    }

    fun ideeSpeichern(idee: Idee) = aendern { s -> s.copy(ideen = if (s.ideen.any { it.id == idee.id }) s.ideen.map { if (it.id == idee.id) idee else it } else s.ideen + idee) }
    fun ideeLoeschen(id: String) = aendern { s -> s.copy(ideen = s.ideen.filter { it.id != id }) }
    fun urteilen(id: String, neu: (Urteil) -> Urteil) = aendern { s -> s.copy(urteile = s.urteile + (id to neu(s.urteile[id] ?: Urteil()))) }

    fun allesLoeschen() {
        synchronized(liste) { liste.clear(); _anzahl.value = 0 }
        synchronized(_stand) { _stand.value = Stand() }
        schreiber.execute { datei.delete(); standDatei.delete() }
    }

    /** Wartet, bis alles geschrieben ist. */
    fun warten() { schreiber.submit {}.get() }

    private fun aendern(neu: (Stand) -> Stand) {
        val stand = synchronized(_stand) { neu(_stand.value).also { _stand.value = it } }
        schreiber.execute { runCatching { ersetzen(standDatei, standZeile(stand)) } }
    }

    private fun ersetzen(ziel: File, inhalt: String) {
        ordner.mkdirs()
        val neu = File(ordner, ziel.name + ".neu").apply { writeText(inhalt) }
        if (!neu.renameTo(ziel)) { ziel.writeText(inhalt); neu.delete() }
    }

    companion object {
        fun kennung(text: String) = text.filter { it.isLetterOrDigit() || it in " _.:()&-" }.take(100)
        private fun zeile(e: Ereignis) = JSONObject().put("t", e.zeit).put("a", e.art.name).put("w", e.wo).put("n", e.zahl).toString()
        private fun lesen(zeile: String) = runCatching {
            JSONObject(zeile).let { Ereignis(it.getLong("t"), Art.valueOf(it.getString("a")), it.optString("w"), it.optInt("n")) }
        }.getOrNull()
        private fun standZeile(s: Stand) = JSONObject()
            .put("ideen", JSONArray(s.ideen.map { JSONObject().put("id", it.id).put("t", it.zeit).put("seite", it.seite).put("text", it.text) }))
            .put("urteile", JSONObject().apply { s.urteile.forEach { (id, u) -> put(id, JSONObject().put("bericht", u.imBericht).put("weg", u.verworfen).put("wichtig", u.wichtig).put("ki", u.ki)) } })
            .toString()
        private fun standLesen(text: String): Stand = JSONObject(text).let { root ->
            val ideen = root.getJSONArray("ideen"); val urteile = root.getJSONObject("urteile")
            Stand((0 until ideen.length()).map { ideen.getJSONObject(it) }.map { Idee(it.getString("id"), it.getLong("t"), it.optString("seite"), it.getString("text")) },
                urteile.keys().asSequence().associateWith { id -> urteile.getJSONObject(id).let { Urteil(it.optBoolean("bericht"), it.optBoolean("weg"), it.optInt("wichtig", 1), it.optString("ki")) } })
        }
    }
}
