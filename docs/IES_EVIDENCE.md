# IES: Arbeitsnachweise

Keine zweite Projektdokumentation: CODE_MAP, Fachdocs, Issues und vorhandene ADRs bleiben Quellen. Neue Entscheidungen nur bei wiederverwendbarem Nutzen dokumentieren.

## Handoff (nur bei Unterbrechung)
- Ziel / Akzeptanz / Nichtziele:
- Basis-SHA / Arbeits-SHA / Branch:
- Geänderte Dateien und relevante Symbole:
- Beobachtete Ursache / Entscheidung:
- Tatsächlich ausgeführte Prüfungen (Befehl, Ergebnis, SHA, Umgebung):
- Offene Risiken / nächste Aktion / erlaubte Git-Stufe:

## Messung (je Pilotaufgabe, keine personenbezogenen Daten)
- Aufgaben-ID, Risikomodus, Modell/Effort:
- Input-, Output-, Cache-Tokens (nur Anbieterwerte, sonst unbekannt):
- Dauer, Agenten, Toolcalls, CI-Runs, Rework:
- Akzeptanz, Regressionen, offene Prüflücken:
Vergleich nur bei vergleichbarer Aufgabe und Prüftiefe. Keine künstliche Tokenersparnis durch fehlende Tests.

## Modellwahl
FAST: niedrigere Denktiefe; STANDARD: normale; CRITICAL: hohe und fachliche Prüfung. Agentenplattform muss die Umschaltung tatsächlich unterstützen. Lokale Ollama-Nutzung nur nach expliziter Freigabe und Hardware-/Adapterprüfung; keine automatische Übertragung von Quellcode, Nutzerdaten oder Secrets. Ohne Adapter bleibt die Modellwahl eine Empfehlung.

## Optimierungspilot 2026-12-02 — Baseline und Prüfentscheidung

Stand der Inventur: `main 4cddcfd0825fe243a3af6f4f52ed8766387f3c88`, PR #191 vor Optimierung `0b4237cec67135e0e5e64ccb6053b01f2a03c571`; [GitHub Actions 46803684748](https://github.com/xedox737/Steuer-Asistend-APP/actions/runs/46803684748).

| Abschnitt des fehlgeschlagenen verify-Jobs | Tatsächliche Dauer |
|---|---:|
| Gesamt | 31:08 |
| Python-Suite | 00:04 |
| lintDebug | 06:23 |
| Kompilierung JVM-Tests | 04:02 |
| Unit-Tests (20-Minuten-Abbruch) | 20:12 |
| Historische Nachweisprüfungen einschließlich Evidenz-Archivierung | ca. 00:05 |

Android-Emulator nicht ausgeführt. Bestätigte Fehler vor dem Abbruch: `OfflineBackupRestoreInspectorTest.credentialsRemainUnchangedWhenImportWasNotSelected` (isolierte Room-Prüfung), `MoreMenuComposeTest.internalPagesReturnToMoreByTheirVisibleBackAction` (fehlender Text „Zurück zu Mehr“). Weitere fehlgeschlagene Evidenzschritte sind kein Nachweis zusätzlicher Produktfehler; der Testlauf war unvollständig. Keine Änderung der Produkttests oder Timeouts im Engineering-Pilot.

### Historische Prüfungen: Entscheidung nach tatsächlichem Vertrag
| Nachweis | Eigenständige Absicherung / Entscheidung |
|---|---|
| verify-test-execution | Fünf gemischte SDK-Klassen, echte Methoden statt Gradle-Platzhaltern; behalten. |
| phase10b-audit-evidence | Unabhängige Kontrolle der Portfolio- und Restore-Artefakte, Zählungen und Originale; behalten. |
| e11a-verify-repair | Drive-Portfolio, Reparaturmethoden und 60 Originalhashes; behalten. |
| phase11b-verify-initialization | Issue 145, tatsächliche Initialisierungsmethoden; behalten. |
| phase11c-verify-connection / phase11d-verify-auth | Überschneidung bei DriveConnectionRegressionTest, aber getrennte Issue-/Auth-Nachweise und Reports; keine Löschung ohne Prüfung der Report-Verbraucher. |
| phase10b-evidence | Archivierung und Integritätsnachweis synthetischer Daten; behalten, keine zusätzliche fachliche Testausführung. |

Das beobachtete Zeitproblem sind Gradle-/Android-Schritte, nicht diese Python-Prüfungen. Kein Sicherheitsnachweis wird aus kosmetischen Gründen gelöscht. Bei einem isolierten ENGINEERING-PR werden keine Android-Reports erwartet; alle Python-Tests bleiben Pflicht. Die Suchausgabe hält nur die begrenzte Trefferzahl im Speicher, der Report unterscheidet Methoden und Gradle-Platzhalter. Rollen-CLI bleibt kompatibel; sie startet keine Agenten.

