package logiclens.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keeps track of every agent that has ever registered during this server run:
 * which file it watches, when it was last heard from, ONLINE/OFFLINE status and
 * how many lines it has sent.
 *
 * <p><b>Synchronization:</b> the map is a {@link ConcurrentHashMap} so reads
 * (e.g. the {@code agents} command) never block. The methods that make a
 * <em>check-then-act</em> decision (register, disconnect, mark offline) are
 * {@code synchronized} so two threads cannot, for example, both register the
 * same name at the same moment.</p>
 */
public final class AgentRegistry {

    /** Liveness status shown in the {@code agents} list. */
    public enum Status {
        /** Heard from within the offline timeout. */
        ONLINE,
        /** Silent for longer than the offline timeout. */
        OFFLINE
    }

    /** Outcome of {@link #register}. */
    public enum RegisterResult {
        /** First time this name is seen. */
        NEW,
        /** Known name, re-connected before it was declared offline. */
        RECONNECTED,
        /** Known name that had been declared OFFLINE - triggers AGENT_BACK_ONLINE. */
        BACK_ONLINE,
        /** Another live connection already uses this name - rejected. */
        DUPLICATE
    }

    /** Mutable per-agent record. Fields are volatile/atomic because several threads read them. */
    public static final class AgentInfo {
        private final String name;
        private volatile String fileName;
        private volatile String remoteAddress;
        private volatile long lastSeenMillis;
        private volatile Status status = Status.ONLINE;
        private volatile ClientHandler connection;
        private final AtomicLong lineCount = new AtomicLong();

        AgentInfo(String name) {
            this.name = name;
        }

        /** @return agent name */
        public String getName() {
            return name;
        }

        /** @return watched file name as reported by the agent */
        public String getFileName() {
            return fileName;
        }

        /** @return remote IP:port of the current/last connection */
        public String getRemoteAddress() {
            return remoteAddress;
        }

        /** @return millis of the last LOG/HEARTBEAT received */
        public long getLastSeenMillis() {
            return lastSeenMillis;
        }

        /** @return ONLINE or OFFLINE */
        public Status getStatus() {
            return status;
        }

        /** @return true while a TCP connection for this agent is open */
        public boolean isConnected() {
            return connection != null;
        }

        /** @return the handler of the open connection, or null */
        public ClientHandler getConnection() {
            return connection;
        }

        /** @return number of log lines received from this agent */
        public long getLineCount() {
            return lineCount.get();
        }
    }

    private final ConcurrentHashMap<String, AgentInfo> agents = new ConcurrentHashMap<>();

    /**
     * Registers (or re-registers) an agent connection.
     *
     * @param name    agent name
     * @param file    watched file
     * @param handler connection handler
     * @param remote  remote address text
     * @return what happened; {@link RegisterResult#DUPLICATE} means "reject"
     */
    public synchronized RegisterResult register(String name, String file, ClientHandler handler, String remote) {
        AgentInfo info = agents.get(name);
        RegisterResult result;
        if (info == null) {
            info = new AgentInfo(name);
            agents.put(name, info);
            result = RegisterResult.NEW;
        } else if (info.connection != null) {
            return RegisterResult.DUPLICATE;
        } else {
            result = info.status == Status.OFFLINE ? RegisterResult.BACK_ONLINE : RegisterResult.RECONNECTED;
        }
        info.fileName = file;
        info.remoteAddress = remote;
        info.connection = handler;
        info.status = Status.ONLINE;
        info.lastSeenMillis = System.currentTimeMillis();
        return result;
    }

    /**
     * Records that the agent was heard from (LOG or HEARTBEAT).
     *
     * @param name agent name
     */
    public void touch(String name) {
        AgentInfo info = agents.get(name);
        if (info != null) {
            info.lastSeenMillis = System.currentTimeMillis();
        }
    }

    /**
     * Counts one received log line and updates last-seen.
     *
     * @param name agent name
     */
    public void recordLine(String name) {
        AgentInfo info = agents.get(name);
        if (info != null) {
            info.lineCount.incrementAndGet();
            info.lastSeenMillis = System.currentTimeMillis();
        }
    }

    /**
     * Called when a connection closes. Only clears the connection if it is still
     * the current one (a newer connection may already have replaced it).
     * The agent keeps its ONLINE status until the HeartbeatMonitor times it out.
     *
     * @param name    agent name
     * @param handler the closing handler
     */
    public synchronized void disconnected(String name, ClientHandler handler) {
        AgentInfo info = agents.get(name);
        if (info != null && info.connection == handler) {
            info.connection = null;
        }
    }

    /**
     * Marks every ONLINE agent that has been silent longer than {@code timeoutMillis}
     * as OFFLINE and returns them, so the caller can raise one alert each.
     *
     * @param now           current millis
     * @param timeoutMillis silence threshold
     * @return agents that just became OFFLINE
     */
    public synchronized List<AgentInfo> markStaleOffline(long now, long timeoutMillis) {
        List<AgentInfo> changed = new ArrayList<>();
        for (AgentInfo info : agents.values()) {
            if (info.status == Status.ONLINE && now - info.lastSeenMillis > timeoutMillis) {
                info.status = Status.OFFLINE;
                changed.add(info);
            }
        }
        return changed;
    }

    /** @return all agents sorted by name (a snapshot; safe to iterate) */
    public List<AgentInfo> snapshot() {
        List<AgentInfo> list = new ArrayList<>(agents.values());
        list.sort(Comparator.comparing(AgentInfo::getName));
        return list;
    }

    /** @return number of agents currently ONLINE */
    public int onlineCount() {
        int n = 0;
        for (AgentInfo info : agents.values()) {
            if (info.status == Status.ONLINE) {
                n++;
            }
        }
        return n;
    }
}
