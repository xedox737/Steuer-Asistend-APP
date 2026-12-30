package com.example.assistent.regeln

import com.example.app.belege.BelegText

/**
 * Ersetzt in einer Frage alles, was die App als Namen, Adresse oder Nummer kennt, bevor sie an eine Cloud-KI gehen darf. Lieber zu viel als
 * zu wenig: Zeitraum, Namen und Immobilien liest die App selbst aus der ursprünglichen Frage. Fremde Namen kann sie nicht erkennen,
 * deshalb gibt es immer eine Vorschau, in der sich weitere Wörter verdecken lassen.
 */
internal object Platzhalter {
    /** [verdeckt] sind die ersetzten Wörter, wie [BelegText.norm] sie schreibt. */
    data class Ergebnis(val text: String, val verdeckt: Set<String>)
    private class Stelle(val von: Int, val bis: Int, val art: String, val wert: String)
    private class Wort(val von: Int, val bis: Int, val norm: String)

    private val token = Regex("[\\p{L}\\p{N}]+")
    private val muster = listOf(
        "E-Mail" to Regex("[^\\s@]+@[^\\s@]+"),
        "Konto" to Regex("\\b[A-Za-z]{2}\\d{2}(?:[ -]?\\d{4}){3,7}(?:[ -]?\\d{1,3})?\\b|\\b[A-Za-z]{2}\\d{2}[A-Za-z0-9]{11,30}\\b"),
        "Adresse" to Regex("\\b[\\p{L}-]+(?:straße|strasse|str\\.?|weg|platz|allee|gasse|ring|ufer|damm)\\s+\\d+(?:\\s?[a-z])?\\b", RegexOption.IGNORE_CASE),
        "Nummer" to Regex("[\\p{L}]*\\+?\\d(?:[ /.,-]?\\d){4,}[\\p{L}\\p{N}]*")
    )
    /** Solche Wörter stehen in Namen, verraten allein aber niemanden, und ohne sie wäre die Frage oft nicht zu verstehen. */
    private val allgemein = setOf("haus", "haeuser", "hof", "strasse", "str", "weg", "platz", "allee", "wohnung", "garage", "keller", "stellplatz", "erdgeschoss", "obergeschoss", "dachgeschoss", "links", "rechts", "mitte",
        "bank", "sparkasse", "volksbank", "versicherung", "versicherungen", "stadt", "stadtwerke", "gemeinde", "finanzamt", "bau", "service", "gmbh", "ag", "kg", "co", "ohg", "ug", "gbr", "mbh", "ek", "handwerker", "dachdecker", "maler",
        "klempner", "elektriker", "glaser", "gaertner", "schornsteinfeger", "hausmeister", "hausverwaltung", "verwaltung", "schluesseldienst", "baumarkt", "miete", "mieter", "strom", "gas", "wasser", "heizung",
        "januar", "februar", "maerz", "april", "mai", "juni", "juli", "august", "september", "oktober", "november", "dezember")

    fun ersetzen(text: String, buch: Woerterbuch, weitere: Set<String> = emptySet()): Ergebnis {
        val stellen = mutableListOf<Stelle>()
        fun merken(von: Int, bis: Int, art: String, wert: String) { if (stellen.none { von < it.bis && it.von < bis }) stellen += Stelle(von, bis, art, wert) }
        muster.forEach { (art, form) -> form.findAll(text).forEach { merken(it.range.first, it.range.last + 1, art, it.value) } }

        val woerter = token.findAll(text).map { Wort(it.range.first, it.range.last + 1, BelegText.norm(it.value)) }.toList()
        val personen = buch.einheiten.map { it.mieter } + buch.zahler + buch.personen
        val namen = personen.map { "Person" to it } + buch.immobilien.flatMap { listOf("Immobilie" to it.name, "Adresse" to it.adresse, "Ort" to it.ort) } +
            buch.einheiten.map { "Wohnung" to it.name } + (buch.haendler + buch.namen).map { "Firma" to it }
        val teile = namen.flatMap { (art, name) -> listOf(BelegText.norm(name), BelegText.nameOhneRechtsform(name)).map { Triple(art, name, it.split(' ').filter(String::isNotEmpty)) } }.filter { it.third.isNotEmpty() }.distinct()

        // Ganze Namen zuerst, der längste gewinnt.
        teile.filter { (art, _, namensteile) -> namensteile.size > 1 || !gebraeuchlich(namensteile[0], art, buch) }.sortedByDescending { it.third.size }.forEach { (art, name, namensteile) ->
            woerter.windowed(namensteile.size).filter { fenster -> fenster.indices.all { gleich(fenster[it].norm, namensteile[it]) } }.forEach { merken(it.first().von, it.last().bis, art, name) }
        }
        // Danach einzelne Teile, etwa nur der Nachname oder nur die Straße.
        woerter.forEach { wort ->
            if (wort.norm in weitere) merken(wort.von, wort.bis, "Name", wort.norm)
            else teile.firstOrNull { (art, _, namensteile) -> art != "Wohnung" && namensteile.any { it.length > 1 && it.any(Char::isLetter) && gleich(wort.norm, it) && !gebraeuchlich(it, art, buch) } }
                ?.let { merken(wort.von, wort.bis, it.first, it.second) }
        }
        // Zur Straße gehört die Hausnummer.
        stellen.filter { it.art == "Adresse" }.forEach { strasse -> Regex("^\\s*\\d{1,4}(?:\\s?[a-zA-Z])?\\b").find(text.substring(strasse.bis))?.let { merken(strasse.bis, strasse.bis + it.range.last + 1, "Adresse", strasse.wert) } }

        val nummern = mutableMapOf<String, MutableList<String>>()
        val ergebnis = StringBuilder(); var ende = 0; var vorige: Stelle? = null
        stellen.sortedBy { it.von }.forEach { stelle ->
            if (stelle.von != ende || vorige?.art != stelle.art || vorige?.wert != stelle.wert) {
                val werte = nummern.getOrPut(stelle.art) { mutableListOf() }.also { if (stelle.wert !in it) it += stelle.wert }
                ergebnis.append(text, ende, stelle.von).append("[${stelle.art} ${werte.indexOf(stelle.wert) + 1}]")
            }
            ende = stelle.bis; vorige = stelle
        }
        ergebnis.append(text, ende, text.length)
        return Ergebnis(ergebnis.toString(), woerter.filter { wort -> stellen.any { wort.von < it.bis && it.von < wort.bis } }.mapTo(mutableSetOf()) { it.norm })
    }

    /** Auch „Beispiels“ meint „Beispiel“. */
    private fun gleich(wort: String, name: String) = wort == name || name.length > 2 && wort == name + "s"

    private fun gebraeuchlich(wort: String, art: String, buch: Woerterbuch) = FrageVerstehen.istFuellwort(wort) || art != "Person" && (wort in allgemein || FrageVerstehen.istKategorie(wort, buch))
}
