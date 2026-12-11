#!/usr/bin/env bash
# Starts the LogicLens graphical dashboard (defaults: localhost 5050).
# Usage: scripts/run-dashboard.sh [serverHost] [port] [name]
cd "$(dirname "$0")/.."
JAVA="java"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"; fi
if [ ! -d out/logiclens ]; then ./scripts/build.sh || exit 1; fi
exec "$JAVA" -cp out logiclens.dashboard.LogDashboard "$@"
