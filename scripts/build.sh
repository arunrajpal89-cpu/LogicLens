#!/usr/bin/env bash
# Compiles all LogicLens sources into ./out using plain javac (Java 17+).
set -e
cd "$(dirname "$0")/.."
JAVAC="javac"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/javac" ]; then JAVAC="$JAVA_HOME/bin/javac"; fi
rm -rf out
mkdir -p out logs sample
find src -name "*.java" > out/sources.txt
"$JAVAC" -encoding UTF-8 --release 17 -Xlint:all -d out @out/sources.txt
rm -f out/sources.txt
echo "Build OK -> out/"
