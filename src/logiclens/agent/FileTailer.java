package logiclens.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.function.Consumer;

/**
 * Follows a growing text file like {@code tail -f}.
 *
 * <p>Every {@value #POLL_INTERVAL_MS} ms it opens the file with
 * {@link RandomAccessFile}, seeks to the last read position and reads whatever
 * was appended. This short poll is the only deliberate periodic wake-up in the
 * project (there is no portable "file changed" event in plain Java that also works
 * on network drives).</p>
 *
 * <p>The file is opened and closed on every poll, so on Windows we never hold a
 * lock that would stop another program from rotating/deleting it.</p>
 *
 * <ul>
 *   <li><b>Truncation:</b> file length smaller than our position -&gt; restart at 0.</li>
 *   <li><b>Rotation:</b> file identity changed (inode on Linux, creation time on
 *       Windows) -&gt; restart at 0.</li>
 *   <li><b>Partial lines:</b> bytes after the last newline are kept until the
 *       newline arrives, so a half-written line is never sent.</li>
 * </ul>
 */
final class FileTailer implements Runnable {

    /** Poll period in milliseconds. */
    static final long POLL_INTERVAL_MS = 500;

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    private final Path path;
    private final Consumer<String> sink;
    private final ByteArrayOutputStream partial = new ByteArrayOutputStream();
    private volatile boolean running = true;
    private long position;
    private Object identity;
    private boolean missingReported;
    private String lastError;

    /**
     * @param path      file to follow
     * @param fromStart true = read existing content first, false = start at end
     * @param sink      receives each complete line (without the line terminator)
     */
    FileTailer(Path path, boolean fromStart, Consumer<String> sink) {
        this.path = path;
        this.sink = sink;
        if (Files.exists(path)) {
            try {
                position = fromStart ? 0 : Files.size(path);
                identity = identityOf(path);
            } catch (IOException e) {
                position = 0;
            }
        }
    }

    /** Stops the polling loop. */
    void stop() {
        running = false;
    }

    @Override
    public void run() {
        while (running) {
            try {
                pollOnce();
                lastError = null;
            } catch (IOException e) {
                if (!String.valueOf(e.getMessage()).equals(lastError)) { // report each distinct error once
                    lastError = String.valueOf(e.getMessage());
                    AgentConsole.warn("Cannot read " + path + ": " + lastError);
                }
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS); // documented 500 ms tail poll
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * One poll: detect missing/rotated/truncated file, then read new bytes.
     *
     * @throws IOException on read errors (the caller logs and keeps polling)
     */
    void pollOnce() throws IOException {
        if (!Files.exists(path)) {
            if (!missingReported) {
                AgentConsole.warn("File " + path + " does not exist (yet) - waiting for it...");
                missingReported = true;
            }
            position = 0; // when it appears it is a new file: read from the start
            partial.reset();
            identity = null;
            return;
        }
        if (missingReported) {
            AgentConsole.info("File " + path + " found - tailing from the beginning");
            missingReported = false;
        }
        Object id = identityOf(path);
        if (identity != null && id != null && !id.equals(identity)) {
            AgentConsole.warn("File " + path + " was rotated (replaced) - reading new file from the start");
            position = 0;
            partial.reset();
        }
        identity = id;

        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r")) {
            long length = raf.length();
            if (length < position) {
                AgentConsole.warn("File " + path + " was truncated - restarting from the beginning");
                position = 0;
                partial.reset();
            }
            if (length == position) {
                return; // nothing new
            }
            raf.seek(position);
            byte[] buf = new byte[8192];
            long remaining = length - position;
            while (remaining > 0) {
                int n = raf.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (n < 0) {
                    break;
                }
                consume(buf, n);
                remaining -= n;
                position += n;
            }
        }
    }

    /** Splits raw bytes into lines on '\n'; strips '\r'; decodes as UTF-8. */
    private void consume(byte[] buf, int n) {
        for (int i = 0; i < n; i++) {
            byte b = buf[i];
            if (b == '\n') {
                String line = partial.toString(StandardCharsets.UTF_8);
                partial.reset();
                if (line.endsWith("\r")) {
                    line = line.substring(0, line.length() - 1);
                }
                if (!line.isBlank()) {
                    sink.accept(line);
                }
            } else {
                partial.write(b);
            }
        }
    }

    /**
     * A value that changes when the file is replaced by a different file.
     * Linux/macOS: the inode-based file key. Windows: the creation time.
     */
    private static Object identityOf(Path p) {
        try {
            BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
            if (a.fileKey() != null) {
                return a.fileKey();
            }
            return WINDOWS ? a.creationTime() : null;
        } catch (IOException e) {
            return null;
        }
    }
}
