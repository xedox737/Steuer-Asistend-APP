# Design-Vorlagen ImmoPilot (Stand 29.12.2026)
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

## Dokumente
- Übersicht (`Dokumente`, Auswahl des Nutzers vom 01.01.2027): Offenes zuerst in einer orangen Karte (höchstens drei, darunter „Alle anzeigen“), dann feste Ordner. Ein Tipp öffnet den Ordner als Liste (`Dokumente-Ordner`). Die Art eines Dokuments bestimmt seinen Ordner. „Originale deiner Belege“ steht grau am Ende und zählt oben nicht mit. Die Suche schaut auch in Inhalt und Mieternamen und zeigt statt der Ordner die Treffer.
- Details (`Dokument-pruefen`): gleicher Aufbau wie Belegdetails. Oben steht nur, was noch fehlt; „Angaben bestätigen“ klappt auf und fragt einmal nach. „KI lesen“ erscheint nur, wenn die KI eingebaut ist. Alles Übrige (Bearbeiten, Bestätigen, Papierkorb) geht ohne KI.
- Kein Knopf „In Drive sichern“ am einzelnen Dokument (Wunsch des Nutzers vom 01.01.2027); gesichert wird unter „Daten & Sicherung“ → „Google Drive“.
- „Bearbeiten“ und die Kacheln öffnen eine eigene Seite (`Dokument-bearbeiten`). Der Papierkorb liegt in der Übersicht oben rechts; endgültig gelöscht wird dort nichts.
- Tablet: Übersicht oder Ordner links, das gewählte Dokument rechts (`Dokumente-Tablet`, `Dokument-pruefen-Tablet`).

## App zurücksetzen (`Zuruecksetzen`)
- Rote Zeile ganz unten in den Einstellungen, eigene Seite. Erst steht dort, was gelöscht wird und was bleibt, dann die letzte Vollsicherung, zuletzt die Bestätigung.
- Der rote Knopf wird erst aktiv, wenn „LÖSCHEN“ eingetippt ist.

## KI & Assistent
- Zugang (`Assistent-Knopf`): violetter Knopf oben rechts im Kopfbereich, auf jeder Seite an derselben Stelle (Variante A, vom Nutzer gewählt). Ältere Vorlagen zeigen ihn noch nicht.
- Handy: Der Assistent öffnet sich über der aktuellen Seite und kennt sie (`Assistent`, `Assistent-Antwort`). Schließen und Android-Zurück führen dorthin zurück. Tablet: rechts neben der Seite (`Assistent-Tablet`).
- Änderungen zeigen alt und neu mit Begründung und werden bestätigt (`Assistent-Vorschlag`). Vor dem Senden an eine Cloud-KI ist der genaue Text mit Platzhaltern sichtbar (`Assistent-Senden`).
- **Es erscheinen überall nur aktivierte KIs.** Aktiviert heißt: eingeschaltet und Schlüssel hinterlegt beziehungsweise lokales Modell geladen. Alle anderen stehen nur unter „KI hinzufügen“, das direkt darunter aufklappt (`KI-hinzufuegen-offen`).
  - Genau eine aktiv (`KI-auswaehlen-eine`, `Assistent-nur-Gemini`): keine Auswahl, kein „Zuerst fragen“, kein „Dann fragen“; der Name steht ohne Pfeil da.
  - Mehrere aktiv (`KI-auswaehlen`, `Assistent-KI-offen`): Umschalten im Assistenten, Reihenfolge und KI je Aufgabe in den Einstellungen – jeweils nur mit den aktiven.
  - Keine aktiv (`Assistent-ohne-KI`): Suche in Daten und Gehirn geht weiter, dazu „KI einrichten“, das die KI-Einstellungen öffnet.
  - `Assistent-Senden` gibt es nur für aktive Cloud-KIs; „Nur lokal antworten“ nur mit aktiver lokaler KI.
