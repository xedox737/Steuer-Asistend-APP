package com.example.app.belege

import com.example.app.belege.BelegText.enthaelt
import com.example.app.belege.BelegText.norm
import java.math.BigInteger
import java.time.LocalDate

/** Ein gelesener Wert. [pruefen] ist der Grund, warum ihn der Nutzer ansehen soll; null heißt eindeutig. */
internal data class Gelesen<T>(val wert: T?, val pruefen: String?)

internal data class BelegAngaben(
    /** In Cent; negativ, wenn der Händler Geld zurückgibt. */
    val betrag: Gelesen<Long>,
    /** Alle Endbeträge, die in Frage kommen, in Cent. Bei einer Rückgabe leer, sie wird nicht mit einer Ausgabe verbunden. */
    val betragsKandidaten: List<Long>,
    val datum: Gelesen<LocalDate>,
    val uhrzeit: String?,
    val rechnungsnummer: String?,
    val ibans: List<String>,
    val zahlungsart: String?,
    val neuerAussteller: String?
)

/** Liest Angaben aus den Textzeilen eines Belegs. Reine Regeln: Ohne klaren Hinweis im Text bleibt ein Wert leer. */
internal object BelegAngabenLesen {
    fun lesen(zeilen: List<String>, heute: LocalDate): BelegAngaben {
        val rueckgabe = rueckgabe(zeilen)
        val (betrag, kandidaten) = if (rueckgabe != null) rueckgabe to emptyList() else betrag(zeilen)
        val (datum, uhrzeit) = datum(zeilen, heute)
        return BelegAngaben(betrag, kandidaten, datum, uhrzeit, rechnungsnummer(zeilen), ibans(zeilen), zahlungsart(zeilen), neuerAussteller(zeilen))
    }

    // Betrag

    private class Wert(val cent: Long, val label: String)

    // Prozentsätze, Datumsteile und Rufnummern sind keine Beträge; negative Beträge zählen nur bei einer Rückgabe.
    private val geld = Regex("""(?<![\d.,/\-])(\d{1,3}(?:[.,']\d{3})+|\d{1,6})(?:,\s?|\.)(\d{2})(?!\d|[.,/\-]\d|\s?(?:%|[uU]hr\b))""")
    private val waehrung = Regex("(?i)€|\\beuro?\\b")
    private val fremdwaehrung = Regex("(?i)\\b(usd|chf|gbp)\\b|[$£]")
    private val endbetrag = listOf("zu zahlen", "zu zahlender betrag", "zahlbetrag", "rechnungsbetrag", "rechnungsendbetrag", "endbetrag",
        "rechnungssumme", "bruttobetrag", "gesamtbetrag", "gesamtsumme", "endsumme", "gesamt brutto", "brutto gesamt", "summe brutto", "bruttosumme",
        "abbuchungsbetrag", "jahresbeitrag", "forderungsbetrag")
    private val summe = listOf("gesamt", "summe", "total", "betrag", "beitrag", "brutto")
    private val keineSumme = Regex("""netto|zwischensumme|uebertrag|rabatt|skonto|rueckgeld|gegeben|anzahlung|abschlag|teilbetrag|mindest|gutschein|einzel|pfand|vorjahr|bisher""")
    private val steuer = Regex("""\b(mwst|ust|mehrwertsteuer|umsatzsteuer|steuer|steuerbetrag)\b""")
    private val inklusive = Regex("""\b(inkl|incl|inklusive|einschl|einschliesslich)\b""")

    private fun werte(zeile: String): List<Wert> {
        var ende = 0
        var label = ""
        return geld.findAll(zeile).mapNotNull { treffer ->
            // „18.11.“ ist ein Datum ohne Jahr.
            if (treffer.value[treffer.value.length - 3] == '.' && zeile.getOrNull(treffer.range.last + 1) == '.') return@mapNotNull null
            val davor = norm(waehrung.replace(zeile.substring(ende, treffer.range.first), " "))
            // Folgen mehrere Beträge direkt aufeinander (Netto, MwSt., Brutto), gilt für alle dieselbe Beschriftung.
            if (davor.any(Char::isLetter)) label = davor
            ende = treffer.range.last + 1
            val ganze = treffer.groupValues[1].filter(Char::isDigit).toLong()
            Wert(ganze * 100 + treffer.groupValues[2].toLong(), label).takeIf { it.cent > 0 }
        }.toList()
    }

