package com.example.assistent.regeln

import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.app.belege.BelegText
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

enum class Fristart(val titel: String, internal val form: Regex) {
    EINSPRUCH("Einspruch prüfen", Regex("einspruch|widerspruch|rechtsbehelf", RegexOption.IGNORE_CASE)),
    KUENDIGUNG("Kündigung prüfen", Regex("k(ü|ue)nd(ig|bar)", RegexOption.IGNORE_CASE)),
    /** Der Tag, zu dem gekündigt werden kann. Kündigen muss man früher. */
    KUENDBAR("Kündbar zu diesem Tag", Regex("(?!)")),
    ZAHLUNG("Zahlung fällig", Regex("zahlung|\\bzahl(bar|en)|f(ä|ae)llig|zu (ü|ue)berweisen|(ü|ue)berweisen sie|zu entrichten|zu begleichen", RegexOption.IGNORE_CASE)),
    ABGABE("Unterlagen oder Antwort fällig", Regex("einzureichen|einreichen|vorzulegen|vorlegen|abgabefrist|abzugeben|nachzuweisen|stellungnahme|r(ü|ue)ckmeldung|antworten|mitzuteilen", RegexOption.IGNORE_CASE)),
    VERTRAGSENDE("Läuft ab", Regex("\\bendet|l(ä|ae)uft|\\bablauf|g(ü|ue)ltig|befristet|laufzeit|mietzeit|mietende|vertragsende|versicherungsende|zinsbindung|zinsfestschreibung|sollzinsbindung", RegexOption.IGNORE_CASE))
}

/** [fundstelle] ist der Wortlaut im Dokument, [seite] 0 heißt unbekannt. [hinweis] sagt, wenn die App das Datum gerechnet hat. */
data class Frist(val art: Fristart, val datum: LocalDate, val fundstelle: String, val seite: Int = 0, val hinweis: String = "")

/** Findet Fristen im erkannten Text eines Dokuments mit festen Regeln. Ohne Fundstelle gibt es keine Frist; Unklares bleibt weg. */
object FristenFinden {
    private val monate = listOf("januar", "februar", "märz", "april", "mai", "juni", "juli", "august", "september", "oktober", "november", "dezember")
    /** Auch „15.02.“ ohne Jahr, wenn das Jahr erst am Ende der Aufzählung steht. */
    private val datum = Regex("(?<![\\d.,])(\\d{1,2})\\.\\s?(?:(\\d{1,2})\\.(?:\\s?((?:19|20)\\d\\d|\\d\\d(?![\\d.,])))?|(${monate.joinToString("|")}|maerz)\\s+((?:19|20)\\d\\d))(?!\\d)", RegexOption.IGNORE_CASE)
    private val satzende = Regex("(?<=[\\p{L})]{4})[.!?]\\s+(?=\\p{Lu})|(?<=\\d{4})\\.\\s+(?=\\p{Lu})|\\n\\s*\\n|;")
    private val davor = Regex("(\\bbis|sp(ä|ae)testens|\\bzum|\\bam|:|f(ä|ae)llig|endet|g(ü|ue)ltig|\\bden|bis einschlie(ß|ss)lich)\\s*$", RegexOption.IGNORE_CASE)
    private val beginn = Regex("\\b(ab|seit|vom|von|beginn\\w*|\\w+beginn)( (dem|am))?\\s*:?\\s*$", RegexOption.IGNORE_CASE)
    private val gekuendigt = Regex("best(ä|ae)tig|hiermit|erhalten|\\bk(ü|ue)ndigen? (ich|wir)\\b|(ich|wir) k(ü|ue)ndigen?\\b", RegexOption.IGNORE_CASE)
    private val danach = Regex("^\\s*(fällig|faellig|zahlbar|zu zahlen|zu überweisen|zu begleichen|zu entrichten|einzureichen|vorzulegen|abzugeben|nachzuweisen|mitzuteilen|kündbar|zu kündigen|gekündigt|schriftlich (zu kündigen|gekündigt|einspruch|widerspruch)|einspruch|widerspruch)\\b", RegexOption.IGNORE_CASE)
    private val aufzaehlung = Regex("^\\s*(,|und|sowie|/|\\+)\\s*(zum|am|bis zum)?\\s*$", RegexOption.IGNORE_CASE)
    private val spanne = Regex("^\\s*(bis( zum)?|-|–)\\s*$", RegexOption.IGNORE_CASE)
    private val dauer = "(\\d{1,2}|einem|eines|ein|zwei|drei|vier|sechs|zwölf)\\s+(tag|woche|monat)(?:e?[ns]?)\\b"
    private val innerhalb = Regex("(innerhalb|binnen)( von)?\\s+$dauer", RegexOption.IGNORE_CASE)
    private val kuendigungsfrist = Regex("(?:k(?:ü|ue)ndig[^.;]{0,60}?\\b$dauer|\\b$dauer[^.;]{0,60}?k(?:ü|ue)ndig)[^.;]{0,60}", RegexOption.IGNORE_CASE)
    private val zumEnde = Regex("\\b(vor|zum|zur)\\b[^.;]{0,25}(ablauf|ende|vertragsende|laufzeit|hauptf(ä|ae)lligkeit)", RegexOption.IGNORE_CASE)
    private val ausgestellt = Regex("((rechnungs|bescheid|ausstellungs)datum|(?<!\\p{L})datum|bescheid vom|rechnung vom|schreiben vom|\\p{Lu}\\p{L}+, den|\\p{Lu}\\p{L}+, (?=\\d))\\s*:?\\s*$", RegexOption.IGNORE_CASE)
    private val seite = Regex("\\[Seite (\\d+)]")
    private const val LINKS = 110
    private const val RECHTS = 45
    private const val HOECHSTENS = 12

