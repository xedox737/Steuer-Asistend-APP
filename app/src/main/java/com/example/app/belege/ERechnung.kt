package com.example.app.belege

import com.example.data.BankCamtV8Xml
import com.example.data.ReceiptItem
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.w3c.dom.Element
import org.w3c.dom.Node

/** Angaben einer E-Rechnung (ZUGFeRD, Factur-X oder XRechnung), so wie sie in der Datei stehen. Beträge in Cent. */
internal data class ERechnung(
    val nummer: String, val datum: LocalDate?, val gutschrift: Boolean, val waehrung: String,
    val aussteller: String, val ausstellerText: List<String>, val empfaengerText: List<String>,
    val ibans: List<String>, val zahlungsart: String?, val zahlungsziel: List<String>,
    val nettoCent: Long?, val steuerCent: Long?, val gesamtCent: Long?, val offenCent: Long?,
    /** Zeilen mit Nettobeträgen, wie in der Datei. */
    val zeilen: List<Zeile>,
    val hinweise: List<String>,
    /** Lieferanschrift, Empfänger, Leistungen und Hinweise; daraus ergeben sich Objekt und Kategorie. */
    val texte: List<String>
) {
    data class Zeile(val bezeichnung: String, val menge: BigDecimal, val nettoCent: Long, val steuersatz: BigDecimal?)

    private val vorzeichen = if (gutschrift && (gesamtCent ?: 0) > 0) -1 else 1
    private val teilweiseBezahlt get() = offenCent != null && gesamtCent != null && offenCent != 0L && offenCent != gesamtCent

    /** Bei einer Schlussrechnung zählt nur der offene Rest: Die Abschläge sind schon eigene Belege. */
    val belegbetrag: Long? get() = (if (teilweiseBezahlt) offenCent else gesamtCent ?: offenCent)?.times(vorzeichen)

    fun angaben(heute: LocalDate): BelegAngaben {
        val euro = waehrung.isEmpty() || waehrung == "EUR"
        val betrag = belegbetrag
        return BelegAngaben(
            betrag = when {
                !euro -> Gelesen(null, "Rechnung in $waehrung: Betrag in Euro eintragen")
                betrag == null -> Gelesen(null, "Betrag fehlt in der E-Rechnung")
                betrag < 0 -> Gelesen(betrag, "Gutschrift: Betrag wird von den Ausgaben abgezogen")
                teilweiseBezahlt -> Gelesen(betrag, "Offener Rest; die Rechnungssumme ist ${euro(requireNotNull(gesamtCent))}")
                else -> Gelesen(betrag, null)
            },
            betragsKandidaten = if (!euro || betrag == null || betrag < 0) emptyList() else listOfNotNull(betrag, gesamtCent).filter { it > 0 }.distinct(),
            datum = Gelesen(datum, if (datum == null) "Datum fehlt in der E-Rechnung" else if (datum.isAfter(heute)) "Datum liegt in der Zukunft" else null),
            uhrzeit = null, rechnungsnummer = nummer.ifBlank { null }, ibans = ibans, zahlungsart = zahlungsart, neuerAussteller = null
        )
    }

    /**
     * Positionen mit Bruttobeträgen. DATEV-Export und 15-%-Prüfung rechnen damit weiter, deshalb nur,
     * wenn sie zusammen genau den Belegbetrag ergeben; sonst bleibt die Liste leer.
     */
    fun positionen(): List<ReceiptItem> {
        val summe = gesamtCent ?: return emptyList()
        val teile = zeilen.filter { it.nettoCent != 0L }
        if (teile.isEmpty() || waehrung.isNotEmpty() && waehrung != "EUR" || teilweiseBezahlt || summe == 0L) return emptyList()
        // Rabattzeilen haben ein anderes Vorzeichen; die Auswertungen kennen nur Beträge ohne Vorzeichen.
        if (teile.any { it.steuersatz == null || (it.nettoCent > 0) != (summe > 0) }) return emptyList()
        val brutto = teile.map { (BigDecimal(it.nettoCent) * (BigDecimal.ONE + it.steuersatz!!.movePointLeft(2))).setScale(0, RoundingMode.HALF_UP).toLong() }.toMutableList()
        // Die Steuer wird auf die Summe berechnet, je Zeile gerundet fehlen wenige Cent.
        val rest = summe - brutto.sum()
        if (kotlin.math.abs(rest) > teile.size) return emptyList()
        brutto.indices.maxBy { kotlin.math.abs(brutto[it]) }.let { brutto[it] += rest }
        return teile.mapIndexed { index, zeile ->
            val gesamt = BigDecimal(brutto[index] * vorzeichen).movePointLeft(2)
            val menge = zeile.menge.takeIf { it.signum() > 0 } ?: BigDecimal.ONE
            ReceiptItem(bezeichnung = zeile.bezeichnung, menge = menge.toDouble(), einzelpreis = gesamt.divide(menge, 2, RoundingMode.HALF_UP).toDouble(),
                gesamtpreis = gesamt.toDouble(), steuersatz = zeile.steuersatz!!.toDouble())
        }
    }

    companion object {
        fun euro(cent: Long): String = String.format(java.util.Locale.GERMANY, "%,.2f €", cent / 100.0)
    }
}

