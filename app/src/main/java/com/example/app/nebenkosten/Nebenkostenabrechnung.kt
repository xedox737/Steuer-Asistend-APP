package com.example.app.nebenkosten

import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToLong

enum class Umlage { JA, PRUEFEN, NEIN }

/** Bestätigter Betriebskostenbeleg des Objekts; ohne [unitId] gilt er für das ganze Haus. */
data class Kostenbeleg(val belegId: Int, val unterkategorie: String, val betrag: Double, val unitId: String? = null)

data class Abrechnungsdaten(
    val jahr: Int,
    val objekt: String,
    val adresse: String,
    val einheit: String,
    val unitId: String,
    val mieter: String,
    /** Leer heißt: schon vor bzw. noch nach dem Abrechnungsjahr vermietet. */
    val mietbeginn: LocalDate?,
    val mietende: LocalDate?,
    val flaeche: Double,
    val gesamtflaeche: Double,
    val vorauszahlungen: Double,
    val vorauszahlungenTatsaechlich: Boolean,
    val belege: List<Kostenbeleg>,
    /** Kostenarten mit [Umlage.PRUEFEN], die der Nutzer nach Prüfung einbezieht. */
    val einbezogen: Set<String> = emptySet()
)

data class Kostenposition(val name: String, val direkt: Boolean, val gesamtCent: Long, val anteilCent: Long, val belegIds: List<Int>) {
    val schluessel: String get() = if (direkt) "nur diese Wohnung" else "nach Fläche"
}

data class OffeneKostenart(val name: String, val gesamtCent: Long, val umlage: Umlage, val grund: String, val einbezogen: Boolean)

data class Abrechnung(
    val daten: Abrechnungsdaten,
    val von: LocalDate,
    val bis: LocalDate,
    val tage: Int,
    val jahrestage: Int,
    val positionen: List<Kostenposition>,
    /** Nicht oder nur nach Prüfung umlegbare Kostenarten dieses Jahres, mit Begründung. */
    val offen: List<OffeneKostenart>,
    val vorauszahlungenCent: Long
) {
    val anteilCent: Long get() = positionen.sumOf { it.anteilCent }
    /** Über 0: Nachzahlung des Mieters, unter 0: Guthaben. */
    val saldoCent: Long get() = anteilCent - vorauszahlungenCent
    val ganzesJahr: Boolean get() = tage == jahrestage
}

/**
 * Betriebskostenabrechnung für ein Mietverhältnis und ein Kalenderjahr, vollständig auf dem Gerät gerechnet.
 * Kosten des Hauses nach Wohnfläche, Kosten einer Wohnung direkt, beides zeitanteilig nach Miettagen.
 */
object Nebenkostenabrechnung {
    private const val HEIZUNG = "Für das ganze Haus gebucht. Heizung und Warmwasser müssen meist nach Verbrauch abgerechnet werden (Heizkostenverordnung)."
    private val nichtUmlagefaehig = mapOf(
        "Hausverwaltungskosten" to "Verwaltungskosten trägt der Vermieter.",
        "Einmalige Ungezieferbekämpfung" to "Einmalige Kosten sind keine laufenden Betriebskosten.",
        "Nutzerwechselgebühren" to "Kosten des Mieterwechsels trägt in der Regel der Vermieter.",
        "Fassadenreinigung" to "Zählt in der Regel zur Instandhaltung."
    )
    private val zuPruefen = mapOf(
        "Hausgeld und WEG Nebenkosten" to "Enthält auch Verwaltung und Rücklage. Nur der umlagefähige Teil laut WEG-Abrechnung zählt.",
        "Betriebskosten" to "Kostenart nicht genau zugeordnet.",
        "Sonstige Betriebskosten" to "Nur umlegbar, wenn die Kostenart im Mietvertrag genannt ist.",
        "Sonstige Versicherungen" to "Nur Sach- und Haftpflichtversicherungen des Hauses sind umlegbar.",
        "Regelmäßige Dachrinnenreinigung & Fassadenreinigung" to "Nur die regelmäßige Dachrinnenreinigung, wenn sie im Mietvertrag genannt ist.",
        "Wartung Rauchmelder & Feuerlöscher" to "Nur Wartung, wenn sie im Mietvertrag genannt ist; keine Miete oder Anschaffung.",
        "Wachdienst / Pförtner" to "Nur umlegbar, wenn es im Mietvertrag vereinbart ist.",
        "Antenne/Kabelanschluss" to "Kabel-TV-Gebühren sind seit Juli 2024 nicht mehr umlegbar."
    )
    private val nachVerbrauch = setOf("Heizkosten", "Heiz- und Warmwasserkosten", "Warmwasserkosten", "Kosten für Brennstoffe",
        "Wartung der Heizungsanlage / Thermen", "Reinigung Öltank")
    private val umlagefaehig = setOf("Abwasser", "Allgemeinstrom", "Aufzug sowie Aufzugswartung", "Entwässerung und Niederschlagswasser",
        "Frischwasser", "Fußwegreinigung", "Gartenpflege", "Gebäudereinigung", "Gebäudeversicherung", "Grundsteuer", "Hauswart/Hausmeister",
        "Legionellenuntersuchung", "Müllbeseitigung", "Regelmäßige Ungezieferbekämpfung", "Reinigungskosten",
        "Sach- und Haftpflichtversicherung", "Schornsteinreinigung", "Straßenreinigung", "Thermenwartung", "Winterdienst") + nachVerbrauch

