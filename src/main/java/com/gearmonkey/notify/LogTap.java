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
 *   DBCHECK <section> <table>: rows=N -> PASS|OPTIONAL|Record not inserted|ERROR  -> DB check totals
 *   VIDEO: saved <path> (702 KB)                                   -> video files of this run
 *   REPORT: Excel report written: <path>                           -> Excel report of this run
 *
 * Stage, customer ID and mobile are not parsed: SlackNotifier reads them per test from ReportCollector.
 */
final class LogTap {

    /** The status right after "rows=N ->", so words inside an SQL error text are never counted. */
    private static final Pattern DBCHECK =
            Pattern.compile("^DBCHECK .+?: rows=\\d+ -> (PASS|OPTIONAL|Record not inserted|ERROR)\\b");
    /** The path ends at .webm; a size or a "(could not rename it)" note follows it. */
    private static final Pattern VIDEO = Pattern.compile("^VIDEO: saved (.+?\\.webm)(?: \\(.*\\))?\\s*$");
    private static final Pattern REPORT = Pattern.compile("^REPORT: Excel report written: (.+\\.xlsx)\\s*$");

    private static volatile boolean installed;

    static volatile int dbPassed;
    static volatile int dbFailed;
    static volatile String reportPath;
    static final List<String> videoPaths = new ArrayList<>();

    private LogTap() {
    }

    static synchronized void install() {
        if (installed) return;
        PrintStream original = System.out;
        Charset cs = stdoutCharset();
        System.setOut(new TapStream(new Tee(original, cs), cs));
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
        dbPassed = 0;
        dbFailed = 0;
        reportPath = null;
        synchronized (videoPaths) {
            videoPaths.clear();
        }
    }

    static void inspect(String line) {
        try {
            Matcher m;
            if ((m = DBCHECK.matcher(line)).find()) {
                // same counting as the Excel report: OPTIONAL is OK, ERROR is not
                String status = m.group(1);
                if ("PASS".equals(status) || "OPTIONAL".equals(status)) dbPassed++;
                else dbFailed++;
            } else if ((m = VIDEO.matcher(line)).find()) {
                synchronized (videoPaths) {
                    videoPaths.add(m.group(1));
                }
            } else if ((m = REPORT.matcher(line)).find()) {
                reportPath = m.group(1);
            }
        } catch (RuntimeException ignored) {
            // Never let parsing affect the test output.
        }
    }

    /** Hands text to the real System.out as text, so characters outside the console charset are not lost. */
    private static final class TapStream extends PrintStream {
        private final Tee tee;

        TapStream(Tee tee, Charset charset) {
            super(tee, true, charset);
            this.tee = tee;
        }

        @Override
        public void print(String s) {
            tee.text(String.valueOf(s), false);
        }

        @Override
        public void println(String s) {
            tee.text(String.valueOf(s), true);
        }

        @Override
        public void println(Object o) {
            tee.text(String.valueOf(o), true);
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

        synchronized void text(String s, boolean newLine) {
            if (newLine) target.println(s);
            else target.print(s);
            for (byte b : s.getBytes(charset)) {
                if (b == '\n') flushLine();
                else if (line.size() < 8192) line.write(b);
            }
            if (newLine) flushLine();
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