/** Liest die Rechnungsdaten aus der XML beider Schreibweisen (CII und UBL). Fehlendes bleibt leer, nichts wird berechnet oder geraten. */
internal object ERechnungLesen {
    private val wurzeln = setOf("CrossIndustryInvoice", "CrossIndustryDocument", "Invoice", "CreditNote")
    private val wurzel = Regex("""<(?:[\w.-]+:)?(?:CrossIndustryInvoice|CrossIndustryDocument|Invoice|CreditNote)[\s>]""")

    /** Schnelle Vorprüfung am Anfang einer Datei. */
    fun istMoeglich(anfang: String): Boolean = wurzel.containsMatchIn(anfang)

    /** Null, wenn die Daten keine lesbare E-Rechnung sind. */
    fun lesen(daten: ByteArray): ERechnung? = runCatching {
        val root = BankCamtV8Xml.parseSecure(text(daten)).documentElement
        val namensraum = root.namespaceURI.orEmpty()
        when {
            root.name() !in wurzeln -> null
            root.name().startsWith("CrossIndustry") -> cii(root)
            "ubl:schema:xsd" in namensraum -> ubl(root)
            else -> null
        }?.takeIf { it.gesamtCent != null || it.offenCent != null }
    }.getOrNull()

    fun text(daten: ByteArray): String {
        fun beginnt(vararg bytes: Int) = daten.size >= bytes.size && bytes.indices.all { daten[it] == bytes[it].toByte() }
        val kodierung = when {
            beginnt(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8
            beginnt(0xFE, 0xFF) || beginnt(0xFF, 0xFE) -> Charsets.UTF_16
            else -> Regex("""^\s*<\?xml[^>]*encoding=["']([\w.-]+)["']""").find(String(daten, 0, minOf(200, daten.size), Charsets.ISO_8859_1))
                ?.groupValues?.get(1)?.let { runCatching { charset(it) }.getOrNull() } ?: Charsets.UTF_8
        }
        return String(daten, kodierung).removePrefix("\uFEFF")
    }

    // UN/CEFACT CII: ZUGFeRD und Factur-X, auch XRechnung. Die Namen aus ZUGFeRD 1.0 stehen jeweils an zweiter Stelle.
    private fun cii(root: Element): ERechnung {
        val kopf = root.kind("ExchangedDocument", "HeaderExchangedDocument")
        val vertrag = root.nachfahre("ApplicableHeaderTradeAgreement", "ApplicableSupplyChainTradeAgreement")
        val abrechnung = root.nachfahre("ApplicableHeaderTradeSettlement", "ApplicableSupplyChainTradeSettlement")
        val summen = abrechnung?.kind("SpecifiedTradeSettlementHeaderMonetarySummation", "SpecifiedTradeSettlementMonetarySummation")
        val wege = abrechnung?.kinder("SpecifiedTradeSettlementPaymentMeans").orEmpty()
        val verkaeufer = vertrag?.kind("SellerTradeParty")
        val kaeufer = vertrag?.kind("BuyerTradeParty")
        val lieferung = root.nachfahre("ApplicableHeaderTradeDelivery", "ApplicableSupplyChainTradeDelivery")?.kind("ShipToTradeParty")
        val zeilen = root.nachfahren("IncludedSupplyChainTradeLineItem").map { zeile ->
            val abschluss = zeile.kind("SpecifiedLineTradeSettlement", "SpecifiedSupplyChainTradeSettlement")
            zeile(zeile.kind("SpecifiedTradeProduct"), zeile.nachfahre("BilledQuantity"), abschluss?.kind("ApplicableTradeTax")?.kind("RateApplicablePercent", "ApplicablePercent"),
                abschluss?.nachfahre("LineTotalAmount"))
        }
        return rechnung(
            nummer = kopf?.wert("ID"), datum = kopf?.kind("IssueDateTime")?.wert("DateTimeString"), art = kopf?.wert("TypeCode"), istGutschrift = false,
            waehrung = abrechnung?.wert("InvoiceCurrencyCode"), aussteller = verkaeufer?.wert("Name"), verkaeufer = verkaeufer, kaeufer = kaeufer, lieferung = lieferung,
            wege = wege.map { it.wert("TypeCode") to it.wert("Information") }, ibans = wege.mapNotNull { it.kind("PayeePartyCreditorFinancialAccount")?.wert("IBANID") },
            ziel = abrechnung?.kinder("SpecifiedTradePaymentTerms").orEmpty().flatMap { it.texte() }, netto = summen?.kind("TaxBasisTotalAmount"), steuer = summen?.kind("TaxTotalAmount"),
            gesamt = summen?.kind("GrandTotalAmount"), offen = summen?.kind("DuePayableAmount"), zeilen = zeilen.filterNotNull(),
            hinweise = kopf?.kinder("IncludedNote").orEmpty().mapNotNull { it.wert("Content") }
        )
    }

    // OASIS UBL: die zweite Schreibweise der XRechnung.
    private fun ubl(root: Element): ERechnung {
        val summen = root.kind("LegalMonetaryTotal")
        val wege = root.kinder("PaymentMeans")
        val verkaeufer = root.kind("AccountingSupplierParty")?.kind("Party")
        val zeilen = (root.kinder("InvoiceLine") + root.kinder("CreditNoteLine")).map { zeile ->
            zeile(zeile.kind("Item"), zeile.kind("InvoicedQuantity", "CreditedQuantity"), zeile.kind("Item")?.kind("ClassifiedTaxCategory")?.kind("Percent"), zeile.kind("LineExtensionAmount"))
        }
        return rechnung(
            nummer = root.wert("ID"), datum = root.wert("IssueDate"), art = root.wert("InvoiceTypeCode") ?: root.wert("CreditNoteTypeCode"), istGutschrift = root.name() == "CreditNote",
            waehrung = root.wert("DocumentCurrencyCode"),
            aussteller = verkaeufer?.kind("PartyLegalEntity")?.wert("RegistrationName") ?: verkaeufer?.kind("PartyName")?.wert("Name"),
            verkaeufer = verkaeufer, kaeufer = root.kind("AccountingCustomerParty")?.kind("Party"), lieferung = root.kind("Delivery"),
            wege = wege.map { weg -> weg.wert("PaymentMeansCode") to weg.kind("PaymentMeansCode")?.getAttribute("name") },
            ibans = wege.mapNotNull { it.kind("PayeeFinancialAccount")?.wert("ID") }, ziel = listOfNotNull(root.wert("DueDate")?.let(::anzeige)) + root.kinder("PaymentTerms").flatMap { it.texte() },
            netto = summen?.kind("TaxExclusiveAmount"), steuer = root.kind("TaxTotal")?.kind("TaxAmount"), gesamt = summen?.kind("TaxInclusiveAmount"),
            offen = summen?.kind("PayableAmount"), zeilen = zeilen.filterNotNull(), hinweise = root.kinder("Note").mapNotNull { it.inhalt() }
        )
    }

    private fun rechnung(nummer: String?, datum: String?, art: String?, istGutschrift: Boolean, waehrung: String?, aussteller: String?, verkaeufer: Element?, kaeufer: Element?,
        lieferung: Element?, wege: List<Pair<String?, String?>>, ibans: List<String>, ziel: List<String>, netto: Element?, steuer: Element?, gesamt: Element?, offen: Element?,
        zeilen: List<Pair<ERechnung.Zeile, List<String>>>, hinweise: List<String>): ERechnung {
        val empfaenger = kaeufer?.texte().orEmpty()
        return ERechnung(
            nummer = nummer.orEmpty(), datum = datum?.let(::datum), gutschrift = istGutschrift || art in gutschriften, waehrung = waehrung.orEmpty().uppercase(),
            aussteller = aussteller.orEmpty(), ausstellerText = verkaeufer?.texte().orEmpty(), empfaengerText = empfaenger,
            ibans = ibans.map { it.filterNot(Char::isWhitespace).uppercase() }.distinct(), zahlungsart = wege.mapNotNull { (code, text) -> zahlungsart(code, text) }.distinct().singleOrNull(),
            zahlungsziel = ziel, nettoCent = netto?.cent(), steuerCent = steuer?.cent(), gesamtCent = gesamt?.cent(), offenCent = offen?.cent(),
            zeilen = zeilen.map { it.first }, hinweise = hinweise,
            texte = listOfNotNull(aussteller) + lieferung?.texte().orEmpty() + empfaenger + zeilen.flatMap { it.second } + hinweise
        )
    }

    private fun zeile(artikel: Element?, menge: Element?, satz: Element?, summe: Element?): Pair<ERechnung.Zeile, List<String>>? {
        val name = artikel?.wert("Name") ?: artikel?.wert("Description") ?: "Position"
        val netto = summe?.cent() ?: return null
        return ERechnung.Zeile(name, menge?.zahl() ?: BigDecimal.ONE, netto, satz?.zahl()?.takeIf { it.signum() >= 0 && it <= BigDecimal(100) }) to listOfNotNull(name, artikel?.wert("Description"))
    }

    /** UNTDID 1001: Gutschrift, Wertgutschrift und ihre Varianten. */
    private val gutschriften = setOf("81", "83", "381", "396", "532")

    /** UNTDID 4461. Unbekannte Schlüssel bleiben offen. */
    private fun zahlungsart(code: String?, text: String?): String? = when {
        text.orEmpty().contains("paypal", ignoreCase = true) -> "PayPal"
        code in setOf("30", "31", "42", "58") -> "Überweisung"
        code in setOf("49", "59") -> "Lastschrift"
        code == "54" -> "Kreditkarte"
        code == "55" -> "Girocard/EC"
        code == "10" -> "Bar"
        else -> null
    }

    private fun datum(text: String): LocalDate? = runCatching {
        if (text.length == 8) LocalDate.parse(text, DateTimeFormatter.BASIC_ISO_DATE) else LocalDate.parse(text.take(10))
    }.getOrNull()

    private fun anzeige(text: String): String? = datum(text)?.let { "Fällig am " + it.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) }

