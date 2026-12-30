package com.example.app.gehirn

/**
 * Mit der App geliefertes Wissen. [beispiele] sind Wörter, an denen die Belegerkennung es findet.
 * [hinweis] steht nur dort, wo [quelle] ihn trägt; sonst sind beide leer.
 */
data class Wissen(val id: String, val titel: String, val beispiele: List<String>, val hauptkategorie: String, val unterkategorie: String,
    val hinweis: String = "", val quelle: String = "",
    /** Zählt innerhalb von drei Jahren nach dem Kauf möglicherweise für die 15-%-Grenze. */
    val sanierung: Boolean = false)

object Vorwissen {
    /** Tag, an dem die Quellen zuletzt im amtlichen Gesetzestext nachgelesen wurden. */
    const val STAND = "2026-12-29"

    private const val INSTANDHALTUNG = "Instandhaltung zählt nicht zu den Betriebskosten für Mieter."
    private const val BETRIEB = "Betriebs- / Nebenkosten"
    private const val KAUF = "Anschaffungskosten"
    private const val FINANZ = "Finanzierung, Kredite & Versicherungen"
    private const val AUSGABEN = "Sonstige Ausgaben"
    private const val RENOVIERUNG = "Renovierungs- / Reparaturkosten & Investitionen"

    private fun umlage(id: String, unter: String, nr: Int, vararg beispiele: String) = Wissen(id, unter, beispiele.toList(), BETRIEB, unter,
        "Kann auf Mieter umgelegt werden, wenn es im Mietvertrag vereinbart ist.", "§ 2 Nr. $nr BetrKV")
    private fun betrieb(id: String, unter: String, vararg beispiele: String) = Wissen(id, unter, beispiele.toList(), BETRIEB, unter)
    private fun kauf(id: String, unter: String, vararg beispiele: String) = Wissen(id, unter, beispiele.toList(), KAUF, unter,
        "Zählt beim Kauf zu den Anschaffungskosten und wirkt sich über die Abschreibung aus.", "§ 255 Abs. 1 HGB, § 9 Abs. 1 Nr. 7 EStG")
    private fun gebaeude(id: String, unter: String, vararg beispiele: String) = Wissen(id, unter, beispiele.toList(), RENOVIERUNG, unter,
        "$INSTANDHALTUNG In den ersten drei Jahren nach dem Kauf zählt sie für die 15-%-Grenze.",
        "§ 1 Abs. 2 Nr. 2 BetrKV, § 6 Abs. 1 Nr. 1a EStG", sanierung = true)
    private fun sonst(id: String, haupt: String, unter: String, vararg beispiele: String) = Wissen(id, unter, beispiele.toList(), haupt, unter)

