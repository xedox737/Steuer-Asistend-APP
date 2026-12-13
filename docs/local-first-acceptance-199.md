# Local-First-Abnahme für PR #199

Stand: 13.12.2026. **Automatisierte Nachweise sind keine praktische Abnahme auf einem echten Smartphone.**
CI #1517 (`502e2b0`) bestand alle drei JVM-Shards, verify und 78 Emulatortests vor der Pfadumstellung. CI #1508 (`066be41`), #1510 (`61fe623`), #1511 (`bb587a4`) und #1515 (`6ba975a`) waren grün.
CI #1509 (`7a74fd8`) scheiterte an einem veralteten `FileProvider`-Test-Cache; die Testisolierung
wurde korrigiert und in #1510 erneut erfolgreich geprüft. CI #1512 (`a82ae5c`) meldete eine neue,
lesende `filesDir`-Referenz der Migration im Speicher-Inventarwächter. Die Sicherungszuordnung
wurde explizit dokumentiert; der gezielte Wächtertest ist lokal grün. CI #1513 wurde
durch den folgenden Push abgebrochen. CI #1514 (`b7fca23`) bestand alle drei JVM-Shards und
`verify`, aber zwei Bank-Emulatortests verwendeten einen Cachepfad als angeblich dauerhaftes
Belegoriginal. Die Migration änderte diesen Altpfad beim Activity-Neustart, wodurch der
unveränderliche Snapshot des Tests abwich. Der synthetische Testbeleg liegt nun im dauerhaften
Originalspeicher; die Emulatorpflichtprüfung bestand anschließend in #1515 mit 78 Tests.
Lokal nach dem Dokumentimport-Fix bestanden: `Phase10BPortfolioAcceptanceTest.possibleDuplicateCannotPersistChangedOriginal`,
`Phase10BPortfolioAcceptanceTest.actualImportServiceReadsAppFileProviderAndRestoresFiveFormatMetadataTwice`,
`UserDocumentExportTest.normalExportIncludesUnreviewedReceiptAndStandaloneDocumentWithoutChangingOriginals`,
`DriveBackupArchiveTransportTest.completedArchiveCanBeListedAndDownloadedOnlyWithMatchingBytes`,
`LocalOriginalMigrationTest` (fünf bestandene Fälle einschließlich `content://`, fehlender Seite, alter Drive-Dateinamen-Zuordnung und reiner Drive-Originale),
`lintDebug` und `assembleDebug` für die bisherigen Änderungen.
Am 13.12.2026 bestanden für die ergänzte Meldung reiner Drive-Originale erneut alle fünf
`LocalOriginalMigrationTest`-Fälle, `lintDebug`, `assembleDebug` und `git diff --check`.

