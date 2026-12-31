package com.example.assistent.regeln

import com.example.app.belege.Belegzuordnung
import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.app.belege.BelegOffen
import com.example.app.belege.BelegPruefung
import com.example.app.belege.BelegText
import com.example.app.gehirn.GehirnEintrag
import com.example.app.gehirn.Notiz
import com.example.app.gehirn.Vorwissen
import com.example.app.gehirn.Wiederkehrend
import com.example.app.gehirn.WiederkehrendStand
import com.example.app.uebersicht.Zahlung
import com.example.app.uebersicht.Zahlungsart
import com.example.data.BankTransaction
import com.example.data.Receipt
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

data class OffeneMiete(val name: String, val propertyId: String, val unitId: String, val monat: YearMonth, val fehlt: Double, val soll: Double, val ist: Double)
data class Termin(val titel: String, val datum: LocalDate?, val propertyId: String)
/** [text] ist der erkannte Wortlaut, [ausBeleg]: Es ist das Original eines Belegs. */
data class Dokument(val titel: String, val propertyId: String, val datum: String, val id: String = "", val unitId: String = "", val typ: String = "", val text: String = "", val ausBeleg: Boolean = false)

/** Lesender Zugang zum Bestand, ein fester Stand je Frage. Der Assistent kennt weder Datenbank noch Oberfläche und kann hierüber nichts ändern. */
interface AssistentDaten {
    val heute: LocalDate
    suspend fun woerterbuch(): Woerterbuch
    /** Dieselben Zahlungen wie auf der Startseite. */
    suspend fun zahlungen(): List<Zahlung>
    suspend fun offeneMieten(monate: List<YearMonth>): List<OffeneMiete>
    suspend fun wiederkehrend(): List<Wiederkehrend>
    suspend fun aufgaben(): List<Termin>
    /** Nummern aller Aufgaben, auch der erledigten. */
    suspend fun aufgabenIds(): Set<String>
    suspend fun belege(): List<Receipt>
    suspend fun buchungen(): List<BankTransaction>
    /** Buchungen, zu denen noch ein Beleg oder eine Zuordnung fehlt. */
    suspend fun offeneBuchungen(): Int
    suspend fun dokumente(): List<Dokument>
    suspend fun notizen(): List<Notiz>
    suspend fun gelerntes(): List<GehirnEintrag>
    fun ohneImmobilie(beleg: Receipt): Boolean
    /** Was sich aus Gedächtnis, früheren Belegen, Anschriften und verbundener Buchung über den Beleg ableiten lässt. */
    suspend fun zuordnung(beleg: Receipt): Belegzuordnung
    fun konto(hauptkategorie: String, unterkategorie: String): String
    /** Dieselben Buchungen, die [offeneBuchungen] zählt. */
    fun istOffen(buchung: BankTransaction): Boolean
    /** Falsch, wenn der Nutzer die Aufgabe ausgeschaltet hat. */
    fun erlaubt(aufgabe: Aufgabe): Boolean = true
    suspend fun buchungswissen(buchung: BankTransaction): Buchungswissen
}

internal object AssistentText {
    private val format = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    fun tag(datum: String): String = runCatching { format.format(LocalDate.parse(datum)) }.getOrDefault("")
}

enum class Bereich { MIETEN, BELEGE, BANK, IMMOBILIEN, DOKUMENTE, GEDAECHTNIS }
sealed interface Ziel {
    data class Beleg(val id: Int) : Ziel
    data class Buchung(val id: String) : Ziel
    data class Dokument(val id: String) : Ziel
    data class Seite(val bereich: Bereich) : Ziel
}
enum class Zeilenart { BELEG, BUCHUNG, MIETE, REGELMAESSIG, AUFGABE, DOKUMENT, NOTIZ, GELERNTES, VORWISSEN, IMMOBILIE, HINWEIS }
data class Zeile(val art: Zeilenart, val titel: String, val untertitel: String = "", val betrag: Double? = null, val ziel: Ziel? = null)

/** [verstanden] zeigt, wonach wirklich gesucht wurde, damit ein Missverständnis auffällt. */
data class Antwort(val verstanden: String, val text: String, val zahl: Double? = null, val zeilen: List<Zeile> = emptyList(), val hinweise: List<Zeile> = emptyList(), val fuss: String = "",
    /** Es passt nur ein Teil der Wörter. */ val ungenau: Boolean = false, /** Antwort auf einen Auftrag; geändert ist damit noch nichts. */ val auftrag: Boolean = false, val vorschlaege: List<Belegvorschlag> = emptyList(), val buchungsvorschlaege: List<Buchungsvorschlag> = emptyList(), val fristvorschlaege: List<Fristvorschlag> = emptyList(),
    /** Ein passender Auftrag, den der Nutzer antippen kann. */ val weiter: String = "", /** Name der KI, die geholfen hat, die Frage zu verstehen. */ val mitKi: String = "")

/** Beantwortet Fragen aus dem Bestand. Alle Summen rechnet diese Klasse, auch wenn eine KI beim Verstehen hilft. */
class AssistentFragen(private val daten: AssistentDaten) : Aktion<AssistentFragen.Eingabe, Antwort> {
    /** [propertyId] ist die im Assistenten gewählte Immobilie. Nennt die Frage selbst eine, gilt die. */
    data class Eingabe(val text: String, val propertyId: String = "", /** Der Beleg, der gerade offen ist. */ val belegId: Int? = null, /** Oder die Bankbuchung. */ val buchungId: String? = null, /** Oder das Dokument. */ val dokumentId: String? = null)

