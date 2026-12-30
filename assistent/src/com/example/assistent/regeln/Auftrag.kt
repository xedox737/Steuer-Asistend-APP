package com.example.assistent.regeln

import com.example.app.belege.BelegText
import java.time.LocalDate

/** Ein Auftrag, etwas an Belegen zu ändern. Welche Belege gemeint sind, sagen [haendler], [alle] oder der gerade offene Beleg. */
data class Auftrag(val ziel: Belegziel = Belegziel(), /** Gleich heißende Wohnungen gibt es in mehreren Häusern. */ val einheiten: Set<String> = emptySet(),
    val haendler: Set<String> = emptySet(), /** Es geht um Bankbuchungen, nicht um Belege. */ val bank: Boolean = false, val art: Buchungsart? = null, val zeitraum: Zeitraum? = null, val alle: Boolean = false, /** Rückfrage oder Absage; dann gibt es keinen Vorschlag. */ val absage: String = "",
    /** Die Absage liegt nur an unbekannten Wörtern; dabei könnte eine KI helfen. */ val unbekannt: Boolean = false, /** Was eine KI beigetragen hat, zum Anzeigen. */ val gedeutet: List<String> = emptyList())

/** Erkennt Aufträge ohne KI. Ein unbekanntes Wort führt zur Rückfrage, nie zu einer Vermutung. */
object AuftragVerstehen {
    private val zuordnen = Regex("\\bordne\\b|\\b(zu|ein)(zu)?ordnen\\b|\\bzu(zu)?weisen\\b|\\bweise\\b.*\\bzu\\b|\\bgehoer(t|en) zu[mr]?\\b")
    private val eintragen = Regex("\\btrage?\\b.*\\bein\\b|\\beintragen\\b|\\bsortiere?\\b.*\\bein\\b|\\b(schreibe?|packe?|buche?)\\b.*\\b(auf|zu[mr]?|ins?|bei|beim)\\b")
    private val vorschlagen = Regex("\\bvorschla(g|ege)\\b|\\bschlage?\\b.*\\bvor\\b")
    private val setzen = Regex("\\b(setze?|aender[en]|aendern|stelle?)\\b.*\\b(kategorie|immobilie|wohnung|status)\\b")
    private val fertig = Regex("\\bmache?\\b.*\\bfertig\\b|\\bfertig (machen|stellen)\\b|\\bbestaetigen?\\b|\\babschliessen\\b|\\bschliesse?\\b.*\\bab\\b|\\bals geprueft\\b")
    private val abhaken = Regex("\\bhake?\\b.*\\bab\\b|\\babhaken\\b|\\bals erledigt\\b")
    private val loeschen = Regex("^(bitte )?(loesche?|entferne?)\\b|\\bbelege?\\b.*\\bloeschen\\b")
    private val bank = Regex("\\b(bank)?buchung(en)?\\b|\\bueberweisung(en)?\\b|\\bzahlung(en)?\\b|\\bumsaetze?\\b|\\babbuchung(en)?\\b|\\blastschrift(en)?\\b")
    private val beleg = Regex("\\bbelege?n?\\b|\\brechnung")
    private val privat = Regex("\\b(als|ist|sind) (eine? )?privat|\\bignoriere?n?\\b")
    private val umbuchung = Regex("\\b(als|ist|sind) (eine? )?umbuchung")
    private val verbinden = Regex("\\bverbinden?\\b|\\bverknuepfen?\\b")
    private val mehrereBuchungen = Regex("\\b(bank)?buchungen\\b|\\bueberweisungen\\b|\\babbuchungen\\b|\\blastschriften\\b|\\bzahlungen\\b|\\bumsaetze\\b|\\balle[ns]?\\b|\\bvorschlaege\\b")
    private val mehrere = Regex("\\bbelege[n]?\\b|\\brechnungen\\b|\\balle[ns]?\\b|\\bvorschlaege\\b")
    private val woerter = ("ordne ordnen zuordnen zuzuordnen einordnen einzuordnen zuweisen zuzuweisen weise gehoert gehoeren vorschlag vorschlaege schlag schlage vor setz setze aender aendere aendern stell stelle " +
        "trag trage eintragen sortier sortiere schreib schreibe pack packe buch buche hak hake abhaken mach mache machen fertig bestaetige bestaetigen abschliessen schliess schliesse ab geprueft pruefen kategorie unterkategorie status zuordnung ohne ihn ihm ihr sie danach dann markiere markieren markier ignoriere ignorieren ignorier privat private privates umbuchung umbuchungen verbinde verbinden verknuepfe verknuepfen ist sind als abbuchung abbuchungen lastschrift lastschriften bankbuchung bankbuchungen ueberweisung ueberweisungen umsatz umsaetze erledigt diese dies passende passenden passend ein einen").split(' ').toSet()
    private val wort = Regex("[\\p{L}\\p{N}]+")

