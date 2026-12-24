# ImmoPilot – Umbauplan

Ziel: neues Design für Handy und Tablet, leicht erweiterbar, später KI-Assistent, API und MCP.
Die App bleibt nach jedem Schritt benutzbar. Design-Vorlagen: `docs/design/` (siehe `docs/design/README.md`).

## Phase 1 – Absichern und Fundament
- [x] 1. Ausgangsstand prüfen: alle Prüfungen ausführen, Ergebnis im Protokoll festhalten. Nichts ändern.
- [x] 2. Überblick: für `ReceiptAppUi.kt` und `ReceiptViewModel.kt` in `docs/CODE_MAP.md` ergänzen, welcher Screen wo liegt.
- [x] 3. Design-Grundlagen: Farben, Schrift, Abstände und Grundbauteile (Karte, Listenzeile, Knopf) in `ui/theme` und `Ui2Components.kt` an die Vorlagen angleichen.
- [x] 4. Adaptives Gerüst: untere Leiste auf dem Handy, linke Leiste ab Tablet-Breite. (Ändert die globale Navigation: dieser Schritt ist der ausdrückliche Auftrag dafür.)

## Phase 2 – Seite für Seite (jeweils neues Design + eigene Datei)
- [x] 5. Hilfe und „Über ImmoPilot“
- [x] 6. Immobilienübersicht
- [x] 7. Einheitenübersicht und Einheit-Detail
- [x] 8. Neue Immobilie anlegen
- [x] 9. Datensicherung mit Unterseiten (nur Oberfläche, Sicherungslogik unverändert)
- [x] 10. Übersicht (Startseite) mit Diagrammen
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
- Keine.

