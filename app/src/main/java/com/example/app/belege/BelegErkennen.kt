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

/**
 * Was die App über einen Aussteller weiß. [eigene] hat der Nutzer festgelegt, sie gilt ohne Rückfrage.
 * Gelerntes ohne [sicher] wird markiert, [gesperrt] heißt: keine Kategorie aus früheren Belegen vorschlagen.
 */
data class BelegRegel(val aussteller: String, val hauptkategorie: String, val unterkategorie: String, val kontoNr: String,
    val eigene: Boolean = false, val sicher: Boolean = true, val gesperrt: Boolean = false, val propertyId: String = "")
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
    /** Nur wenn der Name selbst auf dem Beleg steht. */
    val mieter: String = "",
    val bankbuchung: BelegBankbuchung? = null, val schonErfasst: Boolean = false,
    val pruefen: Map<BelegAngabe, String> = emptyMap(),
    /** Nur aus E-Rechnungen; die Texterkennung liest keine Positionen. */
    val positionen: List<com.example.data.ReceiptItem> = emptyList(), val eRechnung: Boolean = false
)

/** Was die App aus Bekanntem über einen Beleg ableitet, jeweils mit Grund. Leer: weiß sie nicht. */
data class Belegzuordnung(val propertyId: String = "", val unitId: String = "", val grundOrt: String = "", val hauptkategorie: String = "", val unterkategorie: String = "", val grundKategorie: String = "",
    /** Falsch: nur eine Vermutung aus Ähnlichem, die der Nutzer ansehen soll. */ val ortSicher: Boolean = false, val wohnungSicher: Boolean = false, val kategorieSicher: Boolean = false)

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
        val ausBuchung: BankTransaction? = null,
        /** Strukturierte Angaben der Datei; sie ersetzen das Lesen aus [zeilen]. */
        val rechnung: ERechnung? = null
    )

    override suspend fun ausfuehren(eingabe: Eingabe): BelegVorschlag = erkennen(eingabe)

    fun erkennen(eingabe: Eingabe): BelegVorschlag = with(eingabe) {
        val angaben = rechnung?.angaben(heute) ?: BelegAngabenLesen.lesen(zeilen, heute)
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
            mieter = einheit?.first?.mieter?.takeIf { norm(it).let { name -> ' ' in name && enthaelt(norm(zeilen.joinToString(" ")), name) } }.orEmpty(),
            bankbuchung = buchung?.first?.takeIf { ausBuchung == null },
            schonErfasst = betrag != null && datum.isNotEmpty() && belege.any {
                cent(it.bruttobetrag) == betrag && it.datum == datum && gleicherAussteller(it.aussteller, aussteller.wert.orEmpty())
            },
            pruefen = pruefen, positionen = rechnung?.positionen().orEmpty(), eRechnung = rechnung != null
        )
    }

    /** Kategorie und Ort eines schon gespeicherten Belegs, mit einem Grund zum Anzeigen. [Eingabe.ausBuchung] ist die verbundene Bankbuchung. */
    fun zuordnen(beleg: Receipt, stand: Eingabe): Belegzuordnung {
        val e = stand.copy(zeilen = listOf(beleg.aussteller, beleg.beschreibung) + beleg.getPositionenList().map { it.bezeichnung }, belege = stand.belege.filter { it.id != beleg.id }, rechnung = null)
        val name = beleg.aussteller
        val kategorie = kategorie(e, name); val wahl = kategorie.wert
        val gleich = if (wahl == null) 0 else e.belege.count { gleicherAussteller(it.aussteller, name) && it.hauptkategorie == wahl.hauptkategorie && it.unterkategorie == wahl.unterkategorie }
        val titel = wahl?.unterkategorie?.ifBlank { wahl.hauptkategorie }.orEmpty()
        val objekt = objekt(e, name, e.ausBuchung); val treffer = objekt.wert
        val einheit = treffer?.let(::einheit)
        return Belegzuordnung(treffer?.propertyId.orEmpty(), einheit?.first?.unitId.orEmpty(), when {
            treffer == null -> ""
            e.ausBuchung?.propertyId == treffer.propertyId -> "Die verbundene Bankbuchung gehört zu dieser Immobilie."
            objekt.pruefen?.endsWith("Gedächtnis hinterlegt") == true -> "So steht es im Gedächtnis."
            objekt.pruefen != null -> "Auch die früheren Belege von $name gehören zu dieser Immobilie."
            strasse(treffer.objekt.adresse)?.let { enthaelt(treffer.text, it) } == true -> "Die Anschrift steht im Beleg."
            regel(e, name)?.let { it.eigene && it.propertyId == treffer.propertyId } == true -> "Deine feste Regel für $name."
            else -> "Es gibt nur diese Immobilie."
        }, wahl?.hauptkategorie.orEmpty(), wahl?.unterkategorie.orEmpty(), when {
            wahl == null -> ""
            wahl.eigene -> "Deine feste Regel: $name ist „$titel“."
            gleich > 0 -> "$name war bei dir schon $gleich-mal „$titel“." + if (kategorie.pruefen?.startsWith("Bei diesem") == true) " Es gab aber auch andere Kategorien." else ""
            else -> kategorie.pruefen?.let { "$it." } ?: "So steht es im Gedächtnis."
        }, ortSicher = treffer != null && objekt.pruefen == null, wohnungSicher = einheit?.second == false, kategorieSicher = wahl != null && kategorie.pruefen == null)
    }

    private fun cent(betrag: Double) = Math.round(betrag * 100)
    private fun gleicherAussteller(a: String, b: String) = nameOhneRechtsform(a).let { it.isNotEmpty() && it == nameOhneRechtsform(b) }

    /** Mieten und andere Einnahmen: Der Zahler steht auf vielen Rechnungen, stellt sie aber nicht aus. */
    private fun istEinnahme(kategorie: String) = kategorie == "Miete, Nebenkosten & Kaution" || kategorie == "Sonstige Einnahmen"

    private fun aussteller(e: Eingabe, angaben: BelegAngaben, ibans: List<String>): Gelesen<String> {
        val bekannt = (e.regeln.filterNot { istEinnahme(it.hauptkategorie) }.map { it.aussteller } +
            e.belege.filterNot { istEinnahme(it.hauptkategorie) }.map { it.aussteller })
            .map(String::trim).distinctBy(::nameOhneRechtsform).filter { name -> nameOhneRechtsform(name).count(Char::isLetterOrDigit) >= 3 }
        // In der E-Rechnung steht der Name als eigenes Feld.
        e.rechnung?.aussteller?.takeIf(String::isNotBlank)?.let { name -> return Gelesen(bekannt.firstOrNull { gleicherAussteller(it, name) } ?: name, null) }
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

    private fun regel(e: Eingabe, aussteller: String): BelegRegel? =
        e.regeln.filter { gleicherAussteller(it.aussteller, aussteller) }.let { regeln -> regeln.firstOrNull { it.eigene } ?: regeln.firstOrNull() }

    private fun kategorie(e: Eingabe, aussteller: String): Gelesen<BelegRegel> {
        val frueher = e.belege.filter { gleicherAussteller(it.aussteller, aussteller) && it.hauptkategorie.isNotBlank() }.sortedBy { it.id }
            .map { BelegRegel(aussteller, it.hauptkategorie, it.unterkategorie, it.kontoNr) }.distinctBy { it.hauptkategorie to it.unterkategorie }
        val regel = regel(e, aussteller)?.takeIf { it.hauptkategorie.isNotBlank() }
        if (regel?.eigene == true) return Gelesen(regel.mitKonto(), null)
        if (regel?.gesperrt != true && (regel != null || frueher.isNotEmpty())) {
            val wahl = regel ?: frueher.last()
            // Im Baumarkt sagt der letzte Einkauf wenig über den nächsten: Hier zählt der Artikel, und es bleibt ein Vorschlag.
            if (BelegKategorien.istBaumarkt(aussteller)) {
                val artikel = BelegKategorien.vorschlag(e.zeilen, aussteller)?.takeIf { it.second.isNotEmpty() }
                if (artikel != null && artikel != wahl.hauptkategorie to wahl.unterkategorie)
                    return Gelesen(BelegRegel(aussteller, artikel.first, artikel.second, "").mitKonto(), "Vorschlag aus dem Belegtext, bitte prüfen")
                if (artikel == null) return Gelesen(wahl.mitKonto(), "Kategorie wie beim letzten Einkauf, bitte prüfen")
            }
            return Gelesen(wahl.mitKonto(), when {
                frueher.size > 1 -> "Bei diesem Aussteller gab es verschiedene Kategorien"
                regel == null -> "Kategorie wie bei früheren Belegen, bitte prüfen"
                !regel.sicher -> "Kategorie erst einmal so gewählt, bitte prüfen"
                else -> null
            })
        }
        val (haupt, unter) = BelegKategorien.vorschlag(e.zeilen, aussteller) ?: return Gelesen(null, "Kategorie bitte wählen")
        return Gelesen(BelegRegel(aussteller, haupt, unter, "").mitKonto(),
            if (unter.isEmpty()) "Vorschlag, bitte Unterkategorie wählen" else "Vorschlag aus dem Belegtext, bitte prüfen")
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
        regel(e, aussteller)?.takeIf { it.propertyId.isNotBlank() }?.let { regel ->
            e.objekte.firstOrNull { it.propertyId == regel.propertyId }?.let { return Gelesen(BelegObjektTreffer(it, text), if (regel.eigene) null else "Objekt wie im Gedächtnis hinterlegt") }
        }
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
}
