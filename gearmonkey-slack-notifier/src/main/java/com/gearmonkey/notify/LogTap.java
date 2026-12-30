package com.gearmonkey.notify;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Copies System.out so the run's marker lines can be read afterwards.
 * Everything is still printed exactly as before; nothing is re-printed.
 *
 * Lines it understands:
 *   REPORT: stage done - <stage>            -> last completed stage
 *   REPORT: stage start|failed - <stage>    -> stage in progress (optional)
 *   ... DBCHECK ... PASS / FAIL ...         -> DB check totals
 *   VIDEO: saved <path>                     -> video files of this run
 *   customerId: 12345 / Customer ID = 12345 -> customer ID
 *   mobile: 9876543210                      -> mobile (stored, only shown masked)
 */
final class LogTap {

    private static final Pattern STAGE_DONE = Pattern.compile("REPORT:\\s*stage done\\s*-\\s*(.+)");
    private static final Pattern STAGE_CURRENT =
            Pattern.compile("REPORT:\\s*stage (?:start|started|begin|failed)\\s*-\\s*(.+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DB_FAIL = Pattern.compile("\\bFAIL(?:ED)?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DB_PASS = Pattern.compile("\\bPASS(?:ED)?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO = Pattern.compile("VIDEO:\\s*saved\\s+(.+?)\\s*$");
    private static final Pattern CUSTOMER =
            Pattern.compile("customer\\s*(?:id|identifier)\\s*[:=]\\s*\"?([A-Za-z0-9-]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MOBILE =
            Pattern.compile("mobile(?:\\s*(?:no|number))?\\s*[:=]\\s*\"?(\\+?\\d{10,13})", Pattern.CASE_INSENSITIVE);

    private static volatile boolean installed;

    static volatile String lastStageDone;
    static volatile String currentStage;
    static volatile int dbPassed;
    static volatile int dbFailed;
    static volatile String customerId;
    static volatile String mobile;
    static final List<String> videoPaths = new ArrayList<>();

    private LogTap() {
    }

    static synchronized void install() {
        if (installed) return;
        PrintStream original = System.out;
        Charset cs = stdoutCharset();
        System.setOut(new PrintStream(new Tee(original, cs), true, cs));
        installed = true;
    }

    /** PrintStream.charset() is Java 18+, so work it out the Java 17 way. */
    private static Charset stdoutCharset() {
        for (String key : new String[] {"stdout.encoding", "sun.stdout.encoding"}) {
            String name = System.getProperty(key);
            try {
                if (name != null && Charset.isSupported(name)) return Charset.forName(name);
            } catch (RuntimeException ignored) {
                // fall through
            }
        }
        return Charset.defaultCharset();
    }

    static synchronized void reset() {
        lastStageDone = null;
        currentStage = null;
        dbPassed = 0;
        dbFailed = 0;
        customerId = null;
        mobile = null;
        videoPaths.clear();
    }

    static void inspect(String line) {
        try {
            Matcher m;
            if ((m = STAGE_DONE.matcher(line)).find()) {
                lastStageDone = m.group(1).trim();
            } else if ((m = STAGE_CURRENT.matcher(line)).find()) {
                currentStage = m.group(1).trim();
            }
            if (line.contains("DBCHECK")) {
                if (DB_FAIL.matcher(line).find()) dbFailed++;
                else if (DB_PASS.matcher(line).find()) dbPassed++;
            }
            if ((m = VIDEO.matcher(line)).find()) {
                synchronized (videoPaths) {
                    videoPaths.add(m.group(1).trim());
                }
            }
            if (customerId == null && (m = CUSTOMER.matcher(line)).find()) {
                customerId = m.group(1);
            }
            if (mobile == null && (m = MOBILE.matcher(line)).find()) {
                mobile = m.group(1);
            }
        } catch (RuntimeException ignored) {
            // Never let parsing affect the test output.
        }
    }

    /** Writes through to the real System.out and inspects each complete line. */
    private static final class Tee extends OutputStream {
        private final PrintStream target;
        private final Charset charset;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream(256);

        Tee(PrintStream target, Charset charset) {
            this.target = target;
            this.charset = charset;
        }

        @Override
        public synchronized void write(int b) {
            target.write(b);
            if (b == '\n') flushLine();
            else if (line.size() < 8192) line.write(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            target.write(b, off, len);
            for (int i = off; i < off + len; i++) {
                if (b[i] == '\n') flushLine();
                else if (line.size() < 8192) line.write(b[i]);
            }
        }

        @Override
        public void flush() throws IOException {
            target.flush();
        }

        private void flushLine() {
            String s = line.toString(charset);
            line.reset();
            if (s.endsWith("\r")) s = s.substring(0, s.length() - 1);
            inspect(s);
        }
    }
}