    override val stufe = Gefahrenstufe.LESEN

    override suspend fun ausfuehren(eingabe: Eingabe): Antwort {
        if (nachFristen(eingabe)) return fristen(eingabe)
        verstanden(eingabe)?.let { return vorschlagenFuer(it, eingabe) }
        return beantworten(FrageVerstehen.verstehen(eingabe.text, daten.heute, daten.woerterbuch()).inAuswahl(eingabe))
    }

    private fun Frage.inAuswahl(eingabe: Eingabe) = if (eingabe.propertyId.isEmpty() || immobilien.isNotEmpty() || einheiten.isNotEmpty()) this else copy(immobilien = setOf(eingabe.propertyId))

    private fun nachFristen(eingabe: Eingabe) = FristenVerstehen.gemeint(eingabe.text, eingabe.dokumentId != null)
    private suspend fun verstanden(eingabe: Eingabe) = AuftragVerstehen.verstehen(eingabe.text, daten.heute, daten.woerterbuch(), eingabe.buchungId != null)
    private suspend fun vorschlagenFuer(auftrag: Auftrag, eingabe: Eingabe) = if (auftrag.bank && auftrag.absage.isEmpty()) buchungenVorschlagen(auftrag, eingabe) else vorschlagen(auftrag, eingabe)
    /** Ob die KI nach einem Auftrag gefragt wird statt nach einer Frage. */
    private suspend fun alsAuftrag(eingabe: Eingabe) = verstanden(eingabe) != null || (eingabe.belegId != null || eingabe.buchungId != null) && AuftragDeuten.moeglich(eingabe.text, daten.heute, daten.woerterbuch())

    /** Was eine KI klären soll, wenn [bisher] nichts oder nur ungefähr Passendes gefunden hat. Sonst null: Dann reichen die festen Regeln. */
    suspend fun auftrag(eingabe: Eingabe, bisher: Antwort): String? {
        val nichts = bisher.ungenau || bisher.zahl == null && bisher.zeilen.isEmpty()
        return when {
            // Der Text eines Dokuments geht an keine KI; Fristen erkennt die App selbst.
            nachFristen(eingabe) -> null
            alsAuftrag(eingabe) && !daten.erlaubt(if (verstanden(eingabe)?.bank ?: (eingabe.buchungId != null)) Aufgabe.BUCHUNGEN else Aufgabe.BELEGE) -> null
            // Eine Rückfrage wegen mehrerer Häuser oder Kategorien kann nur der Nutzer klären.
            bisher.auftrag -> if (verstanden(eingabe)?.unbekannt == true) FrageDeuten.auftragFuerAuftrag(eingabe.text, daten.heute, daten.woerterbuch(), eingabe.buchungId != null) else null
            // Auch wenn eine Suche nebenbei etwas gefunden hat: Der Text spricht vom offenen Beleg oder der offenen Buchung.
            alsAuftrag(eingabe) -> FrageDeuten.auftragFuerAuftrag(eingabe.text, daten.heute, daten.woerterbuch(), eingabe.buchungId != null)
            nichts -> FrageDeuten.auftrag(eingabe.text, daten.heute, daten.woerterbuch())
            else -> null
        }
    }

    suspend fun vorschau(eingabe: Eingabe, verdeckt: Set<String> = emptySet()): Vorschau? = FrageDeuten.vorschau(eingabe.text, daten.heute, daten.woerterbuch(), verdeckt, alsAuftrag(eingabe), eingabe.buchungId != null)

    /** Beantwortet die Frage so, wie die KI sie verstanden hat. Null, wenn ihre Antwort nicht weiterhilft. */
    suspend fun mitDeutung(eingabe: Eingabe, kiAntwort: String, name: String): Antwort? {
        if (alsAuftrag(eingabe)) {
            AuftragDeuten.uebernehmen(kiAntwort, eingabe.text, daten.heute, daten.woerterbuch(), eingabe.buchungId != null, eingabe.belegId != null || eingabe.buchungId != null)?.let { auftrag ->
                val antwort = vorschlagenFuer(auftrag, eingabe)
                return antwort.copy(mitKi = name, hinweise = antwort.hinweise + if (auftrag.gedeutet.isEmpty()) emptyList() else
                    listOf(Zeile(Zeilenart.HINWEIS, "So hat die KI den Auftrag verstanden", auftrag.gedeutet.joinToString(", "))))
            }
            if (verstanden(eingabe) != null) return null
        }
        val deutung = FrageDeuten.uebernehmen(kiAntwort, eingabe.text, daten.heute, daten.woerterbuch()) ?: return null
        val antwort = beantworten(deutung.frage.inAuswahl(eingabe))
        return antwort.copy(mitKi = name, hinweise = antwort.hinweise + if (deutung.gedeutet.isEmpty()) emptyList() else
            listOf(Zeile(Zeilenart.HINWEIS, "So hat die KI die Frage verstanden", deutung.gedeutet.joinToString(", "))))
    }

    suspend fun beantworten(frage: Frage): Antwort = when (frage.thema) {
        Thema.AUSGABEN, Thema.EINNAHMEN, Thema.KREDITRATEN -> summe(frage)
        Thema.CASHFLOW -> cashflow(frage)
        Thema.OFFENE_MIETEN -> mieten(frage)
        Thema.FEHLENDE_RECHNUNGEN -> fehlende(frage)
        Thema.ANSTEHENDES -> anstehendes(frage)
        Thema.ZU_PRUEFEN -> belege(frage, "Belege zum Prüfen", "Alle Belege sind geprüft.", BelegPruefung::istZuPruefen)
        Thema.OHNE_ZUORDNUNG -> belege(frage, "Belege ohne Immobilie oder Kategorie", "Alle Belege haben Immobilie und Kategorie.", ::unvollstaendig).let { if (it.zeilen.isEmpty() || !daten.erlaubt(Aufgabe.BELEGE)) it else it.copy(weiter = BELEGE_ZUORDNEN) }
        Thema.SUCHE -> suche(frage)
    }

