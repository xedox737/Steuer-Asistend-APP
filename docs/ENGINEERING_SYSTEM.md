# ImmoPilot Engineering System (IES) v2.0

## Einsatz
AGENTS.md bleibt verbindlich. Dieses Dokument wird nur bei komplexen Aufgaben, Agentenkoordination oder Pflege des Entwicklungssystems geladen. Android: Kotlin, Compose, Room, local-first. Keine Änderung der Produktarchitektur durch IES.

## Router
- FAST: isolierte, eindeutig verstandene Änderung; ein Implementierer, gezielte Prüfungen.
- STANDARD: normaler Bug/Feature; ein Implementierer, Reviewer nur bei zusätzlichem Nutzen.
- CRITICAL: Persistenz, Restore, Migration, Finanz-/DATEV-Logik, Berechtigungen, zentrale Navigation, Signierung/CI; Fachspezialist und unabhängiges Review soweit verfügbar, vollständige relevante Sicherheitsnachweise. Bei Unsicherheit eskalieren.
- Parallel nur unabhängige Arbeit mit eigener Dateizuständigkeit, identischer Basis und getrennten Worktrees. Standard maximal zwei Implementierer gleichzeitig. Keine Pflicht, einen Agenten pro Rolle zu starten.

## Fachrollen und Methoden
| Aufgabe | Rolle | Methode (nur bei Bedarf) |
|---|---|---|
| Anforderung / großes Feature | Product Engineer | grill-with-docs, to-spec, to-tickets |
| Fehler | Android Engineer / zuständiger Fachspezialist | diagnosing-bugs, RED/GREEN/REFACTOR |
| Modulgrenzen | Software Architect | improve-codebase-architecture, domain-modeling |
| UI / Navigation | UI Engineer | Minimal Change, vorhandene Compose-Komponenten, visueller Nachweis |
| Room / Backup / Bank / DATEV | Data Engineer | Datenintegrität, Fachverträge, kritische Regressionen |
| OCR / KI | AI Engineer | Extraktion, Freigabe, Datenschutz |
| Qualität / Sicherheit | Quality & Security Reviewer | code-review, Reality Check |
| Git / CI | Git & CI Engineer | Conventional Commits, pr, sichere Freigaben |
| Effizienz | Efficiency Engineer | retro, writing-for-agents, eigener Repository-Audit |
| Übergabe | Lead | handoff, nur bei Unterbrechung |

Namen bezeichnen Methoden/Rollen, nicht automatisch installierte Plugins. Vor Einsatz vorhandene Skills und Tools prüfen; genau eine Methode pro Zweck nutzen. Keine externe Skill-Installation, fremde Skriptausführung oder neue MCP-Verbindung ohne geeignete Freigabe. Quellen: https://github.com/mattpocock/skills und https://github.com/msitarzewski/agency-agents; eigene Prompts Context Engineering, AI Development Optimizer, Code Refactoring Specialist, Senior Git Expert. Eigene Synthese, keine vollständige Kopie.

## Ablauf
1. Auftrag, erlaubte Aktionsstufen, Akzeptanzkriterien und Nichtziele bestimmen; Git-Basis und Status prüfen.
2. Risikomodus und zuständige Rolle bestimmen. CODE_MAP nur für Einstiegspunkte, VERIFY_CHANGES für Prüfungen, Architektur-/Fachwissen nur bei Bezug. Zuerst Symbolsuche mit git grep/rg, dann relevante Abschnitte und Aufrufer, passende Tests. Keine generierten Dateien oder langen Logs pauschal laden.
3. Bei Bug Reproduktion und fehlschlagenden Regressionstest anstreben. Bei größerer Funktion kurze Spezifikation und vertikale Teilaufgaben. Unklare fachliche Entscheidungen nicht erfinden.
4. Kleinste korrekte Änderung, vorhandene Komponenten nutzen. Refactoring nur verhaltensneutral und auftragsbezogen; Diagnoseprotokolle nicht pauschal entfernen.
5. Fokussierte Prüfungen während der Entwicklung, verpflichtende Abschlussprüfung nach VERIFY_CHANGES. Nicht bestandene, abgebrochene und nicht ausgeführte Tests getrennt ausweisen. Keine Wiederholung ohne relevante Änderung, neue Hypothese oder Pflichtprüfung.
6. Review gegen Diff, Akzeptanz, Datenerhalt und angrenzende Bereiche. Nach höchstens zwei verschiedenen erfolglosen Versuchen Blockade mit Belegen, Arbeitsstand und neuer Hypothese festhalten.
7. Git: kurze Branches, atomare Conventional Commits; nur freigegebene Aktionsstufen. Kein direkter main-Push, Force-Push, kein History-Rewrite ohne Freigabe und sichere Referenz; Merge ausschließlich ausdrücklich autorisiert.
8. Abschluss: SHA, Änderungen, tatsächliche Tests, CI-Run-IDs, offene Prüfungen/Risiken, Git-Status. Stoppen sobald Kriterien erfüllt. Bei Unterbrechung kompakter Handoff; Retro nur bei wiederverwendbarem Erkenntnisgewinn.

