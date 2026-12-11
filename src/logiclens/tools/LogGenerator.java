package logiclens.tools;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.Function;

import logiclens.common.LogEntry;
import logiclens.common.LogLevel;

/**
 * Writes realistic fake log lines to a file, for demos and testing.
 *
 * <p>Usage: {@code java logiclens.tools.LogGenerator <outputFile> <web|db|payment> [linesPerSecond] [errorRatePercent]}</p>
 *
 * <p>While running, type into its console:</p>
 * <ul>
 *   <li>a number (0-100) + Enter - change the error rate live (used to trigger alerts)</li>
 *   <li>{@code oom} - emit a CRITICAL "OutOfMemoryError" line right away</li>
 *   <li>{@code q} - quit</li>
 * </ul>
 */
public final class LogGenerator {

    /** Share of lines (in %) that are WARN, independent of the error rate. */
    private static final int WARN_RATE_PERCENT = 15;
    /** Probability per line of a random CRITICAL keyword line. */
    private static final double CRITICAL_PROBABILITY = 0.0005;

    private final Path output;
    private final Profile profile;
    private final double linesPerSecond;
    private final Random random = new Random();
    private volatile int errorRatePercent;
    private volatile boolean running = true;
    private volatile boolean forceCritical;
    private long written;

    /**
     * @param output         file to append to
     * @param profile        message profile
     * @param linesPerSecond write rate
     * @param errorRate      percentage of ERROR lines (0-100)
     */
    public LogGenerator(Path output, Profile profile, double linesPerSecond, int errorRate) {
        this.output = output;
        this.profile = profile;
        this.linesPerSecond = linesPerSecond;
        this.errorRatePercent = errorRate;
    }

    /**
     * Program entry point.
     *
     * @param args see class description
     */
    public static void main(String[] args) {
        if (args.length < 2 || args.length > 4) {
            usage();
        }
        Profile profile = Profile.parse(args[1]);
        if (profile == null) {
            System.err.println("Unknown profile '" + args[1] + "'. Use web, db or payment.");
            usage();
        }
        double lps = 2;
        int errorRate = 2;
        try {
            if (args.length >= 3) {
                lps = Double.parseDouble(args[2]);
            }
            if (args.length >= 4) {
                errorRate = Integer.parseInt(args[3]);
            }
        } catch (NumberFormatException e) {
            usage();
        }
        if (lps <= 0 || lps > 10_000 || errorRate < 0 || errorRate > 100) {
            System.err.println("linesPerSecond must be in (0, 10000] and errorRatePercent in [0, 100]");
            usage();
        }
        new LogGenerator(Paths.get(args[0]), profile, lps, errorRate).run();
    }

    private static void usage() {
        System.err.println("Usage: java logiclens.tools.LogGenerator <outputFile> <web|db|payment> [linesPerSecond] [errorRatePercent]");
        System.exit(2);
    }

