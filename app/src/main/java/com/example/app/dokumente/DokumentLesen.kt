package com.example.app.dokumente

import com.example.app.belege.BelegAngabenLesen
import com.example.app.belege.BelegText.norm
import com.example.app.belege.Textpruefung
import com.example.data.ManagedDocumentType
import com.example.data.ManagedDocumentType.*
import java.time.LocalDate

/** Ein gelesener Wert. Nicht [sicher] heißt: steht im Text, soll aber angesehen werden. */
internal data class Dokumentangabe(val key: String, val wert: String, val sicher: Boolean = true) {
    val name: String get() = DokumentFelder.name(key) ?: key
}

/** Was ohne KI aus einem Dokument hervorgeht. Leer heißt: nicht erkannt. */
internal data class Dokumentinhalt(val art: ManagedDocumentType?, val datum: LocalDate?, val angaben: List<Dokumentangabe>)

/**
 * Liest Art, Datum und Eckangaben aus dem erkannten Text. Reine Regeln: Ein Wert zählt nur, wenn er neben oder unter
 * seiner Beschriftung steht und zur Art des Dokuments passt. Sonst bleibt er leer.
 */
internal object DokumentLesen {
    private val seite = Regex("""(?m)^\[Seite \d+] ?""")
    /** So trennt die Texterkennung Spalten, die auf einer Höhe stehen. */
    private val spalte = Regex(""" {3,}""")

    fun lesen(text: String, heute: LocalDate, bekannteArt: ManagedDocumentType? = null): Dokumentinhalt {
        val zeilen = zeilen(text)
        if (zeilen.isEmpty()) return Dokumentinhalt(null, null, emptyList())
        val erkannt = art(zeilen)
        val art = bekannteArt?.takeIf { it != SONSTIGES } ?: erkannt
        val datum = datum(zeilen, art, heute)
        val angaben = Leser(zeilen, heute).angaben(art ?: SONSTIGES, datum)
        // Ein Übergabeprotokoll entsteht am Tag der Übergabe.
        return Dokumentinhalt(erkannt, datum ?: angaben.singleOrNull { it.key == "uebergabedatum" && it.sicher }?.let { LocalDate.parse(it.wert) }?.takeIf { it <= heute }, angaben)
    }

    fun zeilen(text: String): List<String> = seite.replace(text, "").lines().map { it.trim() }.filter(String::isNotEmpty)

    private const val GRENZE = """(?:(?<![\p{L}\d])(?=[\p{L}\d])|(?<=[\p{L}\d])(?![\p{L}\d]))"""
    /** Groß- und Kleinschreibung egal. Umlaute zählen als Buchstaben; `\b` allein sieht das nicht auf jedem Gerät so. */
    private fun muster(text: String) = Regex(text.replace("\\b", GRENZE), RegexOption.IGNORE_CASE)

    // Art