    private fun unvollstaendig(beleg: Receipt) = daten.ohneImmobilie(beleg) || BelegOffen.kategorieFehlt(beleg)

    /** Sucht die gemeinten Belege und schlägt je Beleg etwas vor. Gespeichert wird hier nichts. */
    private suspend fun vorschlagen(auftrag: Auftrag, eingabe: Eingabe): Antwort {
        fun nein(text: String) = Antwort("", text, auftrag = true)
        if (auftrag.absage.isNotEmpty()) return nein(auftrag.absage)
        if (!daten.erlaubt(Aufgabe.BELEGE)) return nein(Aufgabe.BELEGE.aus)
        val alle = daten.belege()
        val offen = eingabe.belegId?.let { id -> alle.firstOrNull { it.id == id } }
        val liste = auftrag.haendler.isEmpty() && (auftrag.alle || offen == null)
        if (liste && !auftrag.alle) return nein("Welchen Beleg meinst du? Öffne ihn oder nenne den Händler.")
        // Bestätigen heißt: Betrag und Datum stimmen. Das geht nur, wenn der Nutzer die Belege selbst benannt hat.
        if (liste && auftrag.ziel.fertig) return nein("Bestätigen geht nur Beleg für Beleg. Öffne einen Beleg oder nenne den Händler.")
        val belege = when {
            auftrag.haendler.isNotEmpty() -> alle.filter { b -> auftrag.haendler.any { BelegText.nameOhneRechtsform(it) == BelegText.nameOhneRechtsform(b.aussteller) } && (auftrag.zeitraum == null || datum(b.datum)?.let { it in auftrag.zeitraum } == true) }
            liste -> alle.filter { b -> unvollstaendig(b) && (eingabe.propertyId.isEmpty() || b.propertyId == eingabe.propertyId || daten.ohneImmobilie(b)) && (auftrag.zeitraum == null || datum(b.datum)?.let { it in auftrag.zeitraum } == true) }
            else -> listOfNotNull(offen)
        }.sortedByDescending { it.datum }
        if (belege.isEmpty()) return nein(if (liste) "Alle Belege haben Immobilie und Kategorie." else "Dazu habe ich keinen Beleg gefunden.")
        val buch = daten.woerterbuch()
        val vorschlaege = mutableListOf<Belegvorschlag>(); val ohne = mutableListOf<Zeile>()
        for (beleg in belege) {
            val gesperrt = BelegVorschlagen.gesperrt(beleg)
            // „WE01“ gibt es oft in mehreren Häusern; dann gilt die im Haus des Belegs.
            val wohnung = auftrag.ziel.unitId ?: buch.einheiten.filter { it.unitId in auftrag.einheiten && it.propertyId == beleg.propertyId }.singleOrNull()?.unitId
            val vorschlag = if (gesperrt == null && (auftrag.einheiten.isEmpty() || wohnung != null)) BelegVorschlagen(daten).ausfuehren(BelegVorschlagen.Eingabe(beleg, auftrag.ziel.copy(unitId = wohnung))) else null
            if (vorschlag != null && vorschlag.aenderungen.isNotEmpty()) vorschlaege += vorschlag
            else ohne += belegzeile(beleg).let { zeile -> zeile.copy(untertitel = when {
                gesperrt != null -> gesperrt
                vorschlag == null -> "Die Wohnung gibt es in mehreren Immobilien. Nenne auch die Immobilie."
                unvollstaendig(beleg) -> "Dazu weiß ich noch nichts. Antippen und selbst zuordnen."
                auftrag.ziel.fertig && BelegPruefung.istZuPruefen(beleg) -> vorschlag.fehlt.joinToString(", ")
                else -> "Hier ist nichts zu ändern."
            }) }
        }
        return Antwort("", when (vorschlaege.size) {
            0 -> "Dafür habe ich keinen Vorschlag."
            1 -> "Das schlage ich vor. Geändert wird erst, wenn du es übernimmst."
            else -> "Ich habe ${vorschlaege.size} Vorschläge. Geändert wird erst, was du übernimmst."
        }, zeilen = ohne, auftrag = true, vorschlaege = vorschlaege)
    }

