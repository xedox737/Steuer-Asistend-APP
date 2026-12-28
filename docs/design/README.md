# Design-Vorlagen ImmoPilot (Stand 28.12.2026)
- `bilder/` – Vorschaubild je Seite (Handy 390×844, Tablet `-Tablet` 1280×800). Nur der sichtbare erste Bildschirm, Fotos fehlen.
- `seiten/` – Quelltext der Design-Seiten: maßgeblich für Farben, Abstände, Texte und Inhalte unterhalb des ersten Bildschirms.
Alle Namen und Zahlen sind Beispieldaten. `Main` ist die Übersicht (Startseite).

## Standard für Auswahlmenüs (`Auswahlmenue`)
Gilt für alle Auswahlfelder in allen Bereichen, auf Handy und Tablet:
- Antippen klappt die Liste direkt unter dem Feld in derselben Karte auf. Kein Fenster am unteren Rand, keine schwebende Liste.
- Offenes Feld: blauer Rand, Pfeil nach oben. Der Inhalt darunter rückt nach unten.
- Zeile: Symbol, Bezeichnung, bei Bedarf Zusatz und Anzahl. Gewählte Zeile blau hinterlegt mit Haken.
- Stehen zwei Felder nebeneinander, klappt die Liste unter beiden in voller Breite auf (`Bank-Status-offen`).
- Immer nur ein Menü offen. Auswählen oder erneutes Antippen schließt es.
- In der App: `ui/Ui2ChoiceMenu.kt`.

## Bank
- Buchungen stehen nach Tagen gruppiert, mit dem Datum als Überschrift. Der Betrag ist immer vollständig, lange Namen werden gekürzt.
- Langes Drücken startet die Auswahl. Das Auswahlfeld bleibt oben stehen, die Buchungen laufen darunter durch.
- Zusätzliche Bilder zeigen Zustände derselben Seite: `Bank-Konto-offen`, `Bank-Status-offen`, `Bank-Auswahl`, `Bank-Auswahl-Aktionen` (Quelle `Bank` bzw. `Bank-Konten-Tablet`) und `Buchung-Kategorie-offen` (Quelle `Buchung`).
- Maßgeblich für das Tablet ist `Bank-Konten-Tablet`; `Bank-Tablet` zeigt die Liste mit Vorschau daneben.

## Belege
- Übersicht (`Belege`): nach Monaten gruppiert, mit Monatssumme. Zeile mit Bild, Betrag, Prüfstatus und „Bankbuchung ✓“. Kein Löschen in der Zeile und kein zweiter Plus-Knopf; „Scannen“ steht in der unteren Leiste.
- KI-Suche im Suchfeld, Status und Sortierung als Auswahlfelder (`Belege-Status-offen`). Ansicht, Kategorie und Export stehen hinter dem Filterknopf oben rechts.
- Details (`Belegdetails`): Kopf mit Betrag, großer Beleg, vier Aktionen, Angaben als Kacheln (Antippen öffnet das Formular), Papierkorb oben rechts. Ganz oben steht nur, was noch fehlt („Noch 4 Dinge offen“); Erledigtes verschwindet (`Belegdetails-Fertig`). Nichts steht doppelt: keine Tabelle „Extrahierte Belegdaten“, keine technischen IDs, kein Google-Drive-Status. Ohne Belegbild schrumpft das Bildfeld auf den Hinweis.
- „Bankbuchung zuordnen“ klappt Suche und passende Buchungen direkt unter dem Schritt auf (`Belegdetails-Buchung-offen`), ebenso die Kategorie-Auswahl und die DATEV-Freigabe (`Belegdetails-DATEV-offen`). Die Freigabe geht erst mit Kategorie.
- Tablet: Liste und Details nebeneinander (`Belege-Tablet`); Formular und Prüfung öffnen als eigene Seite.

## App zurücksetzen (`Zuruecksetzen`)
- Rote Zeile ganz unten in den Einstellungen, eigene Seite. Erst steht dort, was gelöscht wird und was bleibt, dann die letzte Vollsicherung, zuletzt die Bestätigung.
- Der rote Knopf wird erst aktiv, wenn „LÖSCHEN“ eingetippt ist.
