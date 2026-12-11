package logiclens.server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import logiclens.common.LogEntry;
import logiclens.common.LogLevel;

/**
 * Live statistics: totals, per level, per agent, errors in the last 60 s,
 * most frequent ERROR messages and the busiest agent.
 *
 * <p><b>Synchronization:</b> counters are {@link LongAdder}s inside
 * {@link ConcurrentHashMap}s - many agent threads can increment them at the same
 * time without a global lock ({@code LongAdder} is a contention-friendly
 * {@code AtomicLong}). The 60-second error window is a deque guarded by
 * {@code synchronized}.</p>
 */
public final class StatsEngine {

    /** Window for "errors in the last N seconds". */
    static final long RECENT_WINDOW_MS = 60_000;
    /** Number of top error messages reported. */
    static final int TOP_ERRORS = 5;
    /** Safety cap on distinct error messages tracked (memory bound). */
    static final int MAX_DISTINCT_ERRORS = 10_000;

    private final long startedAt = System.currentTimeMillis();
    private final LongAdder total = new LongAdder();
    private final Map<LogLevel, LongAdder> perLevel = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> perAgent = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> errorMessages = new ConcurrentHashMap<>();
    private final Deque<Long> recentErrors = new ArrayDeque<>();

    /** Creates an engine with all level counters at zero. */
    public StatsEngine() {
        for (LogLevel l : LogLevel.values()) {
            perLevel.put(l, new LongAdder());
        }
    }

    /**
     * Counts one received entry.
     *
     * @param e the entry
     */
    public void record(LogEntry e) {
        total.increment();
        perLevel.get(e.getLevel()).increment();
        perAgent.computeIfAbsent(e.getAgent(), k -> new LongAdder()).increment();
        if (e.getLevel() == LogLevel.ERROR) {
            String key = normalize(e.getMessage());
            if (errorMessages.size() < MAX_DISTINCT_ERRORS || errorMessages.containsKey(key)) {
                errorMessages.computeIfAbsent(key, k -> new LongAdder()).increment();
            }
            synchronized (recentErrors) {
                recentErrors.addLast(e.getReceivedAtMillis());
                prune(System.currentTimeMillis());
            }
        }
    }

    /**
     * Groups similar errors: digits become '#', so "timeout for TXN-123" and
     * "timeout for TXN-456" count as the same message.
     */
    static String normalize(String message) {
        return message.replaceAll("\\d+", "#").trim();
    }

    private void prune(long now) {
        while (!recentErrors.isEmpty() && now - recentErrors.peekFirst() > RECENT_WINDOW_MS) {
            recentErrors.pollFirst();
        }
    }

    /** @return total lines received */
    public long total() {
        return total.sum();
    }

    /** @param level level @return count for that level */
    public long count(LogLevel level) {
        return perLevel.get(level).sum();
    }

    /** @return ERROR lines received in the last 60 seconds */
    public int errorsLastMinute() {
        synchronized (recentErrors) {
            prune(System.currentTimeMillis());
            return recentErrors.size();
        }
    }

    /** @return (message, count) pairs, most frequent first, at most {@value #TOP_ERRORS} */
    public List<Map.Entry<String, Long>> topErrors() {
        List<Map.Entry<String, Long>> list = new ArrayList<>();
        for (Map.Entry<String, LongAdder> en : errorMessages.entrySet()) {
            list.add(Map.entry(en.getKey(), en.getValue().sum()));
        }
        list.sort(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        return list.subList(0, Math.min(TOP_ERRORS, list.size()));
    }

    /** @return (agent, count) pairs sorted by agent name */
    public List<Map.Entry<String, Long>> perAgent() {
        List<Map.Entry<String, Long>> list = new ArrayList<>();
        for (Map.Entry<String, LongAdder> en : perAgent.entrySet()) {
            list.add(Map.entry(en.getKey(), en.getValue().sum()));
        }
        list.sort(Map.Entry.comparingByKey());
        return list;
    }

    /** @return the agent with the most lines, or null if none */
    public Map.Entry<String, Long> busiestAgent() {
        return perAgent().stream().max(Comparator.comparingLong(Map.Entry::getValue)).orElse(null);
    }

    /** @return milliseconds since the server started */
    public long uptimeMillis() {
        return System.currentTimeMillis() - startedAt;
    }
}
