# Immopilot Code-Wegweiser

Stand: 07.10.2026. Dieser Wegweiser nennt die wichtigsten Einstiegspunkte; vor Änderungen immer die tatsächlichen Abhängigkeiten im aktuellen Branch prüfen.

## App-Einstieg und Navigation

- `app/src/main/java/com/example/MainActivity.kt` – App-Einstieg.
- `app/src/main/java/com/example/ui/ReceiptAppUi.kt` – zentrale UI-/Screen-Verknüpfung.
- `app/src/main/java/com/example/ui/PrimaryNavigation.kt` – globale Hauptnavigation.
- `app/src/main/java/com/example/ui/Ui2Components.kt` – gemeinsame UI2-/Immopilot-Komponenten.
- `app/src/main/java/com/example/ui/theme/` – Farben, Theme, Typografie.

## Belege und Dokumente

- Eigenes Modul: Regeln und Aktionen in `app/belege/`, Anmeldung über `BelegeModul` in `ui/BelegeModul.kt`
- `ui/ReceiptsScreen.kt` (Übersicht), `ui/ReceiptDetailScreen.kt` (Ablauf der Details), `ui/ReceiptDetailLayout.kt` (Aufbau der Details), `ui/ReceiptDetailSteps.kt` (offene Schritte, DATEV-Freigabe), `ui/ReceiptFullScreen.kt` (Vollbild mit allen Seiten), `ui/ReceiptViewModel.kt`
- E-Rechnungen (ZUGFeRD, XRechnung): Angaben in `app/belege/ERechnung.kt`, Anhang aus dem PDF und XML als PDF in `data/ERechnungDatei.kt`
- `app/belege/BelegOffen.kt` – was an einem Beleg noch fehlt und wann die DATEV-Freigabe erlaubt ist
- `app/belege/Belegliste.kt` – Monatsgruppen, Sortierung und passende Bankbuchungen zum Beleg
- Dokumente, eigenes Modul: Eingang `ui/DokumenteModul.kt`, Regeln und Aktionen ohne Oberfläche und ohne KI in `app/dokumente/` (`Dokumentliste.kt` Ordner und Suche, `DokumentOffen.kt` was noch fehlt und Datum aus dem Text, `Dokumentaktionen.kt` Speichern, Bestätigen, Papierkorb)
- Auslesen von Dokumenten: Text in `data/DocumentOcrService.kt` (Zeilen über `BelegText.zeilen`, Kopfzeile „[Seite 1]“ je Seite), Werte ohne KI in `app/dokumente/DokumentLesen.kt`, gemeinsame Liste aller Eckangaben in `app/dokumente/DokumentFelder.kt`. Auftrag und Gegenprüfung für jede KI: `api/ManagedDocumentAiTask.kt`. Neue Angaben nur in `DokumentFelder` eintragen.
- `ui/DocumentFeature.kt` (Ablauf, Hinzufügen, KI-Prüfung), `ui/DocumentsScreen.kt` (Übersicht, Ordner, Papierkorb), `ui/DocumentDetails.kt` (Details, Bearbeiten), `ui/DocumentPages.kt` (Seiten und Vorschaubilder), `ui/DocumentPresentation.kt` (Anzeigenamen)
- Papierkorb der Dokumente: Markierung `_deletedAt` im Datensatz (`DocumentTrash` in `data/DocumentModels.kt`), keine Schemaänderung. Wer Dokumente direkt aus der Datenbank liest und dem Nutzer zeigt, muss `DocumentTrash.isDeleted` ausnehmen; Sicherung und Drive behalten alles.
- `ui/Ui2Detail.kt` – offene Schritte, Schnellaktionen und Kacheln, gemeinsam für Beleg- und Dokumentdetails
- `data/Beleg.kt`, `data/ReceiptEntity.kt`, `data/ReceiptDatabase.kt`
- `data/DocumentModels.kt`, `data/ManagedDocumentService.kt`
- `data/DocumentStorageMigration.kt`

