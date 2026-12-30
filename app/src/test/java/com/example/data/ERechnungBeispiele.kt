package com.example.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile

/** Erfundene E-Rechnungen in den verbreiteten Schreibweisen. */
internal object ERechnungBeispiele {
    fun cii(nummer: String = "RE-2026-118", art: String = "380", netto: String = "205.88", steuer: String = "39.12", brutto: String = "245.00", offen: String = brutto,
        zweiteZeile: String = "55.88", waehrung: String = "EUR", zahlweg: String = "58") = """<?xml version="1.0" encoding="UTF-8"?>
<rsm:CrossIndustryInvoice xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100" xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100" xmlns:udt="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100">
<rsm:ExchangedDocument><ram:ID>$nummer</ram:ID><ram:TypeCode>$art</ram:TypeCode><ram:IssueDateTime><udt:DateTimeString format="102">20261118</udt:DateTimeString></ram:IssueDateTime>
<ram:IncludedNote><ram:Content>Vielen Dank (für Ihren Auftrag) \ Größe</ram:Content></ram:IncludedNote></rsm:ExchangedDocument>
<rsm:SupplyChainTradeTransaction>
${zeileCii("Dachrinne reinigen", "2.0000", "150.00")}${zeileCii("Fallrohr am Dach", "1", zweiteZeile)}
<ram:ApplicableHeaderTradeAgreement><ram:SellerTradeParty><ram:Name>Dachbau Muster GmbH</ram:Name><ram:PostalTradeAddress><ram:PostcodeCode>12345</ram:PostcodeCode><ram:LineOne>Werkweg 5</ram:LineOne><ram:CityName>Musterstadt</ram:CityName><ram:CountryID>DE</ram:CountryID></ram:PostalTradeAddress></ram:SellerTradeParty>
<ram:BuyerTradeParty><ram:Name>Erika Beispiel</ram:Name><ram:PostalTradeAddress><ram:PostcodeCode>12345</ram:PostcodeCode><ram:LineOne>Privatweg 9</ram:LineOne><ram:CityName>Musterstadt</ram:CityName></ram:PostalTradeAddress></ram:BuyerTradeParty></ram:ApplicableHeaderTradeAgreement>
<ram:ApplicableHeaderTradeDelivery><ram:ShipToTradeParty><ram:PostalTradeAddress><ram:PostcodeCode>12345</ram:PostcodeCode><ram:LineOne>Musterstr. 12</ram:LineOne><ram:CityName>Musterstadt</ram:CityName></ram:PostalTradeAddress></ram:ShipToTradeParty></ram:ApplicableHeaderTradeDelivery>
<ram:ApplicableHeaderTradeSettlement><ram:InvoiceCurrencyCode>$waehrung</ram:InvoiceCurrencyCode><ram:SpecifiedTradeSettlementPaymentMeans><ram:TypeCode>$zahlweg</ram:TypeCode><ram:PayeePartyCreditorFinancialAccount><ram:IBANID>DE02 1203 0000 0000 2020 51</ram:IBANID></ram:PayeePartyCreditorFinancialAccount></ram:SpecifiedTradeSettlementPaymentMeans>
<ram:SpecifiedTradePaymentTerms><ram:DueDateDateTime><udt:DateTimeString format="102">20261202</udt:DateTimeString></ram:DueDateDateTime></ram:SpecifiedTradePaymentTerms>
<ram:SpecifiedTradeSettlementHeaderMonetarySummation><ram:LineTotalAmount>$netto</ram:LineTotalAmount><ram:TaxBasisTotalAmount>$netto</ram:TaxBasisTotalAmount><ram:TaxTotalAmount currencyID="EUR">$steuer</ram:TaxTotalAmount><ram:GrandTotalAmount>$brutto</ram:GrandTotalAmount><ram:DuePayableAmount>$offen</ram:DuePayableAmount></ram:SpecifiedTradeSettlementHeaderMonetarySummation></ram:ApplicableHeaderTradeSettlement>
</rsm:SupplyChainTradeTransaction></rsm:CrossIndustryInvoice>
"""

    private fun zeileCii(name: String, menge: String, netto: String) = """<ram:IncludedSupplyChainTradeLineItem><ram:SpecifiedTradeProduct><ram:Name>$name</ram:Name></ram:SpecifiedTradeProduct><ram:SpecifiedLineTradeDelivery><ram:BilledQuantity unitCode="C62">$menge</ram:BilledQuantity></ram:SpecifiedLineTradeDelivery><ram:SpecifiedLineTradeSettlement><ram:ApplicableTradeTax><ram:TypeCode>VAT</ram:TypeCode><ram:RateApplicablePercent>19.00</ram:RateApplicablePercent></ram:ApplicableTradeTax><ram:SpecifiedTradeSettlementLineMonetarySummation><ram:LineTotalAmount>$netto</ram:LineTotalAmount></ram:SpecifiedTradeSettlementLineMonetarySummation></ram:SpecifiedLineTradeSettlement></ram:IncludedSupplyChainTradeLineItem>"""

