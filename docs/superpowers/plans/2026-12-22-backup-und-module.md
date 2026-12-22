# ImmoPilot – Sicherungen und Module

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Ziel** ist ein einheitlicher Drive-Zugang nach Neustart und Wiederherstellung sowie weniger Datenzugriffe bei Einzelzuordnungen.

**Architektur** bleibt lokal mit Room, Kotlin, StateFlow und Compose. Die bestehenden Aufrufer behalten ihre Schnittstellen. Die fünf Schritte folgen dem Auftrag vom 22.12.2026 und den Prüfungen in [VERIFY_CHANGES](../../VERIFY_CHANGES.md).

## 1. Drive und Wiederherstellung

- [ ] In DriveConnectionRegressionTest einen gespeicherten Web-Zugang ohne Ablaufzeit laden. Vor der erneuten Autorisierung darf kein Drive-Zugriff stattfinden.
- [ ] In CloudArchivePlan und ReceiptViewModel dieselbe Gültigkeitsprüfung verwenden. Konto und vorhandene Sicherungen bleiben erhalten.
- [ ] Gültige, abgelaufene und native Anmeldungen sowie Wiederherstellung mit vorhandenen Tests prüfen.

## 2. Room-Abfragen

- [ ] Darlehen über den Primärschlüssel abrufen, auch bei inaktiven Verträgen.
- [ ] Für Sanierungszuordnungen bis zu zwei aktive Treffer laden. Bei null oder mehreren Treffern die Zuordnung weiterhin ablehnen.
- [ ] Mit einer In-Memory-Datenbank aktive, gelöschte und mehrdeutige Einträge prüfen. Keine Migration.

## 3. ViewModel

- [ ] Sanierungsmaßnahmen, Belegzuordnung und Berichtserstellung in einen eigenen Controller verschieben. Dasselbe Repository, denselben Coroutine-Scope und die bestehende Sicherungssperre nutzen.
- [ ] Objekt- und Einheitenprüfung sowie Abbruch und Rückmeldungen erhalten.

## 4. Compose

- [ ] Drive-Verbindung und Diagnose aus ReceiptAppUi in eigene Dateien verschieben.
- [ ] Funktionskörper vergleichen. Navigation, Berechtigungsdialoge und sichtbares Layout beibehalten.

## 5. Freigabeprüfung

- [ ] Fokussierte Tests, vollständige JVM-Suite mit Java 21 und XML-Prüfer ausführen.
- [ ] Lint, Debug-APK und Test-APK mit Java 17 bauen. Änderungen mit git diff --check prüfen.
- [ ] Emulatorlauf auswerten. Prüfgrenzen und Commit-Stände getrennt dokumentieren.
