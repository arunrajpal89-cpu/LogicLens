#!/usr/bin/env bash
# Starts the LogicLens admin viewer (defaults: localhost 5050).
# Usage: scripts/run-viewer.sh [serverHost] [port] [viewerName] [--no-color]
cd "$(dirname "$0")/.."
JAVA="java"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"; fi
if [ ! -d out/logiclens ]; then ./scripts/build.sh || exit 1; fi
if [ $# -lt 2 ]; then
  set -- localhost 5050 "$@"
fi
exec "$JAVA" -cp out logiclens.viewer.LogViewer "$@"
