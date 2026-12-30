package com.example.app.assistent

import com.example.app.belege.BelegText
import java.time.LocalDate

/** Ein Auftrag, etwas an Belegen zu ändern. Welche Belege gemeint sind, sagen [haendler], [alle] oder der gerade offene Beleg. */
data class Auftrag(val ziel: Belegziel = Belegziel(), /** Gleich heißende Wohnungen gibt es in mehreren Häusern. */ val einheiten: Set<String> = emptySet(),
    val haendler: Set<String> = emptySet(), /** Es geht um Bankbuchungen, nicht um Belege. */ val bank: Boolean = false, val art: Buchungsart? = null, val zeitraum: Zeitraum? = null, val alle: Boolean = false, /** Rückfrage oder Absage; dann gibt es keinen Vorschlag. */ val absage: String = "")

/** Erkennt Aufträge ohne KI. Ein unbekanntes Wort führt zur Rückfrage, nie zu einer Vermutung. */
object AuftragVerstehen {
    private val zuordnen = Regex("\\bordne\\b|\\b(zu|ein)(zu)?ordnen\\b|\\bzu(zu)?weisen\\b|\\bweise\\b.*\\bzu\\b|\\bgehoer(t|en) zu[mr]?\\b")
    private val vorschlagen = Regex("\\bvorschla(g|ege)\\b|\\bschlage?\\b.*\\bvor\\b")
    private val setzen = Regex("\\b(setze?|aender[en]|aendern|stelle?)\\b.*\\b(kategorie|immobilie|wohnung|status)\\b")
    private val fertig = Regex("\\bmache?\\b.*\\bfertig\\b|\\bfertig (machen|stellen)\\b|\\bbestaetigen?\\b|\\babschliessen\\b|\\bschliesse?\\b.*\\bab\\b|\\bals geprueft\\b")
    private val loeschen = Regex("^(bitte )?(loesche?|entferne?)\\b|\\bbelege?\\b.*\\bloeschen\\b")
    private val bank = Regex("\\b(bank)?buchung(en)?\\b|\\bueberweisung(en)?\\b|\\bzahlung(en)?\\b|\\bumsaetze?\\b")
    private val beleg = Regex("\\bbelege?n?\\b|\\brechnung")
    // Als Frage („Welche Buchungen sind als privat markiert?“) ist das kein Auftrag.
    private val fragt = Regex("^(was|welche[rns]?|wie|wieviel|wo|wann|warum|zeige?|gibt|sind|ist|hat|habe|haben|suche?|finde)\\b")
    private val privat = Regex("\\b(als|ist|sind) (eine? )?privat|\\bignoriere?n?\\b")
    private val umbuchung = Regex("\\b(als|ist|sind) (eine? )?umbuchung")
    private val verbinden = Regex("\\bverbinden?\\b|\\bverknuepfen?\\b")
    private val mehrereBuchungen = Regex("\\b(bank)?buchungen\\b|\\bueberweisungen\\b|\\bzahlungen\\b|\\bumsaetze\\b|\\balle[ns]?\\b|\\bvorschlaege\\b")
    private val mehrere = Regex("\\bbelege[n]?\\b|\\brechnungen\\b|\\balle[ns]?\\b|\\bvorschlaege\\b")
    private val woerter = ("ordne ordnen zuordnen zuzuordnen einordnen einzuordnen zuweisen zuzuweisen weise gehoert gehoeren vorschlag vorschlaege schlag schlage vor setz setze aender aendere aendern stell stelle " +
        "mach mache machen fertig bestaetige bestaetigen abschliessen schliess schliesse ab geprueft pruefen kategorie unterkategorie status zuordnung ohne ihn ihm ihr sie danach dann markiere markieren markier ignoriere ignorieren ignorier privat private privates umbuchung umbuchungen verbinde verbinden verknuepfe verknuepfen ist sind als bankbuchung bankbuchungen ueberweisung ueberweisungen umsatz umsaetze erledigt diese dies passende passenden passend ein einen").split(' ').toSet()
    private val wort = Regex("[\\p{L}\\p{N}]+")