    private suspend fun buchungenVorschlagen(auftrag: Auftrag, eingabe: Eingabe): Antwort {
        fun nein(text: String) = Antwort("", text, auftrag = true)
        if (!daten.erlaubt(Aufgabe.BUCHUNGEN)) return nein(Aufgabe.BUCHUNGEN.aus)
        val alle = daten.buchungen()
        val offene = eingabe.buchungId?.let { id -> alle.firstOrNull { it.transactionId == id } }
        val liste = auftrag.haendler.isEmpty() && (auftrag.alle || offene == null)
        if (liste && !auftrag.alle && auftrag.art != null && eingabe.belegId != null) return nein("Das geht nur bei Bankbuchungen. Öffne die Buchung oder nenne den Zahlungspartner.")
        if (liste && !auftrag.alle) return nein("Welche Buchung meinst du? Öffne sie oder nenne den Zahlungspartner.")
        if (liste && (auftrag.ziel.fertig || auftrag.art != null)) return nein("Das geht nur Buchung für Buchung. Öffne eine Buchung oder nenne den Zahlungspartner.")
        fun passt(b: BankTransaction) = daten.istOffen(b) && (auftrag.zeitraum == null || datum(b.bookingDate)?.let { it in auftrag.zeitraum } == true)
        val gemeint = when {
            auftrag.haendler.isNotEmpty() -> auftrag.haendler.mapTo(mutableSetOf()) { BelegText.nameOhneRechtsform(it) }.let { namen -> alle.filter { BelegText.nameOhneRechtsform(it.counterparty) in namen && passt(it) } }
            liste -> alle.filter { passt(it) && (eingabe.propertyId.isEmpty() || it.propertyId.isBlank() || it.propertyId == eingabe.propertyId) }
            else -> listOfNotNull(offene)
        }.sortedByDescending { it.bookingDate }
        if (gemeint.isEmpty()) return nein(if (liste) "Es ist keine Buchung offen." else "Dazu habe ich keine offene Buchung gefunden.")
        val einzeln = !liste && gemeint.size <= EINZELN
        val angesehen = gemeint.take(HOECHSTENS)
        val buch = daten.woerterbuch()
        val vorschlaege = mutableListOf<Buchungsvorschlag>(); val ohne = mutableListOf<Zeile>()
        for (b in angesehen) {
            val gesperrt = if (offene === b) BuchungVorschlagen.gesperrt(b, daten.buchungswissen(b).verbunden) else null
            val wohnung = auftrag.ziel.unitId ?: buch.einheiten.filter { it.unitId in auftrag.einheiten && it.propertyId == b.propertyId }.singleOrNull()?.unitId
            val vorschlag = if (gesperrt == null && (auftrag.einheiten.isEmpty() || wohnung != null))
                BuchungVorschlagen(daten).ausfuehren(BuchungVorschlagen.Eingabe(b, Buchungsziel(auftrag.ziel.propertyId, wohnung, auftrag.ziel.kategorie, auftrag.art, auftrag.ziel.fertig))) else null
            // Abhaken allein ist nur ein Vorschlag, wenn der Nutzer nichts anderes verlangt hat.
            if (vorschlag != null && vorschlag.aenderungen.isNotEmpty() && !(auftrag.art == Buchungsart.BELEG && vorschlag.belegId == null)) vorschlaege += vorschlag
            else ohne += Zeile(Zeilenart.BUCHUNG, b.counterparty.ifBlank { b.purpose }.ifBlank { "Buchung" }, listOf(datum(b.bookingDate)?.let(::tag).orEmpty(),
                gesperrt ?: vorschlag?.hinweis?.ifEmpty { "Hier ist nichts zu ändern." } ?: "Die Wohnung gibt es in mehreren Immobilien. Nenne auch die Immobilie.").filter(String::isNotEmpty).joinToString(" · "), b.absoluteAmount, Ziel.Buchung(b.transactionId))
        }
        val rest = if (einzeln || ohne.isEmpty()) emptyList() else listOf(Zeile(Zeilenart.BUCHUNG, if (ohne.size == 1) "1 Buchung ohne Vorschlag" else "${ohne.size} Buchungen ohne Vorschlag",
            "Mieten, Kreditraten und Unbekanntes ordnest du auf der Bankseite zu", ziel = Ziel.Seite(Bereich.BANK)))
        return Antwort("", when (vorschlaege.size) {
            0 -> "Dafür habe ich keinen Vorschlag."
            1 -> "Das schlage ich vor. Geändert wird erst, wenn du es übernimmst."
            else -> "Ich habe ${vorschlaege.size} Vorschläge. Geändert wird erst, was du übernimmst."
        } + if (gemeint.size > angesehen.size) " Angesehen habe ich die neuesten $HOECHSTENS von ${gemeint.size} offenen Buchungen." else "", zeilen = if (einzeln) ohne else rest, auftrag = true, buchungsvorschlaege = vorschlaege)
    }

    private suspend fun ort(frage: Frage): String {
        val buch = daten.woerterbuch()
        return (buch.immobilien.filter { it.id in frage.immobilien }.map { it.name.ifBlank { it.adresse } } +
            buch.einheiten.filter { it.unitId in frage.einheiten }.map { it.name }.distinct()).joinToString(", ")
    }
    private suspend fun verstanden(titel: String, frage: Frage, zeit: String = frage.zeitraum?.text.orEmpty()): String {
        // Viele Unterkategorien stehen nur gezählt da, sonst wird die Zeile länger als die Antwort.
        val kategorien = if (frage.kategorien.size > 3) "${frage.kategorien.size} Kategorien" else frage.kategorien.joinToString(", ")
        return (listOf(titel, zeit, ort(frage), kategorien) + frage.haendler.take(3) + frage.suchwoerter.map { "„$it“" }).filter { it.isNotBlank() }.joinToString(" · ")
    }
    private fun Frage.passtOrt(propertyId: String, unitId: String) = (immobilien.isEmpty() || propertyId in immobilien) && (einheiten.isEmpty() || unitId in einheiten)
    private fun Frage.passt(posten: Zahlung) = (zeitraum == null || posten.datum in zeitraum) && passtOrt(posten.propertyId, posten.unitId) &&
        (kategorien.isEmpty() || posten.kategorie in kategorien) && (haendler.isEmpty() || haendler.any { BelegText.nameOhneRechtsform(it) == BelegText.nameOhneRechtsform(posten.name) }) &&
        enthaelt(suchwoerter, posten.name, posten.text, posten.kategorie)

