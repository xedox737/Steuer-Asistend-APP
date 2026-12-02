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

Relevante fokussierte Tests dürfen vorher laufen. Die Standardprüfung bleibt für FULL verbindlich. Für DOCS gilt die unten beschriebene Ausnahme.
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

Der Selektor `.github/scripts/ies-ci-profile.py` klassifiziert den tatsächlichen Diff gegen die PR-Basis. Nur explizit erlaubte reguläre Markdown-Dateien ohne Löschung, Umbenennung oder Moduswechsel erlauben DOCS. DOCS prüft Diff, nichtleere UTF-8-Dokumente und Selektor-Tests; Android-Prüfungen werden ausdrücklich als nicht erforderlich/nicht ausgeführt ausgewiesen. Beide bisherigen Statusjobs bleiben vorhanden. Unbekannte Pfade, Produktcode, CI, Build, Testinfra und alle main-/manuellen Läufe bleiben FULL. Für FULL gelten sämtliche oben genannten Prüfungen. Die APK-Veröffentlichung bleibt an die vollständige main-Push-CI gebunden. Fachprofile für Android dürfen erst nach belegter Test- und Abhängigkeitszuordnung aktiviert werden. Lokal für reine DOCS-Aufgaben genügt nach Integration `git diff --check` und `python3 -B -m unittest discover -s .github/scripts/tests -p test_ies_ci_profile.py -v`; vor Integration gelten die bisherigen Regeln.
