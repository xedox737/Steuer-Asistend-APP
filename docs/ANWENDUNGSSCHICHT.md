# Anwendungsschicht

Ziel: Oberfläche, KI-Assistent und spätere API/MCP nutzen dieselben Aktionen. Umgebaut ist bisher der Bereich Mieteingänge.

## Aufbau
- Paket `com.example.app.<bereich>` neben `ui/`, `data/`, `api/`. Keine Compose- oder Activity-Abhängigkeit.
- Gemeinsame Grundlage ist `app/Aktion.kt` (`Aktion`, `Gefahrenstufe`). Eine Aktion ist eine Klasse mit einer `suspend`-Funktion, typisierter Eingabe und typisiertem Ergebnis (Erfolg oder benannter Fehler, keine Status-Texte).
- Das ViewModel ruft die Aktion auf und formuliert die Meldung für die Oberfläche.
- Jede Aktion hat eine Gefahrenstufe: `LESEN`, `AENDERN` (Bestätigung beim Assistenten), `KRITISCH` (Löschen, Senden, Steuerfreigabe: immer Bestätigung).
- Änderungen liefern, was zum Protokollieren und Rückgängigmachen nötig ist.

## Erster Bereich: Mieteingänge (`app/mieteingang/Mieteingaenge.kt`)
| Aktion | Stufe | Aufruf |
|---|---|---|
| Mietstatus je Einheit und Monat abfragen | LESEN | `statusAbfragen` |
| Vorschlag bestätigen (voll oder Teilbetrag) | AENDERN | `vorschlagBestaetigen` |
| Manuell zuordnen | AENDERN | `manuellZuordnen` |
| Zuordnung lösen | KRITISCH | `zuordnungLoesen` |

- Zugang für alle Aufrufer: `ReceiptViewModel.mieteingaenge`. Das ViewModel formuliert nur die Meldungen.
- Die Aktionen kennen Mietdaten nur über die Schnittstelle `Mietdaten`; `ui/Mietbestand.kt` liefert dieselben Werte wie die Oberfläche.
- Ergebnis ist `Zugeordnet` (mit der ersetzten Fassung), `Geloest` (mit der entfernten Zuordnung) oder `Abgelehnt` mit benanntem Grund.

## Dabei erhalten
- Schreibzugriffe laufen weiter über `OfflineBackupCoordinator.shared`, je Aktion in einer Datenbanktransaktion.
- Betragsprüfung (größer 0, höchstens Buchungsbetrag) und Neuberechnung des Buchungsstatus.
- Zahlung bestätigen und steuerliche Freigabe bleiben getrennt.
- Stabile `propertyId` / `unitId`; Schema (`bank_rent_assignments`) unverändert.