    fun umlage(unterkategorie: String, direkt: Boolean): Pair<Umlage, String> {
        nichtUmlagefaehig[unterkategorie]?.let { return Umlage.NEIN to it }
        zuPruefen[unterkategorie]?.let { return Umlage.PRUEFEN to it }
        if (!direkt && unterkategorie in nachVerbrauch) return Umlage.PRUEFEN to HEIZUNG
        return if (unterkategorie in umlagefaehig) Umlage.JA to "" else Umlage.PRUEFEN to "Unbekannte Kostenart."
    }

    /** Grund, warum sich noch nichts rechnen lässt, oder null. */
    fun hindernis(daten: Abrechnungsdaten): String? = when {
        !daten.flaeche.isFinite() || daten.flaeche <= 0.0 -> "Für ${daten.einheit} fehlt die Wohnfläche."
        !daten.gesamtflaeche.isFinite() || daten.gesamtflaeche < daten.flaeche -> "Die Gesamtfläche des Hauses ist kleiner als die Wohnung."
        !daten.vorauszahlungen.isFinite() || daten.belege.any { !it.betrag.isFinite() } -> "Ein gespeicherter Betrag ist ungültig."
        zeitraum(daten) == null -> "In diesem Jahr bestand kein Mietverhältnis."
        else -> null
    }

    private fun zeitraum(daten: Abrechnungsdaten): Pair<LocalDate, LocalDate>? {
        val von = maxOf(LocalDate.of(daten.jahr, 1, 1), daten.mietbeginn ?: LocalDate.MIN)
        val bis = minOf(LocalDate.of(daten.jahr, 12, 31), daten.mietende ?: LocalDate.MAX)
        return (von to bis).takeUnless { bis.isBefore(von) }
    }

    fun berechnen(daten: Abrechnungsdaten): Abrechnung {
        require(hindernis(daten) == null) { hindernis(daten).orEmpty() }
        val (von, bis) = zeitraum(daten)!!
        val tage = ChronoUnit.DAYS.between(von, bis).toInt() + 1
        val jahrestage = LocalDate.of(daten.jahr, 1, 1).lengthOfYear()
        val offen = mutableListOf<OffeneKostenart>()
        // Belege anderer Wohnungen gehören nie in diese Abrechnung.
        val positionen = daten.belege.filter { it.unitId == null || it.unitId == daten.unitId }
            .groupBy { it.unterkategorie to (it.unitId != null) }.toSortedMap(compareBy({ it.first }, { it.second }))
            .mapNotNull { (art, belege) ->
                val (name, direkt) = art
                val gesamt = belege.sumOf { cent(it.betrag) }
                val (umlage, grund) = umlage(name, direkt)
                val einbezogen = umlage == Umlage.PRUEFEN && name in daten.einbezogen
                if (umlage != Umlage.JA) offen += OffeneKostenart(name, gesamt, umlage, grund, einbezogen)
                if (umlage == Umlage.JA || einbezogen) {
                    val flaechenanteil = if (direkt) 1.0 else daten.flaeche / daten.gesamtflaeche
                    Kostenposition(name, direkt, gesamt, (gesamt * flaechenanteil * tage / jahrestage).roundToLong(), belege.map { it.belegId })
                } else null
            }
        return Abrechnung(daten, von, bis, tage, jahrestage, positionen, offen, cent(daten.vorauszahlungen))
    }