    private class Fund(val datum: LocalDate, val von: Int, val bis: Int)

    /** Alle Fristen des Textes, auch vergangene, nach Datum. */
    fun finden(text: String): List<Frist> {
        val daten = daten(text); val grenzen = satzende.findAll(text).map { it.range.last + 1 }.toList()
        fun anfang(stelle: Int) = grenzen.lastOrNull { it <= stelle } ?: 0
        fun ende(stelle: Int) = grenzen.firstOrNull { it > stelle } ?: text.length
        fun frist(art: Fristart, tag: LocalDate, von: Int, bis: Int, hinweis: String = "") =
            Frist(art, tag, zitat(text, maxOf(anfang(von), von - LINKS), minOf(ende(bis - 1), bis + RECHTS + 15)), seite.findAll(text.take(von)).lastOrNull()?.groupValues?.get(1)?.toIntOrNull() ?: 0, hinweis)

        val fristen = mutableListOf<Frist>(); var vorige: Fristart? = null
        daten.forEachIndexed { index, fund ->
            val vorher = daten.getOrNull(index - 1); val satz = anfang(fund.von)
            val dazwischen = vorher?.takeIf { it.bis >= satz }?.let { text.substring(it.bis, fund.von) }
            val links = text.substring(maxOf(satz, vorher?.bis ?: 0, fund.von - LINKS), fund.von)
                // „Beginn: 01.01.2027“ gehört nur zu seiner Zeile.
                .let { if (it.trimEnd().endsWith(":")) it.trimEnd().substringAfterLast('\n') else it }
            val rechts = text.substring(fund.bis, minOf(ende(fund.bis - 1), daten.getOrNull(index + 1)?.von ?: text.length, fund.bis + RECHTS).coerceAtLeast(fund.bis)).replace('\n', ' ')
            val art = when {
                dazwischen != null && vorige != null && aufzaehlung.containsMatchIn(dazwischen) -> vorige
                // „Mietzeit vom 01.01.2026 bis 31.12.2028“ ist ein Ende, „Abrechnungszeitraum … bis …“ nicht.
                dazwischen != null && spanne.containsMatchIn(dazwischen) -> Fristart.VERTRAGSENDE.takeIf { it.form.containsMatchIn(text.substring(maxOf(satz, vorher!!.von - LINKS), vorher.von)) }
                !davor.containsMatchIn(links) || beginn.containsMatchIn(links) -> null
                // Nach „Rechnungsdatum:“ gehört das nächste Wort schon zur nächsten Angabe.
                else -> art(links) ?: danach.find(rechts)?.takeIf { !links.trimEnd().endsWith(":") }?.let { art(it.value) }
            }?.let { if (it == Fristart.KUENDIGUNG && Regex("(?<!bis )\\bzum\\s*$", RegexOption.IGNORE_CASE).containsMatchIn(links) && "spätestens" !in links)
                // „Ihre Kündigung zum … bestätigen wir“: Gekündigt ist schon.
                if (gekuendigt.containsMatchIn(links + rechts)) Fristart.VERTRAGSENDE else Fristart.KUENDBAR else it }
            vorige = art
            if (art != null) fristen += frist(art, fund.datum, fund.von, fund.bis, if (art == Fristart.KUENDBAR) "Zu diesem Tag kann gekündigt werden. Die Kündigung muss vorher ankommen." else "")
        }

        // „Einspruch innerhalb eines Monats“: ab dem Datum des Schreibens gerechnet, also nie zu spät.
        val vom = daten.firstOrNull { ausgestellt.containsMatchIn(text.substring(maxOf(0, it.von - 40), it.von)) }?.datum
        if (vom != null) innerhalb.findAll(text).forEach { treffer ->
            val umfeld = text.substring(maxOf(anfang(treffer.range.first), treffer.range.first - LINKS), minOf(ende(treffer.range.last), treffer.range.last + 1 + LINKS))
            val art = listOf(Fristart.EINSPRUCH, Fristart.ZAHLUNG, Fristart.ABGABE).firstOrNull { it.form.containsMatchIn(umfeld) } ?: return@forEach
            spaeter(vom, treffer.groupValues[3], treffer.groupValues[4], 1)?.let { tag ->
                fristen += frist(art, tag, treffer.range.first, treffer.range.last + 1, "Gerechnet ab dem Datum im Dokument (${AssistentText.tag(vom.toString())}). Die wirkliche Frist kann etwas später enden.") }
        }
        val enden = fristen.filter { it.art == Fristart.VERTRAGSENDE || it.art == Fristart.KUENDBAR }.map { it.datum }.distinct()
        if (enden.size == 1) kuendigungsfrist.find(text)?.takeIf { zumEnde.containsMatchIn(it.value) }?.let { treffer ->
            val (zahl, einheit) = treffer.groupValues.drop(1).filter(String::isNotEmpty).let { it[0] to it[1] }
            spaeter(enden.single(), zahl, einheit, -1)?.let { tag ->
                fristen += frist(Fristart.KUENDIGUNG, tag, treffer.range.first, treffer.range.last + 1, "Gerechnet vom Ende am ${AssistentText.tag(enden.single().toString())}. Bis dahin muss die Kündigung angekommen sein.") }
        }
        return fristen.distinctBy { it.art to it.datum }.sortedBy { it.datum }.take(HOECHSTENS)
    }

