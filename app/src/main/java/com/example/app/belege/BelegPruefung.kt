package com.example.app.belege

import com.example.data.Receipt
import java.time.LocalDate

/** Angaben, die beim Prüfen eines Belegs einzeln bestätigt oder geändert werden. */
enum class BelegAngabe { AUSSTELLER, BETRAG, DATUM, OBJEKT, KATEGORIE }

/** [verhindertBestaetigung]: Ohne diese Angabe kann der Beleg nicht bestätigt werden, alles andere ist nur ein Hinweis. */
internal data class BelegHinweis(val angabe: BelegAngabe, val text: String, val verhindertBestaetigung: Boolean)

/** Regeln zum Prüfstand eines Belegs. Die DATEV-Freigabe ist davon unabhängig. */
internal object BelegPruefung {
    private val geprueft = setOf("GEPRUEFT", "KORRIGIERT")
    val vorlaeufig = setOf("ENTWURF", "KI_VORSCHLAG", "ZU_PRUEFEN")

    fun istZuPruefen(beleg: Receipt): Boolean = beleg.pruefstatus !in geprueft || beleg.exportStatus in vorlaeufig

    /** Ändert nur den Prüfstand. */
    fun bestaetigt(beleg: Receipt) = beleg.copy(pruefstatus = "GEPRUEFT", exportStatus = if (beleg.exportStatus in vorlaeufig) "EXPORTBEREIT" else beleg.exportStatus)

    fun hinweise(beleg: Receipt, objektBekannt: Boolean, heute: LocalDate): List<BelegHinweis> = buildList {
        if (beleg.aussteller.isBlank()) add(BelegHinweis(BelegAngabe.AUSSTELLER, "Aussteller fehlt", false))
        if (!beleg.bruttobetrag.isFinite() || Math.round(beleg.bruttobetrag * 100) == 0L)
            add(BelegHinweis(BelegAngabe.BETRAG, "Betrag fehlt", true))
        val datum = runCatching { LocalDate.parse(beleg.datum) }.getOrNull()
        when {
            datum == null -> add(BelegHinweis(BelegAngabe.DATUM, "Datum fehlt oder ist ungültig", true))
            datum.isAfter(heute) -> add(BelegHinweis(BelegAngabe.DATUM, "Datum bitte prüfen", false))
        }
        if (!objektBekannt) add(BelegHinweis(BelegAngabe.OBJEKT, "Objekt nicht zugeordnet", false))
        if (beleg.hauptkategorie.isBlank()) add(BelegHinweis(BelegAngabe.KATEGORIE, "Kategorie fehlt", false))
    }
}

/**
 * Bestätigt die Angaben eines Belegs. Gefahrenstufe: AENDERN.
 * Ändert nur den Prüfstand des gespeicherten Datensatzes. Angaben, Zuordnungen und die ausdrückliche
 * DATEV-Freigabe bleiben, wie sie sind.
 */
internal class BelegBestaetigen(
    private val laden: suspend (id: Int) -> Receipt?,
    private val speichern: suspend (Receipt) -> Unit
) {
    enum class Ergebnis { BESTAETIGT, SCHON_BESTAETIGT, ANGABEN_FEHLEN, NICHT_GEFUNDEN }

    suspend operator fun invoke(id: Int): Ergebnis {
        val beleg = laden(id) ?: return Ergebnis.NICHT_GEFUNDEN
        if (!BelegPruefung.istZuPruefen(beleg)) return Ergebnis.SCHON_BESTAETIGT
        if (BelegPruefung.hinweise(beleg, objektBekannt = true, heute = LocalDate.now()).any { it.verhindertBestaetigung })
            return Ergebnis.ANGABEN_FEHLEN
        speichern(BelegPruefung.bestaetigt(beleg))
        return Ergebnis.BESTAETIGT
    }
}
