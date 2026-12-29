package com.example.app.belege

import com.example.app.belege.BelegText.norm

/**
 * Schlägt für einen unbekannten Aussteller eine Kategorie vor. Das Ergebnis ist immer nur ein markierter Vorschlag.
 * Ohne passenden Begriff bleibt die Kategorie leer.
 */
internal object BelegKategorien {
    private const val BETRIEB = "Betriebs- / Nebenkosten"
    private const val KAUF = "Anschaffungskosten"
    private const val FINANZ = "Finanzierung, Kredite & Versicherungen"
    private const val AUSGABEN = "Sonstige Ausgaben"
    private const val RENOVIERUNG = "Renovierungs- / Reparaturkosten & Investitionen"

    private fun liste(vararg eintraege: Pair<String, Pair<String, String>>) = eintraege.map { (form, kategorie) -> Regex(form) to kategorie }

    /** Begriffe, die für sich allein eindeutig sind. */
    internal val stichworte: List<Pair<Regex, Pair<String, String>>> = liste(
        "grundsteuer|grundbesitzabgabe" to (BETRIEB to "Grundsteuer"),
        "schornsteinfeger|kehrarbeit|feuerstaettenschau" to (BETRIEB to "Schornsteinreinigung"),
        "abfallgebuehr|muellgebuehr|restmuell|muellabfuhr" to (BETRIEB to "Müllbeseitigung"),
        "strassenreinigung" to (BETRIEB to "Straßenreinigung"),
        "gebaeudeversicherung" to (BETRIEB to "Gebäudeversicherung"),
        "haftpflichtversicherung" to (BETRIEB to "Sach- und Haftpflichtversicherung"),
        "allgemeinstrom" to (BETRIEB to "Allgemeinstrom"),
        "winterdienst" to (BETRIEB to "Winterdienst"),
        "gartenpflege" to (BETRIEB to "Gartenpflege"),
        "treppenhausreinigung" to (BETRIEB to "Gebäudereinigung"),
        "hausmeisterservice|hausmeisterdienst" to (BETRIEB to "Hauswart/Hausmeister"),
        "aufzugswartung" to (BETRIEB to "Aufzug sowie Aufzugswartung"),
        "legionellen" to (BETRIEB to "Legionellenuntersuchung"),
        "rauchmelder|rauchwarnmelder" to (BETRIEB to "Wartung Rauchmelder & Feuerlöscher"),
        "heizungswartung|thermenwartung|wartung (der )?(heizung|therme|gastherme)" to (BETRIEB to "Wartung der Heizungsanlage / Thermen"),
        "\\bheizoel|holzpellets" to (BETRIEB to "Kosten für Brennstoffe"),
        "\\bhausgeld" to (BETRIEB to "Hausgeld und WEG Nebenkosten"),
        "grunderwerbsteuer" to (KAUF to "Grunderwerbsteuer"),
        "\\bnotar\\b|notariat|notarin" to (KAUF to "Notarkosten"),
        "maklerprovision|maklercourtage" to (KAUF to "Maklerprovision"),
        "grundbuchgebuehr" to (KAUF to "Grundbuchgebühren"),
        "vorfaelligkeitsentschaedigung" to (FINANZ to "Vorfälligkeitsentschädigung"),
        "erbbauzins|erbpachtzins" to (FINANZ to "Erbpachtzins"),
        "steuerberatung|steuerberater" to (AUSGABEN to "Steuerberatungskosten"),
        "rechtsanwalt|rechtsanwaelt|anwaltskanzlei" to (AUSGABEN to "Anwaltskosten"),
        "sperrmuell" to (AUSGABEN to "Sperrmüllentsorgung"),
        "zapfsaeule|zapfpunkt|\\bsuper e ?(5|10)\\b" to (AUSGABEN to "Fahrtkosten")
    )