    val belege: List<Wissen> = listOf(
        umlage("grundsteuer", "Grundsteuer", 1, "Grundsteuer", "Grundbesitzabgaben"),
        umlage("heizung_wartung", "Wartung der Heizungsanlage / Thermen", 4, "Heizungswartung", "Thermenwartung", "Wartung der Heizung"),
        umlage("brennstoff", "Kosten für Brennstoffe", 4, "Heizöl", "Holzpellets"),
        umlage("aufzug", "Aufzug sowie Aufzugswartung", 7, "Aufzugswartung"),
        umlage("muell", "Müllbeseitigung", 8, "Abfallgebühren", "Müllgebühren", "Restmüll", "Müllabfuhr"),
        umlage("strasse", "Straßenreinigung", 8, "Straßenreinigung"),
        umlage("reinigung", "Gebäudereinigung", 9, "Treppenhausreinigung"),
        umlage("garten", "Gartenpflege", 10, "Gartenpflege"),
        umlage("strom", "Allgemeinstrom", 11, "Allgemeinstrom"),
        umlage("schornstein", "Schornsteinreinigung", 12, "Schornsteinfeger", "Kehrarbeiten", "Feuerstättenschau"),
        umlage("gebaeudeversicherung", "Gebäudeversicherung", 13, "Wohngebäudeversicherung"),
        umlage("haftpflicht", "Sach- und Haftpflichtversicherung", 13, "Haftpflichtversicherung"),
        Wissen("hausmeister", "Hauswart/Hausmeister", listOf("Hausmeisterservice", "Hausmeisterdienst"), BETRIEB, "Hauswart/Hausmeister",
            "Kann auf Mieter umgelegt werden, wenn es im Mietvertrag vereinbart ist. Reparaturen und Verwaltung gehören nicht dazu.", "§ 2 Nr. 14 BetrKV"),
        betrieb("winterdienst", "Winterdienst", "Winterdienst"),
        betrieb("legionellen", "Legionellenuntersuchung", "Legionellen"),
        betrieb("rauchmelder", "Wartung Rauchmelder & Feuerlöscher", "Rauchmelder", "Rauchwarnmelder"),
        Wissen("hausgeld", "Hausgeld und WEG Nebenkosten", listOf("Hausgeld"), BETRIEB, "Hausgeld und WEG Nebenkosten",
            "Nur zum Teil umlegbar: Verwaltung und Instandhaltung zählen nicht zu den Betriebskosten.", "§ 1 Abs. 2 BetrKV"),
        kauf("grunderwerbsteuer", "Grunderwerbsteuer", "Grunderwerbsteuer"),
        kauf("notar", "Notarkosten", "Notar", "Notariat"),
        kauf("makler", "Maklerprovision", "Maklerprovision", "Maklercourtage"),
        kauf("grundbuch", "Grundbuchgebühren", "Grundbuchgebühren"),
        gebaeude("elektrik", "Elektrik & Beleuchtung", "Elektro", "Steckdose", "Mantelleitung", "Leuchte"),
        gebaeude("sanitaer", "Sanitär", "Sanitär", "Klempner", "Wasserhahn", "Rohrreinigung"),
        gebaeude("bad", "Bad", "Badewanne", "Duschkabine", "Badsanierung"),
        gebaeude("heizung", "Heizung & Therme", "Heizungsbau", "Heizkörper", "Thermostat"),
        gebaeude("maler", "Streichen, Tapezieren", "Wandfarbe", "Tapete", "Malerarbeiten"),
        gebaeude("dach", "Dach & Fassade", "Dachdecker", "Dachrinne", "Fassade"),
        gebaeude("fenster", "Fenster, Tür & Boden", "Fensterbau", "Haustür", "Laminat", "Schließzylinder"),
        gebaeude("daemmung", "Wärme- & Schalldämmung", "Dämmung", "Mineralwolle", "Schallschutz"),
        gebaeude("balkon", "Balkon & Terasse", "Balkon", "Terrasse", "Markise"),
        gebaeude("innen", "Innenbereich", "Trockenbau", "Gipskarton"),
        sonst("aussen", RENOVIERUNG, "Außenanlagen", "Gartenbau", "Pflastersteine", "Carport"),
        sonst("ausstattung", RENOVIERUNG, "Ausstattung", "Einbauküche", "Kühlschrank", "Waschmaschine"),
        sonst("vorfaelligkeit", FINANZ, "Vorfälligkeitsentschädigung", "Vorfälligkeitsentschädigung"),
        sonst("erbbauzins", FINANZ, "Erbpachtzins", "Erbbauzins", "Erbpachtzins"),
        sonst("steuerberater", AUSGABEN, "Steuerberatungskosten", "Steuerberatung", "Steuerberater"),
        sonst("anwalt", AUSGABEN, "Anwaltskosten", "Rechtsanwalt", "Anwaltskanzlei"),
        sonst("sperrmuell", AUSGABEN, "Sperrmüllentsorgung", "Sperrmüll"),
        sonst("tanken", AUSGABEN, "Fahrtkosten", "Zapfsäule", "Super E10")
    )
    /**
     * Was das Vorwissen zu einem Beleg dieser Kategorie sagt, oder null. [nachKauf]: Liegt der Beleg in den drei Jahren
     * nach dem Kauf der Immobilie? null, wenn das nicht feststeht; dann bleibt es beim allgemeinen Satz.
     */
    fun zumBeleg(hauptkategorie: String, unterkategorie: String, nachKauf: Boolean?): Beleghinweis? {
        val wissen = belege.firstOrNull { it.hinweis.isNotBlank() && it.hauptkategorie == hauptkategorie && it.unterkategorie == unterkategorie } ?: return null
        return Beleghinweis(when {
            !wissen.sanierung || nachKauf == null -> wissen.hinweis
            nachKauf -> "$INSTANDHALTUNG Dieser Beleg liegt in den ersten drei Jahren nach dem Kauf und kann für die 15-%-Grenze zählen."
            else -> "$INSTANDHALTUNG Dieser Beleg liegt nicht in den drei Jahren nach dem Kauf, für die die 15-%-Grenze gilt."
        }, wissen.quelle)
    }
}

data class Beleghinweis(val text: String, val quelle: String)
