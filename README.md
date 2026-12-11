# LogicLens

**Real-Time Distributed Log Aggregation and Analysis System with Rule-Based Alerting Using Java TCP Sockets**

LogicLens collects log lines from many machines/applications into one central server in real time.
Administrators watch live logs, filter and search them, see statistics, and receive automatic alerts
(error spikes, critical keywords, agents going offline) - either in a **graphical dashboard** or in a console viewer.

Two ways to use it:

* **Presentation mode** - `scripts\run-control-panel.bat` opens one window that starts everything and has
  one-click failure scenarios; the dashboard shows agent cards, live logs, charts and alert pop-ups.
  On Windows, double-click `START_DEMO.bat` to build and start everything in one step.
* **Technical mode** - each program in its own terminal with the console viewer, as described under "Run" below.

Pure Java 17+, standard library only. No Maven/Gradle and no external libraries. Runs on Windows and Linux.

---

## Features

| Area | What it does |
|---|---|
| **LogServer** | Multithreaded TCP server (one thread per connection, cached thread pool). Accepts any number of agents and viewers. |
| **Storage** | Last 10,000 entries in an in-memory ring buffer, and every entry appended to `logs/<agentName>.log`. |
| **LogAgent** | Tails a file like `tail -f` (500 ms poll), handles truncation/rotation, sends heartbeats every 5 s. |
| **Resilience** | Agent buffers up to 5,000 lines while the server is down, reconnects every 3 s and re-sends. Application-level ACKs mean **no lines are lost**, even across a server restart. |
| **LogViewer** | Interactive console: live stream (all or one agent), level filter, search, stats tables, agent list, alert history. Auto-reconnects. |
| **Alerts** | `ERROR_RATE` (>5 ERRORs/60 s, HIGH, 30 s cooldown), `KEYWORD` (OutOfMemory / FATAL / Disk full, CRITICAL), `AGENT_OFFLINE` (15 s silence, CRITICAL), `AGENT_BACK_ONLINE` (INFO). Pushed to all viewers. |
| **Statistics** | Total lines, per level, per agent, errors in the last 60 s, top 5 ERROR messages, busiest agent. |
| **LogGenerator** | Realistic fake logs (`web`, `db`, `payment` profiles). Change the error rate live by typing a number. |
| **Dashboard (GUI)** | Swing window: green/red agent cards, color-coded live log table with level/agent filter and pause, search and statistics windows, lines-per-second chart, errors-per-agent bar chart with the alert threshold drawn in, red alert banner and alert history. |
| **Demo Control Panel** | One window that starts the server, 3 generators, 3 agents and the dashboard as separate processes, with error-rate sliders, scenario buttons (database failure, out of memory, crash/restart an agent, restart the server) and a tab with each program's output. |
| **Real application logs** | Lines that are not in LogicLens format are still accepted: level and timestamp are detected in Chrome/Edge, Python `logging`, Java/Spring/Log4j, `java.util.logging`, JSON and most other common formats. |
| **Desktop notifications** | The dashboard shows a Windows/Linux tray notification and beeps for HIGH and CRITICAL alerts (can be switched off). |
| **Console UI** | ANSI colors (INFO white, WARN yellow, ERROR red, ALERT bold red), `--no-color` flag, neat ASCII tables. |

---

## Architecture

```
  Machine A                 Machine B                 Machine C
 +-----------------+       +-----------------+       +-----------------+
 | LogGenerator    |       | LogGenerator    |       | LogGenerator    |
 |   writes ->     |       |   writes ->     |       |   writes ->     |
 |  sample/web.log |       |  sample/db.log  |       | sample/payment  |
 |       ^ tail    |       |       ^ tail    |       |       ^ tail    |
 | LogAgent        |       | LogAgent        |       | LogAgent        |
 | "web-server-1"  |       | "db-server"     |       | "payment-app"   |
 +--------+--------+       +--------+--------+       +--------+--------+
          |  REGISTER / LOG / HEARTBEAT (TCP, one line per message)
          +-------------------------+-------------------------+
                                    v
             +--------------------------------------------------+
             |                 LogServer :5050                  |
             |  accept() loop -> cached thread pool             |
             |   ClientHandler (1 thread per connection)        |
             |        |                                         |
             |        v  onLogReceived(entry)                   |
             |  +-----------+ +-----------+ +---------------+   |
             |  | LogStore  | |StatsEngine| |  AlertEngine  |   |
             |  | ring+files| | counters  | | rules+history |   |
             |  +-----------+ +-----------+ +-------+-------+   |
             |  +-------------+  +------------------+|          |
             |  |AgentRegistry|<-| HeartbeatMonitor ||(5 s)     |
             |  +-------------+  +------------------+v          |
             |              +-------------------------+         |
             |              | Broadcaster -> outboxes |         |
             |              +------------+------------+         |
             +---------------------------|----------------------+
                     LOG / ALERT / RESULT|  (TCP)
                   +---------------------+---------------------+
                   v                                           v
          +-----------------+                         +-----------------+
          | LogViewer (adm1)|                         | LogViewer (adm2)|
          | live, filter,   |                         | live db-server  |
          | search, stats   |                         | filter ERROR    |
          +-----------------+                         +-----------------+
```

