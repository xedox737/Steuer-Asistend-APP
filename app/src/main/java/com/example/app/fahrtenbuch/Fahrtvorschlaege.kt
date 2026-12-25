package com.example.app.fahrtenbuch

import com.example.data.LogbookTrip
import com.example.data.Receipt
import java.time.LocalDate
import java.util.Locale

/** Pauschale je gefahrenem Kilometer, wie sie auch der Kostenbeleg einer Fahrt verwendet. */
const val KILOMETERPAUSCHALE = 0.30

private val BAUMAERKTE = listOf("obi", "hornbach", "bauhaus", "toom", "hagebau", "baumarkt")

/** Belege, zu denen vermutlich eine Fahrt gehört und für die noch keine Fahrt erfasst ist. */
fun fahrtvorschlaege(belege: List<Receipt>, fahrten: List<LogbookTrip>): List<Receipt> {
    val erfasst = fahrten.mapNotNullTo(HashSet()) { it.sourceReceiptId }
    return belege.filter { beleg ->
        val aussteller = beleg.aussteller.lowercase(Locale.GERMANY)
        val wahrscheinlich = BAUMAERKTE.any(aussteller::contains) ||
            beleg.hauptkategorie.lowercase(Locale.GERMANY).contains("sanierung") ||
            beleg.beschreibung.lowercase(Locale.GERMANY).contains("material")
        wahrscheinlich && beleg.id !in erfasst && runCatching { LocalDate.parse(beleg.datum) }.isSuccess
    }
}