    /** Null: Das ist eine Frage, kein Auftrag. [buchungOffen]: Ohne nähere Angabe ist die offene Buchung gemeint. [hilfe] kommt von einer KI, [einzeln]: Ein Beleg oder eine Buchung ist offen. */
    fun verstehen(text: String, heute: LocalDate, namen: Woerterbuch, buchungOffen: Boolean = false, hilfe: Deutungshilfe? = null, einzeln: Boolean = false): Auftrag? {
        val norm = BelegText.norm(text)
        if (loeschen.containsMatchIn(norm)) return Auftrag(absage = LOESCHEN_NICHT)
        // „Welche Buchungen sind als privat markiert?“ ist kein Auftrag.
        val fragt = AuftragDeuten.istFrage(norm)
        val geregelt = if (fragt) null else when {
            privat.containsMatchIn(norm) -> Buchungsart.PRIVAT
            umbuchung.containsMatchIn(norm) -> Buchungsart.UMBUCHUNG
            verbinden.containsMatchIn(norm) -> Buchungsart.BELEG
            else -> null
        }
        val fertigGeregelt = fertig.containsMatchIn(norm) || !fragt && abhaken.containsMatchIn(norm)
        // Was die festen Regeln verstehen, überstimmt keine KI.
        val tun = if (geregelt != null || fertigGeregelt || !fragt && eintragen.containsMatchIn(norm) || listOf(zuordnen, vorschlagen, setzen).any { it.containsMatchIn(norm) }) null else hilfe?.tun ?: return null
        if (tun == Tun.LOESCHEN) return Auftrag(absage = LOESCHEN_NICHT)
        val art = geregelt ?: when (tun) { Tun.PRIVAT -> Buchungsart.PRIVAT; Tun.UMBUCHUNG -> Buchungsart.UMBUCHUNG; Tun.VERBINDEN -> Buchungsart.BELEG; else -> null }
        val umBank = art != null || !beleg.containsMatchIn(norm) && (buchungOffen || bank.containsMatchIn(norm))
        // Zahlungspartner stehen nicht unter den Händlern, solange es keinen Beleg gibt.
        val buch = if (umBank) namen.copy(haendler = namen.haendler + namen.namen) else namen

        // Tätigkeitswörter zuerst weg, sonst fände „stelle“ den Stellplatz.
        val rest = ohneTaetigkeit(text)
        val frage = FrageVerstehen.verstehen(rest, heute, buch, Thema.AUSGABEN)
        val alle = (if (umBank) mehrereBuchungen else mehrere).containsMatchIn(norm)
        val fremd = wort.findAll(rest).map { it.value }.filter { BelegText.norm(it) in frage.suchwoerter }.toList()
        // In einer Liste schränkt „vom Klempner“ ein, welche Belege gemeint sind; dort darf nichts wegfallen oder zum Ziel werden.
        val genannt = einzeln && !alle || frage.haendler.isNotEmpty()
        val grossgeschrieben = fremd.any { it.first().isUpperCase() }
        val zugeordnet = if (hilfe == null || !genannt) emptyMap() else fremd.filter { !grossgeschrieben || it.first().isUpperCase() }.mapNotNull { wort -> hilfe.kategorien[BelegText.norm(wort)]?.let { wort to it } }.toMap()
        val erstes = wort.find(text)?.value
        val unwichtig = if (hilfe == null) emptyList() else fremd.filter { wort ->
            val klein = wort.first().isLowerCase() || wort == erstes
            val angabe = hilfe.angaben[BelegText.norm(wort)]
            // „Das stimmt so“: Lässt die KI ein kleines Wort aus, zählt es nur dann nicht, wenn es kein Ziel nennen kann.
            wort !in zugeordnet && if (angabe == "EGAL") klein || einzeln && !alle else wort.first().isLowerCase() && einzeln && !alle && (grossgeschrieben || angabe == null && tun != null && tun != Tun.ZUORDNEN)
        }
        val unbekannt = fremd.filterNot { it in zugeordnet || it in unwichtig }
        if (unbekannt.isNotEmpty()) return Auftrag(unbekannt = true, absage = "„${unbekannt.joinToString(" ")}“ kenne ich nicht. Nenne ${if (umBank) "einen Zahlungspartner" else "einen Händler"}, eine Immobilie, eine Wohnung oder eine Kategorie so, wie sie in der App steht.")
        if (frage.immobilien.size > 1) return Auftrag(absage = "Du hast mehrere Immobilien genannt. Bitte nenne nur eine.")

        val paare = buch.kategorien.flatMap { (haupt, unter) -> unter.map { haupt to it } + (haupt to "") }.filter { (haupt, unter) -> unter.ifEmpty { haupt } in frage.kategorien }
        val genau = paare.filter { BelegText.enthaelt(norm, BelegText.norm(it.second.ifEmpty { it.first })) }
        val ausRegeln = genau.maxByOrNull { it.second.length + it.first.length }?.takeIf { wahl -> genau.count { it.second == wahl.second } == 1 } ?: paare.singleOrNull()
        // Nennt der Text ein Ziel, heißt „fertig“ von der KI nur zuordnen: Bestätigt wird nie nebenbei.
        val erledigen = fertigGeregelt || tun == Tun.FERTIG && zugeordnet.isEmpty() && frage.kategorien.isEmpty() && frage.immobilien.isEmpty() && frage.einheiten.isEmpty()
        if (ausRegeln == null && frage.kategorien.isNotEmpty()) return Auftrag(absage = paare.map { it.second.ifEmpty { it.first } }.distinct().let { namen ->
            if (namen.isEmpty()) "Diese Kategorie gibt es in der App nicht. Bitte nenne eine andere." else "Dazu passen mehrere Kategorien: ${namen.take(4).joinToString(", ")}${if (namen.size > 4) " und ${namen.size - 4} weitere" else ""}. Bitte nenne eine genau." })
        // Privates und Umbuchungen brauchen keine Kategorie, ein verbundener Beleg bringt seine mit.
        // Nennt der Nutzer selbst eine Kategorie, gilt seine: „Die Zahlung an Meier gehört zum Winterdienst“.
        val gewaehlt = if (art != null || ausRegeln != null) emptySet() else zugeordnet.values.toSet()
        val ausKi = gewaehlt.map { name -> buch.kategorien.flatMap { (haupt, unter) -> unter.filter { it == name }.map { haupt to it } }.singleOrNull() }
        if (gewaehlt.isNotEmpty() && ausKi.any { it == null }) return Auftrag(unbekannt = true, absage = "Diese Kategorie gibt es in der App nicht eindeutig.")
        if (gewaehlt.isNotEmpty() && ausKi.distinct().size > 1) return Auftrag(absage = "Dazu passen mehrere Kategorien: ${gewaehlt.joinToString(", ")}. Bitte nenne eine genau.")
        val kategorie = ausRegeln ?: ausKi.singleOrNull()
        val gedeutet = listOfNotNull((if (tun == Tun.FERTIG && !erledigen) Tun.ZUORDNEN else tun)?.let { "Auftrag: ${it.titel}" }) + (if (art != null) emptyList() else zugeordnet.map { (wort, name) -> if (ausRegeln != null) "„$wort“ nicht beachtet" else "„$wort“ als $name" }) + unwichtig.map { "„$it“ nicht beachtet" }
        // Fiel das Einzige weg, was ein Ziel sein könnte („Ordne den Beleg Raumschiff zu“), bleibt es bei der Rückfrage.
        if (art == null && !erledigen && kategorie == null && frage.immobilien.isEmpty() && frage.einheiten.isEmpty() && unwichtig.any { it.first().isUpperCase() && it != erstes }) return Auftrag(unbekannt = true, absage = "Dafür fehlt mir ein Ziel.")
        return Auftrag(Belegziel(frage.immobilien.singleOrNull(), frage.einheiten.singleOrNull(), kategorie, erledigen), frage.einheiten, frage.haendler, umBank, art,
            FrageVerstehen.verstehen(rest, heute, buch, Thema.OHNE_ZUORDNUNG).zeitraum, alle, gedeutet = gedeutet)
    }

    internal fun ohneTaetigkeit(text: String) = wort.replace(text) { if (BelegText.norm(it.value) in woerter) " " else it.value }
    private const val LOESCHEN_NICHT = "Löschen übernehme ich nicht. Das machst du am Beleg oder an der Buchung selbst."
}