    private class Merkmal(val art: ManagedDocumentType, titel: String, vararg val woerter: String) { val titel = Regex(titel) }
    private val merkmale = listOf(
        Merkmal(RECHNUNG, """^(schluss|teil|abschlags|sammel|handwerker|jahres|anzahlungs|stromkosten)?rechnung\b|\brechnung(s ?(nr|nummer))? [a-z0-9 ]*\d|\brechnungs(nummer|nr)\b|^gutschrift\b""",
            "rechnungsnummer", "rechnungsdatum", "rechnungsbetrag", "gesamtbetrag", "mwst", "ust", "umsatzsteuer", "mehrwertsteuer", "netto", "zahlbar", "steuernummer", "ust idnr"),
        Merkmal(KASSENBON, """^(kassenbon|kassenbeleg|quittung|bon ?nr)\b|^summe eur\b""", "rueckgeld", "gegeben", "girocard", "terminal id", "kartenzahlung", "bon nr", "kasse", "tse"),
        Merkmal(MIETVERTRAG, """^(wohnraum|gewerbe|garagen|stellplatz|standard|formular|einheits|zeit)?mietvertrag\b""",
            "vermieter", "mieter", "kaltmiete", "grundmiete", "nettomiete", "kaution", "mietsicherheit", "mietverhaeltnis", "mietsache", "kuendigungsfrist"),
        Merkmal(UEBERGABEPROTOKOLL, """^(wohnungs)?(ueber|ab|rueck)gabe ?protokoll\b|^protokoll (zur|der) wohnungs(ueber|ab)gabe\b""",
            "zaehlerstand", "zaehlerstaende", "schluessel", "einzug", "auszug", "maengel", "zustand"),
        Merkmal(DARLEHENSVERTRAG, """^(immobiliar ?|annuitaeten|verbraucher|immobilien|allgemein ?verbraucher)*(darlehens|kredit)(vertrag|vereinbarung|angebot)\b""",
            "sollzinssatz", "effektiver jahreszins", "darlehensnehmer", "nettodarlehensbetrag", "tilgung", "zinsbindung", "grundschuld", "sollzinsbindung"),
        Merkmal(ZINSBESCHEINIGUNG, """zinsbescheinigung\b|^jahreskontoauszug\b|^(bescheinigung|bestaetigung) ueber (gezahlte )?(schuld|darlehens)?zinsen\b|^(darlehens)?jahres(konto)?auszug\b""",
            "gezahlte zinsen", "restschuld", "schuldzinsen", "sollzinsen", "darlehenskonto", "steuerliche zwecke", "finanzamt"),
        Merkmal(VERSICHERUNGSPOLICE, """^(nachtrag zum )?versicherungs(schein|police|bestaetigung|urkunde)\b|^police\b|^beitragsrechnung\b|^(wohn)?gebaeudeversicherung\b|^(haus und grundbesitzer ?)?haftpflichtversicherung\b""",
            "versicherungsschein", "versicherungsnehmer", "versicherungsnummer", "versicherungssumme", "versicherungsbeginn", "selbstbeteiligung", "versicherungsteuer", "versicherer", "jahresbeitrag"),
        Merkmal(GRUNDSTEUERDOKUMENT, """^(bescheid (ueber|fuer) (die |den )?)?grundsteuer(bescheid|messbescheid|wertbescheid|messbetrag|wert|abgabenbescheid| b)?\b|^grundbesitzabgaben(bescheid)?\b|^bescheid ueber (die |den )?grundsteuer""",
            "grundsteuer", "hebesatz", "messbetrag", "grundsteuerwert", "einheitswert", "aktenzeichen", "kassenzeichen", "finanzamt"),
        Merkmal(ENERGIEAUSWEIS, """^energieausweis\b""", "endenergiebedarf", "endenergieverbrauch", "primaerenergiebedarf", "primaerenergieverbrauch", "energietraeger", "kwh", "registriernummer", "gebaeudeenergiegesetz", "energieeffizienzklasse"),
        Merkmal(KAUFPREISAUFTEILUNG, """^(aufteilung (des )?(gesamt)?kaufpreis|kaufpreisaufteilung\b)""", "bodenwert", "gebaeudewert", "gebaeudeanteil", "bodenrichtwert", "grund und boden", "restnutzungsdauer"),
        Merkmal(KAUFVERTRAG, """^(grundstuecks|immobilien|wohnungs|notarieller )?kaufvertrag\b""", "kaufpreis", "kaeufer", "verkaeufer", "erwerber", "veraeusserer", "auflassung", "auflassungsvormerkung", "notar", "grundbuch", "lasten"),
        Merkmal(GRUNDBUCHAUSZUG, """^(grundbuchauszug|grundbuch von|wohnungsgrundbuch|.*ausdruck aus dem grundbuch)\b""", "amtsgericht", "grundbuch", "blatt", "bestandsverzeichnis", "erste abteilung", "zweite abteilung", "flurstueck", "gemarkung"),
        Merkmal(NOTARUNTERLAGE, """^(kostenberechnung|notarkosten|urkundenrolle|vollzugsmitteilung|faelligkeitsmitteilung|.*auflassungsvormerkung)\b""", "notar", "notarin", "urkundenrolle", "urkunde", "gnotkg", "beurkundung"),
        Merkmal(WOHNFLAECHENBERECHNUNG, """^(wohn|flaechen)(flaechen)?(berechnung|aufstellung)\b|^berechnung der wohnflaeche\b""", "wohnflaechenverordnung", "woflv", "wohnzimmer", "schlafzimmer", "kueche", "bad", "balkon", "din 277"),
        Merkmal(GRUNDRISS, """^(grundriss|geschossplan)\b""", "massstab", "erdgeschoss", "obergeschoss", "dachgeschoss", "schlafen", "kochen"),
        Merkmal(PV_UNTERLAGE, """^(photovoltaik|pv ?anlage|einspeise(vertrag|verguetung|zusage)|solaranlage)""", "kwp", "einspeiseverguetung", "wechselrichter", "module", "marktstammdatenregister", "netzbetreiber"),
        Merkmal(BAUUNTERLAGE, """^(baugenehmigung|bauantrag|baubeschreibung|bauzeichnung|statik|lageplan|abnahmeprotokoll|teilungserklaerung)\b""", "bauherr", "bauamt", "bauvorhaben", "architekt"),
        Merkmal(SANIERUNGSUNTERLAGE, """^(kostenvoranschlag|angebot|auftragsbestaetigung|sanierungs(plan|fahrplan|konzept)|individueller sanierungsfahrplan)\b""", "sanierung", "renovierung", "modernisierung", "angebotsnummer", "einheitspreis", "gewerk")
    )
    /** Abrechnungen, Schreiben und Exposés nennen Miete oder Kaufpreis, sind aber kein Vertrag. */
    private val keinVertrag = Regex("""^(betriebs|neben|heiz|hausgeld|jahres)?(kosten)?abrechnung\b|^(kuendigung|mieterhoehung|mahnung|expose|zahlungserinnerung)\b|\b(betriebs|neben|heiz)kostenabrechnung\b""")
    private const val KOPF = 25

