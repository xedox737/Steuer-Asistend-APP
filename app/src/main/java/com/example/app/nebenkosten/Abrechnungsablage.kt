package com.example.app.nebenkosten

import android.content.Context
import com.example.data.OfflineBackupCoordinator
import com.example.data.PersistentPreferenceInventory
import java.time.Instant
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Fertige Abrechnung, wie sie gespeichert wurde. Spätere Änderungen an Belegen ändern sie nicht mehr. */
data class GespeicherteAbrechnung(
    val id: String, val propertyId: String, val unitId: String, val mietverhaeltnisId: Long, val jahr: Int,
    val einheit: String, val mieter: String, val anteilCent: Long, val vorauszahlungenCent: Long,
    val positionen: List<Kostenposition>, val anschreiben: String, val erstelltAm: String
) {
    val saldoCent: Long get() = anteilCent - vorauszahlungenCent
}

/** Speichert fertige Abrechnungen und Verbrauchswerte auf dem Gerät; beides ist Teil der Sicherung. */
internal object Abrechnungsablage {
    private const val PREFS = "utility_statement_prefs"
    private const val ABRECHNUNG = "statement_"
    private const val VERBRAUCH = "consumption_"

    /** Unlesbare Einträge bleiben unverändert gespeichert und werden nur gezählt. */
    data class Bestand(val abrechnungen: List<GespeicherteAbrechnung>, val unlesbar: Int)

    private fun prefs(context: Context) = PersistentPreferenceInventory.open(context, PREFS)
    private fun <T> schreiben(block: () -> T): T = OfflineBackupCoordinator.shared.writing { synchronized(this) { block() } }

    fun laden(context: Context, propertyId: String): Bestand {
        var unlesbar = 0
        val gelesen = prefs(context).all.filterKeys { it.startsWith(ABRECHNUNG) }.mapNotNull { (key, wert) ->
            runCatching { lesen(JSONObject(wert as String)).also { require(key == ABRECHNUNG + it.id) } }.onFailure { unlesbar++ }.getOrNull()
        }
        return Bestand(gelesen.filter { it.propertyId == propertyId }
            .sortedWith(compareByDescending<GespeicherteAbrechnung> { it.jahr }.thenBy { it.einheit }.thenByDescending { it.erstelltAm }), unlesbar)
    }

    /** Dieselbe Abrechnung wird nicht doppelt abgelegt; eine geänderte Fassung kommt als neuer Eintrag dazu. */
    fun speichern(context: Context, propertyId: String, mietverhaeltnisId: Long, abrechnung: Abrechnung, jetzt: Instant = Instant.now()): GespeicherteAbrechnung? = schreiben {
        val daten = abrechnung.daten
        val neu = GespeicherteAbrechnung(UUID.randomUUID().toString(), propertyId, daten.unitId, mietverhaeltnisId, daten.jahr, daten.einheit, daten.mieter,
            abrechnung.anteilCent, abrechnung.vorauszahlungenCent, abrechnung.positionen, Nebenkostenabrechnung.anschreiben(abrechnung), jetzt.toString())
        laden(context, propertyId).abrechnungen.firstOrNull { it.copy(id = neu.id, erstelltAm = neu.erstelltAm) == neu }
            ?: neu.takeIf { prefs(context).edit().putString(ABRECHNUNG + neu.id, schreiben(neu).toString()).commit() }
    }

    fun loeschen(context: Context, id: String): Boolean = schreiben { prefs(context).edit().remove(ABRECHNUNG + id).commit() }

    private fun schreiben(a: GespeicherteAbrechnung) = JSONObject().put("id", a.id).put("propertyId", a.propertyId).put("unitId", a.unitId)
        .put("leaseId", a.mietverhaeltnisId.toString()).put("year", a.jahr).put("unit", a.einheit).put("tenant", a.mieter)
        .put("shareCent", a.anteilCent).put("prepaidCent", a.vorauszahlungenCent).put("letter", a.anschreiben).put("createdAt", a.erstelltAm)
        .put("costs", JSONArray(a.positionen.map { p -> JSONObject().put("name", p.name).put("direct", p.direkt).put("totalCent", p.gesamtCent)
            .put("shareCent", p.anteilCent).put("receiptIds", JSONArray(p.belegIds)).put("key", p.schluessel) }))