    private fun rang(label: String): Int = when {
        keineSumme.containsMatchIn(label) || (steuer.containsMatchIn(label) && !inklusive.containsMatchIn(label)) -> 0
        endbetrag.any { enthaelt(label, it) } -> 2
        summe.any { enthaelt(label, it) } -> 1
        else -> 0
    }

    private fun betrag(zeilen: List<String>): Pair<Gelesen<Long>, List<Long>> {
        val jeZeile = zeilen.map(::werte)
        val alle = jeZeile.flatten().map { it.cent }.toSet()
        val gefunden = mutableListOf<Pair<Int, Long>>()
        zeilen.forEachIndexed { index, zeile ->
            if (jeZeile[index].isEmpty()) {
                // Beschriftung und Betrag stehen untereinander.
                val folgende = jeZeile.getOrNull(index + 1).orEmpty()
                if (folgende.isNotEmpty() && folgende.all { it.label.isEmpty() }) rang(norm(zeile)).takeIf { it > 0 }?.let { gefunden += it to folgende.last().cent }
            } else jeZeile[index].groupBy { it.label }.forEach { (label, folge) ->
                rang(label).takeIf { it > 0 }?.let { gefunden += it to folge.last().cent }
            }
        }
        val rechnetAuf = alle.filter { brutto -> alle.any { netto -> netto < brutto && (brutto - netto) in alle && steuersatz(netto, brutto - netto) } }
        val netto = jeZeile.flatten().filter { "netto" in it.label }.map { it.cent }.distinct().singleOrNull()
        val mwst = jeZeile.flatten().filter { steuer.containsMatchIn(it.label) && rang(it.label) == 0 && "netto" !in it.label }.map { it.cent }.distinct().singleOrNull()
        val besterRang = gefunden.maxOfOrNull { it.first } ?: 0
        val beste = gefunden.filter { it.first == besterRang }.map { it.second }.distinct()
        val bestaetigt = beste.filter { it in rechnetAuf }
        val text = zeilen.joinToString(" ")
        val wert = beste.singleOrNull() ?: bestaetigt.singleOrNull() ?: beste.maxOrNull() ?: rechnetAuf.maxOrNull()
        val grund = when {
            wert == null -> "Betrag nicht sicher erkannt"
            fremdwaehrung.containsMatchIn(text) -> "Andere Währung: Betrag in Euro prüfen"
            enthaelt(norm(text), "gutschrift") || enthaelt(norm(text), "stornorechnung") -> "Gutschrift oder Storno: Betrag prüfen"
            beste.size > 1 && bestaetigt.size != 1 -> "Mehrere Endbeträge gefunden"
            netto != null && mwst != null && netto + mwst != wert && wert !in rechnetAuf -> "Netto und MwSt. ergeben nicht diesen Betrag"
            besterRang == 2 || wert in rechnetAuf -> null
            else -> "Betrag bitte prüfen"
        }
        return Gelesen(wert, grund) to (beste.ifEmpty { rechnetAuf })
    }

    // Rückgabe und Storno

    private val rueckgabeTitel = Regex("""^(waren)?(ruecknahme|rueckgabe|retoure|retouren|storno)(beleg|bon|quittung|rechnung)?( (nr|nummer|zu|vom|fuer)\b.*)?$""")
    private val rueckgabeHinweis = Regex("""ruecknahme|rueckgabe|retoure|storno|gutschrift|erstattung|rueckzahlung""")
    // „61,57-“ schreiben manche Kassen und Buchhaltungen statt „-61,57“. „AB-61,57“ und „12-61,57“ sind keine Minusbeträge.
    private val minus = Regex("""(?<![\p{L}\d])[-–−—](?=\d)|(?<=\d[.,]\d\d)[-–−—](?![\d\-–—])""")
    private val minusbetrag = Regex("""(?<![\p{L}\d])[-–−—]\d[\d.,']*|\d[\d.,']*[.,]\d\d[-–−—](?![\d\-–—])""")

