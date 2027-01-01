package com.example.app.dokumente

import com.example.data.DocumentReviewStatus
import com.example.data.ManagedDocument
import com.example.data.ManagedDocumentType

/** Feste Ordner der Übersicht, in der gezeigten Reihenfolge. */
enum class Dokumentordner(val titel: String, val inhalt: String) {
    MIETE("Mietverträge", "Verträge, Übergabeprotokolle"),
    KAUF("Kauf & Grundbuch", "Kaufvertrag, Notar, Exposé"),
    STEUERN("Versicherung & Steuern", "Policen, Grundsteuer"),
    DARLEHEN("Darlehen", "Verträge, Zinsbescheinigungen"),
    BAU("Bau & Sanierung", "Grundriss, Energieausweis, PV"),
    SONSTIGES("Sonstiges", "Rechnungen und alles Übrige"),
    /** Gehören zu einem Beleg und werden dort bearbeitet und gelöscht. */
    BELEGE("Originale deiner Belege", "Stehen auch unter Belege")
}

internal object Dokumentart {
    fun von(dokument: ManagedDocument): ManagedDocumentType =
        runCatching { ManagedDocumentType.valueOf(dokument.documentType) }.getOrDefault(ManagedDocumentType.SONSTIGES)

    fun name(art: ManagedDocumentType): String = when (art) {
        ManagedDocumentType.KAUFVERTRAG -> "Kaufvertrag"
        ManagedDocumentType.NOTARUNTERLAGE -> "Notarunterlage"
        ManagedDocumentType.GRUNDBUCHAUSZUG -> "Grundbuchauszug"
        ManagedDocumentType.ENERGIEAUSWEIS -> "Energieausweis"
        ManagedDocumentType.MIETVERTRAG -> "Mietvertrag"
        ManagedDocumentType.UEBERGABEPROTOKOLL -> "Übergabeprotokoll"
        ManagedDocumentType.DARLEHENSVERTRAG -> "Darlehensvertrag"
        ManagedDocumentType.ZINSBESCHEINIGUNG -> "Zinsbescheinigung"
        ManagedDocumentType.VERSICHERUNGSPOLICE -> "Versicherung"
        ManagedDocumentType.GRUNDSTEUERDOKUMENT -> "Grundsteuer"
        ManagedDocumentType.KAUFPREISAUFTEILUNG -> "Kaufpreisaufteilung"
        ManagedDocumentType.RECHNUNG -> "Rechnung"
        ManagedDocumentType.KASSENBON -> "Kassenbon"
        ManagedDocumentType.SANIERUNGSUNTERLAGE -> "Sanierungsunterlage"
        ManagedDocumentType.BAUUNTERLAGE -> "Bauunterlage"
        ManagedDocumentType.GRUNDRISS -> "Grundriss"
        ManagedDocumentType.WOHNFLAECHENBERECHNUNG -> "Wohnflächenberechnung"
        ManagedDocumentType.PV_UNTERLAGE -> "Photovoltaik-Unterlage"
        ManagedDocumentType.SONSTIGES -> "Sonstiges"
    }

    /** Eine gewählte Art gilt immer. Nur wo keine gewählt ist, darf der Inhalt „Exposé“ sagen. */
    fun istExpose(dokument: ManagedDocument): Boolean = von(dokument) == ManagedDocumentType.SONSTIGES &&
        listOf(dokument.title, dokument.originalFilename, dokument.ocrText.take(600)).any { it.contains("exposé", true) || it.contains("expose", true) }

    fun bezeichnung(dokument: ManagedDocument): String = if (istExpose(dokument)) "Exposé" else name(von(dokument))

    fun istRechnung(dokument: ManagedDocument): Boolean = von(dokument) in setOf(ManagedDocumentType.RECHNUNG, ManagedDocumentType.KASSENBON)
}

/** Ein Dokument mit den Namen, unter denen der Nutzer es kennt. */
internal data class Dokumenteintrag(
    val dokument: ManagedDocument, val titel: String, val immobilie: String = "", val einheit: String = "", val mieter: String = ""
) {
    val art: String get() = Dokumentart.bezeichnung(dokument)
    val ordner: Dokumentordner get() = Dokumentliste.ordner(dokument)
}

internal object Dokumentliste {
    fun istBelegoriginal(dokument: ManagedDocument): Boolean = !dokument.receiptInternalId.isNullOrBlank()

    fun istGeprueft(dokument: ManagedDocument): Boolean =
        dokument.reviewStatus == DocumentReviewStatus.GEPRUEFT.name || dokument.reviewStatus == DocumentReviewStatus.UEBERNOMMEN.name

    /** Belegoriginale werden am Beleg geprüft und zählen hier nicht. */
    fun istZuPruefen(dokument: ManagedDocument): Boolean = !istBelegoriginal(dokument) && !istGeprueft(dokument)

    fun ordner(dokument: ManagedDocument): Dokumentordner = when {
        istBelegoriginal(dokument) -> Dokumentordner.BELEGE
        Dokumentart.istExpose(dokument) -> Dokumentordner.KAUF
        else -> when (Dokumentart.von(dokument)) {
            ManagedDocumentType.MIETVERTRAG, ManagedDocumentType.UEBERGABEPROTOKOLL -> Dokumentordner.MIETE
            ManagedDocumentType.KAUFVERTRAG, ManagedDocumentType.NOTARUNTERLAGE, ManagedDocumentType.GRUNDBUCHAUSZUG,
            ManagedDocumentType.KAUFPREISAUFTEILUNG -> Dokumentordner.KAUF
            ManagedDocumentType.VERSICHERUNGSPOLICE, ManagedDocumentType.GRUNDSTEUERDOKUMENT -> Dokumentordner.STEUERN
            ManagedDocumentType.DARLEHENSVERTRAG, ManagedDocumentType.ZINSBESCHEINIGUNG -> Dokumentordner.DARLEHEN
            ManagedDocumentType.ENERGIEAUSWEIS, ManagedDocumentType.SANIERUNGSUNTERLAGE, ManagedDocumentType.BAUUNTERLAGE,
            ManagedDocumentType.GRUNDRISS, ManagedDocumentType.WOHNFLAECHENBERECHNUNG, ManagedDocumentType.PV_UNTERLAGE -> Dokumentordner.BAU
            ManagedDocumentType.RECHNUNG, ManagedDocumentType.KASSENBON, ManagedDocumentType.SONSTIGES -> Dokumentordner.SONSTIGES
        }
    }

    /** Jedes Wort muss vorkommen, egal ob in Titel, Inhalt, Zuordnung oder Mietername. */
    fun suche(eintraege: List<Dokumenteintrag>, suchtext: String): List<Dokumenteintrag> {
        val woerter = suchtext.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        if (woerter.isEmpty()) return eintraege
        return eintraege.filter { eintrag ->
            val felder = listOf(eintrag.titel, eintrag.dokument.title, eintrag.dokument.originalFilename, eintrag.dokument.ocrText, eintrag.art,
                eintrag.immobilie, eintrag.einheit, eintrag.mieter)
            woerter.all { wort -> felder.any { it.contains(wort, ignoreCase = true) } }
        }
    }
}