    /** Writes lines until stopped. */
    public void run() {
        Thread console = new Thread(this::readConsole, "generator-console");
        console.setDaemon(true);
        console.start();
        try {
            Path parent = output.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            System.err.println("Cannot create directory for " + output + ": " + e.getMessage());
            System.exit(1);
        }
        System.out.printf("LogGenerator [%s] -> %s at %.1f lines/s, error rate %d%%%n",
                profile.name().toLowerCase(Locale.ROOT), output.toAbsolutePath(), linesPerSecond, errorRatePercent);
        System.out.println("Type a number (0-100) + Enter to change the error rate, 'oom' for a CRITICAL line, 'q' to quit.");

        long intervalNanos = (long) (1_000_000_000L / linesPerSecond);
        long nextAt = System.nanoTime();
        try (BufferedWriter w = Files.newBufferedWriter(output, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            while (running) {
                w.write(nextLine());
                w.newLine();
                w.flush(); // make the line visible to the agent immediately
                written++;
                nextAt += intervalNanos;
                long sleepNanos = nextAt - System.nanoTime();
                if (sleepNanos > 0) {
                    Thread.sleep(sleepNanos / 1_000_000, (int) (sleepNanos % 1_000_000));
                } else if (sleepNanos < -1_000_000_000L) {
                    nextAt = System.nanoTime(); // fell far behind (e.g. laptop slept): resync
                }
            }
        } catch (IOException e) {
            System.err.println("Write failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        System.out.println("Generator stopped after " + written + " lines.");
    }

    /** @return one formatted log line according to the current error rate */
    String nextLine() {
        String ts = LogEntry.now();
        if (forceCritical || random.nextDouble() < CRITICAL_PROBABILITY) {
            forceCritical = false;
            return format(ts, LogLevel.ERROR, pick(CRITICAL_MESSAGES).apply(random));
        }
        int roll = random.nextInt(100);
        LogLevel level;
        if (roll < errorRatePercent) {
            level = LogLevel.ERROR;
        } else if (roll < errorRatePercent + WARN_RATE_PERCENT) {
            level = LogLevel.WARN;
        } else {
            level = LogLevel.INFO;
        }
        List<Function<Random, String>> pool = switch (level) {
            case ERROR -> profile.errors;
            case WARN -> profile.warnings;
            default -> profile.infos;
        };
        return format(ts, level, pick(pool).apply(random));
    }

    private static String format(String ts, LogLevel level, String msg) {
        return String.format("%s %-5s %s", ts, level.name(), msg);
    }

    private <T> T pick(List<T> list) {
        return list.get(random.nextInt(list.size()));
    }

    /** Console thread: reads commands typed by the user. */
    private void readConsole() {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                String cmd = line.trim().toLowerCase(Locale.ROOT);
                if (cmd.isEmpty()) {
                    continue;
                }
                if (cmd.equals("q") || cmd.equals("quit")) {
                    running = false;
                    return;
                } else if (cmd.equals("oom")) {
                    forceCritical = true;
                    System.out.println("-> next line will be a CRITICAL OutOfMemoryError");
                } else {
                    try {
                        int rate = Integer.parseInt(cmd);
                        errorRatePercent = Math.max(0, Math.min(100, rate));
                        System.out.println("-> error rate is now " + errorRatePercent + "%");
                    } catch (NumberFormatException e) {
                        System.out.println("Commands: <0-100> (error rate), oom, q");
                    }
                }
            }
        } catch (IOException e) {
            // stdin closed (e.g. started in background) - generator keeps running
        }
    }

    // ------------------------------------------------------------- profiles

    private static final String[] USERS = {"ali", "priya", "john", "meera", "chen", "fatima", "arjun", "sofia"};
    private static final String[] PAGES = {"/", "/home", "/products", "/cart", "/checkout", "/profile", "/search", "/api/orders"};
    private static final String[] TABLES = {"orders", "customers", "payments", "inventory", "sessions"};
    private static final String[] GATEWAYS = {"Stripe", "PayPal", "Razorpay", "Adyen"};

    private static final List<Function<Random, String>> CRITICAL_MESSAGES = List.of(
            r -> "java.lang.OutOfMemoryError: Java heap space",
            r -> "FATAL: worker process crashed with signal 11",
            r -> "Disk full: no space left on device /var/lib/data");

    private static int between(Random r, int lo, int hi) {
        return lo + r.nextInt(hi - lo + 1);
    }

    private static String any(Random r, String[] values) {
        return values[r.nextInt(values.length)];
    }

    private static String txn(Random r) {
        return "TXN-" + between(r, 100000, 999999);
    }

    /** Message profiles: realistic templates for INFO, WARN and ERROR lines. */
    public enum Profile {
        /** Web server: logins, page requests, slow responses. */
        WEB(
            List.of(
                r -> "User " + any(r, USERS) + " logged in",
                r -> "User " + any(r, USERS) + " logged out",
                r -> "GET " + any(r, PAGES) + " 200 " + between(r, 8, 180) + "ms",
                r -> "POST /api/orders 201 " + between(r, 30, 250) + "ms",
                r -> "Static asset served: /img/banner-" + between(r, 1, 9) + ".png",
                r -> "Session created for " + any(r, USERS)),
            List.of(
                r -> "Slow response on " + any(r, PAGES) + ": " + between(r, 1500, 4800) + "ms",
                r -> "GET " + any(r, PAGES) + " 404 " + between(r, 2, 20) + "ms",
                r -> "Failed login attempt for user " + any(r, USERS),
                r -> "High memory usage: " + between(r, 80, 94) + "%"),
            List.of(
                r -> "GET " + any(r, PAGES) + " 500 Internal Server Error",
                r -> "Request timeout on " + any(r, PAGES) + " after 30000ms",
                r -> "Upstream service unavailable: inventory-api",
                r -> "Session store connection refused")),
        /** Database: queries, connection pool, deadlocks. */
        DB(
            List.of(
                r -> "Query executed in " + between(r, 1, 60) + "ms: SELECT * FROM " + any(r, TABLES) + " WHERE id=" + between(r, 1, 9999),
                r -> "Connection pool: " + between(r, 2, 12) + "/20 active",
                r -> "Transaction committed on " + any(r, TABLES),
                r -> "Checkpoint completed in " + between(r, 50, 400) + "ms",
                r -> "INSERT INTO " + any(r, TABLES) + " affected 1 row"),
            List.of(
                r -> "Slow query (" + between(r, 1500, 6000) + "ms): SELECT * FROM " + any(r, TABLES),
                r -> "Connection pool usage high: " + between(r, 16, 19) + "/20",
                r -> "Replication lag " + between(r, 2, 15) + "s on replica-" + between(r, 1, 3),
                r -> "Lock wait on table " + any(r, TABLES)),
            List.of(
                r -> "Database connection failed",
                r -> "Deadlock detected on table " + any(r, TABLES),
                r -> "Query timeout after 30s on " + any(r, TABLES),
                r -> "Connection pool exhausted: 20/20 active")),
        /** Payment service: transactions, gateway timeouts, failed payments. */
        PAYMENT(
            List.of(
                r -> "Transaction " + txn(r) + " approved: $" + between(r, 5, 900) + "." + between(r, 10, 99),
                r -> "Refund processed for " + txn(r),
                r -> "Payment initiated via " + any(r, GATEWAYS) + " for " + txn(r),
                r -> "Webhook received from " + any(r, GATEWAYS)),
            List.of(
                r -> "Gateway " + any(r, GATEWAYS) + " slow: " + between(r, 2000, 5000) + "ms",
                r -> "Retrying payment " + txn(r) + " (attempt " + between(r, 2, 3) + ")",
                r -> "Currency conversion rate stale for EUR/INR"),
            List.of(
                r -> "Payment gateway timeout for " + txn(r) + " via " + any(r, GATEWAYS),
                r -> "Payment failed: card declined (" + txn(r) + ")",
                r -> "Fraud check service unavailable",
                r -> "Settlement batch failed: gateway returned 502"));

        final List<Function<Random, String>> infos;
        final List<Function<Random, String>> warnings;
        final List<Function<Random, String>> errors;

        Profile(List<Function<Random, String>> infos, List<Function<Random, String>> warnings,
                List<Function<Random, String>> errors) {
            this.infos = infos;
            this.warnings = warnings;
            this.errors = errors;
        }

        /**
         * @param text profile name, any case
         * @return the profile or null
         */
        public static Profile parse(String text) {
            try {
                return valueOf(text.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }
}
