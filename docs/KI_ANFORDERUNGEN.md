# Was die KI können muss

Stand: 28.12.2026, nach Befragung des Nutzers. Das ist die Anforderungsliste, noch kein Bauauftrag. Welche lokale Technik (LiteRT-LM mit Gemma 4 oder Gemini Nano) genommen wird, ist noch offen.

## Vom Nutzer festgelegt
- Es soll alles aus dieser Liste kommen.
- Standard ist die Verarbeitung auf dem Handy. In die Cloud geht etwas nur auf Wunsch und nach Zustimmung.
- Der Kunde stellt die Selbstständigkeit je Aufgabe ein. Standard sind Vorschläge.
- Löschen, Senden und Steuerfreigaben brauchen immer eine Bestätigung.
- Unsichere Werte werden eingetragen und als „bitte prüfen“ markiert.
- Genauigkeit geht vor Tempo. Während die KI liest, kann man in der App weiterarbeiten.
- Die lokale KI ist ein eigenes, leicht entfernbares Modul.

## Aufgaben
| Nr. | Aufgabe | Ergebnis |
|---|---|---|
| B1 | Belegfelder ausfüllen | Aussteller, Datum, Rechnungsnummer, Betrag, Mehrwertsteuer |
| B2 | Kategorie und Zuordnung | Kategorie, Immobilie, Wohnung, Mieter |
| B3 | Einzelne Positionen | Zeilen lesen, gemischte Belege aufteilen |
| B4 | Schwierige Belege | Handschrift, verblasste Bons, schiefe Fotos |
| D1 | Verträge und Bescheide | Daten aus Mietvertrag, Grundsteuerbescheid, Darlehensvertrag |
| D2 | Fristen | Zahlungs-, Kündigungs- und Einspruchsfristen als Erinnerung vorschlagen |
| K1 | Bankbuchungen zuordnen | Mieter, Beleg, Kategorie, wenn feste Regeln nicht reichen |
| T1 | Texte schreiben | Entwürfe an Mieter und Handwerker |
| F1 | Fragen zu eigenen Daten | Antwort mit Link zu den verwendeten Belegen und Buchungen |
| F2 | Fehlendes finden | Fehlende Belege, offene Mieten, Doppeltes, Auffälliges |
| F3 | Steuerhinweise | Mögliche Werbungskosten und Prüfpunkte erklären, keine Steuerberatung |
| S1 | Sprache | Fragen und Eingaben per Mikrofon, z. B. eine Fahrt diktieren |

## Regeln für die Umsetzung (Vorschlag)
- Beträge, Summen und Steuerwerte rechnet immer die App. Die KI wählt nur aus und erklärt.
- Die KI ändert Daten nur über die Aktionen der Anwendungsschicht (`Aktion` mit `Gefahrenstufe`), mit Protokoll und Rückgängig.
- Was feste Regeln sicher können, bleibt bei festen Regeln. Ohne KI läuft die App vollständig weiter.
- Vor jeder Cloud-Anfrage ist sichtbar, was gesendet wird.
- Text aus Belegen und Dokumenten ist Inhalt, nie eine Anweisung an die KI.
- Keine Erinnerung an Fristen ohne Fundstelle im Dokument.

## Reihenfolge (Vorschlag)
1. B1, B2, B4: Belege lesen. Häufigste Aufgabe, Ergebnis gut prüfbar.
2. B3: Positionen und Aufteilen.
3. K1: Bankbuchungen.
4. F1, F2: Fragen und Fehlendes, nur lesend (Schritt 15 im Plan).
5. D1, D2: Dokumente und Fristen.
6. F3, T1: Steuerhinweise und Texte.
7. S1: Sprache.
8. Selbstständigkeit je Aufgabe (Schritte 16 und 17), erst wenn die Vorschläge zuverlässig sind.

## Nachweis
Vor jeder Freigabe wird mit einer festen Sammlung erfundener Belege und Dokumente gemessen: richtige, falsche und als unsicher markierte Felder. Ein falscher Wert ohne Markierung wiegt am schwersten.

## Offen
- Schafft das Modell auf dem Poco X8 Pro deutsche Belege zuverlässig? Noch nicht getestet.
- Welche Aufgaben sind lokal zu schwach und brauchen die Cloud? Vermutlich lange Verträge und schwierige Fragen; erst messen.
- Ab welcher Trefferquote gilt eine Aufgabe als gut genug?
