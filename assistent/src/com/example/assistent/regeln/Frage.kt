package com.example.assistent.regeln

import com.example.app.belege.BelegText
import java.time.LocalDate
import java.time.YearMonth

enum class Thema { AUSGABEN, EINNAHMEN, CASHFLOW, KREDITRATEN, OFFENE_MIETEN, FEHLENDE_RECHNUNGEN, ANSTEHENDES, ZU_PRUEFEN, OHNE_ZUORDNUNG, SUCHE }

/** Ganze Monate, beide Enden eingeschlossen. */
data class Zeitraum(val von: YearMonth, val bis: YearMonth, val text: String) {
    operator fun contains(tag: LocalDate) = YearMonth.from(tag) in von..bis
    fun monate(): List<YearMonth> = generateSequence(von) { it.plusMonths(1) }.takeWhile { it <= bis }.toList()
}

/**
 * Was gefragt ist, unabhängig davon, wer es verstanden hat: feste Regeln ([FrageVerstehen]) oder mit Hilfe einer KI ([FrageDeuten]).
 * Leere Mengen schränken nicht ein, [zeitraum] null heißt: alles.
 */
data class Frage(val thema: Thema, val zeitraum: Zeitraum? = null, val immobilien: Set<String> = emptySet(), val einheiten: Set<String> = emptySet(),
    val kategorien: Set<String> = emptySet(), val haendler: Set<String> = emptySet(),
    /** Wörter, die sich nicht zuordnen ließen. Sie müssen im Eintrag vorkommen, damit nie still zu viel zusammengezählt wird. */
    val suchwoerter: List<String> = emptyList(), val proMonat: Boolean = false)

/** Namen aus dem Bestand, an denen eine Frage erkannt wird. */
data class Woerterbuch(val immobilien: List<Immobilie>, val einheiten: List<Einheit>, /** Hauptkategorie → Unterkategorien. */ val kategorien: Map<String, List<String>>,
    /** Weitere Kategorien aus Buchungen. */ val weitereKategorien: Set<String>, val haendler: Set<String>, /** Wer nur Geld überweist, meist Mieter. */ val zahler: Set<String> = emptySet(),
    /** Weitere Firmen und Personen aus dem Bestand. Sie helfen nicht beim Verstehen, dürfen aber nicht an eine Cloud-KI gehen. */
    val namen: Set<String> = emptySet(), val personen: Set<String> = emptySet()) {
    data class Immobilie(val id: String, val name: String, val adresse: String = "", val ort: String = "")
    data class Einheit(val propertyId: String, val unitId: String, val name: String, val mieter: String = "")
}

object FrageVerstehen {
    private val monate = listOf("januar", "februar", "maerz", "april", "mai", "juni", "juli", "august", "september", "oktober", "november", "dezember")
    private val anzeige = listOf("Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember")
    fun monatstext(monat: YearMonth) = "${anzeige[monat.monthValue - 1]} ${monat.year}"

    private val themen = listOf(
        Thema.OHNE_ZUORDNUNG to Regex("ohne (zuordnung|immobilie|objekt|kategorie)|nicht zugeordnet|unzugeordnet"),
        Thema.ZU_PRUEFEN to Regex("\\b(ge)?pruefen\\b|\\bungeprueft|\\bunbestaetigt|nicht bestaetigt"),
        Thema.FEHLENDE_RECHNUNGEN to Regex("\\bfehl|\\bvermiss"),
        Thema.ANSTEHENDES to Regex("\\bsteht\\b.*\\ban\\b|\\banstehend|\\bals naechstes|\\bnaechsten?\\b|\\bdemnaechst|\\bfaellig|\\btermin|\\bfristen?\\b|\\baufgaben?\\b|\\berledigen"),
        Thema.CASHFLOW to Regex("\\bcashflow|\\bueberschuss|\\buebrig|\\bunterm strich"),
        Thema.KREDITRATEN to Regex("\\b(darlehen|kredite?|kreditraten?|darlehensraten?|raten?|tilgung)\\b"),
        Thema.EINNAHMEN to Regex("\\beinnahme|einnahmen\\b|\\beingenommen|\\bverdient|\\bbekomm|\\berhalten"),
        Thema.AUSGABEN to Regex("\\bausgegeben|\\b(geht|ging|gingen)\\b.*\\bdrauf\\b|\\bausgaben?\\b|\\bkoste(t|te|ten)\\b|\\bgekostet|\\b(be|ge)?zahl(t|e|en|st)\\b|\\bwie ?viel\\b|\\bsumme\\b")
    )
    private const val REPARATUR = "Renovierungs- / Reparaturkosten & Investitionen"
    private const val BETRIEB = "Betriebs- / Nebenkosten"
    /** Hier landen Handwerk, Material und Dienste, also das, was man selten beim Kategorienamen nennt. */
    internal val laufendeKosten = listOf(REPARATUR, BETRIEB)
    private val hauptgruppen = listOf(
        Regex("\\b(reparatur\\w*|renovier\\w*|sanierung\\w*|instandhaltung\\w*|handwerker\\w*)\\b") to REPARATUR,
        Regex("\\b(nebenkosten|betriebskosten)\\b") to BETRIEB,
        Regex("\\b(anschaffungskosten|kaufnebenkosten)\\b") to "Anschaffungskosten"
    )
    private val fuellwoerter = ("der die das den dem des ein eine einen einem einer eines ich mir mich mein meine meinen meiner wir uns unser unsere du er sie es ihr was wer wen wie wo wann warum welche welcher welches " +
        "welchen ist sind war waren hat habe haben hatte hatten wird werden wurde wurden kann kannst koennen soll in im am an auf aus bei beim fuer von vom zu zum zur mit nach ueber um und oder als so noch schon " +
        "alle allen alles aller insgesamt gesamt gesamte jemals bisher bitte zeig zeige zeigen such suche suchen finde finden gib nenne liste mal denn da dort dafuer davon viel viele wieviel hoch summe geld euro " +
        "kosten kostet kostete gekostet ausgegeben ausgabe ausgaben bezahlt gezahlt zahlt einnahme einnahmen eingenommen bekommen erhalten verdient cashflow ueberschuss uebrig unterm strich " +
        "rechnung rechnungen beleg belege belegen buchung buchungen immobilie immobilien objekt wohnung wohnungen einheit jahr jahres monat monats monatlich pro je durchschnitt durchschnittlich schnitt " +
        "letzte letzten letzter letztes dieses diesen diesem diesjaehrig vorjahr aktuell aktuelle heute offen offene offenen gibt gab hast firma haendler bekomme bekommt bekam erhalte zahle zahlen zahlst bezahle bezahlen zahlung zahlungen steht stehen liegt kam kommt kamen darlehen kredit kredite kreditrate kreditraten rate raten tilgung " +
        "geht ging gingen drauf gegeben teuer muss gerade etwas irgendetwas irgendwas darf duerfen herr frau familie").split(' ').toSet()

