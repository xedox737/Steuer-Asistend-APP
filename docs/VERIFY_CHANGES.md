# Immopilot – Prüfablauf für Änderungen

Die CI verwendet Gradle 9.3.1. Der vollständige JVM-/Robolectric-Unit-Task benötigt Java 21
für die ausdrücklich auf SDK 36 deklarierten Tests; Lint, Android-/Release-Build und Emulatorjob
bleiben auf Java 17. Die SDK-34-/35-/36-Deklarationen dürfen nicht durch eine globale
Erlaubnisliste ausgeblendet werden. Das Repository besitzt keinen eingecheckten Gradle-Wrapper;
lokal ein kompatibles `gradle` verwenden oder die GitHub-CI als Referenz nutzen.
Die CI verteilt den vollständigen JVM-Task auf drei parallele Shards
(`.github/scripts/unit-test-shard.py`, jede Klasse genau einmal); `verify` führt die
Ergebnisse zusammen, bevor die Ausführungs-Wächter laufen.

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

Relevante fokussierte Tests dürfen vorher laufen, ersetzen die Standardprüfung aber nicht.
Der XML-Prüfer verlangt echte Methoden mit dem vollständigen Klassennamen und prüft
Fehler/Skips. Ein `Gradle Test Run`-Klassenplatzhalter ist kein bestandener Test.
Die Klasse erhält wegen SDK-übergreifender JNI-Zustände einen eigenen JVM-Worker;
es werden weiterhin alle Tests ausgeführt. Details und Feldvertrag:
[`PHASE10D_RESTORE_METADATA_CONTRACT.md`](PHASE10D_RESTORE_METADATA_CONTRACT.md).

## Prüfungen ohne unnötige Wiederholungen

- Während der Implementierung zuerst nur die tatsächlich betroffenen Testklassen sowie erforderliche Kompilier-/Statikprüfungen ausführen. Bereits bestandene Prüfungen bei unverändertem Code nicht erneut starten; Ausnahme: neue relevante Änderungen, belegter Seiteneffekt, neue Diagnose oder verpflichtende Abschlussprüfung.
- Vor PR/Merge gilt grundsätzlich weiterhin die unten definierte Standardprüfung einschließlich der verpflichtenden CI-Checks. Ein aufgabenspezifischer Codingplan mit engerem Testumfang ersetzt diese Vorgaben nicht automatisch. Wenn nur aufgabenrelevante automatische Tests gefordert sind, den Konflikt **vor dem Push** offenlegen und ein gleichwertiges, ausdrücklich freigegebenes CI-Profil mit unveränderten Branch-Schutzregeln festlegen; bis dahin keinen Push auslösen, der gegen den konkreten Auftrag verstößt. Keine Pflichtprüfung umgehen oder stillschweigend reduzieren.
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
3. Standardprüfung erneut ausführen.
4. CI vollständig grün abwarten.
5. Offene Geräte-/Cloud-Prüfgrenzen im PR nennen.
6. Merge nur mit ausdrücklicher Freigabe, wenn der Auftrag dies verlangt.
