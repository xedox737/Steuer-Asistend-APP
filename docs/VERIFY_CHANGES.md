# Immopilot – Prüfablauf für Änderungen

Die CI verwendet Gradle 9.3.1. Der vollständige JVM-/Robolectric-Unit-Task benötigt Java 21
für die ausdrücklich auf SDK 36 deklarierten Tests; Lint, Android-/Release-Build und Emulatorjob
bleiben auf Java 17. Die SDK-34-/35-/36-Deklarationen dürfen nicht durch eine globale
Erlaubnisliste ausgeblendet werden. Das Repository besitzt keinen eingecheckten Gradle-Wrapper;
lokal ein kompatibles `gradle` verwenden oder die GitHub-CI als Referenz nutzen.

## Vor Beginn

```bash
git branch --show-current
git status --short
git fetch origin
git log -1 --oneline origin/main
```

Bei neuer Arbeit von aktuellem `origin/main` abzweigen. Keine fremden lokalen Änderungen überschreiben.

## Schnelle statische Kontrolle

```bash
git diff --check
git diff --stat origin/main...HEAD
```

## Standardprüfung

Zuerst mit Java 21 ausführen:

```bash
gradle testDebugUnitTest -Proborazzi.test.record=true --stacktrace --no-daemon
python3 .github/scripts/verify-test-execution.py
```

Danach für die Android-Prüfungen auf Java 17 wechseln:

```bash
gradle lintDebug --stacktrace --no-daemon
gradle assembleDebug --stacktrace --no-daemon
gradle assembleDebugAndroidTest --stacktrace --no-daemon
git diff --check
```

Relevante fokussierte Tests dürfen vorher laufen. Die Standardprüfung bleibt für FULL verbindlich. Für DOCS und ENGINEERING gelten die unten beschriebenen Ausnahmen.
Der XML-Prüfer verlangt echte Methoden mit dem vollständigen Klassennamen und prüft
Fehler/Skips. Ein `Gradle Test Run`-Klassenplatzhalter ist kein bestandener Test.
Die Klasse erhält wegen SDK-übergreifender JNI-Zustände einen eigenen JVM-Worker;
es werden weiterhin alle Tests ausgeführt. Details und Feldvertrag:
[`PHASE10D_RESTORE_METADATA_CONTRACT.md`](PHASE10D_RESTORE_METADATA_CONTRACT.md).

## Prüfungen ohne unnötige Wiederholungen

- Während der Implementierung zuerst nur die tatsächlich betroffenen Testklassen sowie erforderliche Kompilier-/Statikprüfungen ausführen. Bereits bestandene Prüfungen bei unverändertem Code nicht erneut starten; Ausnahme: neue relevante Änderungen, belegter Seiteneffekt, neue Diagnose oder verpflichtende Abschlussprüfung.
- Vor PR/Merge gilt die unten definierte Profilprüfung einschließlich der verpflichtenden CI-Checks. Ein aufgabenspezifischer Codingplan mit engerem Testumfang ersetzt diese Vorgaben nicht automatisch. Wenn nur aufgabenrelevante automatische Tests gefordert sind, den Konflikt **vor dem Push** offenlegen und ein gleichwertiges, ausdrücklich freigegebenes CI-Profil mit unveränderten Branch-Schutzregeln festlegen; bis dahin keinen Push auslösen, der gegen den konkreten Auftrag verstößt. Keine Pflichtprüfung umgehen oder stillschweigend reduzieren.
- Ergebnisprotokoll je relevantem Commit/Stand wiederverwenden: tatsächlich ausgeführte Testmethoden, Ergebnis, Umgebung und verbleibende Prüflücken. Bei einem roten Lauf zuerst gezielt Fehlerursache und betroffene Logs prüfen statt denselben Lauf blind zu wiederholen.

## Nach Änderungen mit besonderen Risiken

Zusätzlich manuell prüfen:

- Navigation/Backstack: System-Zurück und App-Zurück.
- Room: Migration vorhandener Daten; keine destructive migration.
- Drive/Restore: Wiederholung ohne Dubletten; IDs und Dateiverweise erhalten.
- Dokumente: Datei öffnen, MIME, URI-Rechte, Neustart.
- Bank: Kategorie, Objekt, Beleglinks, Splits, Mietzuordnung und Deduplizierung.
- Immobilien/Miete: Objekt-/Einheitenisolation und Historie.
- AfA: Rechenweg und Bestandswerte.
- Fahrtenbuch: Speichern, Bearbeiten, Löschen/Storno, Listenrefresh.
- DATEV: Mapping, Freigabe, EXTF-Struktur, CSV/ZIP und Beleganhänge.

## Vor PR/Merge

1. Zielbranch aktualisieren.
2. Konflikte ursächlich lösen.
3. Erforderliche Profilprüfung ausführen; FULL bei CI-/Produktcodeänderungen. Bereits gültige Nachweise nur gemäß den Regeln oben wiederverwenden.
4. CI vollständig grün abwarten.
5. Offene Geräte-/Cloud-Prüfgrenzen im PR nennen.
6. Merge nur mit ausdrücklicher Freigabe, wenn der Auftrag dies verlangt.

## IES-CI-Profile

Der Selektor `.github/scripts/ies-ci-profile.py` aus dem **vertrauenswürdigen PR-Basiscommit** klassifiziert den tatsächlichen Diff. Die Basis muss Vorfahr von HEAD sein. Nur explizit erlaubte reguläre UTF-8-Dateien (A/M, Modus 100644) ohne Löschung, Umbenennung oder Moduswechsel erlauben ein reduziertes Profil. Fehler, unbekannte Pfade oder unklare Auswirkungen ergeben FULL.

| Profil | Zulässige Änderungen | Prüfungen im PR |
|---|---|---|
| DOCS | Markdown-Allowlist im Selektor | Diff, nichtleere UTF-8-Dateien, Selektor-Tests |
| ENGINEERING | Nur `.github/scripts/ies-tools.py`, `.github/scripts/tests/test_ies_tools.py` und ggf. erlaubte DOCS-Dateien | Diff, nichtleere UTF-8-Dateien, sämtliche Python-Tests unter `.github/scripts/tests` |
| FULL | Produktcode, Android-Tests, Selektor und seine Tests, Workflow, CI-Sicherheits-/Nachweisskripte, Build, Signierung, unbekannte Dateien; alle main-/manuellen Läufe | Vollständige Standardprüfung und verpflichtende CI-Checks |

Beide bisherigen Statusjobs bleiben vorhanden. Bei DOCS und ENGINEERING wird der Android-Teil ausdrücklich als nicht erforderlich/nicht ausgeführt ausgewiesen, nicht als bestandener Android-Test. Die APK-Veröffentlichung bleibt an die vollständige main-Push-CI für exakt denselben SHA gebunden.

Lokal genügt nach Integration für DOCS `git diff --check` plus `python3 -B -m unittest discover -s .github/scripts/tests -p test_ies_ci_profile.py -v`; für ENGINEERING zusätzlich bzw. anstelle des Selektor-Einzellaufs die vollständige Python-Suite `python3 -B -m unittest discover -s .github/scripts/tests -v`. Die erstmalige Integration, Änderungen am Selektor und am Workflow laufen weiterhin FULL. Android-Fachprofile erst nach nachgewiesener Test- und Abhängigkeitszuordnung sowie Vergleich gegen FULL aktivieren; die Kandidateninventur steht in `docs/IES_EVIDENCE.md`. Keine historischen Sicherheitsprüfungen entfernen, nur weil sie alt sind.