Bei Dateiänderungen MIME-Type, persistente URI-Rechte, PDF/JPG/PNG/WEBP, Objekt-/Wohnungszuordnung und Neustart prüfen.

## Bank und Mietkontrolle

- Eigenes Modul: Aktionen in `app/bank/Bankbuchungen.kt`, Import in `app/bank/Bankimport.kt`, Anmeldung über `BankModul` in `ui/BankFeature.kt`
- `ui/BankFeature.kt` (Seite und Liste), `ui/BankDialogs.kt`, `ui/BankPaymentAssignment.kt` (Miete und Darlehen in den Buchungsdetails), `ui/BankRentMatching.kt`
- `ui/BankTransactionDetailScreen.kt` (Buchungsdetails), `ui/BankTransactionSplitFeature.kt` (Aufteilen)
- `data/BankRentAssignments.kt`, `data/BankTransactionSplit.kt`
- `data/BankingModels.kt`
- Mietzahlungen zuordnen, lösen und abfragen: Aktionen in `app/mieteingang/Mieteingaenge.kt`, Mietdaten dafür aus `ui/Mietbestand.kt` (siehe `ANWENDUNGSSCHICHT.md`)

Bestehende Buchungsliste nicht unbeauftragt ändern. Bei Miet-Ist Bankzuordnung, Belegverknüpfung, Splits, Teil-/Überzahlungen und Doppelzählung gemeinsam prüfen.

## Immobilien, Einheiten und Mietverhältnisse

- `ui/ImmobilienManagerFeature.kt`
- `ui/UnifiedUnitsFeature.kt` (Daten und Aktionen), Darstellung in `ui/UnitsOverviewScreen.kt` und `ui/UnitDetailScreen.kt`, Anzeigeregeln `ui/UnitPresentation.kt`, Dialoge `ui/UnitDialogs.kt`
- Neue Immobilie: Seite `ui/PropertyCreationScreen.kt`, Entwurf, Prüfung und Anlegen `app/immobilien/ImmobilieAnlegen.kt`
- `ui/PropertyUnitScopedData.kt`
- `ui/RentIncomeFeature.kt`, `ui/RentOverviewPresentation.kt`
- `ui/TenantHistoryFeature.kt`; Telefon und E-Mail der Mieter `app/mietverhaeltnis/Mieterkontakt.kt`

Stabile IDs sind die Identität; Namen oder Listenpositionen nicht als Ersatz verwenden.

## AfA

- `ui/AfaPortfolioFeature.kt`
- `data/TaxPropertyCalculator.kt`

Gebäude-/Grundstücksanteil, Kaufnebenkosten, Beginn, Satz, Restnutzungsdauer, bisherige Abschreibung und Restbuchwert nachvollziehbar halten.

## Fahrtenbuch

- `ui/LogbookFeature.kt`, `ui/LogbookManagement.kt`
- `data/LogbookModels.kt`, `data/LogbookBookingStore.kt`
- `util/LogbookCsvExporter.kt`

Neu/Bearbeiten/Löschen, Kilometerstände, Datum/Uhrzeit, Objektzuordnung, Persistenz, Rücknavigation und Listenaktualisierung prüfen.

## DATEV

- `util/DatevExporter.kt`
- `util/DatevExportPolicy.kt`
- `util/DatevMappingService.kt`
- `util/DatevCsvSerializer.kt`
- `util/DatevFormatValidator.kt`
- `data/DatevProfile.kt`

Bei reinen Designänderungen Exportlogik nicht anfassen. Keine ungeprüften KI-Daten exportieren.

## Drive, Backup und Restore

- `api/GoogleDriveClient.kt`
- `data/DrivePersistenceRepository.kt`
- Oberfläche: `ui/OfflineBackupFeature.kt` (Seiten und Abläufe), `ui/BackupDashboard.kt` (Bausteine, Verlauf), `ui/BackupScheduleControls.kt`, `ui/EncryptedBackupControls.kt`, `ui/EncryptedRestoreDialogs.kt`, `ui/GoogleDriveSyncCard.kt`
- `data/SupplementalDriveBackup.kt`
- `data/RestoreSafety.kt`, `data/RestoreEligibilityPolicy.kt`
- `data/ReceiptDuplicateSafeUpsert.kt`
- `data/DuplicateCleanup*`

