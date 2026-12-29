# Verbesserungen (nur Test-App)

Merkt sich beim Testen, wie die App benutzt wird, und macht daraus Verbesserungsvorschläge. Kunden bekommen dieses Modul nie.

- **Einbauen:** `gradle assembleDebug -Pimmopilot.testApp=true`. Ohne diese Angabe und in Release-Builds ist der Ordner nicht enthalten.
- **Tests:** laufen immer mit `gradle testDebugUnitTest` mit.
- **Daten:** eigener Ordner `no_backup/verbesserungen` auf dem Gerät. Nicht in der Datenbank, der Sicherung oder dem Gehirn. Nur Zeitpunkt, Art, feste Kennung und eine Zahl; dazu die selbst geschriebenen Ideen.
- **Senden:** nur auf Antippen, als Textbericht über das Teilen-Menü oder eine einzelne Auffälligkeit an die eingerichtete KI.

## Entfernen
1. Diesen Ordner löschen.
2. `app/src/main/java/com/example/ui/VerbesserungenAnschluss.kt` löschen und die Zeilen mit `VerbesserungenAnschluss` entfernen (`MainActivity`, `MoreScreen`, `Ui2Page`, `Ui2Components`).
3. In `app/build.gradle.kts` den Teil „Test-App“ und in `DiagnosticLog` die Zeile `beiFehler` entfernen.