    /** Der Titel oben auf der Seite entscheidet; typische Wörter müssen ihn stützen. Ohne klaren Sieger: null. */
    private fun art(zeilen: List<String>): ManagedDocumentType? {
        val kopf = zeilen.take(KOPF).flatMap { it.split(spalte) }.map(::norm).filter { it.isNotEmpty() && it.split(' ').size <= 9 }
        val grenze = kopf.indexOfFirst(keinVertrag::containsMatchIn)
        val text = " " + norm(zeilen.joinToString(" ")) + " "
        val punkte = merkmale.mapNotNull { merkmal ->
            val stelle = kopf.indexOfFirst(merkmal.titel::containsMatchIn)
            val woerter = merkmal.woerter.count { " $it " in text }
            when {
                stelle >= 0 && (grenze < 0 || stelle < grenze) -> if (woerter >= 1) Triple(merkmal.art, 10 + woerter.coerceAtMost(4), stelle) else Triple(merkmal.art, 6, stelle)
                // Ohne Titel, etwa weil die erste Seite fehlt: nur bei vielen typischen Wörtern.
                grenze < 0 && woerter >= 5 -> Triple(merkmal.art, woerter, Int.MAX_VALUE)
                else -> null
            }
        }.sortedWith(compareByDescending<Triple<ManagedDocumentType, Int, Int>> { it.second }.thenBy { it.third })
        val beste = punkte.firstOrNull() ?: return null
        val zweite = punkte.getOrNull(1) ?: return beste.first
        return beste.first.takeIf { beste.second > zweite.second || beste.third < zweite.third }
    }

    // Datum

    private val bemerkt = muster("""\b(datum|ausgestellt am|ausstellungsdatum|erstellt am|bescheid vom|unterzeichnet am|verhandelt (zu .{2,30} )?am|stand)\s*:?\s*$""")
    private val ortUndTag = Regex("""^[A-ZÄÖÜ][\p{L}.\- ]{1,40},\s*(den|am)?\s*$""")

    /** Nur ein Datum, das als solches bezeichnet ist oder nach „Musterstadt, den“ steht; bei mehreren verschiedenen keines. */
    private fun datum(zeilen: List<String>, art: ManagedDocumentType?, heute: LocalDate): LocalDate? {
        if (art == RECHNUNG || art == KASSENBON) return BelegAngabenLesen.lesen(einfach(zeilen), heute).datum.takeIf { it.pruefen == null }?.wert
        val funde = zeilen.flatMap { zeile ->
            DokumentDatum.funde(zeile).filter { (stelle, _) -> zeile.substring(0, stelle.first).let { bemerkt.containsMatchIn(it) || ortUndTag.matches(it.split(spalte).last()) } }.map { it.second }
        }.filter { it <= heute }.distinct()
        return funde.singleOrNull()
    }

    fun einfach(zeilen: List<String>) = zeilen.map { spalte.replace(it, " ") }

    // Werte

    private const val EURO = """(\d{1,3}(?:[. ]\d{3})+(?:,\d{2})?|\d+(?:,\d{2})?)\s?(?:€|EUR\b|Euro\b)"""
    private val betrag = muster("""(?<![\d.,])(?:(?:€|EUR|Euro)\s?(\d{1,3}(?:\.\d{3})+(?:,\d{2})?|\d+,\d{2})|$EURO|(\d{1,3}(?:\.\d{3})+,\d{2}|\d+,\d{2}))(?![\d%]|\s?%|\s?m²)""")
    private val flaeche = muster("""(?<![\d.,])(\d{1,3}(?:\.\d{3})+(?:,\d{1,2})?|\d+(?:[.,]\d{1,2})?)\s?(?:m²|m2|qm|m\^2|quadratmeter)""")
    private val prozent = muster("""(?<![\d.,])(\d{1,3}(?:[.,]\d{1,4})?)\s?(?:%|v\.\s?H\.|Prozent)""")
    private val zahl = Regex("""(?<![\d.,])(\d{1,3}(?:\.\d{3})+(?:,\d+)?|\d+(?:,\d+)?)(?![\d.,]*\d)""")
    private val kleineZahl = Regex("""(?<![\d.,])(\d{1,2}(?:,5)?)(?![\d.,]*\d)""")
    private val jahreszahl = Regex("""(?<![\d.])(1[6-9]\d{2}|20\d{2})(?![\d.])""")
    private val kennung = Regex("""(?<![\p{L}\d])((?=[A-Z0-9/.\- ]*\d)[A-Z0-9][A-Z0-9/.\-]*(?: [A-Z0-9/.\-]*\d[A-Z0-9/.\-]*)*)""")
    private val person = Regex("""^((?:(?:Herr|Frau|Herrn|Eheleute|Familie|Dr\.|Prof\.)\s+)*[A-ZÄÖÜ][\p{L}'\-]+(?:\s+(?:und|u\.|&|von|van|der|de|[A-ZÄÖÜ][\p{L}'\-]+)){1,6})""")
    private val firma = muster("""\b(gmbh|ag|kg|ohg|ug|gbr|eg|e\.\s?g\.|e\.\s?v\.|vvag|se|kgaa|a\.\s?g\.)\b""")
    private val anschrift = Regex("""(?<![\p{L}\d])([A-ZÄÖÜ][\p{L}.\-]*(?:\s[A-ZÄÖÜ][\p{L}.\-]*){0,3}\s?\d{1,4}\s?[a-hA-H]?(?:\s?-\s?\d{1,4})?(?![\d.]))(?:\s*,?\s*(\d{5}\s[A-ZÄÖÜ][\p{L}\-]+(?:[ \-](?:am|an|der|im|bei|ob|[A-ZÄÖÜ][\p{L}\-]+)){0,3}))?""")

