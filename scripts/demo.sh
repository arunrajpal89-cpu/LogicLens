#!/usr/bin/env bash
# LogicLens full demo (Linux/macOS):
#   1 server + 3 generators (web, db, payment) + 3 agents (web-server-1, db-server, payment-app).
# Everything runs in the background; the server console is shown in this terminal.
# Press Ctrl+C here to stop the whole demo.
#
# Usage: scripts/demo.sh [port]
cd "$(dirname "$0")/.."
PORT="${1:-5050}"
JAVA="java"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"; fi
[ -d out/logiclens ] || ./scripts/build.sh || exit 1

OUT=demo-output
mkdir -p sample "$OUT" logs
rm -f sample/*.log sample/*.ctl "$OUT"/*

PIDS=()   # every background process we start
# Stop everything started by this script on exit / Ctrl+C.
cleanup() {
  trap - INT TERM EXIT
  echo
  echo "Stopping demo..."
  [ -f "$OUT/server.pid" ] && kill "$(cat "$OUT/server.pid")" 2>/dev/null   # SIGTERM -> graceful shutdown hook
  sleep 2
  kill "${PIDS[@]}" $(jobs -p) 2>/dev/null    # generators, agents and the helper 'tail' processes
  kill -- -$$ 2>/dev/null                     # anything else left in our process group
}
trap cleanup INT TERM EXIT

echo "Starting LogServer on port $PORT ..."
"$JAVA" -cp out logiclens.server.LogServer "$PORT" > "$OUT/server.out" 2>&1 &
echo $! > "$OUT/server.pid"; PIDS+=($!)
sleep 2

# Each generator reads commands from a control file: "echo 60 >> sample/db.ctl" sets its error rate.
for p in web db payment; do
  : > "sample/$p.ctl"
  tail -f "sample/$p.ctl" | "$JAVA" -cp out logiclens.tools.LogGenerator "sample/$p.log" "$p" 2 2 > "$OUT/generator-$p.out" 2>&1 &
  PIDS+=($!)
done
sleep 1

start_agent() { # name file
  "$JAVA" -cp out logiclens.agent.LogAgent localhost "$PORT" "$1" "$2" > "$OUT/agent-$1.out" 2>&1 &
  echo $! > "$OUT/agent-$1.pid"; PIDS+=($!)
}
start_agent web-server-1 sample/web.log
start_agent db-server    sample/db.log
start_agent payment-app  sample/payment.log
sleep 1

cat <<INFO

======================================================================
 LogicLens demo is running (server port $PORT)
======================================================================
 1. Open a NEW terminal and start a viewer:
        scripts/run-viewer.sh localhost $PORT
    then try:  agents | live | filter ERROR | filter ALL | search timeout | stats | alerts

 2. Trigger a HIGH error-rate alert (db generator to 60% errors):
        echo 60 >> sample/db.ctl          (back to normal: echo 2 >> sample/db.ctl)

 3. Trigger a CRITICAL keyword alert:
        echo oom >> sample/web.ctl

 4. Agent offline / back online:
        kill \$(cat $OUT/agent-payment-app.pid)      -> CRITICAL offline alert in ~15-20 s
        scripts/run-agent.sh localhost $PORT payment-app sample/payment.log   -> back-online alert

 5. Server restart (agents buffer and re-send, nothing lost):
        kill \$(cat $OUT/server.pid)                  (graceful shutdown)
        scripts/run-server.sh $PORT                   (in another terminal; watch agents reconnect)

 Component output: $OUT/*.out     Persisted logs: logs/*.log
 Press Ctrl+C here to stop everything.
======================================================================

INFO
# 'wait' (unlike a foreground command) is interrupted by signals, so Ctrl+C runs cleanup at once.
tail -n +1 -f "$OUT/server.out" &
PIDS+=($!)
wait $!
