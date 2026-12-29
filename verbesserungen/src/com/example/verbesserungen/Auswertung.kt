package com.example.verbesserungen

/** Was aufgezeichnet wird. Eine Zeile besteht nur aus Zeitpunkt, Art, fester Kennung und einer Zahl. */
internal enum class Art {
    /** Eine Seite ist sichtbar. */ SEITE,
    /** Die App kommt in den Vordergrund oder verlässt ihn. */ START, PAUSE,
    /** Neuer Beleg nach „Beleg erfassen“; Zahl: laufende Nummer. */ BELEG_NEU,
    /** Angabe eines gespeicherten Belegs geändert; Zahl: laufende Nummer. */ KORREKTUR,
    /** Beleg gespeichert, der vorher automatisch gelesen wurde. */ GELESEN,
    /** Gelesene Angabe vor dem Speichern geändert oder ergänzt. */ NACHGEBESSERT,
    /** Denselben Beleg kurz danach erneut geöffnet. */ WIEDER,
    OHNE_TREFFER, FEHLER, MELDUNG, ABSTURZ
}

internal data class Ereignis(val zeit: Long, val art: Art, val wo: String = "", val zahl: Int = 0)

internal enum class Thema { KORREKTUR, WEG, SUCHE, DAUER, FEHLER }

internal data class Beobachtung(val was: String, val dazu: String)

/** Ein Vorschlag nennt immer die Beobachtungen, aus denen er entstanden ist. [id] bleibt gleich, solange es dieselbe Auffälligkeit ist. */
internal data class Vorschlag(
    val id: String, val thema: Thema, val seite: String, val titel: String, val kurz: String, val text: String,
    val seit: Long, val beobachtungen: List<Beobachtung>
)

internal data class Besuch(val seite: String, val von: Long, var bis: Long, var aktivMs: Long = 0)

/** Zählt Auffälligkeiten nach festen Regeln, ohne KI. */
internal object Auswertung {
    private const val SITZUNG_PAUSE = 10 * 60_000L
    private const val DURCHGANG = 6_000L
    private const val ZIEL = 10_000L
    private const val PENDELN = 120_000L
    private const val NACHLAUF = 10_000L
    private const val LANGE_ERFASSUNG = 120_000L
    const val ERFASSEN = "add_receipt"
    private val menueseiten = setOf("dashboard", "more")

    val angaben = mapOf("kategorie" to "Kategorie", "betrag" to "Betrag", "datum" to "Datum", "aussteller" to "Aussteller",
        "zuordnung" to "Immobilie oder Einheit", "zahlungsart" to "Zahlungsart")

    /** Besuche je Sitzung. Kurze Unterbrechungen, z. B. für Kamera oder Dateiauswahl, gehören zum selben Besuch. */
    fun sitzungen(ereignisse: List<Ereignis>): List<List<Besuch>> {
        val alle = mutableListOf(mutableListOf<Besuch>())
        var seit: Long? = null
        var pause: Long? = null
        fun schliessen(zeit: Long) {
            val start = seit ?: return
            alle.last().lastOrNull()?.let { it.bis = zeit; it.aktivMs += (zeit - start).coerceAtLeast(0) }
            seit = null
        }
        ereignisse.forEach { e ->
            when (e.art) {
                Art.PAUSE -> { schliessen(e.zeit); pause = e.zeit }
                Art.START -> {
                    val unterbrochen = pause
                    // Ohne vorherige Pause wurde die App beendet; der letzte Besuch hat dann kein bekanntes Ende.
                    seit = null
                    if ((unterbrochen == null || e.zeit - unterbrochen > SITZUNG_PAUSE) && alle.last().isNotEmpty()) alle += mutableListOf<Besuch>()
                    pause = null
                }
                Art.SEITE -> {
                    schliessen(e.zeit)
                    if (alle.last().lastOrNull()?.seite != e.wo) alle.last() += Besuch(e.wo, e.zeit, e.zeit)
                    seit = e.zeit
                }
                else -> Unit
            }
        }
        ereignisse.lastOrNull()?.let { schliessen(it.zeit) }
        return alle.filter { it.isNotEmpty() }
    }

    fun vorschlaege(ereignisse: List<Ereignis>): List<Vorschlag> {
        val sitzungen = sitzungen(ereignisse)
        return fehler(ereignisse, sitzungen) + gelesen(ereignisse) + korrekturen(ereignisse) + erfassen(ereignisse, sitzungen) +
            suchen(ereignisse, sitzungen) + wege(sitzungen) + pendeln(sitzungen)
    }

    private fun List<Ereignis>.von(art: Art) = filter { it.art == art }
    private fun mal(n: Int) = "$n-mal"
    private fun median(werte: List<Long>) = werte.sorted()[werte.size / 2]
    fun dauer(ms: Long): String = (ms / 1000).let { if (it < 60) "$it Sekunden" else "${it / 60}:${(it % 60).toString().padStart(2, '0')} Minuten" }