    private fun MatchResult.wert() = groupValues.drop(1).first(String::isNotEmpty).trim()

    private class Leser(val zeilen: List<String>, val heute: LocalDate) {
        private val gefunden = linkedMapOf<String, Dokumentangabe>()

        /** Werte hinter der Beschriftung, in derselben Zeile oder, wenn dort keiner steht, allein darunter. */
        private fun <T> hinter(label: Regex, nicht: Regex?, lesen: (String) -> Pair<Int, T>?): List<T> = zeilen.flatMapIndexed { nummer, zeile ->
            label.findAll(zeile).mapNotNull { treffer ->
                val stueck = zeile.substring(0, treffer.range.last + 1).split(spalte).last() + zeile.substring(treffer.range.last + 1).split(spalte).first()
                if (nicht?.containsMatchIn(stueck) == true) return@mapNotNull null
                val rest = zeile.substring(treffer.range.last + 1)
                lesen(rest)?.takeIf { it.first <= ABSTAND }?.second ?: darunter(nummer, zeile, treffer, rest, lesen)
            }.toList()
        }

        private fun <T> darunter(nummer: Int, zeile: String, treffer: MatchResult, rest: String, lesen: (String) -> Pair<Int, T>?): T? {
            val folgende = zeilen.getOrNull(nummer + 1) ?: return null
            val oben = zeile.split(spalte); val unten = folgende.split(spalte)
            if (oben.size > 1 && oben.size == unten.size) {
                // Tabelle: gleiche Spalte in der Zeile darunter.
                var ende = 0
                val index = oben.indexOfFirst { stueck -> ende = zeile.indexOf(stueck, ende) + stueck.length; treffer.range.first < ende }
                return unten.getOrNull(index)?.let(lesen)?.takeIf { it.first <= 3 }?.second
            }
            if (rest.count(Char::isLetter) > 30) return null
            return lesen(folgende)?.takeIf { it.first <= 3 }?.second
        }

        private fun setze(key: String, werte: List<String>) {
            val verschiedene = werte.map(String::trim).filter(String::isNotEmpty).distinct()
            if (key !in gefunden) verschiedene.firstOrNull()?.let { gefunden[key] = Dokumentangabe(key, it, verschiedene.size == 1) }
        }

        private fun form(form: Regex): (String) -> Pair<Int, String>? = { text -> form.find(text)?.let { it.range.first to it.wert() } }
        private val alsDatum: (String) -> Pair<Int, String>? = { text -> DokumentDatum.funde(text).firstOrNull()?.let { it.first.first to it.second.toString() } }
        private val alsText: (String) -> Pair<Int, String>? = { text ->
            text.trimStart(' ', ':', '.', '-', '\t').split(spalte).first().trim().take(80).takeIf { it.count(Char::isLetter) >= 3 }?.let { 0 to it }
        }
        private fun namen(text: String): Pair<Int, String>? = text.trimStart(' ', ':', '/', '-').let { rest ->
            person.find(rest)?.value?.split(spalte)?.first()?.trim()?.let { 0 to it }
        }

        private fun betrag(key: String, label: String, nicht: String? = null) = lies(key, label, nicht, form(betrag))
        private fun datum(key: String, label: String, nicht: String? = null) = lies(key, label, nicht, alsDatum)
        private fun lies(key: String, label: String, nicht: String? = null, lesen: (String) -> Pair<Int, String>?) =
            setze(key, hinter(muster(label), nicht?.let { muster(it) }, lesen))

