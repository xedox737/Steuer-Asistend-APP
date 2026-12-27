package com.example.app.belege

import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.app.belege.BelegText.anschrift
import com.example.app.belege.BelegText.enthaelt
import com.example.app.belege.BelegText.nameOhneRechtsform
import com.example.app.belege.BelegText.norm
import com.example.data.BankReconciliationStatus
import com.example.data.BankTransaction
import com.example.data.BankTransactionClassification
import com.example.data.Receipt
import java.time.LocalDate

/** Gelernte Zuordnung eines Ausstellers. */
data class BelegRegel(val aussteller: String, val hauptkategorie: String, val unterkategorie: String, val kontoNr: String)
data class BelegEinheit(val unitId: String, val name: String, val label: String, val mieter: String)
data class BelegObjekt(val propertyId: String, val name: String, val adresse: String, val ort: String, val einheiten: List<BelegEinheit>)

/** Passende Bankbuchung. [eindeutig]: IBAN oder Rechnungsnummer stimmen, nicht nur Betrag und Name. */
data class BelegBankbuchung(val transactionId: String, val beschreibung: String, val eindeutig: Boolean)

/** Vorschlag aus dem Beleg. Leere Felder wurden nicht erkannt; [pruefen] nennt je Angabe, was der Nutzer ansehen soll. */
data class BelegVorschlag(
    val aussteller: String = "", val datum: String = "", val uhrzeit: String = "", val betragCent: Long? = null,
    val hauptkategorie: String = "", val unterkategorie: String = "", val kontoNr: String = "",
    val beschreibung: String = "", val zahlungsart: String = "",
    val propertyId: String = "", val unitId: String = "", val unitName: String = "",
    val bankbuchung: BelegBankbuchung? = null, val schonErfasst: Boolean = false,
    val pruefen: Map<BelegAngabe, String> = emptyMap()
)

/**
 * Liest einen Beleg ohne KI und ordnet ihn zu. Gefahrenstufe: LESEN, gespeichert wird nichts.
 * Zuordnungen stützen sich nur auf Bekanntes: gelernte Aussteller, Anschriften der Objekte und Bankbuchungen.
 */
internal class BelegErkennen(private val konto: (haupt: String, unter: String) -> String) : Aktion<BelegErkennen.Eingabe, BelegVorschlag> {
    override val stufe = Gefahrenstufe.LESEN

    data class Eingabe(
        val zeilen: List<String>, val heute: LocalDate, val regeln: List<BelegRegel>, val belege: List<Receipt>,
        val objekte: List<BelegObjekt>, val buchungen: List<BankTransaction>, val eigeneIbans: Set<String> = emptySet(),
        /** Der Beleg wird aus dieser Buchung heraus erfasst. */
        val ausBuchung: BankTransaction? = null
    )

    override suspend fun ausfuehren(eingabe: Eingabe): BelegVorschlag = erkennen(eingabe)

