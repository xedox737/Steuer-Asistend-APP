# Lokale KI

Ein Sprachmodell, das nur auf dem Handy rechnet: Gemma 4 E2B über die Bibliothek LiteRT-LM von Google (beide Lizenz Apache 2.0). Freiwillig; ohne Download ist nichts davon aktiv.

- **Aufbau:** `src/` ist das Gradle-Modul `:lokaleki` mit der Bibliothek und dem Rechendienst (eigener Prozess). `anschluss/` verbindet es mit der App (Download, Anbieter), `test/` sind die Tests dazu.
- **Anschluss:** nur über `api/LokaleKi.kt` (`LokaleKiAnschluss`). Die Seite dazu steht in `ki/KiEinstellungen.kt`.
- **Daten:** Modell in `no_backup/lokale-ki` (2,6 GB), Zwischenspeicher in `cache/lokale-ki` (etwa 0,8 GB). Nichts in der Datenbank oder Sicherung.
- **Internet:** nur für den Download von Hugging Face, nach Antippen und nur über WLAN. Belege und Dokumente werden nicht gesendet.
- **Versionen:** Bibliothek 0.16.1 und Modellfassung `6e5c4f1e` gehören zusammen. Neuere Modellfassungen (ab 14.12.2026) starten mit 0.16.1 nicht, neuere Bibliotheken brauchen Kotlin 2.3. Nur gemeinsam erneuern und mit echtem Modell ausprobieren.
- **Speicher:** Mit 4096 Token Kontext braucht der Rechendienst rund 1,8 GB, mit 8192 über 4 GB (am PC gemessen).

## Ohne das Modul bauen
`gradle assembleDebug -Pimmopilot.lokaleKi=false`

## Entfernen
Diesen Ordner löschen, fertig: Die App baut ohne ihn, alle Einträge dazu verschwinden. Belege, Dokumente und Gelerntes hängen nicht davon ab. War die lokale KI ausgewählt, steht in den KI-Einstellungen „Noch keine KI eingerichtet“.

Zum vollständigen Aufräumen danach `api/LokaleKi.kt`, den Wert `ReceiptAnalysisProvider.LOKAL` und die Seite `LokaleKiSeite` entfernen, dazu die Zeilen mit `lokaleKi` in `settings.gradle.kts` und `app/build.gradle.kts`.
