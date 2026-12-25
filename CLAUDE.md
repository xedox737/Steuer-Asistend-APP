# ImmoPilot – Einstieg für Claude Code

@AGENTS.md

## Produktziele
Zielgruppe, Richtung und Modulaufbau stehen in `docs/PRODUCT.md`. Bei neuen Funktionen und Architekturfragen lesen.

## Arbeiten mit dem Umbauplan
- Der Plan steht in `docs/PLAN.md`. Pro Sitzung genau **einen** Schritt bearbeiten: den ersten offenen.
- Nur die für den Schritt nötigen Dateien lesen. Große Dateien (`ReceiptAppUi.kt`, `ReceiptViewModel.kt`, `DrivePersistenceRepository.kt`) gezielt durchsuchen, nie ganz laden.
- Auf dem Branch `umbau` arbeiten. Nicht pushen, nicht mergen.
- Ein Schritt ist erst erledigt, wenn alle Prüfungen bestanden sind (läuft `scripts/umbau.sh`, führt das Skript die vollständige Prüfung danach aus; dann genügen vorher die betroffenen Tests). Dann abhaken, unter „Protokoll“ eine Zeile ergänzen und committen.
- Ist etwas unklar oder scheitert eine Prüfung: nicht abhaken, Grund unter „Offene Fragen“ notieren und aufhören.

## Bauen und prüfen
Es gibt keinen Gradle-Wrapper: `gradle` (9.3.1) verwenden.
- Tests mit Java 21: `gradle testDebugUnitTest -Proborazzi.test.record=true`, danach `python3 .github/scripts/verify-test-execution.py`
- Mit Java 17: `gradle lintDebug assembleDebug assembleDebugAndroidTest`
- Immer: `git diff --check`
- Details: `docs/VERIFY_CHANGES.md`

## Architekturregeln für neuen Code
- Fachlogik nicht in Compose-Dateien. Jede Aktion (z. B. „Beleg zuordnen“) ist eine eigene Funktion in einer Anwendungsschicht, die Oberfläche, KI-Assistent und spätere Schnittstellen gemeinsam nutzen.
- KI-Anbieter nur hinter einer gemeinsamen Schnittstelle ansprechen.
- Stabile IDs verwenden, keine Namen oder Listenpositionen.
- Layouts für Handy und Tablet bauen.
- Design-Vorlagen: `docs/design/`. Für den Schritt nur die passenden Seiten ansehen.
