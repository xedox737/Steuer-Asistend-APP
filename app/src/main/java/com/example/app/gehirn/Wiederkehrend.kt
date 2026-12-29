package com.example.app.gehirn

import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.app.belege.BelegText
import com.example.data.BankTransaction
import com.example.data.BankTransactionClassification
import com.example.data.Receipt
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** [abstand]: erlaubte Tage zwischen zwei Zahlungen. [karenz]: So viele Tage darf es sich verspäten, bevor es als fehlend gilt. */
enum class Rhythmus(val text: String, val monate: Long, internal val abstand: IntRange, internal val karenz: Long) {
    MONATLICH("Monatlich", 1, 24..38, 10), VIERTELJAEHRLICH("Vierteljährlich", 3, 75..107, 21),
    HALBJAEHRLICH("Halbjährlich", 6, 150..215, 30), JAEHRLICH("Jährlich", 12, 320..410, 30)
}

enum class WiederkehrendStand { FEHLT, ERWARTET, /** Lange nichts mehr gekommen, vermutlich gekündigt. */ BEENDET }

/** Eine Zahlung aus einem Beleg oder, ohne Beleg, aus einer Bankbuchung. */
data class Zahlungspunkt(val datum: LocalDate, val betrag: Double, val belegId: Int?, val perBank: Boolean)

/** [schluessel] steht für Händler und Immobilie; daran hängt, ob der Nutzer erinnert werden will. */
data class Wiederkehrend(val schluessel: String, val name: String, val propertyId: String, val rhythmus: Rhythmus,
    val zahlungen: List<Zahlungspunkt>, val naechste: LocalDate, val stand: WiederkehrendStand, val erinnern: Boolean) {
    val letzte get() = zahlungen.last()
    val ueblich get() = mitte(zahlungen.takeLast(3).map { it.betrag })
    val fehlt get() = erinnern && stand == WiederkehrendStand.FEHLT

    /** Abweichung des Betrags vom davor Üblichen in Prozent; null, wenn er im Rahmen liegt oder nichts zum Vergleichen da ist. */
    fun auffaellig(belegId: Int): Auffaellig? {
        val stelle = zahlungen.indexOfFirst { it.belegId == belegId }.takeIf { it > 0 } ?: return null
        val vorher = mitte(zahlungen.subList(maxOf(0, stelle - 3), stelle).map { it.betrag })
        val unterschied = zahlungen[stelle].betrag - vorher
        return if (abs(unterschied) < 5.0 || abs(unterschied) < vorher * .15) null
            else Auffaellig(vorher, (unterschied / vorher * 100).roundToInt())
    }
}

data class Auffaellig(val ueblich: Double, val prozent: Int)

/**
 * Findet Ausgaben, die im selben Abstand wiederkommen. Rechnet nur mit vorhandenen Belegen und Buchungen und ändert nichts.
 * Lieber etwas übersehen als falsch erinnern: Ohne klaren Abstand und ähnliche Beträge gibt es keinen Eintrag.
 */
class WiederkehrendErkennen : Aktion<WiederkehrendErkennen.Eingabe, List<Wiederkehrend>> {
    override val stufe = Gefahrenstufe.LESEN

    data class Eingabe(val belege: List<Receipt>, val buchungen: List<BankTransaction>,
        /** Buchung → Beleg. */
        val verbunden: List<Pair<String, String>>,
        /** Buchungen, die schon als Miete oder Darlehensrate zugeordnet sind. */
        val anderweitig: Set<String> = emptySet(),
        /** Immobilien, für die nichts mehr erwartet wird. */
        val archiviert: Set<String> = emptySet(),
        val ruhend: Set<String> = emptySet(), val heute: LocalDate)

    override suspend fun ausfuehren(eingabe: Eingabe) = erkennen(eingabe)

    private class Fund(val name: String, val propertyId: String, val punkt: Zahlungspunkt)

    fun erkennen(eingabe: Eingabe): List<Wiederkehrend> {
        val mitBank = eingabe.verbunden.mapTo(mutableSetOf()) { it.second }
        val belege = eingabe.belege.mapNotNull { beleg ->
            val datum = tag(beleg.datum)
            if (datum == null || !beleg.bruttobetrag.isFinite() || beleg.bruttobetrag <= 0 || beleg.hauptkategorie in einnahmen ||
                beleg.beschreibung.startsWith("Fahrtenbuch:") || datum.isAfter(eingabe.heute)) null
            else Fund(beleg.aussteller.trim(), beleg.propertyId, Zahlungspunkt(datum, beleg.bruttobetrag, beleg.id, beleg.internalId in mitBank))
        }.filter { schluesselname(it.name).isNotEmpty() }
        val nachName = belege.groupBy { schluesselname(it.name) }
        val belegt = eingabe.verbunden.mapTo(mutableSetOf()) { it.first }
        val bank = eingabe.buchungen.mapNotNull { buchung ->
            val datum = tag(buchung.bookingDate)
            val bekannt = nachName[schluesselname(buchung.counterparty)].orEmpty()
            // Nicht zugeordnete Buchungen können privat sein. Ein Händler ohne Beleg und ohne Zuordnung bleibt deshalb außen vor.
            if (datum == null || !buchung.amount.isFinite() || buchung.amount >= 0 || datum.isAfter(eingabe.heute) ||
                buchung.transactionId in belegt || buchung.transactionId in eingabe.anderweitig ||
                BankTransactionClassification.normalize(buchung.classification) != BankTransactionClassification.NORMAL ||
                schluesselname(buchung.counterparty).isEmpty() || bekannt.isEmpty() && buchung.propertyId.isBlank()) null
            else Fund(buchung.counterparty.trim(), buchung.propertyId.ifBlank { bekannt.map { it.propertyId }.distinct().singleOrNull().orEmpty() },
                Zahlungspunkt(datum, buchung.absoluteAmount, null, true))
        }
        val bankBis = eingabe.buchungen.mapNotNull { tag(it.bookingDate) }.maxOrNull()?.let { minOf(it, eingabe.heute) }
        return (belege + bank).groupBy { schluessel(it.name, it.propertyId) }.filterKeys { it.substringAfter('|') !in eingabe.archiviert }
            .flatMap { (schluessel, funde) ->
                reihen(ohneDoppelte(funde.map { it.punkt })).map { (rhythmus, punkte) ->
                    // Ob eine Zahlung per Bank fehlt, lässt sich nur bis zum letzten Import sagen.
                    val stichtag = if (punkte.last().perBank) bankBis ?: eingabe.heute else eingabe.heute
                    val naechste = punkte.last().datum.plusMonths(rhythmus.monate)
                    val stand = when {
                        !stichtag.isAfter(naechste.plusDays(rhythmus.karenz)) -> WiederkehrendStand.ERWARTET
                        stichtag.isAfter(naechste.plusMonths(maxOf(rhythmus.monate, 2))) -> WiederkehrendStand.BEENDET
                        else -> WiederkehrendStand.FEHLT
                    }
                    Wiederkehrend(schluessel, funde.maxBy { it.punkt.datum }.name, funde.first().propertyId, rhythmus, punkte, naechste, stand,
                        schluessel !in eingabe.ruhend)
                }
            }.sortedWith(compareBy({ it.naechste }, { it.name.lowercase() }))
    }

