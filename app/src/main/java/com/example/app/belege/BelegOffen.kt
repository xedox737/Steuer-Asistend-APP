package com.example.app.belege

import com.example.data.BankLinkedReceiptDatevExclusion
import com.example.data.Receipt
import com.example.data.BookingRecord
import com.example.util.DatevMappingService

/** Was an einem Beleg noch fehlt, in der Reihenfolge, in der es erledigt wird. */
enum class OffenerSchritt { KATEGORIE, BANKBUCHUNG, BESTAETIGEN, DATEV }

enum class DatevStand(val text: String) {
    FREIGEGEBEN("Freigegeben"), OFFEN("Offen"), ERNEUT("Erneut zu prüfen"),
    /** Privat oder Umbuchung: Der Beleg gehört nicht in den Export. */
    ENTFAELLT("Nicht nötig")
}

internal object BelegOffen {
    /** Ohne Kategorie käme die Buchung nur auf das Standardkonto. Positionen dürfen ihre eigene Kategorie haben. */
    fun kategorieFehlt(beleg: Receipt): Boolean {
        if (beleg.hauptkategorie.isNotBlank()) return false
        val positionen = beleg.getPositionenList()
        return positionen.isEmpty() || positionen.any { it.hauptkategorie.isBlank() }
    }

    fun datevStand(beleg: Receipt, buchungszeilen: List<BookingRecord>, ausschluss: List<BankLinkedReceiptDatevExclusion>): DatevStand = when {
        beleg.freigabestatus == "FREIGEGEBEN" -> DatevStand.FREIGEGEBEN
        ausschluss.isNotEmpty() || buchungszeilen.isEmpty() -> DatevStand.ENTFAELLT
        beleg.pruefstatus == "ZU_PRUEFEN" -> DatevStand.ERNEUT
        else -> DatevStand.OFFEN
    }

    /** Bar bezahlte Belege und Fahrten aus dem Fahrtenbuch haben keine eigene Bankbuchung. */
    fun brauchtBankbuchung(beleg: Receipt): Boolean =
        !beleg.zahlungsart.trim().lowercase().let { it == "bar" || it.startsWith("barzahlung") || it.startsWith("bargeld") } &&
            !(beleg.unterkategorie == "Fahrtkosten" && beleg.beschreibung.startsWith("Fahrtenbuch:"))

    /** [bankGenutzt]: Ohne importierte Umsätze lässt sich nichts zuordnen, dann ist der Schritt auch nicht offen. */
    fun schritte(beleg: Receipt, verbunden: Boolean, bankGenutzt: Boolean, datev: DatevStand): List<OffenerSchritt> = buildList {
        if (kategorieFehlt(beleg)) add(OffenerSchritt.KATEGORIE)
        if (!verbunden && bankGenutzt && brauchtBankbuchung(beleg)) add(OffenerSchritt.BANKBUCHUNG)
        if (BelegPruefung.istZuPruefen(beleg)) add(OffenerSchritt.BESTAETIGEN)
        if (datev == DatevStand.OFFEN || datev == DatevStand.ERNEUT) add(OffenerSchritt.DATEV)
    }
}

/**
 * Gibt die angezeigten Buchungszeilen für den DATEV-Export frei. Gefahrenstufe: AENDERN.
 * Die Zeilen selbst rechnet weiterhin [DatevMappingService]; hier steht nur, wann die Freigabe erlaubt ist.
 */
internal object BelegDatevFreigabe {
    const val KATEGORIE_FEHLT = "Wähle zuerst eine Kategorie."
    const val NICHT_MOEGLICH = "Die Freigabe ist nicht möglich. Bitte Betrag, Positionen und Konto prüfen."

    fun freigeben(beleg: Receipt, buchungszeilen: List<BookingRecord>): Result<Receipt> {
        if (BelegOffen.kategorieFehlt(beleg)) return Result.failure(IllegalStateException(KATEGORIE_FEHLT))
        return DatevMappingService.confirmDatevPreview(beleg, buchungszeilen)?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException(NICHT_MOEGLICH))
    }
}