---

## Project layout

```
LogicLens/
├── src/logiclens/
│   ├── common/   Protocol, LogEntry, LogLevel, Colors
│   ├── server/   LogServer, ClientHandler, AgentRegistry, LogStore, StatsEngine,
│   │             AlertEngine, AlertRule, Alert, HeartbeatMonitor, Broadcaster,
│   │             ViewerSession, ServerConsole
│   ├── agent/    LogAgent, FileTailer, LineBuffer, AgentConsole
│   ├── viewer/   LogViewer, ViewerConnection, ResultRenderer, TableFormatter
│   ├── dashboard/ LogDashboard, DashboardPanel, AgentCardsPanel, LogTableModel, ThroughputChart,
│   │             ErrorBarChart, AlertBanner, AlertsPanel, ResultDialogs, DesktopNotifier, Theme
│   ├── demo/     DemoControlPanel, DemoController, DemoProcess
│   └── tools/    LogGenerator
├── scripts/      build, run-server, run-agent, run-viewer, run-generator, run-dashboard,
│                 run-control-panel, demo (.sh + .bat)
├── START_DEMO.bat  one-click build + demo (Windows)
├── logs/         server-persisted logs (created at runtime)
└── sample/       generated demo log files (created at runtime)
```

Compared with the original plan, these small helper classes were added to keep classes focused:
`Alert`, `ViewerSession`, `ServerConsole`, `FileTailer`, `LineBuffer`, `AgentConsole`, `ResultRenderer` and `TableFormatter`.

---

## Requirements

* JDK 17 or newer (`javac` and `java`). Check with `java -version`.
* If `java` is not on your `PATH`, set `JAVA_HOME` to your JDK folder. All scripts use `%JAVA_HOME%\bin` / `$JAVA_HOME/bin` when it is set.

## Build

**Linux / macOS**
```bash
cd LogicLens
./scripts/build.sh          # compiles into ./out
```

**Windows (cmd or PowerShell)**
```bat
cd LogicLens
scripts\build.bat
```

Without the scripts, from the `LogicLens` folder:
```bash
javac -d out --release 17 $(find src -name "*.java")    # Linux
```

## Quick start - presentation mode

```bat
scripts\run-control-panel.bat
```
(`scripts/run-control-panel.sh` on Linux.) Press **Start demo**. The dashboard window opens by itself after a few
seconds. Then use the scenario buttons and watch the dashboard.

To use the dashboard with a server you started yourself: `scripts\run-dashboard.bat [host] [port]`.

## Run (each in its own terminal)

| Program | Linux | Windows |
|---|---|---|
| Server | `scripts/run-server.sh [port]` | `scripts\run-server.bat [port]` |
| Generator | `scripts/run-generator.sh sample/web.log web 2 2` | `scripts\run-generator.bat sample\web.log web 2 2` |
| Agent | `scripts/run-agent.sh localhost 5050 web-server-1 sample/web.log` | `scripts\run-agent.bat localhost 5050 web-server-1 sample\web.log` |
| Viewer | `scripts/run-viewer.sh localhost 5050` | `scripts\run-viewer.bat localhost 5050` |
| Dashboard | `scripts/run-dashboard.sh localhost 5050` | `scripts\run-dashboard.bat localhost 5050` |
| Control panel | `scripts/run-control-panel.sh [port]` | `scripts\run-control-panel.bat [port]` |

Direct `java` usage (after building, from the `LogicLens` folder):
```
java -cp out logiclens.server.LogServer [port] [--verbose] [--no-color]
java -cp out logiclens.agent.LogAgent <serverHost> <port> <agentName> <logFilePath> [--from-start] [--no-color]
java -cp out logiclens.viewer.LogViewer <serverHost> <port> [viewerName] [--no-color]
java -cp out logiclens.tools.LogGenerator <outputFile> <web|db|payment> [linesPerSecond] [errorRatePercent]
java -cp out logiclens.dashboard.LogDashboard [serverHost] [port] [name]
java -cp out logiclens.demo.DemoControlPanel [port]
```

* `--verbose` (server): print every received line on the server console.
* `--from-start` (agent): send the file's existing content first. By default the agent starts at the end, like `tail -f`.
* `--no-color`: plain output for terminals without ANSI support. The `NO_COLOR` environment variable works too.
* Server console: type `status` for a summary, or `quit` (or press Ctrl+C) for a graceful shutdown.
* Agent console: type `quit` for a graceful stop (same as Ctrl+C).
* Generator console: type `0`-`100` + Enter to change the error rate, `oom` to emit a CRITICAL line, `q` to quit.

### Viewer commands

