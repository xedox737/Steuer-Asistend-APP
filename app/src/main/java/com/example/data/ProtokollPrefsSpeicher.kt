package com.example.data

import android.content.SharedPreferences
import com.example.app.assistent.*
import org.json.JSONArray
import org.json.JSONObject

/** Das Protokoll liegt beim Gedächtnis und ist damit ohne neue Tabelle in allen Sicherungen enthalten. */
internal class ProtokollPrefsSpeicher(private val prefs: SharedPreferences) : ProtokollSpeicher {
    /** Neueste zuerst. Unlesbare Einträge bleiben gespeichert und fehlen nur in der Liste. */
    fun alle(): List<Protokolleintrag> = prefs.all.mapNotNull { (key, value) ->
        if (key.startsWith(PREFIX) && value is String) lesen(key.removePrefix(PREFIX), value) else null
    }.sortedWith(compareByDescending<Protokolleintrag> { it.zeit }.thenBy { it.id })

    override fun eintrag(id: String) = prefs.getString(PREFIX + id, null)?.let { lesen(id, it) }

    override fun sichern(eintrag: Protokolleintrag) {
        val alte = alle().filter { it.id != eintrag.id }.drop(HOECHSTENS - 1)
        check(prefs.edit().putString(PREFIX + eintrag.id, json(eintrag).toString()).apply { alte.forEach { remove(PREFIX + it.id) } }.commit()) { "Das Protokoll konnte nicht gespeichert werden." }
    }

    override fun entfernen(id: String) { prefs.edit().remove(PREFIX + id).commit() }

    private fun json(e: Protokolleintrag) = JSONObject().put("zeit", e.zeit).put("name", e.name).put("belegId", e.belegId).put("internalId", e.internalId).put("alt", json(e.alt)).put("neu", json(e.neu))
        .put("aenderungen", JSONArray(e.aenderungen.map { JSONObject().put("angabe", it.angabe.name).put("alt", it.alt).put("neu", it.neu) })).put("zurueckgenommen", e.zurueckgenommen).apply {
            e.gelernt?.let { put("gelernt", JSONObject().put("nachher", LearnedVendorRuleCodec.toJson(it.nachher)).apply { it.vorher?.let { vorher -> put("vorher", LearnedVendorRuleCodec.toJson(vorher)) } }) }
        }
    private fun json(s: Belegstand) = JSONObject().put("propertyId", s.propertyId).put("unitId", s.unitId).put("einheit", s.einheit).put("hauptkategorie", s.hauptkategorie).put("unterkategorie", s.unterkategorie)
        .put("kontoNr", s.kontoNr).put("pruefstatus", s.pruefstatus).put("exportStatus", s.exportStatus)

    private fun stand(o: JSONObject) = Belegstand(o.getString("propertyId"), o.getString("unitId"), o.getString("einheit"), o.getString("hauptkategorie"), o.getString("unterkategorie"),
        o.getString("kontoNr"), o.getString("pruefstatus"), o.getString("exportStatus"))
    private fun lesen(id: String, text: String): Protokolleintrag? = runCatching {
        val o = JSONObject(text); val liste = o.getJSONArray("aenderungen")
        Protokolleintrag(id, o.getString("zeit"), o.getString("name"), o.getInt("belegId"), o.getString("internalId"), stand(o.getJSONObject("alt")), stand(o.getJSONObject("neu")),
            (0 until liste.length()).map { liste.getJSONObject(it) }.map { Aenderung(Angabe.valueOf(it.getString("angabe")), it.getString("alt"), it.getString("neu")) },
            o.optJSONObject("gelernt")?.let { Gelernt(it.optJSONObject("vorher")?.let(LearnedVendorRuleCodec::fromJson), LearnedVendorRuleCodec.fromJson(it.getJSONObject("nachher"))) }, o.optString("zurueckgenommen"))
    }.getOrNull()

    internal companion object { const val PREFIX = "protokoll_"; const val HOECHSTENS = 200 }
}
