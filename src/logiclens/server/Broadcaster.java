package logiclens.server;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import logiclens.common.LogEntry;

/**
 * Pushes live log lines and alerts to connected viewers.
 *
 * <p><b>Synchronization:</b> viewers are kept in a {@link CopyOnWriteArrayList}.
 * Broadcasting (very frequent) iterates over an immutable snapshot without any
 * locking, while adding/removing a viewer (rare) copies the array. That trade-off
 * fits "many reads, few writes" perfectly and means a viewer can join or leave
 * in the middle of a broadcast without a {@code ConcurrentModificationException}.</p>
 */
public final class Broadcaster {

    private final List<ViewerSession> viewers = new CopyOnWriteArrayList<>();

    /** @param v viewer that just connected */
    public void addViewer(ViewerSession v) {
        viewers.add(v);
    }

    /** @param v viewer that disconnected */
    public void removeViewer(ViewerSession v) {
        viewers.remove(v);
    }

    /** @return number of connected viewers */
    public int viewerCount() {
        return viewers.size();
    }

    /**
     * Sends a log line to every viewer whose subscription and filter match it.
     *
     * @param entry the log entry
     */
    public void broadcastLog(LogEntry entry) {
        String line = null; // encode lazily, only if someone wants it
        for (ViewerSession v : viewers) {
            if (v.wants(entry)) {
                if (line == null) {
                    line = entry.toProtocol();
                }
                v.enqueue(line);
            }
        }
    }

    /**
     * Sends an alert to ALL viewers, regardless of their subscription or filter.
     *
     * @param alert the alert
     */
    public void broadcastAlert(Alert alert) {
        String line = alert.toProtocol();
        for (ViewerSession v : viewers) {
            v.enqueue(line);
        }
    }
}