    private suspend fun zeile(posten: Zahlung): Zeile {
        val haus = daten.woerterbuch().immobilien.firstOrNull { it.id == posten.propertyId }?.name.orEmpty()
        return Zeile(if (posten.belegId != null) Zeilenart.BELEG else Zeilenart.BUCHUNG, posten.name.ifBlank { posten.kategorie }.ifBlank { "Ohne Namen" },
            listOf(tag(posten.datum), posten.kategorie, haus).filter { it.isNotBlank() }.joinToString(" · "), posten.betrag,
            posten.belegId?.let(Ziel::Beleg) ?: posten.buchungId?.let(Ziel::Buchung))
    }

    /** Vergangene und laufende Monate des Zeitraums; ohne Zeitraum ab der ersten Zahlung. */
    private fun monatszahl(frage: Frage, posten: List<Zahlung>): Int {
        val jetzt = YearMonth.from(daten.heute)
        val zeit = frage.zeitraum ?: posten.minOfOrNull { YearMonth.from(it.datum) }?.let { Zeitraum(it, jetzt, "") } ?: return 1
        return zeit.monate().count { it <= jetzt }.coerceAtLeast(1)
    }

    private suspend fun summe(frage: Frage): Antwort {
        val (art, titel) = when (frage.thema) {
            Thema.EINNAHMEN -> Zahlungsart.EINNAHME to "Einnahmen"
            Thema.KREDITRATEN -> Zahlungsart.KREDITRATE to "Kreditraten"
            else -> Zahlungsart.AUSGABE to "Ausgaben"
        }
        val alle = daten.zahlungen()
        val treffer = alle.filter { it.art == art && frage.passt(it) }.sortedByDescending { it.datum }
        val ohneOrt = if (frage.immobilien.isEmpty()) emptyList() else alle.filter { it.art == art && it.propertyId.isBlank() && frage.copy(immobilien = emptySet(), einheiten = emptySet()).passt(it) }
        val hinweise = if (ohneOrt.isEmpty()) emptyList() else listOf(Zeile(Zeilenart.HINWEIS, if (ohneOrt.size == 1) "1 Zahlung ohne Immobilie" else "${ohneOrt.size} Zahlungen ohne Immobilie",
            (if (ohneOrt.size == 1) "${ohneOrt[0].name}, " else "Zusammen ") + euro(ohneOrt.sumOf { it.betrag }) + ", nicht mitgezählt", ziel = ohneOrt.singleOrNull()?.let { zeile(it).ziel } ?: Ziel.Seite(Bereich.BELEGE)))
        val kopf = verstanden(titel + if (frage.proMonat) " pro Monat" else "", frage)
        if (treffer.isEmpty()) return Antwort(kopf, "Dazu habe ich nichts gefunden.", hinweise = hinweise)
        val summe = treffer.sumOf { it.betrag }
        val raten = if (art == Zahlungsart.AUSGABE && frage.kategorien.isEmpty() && frage.haendler.isEmpty() && frage.suchwoerter.isEmpty())
            alle.filter { it.art == Zahlungsart.KREDITRATE && frage.passt(it) }.sumOf { it.betrag } else 0.0
        val anzahl = if (treffer.size == 1) "Eine Zahlung" else "${treffer.size} Zahlungen"
        val monate = monatszahl(frage, treffer)
        return Antwort(kopf, if (frage.proMonat) "Durchschnitt aus $monate ${if (monate == 1) "Monat" else "Monaten"}, zusammen ${euro(summe)}:" else "$anzahl:",
            if (frage.proMonat) summe / monate else summe, treffer.map { zeile(it) }, hinweise,
            "Von der App gerechnet." + (if (raten >= .005) " Kreditraten von ${euro(raten)} sind nicht enthalten." else "") +
                if (frage.einheiten.isNotEmpty() && art == Zahlungsart.AUSGABE) " Kosten des ganzen Hauses sind nicht enthalten." else "")
    }

    private suspend fun cashflow(frage: Frage): Antwort {
        val treffer = daten.zahlungen().filter { frage.passt(it) }
        val kopf = verstanden(if (frage.proMonat) "Cashflow pro Monat" else "Cashflow", frage)
        if (treffer.isEmpty()) return Antwort(kopf, "Dazu habe ich nichts gefunden.")
        fun von(art: Zahlungsart) = treffer.filter { it.art == art }.sumOf { it.betrag }
        val rest = von(Zahlungsart.EINNAHME) - von(Zahlungsart.AUSGABE) - von(Zahlungsart.KREDITRATE)
        val monate = monatszahl(frage, treffer)
        return Antwort(kopf, if (frage.proMonat) "Durchschnitt aus $monate ${if (monate == 1) "Monat" else "Monaten"}, zusammen ${euro(rest)}." else "Einnahmen abzüglich Ausgaben und Kreditraten.",
            if (frage.proMonat) rest / monate else rest,
            listOf("Einnahmen" to von(Zahlungsart.EINNAHME), "Ausgaben" to von(Zahlungsart.AUSGABE), "Kreditraten" to von(Zahlungsart.KREDITRATE)).map { Zeile(Zeilenart.HINWEIS, it.first, betrag = it.second) },
            fuss = "Von der App gerechnet." + if (frage.proMonat) " Die Zeilen zeigen den ganzen Zeitraum." else "")
    }

