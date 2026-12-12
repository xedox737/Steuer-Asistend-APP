package com.example.data

import org.junit.Assert.*
import org.junit.Test

class UserDocumentExportTest {
    private val receipt = Receipt(aussteller = "Hornbach", datum = "2026-03-15", uhrzeit = "",
        bruttobetrag = 120.0, hauptkategorie = "Renovierungs- / Reparaturkosten & Investitionen",
        unterkategorie = "Elektro", kontoNr = "", beschreibung = "", wohneinheit = "OG-L",
        internalId = "stable-id", displayId = "BLG-000123")

    @Test fun multipleAttachmentsUseCurrentMetadataAndRetainOriginalExtension() {
        assertEquals("2026/Ausgaben/Elektro/2026-03-15_OG-L_Hornbach_Elektro_BLG-000123_02.jpeg",
            UserDocumentExport.receiptPath(receipt, 1, 2, "jpeg"))
        val edited = receipt.copy(wohneinheit = "Gesamtobjekt / Allgemein", unterkategorie = "Dach")
        assertEquals("2026/Ausgaben/Dach/2026-03-15_ALLG_Hornbach_Dach_BLG-000123.pdf",
            UserDocumentExport.receiptPath(edited, 0, 1, "pdf"))
    }

    @Test fun missingUnitIsExplicitAndSegmentsCannotEscapeOrExceedFileLimits() {
        val path = UserDocumentExport.receiptPath(receipt.copy(wohneinheit = "", aussteller = "../" + "界".repeat(150)), 0, 1, "png")
        assertTrue(path.contains("Einheit-fehlt"))
        assertFalse(path.contains("../"))
        assertTrue(path.substringAfterLast('/').toByteArray().size < 255)
    }
}