    /**
     * Endbetrag eines Belegs, bei dem Geld zurückkommt, sonst null. Der Titel genügt; ohne Titel muss der Endbetrag
     * selbst negativ sein und ein Wort wie „Gutschrift“ dazu passen. Ein abgezogener Rabatt ist keine Rückgabe.
     */
    private fun rueckgabe(zeilen: List<String>): Gelesen<Long>? {
        val titel = zeilen.any { rueckgabeTitel.matches(norm(it)) }
        val ohneMinus = zeilen.map { minus.replace(it, " ") }
        val negativ = zeilen.filter { minus.containsMatchIn(it) }.map { minus.replace(it, " ") }
        if (!titel && (negativ.isEmpty() || zeilen.none { rueckgabeHinweis.containsMatchIn(norm(it)) } ||
                betrag(zeilen.map { minusbetrag.replace(it, " ") }).first.wert != null)) return null
        val (gelesen, _) = betrag(if (titel) ohneMinus else negativ)
        val cent = gelesen.wert ?: return if (titel) Gelesen(null, "Rückgabe: Betrag nicht sicher erkannt") else null
        val sicher = gelesen.pruefen == null || gelesen.pruefen.startsWith("Gutschrift")
        return Gelesen(-cent, if (sicher) "Rückgabe: Betrag wird von den Ausgaben abgezogen" else "Rückgabe: ${gelesen.pruefen}")
    }

    private fun steuersatz(netto: Long, steuer: Long) = listOf(19, 7).any { kotlin.math.abs(steuer * 100 - netto * it) <= 200 && steuer > 2 }

    // Datum

    private val monate = listOf("januar", "februar", "maerz", "april", "mai", "juni", "juli", "august", "september", "oktober", "november", "dezember")
    private val datumsform = Regex("""(?<![\d.,])(?:(\d{1,2})[./\-]\s?(\d{1,2})[./\-]\s?(\d{4}|\d{2})|(\d{4})-(\d{2})-(\d{2})|(\d{1,2})\.?\s([A-Za-zÄÖÜäöü]{3,9})\.?\s(\d{4}))(?!\d)""")
    private val uhr = Regex("""(?<![\d:.,])([01]?\d|2[0-3]):([0-5]\d)(?!\d)""")
    private val uhrzeitZeile = Regex("""(?i)^\s*(uhr)?zeit\b""")
    private val belegdatum = Regex("""\b(rechnungsdatum|belegdatum|ausstellungsdatum|datum|rechnung (?:\S+ ){0,3}vom|bescheiddatum|bescheid vom|kaufdatum)\b""")
    private val anderesDatum = Regex("""leistung|liefer|faellig|zahlbar|geburt|geb am|zeitraum|auftrag|bestell|angebot|vertrag|kunden|termin|gueltig|valuta|druck|\b(bis|von|ab|zum)\b""")

    private fun alsDatum(treffer: MatchResult): LocalDate? {
        val g = treffer.groupValues
        fun jahr(text: String) = text.toInt().let { if (it < 100) 2000 + it else it }
        return runCatching {
            when {
                g[1].isNotEmpty() -> LocalDate.of(jahr(g[3]), g[2].toInt(), g[1].toInt())
                g[4].isNotEmpty() -> LocalDate.of(g[4].toInt(), g[5].toInt(), g[6].toInt())
                else -> LocalDate.of(g[9].toInt(), monate.indexOfFirst { it.startsWith(norm(g[8]).take(if (g[8].length == 3) 3 else 9)) } + 1, g[7].toInt())
            }
        }.getOrNull()?.takeIf { it.year in 1990..2099 }
    }

    private class Fund(val datum: LocalDate, val label: String, val uhrzeit: String?)