    /** Einspruch und Kündigung gehen vor, sonst gilt das nächststehende Wort. */
    private fun art(text: String): Fristart? = listOf(Fristart.EINSPRUCH, Fristart.KUENDIGUNG).firstOrNull { it.form.containsMatchIn(text) }
        ?: listOf(Fristart.ZAHLUNG, Fristart.ABGABE, Fristart.VERTRAGSENDE).mapNotNull { art -> art.form.findAll(text).lastOrNull()?.let { art to it.range.last } }.maxByOrNull { it.second }?.first

    private fun daten(text: String): List<Fund> {
        val treffer = datum.findAll(text).toList()
        return treffer.mapIndexedNotNull { index, t ->
            val jahr = t.groupValues[3].ifEmpty { t.groupValues[5] }.ifEmpty {
                treffer.drop(index + 1).takeWhile { it.range.first - t.range.last < 90 }.firstOrNull { it.groupValues[3].isNotEmpty() }?.groupValues?.get(3) ?: return@mapIndexedNotNull null
            }.toInt().let { if (it < 100) 2000 + it else it }
            val monat = t.groupValues[2].toIntOrNull() ?: (monate.indexOf(t.groupValues[4].lowercase().replace("maerz", "märz")) + 1)
            runCatching { LocalDate.of(jahr, monat, t.groupValues[1].toInt()) }.getOrNull()?.let { Fund(it, t.range.first, t.range.last + 1) }
        }
    }

    private fun spaeter(tag: LocalDate, zahl: String, einheit: String, richtung: Long): LocalDate? {
        val menge = zahl.toLongOrNull() ?: mapOf("ein" to 1L, "einem" to 1L, "eines" to 1L, "zwei" to 2L, "drei" to 3L, "vier" to 4L, "sechs" to 6L, "zwölf" to 12L)[zahl.lowercase()] ?: return null
        return when (einheit.lowercase()) { "tag" -> tag.plusDays(menge * richtung); "woche" -> tag.plusWeeks(menge * richtung); else -> tag.plusMonths(menge * richtung) }
    }