    /** Mit [vorgabe] steht das Thema schon fest. */
    fun verstehen(text: String, heute: LocalDate, buch: Woerterbuch, vorgabe: Thema? = null): Frage {
        var rest = " ${BelegText.norm(text)} "
        fun nimm(wort: String): Boolean = (" $wort " in rest).also { if (it) rest = rest.replace(" $wort ", "  ") }

        // Eigennamen zuerst: Ein Haus kann wie ein Monat oder eine Kategorie heißen.
        val immobilien = buch.immobilien.flatMap { haus -> listOf(haus.name, haus.adresse).map { haus.id to BelegText.norm(it) } }
            .filter { it.second.length > 1 }.sortedByDescending { it.second.length }.filter { nimm(it.second) }.mapTo(mutableSetOf()) { it.first }
        val einheiten = buch.einheiten.groupBy { BelegText.norm(it.name) }.filterKeys { it.length > 1 && !it.all(Char::isLetter) }.toList()
            .sortedByDescending { it.first.length }.filter { nimm(it.first) }.flatMap { it.second }
            .filter { immobilien.isEmpty() || it.propertyId in immobilien }.mapTo(mutableSetOf()) { it.unitId }

        val miete = Regex("\\bmiet(e|en|er|zahlung|zahlungen|eingang|eingaenge|rueckstand|rueckstaende)\\b").containsMatchIn(rest)
        var thema = vorgabe ?: when {
            Regex("\\bmietrueckst").containsMatchIn(rest) || miete && Regex("\\boffene?n?\\b|\\bfehl|\\brueckst|\\baussteh|\\bnicht (be|ge)?zahlt|\\bnoch nicht\\b|\\bschuld").containsMatchIn(rest) -> Thema.OFFENE_MIETEN
            else -> themen.firstOrNull { it.second.containsMatchIn(rest) }?.first ?: Thema.SUCHE
        }
        if (thema == Thema.AUSGABEN && miete) thema = Thema.EINNAHMEN
        val alles = Regex("\\b(insgesamt|jemals|bisher|alle jahre)\\b").containsMatchIn(rest)
        val imMonat = Regex("\\b(im|pro|je) monat\\b|\\bmonatlich|\\bdurchschnitt|\\bim schnitt\\b").containsMatchIn(rest)
        val geld = thema in setOf(Thema.AUSGABEN, Thema.EINNAHMEN, Thema.CASHFLOW, Thema.KREDITRATEN)
        val genannt = zeitraum(rest, heute)
        genannt?.let { rest = it.second }
        val zeitraum = genannt?.first ?: if (geld && !alles) jahr(heute.year) else null

        if (!geld) return Frage(thema, zeitraum, immobilien, einheiten, suchwoerter = if (thema == Thema.SUCHE) woerter(rest) else emptyList())

        val haendler = mutableSetOf<String>()
        (buch.haendler + buch.zahler).map { it to BelegText.nameOhneRechtsform(it) }.filter { it.second.length > 2 }.sortedByDescending { it.second.length }.forEach { (name, norm) ->
            // „Versicherung“ allein meint die Kategorie, auch wenn ein Beleg so heißt.
            val eigen = norm.split(' ').any { wort -> wort.length > 2 && wort !in fuellwoerter && kategorien(wort, buch).isEmpty() }
            if (eigen && nimm(norm)) haendler += name
        }
        val kategorien = mutableSetOf<String>()
        hauptgruppen.forEach { (form, haupt) -> form.find(rest)?.let { wort -> rest = rest.replace(form, " "); kategorien += buch.kategorien[haupt].orEmpty() + haupt + kategorien(wort.value, buch) } }
        val offen = mutableListOf<String>()
        woerter(rest).forEach { wort ->
            val treffer = kategorien(if (wort.startsWith("mieteinnahm")) "miete" else wort, buch)
            val namen = (buch.haendler + buch.zahler).filter { wort.length > 3 && wort in BelegText.norm(it).split(' ') }
            when { treffer.isNotEmpty() -> kategorien += treffer; namen.isNotEmpty() -> haendler += namen; else -> offen += wort }
        }
        // „Was hat Mieter X bezahlt?“ fragt nach Geld, das hereinkam.
        if (thema == Thema.AUSGABEN && haendler.isNotEmpty() && haendler.all { it in buch.zahler }) thema = Thema.EINNAHMEN
        return Frage(thema, zeitraum, immobilien, einheiten, kategorien, haendler, offen,
            proMonat = imMonat && thema != Thema.KREDITRATEN && zeitraum?.let { it.von != it.bis } == true)
    }