    private fun datum(zeilen: List<String>, heute: LocalDate): Pair<Gelesen<LocalDate>, String?> {
        val funde = zeilen.flatMapIndexed { index, zeile ->
            var ende = 0
            val zeit = uhr.find(zeile)?.let { "${it.groupValues[1].padStart(2, '0')}:${it.groupValues[2]}" }
            val treffer = datumsform.findAll(zeile).mapNotNull { t -> alsDatum(t)?.let { t to it } }.toList()
            val kopf = norm(zeilen.getOrNull(index - 1).orEmpty()).takeIf { index > 0 && !datumsform.containsMatchIn(zeilen[index - 1]) }.orEmpty()
            treffer.map { (t, wert) ->
                val davor = norm(zeile.substring(ende, t.range.first))
                ende = t.range.last + 1
                // Tabellenkopf über dem Wert zählt nur, wenn darunter ein einziges Datum steht.
                Fund(wert, if (davor.none(Char::isLetter) && treffer.size == 1 && belegdatum.containsMatchIn(kopf)) kopf else davor, zeit)
            }
        }.filterNot { anderesDatum.containsMatchIn(it.label) && !belegdatumOhneZusatz(it.label) }
        val benannt = funde.filter { belegdatum.containsMatchIn(it.label) }.distinctBy { it.datum }
        val mitUhrzeit = funde.filter { it.uhrzeit != null }.distinctBy { it.datum }
        val verschiedene = funde.distinctBy { it.datum }
        val wahl = benannt.firstOrNull() ?: mitUhrzeit.firstOrNull() ?: verschiedene.firstOrNull()
        val grund = when {
            wahl == null -> "Datum nicht sicher erkannt"
            wahl.datum.isAfter(heute) -> "Datum liegt in der Zukunft"
            benannt.size == 1 || (benannt.isEmpty() && mitUhrzeit.size == 1) -> null
            verschiedene.size > 1 -> "Mehrere Datumsangaben gefunden"
            else -> "Datum bitte prüfen"
        }
        val uhrzeit = funde.firstOrNull { it.datum == wahl?.datum && it.uhrzeit != null }?.uhrzeit
            ?: zeilen.firstOrNull { uhrzeitZeile.containsMatchIn(it) }?.let(uhr::find)?.let { "${it.groupValues[1].padStart(2, '0')}:${it.groupValues[2]}" }
        return Gelesen(wahl?.datum, grund) to uhrzeit.takeIf { wahl != null }
    }

    /** „Kundennummer 4711 Rechnungsdatum“ meint das Rechnungsdatum, „Lieferdatum“ nicht. */
    private fun belegdatumOhneZusatz(label: String): Boolean {
        val treffer = Regex("""\b(rechnungsdatum|belegdatum|ausstellungsdatum|rechnung (?:\S+ ){0,3}vom)\b""").findAll(label).lastOrNull() ?: return false
        return !anderesDatum.containsMatchIn(label.substring(treffer.range.last + 1))
    }

    // Rechnungsnummer, IBAN, Zahlungsart

    private val nummer = Regex("""(?i)\b(?:rechnungs?|re|beleg|bon|bescheid)[\s.\-]*(?:nummer|nr|no)\b[\s.:#]*([A-Z0-9][A-Z0-9/._\-]{1,24})""")
    private val nummerKurz = Regex("""(?i)\brechnung\s*:?\s+([A-Z0-9][A-Z0-9/._\-]{2,24})""")

    private fun rechnungsnummer(zeilen: List<String>): String? = listOf(nummer, nummerKurz).firstNotNullOfOrNull { form ->
        zeilen.firstNotNullOfOrNull { zeile ->
            form.find(zeile)?.groupValues?.get(1)?.trimEnd('.', '-', '/', '_')
                ?.takeIf { wert -> wert.any(Char::isDigit) && !datumsform.containsMatchIn(wert) && geld.matchEntire(wert) == null }
        }
    }

    private val iban = Regex("""\bDE\d{2}(?:\s?\d{4}){4}\s?\d{2}\b""")
    private fun ibans(zeilen: List<String>): List<String> = zeilen.flatMap { zeile ->
        iban.findAll(zeile.uppercase()).map { it.value.filterNot(Char::isWhitespace) }.filter(::ibanStimmt).toList()
    }.distinct()

    /** Prüfziffer nach ISO 13616; ein falsch gelesenes Zeichen fällt damit auf. */
    fun ibanStimmt(wert: String): Boolean = wert.length == 22 &&
        BigInteger((wert.drop(4) + wert.take(4)).map { it.digitToInt(36) }.joinToString("")).mod(BigInteger.valueOf(97)).toInt() == 1

