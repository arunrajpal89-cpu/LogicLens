package logiclens.server;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Background task that detects dead agents.
 *
 * <p>Every {@link AlertRule#HEARTBEAT_CHECK_INTERVAL_MS} (5 s) it asks the
 * {@link AgentRegistry} for agents silent longer than
 * {@link AlertRule#OFFLINE_TIMEOUT_MS} (15 s), raises one AGENT_OFFLINE alert per
 * agent and closes any connection still open for it (a frozen agent with a
 * "half-open" TCP connection). So an agent is reported between 15 and 20 s after
 * its last message.</p>
 *
 * <p>A {@link ScheduledExecutorService} is used instead of a sleep loop: it is the
 * standard, precise way to run periodic work on its own thread.</p>
 */
public final class HeartbeatMonitor {

    private final AgentRegistry registry;
    private final AlertEngine alerts;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "heartbeat-monitor");
        t.setDaemon(true);
        return t;
    });

    /**
     * @param registry agent registry
     * @param alerts   alert engine
     */
    public HeartbeatMonitor(AgentRegistry registry, AlertEngine alerts) {
        this.registry = registry;
        this.alerts = alerts;
    }

    /** Starts periodic checking. */
    public void start() {
        long p = AlertRule.HEARTBEAT_CHECK_INTERVAL_MS;
        scheduler.scheduleAtFixedRate(this::check, p, p, TimeUnit.MILLISECONDS);
    }

    /** One check (package-visible for testing). */
    void check() {
        // An exception escaping a scheduled task would silently cancel all future runs - so catch everything.
        try {
            long now = System.currentTimeMillis();
            for (AgentRegistry.AgentInfo info : registry.markStaleOffline(now, AlertRule.OFFLINE_TIMEOUT_MS)) {
                alerts.agentOffline(info.getName(), now - info.getLastSeenMillis());
                ClientHandler h = info.getConnection();
                if (h != null) {
                    h.forceClose();
                }
            }
        } catch (RuntimeException e) {
            ServerConsole.error("Heartbeat monitor error: " + e);
        }
    }

    /** Stops the monitor. */
    public void stop() {
        scheduler.shutdownNow();
    }
}
