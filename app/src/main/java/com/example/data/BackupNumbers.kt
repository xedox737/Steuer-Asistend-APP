package com.example.data

import org.json.JSONObject
import java.math.BigDecimal

/** Only this deliberately written user message may cross the restore UI boundary. */
internal class BackupPreflightException(message: String, cause: Throwable) : IllegalArgumentException(message, cause)

/** Missing legacy fields may have defaults; damaged present values never do. */
internal fun JSONObject.backupDouble(key: String, default: Double = 0.0): Double {
    if (!has(key)) return default
    return runCatching { getDouble(key).also { require(it.isFinite()) } }
        .getOrElse { throw IllegalArgumentException("Gesicherter Zahlenwert '$key' ist ungültig. Bitte die Sicherung prüfen.", it) }
}

internal fun JSONObject.backupLong(key: String, default: Long = 0L): Long {
    if (!has(key)) return default
    return runCatching { BigDecimal(get(key).toString()).longValueExact() }
        .getOrElse { throw IllegalArgumentException("Gesicherter Ganzzahlwert '$key' ist ungültig. Bitte die Sicherung prüfen.", it) }
}

internal fun JSONObject.backupInt(key: String, default: Int = 0): Int =
    backupLong(key, default.toLong()).also { require(it in Int.MIN_VALUE..Int.MAX_VALUE) {
        "Gesicherter Ganzzahlwert '$key' ist zu groß. Bitte die Sicherung prüfen."
    } }.toInt()

/** Existing receipt-position Math.round rule, now checked before narrowing to Long. */
internal object ReceiptMoney {
    fun toCent(euros: Double): Long {
        val scaled = euros * 100.0
        require(euros.isFinite() && scaled.isFinite() &&
            scaled >= Long.MIN_VALUE.toDouble() && scaled < Long.MAX_VALUE.toDouble()) {
            "Der gesicherte Belegbetrag ist zu groß oder ungültig. Bitte prüfen."
        }
        return Math.round(scaled)
    }
}

internal fun validateBackupProperty(property: PropertyMetadata) {
    if (property.wohneinheiten.trimStart().startsWith("{")) UnitIdentity.decode(property.wohneinheiten)
    val input = com.example.ui.PropertyWizardInput.validate(
        com.example.ui.NumberFieldInput.prefill(property.gesamtKaufpreis),
        com.example.ui.NumberFieldInput.prefill(property.wohnflaeche),
        com.example.ui.NumberFieldInput.prefill(property.grundstuecksgroesse),
        property.notariellesKaufdatum, property.baujahr.toString(),
        com.example.ui.NumberFieldInput.prefill(property.gebaeudewert),
        com.example.ui.NumberFieldInput.prefill(property.grundUndBodenWert), "")
    require(input.errors.isEmpty() && property.stellplaetze >= 0 && property.grundsteuerProJahr.isFinite() && property.grundsteuerProJahr >= 0.0) {
        "Gesicherte Immobilienwerte sind ungültig. Bitte prüfen."
    }
}

/** Angaben zu Gebäude, Technik, Grundbuch und Kontakten; in beiden Drive-Sicherungen gleich geschrieben. */
internal fun JSONObject.putPropertyDetails(property: PropertyMetadata) {
    put("geschosse", property.geschosse); put("stellplaetze", property.stellplaetze)
    put("heizung", property.heizung); put("energieausweisBis", property.energieausweisBis)
    put("heizungswartungAm", property.heizungswartungAm); put("amtsgericht", property.amtsgericht)
    put("grundbuchblatt", property.grundbuchblatt); put("flurstueck", property.flurstueck)
    put("aktenzeichenFinanzamt", property.aktenzeichenFinanzamt); put("grundsteuerProJahr", property.grundsteuerProJahr)
    put("gebaeudeversicherung", property.gebaeudeversicherung); put("versicherungsnummer", property.versicherungsnummer)
    put("verwaltung", property.verwaltung); put("hausmeister", property.hausmeister); put("notfallHeizung", property.notfallHeizung)
}

internal fun PropertyMetadata.withPropertyDetails(source: PropertyMetadata): PropertyMetadata =
    withPropertyDetails(JSONObject().apply { putPropertyDetails(source) })

internal fun PropertyMetadata.hasPropertyDetails(): Boolean = this != withPropertyDetails(PropertyMetadata())

/** Ältere Sicherungen kennen diese Angaben nicht; sie bleiben dann leer. */
internal fun PropertyMetadata.withPropertyDetails(json: JSONObject): PropertyMetadata = copy(
    geschosse = json.optString("geschosse", ""), stellplaetze = json.backupInt("stellplaetze", 0),
    heizung = json.optString("heizung", ""), energieausweisBis = json.optString("energieausweisBis", ""),
    heizungswartungAm = json.optString("heizungswartungAm", ""), amtsgericht = json.optString("amtsgericht", ""),
    grundbuchblatt = json.optString("grundbuchblatt", ""), flurstueck = json.optString("flurstueck", ""),
    aktenzeichenFinanzamt = json.optString("aktenzeichenFinanzamt", ""),
    grundsteuerProJahr = json.backupDouble("grundsteuerProJahr", 0.0),
    gebaeudeversicherung = json.optString("gebaeudeversicherung", ""),
    versicherungsnummer = json.optString("versicherungsnummer", ""), verwaltung = json.optString("verwaltung", ""),
    hausmeister = json.optString("hausmeister", ""), notfallHeizung = json.optString("notfallHeizung", "")
)