        fun angaben(art: ManagedDocumentType, datum: LocalDate?): List<Dokumentangabe> {
            when (art) {
                RECHNUNG, KASSENBON -> rechnung()
                MIETVERTRAG -> mietvertrag()
                UEBERGABEPROTOKOLL -> uebergabe()
                DARLEHENSVERTRAG, ZINSBESCHEINIGUNG -> darlehen(art)
                VERSICHERUNGSPOLICE -> versicherung()
                GRUNDSTEUERDOKUMENT -> grundsteuer()
                ENERGIEAUSWEIS -> energie()
                KAUFVERTRAG, NOTARUNTERLAGE, KAUFPREISAUFTEILUNG, GRUNDBUCHAUSZUG -> { kauf(); if (art == KAUFVERTRAG && datum != null) setze("kaufvertragsdatum", listOf(datum.toString())) }
                SANIERUNGSUNTERLAGE, BAUUNTERLAGE, PV_UNTERLAGE -> setze("aussteller", listOfNotNull(aussteller()))
                WOHNFLAECHENBERECHNUNG -> {
                    lies("wohnflaeche", """(gesamt(e|wohn)?\s?-?(wohn)?fl[äa]che|summe( wohnfl[äa]che)?|wohnfl[äa]che (gesamt|insgesamt))\b""", lesen = form(flaeche)); gebaeude()
                }
                GRUNDRISS, SONSTIGES -> gebaeude()
            }
            return DokumentFelder.alle.mapNotNull { gefunden[it.key] }.filter { DokumentFelder.passt(it.key, art) }
        }

        private fun aussteller(): String? = zeilen.take(12).flatMap { it.split(spalte) }.firstOrNull { firma.containsMatchIn(it) && it.count(Char::isLetter) >= 5 }
            ?.split(Regex("""\s*[·•|,;]\s*|\s+[\-–]\s+"""))?.firstOrNull { firma.containsMatchIn(it) }?.trim()?.take(80)

        private fun rechnung() {
            val beleg = BelegAngabenLesen.lesen(einfach(zeilen), heute)
            (aussteller() ?: beleg.neuerAussteller)?.let { gefunden["aussteller"] = Dokumentangabe("aussteller", it, firma.containsMatchIn(it)) }
            setze("rechnungsnummer", listOfNotNull(beleg.rechnungsnummer))
            beleg.betrag.wert?.let { gefunden["rechnungsbetrag"] = Dokumentangabe("rechnungsbetrag", euro(it), beleg.betrag.pruefen == null) }
            datum("faelligkeit", """(zahlbar|f[äa]llig)(keit)?( ohne abzug| netto| am| zum)*( bis| sp[äa]testens)?""", "skonto")
            datum("leistungsdatum", """(leistungs|liefer|ausf[üu]hrungs)(datum|zeitraum|zeitpunkt|tag)""")
            lies("leistung", """^(betreff|betr\.|leistung)\s*:""", lesen = alsText)
        }

        private fun mietvertrag() {
            lies("mieter", """^(name des |der |die )?mieter(in|innen)?( ist| sind)?\s*[:/]""") { namen(it) }
            if ("mieter" !in gefunden) setze("mieter", zeilen.mapIndexedNotNull { nummer, zeile ->
                // „Max Muster, Weg 1, 12345 Ort“ und darunter „– nachfolgend Mieter genannt –“, oder beides in einer Zeile.
                val stelle = muster("""(nachfolgend|im folgenden|nachstehend|als|\()[\s„"']*(der |die )?mieter(in)?\b""").find(zeile) ?: return@mapIndexedNotNull null
                val davor = zeile.substring(0, stelle.range.first).takeIf { it.any(Char::isLetter) } ?: zeilen.getOrNull(nummer - 1).orEmpty()
                person.find(davor.trim().replace(Regex("""^(und|zwischen|an)\s+"""), ""))?.value
            })
            betrag("kaltmiete", """\b(netto-?|grund|netto-?kalt|kalt)miete\b|\bmiete\s*\((netto|kalt)\)|\bmiete (netto|kalt)\b""", "kaution|sicherheit")
// Betriebs- und Heizkosten stehen oft getrennt; gefragt ist, was der Mieter zusammen vorauszahlt.
            val betriebskosten = nebenkosten("""(betriebs|neben)"""); val heizkosten = nebenkosten("""(heiz|warmwasser)""")
            val beide = zeilen.any { muster("""(betriebs|neben)[\p{L}\- ]*heiz|heiz[\p{L}\- ]*(betriebs|neben)""").containsMatchIn(it) }
            if (!beide && betriebskosten.size == 1 && heizkosten.size == 1) setze("nebenkostenvorauszahlung", listOf(euro(cent(betriebskosten[0]) + cent(heizkosten[0]))))
            else setze("nebenkostenvorauszahlung", betriebskosten.ifEmpty { heizkosten })
            betrag("kaution", """\b(mietkaution|kaution(sbetrag|ssumme)?|mietsicherheit|sicherheitsleistung)\b""")
            datum("vertragsbeginn", """\b(mietbeginn|vertragsbeginn|beginn des mietverh[äa]ltnisses|mietverh[äa]ltnis beginnt|mietzeit beginnt|beginnt( am| ab)?|einzug)\b""")
            datum("vertragsende", """\b(mietende|vertragsende|befristet bis|endet am|l[äa]uft bis)\b""")
            lies("objektadresse", """\b(mietobjekt|mietsache|(im|des) (haus|geb[äa]ude|anwesen)(es)?|lage der wohnung)\b""") { adresse(it) }
            wohnung()
        }