    private suspend fun mieten(frage: Frage): Antwort {
        val jetzt = YearMonth.from(daten.heute)
        val monate = frage.zeitraum?.monate()?.filter { it <= jetzt }?.takeLast(24) ?: listOf(jetzt)
        val offen = daten.offeneMieten(monate).filter { frage.passtOrt(it.propertyId, it.unitId) }.sortedWith(compareByDescending<OffeneMiete> { it.monat }.thenByDescending { it.fehlt })
        val kopf = verstanden("Offene Mieten", frage, frage.zeitraum?.text ?: FrageVerstehen.monatstext(jetzt))
        return if (offen.isEmpty()) Antwort(kopf, if (monate.isEmpty()) "Dieser Zeitraum liegt in der Zukunft." else "Es ist nichts offen.")
        else Antwort(kopf, if (offen.size == 1) "Eine Miete ist noch offen:" else "${offen.size} Mieten sind noch offen:", offen.sumOf { it.fehlt },
            offen.map { Zeile(Zeilenart.MIETE, it.name, (if (monate.size > 1) FrageVerstehen.monatstext(it.monat) + " · " else "") + "${euro(it.ist)} von ${euro(it.soll)} erhalten", it.fehlt, Ziel.Seite(Bereich.MIETEN)) })
    }

    private fun zeile(eintrag: Wiederkehrend, zeit: String) = Zeile(Zeilenart.REGELMAESSIG, eintrag.name, "${eintrag.rhythmus.text}, $zeit ${tag(eintrag.naechste)}", eintrag.ueblich,
        eintrag.letzte.belegId?.let(Ziel::Beleg))

    private suspend fun fehlende(frage: Frage): Antwort {
        val fehlt = daten.wiederkehrend().filter { it.fehlt && frage.passtOrt(it.propertyId, "") }
        val offen = daten.offeneBuchungen()
        return Antwort(verstanden("Fehlende Rechnungen", frage.copy(zeitraum = null)), when {
            fehlt.isEmpty() && offen == 0 -> "Mir fällt nichts auf, was fehlt."
            fehlt.isEmpty() -> "Von den regelmäßigen Rechnungen fehlt keine."
            fehlt.size == 1 -> "Diese regelmäßige Rechnung fehlt vermutlich:"
            else -> "Diese ${fehlt.size} regelmäßigen Rechnungen fehlen vermutlich:"
        }, zeilen = fehlt.map { zeile(it, "erwartet um den") },
            hinweise = if (offen == 0) emptyList() else listOf(Zeile(Zeilenart.HINWEIS, if (offen == 1) "1 Bankbuchung ohne Beleg" else "$offen Bankbuchungen ohne Beleg", "Noch ohne Beleg oder Zuordnung", ziel = Ziel.Seite(Bereich.BANK))),
            weiter = if (offen == 0 || !daten.erlaubt(Aufgabe.BUCHUNGEN)) "" else BUCHUNGEN_ZUORDNEN, fuss = if (fehlt.isEmpty()) "" else "Vermutung aus früheren Zahlungen. Antippen öffnet den letzten Beleg.")
    }

    private suspend fun anstehendes(frage: Frage): Antwort {
        val bis = frage.zeitraum?.bis?.atEndOfMonth() ?: daten.heute.plusDays(60)
        val zeilen = daten.aufgaben().filter { frage.passtOrt(it.propertyId, "") && (it.datum == null || it.datum <= bis) }.map { aufgabe ->
            aufgabe.datum to Zeile(Zeilenart.AUFGABE, aufgabe.titel, when {
                aufgabe.datum == null -> "Aufgabe ohne Termin"
                aufgabe.datum < daten.heute -> "Aufgabe, überfällig seit ${tag(aufgabe.datum)}"
                else -> "Aufgabe bis ${tag(aufgabe.datum)}"
            }, ziel = Ziel.Seite(Bereich.IMMOBILIEN))
        } + daten.wiederkehrend().filter { it.erinnern && it.stand != WiederkehrendStand.BEENDET && it.naechste <= bis && frage.passtOrt(it.propertyId, "") }
            .map { it.naechste to zeile(it, if (it.fehlt) "erwartet um den" else "etwa am") }
        return Antwort(verstanden("Was ansteht", frage, frage.zeitraum?.text ?: "bis ${tag(bis)}"), if (zeilen.isEmpty()) "Es steht nichts an." else "Das steht an:",
            zeilen = zeilen.sortedBy { it.first ?: LocalDate.MAX }.map { it.second },
            weiter = if (!daten.erlaubt(Aufgabe.FRISTEN) || FristenVorschlagen(daten).ausfuehren(durchsuchbare(frage)).vorschlaege.isEmpty()) "" else FRISTEN_VORSCHLAGEN)
    }

    /** Originale von Belegen bleiben außen vor: Ob eine Rechnung bezahlt ist, zeigt die Bank. */
    private suspend fun durchsuchbare(frage: Frage): List<Dokument> {
        val haeuser = daten.woerterbuch().immobilien.map { it.id }.toSet()
        return daten.dokumente().filter { it.propertyId in haeuser && it.text.isNotBlank() && !it.ausBeleg && frage.passtOrt(it.propertyId, it.unitId) }
    }