    /** Gewerke und typische Artikel. Einzelne Treffer sagen wenig, darum gewinnt das Gewerk mit den meisten verschiedenen Begriffen. */
    internal val gewerke: List<Pair<Regex, Pair<String, String>>> = liste(
        "elektro(?!n|altger|gesetz|schrott|g\\b)|\\bn?ym j|mantelleitung|kabel(?!anschluss|tv|fernseh)|steckdose|lichtschalter|leuchte|\\blampe|sicherungskasten|verteilerkasten|\\bfi schutz" to (RENOVIERUNG to "Elektrik & Beleuchtung"),
        "sanitaer|klempner|wasserhahn|armatur|spuelkasten|waschbecken|waschtisch|\\bwc\\b|toilette|siphon|abfluss|rohrreinigung|rohrbruch" to (RENOVIERUNG to "Sanitär"),
        "badewanne|duschwanne|duschkabine|badezimmer|badsanierung" to (RENOVIERUNG to "Bad"),
        "heizungsbau|heizungsinstallation|heizung|heizkoerper|heizkessel|thermostat|brennwert|\\btherme\\b|umwaelzpumpe" to (RENOVIERUNG to "Heizung & Therme"),
        "wandfarbe|innenfarbe|dispersionsfarbe|tapete|tapezier|raufaser|\\bmaler|malerarbeit|farbroller|farbrolle|lackier|grundierung" to (RENOVIERUNG to "Streichen, Tapezieren"),
        "dachdeck|dachbau|dachziegel|dachrinne|fassade|fallrohr|ablaufrohr" to (RENOVIERUNG to "Dach & Fassade"),
        "fensterbau|fensterrahmen|\\bfenster\\b|haustuer|zimmertuer|innentuer|tuerschloss|schliesszylinder|laminat|parkett|vinylboden|bodenbelag|bodenleger|fussleiste|sockelleiste" to (RENOVIERUNG to "Fenster, Tür & Boden"),
        "daemmung|daemmplatte|mineralwolle|glaswolle|steinwolle|styropor|schallschutz" to (RENOVIERUNG to "Wärme- & Schalldämmung"),
        "gartenbau|landschaftsbau|pflasterstein|pflasterarbeit|\\bzaun|carport" to (RENOVIERUNG to "Außenanlagen"),
        "balkon|terrasse|markise" to (RENOVIERUNG to "Balkon & Terasse"),
        "trockenbau|gipskarton|rigips" to (RENOVIERUNG to "Innenbereich"),
        "einbaukueche|kuechenzeile|geschirrspueler|kuehlschrank|backofen|waschmaschine" to (RENOVIERUNG to "Ausstattung")
    )
    private val baumarkt = Regex("""\b(bauhaus|obi|hornbach|toom|hagebau|hagebaumarkt|hellweg)\b|baumarkt|baustoff""")

    /** Baumärkte verkaufen alles, der Name allein sagt nichts über das Gewerk. */
    fun istBaumarkt(aussteller: String): Boolean = baumarkt.containsMatchIn(norm(aussteller))

    /** Haupt- und Unterkategorie; die Unterkategorie ist leer, wenn mehrere Gewerke gleich gut passen. */
    fun vorschlag(zeilen: List<String>, aussteller: String): Pair<String, String>? {
        val text = norm(zeilen.joinToString(" "))
        val klar = stichworte.filter { (form, _) -> form.containsMatchIn(text) }.map { it.second }.distinct()
        if (klar.isNotEmpty()) return klar.singleOrNull()
        val name = norm(aussteller)
        val punkte = gewerke.map { (form, kategorie) ->
            kategorie to form.findAll(text).map { it.value }.distinct().count() + if (form.containsMatchIn(name)) 1 else 0
        }.filter { it.second > 0 }
        val beste = punkte.filter { it.second == punkte.maxOf { p -> p.second } }.map { it.first }
        return beste.singleOrNull() ?: if (beste.isNotEmpty() || istBaumarkt(aussteller)) RENOVIERUNG to "" else null
    }
}
