#!/usr/bin/env bash
# Bearbeitet pro Durchlauf einen Schritt aus docs/PLAN.md in einer neuen Claude-Sitzung.
# Aufruf:  JAVA21_HOME=/pfad/jdk21 JAVA17_HOME=/pfad/jdk17 scripts/umbau.sh [Anzahl, Standard 1]
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
: "${JAVA21_HOME:?JAVA21_HOME setzen}" "${JAVA17_HOME:?JAVA17_HOME setzen}"
[ "$(git branch --show-current)" = "umbau" ] || { echo "Bitte zuerst: git switch umbau"; exit 1; }

for ((i = 1; i <= ${1:-1}; i++)); do
  [ -z "$(git status --porcelain)" ] || { echo "Es gibt nicht gespeicherte Änderungen. Abbruch."; exit 1; }
  grep -q '^- \[ \]' docs/PLAN.md || { echo "Kein offener Schritt mehr."; exit 0; }
  before=$(grep -c '^- \[x\]' docs/PLAN.md || true)

  JAVA_HOME="$JAVA21_HOME" claude -p \
    "Lies docs/PLAN.md. Bearbeite nur den ersten offenen Schritt nach den Regeln in CLAUDE.md. Die vollständige Prüfung führt danach das Skript aus; prüfe selbst gezielt mit den betroffenen Tests." \
    --allowedTools "Read,Edit,Write,Glob,Grep,Bash(gradle *),Bash(git status*),Bash(git diff*),Bash(git add *),Bash(git commit *)"

  [ "$(grep -c '^- \[x\]' docs/PLAN.md || true)" -gt "$before" ] || { echo "Schritt nicht abgehakt. Siehe 'Offene Fragen' in docs/PLAN.md."; exit 1; }

  echo "== Vollständige Prüfung =="
  trap 'echo "PRÜFUNG FEHLGESCHLAGEN: Der Schritt ist schon abgehakt. Nicht weitermachen, erst den Fehler beheben."' ERR
  JAVA_HOME="$JAVA21_HOME" gradle testDebugUnitTest -Proborazzi.test.record=true --no-daemon
  python3 .github/scripts/verify-test-execution.py
  JAVA_HOME="$JAVA17_HOME" gradle lintDebug assembleDebug assembleDebugAndroidTest --no-daemon
  git diff --check
  echo "== Schritt geprüft. Bitte auf dem Gerät ansehen. =="
done