    private val zahl = Regex("""[+-]?\d{1,12}(\.\d{1,20})?""")
    private fun Element.zahl(): BigDecimal? = inhalt()?.takeIf(zahl::matches)?.let(::BigDecimal)
    private fun Element.cent(): Long? = zahl()?.movePointRight(2)?.setScale(0, RoundingMode.HALF_UP)?.toLong()

    private fun Node.name(): String = localName ?: nodeName.substringAfter(':')
    private fun Element.kindElemente(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
    private fun Element.kinder(name: String) = kindElemente().filter { it.name() == name }
    private fun Element.kind(vararg namen: String) = kindElemente().firstOrNull { it.name() in namen }
    private fun Element.nachfahren(vararg namen: String): List<Element> = kindElemente().flatMap { if (it.name() in namen) listOf(it) else it.nachfahren(*namen) }
    private fun Element.nachfahre(vararg namen: String) = nachfahren(*namen).firstOrNull()
    private fun Element.inhalt() = textContent?.trim()?.replace(Regex("\\s+"), " ")?.ifEmpty { null }
    private fun Element.wert(name: String) = kind(name)?.inhalt()
    /** Alle Texte ohne Schlüssel und Kennungen, je Feld eine Zeile. */
    private fun Element.texte(): List<String> = kindElemente().flatMap { kind ->
        if (kind.kindElemente().isNotEmpty()) kind.texte()
        else if (kind.name().let { it != "PostcodeCode" && (it.endsWith("ID") || it.endsWith("Code")) }) emptyList()
        else if (kind.name() == "DateTimeString") listOfNotNull(kind.inhalt()?.let(::anzeige))
        else listOfNotNull(kind.inhalt())
    }
}
