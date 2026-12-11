#!/usr/bin/env bash
# Starts a LogicLens agent that tails one log file.
# Usage: scripts/run-agent.sh <serverHost> <port> <agentName> <logFilePath> [--from-start] [--no-color]
cd "$(dirname "$0")/.."
JAVA="java"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"; fi
if [ ! -d out/logiclens ]; then ./scripts/build.sh || exit 1; fi
if [ $# -lt 4 ]; then
  echo "Usage: scripts/run-agent.sh <serverHost> <port> <agentName> <logFilePath> [--from-start] [--no-color]"
  echo "Example: scripts/run-agent.sh localhost 5050 web-server-1 sample/web.log"
  exit 2
fi
exec "$JAVA" -cp out logiclens.agent.LogAgent "$@"
