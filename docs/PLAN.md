# ImmoPilot – Umbauplan

Ziel: neues Design für Handy und Tablet, leicht erweiterbar, später KI-Assistent, API und MCP.
Die App bleibt nach jedem Schritt benutzbar. Design-Vorlagen: `docs/design/` (siehe `docs/design/README.md`).

## Phase 1 – Absichern und Fundament
- [ ] 1. Ausgangsstand prüfen: alle Prüfungen ausführen, Ergebnis im Protokoll festhalten. Nichts ändern.
- [ ] 2. Überblick: für `ReceiptAppUi.kt` und `ReceiptViewModel.kt` in `docs/CODE_MAP.md` ergänzen, welcher Screen wo liegt.
- [ ] 3. Design-Grundlagen: Farben, Schrift, Abstände und Grundbauteile (Karte, Listenzeile, Knopf) in `ui/theme` und `Ui2Components.kt` an die Vorlagen angleichen.
- [ ] 4. Adaptives Gerüst: untere Leiste auf dem Handy, linke Leiste ab Tablet-Breite. (Ändert die globale Navigation: dieser Schritt ist der ausdrückliche Auftrag dafür.)

## Phase 2 – Seite für Seite (jeweils neues Design + eigene Datei)
- [ ] 5. Hilfe und „Über ImmoPilot“
- [ ] 6. Immobilienübersicht
- [ ] 7. Einheitenübersicht und Einheit-Detail
- [ ] 8. Neue Immobilie anlegen
- [ ] 9. Datensicherung mit Unterseiten (nur Oberfläche, Sicherungslogik unverändert)
- [ ] 10. Übersicht (Startseite) mit Diagrammen
- [ ] 11. Weitere Seiten auflisten und hier als einzelne Schritte eintragen

## Phase 3 – Funktionsbausteine
- [ ] 12. Anwendungsschicht entwerfen (Kurzbeschreibung in `docs/`, noch kein Umbau)
- [ ] 13. Erster Bereich: Mieteingänge als Funktionsbausteine mit Tests
- [ ] 14. Gemeinsame Schnittstelle für KI-Anbieter (Gemini, OpenAI)

## Phase 4 – KI-Assistent (erst nach Phase 3 im Detail planen)
- [ ] 15. Nur lesen und antworten
- [ ] 16. Vorschläge, die der Nutzer bestätigt, mit Protokoll und Rückgängig
- [ ] 17. Ausgewählte Routineaufgaben selbstständig. Löschen, Senden und Steuerfreigaben immer nur mit Bestätigung.

## Phase 5 – API und MCP (eigener Auftrag nötig)
Vorher entscheiden: Wird ein Server gebraucht? Siehe `docs/COMMERCIAL_WEB_READINESS_ARCHITECTURE.md`.

## Offene Fragen

## Protokoll
