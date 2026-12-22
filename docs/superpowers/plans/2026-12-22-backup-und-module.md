# ImmoPilot – Sicherungen und Module

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Ziel** ist ein einheitlicher Drive-Zugang nach Neustart und Wiederherstellung sowie weniger Datenzugriffe bei Einzelzuordnungen.

**Architektur** bleibt lokal mit Room, Kotlin, StateFlow und Compose. Die bestehenden Aufrufer behalten ihre Schnittstellen. Die fünf Schritte folgen dem Auftrag vom 22.12.2026 und den Prüfungen in [VERIFY_CHANGES](../../VERIFY_CHANGES.md).

## 1. Drive und Wiederherstellung

- [x] In DriveConnectionRegressionTest einen gespeicherten Web-Zugang ohne Ablaufzeit laden. Vor der erneuten Autorisierung darf kein Drive-Zugriff stattfinden.
- [x] In CloudArchivePlan und ReceiptViewModel dieselbe Gültigkeitsprüfung verwenden. Konto und vorhandene Sicherungen bleiben erhalten.
- [x] Gültige, abgelaufene und native Anmeldungen sowie Wiederherstellung mit vorhandenen Tests prüfen.

## 2. Room-Abfragen

- [x] Darlehen über den Primärschlüssel abrufen, auch bei inaktiven Verträgen.
- [x] Für Sanierungszuordnungen bis zu zwei aktive Treffer laden. Bei null oder mehreren Treffern die Zuordnung weiterhin ablehnen.
- [x] Mit einer In-Memory-Datenbank aktive, gelöschte und mehrdeutige Einträge prüfen. Keine Migration.

## 3. ViewModel

- [x] Sanierungsmaßnahmen, Belegzuordnung und Berichtserstellung in einen eigenen Controller verschieben. Dasselbe Repository, denselben Coroutine-Scope und die bestehende Sicherungssperre nutzen.
- [x] Objekt- und Einheitenprüfung sowie Abbruch und Rückmeldungen erhalten.

## 4. Compose

- [x] Drive-Verbindung und Diagnose aus ReceiptAppUi in eigene Dateien verschieben.
- [x] Funktionskörper vergleichen. Navigation, Berechtigungsdialoge und sichtbares Layout beibehalten.

## 5. Freigabeprüfung

- [ ] Fokussierte Tests, vollständige JVM-Suite mit Java 21 und XML-Prüfer ausführen.
- [x] Lint, Debug-APK und Test-APK mit Java 17 bauen. Änderungen mit git diff --check prüfen.
- [ ] Emulatorlauf auswerten. Prüfgrenzen und Commit-Stände getrennt dokumentieren.

## Lokaler Zwischenstand auf d2a8c82

| Schritt | Commit | Nachweis |
|---|---|---|
| Drive | 7080b35 | Der neue Neustarttest scheiterte vor der Änderung. Danach bestanden alle 48 Verbindungstests und fünf Tests der Wiederherstellungsvorschau. |
| Room | 3418da8 | Zwei Room-Tests bestanden. Bei 504 IDs entsprach die Auswahl dem alten Verfahren. SQLite verwendete den Index auf internalId. |
| Sanierungen | a9b0c71 | 29 Berechnungstests und 14 Persistenztests bestanden, darunter wiederholte Wiederherstellung sowie Objekt- und Einheitenprüfung. |
| Compose | d2a8c82 | 1.123 ausgelagerte Zeilen stimmten bis auf Leerzeichen am Zeilenende mit main überein. Alle übrigen Funktionskörper blieben gleich. |
| Build | d2a8c82 | Gradle 9.3.1 mit Java 17 baute beide APKs. Lint meldete 0 Fehler und 214 Warnungen. git diff --check war erfolgreich. |

Der fokussierte Lauf mit Java 21 bestand 111 von 115 Tests. Zwei Fehler in OfflineBackupWorkerTest und zwei in OfflineRestoreConnectionStateTest traten auch auf b3f1180e auf. Im anschließenden Gesamtlauf unter Windows ließen sich die ersten 198 fehlgeschlagenen Testmethoden in einer separaten Kopie von b3f1180e reproduzieren. Dieser Vergleich ist kein bestandener Testlauf.

Auf diesem Rechner konnte Java eine vorhandene Datei mit File.renameTo nicht ersetzen. FileChannel.open für ein Verzeichnis scheiterte mit AccessDeniedException. Weitere Tests meldeten nicht lesbare Windows-Pfade und SQLite-Fehler beim Öffnen. Die Ursache ist damit nicht für jede Methode einzeln geklärt. Keine Schutzprüfung wurde gelockert. Die vollständige Linux-CI und der Emulatorlauf bleiben für eine Freigabe erforderlich.