    private fun lesen(o: JSONObject): GespeicherteAbrechnung {
        val costs = o.getJSONArray("costs")
        return GespeicherteAbrechnung(o.getString("id"), o.getString("propertyId"), o.getString("unitId"), o.getString("leaseId").toLong(), o.getInt("year"),
            o.getString("unit"), o.getString("tenant"), o.getLong("shareCent"), o.getLong("prepaidCent"), (0 until costs.length()).map { costs.getJSONObject(it) }.map { p ->
                val ids = p.getJSONArray("receiptIds")
                Kostenposition(p.getString("name"), p.getBoolean("direct"), p.getLong("totalCent"), p.getLong("shareCent"), (0 until ids.length()).map(ids::getInt), p.getString("key"))
            }, o.getString("letter"), o.getString("createdAt"))
    }

    // Gesamtverbrauch, Anteil und Einheit gelten für das Haus; der eigene Verbrauch gehört zum Mietverhältnis.
    private fun hausKey(propertyId: String, jahr: Int, art: String) = "$VERBRAUCH${propertyId}_${jahr}_$art"

    private fun gespeichert(context: Context, key: String): JSONObject? = prefs(context).getString(key, null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    fun verbrauch(context: Context, propertyId: String, jahr: Int, unitId: String, mietverhaeltnisId: Long): Map<String, Verbrauchsangabe> =
        Nebenkostenabrechnung.verbrauchsarten.mapNotNull { art ->
            val o = gespeichert(context, hausKey(propertyId, jahr, art)) ?: return@mapNotNull null
            runCatching { art to Verbrauchsangabe(o.getDouble("total"), o.getJSONObject("leases").optDouble("$unitId|$mietverhaeltnisId", Double.NaN).takeIf { it.isFinite() },
                o.getInt("percent"), o.getString("unit")) }.getOrNull()
        }.toMap()

    /** [angabe] null entfernt nur den Verbrauch dieses Mietverhältnisses; Werte anderer Mieter bleiben. Liefert eine Meldung, wenn nichts gespeichert wurde. */
    fun verbrauchSpeichern(context: Context, propertyId: String, jahr: Int, art: String, unitId: String, mietverhaeltnisId: Long, angabe: Verbrauchsangabe?): String? = schreiben {
        angabe?.let { Nebenkostenabrechnung.verbrauchFehler(art, it) }?.let { return@schreiben it }
        val key = hausKey(propertyId, jahr, art)
        val alt = gespeichert(context, key)
        if (alt == null && prefs(context).contains(key)) return@schreiben "Der gespeicherte Verbrauch ist nicht lesbar. Es wurde nichts geändert."
        val mieter = alt?.optJSONObject("leases") ?: JSONObject()
        val eigener = "$unitId|$mietverhaeltnisId"
        if (angabe == null) mieter.remove(eigener) else {
            val andere = mieter.keys().asSequence().filter { it != eigener }.sumOf { mieter.optDouble(it, 0.0) }
            if (andere + angabe.mieter!! > angabe.gesamt * 1.000001) return@schreiben "Zusammen mit den anderen Mietern ist das mehr als der Gesamtverbrauch."
            mieter.put(eigener, angabe.mieter)
        }
        val neu = JSONObject().put("total", angabe?.gesamt ?: alt?.optDouble("total") ?: 0.0).put("percent", angabe?.prozent ?: alt?.optInt("percent") ?: 0)
            .put("unit", angabe?.einheit?.trim() ?: alt?.optString("unit").orEmpty()).put("leases", mieter)
        val editor = prefs(context).edit()
        if (mieter.length() == 0) editor.remove(key) else editor.putString(key, neu.toString())
        if (editor.commit()) null else "Der Verbrauch konnte nicht gespeichert werden."
    }
}