    /** Fristen aus dem offenen Dokument, aus genannten Dokumenten oder aus allen. */
    private suspend fun fristen(eingabe: Eingabe): Antwort {
        fun nein(text: String) = Antwort("", text, auftrag = true)
        if (!daten.erlaubt(Aufgabe.FRISTEN)) return nein(Aufgabe.FRISTEN.aus)
        val offen = eingabe.dokumentId?.takeIf { FristenVerstehen.nurOffenes(eingabe.text) }?.let { id -> daten.dokumente().firstOrNull { it.id == id } }
        val frage = FrageVerstehen.verstehen(eingabe.text, daten.heute, daten.woerterbuch(), Thema.OHNE_ZUORDNUNG).inAuswahl(eingabe)
        val dokumente = if (offen != null) {
            if (offen.text.isBlank()) return nein("Der Text dieses Dokuments ist noch nicht erkannt. Warte kurz oder lade das Original, dann frag noch einmal.")
            if (daten.woerterbuch().immobilien.none { it.id == offen.propertyId }) return nein("Dieses Dokument gehört zu keiner Immobilie. Eine Aufgabe braucht eine.")
            listOf(offen)
        } else {
            val namen = daten.woerterbuch().let { buch -> (buch.immobilien.flatMap { listOf(it.name, it.adresse) } + buch.einheiten.map { it.name }).flatMap { BelegText.norm(it).split(' ') } }.toSet()
            val genannt = FristenVerstehen.genannt(eingabe.text).filterNot { it in namen }
            durchsuchbare(frage).filter { genannt.isEmpty() || enthaelt(genannt, it.titel, it.typ) }.ifEmpty { return nein("Dazu habe ich kein Dokument mit erkanntem Text gefunden.") }
        }
        val ergebnis = FristenVorschlagen(daten).ausfuehren(dokumente)
        val nebenbei = listOfNotNull(ergebnis.angelegt.takeIf { it > 0 }?.let { if (it == 1) "Eine Frist ist schon eingetragen." else "$it Fristen sind schon eingetragen." },
            ergebnis.vorbei.takeIf { it > 0 }?.let { if (it == 1) "Eine liegt in der Vergangenheit." else "$it liegen in der Vergangenheit." })
        val wo = if (dokumente.size == 1) "„${dokumente.single().titel}“" else "${dokumente.size} Dokumente"
        return Antwort("Fristen · $wo", (listOf(when (ergebnis.vorschlaege.size) {
            0 -> "Ich habe keine neue Frist gefunden."
            1 -> "Eine Frist gefunden. Eingetragen wird sie erst, wenn du sie übernimmst."
            else -> "${ergebnis.vorschlaege.size} Fristen gefunden. Eingetragen wird erst, was du übernimmst."
        }) + nebenbei).joinToString(" "), fristvorschlaege = ergebnis.vorschlaege, auftrag = true, fuss = "Ich finde nur Fristen, die mit Datum oder Dauer im Text stehen. Sieh im Original nach, bevor du dich darauf verlässt.")
    }

    private suspend fun belegzeile(beleg: Receipt): Zeile = Zeile(Zeilenart.BELEG, beleg.aussteller.ifBlank { "Ohne Aussteller" },
        listOf(datum(beleg.datum)?.let(::tag).orEmpty(), beleg.unterkategorie.ifBlank { beleg.hauptkategorie }.ifBlank { "Ohne Kategorie" },
            daten.woerterbuch().immobilien.firstOrNull { it.id == beleg.propertyId }?.name ?: "Ohne Immobilie").filter { it.isNotBlank() }.joinToString(" · "), beleg.bruttobetrag, Ziel.Beleg(beleg.id))

    private suspend fun belege(frage: Frage, titel: String, leer: String, passt: (Receipt) -> Boolean): Antwort {
        val treffer = daten.belege().filter { beleg -> passt(beleg) && frage.passtOrt(beleg.propertyId, beleg.unitId) && (frage.zeitraum == null || datum(beleg.datum)?.let { it in frage.zeitraum } == true) }.sortedByDescending { it.datum }
        return Antwort(verstanden(titel, frage), if (treffer.isEmpty()) if (frage.zeitraum == null && frage.immobilien.isEmpty()) leer else "Dazu habe ich nichts gefunden." else if (treffer.size == 1) "Ein Beleg:" else "${treffer.size} Belege:",
            zeilen = treffer.map { belegzeile(it) })
    }