    private val zahlungsarten = listOf(
        "Lastschrift" to Regex("""lastschrift|bankeinzug|\babgebucht\b|\bbuchen wir\b"""),
        "Girocard/EC" to Regex("""girocard|\bec karte\b|\bec cash\b|\bmaestro\b"""),
        "Kreditkarte" to Regex("""kreditkarte|mastercard|\bvisa\b"""),
        "PayPal" to Regex("""\bpaypal\b"""),
        "Bar" to Regex("""^(bar|barzahlung|bargeld)\b|\b(bar bezahlt|barzahlung|betrag bar erhalten)\b"""),
        "Überweisung" to Regex("""ueberweis""")
    )
    /** Nur bei genau einer genannten Zahlungsart; „wir nehmen Visa, Girocard und PayPal“ sagt nichts aus. */
    private fun zahlungsart(zeilen: List<String>): String? {
        val text = zeilen.map(::norm)
        val genannt = zahlungsarten.filter { (_, form) -> text.any(form::containsMatchIn) }.map { it.first }
        // Das Kartengerät druckt „SEPA Lastschrift“ zur Kartenzahlung dazu.
        if (genannt.toSet() == setOf("Lastschrift", "Girocard/EC") && text.any { enthaelt(it, "terminal id") }) return "Girocard/EC"
        if (genannt.isNotEmpty()) return genannt.singleOrNull()
        val alles = text.joinToString(" ")
        return when {
            Regex("""\b(ec|v pay|debit)\b""").containsMatchIn(alles) -> "Girocard/EC"
            // Eine Rechnung mit Kontoverbindung und ohne andere Zahlungsart wird überwiesen; das Kartengerät druckt nur die eigene IBAN.
            enthaelt(alles, "terminal id") -> null
            Regex("""\b(iban|bankverbindung)\b""").containsMatchIn(alles) && Regex("""rechnung|zahlbar|zahlungsziel|faellig""").containsMatchIn(alles) -> "Überweisung"
            else -> null
        }
    }

    // Aussteller, den die App noch nicht kennt

    private val rechtsform = Regex("""(?i)\b(gmbh|mbh|ag|kg|ohg|ug|gbr|e\.\s?k\.|se)\b""")
    private val keinName = Regex("""rechnung|quittung|beleg|bon\b|datum|seite|kunde|herzlich|willkommen|telefon|\btel\b|\bfax\b|\bwww\b|strasse|\bstr\b|\bherrn?\b|\bfrau\b|\bfirma\b|bescheid|kopie|original""")

    /** Der Firmenname läuft in der nächsten Zeile weiter: „Muster Gesellschaft für“ / „Bau- und Gartenbedarf mbH“. */
    private val nameGehtWeiter = Regex("""(?i)\b(gesellschaft|für|fuer|und|der|des)$|[&\-+]$""")

    private fun neuerAussteller(zeilen: List<String>): String? {
        val kopf = zeilen.take(12)
        val index = kopf.indexOfFirst { rechtsform.containsMatchIn(it) }
        if (index >= 0) {
            // Absenderzeile: „Muster GmbH · Musterweg 1 · 12345 Musterstadt“
            val zeile = kopf[index].split(Regex("""\s*[·•|,;]\s*|\s+[\-–]\s+""")).first { rechtsform.containsMatchIn(it) }.trim()
            val anfang = kopf.getOrNull(index - 1)?.trim()?.takeIf { nameGehtWeiter.containsMatchIn(it) && it.none(Char::isDigit) } ?: return zeile.take(80)
            val name = "$anfang $zeile"
            // Lange Firmennamen: Kunden und Kontoauszüge nennen nur die Marke, die auch im Logo oder in der Internetadresse steht.
            val marke = name.substringBefore(' ')
            val logo = kopf.take(index - 1).any { norm(it) == norm(marke) }
            val internet = zeilen.any { Regex("""(?i)\bwww\.${Regex.escape(marke)}\.[a-z]{2,}""").containsMatchIn(it) }
            return if (marke.length >= 3 && (logo || internet)) marke else name.take(80)
        }
        return kopf.take(4).firstOrNull { zeile ->
            val text = norm(zeile)
            text.count(Char::isLetter) >= 3 && text.count(Char::isDigit) <= 1 && zeile.length <= 40 && !keinName.containsMatchIn(text)
        }?.trim()
    }
}
