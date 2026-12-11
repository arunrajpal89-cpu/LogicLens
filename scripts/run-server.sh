#!/usr/bin/env bash
# Starts the LogicLens server (default port 5050).
# Usage: scripts/run-server.sh [port] [--verbose] [--no-color]
cd "$(dirname "$0")/.."
JAVA="java"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"; fi
if [ ! -d out/logiclens ]; then ./scripts/build.sh || exit 1; fi
exec "$JAVA" -cp out logiclens.server.LogServer "$@"
