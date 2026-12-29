package com.example.ki

import com.example.api.ExtractedReceipt
import java.time.LocalDate

object ReceiptAnalysisValidator {
    val allowedMainCategories = setOf(
        "Anschaffungskosten",
        "Betriebs- / Nebenkosten",
        "Finanzierung, Kredite & Versicherungen",
        "Miete, Nebenkosten & Kaution",
        "Renovierungs- / Reparaturkosten & Investitionen",
        "Sonstige Ausgaben",
        "Sonstige Einnahmen"
    )

    fun errors(receipt: ExtractedReceipt): List<String> = buildList {
        if (receipt.aussteller.isBlank()) add("Aussteller fehlt.")
        if (!receipt.datum.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) ||
            runCatching { LocalDate.parse(receipt.datum) }.isFailure
        ) {
            add("Belegdatum fehlt oder ist nicht im Format JJJJ-MM-TT.")
        }
        if (!receipt.bruttobetrag.isFinite() || receipt.bruttobetrag <= 0.0) {
            add("Bruttobetrag fehlt oder ist ungültig.")
        }
        if (receipt.hauptkategorie !in allowedMainCategories) {
            add("Hauptkategorie ist nicht zulässig.")
        }
        if (receipt.unterkategorie.isBlank()) add("Unterkategorie fehlt.")
        if (!receipt.kontoNr.matches(Regex("\\d{4,8}"))) {
            add("Kontonummer fehlt oder ist ungültig.")
        }
        receipt.positionen.forEachIndexed { index, item ->
            if (item.bezeichnung.isBlank()) add("Position ${index + 1}: Bezeichnung fehlt.")
            if (!item.menge.isFinite() || item.menge <= 0.0) {
                add("Position ${index + 1}: Menge ist ungültig.")
            }
            if (!item.einzelpreis.isFinite() || item.einzelpreis < 0.0) {
                add("Position ${index + 1}: Einzelpreis ist ungültig.")
            }
            if (!item.gesamtpreis.isFinite() || item.gesamtpreis < 0.0) {
                add("Position ${index + 1}: Gesamtpreis ist ungültig.")
            }
            if (item.hauptkategorie !in allowedMainCategories) {
                add("Position ${index + 1}: Hauptkategorie ist nicht zulässig.")
            }
            if (item.unterkategorie.isBlank()) add("Position ${index + 1}: Unterkategorie fehlt.")
            if (!item.kontoNr.matches(Regex("\\d{4,8}"))) {
                add("Position ${index + 1}: Kontonummer ist ungültig.")
            }
        }
    }
}
