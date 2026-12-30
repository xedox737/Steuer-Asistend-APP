package com.example.data

import com.example.app.gehirn.GehirnEintrag
import org.json.JSONObject

/** One rule is an object; vendor and unit labels can contain arbitrary separators. */
internal object LearnedVendorRuleCodec {
    fun encode(rule: GehirnEintrag): String = toJson(rule).toString()

    fun toJson(rule: GehirnEintrag): JSONObject = JSONObject().apply {
        put("aussteller", rule.aussteller); put("hauptkategorie", rule.hauptkategorie)
        put("unterkategorie", rule.unterkategorie); put("kontoNr", rule.kontoNr)
        put("wohneinheit", rule.wohneinheit); put("count", rule.count)
        // Nur gesetzte Angaben, damit bestehende Einträge und Sicherungen unverändert bleiben.
        if (rule.eigene) put("eigene", true)
        if (rule.abgelehnt) put("abgelehnt", true)
        if (rule.zuletzt.isNotEmpty()) put("zuletzt", rule.zuletzt)
        if (rule.propertyId.isNotEmpty()) put("propertyId", rule.propertyId)
    }

    fun fromJson(obj: JSONObject) = GehirnEintrag(obj.getString("aussteller"), obj.getString("hauptkategorie"),
        obj.getString("unterkategorie"), obj.getString("kontoNr"), obj.optString("wohneinheit", ""), obj.optInt("count", 1),
        obj.optBoolean("eigene"), obj.optBoolean("abgelehnt"), obj.optString("zuletzt", ""), obj.optString("propertyId", ""))

    fun decode(raw: String): GehirnEintrag = if (raw.trimStart().startsWith("{")) {
        val obj = JSONObject(raw)
        require(obj.has("wohneinheit") && obj.has("count")) { "Gespeicherte Händlerregel ist unvollständig. Bitte prüfen; Rohdaten bleiben erhalten." }
        fromJson(obj)
    } else {
        val parts = raw.split("|||")
        require(parts.size == 5 || parts.size == 6) { "Gespeicherte Händlerregel ist mehrdeutig. Bitte prüfen; Rohdaten bleiben erhalten." }
        GehirnEintrag(parts[0], parts[1], parts[2], parts[3], parts[4],
            if (parts.size == 6) requireNotNull(parts[5].toIntOrNull()) else 1)
    }
}
