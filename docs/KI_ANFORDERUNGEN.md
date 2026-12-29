# Was die KI können muss

Stand: 29.12.2026, nach zwei Befragungen des Nutzers. Das ist die Anforderungsliste, noch kein Bauauftrag. Welche lokale Technik (LiteRT-LM mit Gemma 4 oder Gemini Nano) genommen wird, ist noch offen.

## Vom Nutzer festgelegt
- Es soll alles aus dieser Liste kommen.
- Standard ist die Verarbeitung auf dem Handy. In die Cloud geht etwas nur auf Wunsch und nach Zustimmung.
- Der Kunde stellt die Selbstständigkeit je Aufgabe ein. Standard sind Vorschläge.
- Löschen, Senden und Steuerfreigaben brauchen immer eine Bestätigung.
- Unsichere Werte werden eingetragen und als „bitte prüfen“ markiert.
- Genauigkeit geht vor Tempo. Während die KI liest, kann man in der App weiterarbeiten.
- Die lokale KI ist ein eigenes, leicht entfernbares Modul.

## Ziel (Nutzer, 29.12.2026)
Die KI ist ein Assistent, der auf alles in der App zugreifen, alles ändern oder ergänzen und Vorschläge machen kann. Der Anbieter ist wählbar: ChatGPT, Claude, Gemini, Grok oder lokale KI. Sie lernt über ein eigenes „Gehirn“ in der App, auf das sie immer zuerst zugreift und das mit Vorwissen über Immobilien startet.

## Das Gehirn
Festgelegt:
- Es lernt selbst aus Korrekturen und bestätigten Vorschlägen. Alles ist in einer Liste einsehbar, änderbar und löschbar.
- Eine Cloud-KI bekommt nur, was für die Frage nötig ist. Namen, Adressen und Kontonummern werden durch Platzhalter ersetzt.
- Vorwissen: Steuern bei Vermietung, Mietrecht, Belege und Kategorien, Verwaltung und Finanzierung.

Aufbau (Vorschlag):
- Das Gehirn gehört der App, nicht einem Anbieter. Beim Wechsel der KI bleibt das Gelernte erhalten. Trainiert wird kein Modell; gespeichert werden nachvollziehbare Einträge.
- Drei Bereiche: **Vorwissen** (mit der App geliefert, mit Quelle, Stand und Gültigkeit je Steuerjahr), **Gelerntes** (mit Herkunft, Häufigkeit, letzter Verwendung) und **eigene Regeln** des Nutzers.
- Bei Widerspruch gilt: eigene Regel vor Gelerntem vor Vorwissen. Ausnahme: Gesetzliche Werte wie AfA-Sätze überschreibt Gelerntes nie.
- Ablauf jeder Anfrage: zuerst Gehirn und feste Regeln, dann App-Daten, erst danach die gewählte KI.
- Aus unbestätigten KI-Antworten und aus Text in Belegen wird nichts gelernt. Eine einzelne Korrektur ergibt einen Vorschlag, erst wiederholte Bestätigung gilt als sicher.
- Neue Tabellen nur additiv und nicht destruktiv, enthalten in Sicherung und Wiederherstellung. Die vorhandenen Lernregeln je Händler (`LearnedVendorRule`, Seite „Gelerntes Wissen“) werden übernommen, nichts geht verloren.
- Rechts- und Steuerwissen wird vor der Aufnahme an amtlichen Quellen geprüft und veraltet sichtbar.

## Zugriff und Änderungen (Vorschlag)
- Die KI bekommt keinen direkten Datenbankzugriff, sondern eine Liste von Werkzeugen: Lesefunktionen und die vorhandenen Aktionen. So kann sie alles, was es als Aktion gibt, und die Prüfungen gelten auch für sie.
- Fehlt eine Aktion, wird sie in der Anwendungsschicht ergänzt; davon profitieren Oberfläche und spätere Schnittstellen.
- Die Selbstständigkeit richtet sich nach der `Gefahrenstufe`; KRITISCH braucht immer eine Bestätigung.

## Anbieter
- Angezeigt werden überall nur aktivierte KIs (Nutzer, 29.12.2026). Ist zum Beispiel nur Gemini aktiviert, erscheint nur Gemini. Weitere stehen nur unter „KI hinzufügen“.
- Alle KI-Einstellungen und „KI hinzufügen“ stehen auf einer eigenen Seite „KI-Einstellungen“, erreichbar über eine Zeile in den App-Einstellungen, nicht im Assistenten (Nutzer, 29.12.2026).
- Design: `docs/design/README.md`, Abschnitt „KI & Assistent“. Der Assistent ist über einen Knopf oben rechts von jeder Seite erreichbar (Variante A).
- Gemini und OpenAI sind zum Lesen von Belegen und Dokumenten vorhanden. Claude, Grok und die lokale KI kommen über dieselbe Schnittstelle dazu.
- Auswertungen laufen heute nur mit Gemini; sie müssen auf alle Anbieter umgestellt werden.
- Zugang über den eigenen API-Schlüssel des Nutzers. Für den Verkauf später ein eigener Server (eigener Auftrag).
- Belegfotos enthalten Namen, die sich nicht zuverlässig ersetzen lassen. An eine Cloud-KI geht deshalb standardmäßig nur der erkannte Text mit Platzhaltern, ein Foto nur nach ausdrücklicher Zustimmung im Einzelfall. Auch bei Text ist die Ersetzung nicht lückenlos; die Vorschau vor dem Senden bleibt.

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

## Reihenfolge
Vom Nutzer bestätigt: Belege vor den anderen Aufgaben. Die Schritte 1, 2 und 4 sind durch das neue Ziel dazugekommen (Vorschlag).
1. Gehirn: Speicher, Übernahme der vorhandenen Regeln, Liste, Lernen aus Korrekturen, Vorwissen „Belege und Kategorien“. Nützt sofort, auch ohne KI.
2. Anbieter: Claude und Grok ergänzen, Platzhalter für Namen, Vorschau vor dem Senden, lokale KI als eigenes Modul (Schritt 14c).
3. Belege: B1, B2, B4, danach B3.
4. Werkzeuge für den Assistenten: lesen, dann vorschlagen.
5. K1: Bankbuchungen.
6. F1, F2: Fragen und Fehlendes (Schritt 15).
7. D1, D2: Dokumente und Fristen, dazu Vorwissen Mietrecht und Verwaltung.
8. F3, T1: Steuerhinweise und Texte, dazu Vorwissen Steuern.
9. S1: Sprache.
10. Ändern und Selbstständigkeit je Aufgabe (Schritte 16 und 17).

## Nachweis
Vor jeder Freigabe wird mit einer festen Sammlung erfundener Belege und Dokumente gemessen: richtige, falsche und als unsicher markierte Felder. Ein falscher Wert ohne Markierung wiegt am schwersten.

## Offen
- Schafft das Modell auf dem Poco X8 Pro deutsche Belege zuverlässig? Noch nicht getestet.
- Welche Aufgaben sind lokal zu schwach und brauchen die Cloud? Vermutlich lange Verträge und schwierige Fragen; erst messen.
- Ab welcher Trefferquote gilt eine Aufgabe als gut genug?
