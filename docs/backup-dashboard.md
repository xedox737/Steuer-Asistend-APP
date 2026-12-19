# Datensicherung und Drive-Verwaltung

Basis ist main c63c665 nach PR #199. Die Navigation bleibt unter Mehr → Backup & Cloud. Die Hauptseite heißt Datensicherung. Die vier Karten führen zu lokalen Daten, lokaler Sicherung, lokalem Zeitplan und Google Drive. Beide Zurück-Aktionen verwenden denselben Seitenwechsel.

## Funktionale Änderungen

- Der bisherige Ablauf für lokale Archive setzt einen Android-Ordner voraus. Für die Aktion „Jetzt in Google Drive sichern“ verwendet OfflineBackupArchiveEngine.publishCloud dieselbe Schlüsselgeneration, denselben Mutex, prepareHeld und die vorhandene Archivprüfung. Das private Arbeitsarchiv wird nach der Übertragung freigegeben. Der Drive-Transport prüft weiterhin die veröffentlichte Datei. Keine lokale Erfolgsbuchung und keine lokale Aufbewahrung durch einen Drive-Erfolg.
- Der lokale Zeitplan bindet die Berechtigung für einen Android-Verzeichnisbaum. Die unabhängige Drive-Option verwendet deshalb einen eigenen WorkManager-Auftrag pro Konto mit dem bestehenden OfflineBackupWorker und OfflineBackupSchedule.next. Sie ist anfangs ausgeschaltet. Die Anmeldung allein aktiviert sie nicht. Die lokale Aufbewahrung von 7 täglichen, 4 wöchentlichen und 3 monatlichen Ständen löscht keine Cloud-Archive.
- Der Worker benötigt Netzwerk. Ab dem ersten Termin prüft WorkManager in einem Intervall von mindestens 15 Minuten, ob ein Kalendertermin erreicht ist. Android kann den Lauf verzögern. Die Regel verwendet die Zeitzone bei Einrichtung. Ein Termin ohne Netz kann später nachgeholt werden. Es gibt keine nachträglichen Archivkopien für jede verstrichene Periode.
- Regel, nächste Fälligkeit, letzter Erfolg mit Dateigröße und Fehlerstatus bleiben in einer kontobezogenen AtomicFile unter noBackupFilesDir. Der Dateiname verwendet einen Hash der Kontokennung. Es werden weder Anmeldedaten noch Schlüssel in den Auftrag kopiert. Ein getrenntes Konto pausiert die Ausführung. Beim erneuten Verbinden desselben Kontos gilt die bisherige Einwilligung weiter. Ein fehlgeschlagener Lauf erhält den letzten Erfolg und setzt die nächste Kalenderfälligkeit. Bei abgelaufenen Zugangsdaten ist eine neue Anmeldung nötig.
- Der Drive-Verlauf listet nur fertige Archive. Die Drive-API liefert zusätzlich createdTime für die zeitliche Sortierung. Ein Download wird vor der vorhandenen Passwort-, Vorschau- und Bestätigungsstrecke erneut geprüft. Alter Einzelupload, Bestandsprüfung, ältere Wiederherstellungsverfahren und Diagnose bleiben getrennt erreichbar.
- Die Übersicht zählt aktive Belege, eigenständige Dokumente und Bankbuchungen. Die Speicherangabe summiert die Room-Dateien und die Dateien im vorhandenen Sicherungsinventar, ohne installierte APK. Die Übersichtsprüfung liest Dateireferenzen und Größen. Die ausdrückliche Prüfung ergänzt gespeicherte Prüfsummen und den vollständigen Snapshot. Nur der bestehende Sicherungsablauf entscheidet über eine erfolgreiche Vollsicherung. Unvollständige Rettungen bleiben gesondert gekennzeichnet.
- Keine Änderungen am Room-Schema, Archivformat oder an der lokalen Löschlogik. Cloud-Archive erhalten keine persönlichen API-Schlüssel. Der Wiederherstellungsdialog älterer Archive behält die ausdrückliche Auswahl bei.

## Praktische Abnahme

1. Im Flugmodus einrichten, lokalen Ordner und Passwort wählen, sichern, Verlauf und Vorschau prüfen. Bei fehlenden Originalen die Detailansicht und die Warnung vor einer unvollständigen Rettung prüfen.
2. Mit einem Testkonto ohne lokalen Zielordner eine Cloud-Sicherung erstellen, über den Verlauf laden, Vorschau prüfen und abbrechen. Der lokale Erfolgszeitpunkt darf sich nicht ändern.
3. Beide Zeitpläne getrennt einstellen und nach Neustart kontrollieren. Bei Netzverlust, Energiesparmodus und Kontowechsel auf den richtigen Zielstatus achten.
4. Mit großer Schrift alle Seiten über Pfeil und Android-Zurück verlassen. Kein Ersatz der produktiven Daten für diesen Test.
