package logiclens.agent;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.ListIterator;

/**
 * Bounded FIFO of log lines waiting to be sent to the server.
 *
 * <p>Producer: the {@link FileTailer} thread. Consumer: the agent's sender thread.
 * All methods are {@code synchronized} on this object; the consumer uses
 * {@code wait(timeout)} so it sleeps (no busy-waiting) until the producer calls
 * {@code notifyAll()} after adding a line.</p>
 *
 * <p>When the buffer is full the <em>oldest</em> line is dropped and counted - this
 * keeps memory bounded if the server is down for a very long time.</p>
 */
final class LineBuffer {

    private final int capacity;
    private final Deque<String> lines = new ArrayDeque<>();
    private long dropped;

    /** @param capacity maximum number of lines kept */
    LineBuffer(int capacity) {
        this.capacity = capacity;
    }

    /**
     * Appends a new line, dropping the oldest one if full, and wakes the sender.
     *
     * @param line the line
     */
    synchronized void add(String line) {
        if (lines.size() >= capacity) {
            lines.pollFirst();
            reportDrop();
        }
        lines.addLast(line);
        notifyAll();
    }

    /**
     * Puts lines that were sent but never acknowledged back at the FRONT, keeping
     * their original order, so they are re-sent before newer lines.
     *
     * @param older lines in original order
     */
    synchronized void requeueFront(List<String> older) {
        ListIterator<String> it = older.listIterator(older.size());
        while (it.hasPrevious()) {
            lines.addFirst(it.previous());
        }
        while (lines.size() > capacity) {
            lines.pollFirst();
            reportDrop();
        }
        notifyAll();
    }

    /**
     * Takes the next line, waiting up to {@code timeoutMs} if the buffer is empty.
     *
     * @param timeoutMs maximum wait
     * @return a line, or null on timeout / wake-up
     * @throws InterruptedException if interrupted while waiting
     */
    synchronized String take(long timeoutMs) throws InterruptedException {
        if (lines.isEmpty() && timeoutMs > 0) {
            wait(timeoutMs); // releases the lock while sleeping
        }
        return lines.pollFirst();
    }

    /** @return next line without waiting, or null */
    synchronized String poll() {
        return lines.pollFirst();
    }

    /** Wakes a sender blocked in {@link #take(long)} (used when the connection dies). */
    synchronized void wakeUp() {
        notifyAll();
    }

    /** @return number of buffered lines */
    synchronized int size() {
        return lines.size();
    }

    /** @return total lines dropped because the buffer was full */
    synchronized long dropped() {
        return dropped;
    }

    private void reportDrop() {
        dropped++;
        if (dropped == 1 || dropped % 500 == 0) {
            AgentConsole.warn("Buffer full (" + capacity + " lines) - dropping oldest lines. Total dropped: " + dropped);
        }
    }
}