    internal fun istFuellwort(wort: String) = wort in fuellwoerter
    internal fun istKategorie(wort: String, buch: Woerterbuch) = kategorien(wort, buch).isNotEmpty()

    private fun woerter(text: String) = text.split(' ').filter { it.length > 1 && it !in fuellwoerter }.distinct()

    /** Wortstamm, damit „Versicherungen“ und „Gebäudeversicherung“ zusammenfinden. */
    internal fun stamm(wort: String): String = listOf("en", "er", "es", "e", "n", "s").firstOrNull { wort.endsWith(it) && wort.length - it.length >= 4 }?.let(wort::removeSuffix) ?: wort

    private fun kategorien(wort: String, buch: Woerterbuch): Set<String> = (buch.kategorien.values.flatten() + buch.weitereKategorien).filterTo(mutableSetOf()) {
        val name = BelegText.norm(it)
        if (wort.length < 4) wort in name.split(' ') else stamm(wort) in name
    }

    private fun jahr(jahr: Int) = Zeitraum(YearMonth.of(jahr, 1), YearMonth.of(jahr, 12), "$jahr")
    private fun monat(monat: YearMonth) = Zeitraum(monat, monat, monatstext(monat))

    /** Zeitraum und Text ohne die Zeitangabe. */
    private fun zeitraum(text: String, heute: LocalDate): Pair<Zeitraum, String>? {
        val jetzt = YearMonth.from(heute)
        fun ohne(form: Regex) = text.replace(form, " ")
        val zahl = Regex("\\b(19|20)\\d\\d\\b")
        val jahr = zahl.find(text)?.value?.toInt() ?: when {
            Regex("\\b(letztes|vergangenes|voriges) jahr\\b|\\bletzten jahr\\b|\\bvorjahr\\b").containsMatchIn(text) -> heute.year - 1
            Regex("\\bdieses jahr\\b|\\bdiesem jahr\\b").containsMatchIn(text) -> heute.year
            else -> null
        }
        val jahresform = Regex("\\b(19|20)\\d\\d\\b|\\b(letztes|vergangenes|voriges|letzten|dieses|diesem) jahr\\b|\\bvorjahr\\b")
        Regex("\\b(${monate.joinToString("|")})\\b").find(text)?.let { treffer ->
            val nummer = monate.indexOf(treffer.value) + 1
            // Ohne Jahr ist der letzte Monat dieses Namens gemeint, nie einer in der Zukunft.
            val monat = YearMonth.of(jahr ?: if (nummer > heute.monthValue) heute.year - 1 else heute.year, nummer)
            return monat(monat) to ohne(jahresform).replace(" ${treffer.value} ", "  ")
        }
        val quartal = Regex("\\b([1-4]) quartal\\b|\\bq ?([1-4])\\b")
        quartal.find(text)?.let { treffer ->
            val nummer = treffer.groupValues.drop(1).first { it.isNotEmpty() }.toInt(); val basis = jahr ?: heute.year
            return Zeitraum(YearMonth.of(basis, nummer * 3 - 2), YearMonth.of(basis, nummer * 3), "$nummer. Quartal $basis") to ohne(jahresform).replace(quartal, " ")
        }
        val dieser = Regex("\\bdiese[nmr] monat\\b"); val letzter = Regex("\\b(letzten|vergangenen|vorigen) monat\\b|\\bvormonat\\b")
        return when {
            dieser.containsMatchIn(text) -> monat(jetzt) to ohne(dieser)
            letzter.containsMatchIn(text) -> monat(jetzt.minusMonths(1)) to ohne(letzter)
            jahr != null -> jahr(jahr) to ohne(jahresform)
            else -> null
        }
    }
}
