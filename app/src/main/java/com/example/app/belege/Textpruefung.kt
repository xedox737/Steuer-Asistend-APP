package com.example.app.belege

import java.time.LocalDate

/** Prüft, ob ein gemeldeter Wert wirklich im Text steht. */
internal class Textpruefung(text: String) {
    private val roh = text
    private val norm = BelegText.norm(text)
    private val woerter = norm.split(' ').toSet()
    private val betraege = Regex("""\d{1,3}(?:[.,' ]\d{3})+[.,]\d{2}(?!\d)|\d+[.,]\d{2}(?!\d)""").findAll(text).map { it.value.filter(Char::isDigit).trimStart('0') }.toSet()

    fun name(wert: String) = BelegText.norm(wert).let { it.isNotEmpty() && it.split(' ').all(woerter::contains) }
    fun betrag(wert: Double) = wert.isFinite() && wert > 0 && Math.round(wert * 100).toString() in betraege

    fun datum(wert: String): Boolean {
        val tag = try { LocalDate.parse(wert) } catch (_: java.time.format.DateTimeParseException) { return false }
        val t = "0?${tag.dayOfMonth}"; val m = "0?${tag.monthValue}"; val j = "(?:${tag.year}|${"%02d".format(tag.year % 100)})"
        return Regex("""(?<!\d)$t\s?[./-]\s?$m\s?[./-]\s?$j(?!\d)|(?<!\d)${tag.year}-$m-$t(?!\d)""").containsMatchIn(roh) ||
            Regex("""(?:^| )$t ${MONATE[tag.monthValue - 1]}[a-z]* $j(?: |$)""").containsMatchIn(norm)
    }

    fun wert(wert: String) = when {
        wert.isEmpty() -> false
        Regex("""\d{4}-\d{2}-\d{2}""").matches(wert) -> datum(wert)
        else -> name(wert) || (wert.none(Char::isLetter) && wert.filter(Char::isDigit) in betraege)
    }

    private val zahlen by lazy { (Regex("""\d[\d.,]*""").findAll(text) + gruppen.findAll(text)).mapNotNull { zahlwert(it.value) }.toSet() }
    /** Gleich viel wert, egal wie geschrieben: „1250.00“ steht im Text als „1.250,00 EUR“. */
    fun zahl(wert: String) = zahlwert(wert)?.let { it in zahlen } == true

    companion object {
        /** „250 000,00“ */
        private val gruppen = Regex("""(?<![\d.,])\d{1,3}(?: \d{3})+(?:,\d+)?(?!\d)""")

        /** Erste Zahl in [wert]. Ein Punkt vor genau drei Ziffern trennt Tausender, wie in Deutschland üblich. */
        fun zahlwert(wert: String): java.math.BigDecimal? {
            val zahl = (gruppen.find(wert) ?: Regex("""\d[\d.,]*""").find(wert))?.value?.filterNot(Char::isWhitespace)?.trimEnd('.', ',') ?: return null
            val komma = zahl.indexOfLast { it == ',' || it == '.' }
            val nachkomma = if (komma < 0 || (zahl.length - komma - 1 == 3 && zahl[komma] == '.')) "" else zahl.substring(komma + 1)
            return ((if (nachkomma.isEmpty()) zahl else zahl.take(komma)).filter(Char::isDigit) + "." + nachkomma + "0").toBigDecimalOrNull()?.stripTrailingZeros()
        }

        private val MONATE = listOf("jan", "feb", "maer", "apr", "mai", "jun", "jul", "aug", "sep", "okt", "nov", "dez")
    }
}
