package logiclens.demo;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * One child process started by the Demo Control Panel (server, agent, generator or
 * dashboard). It is a separate JVM - exactly as if it had been started in its own
 * terminal - so the networking between them is real TCP over localhost.
 *
 * <p>The child's output (stdout + stderr) is read by a background thread and handed
 * line by line to a listener; text can be typed into the child's console with
 * {@link #send(String)}.</p>
 */
final class DemoProcess {

    private final String name;
    private final List<String> command;
    private final File workDir;
    private final Consumer<String> output;
    private volatile Process process;
    private volatile PrintWriter stdin;

    /**
     * @param name      display name, e.g. "Agent db-server"
     * @param mainClass fully qualified main class
     * @param args      program arguments
     * @param workDir   working directory (project root)
     * @param output    receives each output line (called on a background thread)
     */
    DemoProcess(String name, String mainClass, List<String> args, File workDir, Consumer<String> output) {
        this.name = name;
        this.workDir = workDir;
        this.output = output;
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExecutable());
        cmd.add("-Dstdout.encoding=UTF-8");
        cmd.add("-Dstderr.encoding=UTF-8");
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        cmd.add(mainClass);
        cmd.addAll(args);
        this.command = List.copyOf(cmd);
    }

    /** @return path of the java launcher running this JVM (so children use the same JDK) */
    static String javaExecutable() {
        String exe = System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java";
        File f = new File(new File(System.getProperty("java.home"), "bin"), exe);
        return f.isFile() ? f.getAbsolutePath() : "java";
    }

    /** @return display name */
    String name() {
        return name;
    }

    /** @return the full command line (for tests and the output tab header) */
    List<String> command() {
        return command;
    }

    /**
     * Starts the process (does nothing if it is already running).
     *
     * @throws IOException if it cannot be started
     */
    synchronized void start() throws IOException {
        if (isAlive()) {
            return;
        }
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(workDir);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        process = p;
        stdin = new PrintWriter(new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8), true);
        output.accept("--- started (pid " + p.pid() + ") ---");
        Thread reader = new Thread(() -> pump(p), "out-" + name);
        reader.setDaemon(true);
        reader.start();
    }

    private void pump(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                output.accept(line);
            }
        } catch (IOException e) {
            // process ended
        }
        try {
            output.accept("--- stopped (exit code " + p.waitFor() + ") ---");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** @return true while the process runs */
    boolean isAlive() {
        Process p = process;
        return p != null && p.isAlive();
    }

    /**
     * Types a line into the child's console, as if the user typed it.
     *
     * @param line text to send
     * @return false if the process is not running
     */
    boolean send(String line) {
        PrintWriter w = stdin;
        if (!isAlive() || w == null) {
            return false;
        }
        w.println(line);
        return !w.checkError();
    }

    /**
     * Asks the child to quit by typing {@code quitCommand}, waits up to
     * {@code waitMillis}, then kills it if it is still running.
     *
     * @param quitCommand console command, or null to kill at once
     * @param waitMillis  grace period
     */
    void stop(String quitCommand, long waitMillis) {
        Process p = process;
        if (p == null || !p.isAlive()) {
            return;
        }
        if (quitCommand != null) {
            send(quitCommand);
            try {
                if (p.waitFor(waitMillis, TimeUnit.MILLISECONDS)) {
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        kill();
    }

    /** Kills the process immediately - simulates a crash (no goodbye message is sent). */
    void kill() {
        Process p = process;
        if (p != null && p.isAlive()) {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
            try {
                p.waitFor(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Waits until the process ends.
     *
     * @param millis maximum wait
     * @return true if it has ended
     */
    boolean waitForExit(long millis) {
        Process p = process;
        if (p == null) {
            return true;
        }
        try {
            return p.waitFor(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return !p.isAlive();
        }
    }
}