    private fun seiteUm(sitzungen: List<List<Besuch>>, zeit: Long) = sitzungen.flatten().lastOrNull { it.von <= zeit }?.seite.orEmpty()
    private fun haeufigsteSeite(sitzungen: List<List<Besuch>>, faelle: List<Ereignis>) =
        faelle.map { seiteUm(sitzungen, it.zeit) }.filter(String::isNotEmpty).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()

    private fun fehler(ereignisse: List<Ereignis>, sitzungen: List<List<Besuch>>) = listOf(Art.ABSTURZ to 1, Art.FEHLER to 2, Art.MELDUNG to 3).flatMap { (art, ab) ->
        ereignisse.von(art).groupBy { it.wo }.filter { it.value.size >= ab }.map { (wo, faelle) ->
            val seite = haeufigsteSeite(sitzungen, faelle)
            Vorschlag("${art.name}:$wo", Thema.FEHLER, seite,
                when (art) { Art.ABSTURZ -> "App ist abgestürzt"; Art.FEHLER -> "$wo ist fehlgeschlagen"; else -> "Fehler im Hintergrund" },
                "${mal(faelle.size)}${if (seite.isEmpty()) "" else " · ${Seiten.name(seite)}"}",
                when (art) {
                    Art.ABSTURZ -> "Die Ursache finden und beheben. Die Stelle im Programm steht unten."
                    Art.FEHLER -> "Prüfen, warum es scheitert, und verständlicher sagen, was du tun kannst."
                    else -> "Prüfen, ob der Fehler Folgen für dich hat. Er wurde nur im Hintergrund vermerkt."
                }, faelle.first().zeit,
                listOf(Beobachtung("${mal(faelle.size)} aufgetreten", if (seite.isEmpty()) "Seite nicht bekannt" else "Meist auf: ${Seiten.name(seite)}"),
                    Beobachtung(wo, if (art == Art.FEHLER) "Betroffene Funktion" else "Technische Stelle")))
        }
    }

    private fun gelesen(ereignisse: List<Ereignis>): List<Vorschlag> {
        val belege = ereignisse.von(Art.GELESEN).map { it.zahl }.toSet()
        return ereignisse.von(Art.NACHGEBESSERT).groupBy { it.wo }.mapNotNull { (angabe, faelle) ->
            val betroffen = faelle.map { it.zahl }.toSet().size
            if (betroffen < 3 || betroffen * 10 < belege.size * 3) return@mapNotNull null
            val name = angaben[angabe] ?: angabe
            Vorschlag("GELESEN:$angabe", Thema.KORREKTUR, ERFASSEN, "$name wird oft nicht richtig gelesen", "Bei $betroffen von ${belege.size} Belegen nachgebessert",
                "Die Belegerkennung für „$name“ verbessern oder deutlicher zum Prüfen auffordern.", faelle.first().zeit,
                listOf(Beobachtung("$betroffen von ${belege.size} Belegen", "$name vor dem Speichern geändert oder ergänzt")))
        }
    }

    private fun korrekturen(ereignisse: List<Ereignis>): List<Vorschlag> {
        val neu = ereignisse.von(Art.BELEG_NEU).map { it.zahl }.toSet()
        val wieder = ereignisse.von(Art.WIEDER)
        return ereignisse.von(Art.KORREKTUR).groupBy { it.wo }.mapNotNull { (angabe, faelle) ->
            val belege = faelle.map { it.zahl }.toSet()
            if (belege.size < 3) return@mapNotNull null
            val name = angaben[angabe] ?: angabe
            val dazu = wieder.count { it.zahl in belege }
            Vorschlag("KORREKTUR:$angabe", Thema.KORREKTUR, "receipt_detail", "$name früher abfragen", "Bei ${belege.size} Belegen nachträglich geändert",
                "„$name“ schon beim Erfassen besser vorschlagen oder abfragen, statt erst in den Belegdetails.", faelle.first().zeit, buildList {
                    add(Beobachtung("${belege.size} Belege", "$name erst nach dem Speichern geändert"))
                    if (neu.isNotEmpty()) add(Beobachtung("${neu.size} Belege neu erfasst", "Im selben Zeitraum; davon ${belege.count { it in neu }} später geändert"))
                    if (dazu > 0) add(Beobachtung("${mal(dazu)} erneut geöffnet", "Denselben Beleg kurz nach dem Schließen"))
                })
        }
    }

