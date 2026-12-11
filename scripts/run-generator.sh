#!/usr/bin/env bash
# Starts the fake log generator.
# Usage: scripts/run-generator.sh <outputFile> <web|db|payment> [linesPerSecond] [errorRatePercent]
cd "$(dirname "$0")/.."
JAVA="java"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"; fi
if [ ! -d out/logiclens ]; then ./scripts/build.sh || exit 1; fi
if [ $# -lt 2 ]; then
  echo "Usage: scripts/run-generator.sh <outputFile> <web|db|payment> [linesPerSecond] [errorRatePercent]"
  echo "Example: scripts/run-generator.sh sample/web.log web 2 2"
  exit 2
fi
exec "$JAVA" -cp out logiclens.tools.LogGenerator "$@"