| Command | Action |
|---|---|
| `live` | subscribe to all agents |
| `live <agent>` | subscribe to one agent |
| `stop` | stop the live stream |
| `filter <INFO\|WARN\|ERROR\|ALL>` | show only that level in the live stream (`ALL` clears it) |
| `search <keyword>` | search stored logs (newest 50 matches, case-insensitive) |
| `stats` | statistics tables |
| `agents` | name, file, ONLINE/OFFLINE, connected, last seen, line count |
| `alerts` | alert history (last 100) |
| `help` | list commands |
| `quit` | exit |

### Monitoring real applications

Point an agent at any text log file. Lines in LogicLens format are parsed exactly; any other line is kept whole
as the message, and the level and time are detected from it:

| Source | Example line | Detected |
|---|---|---|
| Chrome / Edge (`--enable-logging --v=1`) | `[1207/101502.123:ERROR:ssl_client_socket.cc(1048)] handshake failed` | ERROR, 12-07 10:15:02 |
| Python `logging` | `2026-12-07 10:15:02,123 - app - WARNING - disk at 91%` | WARN |
| Java / Spring Boot / Log4j | `2026-12-07T10:15:02.123Z ERROR 4242 --- [main] o.s.Boot : failed` | ERROR |
| `java.util.logging` | `SEVERE: Connection refused` | ERROR |
| JSON logs | `{"level":"error","msg":"timeout"}` | ERROR |

`FATAL`, `CRITICAL`, `SEVERE`, `ERR` count as ERROR; `WARNING` as WARN; everything else as INFO. Words such as
"no errors found" are *not* treated as errors (only upper-case level words or level words in brackets/`level=`
positions count). Example for Chrome on Windows:

```bat
"C:\Program Files\Google\Chrome\Application\chrome.exe" --enable-logging --v=1
scripts\run-agent.bat localhost 5050 chrome "%LOCALAPPDATA%\Google\Chrome\User Data\chrome_debug.log"
```

---

## Demo walkthrough

### One-command start

* **Linux:** `scripts/demo.sh` starts the server, 3 generators and 3 agents in the background. It shows the server
  console and prints the commands for each demo step. Ctrl+C stops everything.
* **Windows:** `scripts\demo.bat` opens one console window per component (server, 3 generators, 3 agents, viewer).

### Acceptance scenario

1. **Start the server:** `scripts/run-server.sh`
2. **Start 3 generators and 3 agents** (`web-server-1`, `db-server`, `payment-app`), or let the demo script do it.
3. **Open a viewer** and type `agents`. It shows 3 agents **ONLINE**.
4. Type `live`. Color-coded logs from all three agents scroll by.
5. Type `filter ERROR` (only red lines), then `filter ALL`, then `search timeout`.
6. **Set the db generator's error rate to 60.** Type `60` in its window, or on Linux run `echo 60 >> sample/db.ctl`.
   Within a few seconds the viewer shows
   `🚨 ALERT [HIGH] db-server: 6 ERRORs in last 60s` (or `[!] ALERT ...` without emoji support).
7. **Close the payment agent** (Ctrl+C or close its window). 15–20 s later the viewer shows
   `ALERT [CRITICAL] payment-app: Agent OFFLINE ...`. Start it again and the viewer shows `ALERT [INFO] payment-app: Agent is back ONLINE`.
8. **Restart the server while the agents run:** Ctrl+C (or `quit`) the server, wait a few seconds, then start it again.
   The agents print `Server localhost:5050 unreachable (...) - retrying in 3s, N lines buffered` and then
   `Connected ... flushing N buffered lines`.
   Every line arrives exactly once (`logs/*.log` matches `sample/*.log`).
9. Type `stats`. The totals match the number of lines generated.

---

## Notes and known limitations

* **Desktop notifications** need a system tray (standard on Windows; on Linux it depends on the desktop). If there
  is none, the dashboard still shows the banner, the alert list and beeps.
* The dashboard keeps the newest 5,000 lines in its table; older lines remain searchable on the server.

* **Delivery guarantee:** exactly-once across a *graceful* server restart (the server sends a final ACK). If the
  server process is killed abruptly, delivery is *at-least-once*: lines sent after the last ACK are re-sent and may
  appear twice. ACKs are sent every heartbeat (5 s) and every 100 lines, which keeps that window small.
* Lines written to a file **while its agent is not running** are skipped when the agent restarts (it starts at the
  end of the file). Use `--from-start` to send the whole file.
* The 10,000-entry search buffer, the counters and the alert history live in memory and reset when the server
  restarts. The `logs/` files are kept.
* No authentication or encryption (plain TCP).
* Very old Windows consoles (`conhost` without VT support) show raw escape codes. Use Windows Terminal, which is the
  default on Windows 11, or pass `--no-color`. The emoji needs a UTF-8 console, so the `.bat` scripts run `chcp 65001`.
* If an agent's file is replaced by a *larger* file between two 500 ms polls, rotation is detected only through the
  file identity (inode on Linux, creation time on Windows).
