# Design-Vorlagen ImmoPilot (Stand 26.12.2026)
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
