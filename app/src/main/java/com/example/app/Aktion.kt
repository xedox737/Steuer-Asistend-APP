package com.example.app

/** Wie viel eine Aktion bewirken kann. Danach richtet sich, ob ein Assistent vorher fragen muss. */
enum class Gefahrenstufe {
    LESEN,
    /** Ändert Daten: der Assistent schlägt vor, der Nutzer bestätigt. */
    AENDERN,
    /** Löschen, Senden, Steuerfreigabe: immer nur mit ausdrücklicher Bestätigung. */
    KRITISCH
}

/** Eine fachliche Aktion, die Oberfläche, KI-Assistent und spätere Schnittstellen gemeinsam nutzen. */
interface Aktion<in Eingabe, out Ergebnis> {
    val stufe: Gefahrenstufe
    suspend fun ausfuehren(eingabe: Eingabe): Ergebnis
}