    fun erkennen(eingabe: Eingabe): BelegVorschlag = with(eingabe) {
        val angaben = BelegAngabenLesen.lesen(zeilen, heute)
        val pruefen = linkedMapOf<BelegAngabe, String>()
        val ibans = angaben.ibans - eigeneIbans
        val aussteller = aussteller(this, angaben, ibans)
        aussteller.pruefen?.let { pruefen[BelegAngabe.AUSSTELLER] = it }

        val buchung = bankbuchung(this, angaben, ibans, aussteller.wert.orEmpty())
        val betrag = buchung?.second ?: angaben.betrag.wert
        // Eine Buchung bestätigt den Betrag nur, wenn auch IBAN oder Rechnungsnummer stimmen.
        if (buchung?.first?.eindeutig != true) angaben.betrag.pruefen?.let { pruefen[BelegAngabe.BETRAG] = it }
        if (ausBuchung != null && betrag != null && kotlin.math.abs(betrag) != cent(ausBuchung.absoluteAmount)) pruefen[BelegAngabe.BETRAG] = "Weicht von der Bankbuchung ab"
        angaben.datum.pruefen?.let { pruefen[BelegAngabe.DATUM] = it }

        val kategorie = kategorie(this, aussteller.wert.orEmpty())
        kategorie.pruefen?.let { pruefen[BelegAngabe.KATEGORIE] = it }

        val treffer = buchung?.first?.let { gefunden -> buchungen.firstOrNull { it.transactionId == gefunden.transactionId } } ?: ausBuchung
        val objekt = objekt(this, aussteller.wert.orEmpty(), treffer)
        objekt.pruefen?.let { pruefen[BelegAngabe.OBJEKT] = it }
        val einheit = objekt.wert?.let(::einheit)
        if (einheit?.second == true && BelegAngabe.OBJEKT !in pruefen) pruefen[BelegAngabe.OBJEKT] = "Einheit über den Mieternamen erkannt"

        val datum = angaben.datum.wert?.toString().orEmpty()
        BelegVorschlag(
            aussteller = aussteller.wert.orEmpty(), datum = datum, uhrzeit = angaben.uhrzeit.orEmpty(), betragCent = betrag,
            hauptkategorie = kategorie.wert?.hauptkategorie.orEmpty(), unterkategorie = kategorie.wert?.unterkategorie.orEmpty(),
            kontoNr = kategorie.wert?.kontoNr.orEmpty(),
            beschreibung = angaben.rechnungsnummer?.let { if ((betrag ?: 0) < 0) "Gutschrift $it" else "Rechnung $it" }.orEmpty(), zahlungsart = angaben.zahlungsart.orEmpty(),
            propertyId = objekt.wert?.propertyId.orEmpty(), unitId = einheit?.first?.unitId.orEmpty(), unitName = einheit?.first?.name.orEmpty(),
            bankbuchung = buchung?.first?.takeIf { ausBuchung == null },
            schonErfasst = betrag != null && datum.isNotEmpty() && belege.any {
                cent(it.bruttobetrag) == betrag && it.datum == datum && gleicherAussteller(it.aussteller, aussteller.wert.orEmpty())
            },
            pruefen = pruefen
        )
    }

    private fun cent(betrag: Double) = Math.round(betrag * 100)
    private fun gleicherAussteller(a: String, b: String) = nameOhneRechtsform(a).let { it.isNotEmpty() && it == nameOhneRechtsform(b) }

    /** Mieten und andere Einnahmen: Der Zahler steht auf vielen Rechnungen, stellt sie aber nicht aus. */
    private fun istEinnahme(kategorie: String) = kategorie == "Miete, Nebenkosten & Kaution" || kategorie == "Sonstige Einnahmen"