### Android-Fachprofile: Kandidateninventur (noch nicht freigeschaltet)
Der Git-Tree enthält 277 Kotlin-Dateien unter app/src/test und 31 unter app/src/androidTest, einschließlich Fixtures und Hilfen. Dateinamen sind keine vollständige Abhängigkeits- oder Methodenabdeckung. Gemeinsame ViewModels, Datenbank, Navigation, Build und jede unklare Kombination bleiben FULL.

| Fachprofil | Reale Kandidaten aus dem aktuellen Tree; zusätzlich Aufrufer und gemeinsame Regressionen inventarisieren |
|---|---|
| UI / NAVIGATION | MoreMenuComposeTest, PrimaryNavigationComposeTest, MainNavigationRegressionTest; NavigationBackstackEmulatorTest, ImmoPilotEmulatorSmokeTest, FontScaleEmulatorTest |
| BANK | BankImportAndMatchingTest, BankTransactionSplitServiceTest, BankLargeListComposeTest, BankRentMatchingAcceptanceTest, BankLinkedReceiptDatevPolicyTest; BankPerformanceEmulatorTest, ReceiptOverviewAssignmentEmulatorTest |
| PROPERTY / AFA | PropertyPortfolioPersistenceTest, PropertyWizardRegressionComposeTest, TenantHistoryReliabilityTest, AfaShorterDurationTest, Phase9DAfaComposeTest; PropertyPersistenceEmulatorTest, TenantChronologyEmulatorTest, Phase9DAfaEmulatorTest |
| DOCUMENTS / OCR | DocumentStorageCoreTest, DocumentOcrIndexTest, ManagedDocumentProcessingSafetyTest, DocumentAiReviewStateTest, ReceiptOriginalPersistenceTest; reale Import-/Persistenzabläufe zusätzlich prüfen |
| DATEV | DatevExporterTest, DatevFormatValidatorTest, DatevOriginalAttachmentPolicyTest, DatevApprovalInvalidationPolicyTest, SyntheticTaxExportE2eTest; DatevCsvEmulatorTest |
| LOGBOOK | LogbookBookingStoreTest, LogbookMigrationTest, LogbookReliabilityMigrationTest, LogbookDraftRestoreTest; relevante Workflow-/Restore-Tests zusätzlich bestimmen |
| BACKUP / DATABASE | OfflineBackupRestoreInspectorTest, OfflineBackupRelationTest, RestoreSafetyTest, Phase10BPortfolioAcceptanceTest, Phase10CPortfolioRelationRestoreTest, PersistentStorageInventoryTest; OfflineBackupRestoreEmulatorTest, OfflineBackupPickerEmulatorTest, Phase9ADataPreservationEmulatorTest |

Die alte Backup-Sonderprüfung für PR #184 ist nicht als allgemeines Profil wiederverwendbar: Ihre Scope-Liste enthält u.a. Manifest, Build, Room, zentrale UI und Workflow-Dateien. Ihr vorhandener Methoden-Nachweis ist ein Ansatz, kein pauschaler Freibrief. Aktivierungsreihenfolge: zunächst isolierte UI-Teilfunktion mit expliziter Pfad-Allowlist und vollständiger Aufrufer-/Testzuordnung, danach weitere Fachbereiche; Backup/Room/Finanzintegrität zuletzt. Vor Aktivierung eines Profils einen repräsentativen Diff mit fokussiertem und vollständigem Lauf auf demselben SHA vergleichen; Methoden, Fehler/Skips/Platzhalter und Emulatornachweise prüfen. Bei unvollständiger Inventur oder Abweichung FULL. Keine Reduzierung auf main oder Release.

### Prüfung und Messung
Die vier geänderten Python-Dateien wurden vor dem Commit in einer isolierten Git-Testumgebung aus den exakten Ausgangsdateien geprüft: RED für fehlendes ENGINEERING-Profil, nicht verwandte Basis und Gradle-Platzhalter; GREEN 12/12 Testmethoden in 9,276 s (lokale Umgebung, keine vergleichbare GitHub-Laufzeit). Keine lokale Android-Ausführung möglich. Die erste Integration bleibt FULL. Ein separater, nach Integration durchgeführter DOCS-/ENGINEERING-Pilot muss tatsächliche GitHub-Zeit und gleichwertige Prüfung belegen; diese Messung ist offen. Token-/Modellmesswerte sind unbekannt. Für die spätere Gegenüberstellung die obige Messvorlage verwenden; nicht vom fehlgeschlagenen FULL-Lauf eine gemessene zukünftige Ersparnis ableiten.
