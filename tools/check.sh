#!/usr/bin/env bash
# CI and a locally shared check command: each CI transfers a section, local running all without parameters.
#   tools/check.sh # All
#   tools/check.sh 1KT cli # Just run these: core | cli | app | relay
# Needs: core, app for JDK 17; app for Android 6KT and Go (APK with companions/tailscale compiled program); cli for Python 3.10+; relay for Go.
set -euo pipefail
cd "$(dirname "$0")/.."
PY="${PYTHON:-python3}"

core() {
  ./gradlew :core:test --stacktrace
}

cli() {
  # cliTest Run first. cliContractTest(True through the real subprocess) Python CLIRun again companions/ultronpro/tests Down unittest。
  ./gradlew :core:cliTest -PultronproPython="$PY" --stacktrace
  "$PY" -m unittest discover -s tools/i18n -v
  "$PY" tools/i18n/translations.py check
  "$PY" -m unittest discover -s tools -p 'test_pull_logs.py' -v
  "$PY" -m unittest discover -s tools/voice-models -v
  "$PY" -m unittest discover -s plugins -p 'test_*.py' -v
  "$PY" -m unittest discover -s tools/mcp/tests -p 'test_*.py' -v
  "$PY" tools/mcp/build_catalog.py --check
  "$PY" -m unittest discover -s tools/sandbox -p 'test_*.py' -v
  "$PY" -m unittest discover -s tools/release -p 'test_*.py' -v
}

app() {
  (cd companions/tailscale && go vet ./... && go test ./...)
  # The assembleDebug verification sheet detects a package path that is not accessible; the equipment test is compiled and not run.
  ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin --stacktrace
  # The stock problem is frozen at app/lint-baseline.xml and only new error-level problems are blocked.
  ./gradlew :app:lintDebug --stacktrace
}

relay() {
  (cd companions/relay && go test ./...)
  # relayTest first exits the real gateway from go build and then runs the Kotlin gateway on the loops.
  ./gradlew :core:relayTest --stacktrace
}

steps=("$@")
[ ${#steps[@]} -eq 0 ] && steps=(core cli app relay)
for s in "${steps[@]}"; do
  case "$s" in
    core|cli|app|relay) echo "== $s"; "$s" ;;
    *) echo "Unknown check session: $s (optional core, cli, app, relay)" >&2; exit 2 ;;
  esac
done
