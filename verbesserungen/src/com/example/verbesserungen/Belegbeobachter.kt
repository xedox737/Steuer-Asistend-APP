package com.example.verbesserungen

import com.example.data.Receipt
import com.example.ui.ScanUiState

/** Vergleicht Belegstände. Aufgezeichnet wird nur, welche Angabe sich geändert hat, nie ihr Inhalt. */
internal class Belegbeobachter(private val merken: (Art, String, Int) -> Unit, private val jetzt: () -> Long = System::currentTimeMillis) {
    private var vorher: Map<Int, Receipt>? = null
    private var scan: ScanUiState.Success? = null
    private var erfassenBis = 0L
    private var erfassen = false
    private var zuletztOffen = 0 to 0L
    private var offen: Int? = null

    fun seite(seite: String) {
        val jetztErfassen = seite == Auswertung.ERFASSEN
        if (jetztErfassen && !erfassen) scan = null
        if (erfassen && !jetztErfassen) erfassenBis = jetzt() + 10_000
        erfassen = jetztErfassen
    }

    fun gelesen(zustand: ScanUiState) {
        if (zustand is ScanUiState.Success) scan = zustand
        if (zustand is ScanUiState.Error) merken(Art.FEHLER, "Beleg lesen oder speichern", 0)
    }

    fun beleggeoeffnet(id: Int?) {
        if (id == offen) return
        offen?.let { zuletztOffen = it to jetzt() }
        if (id != null && id == zuletztOffen.first && jetzt() - zuletztOffen.second <= 120_000) merken(Art.WIEDER, "", id)
        offen = id
    }

    /** [vonHand] ist falsch, solange eine Synchronisierung oder Wiederherstellung läuft: Deren Änderungen sind keine Korrekturen. */
    fun belege(liste: List<Receipt>, vonHand: Boolean) {
        val alt = vorher
        vorher = liste.associateBy { it.id }
        if (alt == null || !vonHand) return
        liste.singleOrNull { it.id !in alt }?.takeIf { erfassen || jetzt() <= erfassenBis }?.let(::neu)
        // Mehrere auf einmal ändert nur die App selbst, z. B. eine Regel.
        liste.filter { alt[it.id].let { v -> v != null && v !== it && unterschiede(v, it).isNotEmpty() } }.singleOrNull()
            ?.let { beleg -> unterschiede(alt.getValue(beleg.id), beleg).forEach { merken(Art.KORREKTUR, it, beleg.id) } }
    }

    private fun neu(beleg: Receipt) {
        merken(Art.BELEG_NEU, "", beleg.id)
        val gelesen = scan ?: return
        scan = null
        merken(Art.GELESEN, "", beleg.id)
        val s = gelesen.suggestion; val r = gelesen.receipt
        fun gleich(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)
        val betragCent = if (s != null) s.betragCent else Math.round(r.bruttobetrag * 100)
        buildList {
            if (!gleich(s?.aussteller ?: r.aussteller, beleg.aussteller)) add("aussteller")
            if ((s?.datum ?: r.datum) != beleg.datum) add("datum")
            if (betragCent != Math.round(beleg.bruttobetrag * 100)) add("betrag")
            if (!gleich(s?.hauptkategorie ?: r.hauptkategorie, beleg.hauptkategorie) || !gleich(s?.unterkategorie ?: r.unterkategorie, beleg.unterkategorie)) add("kategorie")
        }.forEach { merken(Art.NACHGEBESSERT, it, beleg.id) }
    }

    private fun unterschiede(a: Receipt, b: Receipt) = buildList {
        if (a.hauptkategorie != b.hauptkategorie || a.unterkategorie != b.unterkategorie) add("kategorie")
        if (a.bruttobetrag != b.bruttobetrag) add("betrag")
        if (a.datum != b.datum) add("datum")
        if (a.aussteller != b.aussteller) add("aussteller")
        if (a.propertyId != b.propertyId || a.unitId != b.unitId || a.wohneinheit != b.wohneinheit) add("zuordnung")
        if (a.zahlungsart != b.zahlungsart) add("zahlungsart")
    }
}