    fun ubl(wurzel: String = "Invoice") = """<?xml version="1.0" encoding="UTF-8"?>
<$wurzel xmlns="urn:oasis:names:specification:ubl:schema:xsd:$wurzel-2" xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2" xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
<cbc:ID>2026/77</cbc:ID><cbc:IssueDate>2026-11-05</cbc:IssueDate><cbc:DueDate>2026-11-19</cbc:DueDate><cbc:DocumentCurrencyCode>EUR</cbc:DocumentCurrencyCode>
<cac:AccountingSupplierParty><cac:Party><cac:PartyName><cbc:Name>Hausdienst</cbc:Name></cac:PartyName><cac:PartyLegalEntity><cbc:RegistrationName>Hausmeisterservice Beispiel UG</cbc:RegistrationName></cac:PartyLegalEntity></cac:Party></cac:AccountingSupplierParty>
<cac:AccountingCustomerParty><cac:Party><cac:PostalAddress><cbc:StreetName>Musterstraße 12</cbc:StreetName><cbc:CityName>Musterstadt</cbc:CityName></cac:PostalAddress></cac:Party></cac:AccountingCustomerParty>
<cac:PaymentMeans><cbc:PaymentMeansCode>59</cbc:PaymentMeansCode><cac:PaymentMandate><cac:PayerFinancialAccount><cbc:ID>DE89370400440532013000</cbc:ID></cac:PayerFinancialAccount></cac:PaymentMandate></cac:PaymentMeans>
<cac:TaxTotal><cbc:TaxAmount currencyID="EUR">13.57</cbc:TaxAmount></cac:TaxTotal>
<cac:LegalMonetaryTotal><cbc:TaxExclusiveAmount>71.43</cbc:TaxExclusiveAmount><cbc:TaxInclusiveAmount>85.00</cbc:TaxInclusiveAmount><cbc:PayableAmount>85.00</cbc:PayableAmount></cac:LegalMonetaryTotal>
<cac:${if (wurzel == "Invoice") "InvoiceLine" else "CreditNoteLine"}><cbc:${if (wurzel == "Invoice") "InvoicedQuantity" else "CreditedQuantity"} unitCode="MON">1</cbc:${if (wurzel == "Invoice") "InvoicedQuantity" else "CreditedQuantity"}><cbc:LineExtensionAmount>71.43</cbc:LineExtensionAmount><cac:Item><cbc:Name>Treppenhausreinigung</cbc:Name><cac:ClassifiedTaxCategory><cbc:Percent>19</cbc:Percent></cac:ClassifiedTaxCategory></cac:Item></cac:${if (wurzel == "Invoice") "InvoiceLine" else "CreditNoteLine"}>
</$wurzel>"""

    val zugferd1 = """<?xml version="1.0"?><rsm:CrossIndustryDocument xmlns:rsm="urn:ferd:CrossIndustryDocument:invoice:1p0" xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:12" xmlns:udt="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:15">
<rsm:HeaderExchangedDocument><ram:ID>471</ram:ID><ram:TypeCode>380</ram:TypeCode><ram:IssueDateTime><udt:DateTimeString format="102">20261015</udt:DateTimeString></ram:IssueDateTime></rsm:HeaderExchangedDocument>
<rsm:SpecifiedSupplyChainTradeTransaction><ram:ApplicableSupplyChainTradeAgreement><ram:SellerTradeParty><ram:Name>Schornsteinfeger Beispiel</ram:Name></ram:SellerTradeParty></ram:ApplicableSupplyChainTradeAgreement>
<ram:ApplicableSupplyChainTradeSettlement><ram:InvoiceCurrencyCode>EUR</ram:InvoiceCurrencyCode><ram:SpecifiedTradeSettlementMonetarySummation><ram:GrandTotalAmount currencyID="EUR">64.20</ram:GrandTotalAmount></ram:SpecifiedTradeSettlementMonetarySummation></ram:ApplicableSupplyChainTradeSettlement></rsm:SpecifiedSupplyChainTradeTransaction></rsm:CrossIndustryDocument>"""

    /** PDF mit Anhängen, geschrieben von einer fremden PDF-Bibliothek. */
    fun pdf(vararg anhaenge: Pair<String, ByteArray>, gepackt: Boolean = true): ByteArray = PDDocument().use { document ->
        document.addPage(PDPage())
        val dateien = anhaenge.associate { (name, inhalt) ->
            name to PDComplexFileSpecification().apply {
                file = name
                embeddedFile = if (gepackt) PDEmbeddedFile(document, ByteArrayInputStream(inhalt), org.apache.pdfbox.cos.COSName.FLATE_DECODE) else PDEmbeddedFile(document, ByteArrayInputStream(inhalt))
            }
        }
        document.documentCatalog.names = PDDocumentNameDictionary(document.documentCatalog).apply { embeddedFiles = PDEmbeddedFilesNameTreeNode().apply { names = dateien } }
        ByteArrayOutputStream().also(document::save).toByteArray()
    }
}
