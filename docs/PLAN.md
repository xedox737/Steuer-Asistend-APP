# ImmoPilot – Umbauplan

Ziel: neues Design für Handy und Tablet, leicht erweiterbar, später KI-Assistent, API und MCP.
Die App bleibt nach jedem Schritt benutzbar. Design-Vorlagen: `docs/design/` (siehe `docs/design/README.md`).

## Phase 1 – Absichern und Fundament
- [ ] 1. Ausgangsstand prüfen: alle Prüfungen ausführen, Ergebnis im Protokoll festhalten. Nichts ändern.
- [x] 2. Überblick: für `ReceiptAppUi.kt` und `ReceiptViewModel.kt` in `docs/CODE_MAP.md` ergänzen, welcher Screen wo liegt.
- [ ] 3. Design-Grundlagen: Farben, Schrift, Abstände und Grundbauteile (Karte, Listenzeile, Knopf) in `ui/theme` und `Ui2Components.kt` an die Vorlagen angleichen.
- [ ] 4. Adaptives Gerüst: untere Leiste auf dem Handy, linke Leiste ab Tablet-Breite. (Ändert die globale Navigation: dieser Schritt ist der ausdrückliche Auftrag dafür.)

## Phase 2 – Seite für Seite (jeweils neues Design + eigene Datei)
- [ ] 5. Hilfe und „Über ImmoPilot“
- [ ] 6. Immobilienübersicht
- [ ] 7. Einheitenübersicht und Einheit-Detail
- [ ] 8. Neue Immobilie anlegen
- [ ] 9. Datensicherung mit Unterseiten (nur Oberfläche, Sicherungslogik unverändert)
- [ ] 10. Übersicht (Startseite) mit Diagrammen
- [x] 11. Weitere Seiten auflisten und hier als einzelne Schritte eintragen
- [ ] 11a. Belege: Liste, ohne Treffer, Beleg prüfen
- [ ] 11b. Scannen, Aufteilen, Buchung
- [ ] 11c. Dokumente und Dokument prüfen
- [ ] 11d. Bank, Bankregel (Buchungslisten-Logik unverändert)
- [ ] 11e. Mieteingänge, Mietverlauf, Einnahmen/Ausgaben
- [ ] 11f. Darlehen, Darlehensübersicht, AfA
- [ ] 11g. Steuer, Steuerrechner, DATEV, DATEV-Historie (Exportlogik unverändert)
- [ ] 11h. Fahrtenbuch und Neue Fahrt
- [ ] 11i. Objekt, Stammdaten, Sanierung, Aufgaben
- [ ] 11j. Mehr, Einstellungen, Darstellung, KI-Anbieter, Datenpflege, Papierkorb
- [ ] 11k. Nebenkostenabrechnung als eigenes Modul (vorher prüfen, was `generateTenantUtilityStatement` schon kann)

## Phase 3 – Funktionsbausteine
- [x] 12. Anwendungsschicht entwerfen (Kurzbeschreibung in `docs/`, noch kein Umbau)
- [ ] 13. Erster Bereich: Mieteingänge als Funktionsbausteine mit Tests
- [ ] 14. Gemeinsame Schnittstelle für KI-Anbieter (Gemini, OpenAI)

## Phase 4 – KI-Assistent (erst nach Phase 3 im Detail planen)
- [ ] 15. Nur lesen und antworten
- [ ] 16. Vorschläge, die der Nutzer bestätigt, mit Protokoll und Rückgängig
- [ ] 17. Ausgewählte Routineaufgaben selbstständig. Löschen, Senden und Steuerfreigaben immer nur mit Bestätigung.

## Phase 5 – API und MCP (eigener Auftrag nötig)
Vorher entscheiden: Wird ein Server gebraucht? Siehe `docs/COMMERCIAL_WEB_READINESS_ARCHITECTURE.md`.

## Offene Fragen
- Schritt 1 ist offen (Stand 24.12.2026): `dl.google.com` ist jetzt erreichbar. In der Cloud-Umgebung fehlen noch Gradle 9.3.1 (vorhanden: 8.14.3), Java 17 und das Android-SDK (Plattform `android-36.1`, Build-Tools, Platform-Tools). Java 21 ist vorhanden. Darf das installiert werden? Bis dahin sind `testDebugUnitTest`, `lintDebug`, `assembleDebug` und `assembleDebugAndroidTest` dort nicht gelaufen.
  - Bereits geprüft auf `fc3400f`: `git diff --check` und 72 Python-Tests unter `.github/scripts/tests` bestanden. App-Code identisch mit `main` (`cc25402`).
  - Ersatznachweis für `main` `cc25402`: GitHub-Lauf „Android CI“ 51181337001 grün (1898 Unit-Tests ohne Fehler und ohne Auslassung, Lint, Debug-APK, 79 Emulatortests). Für `umbau` selbst gibt es keinen CI-Lauf.
  - Emulatortests gehen in der Cloud-Umgebung nicht (kein `/dev/kvm`), nur über GitHub Actions.

## Protokoll
- 24.12.2026, Schritt 2: Screen-Übersicht in `docs/CODE_MAP.md`. Nur Dokumentation, `git diff --check`; keine Build-Prüfung.
- 24.12.2026, Schritt 11: Restliche Seiten als 11a–11k eingetragen. Nur Dokumentation.
- 24.12.2026, Schritt 12: Entwurf `docs/ANWENDUNGSSCHICHT.md`. Nur Dokumentation.