    /** Beleg und Buchung derselben Zahlung, die noch nicht verbunden sind, zählen einmal. */
    private fun ohneDoppelte(punkte: List<Zahlungspunkt>): List<Zahlungspunkt> {
        val offen = punkte.filter { it.belegId == null }.sortedBy { it.datum }.toMutableList()
        val belege = punkte.filter { it.belegId != null }.sortedBy { it.datum }.map { beleg ->
            val passend = if (beleg.perBank) null else offen.filter { abs(it.betrag - beleg.betrag) < .005 && tage(it.datum, beleg.datum) <= 20 }
                .minByOrNull { tage(it.datum, beleg.datum) }
            if (passend == null) beleg else { offen.remove(passend); beleg.copy(perBank = true) }
        }
        return (belege + offen).sortedBy { it.datum }
    }

    /** Mehrere Verträge beim selben Händler lassen sich am Betrag trennen, wenn alle zusammen keinen Rhythmus ergeben. */
    private fun reihen(punkte: List<Zahlungspunkt>): List<Pair<Rhythmus, List<Zahlungspunkt>>> {
        rhythmus(punkte)?.let { return listOf(it to punkte) }
        val gruppen = mutableListOf<MutableList<Zahlungspunkt>>()
        punkte.sortedBy { it.betrag }.forEach { punkt ->
            val letzte = gruppen.lastOrNull()
            if (letzte == null || punkt.betrag > letzte.last().betrag * 1.35) gruppen += mutableListOf(punkt) else letzte += punkt
        }
        return if (gruppen.size < 2) emptyList() else gruppen.mapNotNull { gruppe ->
            val sortiert = gruppe.sortedBy { it.datum }
            rhythmus(sortiert)?.let { it to sortiert }
        }
    }

    private fun rhythmus(punkte: List<Zahlungspunkt>): Rhythmus? {
        if (punkte.size < 2) return null
        val abstaende = punkte.zipWithNext { a, b -> tage(a.datum, b.datum).toInt() }
        val rhythmus = Rhythmus.entries.firstOrNull { r -> abstaende.count { it in r.abstand } * 3 >= abstaende.size * 2 } ?: return null
        // Zwei ähnliche Rechnungen in kurzem Abstand sind noch kein Muster, einmal im Jahr schon eher.
        if (punkte.size < 3 && rhythmus.monate < 6) return null
        val betraege = punkte.map { it.betrag }
        val aehnlich = if (punkte.size == 2) betraege.min() >= betraege.max() * .7
            else mitte(betraege.map { abs(it - mitte(betraege)) }) <= mitte(betraege) * .25
        return rhythmus.takeIf { aehnlich }
    }

    companion object {
        private val einnahmen = setOf("Miete, Nebenkosten & Kaution", "Sonstige Einnahmen")
        private fun tag(text: String) = runCatching { LocalDate.parse(text) }.getOrNull()
        private fun tage(a: LocalDate, b: LocalDate) = abs(ChronoUnit.DAYS.between(a, b))
        private fun schluesselname(name: String) = BelegText.nameOhneRechtsform(name).takeUnless { "unbekannt" in it }.orEmpty()
        fun schluessel(name: String, propertyId: String) = "${schluesselname(name)}|$propertyId"
    }
}

private fun mitte(werte: List<Double>): Double = werte.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

interface ErinnerungSpeicher { fun ruhen(schluessel: String, ruht: Boolean) }

/** Schaltet die Erinnerung für einen Händler an einer Immobilie aus oder wieder ein. Belege und Buchungen bleiben unverändert. */
class WiederkehrendErinnern(private val speicher: ErinnerungSpeicher) : Aktion<WiederkehrendErinnern.Eingabe, Unit> {
    override val stufe = Gefahrenstufe.AENDERN
    data class Eingabe(val schluessel: String, val erinnern: Boolean)
    override suspend fun ausfuehren(eingabe: Eingabe) = speicher.ruhen(eingabe.schluessel, !eingabe.erinnern)
}
