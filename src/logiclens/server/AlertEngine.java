package logiclens.server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import logiclens.common.Colors;
import logiclens.common.LogEntry;
import logiclens.common.LogLevel;

/**
 * Evaluates the alert rules (see {@link AlertRule}) and keeps the alert history.
 *
 * <ul>
 *   <li><b>ERROR_RATE</b> - per agent, a sliding window of ERROR timestamps; fires
 *       when more than 5 fall within 60 s, then stays quiet for a 30 s cooldown.</li>
 *   <li><b>KEYWORD</b> - message contains OutOfMemory / FATAL / Disk full.</li>
 *   <li><b>AGENT_OFFLINE / AGENT_BACK_ONLINE</b> - raised by the
 *       {@link HeartbeatMonitor} and by agent registration.</li>
 * </ul>
 *
 * <p><b>Synchronization:</b> {@link #onLog} is called concurrently by many agent
 * threads. Each agent has its own window deque, locked individually, so agents
 * never wait for each other. The history deque has its own lock.</p>
 */
public final class AlertEngine {

    private final Broadcaster broadcaster;
    private final Deque<Alert> history = new ArrayDeque<>();
    private final Map<String, Deque<Long>> errorWindows = new ConcurrentHashMap<>();
    private final Map<String, Long> lastRateAlert = new ConcurrentHashMap<>();

    /** @param broadcaster used to push every alert to all viewers */
    public AlertEngine(Broadcaster broadcaster) {
        this.broadcaster = broadcaster;
    }

    /**
     * Checks the per-line rules for a newly received entry.
     *
     * @param e the entry
     */
    public void onLog(LogEntry e) {
        checkKeyword(e);
        if (e.getLevel() == LogLevel.ERROR) {
            checkErrorRate(e);
        }
    }

    private void checkKeyword(LogEntry e) {
        String msg = e.getMessage().toLowerCase(Locale.ROOT);
        for (String k : AlertRule.CRITICAL_KEYWORDS) {
            if (msg.contains(k.toLowerCase(Locale.ROOT))) {
                raise(new Alert(AlertRule.KEYWORD, e.getAgent(), "'" + k + "' detected: " + e.getMessage()));
                return; // one alert per line is enough
            }
        }
    }

    private void checkErrorRate(LogEntry e) {
        String agent = e.getAgent();
        Deque<Long> window = errorWindows.computeIfAbsent(agent, k -> new ArrayDeque<>());
        long now = System.currentTimeMillis();
        int count;
        boolean fire = false;
        synchronized (window) { // the check-and-update must be atomic per agent
            window.addLast(now);
            while (!window.isEmpty() && now - window.peekFirst() > AlertRule.ERROR_RATE_WINDOW_MS) {
                window.pollFirst();
            }
            count = window.size();
            if (count > AlertRule.ERROR_RATE_THRESHOLD) {
                Long last = lastRateAlert.get(agent);
                if (last == null || now - last >= AlertRule.ERROR_RATE_COOLDOWN_MS) {
                    lastRateAlert.put(agent, now);
                    fire = true;
                }
            }
        }
        if (fire) {
            raise(new Alert(AlertRule.ERROR_RATE, agent,
                    count + " ERRORs in last " + AlertRule.ERROR_RATE_WINDOW_MS / 1000 + "s"));
        }
    }

    /**
     * Raises AGENT_OFFLINE.
     *
     * @param agent       agent name
     * @param silentMillis how long it has been silent
     */
    public void agentOffline(String agent, long silentMillis) {
        raise(new Alert(AlertRule.AGENT_OFFLINE, agent,
                "Agent OFFLINE - no heartbeat or log for " + silentMillis / 1000 + "s"));
    }

    /**
     * Raises AGENT_BACK_ONLINE.
     *
     * @param agent agent name
     */
    public void agentBackOnline(String agent) {
        raise(new Alert(AlertRule.AGENT_BACK_ONLINE, agent, "Agent is back ONLINE"));
    }

    /**
     * Records an alert, prints it on the server console and pushes it to every viewer.
     *
     * @param alert the alert
     */
    public void raise(Alert alert) {
        synchronized (history) {
            history.addLast(alert);
            while (history.size() > AlertRule.ALERT_HISTORY_SIZE) {
                history.pollFirst();
            }
        }
        String text = Colors.alertIcon() + " " + alert;
        ServerConsole.info(alert.getSeverity() == Alert.Severity.INFO ? Colors.boldGreen(text) : Colors.boldRed(text));
        broadcaster.broadcastAlert(alert);
    }

    /** @return copy of the alert history, oldest first */
    public List<Alert> history() {
        synchronized (history) {
            return new ArrayList<>(history);
        }
    }
}