Keine Dubletten, keine falschen Überschreibungen, Tombstones/IDs/Dateiverweise erhalten; lokale Nutzung muss ohne Drive funktionieren.

## KI und Anbieter

- `ui/KiAnschluss.kt`: einzige Stelle, an der die App das KI-Modul kennt (`KiVertrag`: lesen, auswerten, formulieren, Einstellungen, Belegsuche, Zentrale). `null` = App ohne KI
- `ki/`: das KI-Modul. Anbieter und Auswahl (`KiAnbieter.kt`, `GeminiClient.kt`; `CloudClient.kt` ist die Basis für `OpenAiClient.kt` (OpenAI und Grok) und `ClaudeClient.kt`), KI-Einstellungen (`KiEinstellungen.kt`), Belegsuche, KI-Zentrale. Entfernen: Ordner (auch bei den Tests) löschen, `KiAnschluss.modul` auf `null`
- `api/LokaleKi.kt`: einzige Stelle, an der die App die lokale KI kennt (`LokaleKiVertrag`: Stand, laden, entfernen, Anbieter). Das Modul liegt im Ordner `lokaleki/` (eigenes Gradle-Modul, Rechendienst in eigenem Prozess); ohne den Ordner oder mit `-Pimmopilot.lokaleKi=false` baut die App ohne sie
- `api/KiVertrag.kt`: Schnittstellen `AiProvider`, `AiEvaluation` und ihre Ergebnisse; bleibt auch ohne KI-Modul
- `api/AiProviderSettings.kt`: Schlüsselspeicher und gewählter Anbieter; gehört zur App, weil Google Routes und die Sicherung ihn brauchen. Schlüsselseiten `ui/ApiKeyPages.kt`
- Gehirn-Modul (in der App „Gedächtnis“): Anschluss `GehirnModul` in `ui/GehirnScreen.kt`, kennt die KI nicht. `ModulGrenzenTest` prüft alle Grenzen
- `app/gehirn/`: was die App gelernt hat (`Gehirn.kt`: lernen, bestätigen, feste Regel, vergessen) und mitgeliefertes Wissen (`Vorwissen.kt`, muss zu `BelegKategorien` passen); Speicher `data/GehirnPrefsSpeicher.kt`, Seite `ui/GehirnScreen.kt`; Hinweis am Beleg: `Vorwissen.zumBeleg`, angezeigt über `GehirnModul.Belegwissen`
- Assistent: eigener, entfernbarer Baustein im Ordner `assistent/` (Aufbau und Entfernen in `assistent/README.md`). Einzige Stelle, an der die App ihn kennt: `ui/AssistentAnschluss.kt`; ohne den Ordner oder mit `-Pimmopilot.assistent=false` baut die App ohne ihn. In `assistent/src/…/regeln/`: `Frage.kt` versteht die Frage mit festen Regeln, `FrageDeuten.kt` stellt den Auftrag an eine KI zusammen und prüft ihre Antwort, `Platzhalter.kt` ersetzt darin für die Cloud Namen und Nummern, `Assistent.kt` antwortet und rechnet (nur LESEN). Änderungen: `Auftrag.kt` erkennt Aufträge, `AuftragDeuten.kt` lässt eine KI frei formulierte einordnen (Tätigkeit und Kategorie; was gemeint ist, liest weiter `Auftrag.kt`), `Vorschlag.kt` schlägt je Beleg etwas vor, `Buchungsvorschlag.kt` je Bankbuchung (gespeichert wird über die Aktionen in `app/bank/Bankbuchungen.kt`, Wissen und Anschluss in `AssistentBuchungen.kt`), `Fristen.kt` findet Fristen im erkannten Text von Dokumenten und schlägt sie als Aufgaben vor (gespeichert über `PropertyTaskAblage` in `AssistentBestand.kt` in derselben Liste wie „Aufgaben & Fristen“), `Protokoll.kt` übernimmt Bestätigtes und nimmt es zurück (AENDERN); Gründe liefert `BelegErkennen.zuordnen`, gespeichert wird in `ProtokollPrefsSpeicher.kt` beim Gedächtnis, Karten und Protokoll zeigt `AssistentVorschlaege.kt`. Alles in `regeln/` kennt weder KI-Modul noch Oberfläche. Die KI hilft nur über `KiAnschluss.fuerFragen`: die lokale sofort, eine Cloud-KI erst nach Vorschau und Antippen. `AssistentBestand.kt` liefert die Daten und hält das Gespräch, `Selbstlauf.kt` erledigt freigegebene Aufgaben ohne Rückfrage und enthält die Seite dazu (was sicher genug ist, entscheidet `regeln/Selbststaendigkeit.kt`), `Sitzung.kt` verbindet alles mit dem ViewModel (`assistentSitzung`), `AssistentScreen.kt` enthält `AssistentModul` (Knopf, Bereich, Protokoll)
- Direkt auf eine Einstellungsseite springen: `ReceiptViewModel.openSettingsPage("ki")`
- Eigene Notizen: `app/gehirn/Notiz.kt`, Seite und Karte am Beleg in `ui/NotizenScreen.kt`, gespeichert als `notiz_<ID>` in `ki_learned_rules_prefs`; gehen nicht in `getUserLearnedRulesPromptContext`
- Regelmäßige Ausgaben: Regeln in `app/gehirn/Wiederkehrend.kt`, Datenfluss `ReceiptViewModel.wiederkehrend`, Seite, Text für „Zu erledigen“ und Hinweis am Beleg in `ui/WiederkehrendScreen.kt`. „Nicht mehr erinnern“ liegt als `ruhe_…` in `ki_learned_rules_prefs`
- `app/belege/BelegErkennen.kt`: Beleg ohne KI lesen und zuordnen (Zeilen aus `BelegText`, Werte aus `BelegAngabenLesen`, Kategorievorschlag aus `BelegKategorien`); Texterkennung in `data/ReceiptTextReader.kt`
- `verbesserungen/`: Verbesserungsvorschläge, nur in der Test-App (`-Pimmopilot.testApp=true`). Anschluss `ui/VerbesserungenAnschluss.kt`; Aufbau und Entfernen in `verbesserungen/README.md`
- `api/ManagedDocumentAi.kt`
- `ui/AppSettingsScreen.kt`

