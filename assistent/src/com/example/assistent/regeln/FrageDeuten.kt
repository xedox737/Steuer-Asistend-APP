package com.example.assistent.regeln

import com.example.app.belege.BelegText
import java.time.LocalDate

/** Eine Frage, bei der eine KI geholfen hat. [gedeutet] zeigt, was sie aus einzelnen Wörtern gemacht hat. */
data class Deutung(val frage: Frage, val gedeutet: List<String>)

/** [auftrag] geht unverändert an die Cloud-KI, [frage] ist der Teil daraus, der von dieser Frage abhängt. [woerter] lassen sich noch verdecken (true: ist verdeckt). */
data class Vorschau(val auftrag: String, val frage: String, val ersetzt: Boolean, val woerter: Map<String, Boolean>)

/**
 * Lässt eine KI die Wörter einordnen, die die festen Regeln nicht kennen, und das Thema nennen. Zeitraum, Immobilie, Suche und Summe
 * bleiben bei der App. Von der Antwort zählt nur, was es wirklich gibt: bekannte Themen und vorhandene Kategorien.
 */
object FrageDeuten {
    private const val LAENGSTE_FRAGE = 300
    private const val KATEGORIEN_ZEICHEN = 3_200
    private val summen = setOf(Thema.AUSGABEN, Thema.EINNAHMEN, Thema.CASHFLOW, Thema.KREDITRATEN)
    private val nachschlagen = Regex("\\b(darf|duerfen|umlegen|umgelegt|umlagefaehig|absetzen|absetzbar|wo)\\b")
    private val paar = Regex("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"")
    private val token = Regex("[\\p{L}\\p{N}]+")

    /** Wörter der Frage, die weder Zeit, Name noch Kategorie sind, so geschrieben wie in der Frage. */
    private fun offen(text: String, heute: LocalDate, buch: Woerterbuch): List<String> {
        val geschrieben = token.findAll(text).associate { BelegText.norm(it.value) to it.value }
        // Eine Suche hält jedes Wort für ein Suchwort; als Ausgabe gelesen bleiben nur die unbekannten.
        val regel = FrageVerstehen.verstehen(text, heute, buch).let { if (it.thema == Thema.SUCHE) FrageVerstehen.verstehen(text, heute, buch, Thema.AUSGABEN) else it }
        return regel.suchwoerter.map { geschrieben[it] ?: it }.take(8)
    }

    /** Laufende Kosten und alles, was schon benutzt wird. Mit der vollen Liste verwechselt ein kleines Modell mehr, als sie nützt. */
    private fun kategorien(buch: Woerterbuch): List<String> {
        var platz = KATEGORIEN_ZEICHEN
        return (FrageVerstehen.laufendeKosten.flatMap { buch.kategorien[it].orEmpty() } + buch.weitereKategorien).filter { it.isNotBlank() && '"' !in it && !it.startsWith("Sonstig") }.distinctBy(BelegText::norm).sorted().takeWhile { platz -= it.length + 2; platz >= 0 }
    }

    /**
     * Der Auftrag an die KI auf dem Gerät oder null, wenn eine KI nichts beitragen kann. Er enthält die Frage und Kategorienamen, sonst nichts
     * aus dem Bestand. Für eine Cloud-KI gilt nur [vorschau].
     */
    fun auftrag(text: String, heute: LocalDate, buch: Woerterbuch): String? {
        val woerter = offen(text, heute, buch).ifEmpty { return null }
        return if (text.length > LAENGSTE_FRAGE) null else auftrag(text, woerter, kategorien(buch))
    }

    /** Dasselbe für einen frei formulierten Auftrag. Er braucht die KI auch ohne unbekannte Wörter: „Das kann aufs Haus A“. */
    fun auftragFuerAuftrag(text: String, heute: LocalDate, buch: Woerterbuch, buchungOffen: Boolean): String? =
        if (text.length > LAENGSTE_FRAGE || AuftragDeuten.verneint(text)) null else AuftragDeuten.auftrag(text, woerter(text, heute, buch, buchungOffen, true), kategorien(buch))

    /** Die Wörter, nach denen die KI gefragt wird. */
    internal fun woerter(text: String, heute: LocalDate, buch: Woerterbuch, buchungOffen: Boolean, istAuftrag: Boolean): List<String> =
        if (istAuftrag) offen(AuftragVerstehen.ohneTaetigkeit(text), heute, if (buchungOffen) buch.copy(haendler = buch.haendler + buch.namen) else buch) else offen(text, heute, buch)

    /** Was an eine Cloud-KI ginge: Bekannte Namen und Nummern sind ersetzt, ebenso die in [verdeckt] genannten Wörter. Eigene Kategorienamen bleiben hier. */
    fun vorschau(text: String, heute: LocalDate, buch: Woerterbuch, verdeckt: Set<String> = emptySet(), istAuftrag: Boolean = false, buchungOffen: Boolean = false): Vorschau? {
        val woerter = woerter(text, heute, buch, buchungOffen, istAuftrag)
        if (text.length > LAENGSTE_FRAGE || woerter.isEmpty() && !istAuftrag) return null
        val von = Platzhalter.ersetzen(text, buch); val alles = Platzhalter.ersetzen(text, buch, verdeckt.mapTo(mutableSetOf(), BelegText::norm))
        val bleiben = woerter.filter { BelegText.norm(it) !in alles.verdeckt }
        val namen = kategorien(buch.copy(weitereKategorien = emptySet()))
        return Vorschau(if (istAuftrag) AuftragDeuten.auftrag(alles.text, bleiben, namen) else auftrag(alles.text, bleiben, namen), alles.text.replace('\n', ' '), alles.verdeckt.isNotEmpty(),
            woerter.filter { BelegText.norm(it) !in von.verdeckt }.associateWith { it !in bleiben })
    }

    private fun auftrag(text: String, woerter: List<String>, kategorien: List<String>) = """
Du hilfst der App eines Vermieters, eine Frage zu verstehen. Beantworte die Frage nicht. Antworte nur mit JSON in einer Zeile.

Kategorien: ${kategorien.joinToString("; ")}

"woerter": Gib für jedes unbekannte Wort genau eines an:
- eine Kategorie, genau so geschrieben wie in der Liste, wenn das Wort dazu gehört
- NAME, wenn es eine Person oder Firma ist oder nichts passt
- EGAL, wenn es für die Suche unwichtig ist

"thema": Worum geht es? Genau eines davon:
AUSGABEN: Kosten, die der Vermieter bezahlt hat
EINNAHMEN: Geld, das der Vermieter bekommen hat
CASHFLOW: was am Ende übrig bleibt
KREDITRATEN: Raten für Darlehen
OFFENE_MIETEN: wer noch Geld schuldet
FEHLENDE_RECHNUNGEN: welche Rechnung oder welcher Beleg fehlt
ANSTEHENDES: Aufgaben und Termine
SUCHE: etwas finden oder nachlesen, auch „darf ich“ und „wo ist“
UNKLAR: hat nichts mit Immobilien zu tun

Beispiel
Frage: Was hat mich der Gärtner Meier gekostet?
Unbekannte Wörter: Gärtner, Meier
{"woerter":{"Gärtner":"Gartenpflege","Meier":"NAME"},"thema":"AUSGABEN"}

Frage: ${text.replace('\n', ' ')}
Unbekannte Wörter: ${woerter.joinToString(", ").ifEmpty { "keine" }}
""".trim()

    /** Je Wort, was die KI dazu geschrieben hat, und ihre Angabe zu [feld]. */
    internal fun angaben(antwort: String, woerter: List<String>, feld: String): Pair<Map<String, String>, String?> {
        val paare = paar.findAll(antwort).map { BelegText.norm(it.groupValues[1]) to it.groupValues[2].trim() }.toList()
        // Kleine Modelle schreiben manchmal ein anderes Wort hin als gefragt; dann zählt die Reihenfolge.
        val eintraege = paare.filter { it.first != "thema" && it.first != "tun" }
        return woerter.mapIndexedNotNull { stelle, wort ->
            (eintraege.firstOrNull { it.first == BelegText.norm(wort) } ?: eintraege.getOrNull(stelle)?.takeIf { eintraege.size == woerter.size })?.let { wort to it.second }
        }.toMap() to paare.lastOrNull { it.first == feld }?.second
    }

    /** Die vorhandene Kategorie zu einer Angabe. „Streichen“ für „Streichen, Tapezieren“ gilt, solange nur eine Kategorie so beginnt. */
    internal fun kategorie(angabe: String, buch: Woerterbuch): String? {
        val namen = kategorien(buch).associateBy { BelegText.norm(it) }; val norm = BelegText.norm(angabe)
        return namen[norm] ?: namen.filterKeys { norm.length > 3 && it.startsWith("$norm ") }.values.singleOrNull()
    }

    /** Null, wenn die KI nichts Brauchbares beigetragen hat. Dann bleibt es bei der Antwort ohne sie. */
    fun uebernehmen(antwort: String, text: String, heute: LocalDate, buch: Woerterbuch): Deutung? {
        val woerter = offen(text, heute, buch)
        val (angaben, genanntesThema) = angaben(antwort, woerter, "thema")
        if (genanntesThema == "UNKLAR") return null
        val regel = FrageVerstehen.verstehen(text, heute, buch)
        // Wer Hauptwörter groß schreibt, meint mit einem kleinen Wort nie eine Kategorie.
        val grossgeschrieben = woerter.any { it.first().isUpperCase() }
        val zuordnung = woerter.mapNotNull { wort ->
            angaben[wort]?.let { kategorie(it, buch) }?.takeIf { !grossgeschrieben || wort.first().isUpperCase() }?.let { wort to it }
        }.toMap()

        val gemeldet = Thema.entries.firstOrNull { it.name == genanntesThema }
        val thema = when {
            regel.thema == Thema.AUSGABEN -> gemeldet?.takeIf { it in summen || it == Thema.OFFENE_MIETEN && zuordnung.isEmpty() } ?: regel.thema
            regel.thema != Thema.SUCHE -> regel.thema
            nachschlagen.containsMatchIn(BelegText.norm(text)) -> Thema.SUCHE
            // Termine und Mieten kennen keine Kategorien; die Zuordnung ginge verloren.
            zuordnung.isNotEmpty() && gemeldet !in summen -> Thema.SUCHE
            else -> gemeldet ?: Thema.SUCHE
        }
        val basis = FrageVerstehen.verstehen(text, heute, buch, thema)
        val egal = woerter.filter { wort ->
            val angabe = angaben[wort]
            // Ein Hauptwort darf eine Summe nie still größer machen: „Raumschiff“ bleibt gesucht, auch wenn die KI es für unwichtig hält.
            wort !in zuordnung && (angabe == "EGAL" || Thema.entries.any { it.name == angabe }) && (basis.thema !in summen || wort.first().isLowerCase() || basis.thema == Thema.CASHFLOW)
        }
        val erledigt = (zuordnung.keys + egal).map(BelegText::norm).toSet()
        val frage = basis.copy(kategorien = basis.kategorien + zuordnung.values, suchwoerter = basis.suchwoerter.filterNot { it in erledigt })
        if (frage == regel) return null
        val unbeachtet = when (basis.thema) {
            in summen -> egal
            Thema.SUCHE -> emptyList()
            // Diese Themen suchen nicht nach Wörtern; ein genannter Name soll nicht unbemerkt wegfallen.
            else -> woerter.filter { it.first().isUpperCase() }
        }
        return Deutung(frage, zuordnung.map { (wort, kategorie) -> "„$wort“ als $kategorie" } + unbeachtet.map { "„$it“ nicht beachtet" })
    }
}
