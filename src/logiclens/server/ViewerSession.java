package logiclens.server;

import java.io.PrintWriter;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

import logiclens.common.LogEntry;
import logiclens.common.LogLevel;
import logiclens.common.Protocol;

/**
 * Server-side state of one connected viewer: its subscription, its level filter
 * and an <b>outbox</b> queue drained by a dedicated writer thread.
 *
 * <p><b>Why an outbox?</b> Log lines are produced by agent handler threads. If those
 * threads wrote directly to a viewer's socket, one slow viewer (e.g. on a bad
 * network) would block them and slow down log collection for everybody. Instead,
 * producers only {@link #enqueue(String)} (never blocks) and the viewer's own writer
 * thread does the slow socket I/O. This is the classic producer-consumer pattern
 * using a thread-safe {@link BlockingQueue}.</p>
 */
public final class ViewerSession {

    /** Maximum queued messages per viewer; beyond this new messages are dropped. */
    static final int OUTBOX_CAPACITY = 20_000;

    /** Special marker telling the writer thread to stop. */
    private static final String POISON = "\u0000POISON\u0000";

    private final String name;
    private final PrintWriter out;
    private final BlockingQueue<String> outbox = new LinkedBlockingQueue<>(OUTBOX_CAPACITY);
    private final AtomicLong dropped = new AtomicLong();

    // volatile: written by the viewer's handler thread, read by agent threads.
    private volatile String subscription;   // null = not subscribed, "ALL" or an agent name
    private volatile LogLevel levelFilter;  // null = all levels
    private volatile boolean closed;

    /**
     * @param name viewer name
     * @param out  writer of the viewer's socket (used ONLY by the writer thread)
     */
    public ViewerSession(String name, PrintWriter out) {
        this.name = name;
        this.out = out;
    }

    /** @return viewer name */
    public String getName() {
        return name;
    }

    /** @param agentOrAll {@code ALL}, an agent name, or null to unsubscribe */
    public void setSubscription(String agentOrAll) {
        this.subscription = agentOrAll;
    }

    /** @return current subscription or null */
    public String getSubscription() {
        return subscription;
    }

    /** @param level level to show, or null for all levels */
    public void setLevelFilter(LogLevel level) {
        this.levelFilter = level;
    }

    /** @return current level filter or null */
    public LogLevel getLevelFilter() {
        return levelFilter;
    }

    /**
     * Decides whether a log entry should be streamed to this viewer.
     *
     * @param e entry
     * @return true if subscribed to its agent (or ALL) and it passes the level filter
     */
    public boolean wants(LogEntry e) {
        String sub = subscription;
        if (sub == null) {
            return false;
        }
        if (!Protocol.ALL.equals(sub) && !sub.equals(e.getAgent())) {
            return false;
        }
        LogLevel f = levelFilter;
        return f == null || f == e.getLevel();
    }

    /**
     * Queues a message (one or more protocol lines) for sending. Never blocks.
     *
     * @param message encoded message; may contain several lines joined by '\n'
     */
    public void enqueue(String message) {
        if (closed) {
            return;
        }
        if (!outbox.offer(message)) {
            long d = dropped.incrementAndGet();
            if (d == 1 || d % 1000 == 0) {
                ServerConsole.warn("Viewer '" + name + "' is too slow - dropped " + d + " messages");
            }
        }
    }

    /**
     * Writer thread body: takes messages from the outbox and writes them to the
     * socket. {@code take()} blocks while the queue is empty (no busy-waiting).
     */
    public void runWriterLoop() {
        try {
            while (true) {
                String msg = outbox.take();
                if (POISON.equals(msg)) {
                    return;
                }
                out.println(msg);
                out.flush();
                if (out.checkError()) { // socket broken
                    closed = true;
                    return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Stops the writer thread after it has sent everything already queued. */
    public void close() {
        closed = true;
        if (!outbox.offer(POISON)) {
            outbox.clear();
            outbox.offer(POISON);
        }
    }
}