| Nr. | Kriterium | Nachweis und Status |
| --- | --- | --- |
| 1 | Start ohne Internet und Google-Konto | **Gerätetest offen.** Lokale Funktionen hängen im Code nicht von der Drive-Anmeldung ab. |
| 2 | Offline importieren, speichern, öffnen, bearbeiten | `ReceiptOriginalPersistenceTest` deckt lokalen Import und Öffnen ab; **vollständiger Gerätetest offen**. |
| 3 | PDF, JPG, PNG, WEBP bytegenau | `ReceiptOriginalPersistenceTest`, `Phase10BPortfolioAcceptanceTest.actualImportServiceReadsAppFileProviderAndRestoresFiveFormatMetadataTwice`; **automatisiert belegt**. |
| 4 | Manuelle Belegerfassung ohne KI | `ReceiptOriginalPersistenceTest`; **automatisiert belegt**. |
| 5 | Mehrseitige Belege und Anhänge | `ReceiptOriginalPersistenceTest` und Backup-Snapshot-Tests; **Gerätetest mit Scanner offen**. |
| 6 | Dateien nach App-Neustart verfügbar | `ReceiptOriginalPersistenceTest`; **automatisiert belegt**, Gerätetest offen. |
| 7 | Metadatenänderung verschiebt Original nicht | `ReceiptOriginalMetadataPreservationTest`; **automatisiert belegt**. |
| 8 | Belegexport mit definierten Pfaden und Namen | `UserDocumentExportTest` prüft Pfade, ZIP, CSV, Originalbytes und eigenständige Dokumente in allen vier vereinbarten Ordnern ohne DATEV-Freigabe; ein verwaist verknüpftes Dokument wird ebenfalls exportiert. **Weitere Kategorien und reale Exportziele am Gerät offen.** |
| 9 | DATEV unverändert | CI #1508 enthält JVM- und Android-Tests; `Phase10BPortfolioAcceptanceTest` prüft DATEV-Stapel; **Regressionsprüfung nach Endstand offen**. |
| 10 | Manuelle lokale Sicherung ohne Internet | `OfflineBackupServiceTest`, `OfflineBackupDestinationTest`, `OfflineBackupPickerEmulatorTest`; **echter Gerätetest offen**. |
| 11 | Automatische Sicherung | `OfflineBackupWorkerTest`, `OfflineBackupScheduleEmulatorTest`; **Neustart/Energiesparen/Berechtigungsentzug am Gerät offen**. |
| 12 | Drive optional, gleiches Archiv | `DriveBackupArchiveTransportTest` prüft Upload, fertige Archivliste und verifizierten Download; anschließend nutzt die App den vorhandenen verschlüsselten Restore-Dialog. **Echter Google-Konto-Test offen.** |
| 13 | Drive-Ausfall beeinträchtigt lokale Sicherung nicht | `OfflineBackupControllerTest`; **automatisiert belegt**, realer Drive-Test offen. |
| 14 | Restore auf frischer Installation | `OfflineBackupRestoreEmulatorTest`; **Zweitgerätetest offen**. |
| 15 | IDs, Zuordnungen und Checksummen nach Restore | `OfflineBackupRestoreEmulatorTest`, `OfflineBackupServiceTest`; **synthetisch belegt**, Zweitgerätetest offen. |
| 16 | Wiederholter Restore ohne Dubletten | Restore-Tests prüfen Wiederholung; **vollständige Merge-Konfliktabnahme offen**. |
| 17 | Fehlerhafte Sicherung ersetzt gültige nicht | `OfflineBackupDestinationTest`, `OfflineBackupArchiveValidatorTest`; **automatisiert belegt**. |
| 18 | Fehlerhafter Restore erhält Altbestand | `OfflineBackupRestoreInspectorTest`, `OfflineBackupRestoreEmulatorTest`; **automatisiert belegt**, Abbruch am Gerät offen. |
| 19 | Ältere unterstützte Sicherungen | Vorhandene Restore-Kompatibilitätstests; **repräsentative Altarchive am Gerät offen**. |
| 20 | Update erhält vorhandene Daten und Originale | `LocalOriginalMigrationTest` prüft alte lokale Beleg-/Dokumentpfade, einen synthetischen `content://`-Provider, Prüfsummen, unveränderte Quellen und Wiederholung. Eine zusätzliche Zuordnung über einen alten Drive-Dateinamen zum eindeutig verknüpften lokalen Dokument vermeidet eine zweite Kopie. Reine Drive-Originale ohne lokalen Pfad werden mit ID und Dateiname gemeldet; eine ausdrückliche Drive-Aktion ruft sie über vorhandene Downloadwege ab. **Echtes Konto, Fremdprovider und vollständiger Altbestand am Gerät offen.** |
| 21 | Fehlende Originale benannt und nicht übersprungen | `OfflineBackupResolverTest`, `OfflineBackupServiceTest` prüfen Fehler; `OfflineBackupRestoreInspectorTest` und `OfflineRestoreConnectionStateTest` prüfen die verschlüsselte Rettung, die fehlende Zuordnung und den erneuten Abbruch einer Vollsicherung. |
| 22 | 7 tägliche, 4 wöchentliche, 3 monatliche Generationen | `OfflineBackupRetentionTest`, `OfflineBackupGenerationStoreTest`; **automatisiert belegt**. |
| 23 | Kein Cache, Archiv oder Schlüssel im Backup | `OfflineBackupFileInventoryTest`, `OfflineBackupCredentialSectionTest`; **automatisiert belegt**. |

Die App speichert private Originalverweise relativ zum aktuellen App-Verzeichnis. `LocalOriginalPathTest` prüft den Wechsel des Stammverzeichnisses und unzulässige Pfade. Die Migration behält lesbare Altquellen bei. Fehlende Berechtigungen oder ausschließlich in Drive verfügbare Dateien erfordern erneuten Zugriff.

Die manuelle Rettung verwendet das bestehende Passwort und Archivformat mit einem zusätzlichen verschlüsselten Manifestfeld. Sie erscheint getrennt in der Historie und nimmt an keiner automatischen Bereinigung teil. Die Wiederherstellung ersetzt nach Bestätigung den fachlichen Bestand. Fehlende Dateien bleiben als ungelöste Zuordnungen erkennbar. Ein realer Updateversuch mit Altbestand, Fremdprovider, Neustart und Energiesparen sowie ein Restore auf einem zweiten Smartphone mit echtem Drive-Konto stehen aus.

Lokale Prüfung der Pfadumstellung und Rettung am 13.12.2026 – 59 von 62 gezielten JVM-Tests im ersten Lauf erfolgreich. Nach Anpassung des Pfadvergleichs und Verwendung der dateisystemgestützten JVM-Testoperationen bestanden auch alle drei betroffenen Fälle. lintDebug, assembleDebug und assembleDebugAndroidTest erfolgreich.

CI #1518 meldete sieben Fehler. Nach der Korrektur bestanden alle sieben lokal. Der Drive-Restore initialisiert das private Stammverzeichnis und vergleicht aufgelöste Pfade vor einer erneuten Indizierung. Der Vergleichsbestand behält 70 Dokumente bei 60 Originalen. Die Bildtests prüfen die aufgelösten Dateien und die Sperre bei jedem Zugriff.
