# Anwendungsschicht (Entwurf)

Ziel: Oberfläche, KI-Assistent und spätere API/MCP nutzen dieselben Aktionen. Noch nichts umgebaut.

## Aufbau
- Paket `com.example.app.<bereich>` neben `ui/`, `data/`, `api/`. Keine Compose- oder Activity-Abhängigkeit.
- Eine Aktion ist eine Klasse mit einer `suspend`-Funktion, typisierter Eingabe und typisiertem Ergebnis (Erfolg oder benannter Fehler, keine Status-Texte).
- Das ViewModel ruft die Aktion auf und formuliert die Meldung für die Oberfläche.
- Jede Aktion hat eine Gefahrenstufe: `LESEN`, `AENDERN` (Bestätigung beim Assistenten), `KRITISCH` (Löschen, Senden, Steuerfreigabe: immer Bestätigung).
- Änderungen liefern, was zum Protokollieren und Rückgängigmachen nötig ist.

## Erster Bereich: Mieteingänge (Schritt 13)
| Aktion | Stufe | Heute in `ReceiptViewModel` / Feature |
|---|---|---|
| Mietstatus je Einheit und Monat abfragen | LESEN | `BankRentFeature`, `RentIncomeFeature` |
| Vorschlag bestätigen (voll oder Teilbetrag) | AENDERN | `confirmBankRentSuggestion` |
| Manuell zuordnen | AENDERN | `confirmManualBankRentAssignment` |
| Zuordnung lösen | KRITISCH | `unlinkBankRentAssignment` |

## Dabei erhalten
- Schreibzugriffe laufen weiter über `OfflineBackupCoordinator.shared`.
- Betragsprüfung (größer 0, höchstens Buchungsbetrag) und Neuberechnung des Buchungsstatus.
- Zahlung bestätigen und steuerliche Freigabe bleiben getrennt.
- Stabile `propertyId` / `unitId`; Schema (`bank_rent_assignments`) unverändert.