    /** Null: Das ist eine Frage, kein Auftrag. [buchungOffen]: Ohne nähere Angabe ist die offene Buchung gemeint. */
    fun verstehen(text: String, heute: LocalDate, namen: Woerterbuch, buchungOffen: Boolean = false): Auftrag? {
        val norm = BelegText.norm(text)
        if (loeschen.containsMatchIn(norm)) return Auftrag(absage = "Löschen übernehme ich nicht. Das machst du am Beleg oder an der Buchung selbst.")
        val art = if (fragt.containsMatchIn(norm)) null else when {
            privat.containsMatchIn(norm) -> Buchungsart.PRIVAT
            umbuchung.containsMatchIn(norm) -> Buchungsart.UMBUCHUNG
            verbinden.containsMatchIn(norm) -> Buchungsart.BELEG
            else -> null
        }
        val erledigen = fertig.containsMatchIn(norm) || Regex("\\bals erledigt\\b").containsMatchIn(norm) && !fragt.containsMatchIn(norm)
        if (art == null && !erledigen && listOf(zuordnen, vorschlagen, setzen).none { it.containsMatchIn(norm) }) return null
        val umBank = art != null || !beleg.containsMatchIn(norm) && (buchungOffen || bank.containsMatchIn(norm))
        // Zahlungspartner stehen nicht unter den Händlern, solange es keinen Beleg gibt.
        val buch = if (umBank) namen.copy(haendler = namen.haendler + namen.namen) else namen

        // Tätigkeitswörter zuerst weg, sonst fände „stelle“ den Stellplatz.
        val rest = wort.replace(text) { if (BelegText.norm(it.value) in woerter) " " else it.value }
        val frage = FrageVerstehen.verstehen(rest, heute, buch, Thema.AUSGABEN)
        val unbekannt = wort.findAll(rest).map { it.value }.filter { BelegText.norm(it) in frage.suchwoerter }.toList()
        if (unbekannt.isNotEmpty()) return Auftrag(absage = "„${unbekannt.joinToString(" ")}“ kenne ich nicht. Nenne ${if (umBank) "einen Zahlungspartner" else "einen Händler"}, eine Immobilie, eine Wohnung oder eine Kategorie so, wie sie in der App steht.")
        if (frage.immobilien.size > 1) return Auftrag(absage = "Du hast mehrere Immobilien genannt. Bitte nenne nur eine.")

        val paare = buch.kategorien.flatMap { (haupt, unter) -> unter.map { haupt to it } + (haupt to "") }.filter { (haupt, unter) -> unter.ifEmpty { haupt } in frage.kategorien }
        val genau = paare.filter { BelegText.enthaelt(norm, BelegText.norm(it.second.ifEmpty { it.first })) }
        val kategorie = genau.maxByOrNull { it.second.length + it.first.length }?.takeIf { wahl -> genau.count { it.second == wahl.second } == 1 } ?: paare.singleOrNull()
        if (kategorie == null && frage.kategorien.isNotEmpty()) return Auftrag(absage = paare.map { it.second.ifEmpty { it.first } }.distinct().let { namen ->
            if (namen.isEmpty()) "Diese Kategorie gibt es in der App nicht. Bitte nenne eine andere." else "Dazu passen mehrere Kategorien: ${namen.take(4).joinToString(", ")}${if (namen.size > 4) " und ${namen.size - 4} weitere" else ""}. Bitte nenne eine genau." })
        return Auftrag(Belegziel(frage.immobilien.singleOrNull(), frage.einheiten.singleOrNull(), kategorie, erledigen), frage.einheiten, frage.haendler, umBank, art,
            FrageVerstehen.verstehen(rest, heute, buch, Thema.OHNE_ZUORDNUNG).zeitraum, (if (umBank) mehrereBuchungen else mehrere).containsMatchIn(norm))
    }
}
