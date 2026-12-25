package com.example.app.fahrtenbuch

import com.example.data.LogbookTrip
import com.example.data.Receipt
import org.junit.Assert.assertEquals
import org.junit.Test

class FahrtvorschlaegeTest {
    private fun beleg(id: Int, aussteller: String = "Amt", datum: String = "2026-03-01", kategorie: String = "", text: String = "") = Receipt(
        id = id, aussteller = aussteller, datum = datum, uhrzeit = "", bruttobetrag = 1.0, hauptkategorie = kategorie, unterkategorie = "", kontoNr = "", beschreibung = text)

    @Test fun nurPassendeBelegeOhneFahrtUndMitGueltigemDatum() {
        val belege = listOf(beleg(1, "BAUHAUS Freudenstadt"), beleg(2), beleg(3, kategorie = "Sanierung"), beleg(4, text = "Material für WE01"),
            beleg(5, "Hornbach"), beleg(6, "Toom", datum = "2026-02-31"), beleg(7, "Toom", datum = ""))
        val fahrt = LogbookTrip(sourceReceiptId = 5, date = "2026-03-01", purpose = "Einkauf", startAddress = "A", destinationAddress = "B",
            taxDistanceKm = 1.0, kilometerSource = "MANUELL", createdAt = "", updatedAt = "")
        assertEquals(listOf(1, 3, 4), fahrtvorschlaege(belege, listOf(fahrt)).map { it.id })
    }
}