    private fun aussteller(e: Eingabe, angaben: BelegAngaben, ibans: List<String>): Gelesen<String> {
        val bekannt = (e.regeln.filterNot { istEinnahme(it.hauptkategorie) }.map { it.aussteller } +
            e.belege.filterNot { istEinnahme(it.hauptkategorie) }.map { it.aussteller })
            .map(String::trim).distinctBy(::nameOhneRechtsform).filter { name -> nameOhneRechtsform(name).count(Char::isLetterOrDigit) >= 3 }
        // Die Kontonummer ist durch ihre Prüfziffer sicherer als jeder gelesene Name.
        val ueberIban = e.buchungen.filter { it.counterpartyIban.filterNot(Char::isWhitespace).uppercase() in ibans && it.counterparty.isNotBlank() }
            .map { it.counterparty.trim() }.distinctBy(::nameOhneRechtsform).singleOrNull()
        if (ueberIban != null) return Gelesen(bekannt.firstOrNull { gleicherAussteller(it, ueberIban) } ?: ueberIban, null)

        val zeilen = e.zeilen.map(::nameOhneRechtsform)
        val funde = bekannt.mapNotNull { name ->
            val gesucht = nameOhneRechtsform(name)
            zeilen.indexOfFirst { enthaelt(it, gesucht) }.takeIf { it >= 0 }?.let { Triple(name, it, gesucht.length) }
        }.sortedWith(compareBy<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third })
        val erster = funde.firstOrNull()
        val kopf = maxOf(8, zeilen.size / 3)
        return when {
            erster != null && erster.second < kopf -> Gelesen(erster.first, null)
            angaben.neuerAussteller != null -> Gelesen(angaben.neuerAussteller, "Neuer Aussteller, bitte prüfen")
            erster != null -> Gelesen(erster.first, "Aussteller bitte prüfen")
            else -> Gelesen(null, "Aussteller nicht erkannt")
        }
    }

    private fun kategorie(e: Eingabe, aussteller: String): Gelesen<BelegRegel> {
        val frueher = e.belege.filter { gleicherAussteller(it.aussteller, aussteller) && it.hauptkategorie.isNotBlank() }.sortedBy { it.id }
            .map { BelegRegel(aussteller, it.hauptkategorie, it.unterkategorie, it.kontoNr) }.distinctBy { it.hauptkategorie to it.unterkategorie }
        val regel = e.regeln.firstOrNull { gleicherAussteller(it.aussteller, aussteller) && it.hauptkategorie.isNotBlank() }
        if (regel != null || frueher.isNotEmpty()) {
            val wahl = regel ?: frueher.last()
            return Gelesen(wahl.mitKonto(), if (frueher.size > 1) "Bei diesem Aussteller gab es verschiedene Kategorien" else null)
        }
        val text = norm(e.zeilen.joinToString(" "))
        val stichwort = stichworte.filter { (form, _) -> form.containsMatchIn(text) }.map { it.second }.distinct().singleOrNull()
        return if (stichwort != null) Gelesen(BelegRegel(aussteller, stichwort.first, stichwort.second, "").mitKonto(), "Kategorie über ein Stichwort vorgeschlagen")
        else Gelesen(null, "Kategorie bitte wählen")
    }

    private fun BelegRegel.mitKonto() = if (kontoNr.isNotBlank()) this else copy(kontoNr = konto(hauptkategorie, unterkategorie))

    private fun objekt(e: Eingabe, aussteller: String, buchung: BankTransaction?): Gelesen<BelegObjektTreffer> {
        val text = anschrift(e.zeilen.joinToString(" "))
        e.ausBuchung?.propertyId?.takeIf(String::isNotBlank)?.let { id -> e.objekte.firstOrNull { it.propertyId == id } }
            ?.let { return Gelesen(BelegObjektTreffer(it, text), null) }
        val treffer = e.objekte.filter { objekt -> strasse(objekt.adresse)?.let { enthaelt(text, it) } == true }
        val mitOrt = treffer.filter { objekt -> norm(objekt.ort + " " + plz.find(objekt.adresse)?.value.orEmpty()).split(' ').any { it.length >= 4 && enthaelt(text, it) } }
        (treffer.singleOrNull() ?: mitOrt.singleOrNull())?.let { return Gelesen(BelegObjektTreffer(it, text), null) }
        if (treffer.size > 1) return Gelesen(null, "Mehrere Objekte passen zur Anschrift")
        buchung?.propertyId?.takeIf(String::isNotBlank)?.let { id -> e.objekte.firstOrNull { it.propertyId == id } }
            ?.let { return Gelesen(BelegObjektTreffer(it, text), "Objekt aus der Bankbuchung übernommen") }
        val frueher = e.belege.filter { gleicherAussteller(it.aussteller, aussteller) }.map { it.propertyId }
        if (frueher.size > 1 && frueher.distinct().size == 1 && e.objekte.size > 1) e.objekte.firstOrNull { it.propertyId == frueher.first() }
            ?.let { return Gelesen(BelegObjektTreffer(it, text), "Objekt wie bei früheren Belegen vorgeschlagen") }
        return Gelesen(e.objekte.singleOrNull()?.let { BelegObjektTreffer(it, text) }, if (e.objekte.size == 1) null else "Objekt steht nicht auf dem Beleg")
    }

    private val plz = Regex("\\b\\d{5}\\b")
    private class BelegObjektTreffer(val objekt: BelegObjekt, val text: String) { val propertyId get() = objekt.propertyId }

    /** Straße mit Hausnummer; ohne Hausnummer wäre die Zuordnung geraten. */
    private fun strasse(adresse: String): String? = Regex("^([a-z].*?) (\\d+[a-z]?)\\b").find(anschrift(adresse))?.value

    /** Zweiter Wert: nur über den Mieternamen gefunden. */
    private fun einheit(treffer: BelegObjektTreffer): Pair<BelegEinheit, Boolean>? {
        fun kennt(wert: String): Boolean {
            val name = norm(wert)
            if (name.length < 3 || name.none(Char::isDigit) && name.length < 5 || name == "gesamtobjekt allgemein") return false
            // „WE01“ und „WE 01“ sind dieselbe Einheit.
            return Regex("\\b" + name.replace(Regex("([a-z]) ?(\\d)"), "$1 ?$2") + "\\b").containsMatchIn(treffer.text)
        }
        val einheiten = treffer.objekt.einheiten
        einheiten.filter { kennt(it.name) || kennt(it.label) }.let { if (it.isNotEmpty()) return it.singleOrNull()?.to(false) }
        return einheiten.filter { norm(it.mieter).let { name -> ' ' in name && enthaelt(treffer.text, name) } }.singleOrNull()?.to(true)
    }

    private fun bankbuchung(e: Eingabe, angaben: BelegAngaben, ibans: List<String>, aussteller: String): Pair<BelegBankbuchung, Long>? {
        val datum = angaben.datum.wert
        val nummer = angaben.rechnungsnummer?.let { norm(it).replace(" ", "") }?.takeIf { it.length >= 4 }
        val name = nameOhneRechtsform(aussteller)
        val passend = (e.ausBuchung?.let(::listOf) ?: e.buchungen).filter {
            it.amount < 0 && cent(it.absoluteAmount) in angaben.betragsKandidaten &&
                BankTransactionClassification.normalize(it.classification) == BankTransactionClassification.NORMAL &&
                (it.reconciliationStatus == BankReconciliationStatus.OPEN || it === e.ausBuchung) &&
                (datum == null || runCatching { LocalDate.parse(it.bookingDate) }.getOrNull()?.let { tag -> tag >= datum.minusDays(3) && tag <= datum.plusDays(90) } == true)
        }
        val eindeutig = passend.filter {
            it.counterpartyIban.filterNot(Char::isWhitespace).uppercase() in ibans || nummer != null && nummer in norm(it.purpose).replace(" ", "")
        }
        val mitName = passend.filter { name.length >= 3 && enthaelt(nameOhneRechtsform(it.counterparty), name) }
        // Passen mehrere gleich gut, entscheidet der Nutzer später im Bankabgleich.
        val wahl = (if (eindeutig.isNotEmpty()) eindeutig else mitName).singleOrNull() ?: return null
        return BelegBankbuchung(wahl.transactionId, wahl.counterparty.ifBlank { wahl.purpose }, eindeutig.isNotEmpty()) to cent(wahl.absoluteAmount)
    }

    companion object {
        private const val BETRIEB = "Betriebs- / Nebenkosten"
        private const val KAUF = "Anschaffungskosten"
        private const val AUSGABEN = "Sonstige Ausgaben"
        /** Nur eindeutige Begriffe; das Ergebnis bleibt immer ein markierter Vorschlag. */
        internal val stichworte: List<Pair<Regex, Pair<String, String>>> = listOf(
            "grundsteuer|grundbesitzabgabe" to (BETRIEB to "Grundsteuer"),
            "schornsteinfeger|kehrarbeit|feuerstaettenschau" to (BETRIEB to "Schornsteinreinigung"),
            "abfallgebuehr|muellgebuehr|restmuell|muellabfuhr" to (BETRIEB to "Müllbeseitigung"),
            "gebaeudeversicherung" to (BETRIEB to "Gebäudeversicherung"),
            "haftpflichtversicherung" to (BETRIEB to "Sach- und Haftpflichtversicherung"),
            "allgemeinstrom" to (BETRIEB to "Allgemeinstrom"),
            "winterdienst" to (BETRIEB to "Winterdienst"),
            "gartenpflege" to (BETRIEB to "Gartenpflege"),
            "treppenhausreinigung" to (BETRIEB to "Gebäudereinigung"),
            "aufzugswartung" to (BETRIEB to "Aufzug sowie Aufzugswartung"),
            "legionellen" to (BETRIEB to "Legionellenuntersuchung"),
            "rauchmelder|rauchwarnmelder" to (BETRIEB to "Wartung Rauchmelder & Feuerlöscher"),
            "heizungswartung|thermenwartung|wartung (der )?(heizung|therme|gastherme)" to (BETRIEB to "Wartung der Heizungsanlage / Thermen"),
            "grunderwerbsteuer" to (KAUF to "Grunderwerbsteuer"),
            "\\bnotar\\b|notariat|notarin" to (KAUF to "Notarkosten"),
            "maklerprovision|maklercourtage" to (KAUF to "Maklerprovision"),
            "steuerberatung|steuerberater" to (AUSGABEN to "Steuerberatungskosten")
        ).map { (form, kategorie) -> Regex(form) to kategorie }
    }
}
