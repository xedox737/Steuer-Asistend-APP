package com.example.app.darlehen

import com.example.data.Loan

/** Sondertilgung je Kalenderjahr. Eine Zahlung aus einem früheren Jahr verringert den Rahmen des neuen Jahres nicht. */
object Sondertilgung {
    fun geleistet(darlehen: Loan, jahr: Int): Double =
        if (darlehen.sondertilgungJahr == jahr) darlehen.sondertilgungGeleistet else 0.0

    /** Noch möglicher Betrag oder null, wenn keine Sondertilgung vereinbart ist. */
    fun nochMoeglich(darlehen: Loan, jahr: Int): Double? = darlehen.sondertilgungProJahr.takeIf { it > 0.0 }
        ?.let { (it - geleistet(darlehen, jahr)).coerceAtLeast(0.0) }

    /** Laufende Darlehen, bei denen im Jahr noch etwas möglich ist. */
    fun offen(darlehen: List<Loan>, jahr: Int): List<Pair<Loan, Double>> = darlehen.filter { it.aktiv && it.restschuld > 0.0 }
        .mapNotNull { loan -> nochMoeglich(loan, jahr)?.coerceAtMost(loan.restschuld)?.takeIf { it > 0.0 }?.let { loan to it } }
}