        private fun nebenkosten(art: String) = hinter(muster("""\b$art[\p{L}\- ]*kosten\s?-?(vorauszahlung|vorschuss|abschlag|pauschale)?"""), muster("abrechnung|kaution"), form(betrag)).distinct()
        private fun cent(betrag: String) = Textpruefung.zahlwert(betrag)!!.movePointRight(2).toLong()

        private fun uebergabe() {
            lies("mieter", """^(neuer |bisheriger )?mieter(in)?\s*[:/]""") { namen(it) }
            datum("uebergabedatum", """\b(datum( der ([üu]ber|ab|r[üu]ck)gabe)?|([üu]ber|ab|r[üu]ck)gabe(datum|termin)?( am| vom| erfolgte am)?)\b""")
            listOf("zaehler_strom" to "strom", "zaehler_gas" to "gas", "zaehler_wasser" to "wasser|kaltwasser").forEach { (key, art) ->
                // Die Zählernummer steht oft davor; der Stand folgt der Einheit oder dem Wort „Stand“.
                setze(key, zeilen.filter { muster("\\b($art)").containsMatchIn(it) && !muster("warmwasser").containsMatchIn(it) }.mapNotNull { zeile ->
                    (muster("""(?:z[äa]hler)?stand\s*:?\s*(\d[\d.]*(?:,\d+)?)""").find(zeile) ?: muster("""(?<![\d.,])(\d[\d.]*(?:,\d+)?)\s?(?:kwh|m³|m3|cbm)""").find(zeile))?.groupValues?.get(1)
                })
            }
            lies("schluessel", """schl[üu]ssel[\p{L}]*\b[^\d]{0,30}""", lesen = form(kleineZahl))
        }

        private fun darlehen(art: ManagedDocumentType) {
            setze("bank", listOfNotNull(zeilen.take(40).flatMap { it.split(spalte) }.firstNotNullOfOrNull { stueck ->
                Regex("""\b((?:[A-ZÄÖÜ][\p{L}.\-]*\s){0,4}[\p{L}\-]*(?:[Bb]ank|[Ss]parkasse|Volksbank|Bausparkasse)\b(?:\s(?:eG|AG|[A-ZÄÖÜ][\p{L}\-]+)){0,4})""").find(stueck)?.value
                    ?.replace(Regex("""^(Die|Der|Bei|Zwischen|Darlehensgeber(in)?|Kreditgeber(in)?)\s"""), "")
            }))
            lies("darlehensnummer", """\b(darlehens|kredit|konto)(konto)?-?\s?(nummer|nr\.?)\s*:?""", "iban", form(kennung))
            betrag("darlehensbetrag", """\b(netto)?(darlehens|kredit)(nenn)?(betrag|summe|h[öo]he)\b|\bnennbetrag\b|\burspr[üu]ngliches darlehen\b""")
            lies("sollzins", """\b(gebundener |ver[äa]nderlicher )?(sollzins(satz)?|nominalzins(satz)?|zinssatz)\b""", "effektiv", form(prozent))
            lies("tilgung", """\b(anf[äa]nglicher? )?tilgung(ssatz)?\b""", "sonder", form(prozent))
            betrag("monatsrate", """\b(monatsrate|monatliche (rate|leistung|zahlung)|(annuit[äa]t|rate)(\s?\(?monatlich\)?)?|ratenh[öo]he)\b""", "anzahl")
            datum("zinsbindung", """\b(soll)?zinsbindung(sfrist|sende)?\b|\b(zinss?atz|zinsen) (ist |sind )?(fest|gebunden)|\bfestgeschrieben\b""")
            datum("startdatum", """\b(darlehensbeginn|vertragsbeginn|auszahlung(sdatum|stermin)?|auszahlung am)\b""")
            datum("laufzeit", """\b(laufzeit( bis)?|laufzeitende|ende der laufzeit|r[üu]ckzahlung bis)\b""", "zinsbindung")
            betrag("restschuld", """\b(restschuld|restdarlehen|restkapital|darlehensstand|(saldo|stand)( am| zum| per)? 31\.\s?12\.(\s?\d{4})?)\b""", if (art == DARLEHENSVERTRAG) null else "vorjahr")
            if (art != ZINSBESCHEINIGUNG) return
            betrag("gezahlte_zinsen", """\b((gezahlte|geleistete|entrichtete|bezahlte|belastete)[rn]? )?(soll|schuld|darlehens)?zinsen\b""", "zinssatz|guthaben")
            lies("jahr", """\b(kalenderjahr|f[üu]r( das)? jahr|jahr|zinsbescheinigung|jahreskontoauszug)\b""", lesen = form(jahreszahl))
        }