    private fun zitat(text: String, von: Int, bis: Int): String {
        // Nicht mitten im Wort anfangen oder aufhören.
        var a = von; while (a > 0 && a < bis && !text[a - 1].isWhitespace()) a++
        var b = bis; while (b < text.length && b > a && !text[b].isWhitespace()) b--
        return text.substring(a, b).replace(seite, " ").replace(Regex("\\s+"), " ").trim()
    }
}

/** Eine Aufgabe unter „Aufgaben & Fristen“, wie der Assistent sie anlegt. */
data class Fristaufgabe(val id: String, val propertyId: String, val unitId: String, val titel: String, val notiz: String, val faellig: String, val kategorie: String)

data class Fristvorschlag(val aufgabe: Fristaufgabe, val dokumentId: String, val dokument: String, val fundstelle: String, val hinweis: String) : Vorschlag {
    val aenderungen get() = listOf(Aenderung(Angabe.AUFGABE, "", aufgabe.titel), Aenderung(Angabe.FAELLIG, "", AssistentText.tag(aufgabe.faellig).ifEmpty { "ohne Datum" }))
}

object FristenVerstehen {
    private val frist = Regex("\\b\\w*frist(en)?\\b")
    private val erinnern = Regex("\\berinner\\w*")
    private val dokument = Regex("\\bdokumente?n?\\b|\\b\\w*(vertrag|vertraege|vertraegen|vertrages|bescheid|bescheide|bescheiden|police|policen)\\b|\\bunterlagen\\b")
    private val vorschlagen = Regex("\\bvorschla|\\bschlage?\\b.*\\bvor\\b|\\beintragen\\b|\\btrage?\\b.*\\bein\\b|\\banlegen\\b|\\blege?\\b.*\\ban\\b|\\b(such|find)e?n?\\b")
    private val alle = Regex("\\balle[nr]?\\b|\\bdokumenten?\\b|\\bvertraegen?\\b|\\bbescheiden?\\b|\\bunterlagen\\b")
    private val allgemein = Regex("dokument(e|en|s)?|vertrag|vertraege|vertraegen|bescheid|bescheide|bescheiden|unterlagen|\\w*fristen|frist|kuendigungsfrist|einspruchsfrist|zahlungsfrist|erinner\\w*|vorschla\\w*|schlage?|vor|eintragen|trage?|ein|anlegen|lege?|suche?n?|finde?n?|steht|stehen|diese[mnrs]?|hier|gibt|neue[nr]?|meine[nmr]?|aus|offene[nr]?")

    /** Ob nach Fristen in Dokumenten gefragt wird. „Welche Fristen stehen an?“ fragt dagegen nach dem, was schon eingetragen ist. */
    fun gemeint(text: String, dokumentOffen: Boolean): Boolean {
        val norm = BelegText.norm(text)
        if (frist.containsMatchIn(norm)) return dokument.containsMatchIn(norm) || vorschlagen.containsMatchIn(norm) || dokumentOffen && !Regex("\\bsteh\\w*\\b.*\\ban\\b").containsMatchIn(norm)
        return erinnern.containsMatchIn(norm) && (dokumentOffen || dokument.containsMatchIn(norm))
    }
    fun nurOffenes(text: String) = !alle.containsMatchIn(BelegText.norm(text))
    /** Was vom Text ein bestimmtes Dokument nennt, etwa „Mietvertrag“. */
    fun genannt(text: String): List<String> = BelegText.norm(text).split(' ').filter { it.length > 3 && !allgemein.matches(it) && !FrageVerstehen.istFuellwort(it) }
}

/** Fristen aus dem Text der Dokumente als Aufgaben. Gespeichert wird hier nichts. */
class FristenVorschlagen(private val daten: AssistentDaten) : Aktion<List<Dokument>, FristenVorschlagen.Ergebnis> {
    override val stufe = Gefahrenstufe.LESEN
    data class Ergebnis(val vorschlaege: List<Fristvorschlag>, /** Schon als Aufgabe angelegt. */ val angelegt: Int, val vorbei: Int)

