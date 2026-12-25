package com.example.app.objekt

import com.example.data.PropertyMetadata
import com.example.ui.CalendarInput
import com.example.ui.GermanNumberInput

internal enum class Angabengruppe(val titel: String) {
    GEBAEUDE("Gebäude und Technik"), GRUNDBUCH("Grundbuch und Finanzamt"), KONTAKTE("Versicherung und Kontakte")
}

internal enum class Angabenart { TEXT, DATUM, ANZAHL, BETRAG }

/** Einzelne Angabe zu einer Immobilie; Eingaben sind Text, Datumswerte im ISO-Format. */
internal enum class Objektangabe(
    val gruppe: Angabengruppe,
    val titel: String,
    val art: Angabenart,
    val lesen: (PropertyMetadata) -> String,
    internal val schreiben: PropertyMetadata.(String) -> PropertyMetadata
) {
    GESCHOSSE(Angabengruppe.GEBAEUDE, "Geschosse", Angabenart.TEXT, { it.geschosse }, { copy(geschosse = it) }),
    STELLPLAETZE(Angabengruppe.GEBAEUDE, "Stellplätze", Angabenart.ANZAHL,
        { objekt -> objekt.stellplaetze.takeIf { it > 0 }?.toString().orEmpty() }, { copy(stellplaetze = it.toIntOrNull() ?: 0) }),
    HEIZUNG(Angabengruppe.GEBAEUDE, "Heizung", Angabenart.TEXT, { it.heizung }, { copy(heizung = it) }),
    ENERGIEAUSWEIS(Angabengruppe.GEBAEUDE, "Energieausweis gültig bis", Angabenart.DATUM, { it.energieausweisBis }, { copy(energieausweisBis = it) }),
    HEIZUNGSWARTUNG(Angabengruppe.GEBAEUDE, "Heizungswartung fällig", Angabenart.DATUM, { it.heizungswartungAm }, { copy(heizungswartungAm = it) }),
    AMTSGERICHT(Angabengruppe.GRUNDBUCH, "Amtsgericht", Angabenart.TEXT, { it.amtsgericht }, { copy(amtsgericht = it) }),
    GRUNDBUCHBLATT(Angabengruppe.GRUNDBUCH, "Grundbuchblatt", Angabenart.TEXT, { it.grundbuchblatt }, { copy(grundbuchblatt = it) }),
    FLURSTUECK(Angabengruppe.GRUNDBUCH, "Flurstück", Angabenart.TEXT, { it.flurstueck }, { copy(flurstueck = it) }),
    AKTENZEICHEN(Angabengruppe.GRUNDBUCH, "Aktenzeichen Finanzamt", Angabenart.TEXT, { it.aktenzeichenFinanzamt }, { copy(aktenzeichenFinanzamt = it) }),
    GRUNDSTEUER(Angabengruppe.GRUNDBUCH, "Grundsteuer pro Jahr", Angabenart.BETRAG,
        { objekt -> objekt.grundsteuerProJahr.takeIf { it > 0.0 }?.let { GermanNumberInput.formatForInput(it) }.orEmpty() },
        { copy(grundsteuerProJahr = GermanNumberInput.parse(it) ?: 0.0) }),
    VERSICHERUNG(Angabengruppe.KONTAKTE, "Gebäudeversicherung", Angabenart.TEXT, { it.gebaeudeversicherung }, { copy(gebaeudeversicherung = it) }),
    VERTRAGSNUMMER(Angabengruppe.KONTAKTE, "Vertragsnummer", Angabenart.TEXT, { it.versicherungsnummer }, { copy(versicherungsnummer = it) }),
    VERWALTUNG(Angabengruppe.KONTAKTE, "Verwaltung", Angabenart.TEXT, { it.verwaltung }, { copy(verwaltung = it) }),
    HAUSMEISTER(Angabengruppe.KONTAKTE, "Hausmeister", Angabenart.TEXT, { it.hausmeister }, { copy(hausmeister = it) }),
    NOTFALL_HEIZUNG(Angabengruppe.KONTAKTE, "Notfall Heizung", Angabenart.TEXT, { it.notfallHeizung }, { copy(notfallHeizung = it) })
}

/** Prüfen und Eintragen der ergänzenden Angaben; geändert wird nur, was in [eingaben] anders ist als gespeichert. */
internal object Objektangaben {
    private const val MAX_BETRAG = 1_000_000_000.0

    fun fehler(angabe: Objektangabe, eingabe: String): String? {
        val text = eingabe.trim()
        if (text.isEmpty()) return null
        return when (angabe.art) {
            Angabenart.TEXT -> null
            Angabenart.DATUM -> if (CalendarInput.isValidIsoDate(text)) null else "Bitte ein gültiges Datum eingeben."
            Angabenart.ANZAHL -> if (text.toIntOrNull()?.let { it in 0..9_999 } == true) null else "Bitte eine ganze Zahl eingeben."
            Angabenart.BETRAG -> if (GermanNumberInput.parse(text)?.let { it in 0.0..MAX_BETRAG } == true) null else "Bitte einen gültigen Betrag eingeben."
        }
    }

    fun fehler(eingaben: Map<Objektangabe, String>): Map<Objektangabe, String> =
        eingaben.mapNotNull { (angabe, text) -> fehler(angabe, text)?.let { angabe to it } }.toMap()

    /** Null, solange eine Eingabe ungültig ist. Alle übrigen Werte der Immobilie bleiben unverändert. */
    fun eintragen(objekt: PropertyMetadata, eingaben: Map<Objektangabe, String>): PropertyMetadata? {
        if (fehler(eingaben).isNotEmpty()) return null
        return eingaben.entries.fold(objekt) { stand, (angabe, text) ->
            if (text.trim() == angabe.lesen(objekt).trim()) stand else angabe.schreiben(stand, text.trim())
        }
    }
}
