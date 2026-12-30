package com.example.assistent.regeln

import com.example.app.belege.BelegText
import java.time.LocalDate

/** Was nach Ansicht der KI geschehen soll. */
enum class Tun(val titel: String) { ZUORDNEN("zuordnen"), VERBINDEN("mit einem Beleg verbinden"), UMBUCHUNG("Umbuchung"), PRIVAT("privat"), FERTIG("erledigt"), LOESCHEN("löschen") }

/** Die Hilfe einer KI beim Verstehen eines Auftrags. [angaben]: je unbekanntem Wort (wie [BelegText.norm] es schreibt), was sie dazu sagt. */
data class Deutungshilfe(val tun: Tun?, val angaben: Map<String, String>, /** Davon wirkliche Kategorien. */ val kategorien: Map<String, String>)

/**
 * Lässt eine KI einen frei formulierten Auftrag einordnen. Sie nennt nur die Tätigkeit und ordnet unbekannte Wörter Kategorien zu. Welcher Beleg oder
 * welche Buchung, welche Immobilie und welcher Händler gemeint sind, liest [AuftragVerstehen] selbst, und geändert wird erst nach der Bestätigung.
 */
object AuftragDeuten {
    private val frageform = Regex("^(was|wer|wen|wem|welche[mnrs]?|wie|wieviel|wo|wann|warum|wozu|zeige?|gibt|sind|ist|hat|habe|haben|hast|suche?|finde|darf|duerfen|muss|muessen|soll|sollte|kann ich|koennen|brauche)\\b")
    private val bitte = Regex("^(kannst|koenntest|wuerdest|magst) du\\b")
    /** „Das ist nicht privat“ darf nie zum Gegenteil werden. */
    private val verneint = Regex("\\b(nicht|kein\\w*|nie|niemals|weder|ohne)\\b")
    /** Spricht von dem, was gerade offen ist. „Rechnung Klempner vom Mai“ ist dagegen eine Suche. */
    private val zeigt = Regex("\\b(das|dies\\w*|ihn|sie|es|hier|da|dazu|(der|die|den|dem) (beleg|rechnung|quittung|buchung|zahlung|abbuchung|lastschrift))\\b")

    internal fun istFrage(norm: String) = frageform.containsMatchIn(norm)
    fun verneint(text: String) = verneint.containsMatchIn(BelegText.norm(text))

    /** Ob [text], den die festen Regeln nicht als Auftrag erkennen, einer zum offenen Beleg oder zur offenen Buchung sein könnte. */
    fun moeglich(text: String, heute: LocalDate, buch: Woerterbuch): Boolean {
        val norm = BelegText.norm(text)
        return zeigt.containsMatchIn(norm) && !verneint.containsMatchIn(norm) && norm.split(' ').size >= 3 && !istFrage(norm) && (!text.trimEnd().endsWith("?") || bitte.containsMatchIn(norm)) &&
            FrageVerstehen.verstehen(text, heute, buch).thema == Thema.SUCHE
    }

    internal fun auftrag(text: String, woerter: List<String>, kategorien: List<String>) = """
Du hilfst der App eines Vermieters, einen Auftrag zu verstehen. Führe ihn nicht aus. Antworte nur mit JSON in einer Zeile.

Kategorien: ${kategorien.joinToString("; ")}

"woerter": Gib für jedes unbekannte Wort genau eines an:
- eine Kategorie, genau so geschrieben wie in der Liste, wenn das Wort dazu gehört
- NAME, wenn es eine Person oder Firma ist oder nichts passt
- EGAL, wenn es für den Auftrag unwichtig ist

"tun": Was soll mit dem Beleg oder der Zahlung geschehen? Genau eines davon:
ZUORDNEN: zu einem Haus, einer Wohnung oder einer Kategorie eintragen
VERBINDEN: Zahlung und Rechnung zusammenbringen
PRIVAT: ein privater Einkauf oder etwas anderes ohne Bezug zur Vermietung
UMBUCHUNG: kein Einkauf, das Geld liegt jetzt auf einem anderen eigenen Konto
FERTIG: ist geprüft oder erledigt
LOESCHEN: soll weg
FRAGE: Der Vermieter will nichts ändern, sondern etwas wissen oder finden
UNKLAR: nichts davon

Beispiel
Auftrag: Pack das bitte zum Gärtner ins Haus Nord
Unbekannte Wörter: Pack, Gärtner
{"woerter":{"Pack":"EGAL","Gärtner":"Gartenpflege"},"tun":"ZUORDNEN"}
Auftrag: Das war die Hecke in Haus Nord
Unbekannte Wörter: Hecke
{"woerter":{"Hecke":"Gartenpflege"},"tun":"ZUORDNEN"}
Auftrag: Das ist mein eigenes Auto
Unbekannte Wörter: Auto
{"woerter":{"Auto":"EGAL"},"tun":"PRIVAT"}
Auftrag: Das liegt jetzt auf dem Tagesgeldkonto
Unbekannte Wörter: liegt, Tagesgeldkonto
{"woerter":{"liegt":"EGAL","Tagesgeldkonto":"EGAL"},"tun":"UMBUCHUNG"}
Auftrag: Da passt alles
Unbekannte Wörter: keine
{"woerter":{},"tun":"FERTIG"}

Auftrag: ${text.replace('\n', ' ')}
Unbekannte Wörter: ${woerter.joinToString(", ").ifEmpty { "keine" }}
""".trim()

    /** Der Auftrag, wie ihn die festen Regeln mit Hilfe der KI verstehen. Null, wenn sie nichts Brauchbares beigetragen hat. */
    fun uebernehmen(antwort: String, text: String, heute: LocalDate, buch: Woerterbuch, buchungOffen: Boolean, einzeln: Boolean): Auftrag? {
        if (verneint(text)) return null
        val (angaben, tun) = FrageDeuten.angaben(antwort, FrageDeuten.woerter(text, heute, buch, buchungOffen, true), "tun")
        // Kleine Modelle schreiben zum Wort manchmal die Tätigkeit: „gekauft“ als PRIVAT. Das Wort sagt dann nichts Weiteres.
        val norm = angaben.entries.associate { (wort, angabe) -> BelegText.norm(wort) to if (angabe == tun) "EGAL" else angabe }
        val hilfe = Deutungshilfe(Tun.entries.firstOrNull { it.name == tun }, norm, norm.mapNotNull { (wort, angabe) -> FrageDeuten.kategorie(angabe, buch)?.let { wort to it } }.toMap())
        return AuftragVerstehen.verstehen(text, heute, buch, buchungOffen, hilfe, einzeln)?.takeUnless { it.unbekannt }
    }
}