        private fun versicherung() {
            setze("versicherer", listOfNotNull(zeilen.take(40).flatMap { it.split(spalte) }.firstOrNull {
                muster("""versicherung|assekuranz|feuersozietät""").containsMatchIn(it) && firma.containsMatchIn(it)
            }?.split(Regex("""\s*[·•|,;]\s*|\s+[\-–]\s+"""))?.firstOrNull { firma.containsMatchIn(it) }?.trim()))
            val text = norm(zeilen.take(40).joinToString(" "))
            setze("versicherungsart", listOf("wohngebaeude" to "Wohngebäudeversicherung", "grundbesitzer" to "Haus- und Grundbesitzerhaftpflicht", "gewaesserschaden" to "Gewässerschadenhaftpflicht",
                "elementarschaden" to "Elementarschadenversicherung", "mietausfall" to "Mietausfallversicherung", "rechtsschutz" to "Rechtsschutzversicherung", "glasversicherung" to "Glasversicherung",
                "hausrat" to "Hausratversicherung").filter { it.first in text }.map { it.second }.take(1))
            lies("versicherungsnummer", """\b(versicherungs(schein)?|vertrags|policen?|vs)-?\s?(nummer|nr\.?)\s*:?""", lesen = form(kennung))
            betrag("jahresbeitrag", """\b(jahres(brutto)?(beitrag|pr[äa]mie)|(gesamt|brutto)(beitrag|pr[äa]mie)|j[äa]hrlicher (gesamt)?beitrag|beitrag (je|pro|f[üu]r ein) jahr|(zu zahlender )?beitrag( inkl\.?| einschl\.?)?)\b""", "netto|ohne versicherung")
            betrag("deckungssumme", """\b(deckungs|versicherungs|haftungs)summe\b""")
            datum("vertragsbeginn", """\b(versicherungs|vertrags)?beginn\b|\bversichert ab\b""")
            datum("vertragsende", """\b(versicherungsablauf|vertragsablauf|ablauf|vertragsende|versichert bis)\b""")
            lies("objektadresse", """\b(versicherungsort|risikoort|versichertes? (geb[äa]ude|objekt|grundst[üu]ck))\b""") { adresse(it) }
        }

        private fun grundsteuer() {
            lies("aktenzeichen", """\b(aktenzeichen|kassenzeichen|buchungszeichen|az\.)\s*:?""", lesen = form(kennung))
            betrag("grundsteuerwert", """\b(grundsteuerwert|einheitswert)\b""")
            betrag("messbetrag", """\b(grund)?(steuer)?mess\s?betrag\b""")
            lies("hebesatz", """\bhebesatz\b""", lesen = form(prozent))
            betrag("grundsteuer", """\b(grundsteuer( [ab])?( f[üu]r( das (kalender)?jahr)?)?( \d{4})?|jahresbetrag|jahressteuer|festgesetzt(e grundsteuer)?)\b(?!wert|mess)""", "messbetrag|grundsteuerwert")
            lies("objektadresse", """\b(lage (des|der) [\p{L}]+|grundst[üu]ck|objekt|belegenheit|f[üu]r das (grundst[üu]ck|objekt))\b\s*:?""") { adresse(it) }
            lies("grundstuecksflaeche", """\bgrundst[üu]cks?(fl[äa]che|gr[öo][ßs]+e)\b""", lesen = form(flaeche)); flurstuecke()
            lies("jahr", """\b(kalenderjahr|veranlagungsjahr|f[üu]r( das)? jahr|grundsteuerbescheid|ab 01\.01\.)""", lesen = form(jahreszahl))
        }

        private fun energie() {
            val verbrauch = zeilen.any { muster("verbrauchsausweis|endenergieverbrauch des geb").containsMatchIn(it) }
            val bedarf = zeilen.any { muster("bedarfsausweis|endenergiebedarf des geb").containsMatchIn(it) }
            if (verbrauch != bedarf) setze("energieausweistyp", listOf(if (verbrauch) "Verbrauchsausweis" else "Bedarfsausweis"))
            kennwert()
            lies("energietraeger", """\b(wesentliche )?energietr[äa]ger( f[üu]r heizung( und warmwasser)?)?\b""", lesen = alsText)
            datum("gueltigkeitsdatum", """\bg[üu]ltig bis\b""")
            lies("objektadresse", """^(adresse|geb[äa]udeadresse|anschrift des geb[äa]udes)\b""") { adresse(it) }
            lies("wohnungen", """\banzahl (der )?wohnungen\b""", lesen = form(Regex("""(?<![\d.,])(\d{1,3})(?![\d.,]*\d)""")))
            gebaeude()
        }

