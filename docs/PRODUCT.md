# ImmoPilot – Produktziele

Diese Datei beschreibt die Richtung. Sie ist **kein Auftrag zum Bauen**: Umgesetzt wird nur, was in `docs/PLAN.md` steht oder ausdrücklich beauftragt ist.

## Für wen
Vermieter: von der einzelnen Wohnung bis zu mehreren Mehrfamilienhäusern, mit Gewerbeeinheiten und Garagen.

Leitidee (Vorschlag): „Für private Vermieter in wenigen Minuten verständlich.“

## Wie die App sein soll
Schlank, übersichtlich, intuitiv, modern, technisch auf aktuellem Stand, leicht erweiterbar.

## Später möglich
- Kommerzieller Verkauf
- Cloud-Version; Android, Apple und Web (siehe `docs/COMMERCIAL_WEB_READINESS_ARCHITECTURE.md`)
- API und MCP
- KI-Assistent, der Aufgaben selbstständig erledigt. Löschen, Senden und Steuerfreigaben nur mit Bestätigung.

## Aufbau in Modulen
- App-Hülle (Start, Navigation, Einstellungen), Funktionsmodule, gemeinsamer Kern (Objekte, Einheiten, Mieter, Rechte), Speicher (lokal, später Cloud).
- Module kennen sich nicht gegenseitig; gemeinsame Daten laufen über den Kern.
- Jedes Modul meldet Menüeintrag, Seiten und Aktionen selbst an.
- Module werden fest eingebaut und je nach Tarif freigeschaltet (kein Nachladen von Programmcode).
- Schrittweise umstellen; Mieteingänge (Plan, Schritt 13) als erstes Muster.

## Feste Regeln
- Kein Datenverlust.
- Überall dieselbe Auswahl für Monat und Jahr.
- Nebenkostenabrechnung ist ein eigenes Modul.
- Handy und Tablet, verschiedene Displaygrößen.

## Früh mitdenken
- Einheitentyp: Wohnung, Gewerbe, Garage (Umsatzsteuer und Nebenkosten bei Gewerbe). Prüfen, ob das Datenmodell das schon kann.
- E-Rechnung bei Geschäftskunden, vor allem Gewerbe: Empfang seit 2025; Ausstellen ab 2027 bei über 800.000 Euro Vorjahresumsatz, ab 2028 grundsätzlich auch darunter (mit Ausnahmen).
- Heizkostenverordnung: fernablesbare Erfassungsgeräte bis 31.12.2026; mögliches Modul für die monatliche Verbrauchsinformation.
- Rollen und Rechte, Verschlüsselung, getestete Sicherungen.
- Vor einem Verkauf: DSGVO-Konzept und rechtliche Prüfung der Steuerfunktionen.

## Nächste Prioritäten
1. Emulatortests über GitHub ausführen und die App auf einem echten Gerät prüfen (Kamera, Scanner, Tastatur, Zurück-Taste); Fehler zuerst beheben.
2. Mit 3 bis 5 echten Vermietern testen.