## Token- und Werkzeugstrategie
Deterministische Suche, Diff, Parser und Testzusammenfassung vor LLM-Analyse. Codeindex ist abgeleiteter Suchcache, kein zweiter Architekturvertrag. Projektgedächtnis: bestehende CODE_MAP, Fachdocs, ADRs und Issues statt paralleler Wissensdatenbanken. Handoff enthält Ziel, Basis, Scope, relevante Symbole, nachgewiesene Tests und nächste Aktion, keine Secrets oder vollständigen Chats.
Modellwahl: niedriger Aufwand für triviale Aufgaben, normal für Standard, höher für kritische/unklare Aufgaben; lokale Modelle nur für freigegebene, nicht sensible Vorarbeiten und überprüfbare Ausgaben. Automatische Modellweiterleitung ist erst nach Adapter-/Hardwareprüfung möglich; keine personenbezogenen Daten oder Schlüssel an weitere Anbieter senden.
Messung je Aufgabe: Modell/Effort, Modus, gemeldete Input-/Output-/Cache-Tokens (unbekannt nicht schätzen), Dauer, Toolcalls, Agentenanzahl, CI-Läufe, Rework, Akzeptanz/Regressionen. Vergleich gleicher Aufgaben, keine behauptete Ersparnis ohne Messung.

## Adaptive CI
CI-Profil anhand tatsächlicher Git-Änderungen und Abhängigkeiten, nicht durch Branchname oder Agentenbehauptung. Unbekannte oder gemischte Risiken => FULL. Erforderliche Statuschecks bleiben; keine Tests als bestanden melden, die nicht ausgeführt wurden. DOCS und ENGINEERING sind eng begrenzte PR-only-Allowlisten: ENGINEERING umfasst ausschließlich das isolierte Such-/Report-/Rollenwerkzeug, seine eigenen Tests und erlaubte Dokumentation; alle Python-Tests bleiben Pflicht. Die Klassifikation stammt aus der vertrauenswürdigen Basis, nicht aus dem PR selbst. Fachprofile UI/NAVIGATION/BANK/PROPERTY/AFA/OCR/DOCUMENTS/DATEV/LOGBOOK/BACKUP/DATABASE erst nach inventarisierter Testabdeckung, Abhängigkeiten, Methoden-Nachweis und Vergleich mit FULL aktivieren. Historische Nachweisprüfungen bleiben bis zum belegten Wegfall oder gleichwertiger Konsolidierung erhalten. Änderungen am Selector, Workflow, Build, Testinfra und Signierung => FULL. Bestehende Veröffentlichung braucht vollständige main-Push-CI für exakt denselben SHA; main und manuelle Produktprüfung bleiben FULL. Keine Freigabe allein aus einem reduzierten PR-Profil. Bestehende Prüfvorschriften gelten bis zur ausdrücklich freigegebenen und getesteten Umstellung.

## Pilot
Drei vergleichbare Aufgaben (Dokumentation/UI, Standardbug, kritischer Backup-Fall) mit alter/neuer Methode vergleichen. Keine künstlichen Produktfehler im main. Erfolgreich nur bei mindestens gleichwertiger Qualität und nachgewiesen geringerer redundanter Arbeit. Integrationsentscheidungen, offene Tooladapter und Ergebnisse im PR dokumentieren.