- Stand 15b: Ohne KI heißt der Untertitel „Fragen, finden, zuordnen“ (bis 15d „Fragen und finden“). Hilft eine KI, steht dort ihr Name als violette Marke statt neben der Immobilie. Seit 15c gibt es `Assistent-Senden` für Fragen, ohne „Nicht mehr fragen“ (Senden braucht immer eine Bestätigung); dafür lassen sich Wörter verdecken, die die App nicht als Namen erkannt hat. „Nicht senden“ steht statt „Nur lokal antworten“, weil immer nur eine KI ausgewählt ist. Es fehlt noch das Mikrofon. Seit 16a gibt es `Assistent-Vorschlag` für Belege; „Übernehmen“ und „Ändern“ stehen untereinander, „Ändern“ klappt die Auswahl in der Karte auf. Seit 16b gibt es dieselbe Karte für Bankbuchungen, dort steht beim Ändern zuerst die Art (Zuordnen, Beleg, Umbuchung, Privat). Seit 16c steht über der Karte „So hat die KI den Auftrag verstanden“, wenn eine KI geholfen hat. Vom `KI-Protokoll` gibt es die übernommenen Änderungen mit „Rückgängig“, noch ohne Verbrauch und Gesendetes; es steht im Assistenten und in den KI-Einstellungen. Statt der Marke mit der Immobilie gibt es ein Auswahlfeld, das darunter aufklappt; es erscheint ab zwei Immobilien. Seit 16d gibt es dieselbe Karte für Fristen aus Dokumenten: Sie zeigt immer die Fundstelle, „Ändern“ öffnet Titel und Datum. Seit 17 gibt es `KI-Selbststaendigkeit` ohne die Zeile „Texte schreiben“; der Knopf des Assistenten trägt eine kleine Zahl, wenn er etwas selbst erledigt hat, im Protokoll steht dort „Selbst erledigt“.
- Gehirn (`Gehirn`, `Gehirn-Vorwissen`, `Gehirn-Eintrag`, `Gehirn-Tablet`): Reiter Gelernt, Regeln, Vorwissen. Unsicheres steht oben unter „Bitte prüfen“. Jeder Eintrag zeigt seine Herkunft.
- **Alles zum Einrichten der KI steht auf der Seite `KI-Einstellungen`** (Vorgabe des Nutzers): KI verwenden, `KI-auswaehlen` mit „KI hinzufügen“, API-Schlüssel, `KI-Selbststaendigkeit`, Datenschutz der KI, Link zum Gehirn, `KI-Protokoll` mit Verbrauch. In den App-Einstellungen (`Einstellungen`) steht dafür nur eine Zeile „KI-Einstellungen“. Die Zeile „API-Schlüssel“ ist von dort hierher gewandert; der Schlüssel für Google Routes wird in der Zeile „Google Routes“ eingetragen. Schlüssel werden weiter auf `KI-Anbieter` eingetragen. Der Assistent richtet nichts ein, er wechselt nur zwischen aktiven KIs.
- In der App heißt das Gehirn „Gedächtnis“ (Nutzer, 29.12.2026, vorläufig); die Bilder zeigen noch „Gehirn“. Der Titel steht in `GehirnModul.menue`.
- Ohne eigene Vorlage, aus den vorhandenen Bausteinen: Seite „Regelmäßige Ausgaben“ (Gedächtnis und „Zu erledigen“ führen dorthin), Seite „Eigene Notizen“ und die Hinweise am Beleg.
- Das Gehirn steht nur noch in den App-Einstellungen, nicht mehr zusätzlich unter „Mehr“ (Nutzer, 29.12.2026). Die Bilder `Mehr` zeigen es noch. Google Routes ist keine KI und steht in den Einstellungen unter „Allgemein“.

## Verbesserungen (nur Test-App)
- `Verbesserungen`, `Verbesserungen-Detail`, `Verbesserungen-Tablet`: Vorschläge mit der Beobachtung dahinter, eigene Ideen, Bericht zum Teilen (enthält die mit „In den Bericht“ gewählten Vorschläge und alle Ideen). Erreichbar unter „Mehr“, nur in der Test-App; wird später entfernt.