Schlüssel niemals loggen oder committen; Review-/Bestätigungszustände an das richtige Dokument/Objekt binden.

## Wo welcher Screen liegt (Stand 24.12.2026, Commit cc25402)

Die Navigation läuft über `enum AppScreen` in `ui/ReceiptViewModel.kt` und das `when (currentScreen)` in `ReceiptAppUi` (`ui/ReceiptAppUi.kt`).

| AppScreen | Composable | Datei unter `ui/` |
|---|---|---|
| DASHBOARD | `DashboardScreen` | DashboardScreen.kt; Aufbereitung DashboardPresentation.kt, Monatsauswertung app/uebersicht/Monatsuebersicht.kt |
| RECEIPTS_LIST | `BelegeModul` → `ReceiptsListScreen`; Zeilen, Raster, Tabelle und Vorschau in derselben Datei, KI-Suche in `ReceiptAiSearch.kt` | ReceiptsScreen.kt |
| RECEIPT_DETAIL | `BelegeModul` → `ReceiptDetailScreen`, Aufbau in `ReceiptDetailLayout.kt`; „Beleg prüfen“ in `ReceiptReviewScreen.kt`, Regeln in `app/belege/BelegPruefung.kt` | ReceiptDetailScreen.kt |
| ADD_RECEIPT | `AddReceiptScreen` | ReceiptCaptureScreen.kt |
| LEDGER | `LedgerScreen`; Seite in `LedgerOverview.kt`, Aufbereitung in `LedgerPresentation.kt` | ReceiptAppUi.kt |
| RENT_OVERVIEW | `RentIncomeWithTenantHistoryScreen`; Monat in `RentMonthScreen.kt`, Jahr in `RentIncomeFeature.kt`, Mietverlauf in `RentPlanScreen.kt` | RentTenantWrapper.kt |
| TAX_CALCULATOR | `TaxCalculatorScreen`; Assistent in `AnnualTaxAssistantFeature.kt`, Mieten aus Belegen und Bank in `app/steuer/Mieteinnahmen.kt` | TaxScreens.kt |
| PROPERTIES | `ImmobilienManagerScreen` | ImmobilienManagerFeature.kt |
| MORE | `MoreScreen` | MoreScreen.kt |
| BANK | `BankModul` → `BankScreen`; Zeilen und Summen in `BankListPresentation.kt`, „Gelernte Regeln“ in `BankRulesFeature.kt`, Buchungsdetails in `BankTransactionDetailScreen.kt`, Aufteilen in `BankTransactionSplitFeature.kt` | BankFeature.kt |
| DOCUMENTS | `DocumentManagementScreen`; Seiten in `DocumentsScreen.kt`, Aufbereitung in `DocumentPresentation.kt` | DocumentFeature.kt |
| LOGBOOK | `LogbookScreen`; Fahrten und Standardrouten in `LogbookManagement.kt`, Vorschläge in `app/fahrtenbuch/Fahrtvorschlaege.kt` | LogbookFeature.kt |
| DATEV_EXPORT | `DatevExportScreen`; Prüfprotokoll in `DatevAuditHistory.kt` | DatevExportScreen.kt |

