package com.example.app.darlehen

import com.example.data.Loan
import java.time.LocalDate

/** Unverbindliche Vorschau der Restschuld mit heutigem Zins und heutiger Rate, ohne Sondertilgung. */
object RestschuldVorschau {
    /** Monatsrate; ohne hinterlegte Rate aus Zins und anfänglicher Tilgung abgeleitet. */
    fun rate(darlehen: Loan): Double = when {
        darlehen.monatlicheRate > 0.0 -> darlehen.monatlicheRate
        darlehen.tilgungProzent > 0.0 -> darlehen.darlehensbetrag * (darlehen.sollzinsProzent + darlehen.tilgungProzent) / 1200.0
        else -> 0.0
    }

    /** Ohne Rate oder wenn sie den Zins nicht deckt, lässt sich keine Tilgung vorhersagen. */
    fun berechenbar(darlehen: Loan): Boolean = darlehen.restschuld.isFinite() && (darlehen.restschuld <= 0.0 ||
        rate(darlehen) > darlehen.restschuld * darlehen.sollzinsProzent / 1200.0)

    fun restschuldNach(darlehen: Loan, monate: Int): Double {
        var rest = darlehen.restschuld.coerceAtLeast(0.0)
        if (!berechenbar(darlehen)) return rest
        val rate = rate(darlehen)
        repeat(monate) { rest = (rest * (1 + darlehen.sollzinsProzent / 1200.0) - rate).coerceAtLeast(0.0) }
        return rest
    }

    /** Getilgter Anteil der Darlehenssumme oder null, wenn die Angaben dafür nicht reichen. */
    fun getilgt(darlehen: Loan): Double? = if (darlehen.darlehensbetrag <= 0.0 || !darlehen.restschuld.isFinite()) null
        else ((darlehen.darlehensbetrag - darlehen.restschuld) / darlehen.darlehensbetrag).coerceIn(0.0, 1.0)

    /** Die nächste noch laufende Zinsbindung. */
    fun naechstesZinsende(darlehen: List<Loan>, heute: LocalDate = LocalDate.now()): Pair<Loan, LocalDate>? =
        darlehen.filter { it.aktiv }.mapNotNull { loan -> runCatching { LocalDate.parse(loan.zinsbindungBis) }.getOrNull()?.let { loan to it } }
            .filterNot { it.second.isBefore(heute) }.minByOrNull { it.second }
}
