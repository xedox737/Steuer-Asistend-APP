package com.example.assistent

import android.content.SharedPreferences
import com.example.ui.AssistentAnschluss
import com.example.data.LearnedVendorRuleCodec
import com.example.assistent.regeln.*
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

    private fun json(e: Protokolleintrag) = JSONObject().put("zeit", e.zeit).put("name", e.name)
        .put("aenderungen", JSONArray(e.aenderungen.map { JSONObject().put("angabe", it.angabe.name).put("alt", it.alt).put("neu", it.neu) })).put("zurueckgenommen", e.zurueckgenommen).apply {
            if (e.selbst) put("selbst", true)
            when (val eingriff = e.eingriff) {
                is Belegeingriff -> {
                    put("belegId", eingriff.belegId).put("internalId", eingriff.internalId).put("alt", json(eingriff.alt)).put("neu", json(eingriff.neu))
                    eingriff.gelernt?.let { put("gelernt", JSONObject().put("nachher", LearnedVendorRuleCodec.toJson(it.nachher)).apply { it.vorher?.let { vorher -> put("vorher", LearnedVendorRuleCodec.toJson(vorher)) } }) }
                }
                is Aufgabeneingriff -> eingriff.aufgabe.let { put("dokumentId", eingriff.dokumentId).put("aufgabe", JSONObject().put("id", it.id).put("propertyId", it.propertyId).put("unitId", it.unitId).put("titel", it.titel)
                    .put("notiz", it.notiz).put("faellig", it.faellig).put("kategorie", it.kategorie)) }
                is Buchungseingriff -> {
                    put("transactionId", eingriff.transactionId)
                    put("buchungen", JSONArray(eingriff.wechsel.map { JSONObject().put("transactionId", it.transactionId).put("alt", json(it.alt)).put("neu", json(it.neu)) }))
                    eingriff.verbindung?.let { put("verbindung", JSONObject().put("linkId", it.linkId).put("belegId", it.belegId).put("art", it.zahlungsart.art).put("quelle", it.zahlungsart.quelle).put("sicherheit", it.zahlungsart.sicherheit)) }
                }
            }
        }
    private fun json(s: Buchungsstand) = JSONObject().put("propertyId", s.propertyId).put("unitId", s.unitId).put("kategorie", s.kategorie).put("unterkategorie", s.unterkategorie).put("einordnung", s.einordnung)
        .put("gegenkonto", s.gegenkonto).put("gegenbuchung", s.gegenbuchung).put("status", s.status).put("grund", s.grund).put("pruefstand", s.pruefstand)
    private fun buchungsstand(o: JSONObject) = Buchungsstand(o.getString("propertyId"), o.getString("unitId"), o.getString("kategorie"), o.getString("unterkategorie"), o.getString("einordnung"),
        o.getString("gegenkonto"), o.getString("gegenbuchung"), o.getString("status"), o.getString("grund"), o.getString("pruefstand"))
    private fun <T> JSONArray.liste(lesen: (JSONObject) -> T) = (0 until length()).map { lesen(getJSONObject(it)) }
    private fun json(s: Belegstand) = JSONObject().put("propertyId", s.propertyId).put("unitId", s.unitId).put("einheit", s.einheit).put("hauptkategorie", s.hauptkategorie).put("unterkategorie", s.unterkategorie)
        .put("kontoNr", s.kontoNr).put("pruefstatus", s.pruefstatus).put("exportStatus", s.exportStatus)

    private fun stand(o: JSONObject) = Belegstand(o.getString("propertyId"), o.getString("unitId"), o.getString("einheit"), o.getString("hauptkategorie"), o.getString("unterkategorie"),
        o.getString("kontoNr"), o.getString("pruefstatus"), o.getString("exportStatus"))
    private fun lesen(id: String, text: String): Protokolleintrag? = runCatching {
        val o = JSONObject(text)
        val eingriff = if (o.has("aufgabe")) o.getJSONObject("aufgabe").let { Aufgabeneingriff(Fristaufgabe(it.getString("id"), it.getString("propertyId"), it.getString("unitId"), it.getString("titel"), it.getString("notiz"), it.getString("faellig"), it.getString("kategorie")), o.getString("dokumentId")) }
        else if (o.has("transactionId")) Buchungseingriff(o.getString("transactionId"),
            o.getJSONArray("buchungen").liste { Buchungswechsel(it.getString("transactionId"), buchungsstand(it.getJSONObject("alt")), buchungsstand(it.getJSONObject("neu"))) },
            o.optJSONObject("verbindung")?.let { Belegverbindung(it.getString("linkId"), it.getInt("belegId"), Zahlungsartstand(it.getString("art"), it.getString("quelle"), it.getDouble("sicherheit"))) })
        else Belegeingriff(o.getInt("belegId"), o.getString("internalId"), stand(o.getJSONObject("alt")), stand(o.getJSONObject("neu")),
            o.optJSONObject("gelernt")?.let { Gelernt(it.optJSONObject("vorher")?.let(LearnedVendorRuleCodec::fromJson), LearnedVendorRuleCodec.fromJson(it.getJSONObject("nachher"))) })
        Protokolleintrag(id, o.getString("zeit"), o.getString("name"), eingriff,
            o.getJSONArray("aenderungen").liste { Aenderung(Angabe.valueOf(it.getString("angabe")), it.getString("alt"), it.getString("neu")) }, o.optString("zurueckgenommen"), o.optBoolean("selbst"))
    }.getOrNull()

    internal companion object { const val PREFIX = AssistentAnschluss.PROTOKOLL; const val HOECHSTENS = 200 }
}
