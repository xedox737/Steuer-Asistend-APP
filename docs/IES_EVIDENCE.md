# IES: Arbeitsnachweise

Keine zweite Projektdokumentation: CODE_MAP, Fachdocs, Issues und vorhandene ADRs bleiben Quellen. Neue Entscheidungen nur bei wiederverwendbarem Nutzen dokumentieren.

## Handoff (nur bei Unterbrechung)
- Ziel / Akzeptanz / Nichtziele:
- Basis-SHA / Arbeits-SHA / Branch:
- Geänderte Dateien und relevante Symbole:
- Beobachtete Ursache / Entscheidung:
- Tatsächlich ausgeführte Prüfungen (Befehl, Ergebnis, SHA, Umgebung):
- Offene Risiken / nächste Aktion / erlaubte Git-Stufe:

## Messung (je Pilotaufgabe, keine personenbezogenen Daten)
- Aufgaben-ID, Risikomodus, Modell/Effort:
- Input-, Output-, Cache-Tokens (nur Anbieterwerte, sonst unbekannt):
- Dauer, Agenten, Toolcalls, CI-Runs, Rework:
- Akzeptanz, Regressionen, offene Prüflücken:
Vergleich nur bei vergleichbarer Aufgabe und Prüftiefe. Keine künstliche Tokenersparnis durch fehlende Tests.

## Modellwahl
FAST: niedrigere Denktiefe; STANDARD: normale; CRITICAL: hohe und fachliche Prüfung. Agentenplattform muss die Umschaltung tatsächlich unterstützen. Lokale Ollama-Nutzung nur nach expliziter Freigabe und Hardware-/Adapterprüfung; keine automatische Übertragung von Quellcode, Nutzerdaten oder Secrets. Ohne Adapter bleibt die Modellwahl eine Empfehlung.