    private suspend fun suche(frage: Frage): Antwort {
        val kopf = verstanden("Suche", frage)
        if (frage.suchwoerter.isEmpty() && frage.kategorien.isEmpty() && frage.zeitraum == null && frage.immobilien.isEmpty() && frage.einheiten.isEmpty())
            return Antwort("", "Das habe ich nicht verstanden. Frag zum Beispiel nach Ausgaben, Einnahmen, offenen Mieten oder nenne einen Händler.")
        val buch = daten.woerterbuch()
        fun name(id: String) = buch.immobilien.firstOrNull { it.id == id }?.name.orEmpty()
        val verbunden = daten.zahlungen().mapNotNull { if (it.belegId != null) it.buchungId else null }.toSet()
        suspend fun treffer(/** Lange Texte zählen nur, wenn alles vorkommt; ein Wort steht fast überall. */ mitText: Boolean, passt: (List<String>) -> Boolean): List<Zeile> {
            val nurText = frage.zeitraum == null && frage.immobilien.isEmpty() && frage.einheiten.isEmpty()
            val notizen = if (frage.zeitraum != null || frage.suchwoerter.isEmpty() && frage.kategorien.isEmpty()) emptyList() else daten.notizen().filter { (frage.immobilien.isEmpty() || it.propertyId in frage.immobilien) && passt(listOf(it.text, it.haendler)) }
                .map { Zeile(Zeilenart.NOTIZ, it.text, listOf("Deine Notiz", it.haendler, name(it.propertyId)).filter(String::isNotBlank).joinToString(" · "), ziel = Ziel.Seite(Bereich.GEDAECHTNIS)) }
            val mieter = if (nurText) buch.einheiten.filter { it.mieter.isNotBlank() && passt(listOf(it.mieter)) }.map { Zeile(Zeilenart.IMMOBILIE, it.mieter, listOf("Mieter", name(it.propertyId), it.name).filter(String::isNotBlank).joinToString(" · "), ziel = Ziel.Seite(Bereich.IMMOBILIEN)) } else emptyList()
            val gelernt = if (nurText) daten.gelerntes().filterNot { it.abgelehnt }.filter { passt(listOf(it.aussteller)) }
                .map { Zeile(Zeilenart.GELERNTES, it.aussteller, "${if (it.eigene) "Feste Regel" else "Gelernt"}: ${it.unterkategorie.ifBlank { it.hauptkategorie }}", ziel = Ziel.Seite(Bereich.GEDAECHTNIS)) } else emptyList()
            val wissen = if (nurText) Vorwissen.belege.filter { it.hinweis.isNotBlank() && passt(listOf(it.titel, it.beispiele.joinToString(" "))) }.map { Zeile(Zeilenart.VORWISSEN, it.titel, "${it.hinweis} (${it.quelle})") } else emptyList()
            val belege = daten.belege().filter { b -> frage.passtOrt(b.propertyId, b.unitId) && (frage.zeitraum == null || datum(b.datum)?.let { it in frage.zeitraum } == true) &&
                passt(listOf(b.aussteller, b.beschreibung, b.unterkategorie, b.hauptkategorie, b.displayId.orEmpty())) }.sortedByDescending { it.datum }.map { belegzeile(it) }
            // Buchungen mit Beleg stehen schon als Beleg da.
            val buchungen = daten.buchungen().filter { b -> b.transactionId !in verbunden && frage.passtOrt(b.propertyId, b.unitId) && (frage.zeitraum == null || datum(b.bookingDate)?.let { it in frage.zeitraum } == true) &&
                passt(listOf(b.counterparty, b.purpose, b.category, b.subcategory)) }.sortedByDescending { it.bookingDate }
                .map { b -> Zeile(Zeilenart.BUCHUNG, b.counterparty.ifBlank { b.purpose }.ifBlank { "Buchung" }, listOfNotNull(datum(b.bookingDate)?.let(::tag), if (b.isIncome) "Eingang" else "Ausgang").joinToString(" · "), b.absoluteAmount, Ziel.Buchung(b.transactionId)) }
            val dokumente = daten.dokumente().filter { d -> frage.einheiten.isEmpty() && (frage.immobilien.isEmpty() || d.propertyId in frage.immobilien) && (frage.zeitraum == null || datum(d.datum)?.let { it in frage.zeitraum } == true) && (passt(listOf(d.titel)) || mitText && passt(listOf(d.titel, d.text))) }
                .map { Zeile(Zeilenart.DOKUMENT, it.titel, listOf(if (passt(listOf(it.titel))) "Dokument" else "Steht im Dokument", datum(it.datum)?.let(::tag).orEmpty(), name(it.propertyId)).filter(String::isNotBlank).joinToString(" · "), ziel = if (it.id.isEmpty()) Ziel.Seite(Bereich.DOKUMENTE) else Ziel.Dokument(it.id)) }
            return notizen + mieter + gelernt + wissen + belege + buchungen + dokumente
        }
        // Eine Kategorie kennt nur die KI aus der Frage; sie darf irgendwo im Eintrag stehen.
        fun kategorie(texte: List<String>) = frage.kategorien.isEmpty() || BelegText.norm(texte.joinToString(" ")).let { text -> frage.kategorien.any { BelegText.norm(it) in text } }
        val genau = treffer(frage.suchwoerter.isNotEmpty()) { texte -> enthaelt(frage.suchwoerter, *texte.toTypedArray()) && kategorie(texte) }
        if (genau.isNotEmpty() || frage.suchwoerter.size < 2) return Antwort(kopf, if (genau.isEmpty()) "Dazu habe ich nichts gefunden." else if (genau.size == 1) "Ein Treffer:" else "${genau.size} Treffer:", zeilen = genau)
        val teilweise = treffer(false) { texte -> frage.suchwoerter.any { enthaelt(listOf(it), *texte.toTypedArray()) } && kategorie(texte) }
        return Antwort(kopf, if (teilweise.isEmpty()) "Dazu habe ich nichts gefunden." else "Nichts mit allen Wörtern. ${if (teilweise.size == 1) "Ein Treffer passt" else "${teilweise.size} Treffer passen"} teilweise:", zeilen = teilweise, ungenau = true)
    }

    private fun enthaelt(woerter: List<String>, vararg texte: String): Boolean {
        if (woerter.isEmpty()) return true
        val norm = BelegText.norm(texte.joinToString(" "))
        return woerter.all { FrageVerstehen.stamm(it) in norm }
    }

    private companion object {
        const val FRISTEN_VORSCHLAGEN = "Fristen aus Dokumenten vorschlagen"
        const val BELEGE_ZUORDNEN = "Vorschläge für Belege ohne Zuordnung"
        const val BUCHUNGEN_ZUORDNEN = "Vorschläge für offene Buchungen"
        /** Bei mehr Buchungen steht nur die Zahl derer ohne Vorschlag da. */
        const val EINZELN = 5
        /** Jede Buchung wird mit allen anderen verglichen. */
        const val HOECHSTENS = 100
        val format: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        fun tag(datum: LocalDate): String = format.format(datum)
        fun datum(text: String) = runCatching { LocalDate.parse(text) }.getOrNull()
        fun euro(betrag: Double): String = NumberFormat.getCurrencyInstance(Locale.GERMANY).format(betrag)
    }
}
