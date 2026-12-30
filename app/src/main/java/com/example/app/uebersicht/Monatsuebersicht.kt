package com.example.app.uebersicht

import java.time.LocalDate
import java.time.YearMonth

/** Eine bereits geprüfte Zahlung. Kreditraten stehen getrennt von den übrigen Ausgaben. */
data class Zahlung(val datum: LocalDate, val betrag: Double, val art: Zahlungsart, val kategorie: String,
    /** Woher die Zahlung stammt, damit eine Summe auf ihre Belege und Buchungen zurückführt. */
    val name: String = "", val text: String = "", val propertyId: String = "", val unitId: String = "", val belegId: Int? = null, val buchungId: String? = null)

enum class Zahlungsart { EINNAHME, AUSGABE, KREDITRATE }

data class Monatswerte(val monat: YearMonth, val einnahmen: Double, val ausgaben: Double, val kreditraten: Double) {
    val abfluss: Double get() = ausgaben + kreditraten
    val cashflow: Double get() = einnahmen - abfluss
}

data class Kategoriesumme(val kategorie: String, val betrag: Double)

/** Monatsauswertung über alle Immobilien (Gefahrenstufe LESEN). Ändert und speichert nichts. */
class Monatsuebersicht(private val zahlungen: List<Zahlung>) {
    private val nachMonat = zahlungen.groupBy { YearMonth.from(it.datum) }

    fun monat(monat: YearMonth): Monatswerte {
        val summen = nachMonat[monat].orEmpty().groupBy { it.art }.mapValues { (_, posten) -> posten.sumOf { it.betrag } }
        return Monatswerte(monat, summen[Zahlungsart.EINNAHME] ?: 0.0, summen[Zahlungsart.AUSGABE] ?: 0.0,
            summen[Zahlungsart.KREDITRATE] ?: 0.0)
    }

    /** Lückenlose Monate bis einschließlich [bis], ältester zuerst. */
    fun verlauf(bis: YearMonth, anzahl: Int = 12): List<Monatswerte> =
        (anzahl - 1 downTo 0).map { monat(bis.minusMonths(it.toLong())) }

    /** Veränderung zum Vormonat; `null`, wenn davor noch keine Zahlung erfasst ist. */
    fun veraenderung(monat: YearMonth): Double? =
        if (nachMonat.keys.none { it.isBefore(monat) }) null
        else monat(monat).cashflow - monat(monat.minusMonths(1)).cashflow

    /** Summe von Januar bis einschließlich [bis]. */
    fun jahresCashflow(bis: YearMonth): Double = (1..bis.monthValue).sumOf { monat(bis.withMonth(it)).cashflow }

    /** Abflüsse des Monats, größter zuerst. Kleinere Posten über [hoechstens] hinaus stehen zusammen in der letzten Zeile. */
    fun ausgabenNachKategorie(monat: YearMonth, hoechstens: Int = 6): List<Kategoriesumme> {
        val summen = nachMonat[monat].orEmpty().filter { it.art != Zahlungsart.EINNAHME }
            .groupBy { if (it.art == Zahlungsart.KREDITRATE) KREDITRATEN else it.kategorie }
            .map { (kategorie, posten) -> Kategoriesumme(kategorie, posten.sumOf { it.betrag }) }
            .filter { kotlin.math.abs(it.betrag) >= 0.005 }
            .sortedWith(compareByDescending<Kategoriesumme> { it.betrag }.thenBy { it.kategorie })
        if (summen.size <= hoechstens) return summen
        val rest = summen.drop(hoechstens - 1)
        return summen.take(hoechstens - 1) + Kategoriesumme("Weitere ${rest.size} Kategorien", rest.sumOf { it.betrag })
    }

    companion object { const val KREDITRATEN = "Kreditraten" }
}
