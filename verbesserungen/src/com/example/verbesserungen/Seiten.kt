package com.example.verbesserungen

/** Verständliche Namen für die festen Seitenkennungen. Unbekannte Kennungen werden unverändert gezeigt. */
internal object Seiten {
    private val namen = mapOf(
        "dashboard" to "Start", "receipts_list" to "Belege", "add_receipt" to "Beleg erfassen", "receipt_detail" to "Belegdetails", "receipt_review" to "Beleg prüfen",
        "more" to "Mehr", "bank" to "Bank", "bank_transaction_detail" to "Buchungsdetails", "bank_split" to "Buchung aufteilen", "bank_rules" to "Bankregeln",
        "ledger" to "Einnahmen & Ausgaben", "rent" to "Mieteingänge", "rent_plan" to "Mietverlauf", "documents" to "Dokumentenakte", "document_detail" to "Dokumentdetail",
        "properties" to "Immobilien", "property_object" to "Immobilie", "property_section" to "Bereich einer Immobilie", "property_data" to "Stammdaten",
        "property_details_editor" to "Stammdaten bearbeiten", "property_wizard" to "Neue Immobilie", "property_tasks_page" to "Aufgaben & Fristen",
        "units" to "Einheiten", "unit_detail" to "Einheit", "loans" to "Darlehen", "loan_editor" to "Darlehen bearbeiten",
        "utility_statement" to "Nebenkostenabrechnung", "utility_saved_page" to "Gespeicherte Abrechnung", "utility_year" to "Nebenkosten: Jahr",
        "tax_overview" to "Steuerliche Übersicht", "tax_assistant" to "Anlage-V-Assistent", "anlage_v_preview" to "Anlage V – Vorschau", "afa_portfolio" to "AfA Gebäude",
        "renovation_overview" to "Sanierungs-Monitor", "renovation_cases" to "Prüffälle", "renovation_measure_detail" to "Sanierungsmaßnahme",
        "datev" to "DATEV Export", "logbook" to "Fahrtenbuch", "logbook_overview" to "Fahrtenbuch", "logbook_trips" to "Alle Fahrten", "logbook_trip" to "Gespeicherte Fahrt",
        "logbook_entry" to "Neue Fahrt", "logbook_suggestions" to "Fahrtvorschläge", "logbook_standard_routes" to "Standardrouten",
        "gehirn" to "Gedächtnis", "gehirn_detail" to "Gedächtnis: Eintrag", "backup" to "Daten & Sicherung", "help_faq" to "Hilfe", "about" to "Über ImmoPilot",
        "receipt_step_category" to "Beleg: Kategorie wählen",
        "settings_overview" to "Einstellungen", "settings_ki" to "KI-Einstellungen"
    )
    fun name(kennung: String) = namen[kennung] ?: kennung

    /** Hauptseiten und ihre Kopfzeile sind dieselbe Seite. */
    fun hauptseite(screen: com.example.ui.AppScreen) = when (screen) {
        com.example.ui.AppScreen.RENT_OVERVIEW -> "rent"
        com.example.ui.AppScreen.TAX_CALCULATOR -> "tax_overview"
        com.example.ui.AppScreen.DATEV_EXPORT -> "datev"
        com.example.ui.AppScreen.LOGBOOK -> "logbook_overview"
        else -> screen.name.lowercase()
    }
}