Weitere Screens: Einstellungen `AppSettingsScreen.kt` (Bilder und Vorschauen in `app/darstellung/Darstellung.kt`; „App zurücksetzen“ `AppResetPage.kt` mit `app/einstellungen/AppZuruecksetzen.kt`), Datenpflege und Papierkorb `DataCareScreens.kt`, Hilfe/Über `HelpInfoScreen.kt`, Einheiten `UnifiedUnitsFeature.kt`, Steuerassistent `AnnualTaxAssistantFeature.kt`, AfA `AfaPortfolioFeature.kt`, Darlehen `LoansScreen.kt` mit `LoanEditScreen.kt` (Vorschau der Restschuld in `app/darlehen/RestschuldVorschau.kt`, Sondertilgung in `app/darlehen/Sondertilgung.kt`), Mieteinnahmen `RentIncomeFeature.kt`, Objektseite und Stammdaten `PropertyDetailScreens.kt` (weitere Angaben: Formular `PropertyDetailsEditScreen.kt`, Felder und Prüfung `app/objekt/Objektangaben.kt`), Sanierung `RenovationReviewFeature.kt`, Aufgaben `PropertyTaskFeature.kt`, Nebenkostenabrechnung `UtilityStatementScreen.kt` (Berechnung, Verbrauch und Anschreiben in `app/nebenkosten/Nebenkostenabrechnung.kt`, gespeicherte Abrechnungen in `app/nebenkosten/Abrechnungsablage.kt`), Wiederherstellungsstatus `RestoreStatusScreen.kt`.

Noch in `ReceiptAppUi.kt`: Objektformular `PropertyMetadataFormDialog`, Kamera `CameraActiveView`, Beleg-Editor `ReceiptInlineEditor`, KI-Dialoge `KiPowerCenterDialog` (gelernte Händler-Regeln: `GehirnScreen.kt`), Drive-Dialoge `DriveRestore*Dialog`.

`ReceiptViewModel.kt` (ab `class ReceiptViewModel`) bündelt Zustand und Aktionen aller Bereiche; gezielt nach dem Funktionsnamen suchen.