## Protokoll
- 24.12.2026, Schritt 2: Screen-Übersicht in `docs/CODE_MAP.md`. Nur Dokumentation, `git diff --check`; keine Build-Prüfung.
- 24.12.2026, Schritt 11: Restliche Seiten als 11a–11k eingetragen. Nur Dokumentation.
- 24.12.2026, Schritt 12: Entwurf `docs/ANWENDUNGSSCHICHT.md`. Nur Dokumentation.
- 24.12.2026, Schritt 1: Ausgangsstand `ef350eb` geprüft (App-Code identisch mit `main` `cc25402`), alles bestanden. Java 21: `testDebugUnitTest` 1898 Tests, 0 Fehler, 0 ausgelassen, danach `verify-test-execution.py`. Java 17: `lintDebug` (0 Fehler, 210 Warnungen), `assembleDebug`, `assembleDebugAndroidTest`. Dazu 72 Python-Tests der CI-Skripte und `git diff --check`. Emulatortests hier nicht möglich (kein `/dev/kvm`); Nachweis für `main`: GitHub-Lauf 51181337001, 79 Tests grün. Hinweis: Der Testlauf überschreibt `app/src/test/screenshots/greeting.png` und legt `app/app/` an; beides nicht committen.
- 24.12.2026, Schritt 3: Farben (hell und dunkel, Statusfarben), Schriftstufen, Radien und Abstände nach `docs/design/` in `ui/theme`; in `Ui2Components.kt` neu `Ui2Card`, `Ui2ListRow`, `Ui2RowDivider`, `Ui2PrimaryButton`, `Ui2SecondaryButton`, `Ui2Tone`, bestehende Bauteile angeglichen. Die Farbkonstanten in `ReceiptAppUi.kt` verweisen auf die Palette. Alles bestanden: 1904 Unit-Tests (6 neu, u. a. Kontrast hell/dunkel, Handy/Tablet, Schrift 150 %), Lint 0 Fehler/210 Warnungen, Debug- und Test-APK, `git diff --check`. Emulatortests nicht gelaufen. Noch offen für die Seitenschritte: fest verdrahtete Farben (z. B. `Color.White`) und Schriftgrößen, deshalb ist der Dunkelmodus noch nicht durchgängig; die dunklen Töne für Grün-, Rot- und Lila-Flächen sind ergänzt, weil die Vorlage nur die Startseite dunkel zeigt.
- 24.12.2026, Schritt 4: Neue Datei `PrimaryNavigationBars.kt` mit unterer Leiste (Handy, auch im Querformat) und linker Leiste (ab 600 dp Breite und 480 dp Höhe), beide nach Vorlage; `ReceiptAppUi` wählt die passende aus. Ziele, Zurück-Verhalten und Test-Tags unverändert; offene Unterseite bleibt beim Wechsel erhalten. Alles bestanden: 1913 Unit-Tests (9 neu), Lint 0 Fehler/210 Warnungen, Debug- und Test-APK, `git diff --check`. Emulatortests nicht gelaufen. Noch offen: Kopfbereich nicht verändert (braucht eigenen Auftrag); Seiteninhalte bleiben auf dem Tablet bis zu den Seitenschritten einspaltig mit höchstens 900 dp Breite.
- 24.12.2026, Schritt 5: Hilfe (`HelpInfoScreen.kt`, Inhalte und Suche in `HelpContent.kt`) und „Über ImmoPilot“ (`AboutScreen.kt`) nach Vorlage, auf dem Tablet zweispaltig; gemeinsames Seitengerüst `Ui2Page.kt`. Alle bisherigen Hilfefragen erhalten. Zurück führt aus verlinkten Seiten dorthin, wo sie geöffnet wurden. Auf ausdrücklichen Auftrag des Nutzers zusätzlich der Kopfbereich nach Vorlage (`AppHeader.kt`, auch im Beleg-Fenster). Ein bestehender Test erwartet jetzt den Untertitel der Vorlage. Alles bestanden: 1924 Unit-Tests (11 neu), Lint 0 Fehler/210 Warnungen, Debug- und Test-APK, `git diff --check`. Emulatortests nicht gelaufen. Noch offen: Kopfbereich und Leisten bleiben im Dunkelmodus hell, bis die übrigen Seiten umgestellt sind; „Sicherung wiederherstellen“ in der Hilfe öffnet die Datensicherung, nicht direkt die Unterseite.
- 24.12.2026, Schritt 6: Immobilienübersicht nach Vorlage in `PropertiesOverviewScreen.kt` (Aktiv/Archiv, Karten mit Bild, Belegung und Mietstand des Monats, auf dem Tablet zwei Spalten); neues Bauteil `Ui2SegmentedControl`. Altfehler behoben: Geöffnete archivierte Immobilien zeigten die Einheiten der ersten aktiven Immobilie; sie stehen jetzt im Archiv und werden zuerst über die neue Aktion `app/immobilien/ImmobilieReaktivieren.kt` zurückgeholt (ändert nur den Status). Mietberechnung unverändert. Alles bestanden: 1932 Unit-Tests (8 neu), Lint 0 Fehler/210 Warnungen, Debug- und Test-APK, `git diff --check`. Emulatortests nicht gelaufen. Noch offen: Karte „Nebenkostenabrechnung“ folgt mit Schritt 11k.
- 24.12.2026, Schritt 7: Einheitenübersicht (`UnitsOverviewScreen.kt`: Monatswahl, Zahlungsstand, Filter, auf dem Tablet Liste mit Vorschau) und Einheit-Detail (`UnitDetailScreen.kt`: Übersicht, Mieterverlauf, Dokumente) nach Vorlage; Anzeigeregeln in `UnitPresentation.kt`, Dialoge in `UnitDialogs.kt`. Neu: Wohnfläche und Zimmer an der Einheit bearbeiten. Mietberechnung und Speicherformat unverändert. Bei geplantem Auszug gilt die Einheit in der Anzeige bis zum Mietende als vermietet; Rückstände nach einem Auszug im laufenden Monat bleiben sichtbar. Drei Tests (zwei davon Emulatortests) suchen die Seiten jetzt über Test-Tags statt über weggefallene Überschriften. Alles bestanden: 1946 Unit-Tests (14 neu), Lint 0 Fehler/210 Warnungen, Debug- und Test-APK, `git diff --check`. Emulatortests nicht gelaufen. Noch offen: Telefon, E-Mail, Lage, Personen, Ausstattung, Zähler, Schlüssel und die Aufteilung der Nebenkosten aus der Vorlage fehlen, weil die App diese Daten noch nicht speichert (braucht eigenen Auftrag).
- 24.12.2026, Schritt 8: „Neue Immobilie“ als eigene Seite nach Vorlage (`PropertyCreationScreen.kt`) statt als Dialog. Entwurf, Prüfregeln und Anlegen in `app/immobilien/ImmobilieAnlegen.kt`; gespeichert wird unverändert über `createProperty`. Der Entwurf bleibt beim Drehen und beim Wechsel über die Navigation erhalten und endet nur durch Speichern oder „Verwerfen“. Fehler stehen am Feld, die Seite springt dorthin. Neu gemeldet: Darlehen ohne Betrag (wurde vorher stillschweigend verworfen). Vier bestehende Testdateien (zwei davon Emulatortests) erwarten jetzt die Seite mit „Schritt x von 5“ statt des Dialogs. Die Systemleisten-Abstände gelten in `ReceiptAppUi` als verbraucht, damit Seiten über der Tastatur nicht doppelt Platz lassen. Alles bestanden: 1959 Unit-Tests (13 neu), Lint 0 Fehler/210 Warnungen, Debug- und Test-APK, `git diff --check`. Emulatortests nicht gelaufen. Noch offen: Feldnamen stehen wie in der übrigen App im Feldrahmen statt darüber; Verhalten mit eingeblendeter Tastatur am Gerät prüfen.
- 24.12.2026, Schritt 9: Datensicherung und alle Unterseiten nach Vorlage, auf breiten Tablets zweispaltig (`BackupColumns` in `BackupDashboard.kt`; Eingaben und offene Dateiauswahlen behalten beim Drehen ihre Stelle). Sicherungslogik unverändert: alle Aufrufe an Controller, Dienst und ViewModel sind vorher und nachher gleich. Neu bedienbar: Sicherungsordner auch vor dem ersten Zeitplan auf „Sicherung planen“, dazu ein eigener Knopf „Zeitplan einrichten/ändern“. Bewusst anders als die Vorlage: Der Zeitplan wird weiter im bestehenden Dialog eingestellt (Vorlage: „Funktionsvorschlag“); vor dem Wiederherstellen steht weiter, dass der Bestand ersetzt wird und welche API-Schlüssel enthalten sind. Der Zurück-Text ist jetzt ein Pfeil mit Vorlesetext, zwei Testdateien (`MoreMenuComposeTest`, `HelpAboutComposeTest`) prüfen entsprechend diesen. Acht nicht mehr verwendete Bilder `backup_*.webp` entfernt. Alles bestanden: 1966 Unit-Tests (7 neu), Lint 0 Fehler/210 Warnungen, Debug- und Test-APK, `git diff --check`. Emulatortests nicht gelaufen.
- 24.12.2026, Schritt 10: Startseite nach Vorlage in `DashboardScreen.kt` (Cashflow mit Balkendiagramm, Ringe für Mieteingang und Vermietung, „Zu erledigen“, „Wohin das Geld ging“, Schnellaktionen, letzte Belege), auf dem Tablet zweispaltig. Rechenregeln in `app/uebersicht/Monatsuebersicht.kt`, Anzeigeregeln in `DashboardPresentation.kt`. Die Zahlen folgen dem gewählten Monat; das Diagramm zeigt nur ganze Monate. Kreditraten zählen nur aus bestätigten Bankzuordnungen; Zinsbelege ohne Bankbezug zählen nicht zusätzlich, wenn es für dieselbe Immobilie und dasselbe Jahr schon Raten gibt. Die Willkommenskarte entfällt nach Vorlage. Neue Diagrammfarben, zwei bestehende Unit-Testklassen und sieben Emulator-Testdateien suchen die Startseite jetzt über neue Texte oder Test-Tags. Java 21: 1985 Unit-Tests (19 neu). Im Gesamtlauf überschritt ein Test (`BankReverseMatchingComposeTest`, 1250 Buchungen) seine 10-Sekunden-Grenze, weil gleichzeitig zwei weitere Builds liefen; ohne Nebenlast auf demselben Stand bestanden (1,8 s), die übrigen 1984 bestanden im Gesamtlauf. Lint 0 Fehler/210 Warnungen, Debug- und Test-APK, `git diff --check`. Emulatortests nicht gelaufen.