    /** Spätester Zugang beim Mieter: zwölf Monate nach Ende des Abrechnungsjahres. */
    fun frist(jahr: Int): LocalDate = LocalDate.of(jahr + 1, 12, 31)

    fun ergebnis(abrechnung: Abrechnung): String = when {
        abrechnung.saldoCent > 0 -> "Nachzahlung Mieter: ${euro(abrechnung.saldoCent)}"
        abrechnung.saldoCent < 0 -> "Guthaben Mieter: ${euro(-abrechnung.saldoCent)}"
        else -> "Ausgeglichen: ${euro(0)}"
    }

    /** Anschreiben mit den vier Pflichtangaben: Gesamtkosten, Schlüssel, Anteil und Abzug der Vorauszahlungen. */
    fun anschreiben(abrechnung: Abrechnung): String = buildString {
        val daten = abrechnung.daten
        appendLine("Betriebskostenabrechnung ${daten.jahr}")
        appendLine(listOf(daten.objekt, daten.adresse, daten.einheit).filter { it.isNotBlank() }.distinct().joinToString(", "))
        appendLine("Abrechnungszeitraum: 01.01.${daten.jahr} bis 31.12.${daten.jahr}")
        if (!abrechnung.ganzesJahr) appendLine("Ihre Mietzeit darin: ${datum(abrechnung.von)} bis ${datum(abrechnung.bis)} (${abrechnung.tage} von ${abrechnung.jahrestage} Tagen)")
        appendLine()
        appendLine("Guten Tag${if (daten.mieter.isBlank()) "" else " ${daten.mieter}"},")
        appendLine()
        appendLine("anbei erhalten Sie die Betriebskostenabrechnung für ${daten.jahr}.")
        if (abrechnung.positionen.any { !it.direkt }) appendLine(
            "Verteilerschlüssel „nach Fläche“: ${zahl(daten.flaeche)} m² Ihrer Wohnung von ${zahl(daten.gesamtflaeche)} m² insgesamt" +
                if (abrechnung.ganzesJahr) "." else ", zeitanteilig nach Miettagen.")
        appendLine()
        abrechnung.positionen.forEach {
            appendLine("- ${it.name} (${it.schluessel}): Gesamtkosten ${euro(it.gesamtCent)}, Ihr Anteil ${euro(it.anteilCent)}")
        }
        appendLine()
        appendLine("Summe Ihrer Anteile: ${euro(abrechnung.anteilCent)}")
        appendLine("Abzüglich ${if (daten.vorauszahlungenTatsaechlich) "Ihrer Vorauszahlungen" else "der vereinbarten Vorauszahlungen"}: ${euro(abrechnung.vorauszahlungenCent)}")
        appendLine()
        appendLine(when {
            abrechnung.saldoCent > 0 -> "Es ergibt sich eine Nachzahlung von ${euro(abrechnung.saldoCent)}. Bitte überweisen Sie den Betrag auf das bekannte Mietkonto."
            abrechnung.saldoCent < 0 -> "Es ergibt sich ein Guthaben von ${euro(-abrechnung.saldoCent)}, das wir Ihnen erstatten."
            else -> "Kosten und Vorauszahlungen gleichen sich aus."
        })
        appendLine()
        appendLine("Die Belege können Sie nach Absprache einsehen.")
        appendLine()
        append("Mit freundlichen Grüßen")
    }

    private fun cent(betrag: Double): Long = (betrag * 100.0).roundToLong()
    fun datum(tag: LocalDate): String = tag.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    fun zahl(wert: Double): String = NumberFormat.getNumberInstance(Locale.GERMANY).apply { maximumFractionDigits = 2 }.format(wert)
    fun euro(cent: Long): String = NumberFormat.getNumberInstance(Locale.GERMANY)
        .apply { minimumFractionDigits = 2; maximumFractionDigits = 2 }.format(java.math.BigDecimal.valueOf(cent, 2)) + " €"
}
