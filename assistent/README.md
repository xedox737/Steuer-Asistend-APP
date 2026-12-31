# Assistent

Beantwortet Fragen zum Bestand und schlägt Änderungen an Belegen, Bankbuchungen und Fristen vor. Gespeichert wird erst nach „Übernehmen“ oder wenn der Nutzer die Aufgabe unter „Selbstständigkeit“ auf „Selbst“ gestellt hat, immer mit Protokoll und „Rückgängig“. Arbeitet ohne KI; eine eingeschaltete KI hilft nur beim Verstehen.

- **Aufbau:** `src/…/regeln/` ist die Fachlogik ohne Android, Oberfläche und KI. Daneben liegen Seite, Bestand, Speichern und Protokoll. `Sitzung.kt` verbindet beides mit der App. `test/` sind die Tests dazu.
- **Anschluss:** nur über `ui/AssistentAnschluss.kt` in der App. `AssistentVertrag` ist, was die App vom Assistenten zeigt; `AssistentZugang` ist, was er von ihr bekommt. Die App nennt ihn sonst nirgends (geprüft in `ModulGrenzenTest`).
- **Kein eigenes Gradle-Modul:** Der Ordner wird in das App-Modul hineingebaut, weil Belege, Buchungen und Bausteine der Oberfläche dort liegen. Erst wenn diese einmal in eigene Module wandern, kann er eines werden.
- **Daten:** keine Tabelle. Das Protokoll liegt beim Gedächtnis (`protokoll_…` in `ki_learned_rules_prefs`) und ist in jeder Sicherung enthalten. Die Selbstständigkeit und was schon angesehen wurde stehen in `assistant_autonomy_prefs`, nur auf dem Gerät.

## Ohne den Assistenten bauen
`gradle assembleDebug -Pimmopilot.assistent=false`

## Entfernen
Diesen Ordner löschen, fertig: Die App baut ohne ihn; Knopf, Schalter und Protokoll verschwinden. Übernommene Änderungen, Aufgaben und das Gedächtnis bleiben, sie hängen nicht davon ab. Zurücknehmen lassen sich frühere Übernahmen dann nicht mehr. Die Protokolleinträge bleiben gespeichert und sind wieder da, wenn der Ordner zurückkommt.

Zum vollständigen Aufräumen danach `ui/AssistentAnschluss.kt` entfernen, der Compiler zeigt die Stellen dazu: `ReceiptAppUi.kt`, `AppSettingsScreen.kt`, `KiEinstellungen.kt`, `KiAnschluss.kt` und `assistentSitzung` in `ReceiptViewModel.kt`. Dazu die Zeilen mit `assistent` in `app/build.gradle.kts` und den Test `OhneAssistentComposeTest`.