    override suspend fun ausfuehren(eingabe: List<Dokument>): Ergebnis {
        val bekannt = daten.aufgabenIds(); var angelegt = 0; var vorbei = 0
        val vorschlaege = eingabe.flatMap { dokument ->
            FristenFinden.finden(dokument.text).mapNotNull { frist ->
                val id = id(dokument.id, frist)
                when { frist.datum < daten.heute -> { vorbei++; null }; id in bekannt -> { angelegt++; null }; else -> vorschlag(id, dokument, frist) }
            }
        }
        return Ergebnis(vorschlaege.sortedBy { it.aufgabe.faellig }, angelegt, vorbei)
    }

    private fun vorschlag(id: String, dokument: Dokument, frist: Frist): Fristvorschlag {
        val stelle = "„${frist.fundstelle}“" + if (frist.seite > 0) " (Seite ${frist.seite})" else ""
        val art = BelegText.norm("${dokument.typ} ${dokument.titel}")
        val kategorie = when { frist.art == Fristart.EINSPRUCH || "steuer" in art -> "Steuer"; "miet" in art -> "Mieter"; else -> "Sonstiges" }
        return Fristvorschlag(Fristaufgabe(id, dokument.propertyId, dokument.unitId, "${frist.art.titel}: ${dokument.titel}",
            listOf("Aus dem Dokument „${dokument.titel}“: $stelle", frist.hinweis).filter(String::isNotEmpty).joinToString(" "), frist.datum.toString(), kategorie), dokument.id, dokument.titel, stelle, frist.hinweis)
    }

    companion object {
        /** Immer dieselbe Nummer für dieselbe Frist, damit nichts doppelt entsteht. */
        fun id(dokumentId: String, frist: Frist) = "frist-" + UUID.nameUUIDFromBytes("$dokumentId|${frist.art}|${frist.datum}".toByteArray(StandardCharsets.UTF_8))
    }
}

/** Zugang zu den Aufgaben. Alle drei werfen [AenderungAbgelehnt], wenn die Aufgabenliste nicht lesbar oder nicht speicherbar ist. */
interface Aufgabenablage {
    /** Der jetzige Stand; erledigte Aufgaben gelten als geändert. */
    suspend fun aufgabe(propertyId: String, id: String): Aufgabenstand?
    suspend fun anlegen(aufgabe: Fristaufgabe)
    suspend fun entfernen(propertyId: String, id: String)
}
data class Aufgabenstand(val aufgabe: Fristaufgabe, val erledigt: Boolean)

/** Legt eine bestätigte Frist als Aufgabe an und schreibt sie ins Protokoll. */
class FristUebernehmen(private val aufgaben: Aufgabenablage, private val protokoll: ProtokollSpeicher, private val selbst: Boolean = false, private val jetzt: () -> LocalDateTime = LocalDateTime::now) : Aktion<Fristvorschlag, Aenderungsergebnis> {
    override val stufe = Gefahrenstufe.AENDERN

    override suspend fun ausfuehren(eingabe: Fristvorschlag): Aenderungsergebnis {
        val aufgabe = eingabe.aufgabe.copy(titel = eingabe.aufgabe.titel.trim())
        if (aufgabe.titel.isEmpty()) return Aenderungsergebnis(fehler = "Bitte gib der Aufgabe einen Titel.")
        if (AssistentText.tag(aufgabe.faellig).isEmpty()) return Aenderungsergebnis(fehler = "Bitte gib ein Datum an.")
        try {
            if (aufgaben.aufgabe(aufgabe.propertyId, aufgabe.id) != null) return Aenderungsergebnis(fehler = "Diese Frist steht schon unter „Aufgaben & Fristen“.")
            val eintrag = Protokolleintrag(UUID.randomUUID().toString(), jetzt().truncatedTo(ChronoUnit.SECONDS).toString(), eingabe.dokument, Aufgabeneingriff(aufgabe, eingabe.dokumentId), eingabe.copy(aufgabe = aufgabe).aenderungen, selbst = selbst)
            // Wie bei Belegen: erst das Protokoll, dann die Änderung.
            try { protokoll.sichern(eintrag) } catch (e: IllegalStateException) { return Aenderungsergebnis(fehler = "Das Protokoll konnte nicht gespeichert werden. Die Aufgabe wurde nicht angelegt.") }
            try { aufgaben.anlegen(aufgabe) } catch (e: Exception) { protokoll.entfernen(eintrag.id); throw e }
            return Aenderungsergebnis(eintrag.id)
        } catch (e: AenderungAbgelehnt) { return Aenderungsergebnis(fehler = e.message.orEmpty()) }
    }
}