        private fun kauf() {
            betrag("kaufpreis", """\b(gesamt)?kaufpreis\b""", "anteil")
            datum("nutzen_lasten", """\b(besitz|nutzen|nutzungen)[\p{L}, ]{0,40}(lasten|[üu]bergang|[üu]ber)\b|\b[üu]bergang von besitz\b|\blastenwechsel\b""")
            lies("kaeufer", """^(k[äa]ufer|erwerber)(in)?\s*:""") { namen(it) }
            lies("verkaeufer", """^(verk[äa]ufer|ver[äa]u[ßs]+erer)(in)?\s*:""") { namen(it) }
            lies("grundbuchblatt", """\bblatt\s*(nr\.?|nummer)?\s*:?""", lesen = form(Regex("""^\s*(\d{1,6})\b""")))
            lies("grundstuecksflaeche", """\b(grundst[üu]cks?(fl[äa]che|gr[öo][ßs]+e)|gr[öo][ßs]+e)\b""", "wohn", form(flaeche)); flurstuecke()
            lies("objektadresse", """\b(lage|kaufobjekt|objekt|anschrift des objekts|belegen( in)?|geb[äa]ude- und freifl[äa]che|postalische anschrift)\b\s*:?""") { adresse(it) }
            gebaeude()
        }

        private fun flurstuecke() = lies("flurstuecke", """\b(flurst[üu]cke?(s?-?\s?(nr\.?|nummern?))?|flst\.?(-?nr\.?)?)\s*:?""",
            lesen = form(Regex("""^\s*(\d{1,5}(?:/\d{1,4})?(?:\s?(?:,|und)\s?\d{1,5}(?:/\d{1,4})?(?!\d|[.,]\d|\s?(?:m²|qm)))*)""")))

        private fun kennwert() {
            lies("energiekennwert", """\b(endenergie(bedarf|verbrauch|kennwert)?|energie(kennwert|bedarf|verbrauch))\b""", "prim[äa]r",
                form(muster("""(\d{1,3}(?:[.,]\d{1,2})?)\s?kWh""")))
            lies("effizienzklasse", """\b(energie)?effizienzklasse\b\s*:?""", lesen = form(Regex("""^\s*([A-H]\+{0,2})(?![\p{L}\d])""")))
        }

        private fun wohnung() {
            lies("wohnflaeche", """\b(gesamt)?wohnfl[äa]che\b""", lesen = form(flaeche))
            setze("zimmer", zeilen.flatMap { zeile -> listOf(muster("""(?<![\d.,])(\d{1,2}(?:,5)?)[ -]?zimmern?(?![\p{L}])"""), muster("""\b(?:anzahl (?:der )?)?zimmer(?:zahl|anzahl)?\s*:?\s*(\d{1,2}(?:,5)?)(?![\d.,]*\d)""")).mapNotNull { it.find(zeile)?.groupValues?.get(1) } })
        }

        /** Was über ein Haus auch in einem Exposé oder einer Beschreibung steht. */
        private fun gebaeude() {
            val text = norm(zeilen.take(60).joinToString(" "))
            setze("objektart", listOf("mehrfamilienhaus" to "Mehrfamilienhaus", "zweifamilienhaus" to "Zweifamilienhaus", "einfamilienhaus" to "Einfamilienhaus", "doppelhaushaelfte" to "Doppelhaushälfte",
                "reihenhaus" to "Reihenhaus", "eigentumswohnung" to "Eigentumswohnung", "wohn und geschaeftshaus" to "Wohn- und Geschäftshaus").filter { it.first in text }.map { it.second }.take(1))
            betrag("kaufpreis", """\bkaufpreis\b""", "m²|anteil|faktor")
            wohnung()
            lies("grundstuecksflaeche", """\bgrundst[üu]cks?(fl[äa]che|gr[öo][ßs]+e)?\b""", "wohn", form(flaeche))
            lies("baujahr", """\bbaujahr\b(?![\p{L} ]{0,20}(heizung|w[äa]rme|anlage))""", "w[äa]rmeerzeuger|heizung", form(jahreszahl))
            lies("wohnungen", """\b(wohnungen|wohneinheiten)\s*:""", lesen = form(Regex("""^\s*(\d{1,3})(?![\d.,]*\d)""")))
            lies("stellplaetze", """\b(stellpl[äa]tze|garagen)\s*:""", lesen = form(Regex("""^\s*(\d{1,3})(?![\d.,]*\d)""")))
            kennwert()
        }

        private fun adresse(roh: String): Pair<Int, String>? = anschrift.find(roh.replace(Regex("""\b(Im|In|Das|Der|Die) (Haus|Gebäude|Objekt|Anwesen|dem Haus)\b"""), ""))?.takeIf { treffer ->
            val strasse = treffer.groupValues[1]
            muster("""stra[ßs]+e|str\.|weg|platz|allee|gasse|ring|hof|damm|ufer|pfad|steig|berg|chaussee|^(am|im|an|auf|in|zum|zur|unter|alte|hinter)\b""").containsMatchIn(strasse)
        }?.let { treffer -> treffer.range.first to listOf(treffer.groupValues[1], treffer.groupValues[2]).filter(String::isNotEmpty).joinToString(", ") }
    }

    /** So weit darf ein Wert hinter seiner Beschriftung stehen. */
    private const val ABSTAND = 70
    private fun euro(cent: Long): String = "%,.2f".format(java.util.Locale.GERMANY, cent / 100.0)
}
