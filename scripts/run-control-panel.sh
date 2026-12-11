#!/usr/bin/env bash
# Starts the LogicLens Demo Control Panel: one window that runs the whole demo
# (server, 3 generators, 3 agents, dashboard) and its failure scenarios.
# Usage: scripts/run-control-panel.sh [port]
cd "$(dirname "$0")/.."
JAVA="java"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"; fi
if [ ! -d out/logiclens ]; then ./scripts/build.sh || exit 1; fi
exec "$JAVA" -cp out logiclens.demo.DemoControlPanel "$@"
