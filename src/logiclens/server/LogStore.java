package logiclens.server;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

import logiclens.common.LogEntry;

/**
 * Stores received log entries in two places:
 * <ol>
 *   <li>an in-memory <b>ring buffer</b> of the newest {@value #DEFAULT_CAPACITY}
 *       entries (fast search; oldest entries are overwritten), and</li>
 *   <li>one append-only file per agent: {@code logs/<agentName>.log}.</li>
 * </ol>
 *
 * <p><b>Synchronization:</b> the ring buffer is guarded by {@code this}
 * ({@code synchronized} methods). Each agent's file writer is guarded by
 * its own monitor, so two different agents can write to disk in parallel while
 * two writes to the same file can never interleave.</p>
 */
public final class LogStore implements Closeable {

    /** Number of entries kept in memory. */
    public static final int DEFAULT_CAPACITY = 10_000;

    private final LogEntry[] ring;
    private int next;   // index the next entry will be written to
    private int size;   // number of valid entries (<= capacity)
    private long totalStored;

    private final Path logDir;
    private final ConcurrentHashMap<String, BufferedWriter> writers = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * @param logDir   directory for per-agent files (created if missing)
     * @param capacity ring buffer size
     * @throws IOException if the directory cannot be created
     */
    public LogStore(Path logDir, int capacity) throws IOException {
        this.logDir = logDir;
        this.ring = new LogEntry[capacity];
        Files.createDirectories(logDir);
    }

    /**
     * Adds an entry to memory and appends it to its agent's file.
     *
     * @param entry entry to store
     */
    public void add(LogEntry entry) {
        synchronized (this) {
            ring[next] = entry;
            next = (next + 1) % ring.length;
            if (size < ring.length) {
                size++;
            }
            totalStored++;
        }
        persist(entry);
    }

    private void persist(LogEntry entry) {
        if (closed) {
            return;
        }
        try {
            BufferedWriter w = writers.computeIfAbsent(fileNameFor(entry.getAgent()), this::openWriter);
            synchronized (w) {
                w.write(entry.toLogLine());
                w.newLine();
                w.flush(); // flush each line so the file is always up to date (demo + crash safety)
            }
        } catch (IOException | UncheckedIOException e) {
            ServerConsole.error("Cannot write log file for '" + entry.getAgent() + "': " + e.getMessage());
        }
    }

    private BufferedWriter openWriter(String fileName) {
        try {
            return Files.newBufferedWriter(logDir.resolve(fileName), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Turns an agent name into a safe file name (no path separators etc.).
     *
     * @param agent agent name
     * @return e.g. {@code web-server-1.log}
     */
    static String fileNameFor(String agent) {
        String safe = agent.replaceAll("[^A-Za-z0-9._-]", "_");
        return (safe.isEmpty() ? "_unnamed" : safe) + ".log";
    }

    /**
     * Case-insensitive search over agent, level and message of the in-memory entries.
     * Returns the NEWEST matches, presented oldest-first.
     *
     * @param keyword    text to look for (blank matches everything)
     * @param maxResults maximum number of results
     * @return matching entries
     */
    public synchronized List<LogEntry> search(String keyword, int maxResults) {
        String k = keyword == null ? "" : keyword.toLowerCase(Locale.ROOT);
        List<LogEntry> found = new ArrayList<>();
        for (int i = 0; i < size && found.size() < maxResults; i++) {
            int idx = Math.floorMod(next - 1 - i, ring.length); // walk backwards from newest
            LogEntry e = ring[idx];
            if (k.isEmpty() || e.toString().toLowerCase(Locale.ROOT).contains(k)) {
                found.add(e);
            }
        }
        Collections.reverse(found);
        return found;
    }

    /** @return number of entries currently in memory */
    public synchronized int size() {
        return size;
    }

    /** @return number of entries stored since start-up */
    public synchronized long totalStored() {
        return totalStored;
    }

    /** @return directory holding the per-agent files */
    public Path getLogDir() {
        return logDir;
    }

    /** Flushes and closes all files. Further adds are kept in memory only. */
    @Override
    public void close() {
        closed = true;
        for (BufferedWriter w : writers.values()) {
            synchronized (w) {
                try {
                    w.flush();
                    w.close();
                } catch (IOException e) {
                    ServerConsole.error("Error closing log file: " + e.getMessage());
                }
            }
        }
        writers.clear();
    }
}