    private fun erfassen(ereignisse: List<Ereignis>, sitzungen: List<List<Besuch>>): List<Vorschlag> {
        val neu = ereignisse.von(Art.BELEG_NEU)
        // Nur Besuche mit bekanntem Ausgang: Danach wurde eine andere Seite geöffnet.
        val besuche = sitzungen.flatMap { s -> s.dropLast(1).filter { it.seite == ERFASSEN && it.aktivMs >= DURCHGANG } }
        val (fertig, abgebrochen) = besuche.partition { b -> neu.any { it.zeit in b.von..b.bis + NACHLAUF } }
        return buildList {
            if (abgebrochen.size >= 3 && abgebrochen.size * 10 >= besuche.size * 3) add(Vorschlag("ABBRUCH:$ERFASSEN", Thema.WEG, ERFASSEN,
                "Belegerfassung oft abgebrochen", "${abgebrochen.size} von ${besuche.size} ohne gespeicherten Beleg",
                "Herausfinden, was beim Erfassen fehlt oder stört. Eine Notiz von dir hilft hier am meisten.", abgebrochen.first().von,
                listOf(Beobachtung("${abgebrochen.size} von ${besuche.size} Erfassungen", "Verlassen, ohne einen Beleg zu speichern"),
                    Beobachtung("Nach ${dauer(median(abgebrochen.map { it.aktivMs }))}", "Übliche Zeit bis zum Abbruch"))))
            if (fertig.size >= 3 && median(fertig.map { it.aktivMs }) >= LANGE_ERFASSUNG) add(Vorschlag("DAUER:$ERFASSEN", Thema.DAUER, ERFASSEN,
                "Beleg erfassen dauert lange", "Meist ${dauer(median(fertig.map { it.aktivMs }))}",
                "Weniger Eingaben verlangen oder mehr Felder vorausfüllen.", fertig.first().von,
                listOf(Beobachtung("Meist ${dauer(median(fertig.map { it.aktivMs }))}", "Vom Öffnen bis zum Speichern, ohne Unterbrechungen"),
                    Beobachtung("${fertig.size} Belege", "So oft gemessen"))))
        }
    }

    private fun suchen(ereignisse: List<Ereignis>, sitzungen: List<List<Besuch>>) = ereignisse.von(Art.OHNE_TREFFER).groupBy { seiteUm(sitzungen, it.zeit) }
        .filter { it.key.isNotEmpty() && it.value.size >= 3 }.map { (seite, faelle) ->
            Vorschlag("SUCHE:$seite", Thema.SUCHE, seite, "Suche findet oft nichts", "${mal(faelle.size)} auf der Seite ${Seiten.name(seite)}",
                "Suche großzügiger machen, z. B. bei Tippfehlern, oder Filter deutlicher anzeigen.", faelle.first().zeit,
                listOf(Beobachtung("${mal(faelle.size)} kein Treffer", "Suche oder Filter auf: ${Seiten.name(seite)}")))
        }

    private fun wege(sitzungen: List<List<Besuch>>): List<Vorschlag> {
        data class Weg(val ziel: Besuch, val seiten: List<String>)
        val wege = sitzungen.flatMap { besuche ->
            besuche.withIndex().filter { it.value.aktivMs >= ZIEL && it.value.seite !in menueseiten }.map { (i, ziel) ->
                Weg(ziel, besuche.take(i).takeLastWhile { it.aktivMs < DURCHGANG && it.seite != ziel.seite }.map { it.seite })
            }
        }
        return wege.groupBy { it.ziel.seite }.mapNotNull { (seite, liste) ->
            val schritte = median(liste.map { it.seiten.size + 1L })
            if (liste.size < 4 || schritte < 4) return@mapNotNull null
            val ueblich = liste.groupingBy { it.seiten }.eachCount().maxBy { it.value }.key
            Vorschlag("WEG:$seite", Thema.WEG, seite, "Weg zu „${Seiten.name(seite)}“ ist lang", "Meist $schritte Schritte · ${mal(liste.size)} besucht",
                "Einen direkten Zugang anbieten, z. B. über die Startseite.", liste.first().ziel.von,
                listOf(Beobachtung("Meist $schritte Schritte", (ueblich + seite).joinToString(" → ") { Seiten.name(it) }),
                    Beobachtung("${mal(liste.size)} besucht", "Länger als ${ZIEL / 1000} Sekunden geblieben")))
        }
    }

    private fun pendeln(sitzungen: List<List<Besuch>>): List<Vorschlag> {
        val funde = mutableMapOf<Set<String>, MutableList<Long>>()
        sitzungen.forEach { s ->
            var i = 0
            while (i + 3 < s.size) {
                val paar = setOf(s[i].seite, s[i + 1].seite)
                if (s[i].seite == s[i + 2].seite && s[i + 1].seite == s[i + 3].seite && s[i + 3].von - s[i].bis <= PENDELN && paar.none { it in menueseiten }) {
                    funde.getOrPut(paar) { mutableListOf() } += s[i].von
                    i += 3
                } else i++
            }
        }
        return funde.filter { it.value.size >= 4 }.map { (paar, zeiten) ->
            val (a, b) = paar.sorted()
            Vorschlag("PENDELN:$a+$b", Thema.WEG, a, "Viel Hin und Her", "${Seiten.name(a)} und ${Seiten.name(b)}",
                "Beides auf einer Seite zeigen oder direkt weiterblättern lassen.", zeiten.first(),
                listOf(Beobachtung("${mal(zeiten.size)} hin und her", "Zwischen ${Seiten.name(a)} und ${Seiten.name(b)}, jeweils innerhalb von 2 Minuten")))
        }
    }
}
