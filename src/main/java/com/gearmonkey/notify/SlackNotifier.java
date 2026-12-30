package com.gearmonkey.notify;

import com.gearmonkey.report.ReportCollector;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Posts one summary message per suite run to Slack and uploads the Excel report,
 * the run's video(s) and, on failure, the run's screenshots into its thread.
 *
 * Uses a bot token with chat.postMessage and the 3-step external upload flow
 * (files.getUploadURLExternal -> POST bytes -> files.completeUploadExternal).
 * Nothing here can fail or hang the test run: every step is caught and timed out.
 *
 * Smoke test (posts a message and a tiny text file):
 *   mvn -q compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=com.gearmonkey.notify.SlackNotifier"
 */
public final class SlackNotifier {

    private static final Path REPORTS_DIR = Paths.get("reports");
    private static final Path VIDEOS_DIR = Paths.get("target", "videos");
    private static final Path SCREENSHOT_DIR = Paths.get("target");
    private static final int MAX_MESSAGE_CHARS = 300;
    /** Upper limit for everything sent after a run, so a slow network can never hold up the build. */
    private static final Duration TOTAL_TIMEOUT = Duration.ofMinutes(10);

    private static volatile long runStartMillis = 0;

    private SlackNotifier() {
    }

    /** Call once when the suite starts. Does nothing when SLACK_ENABLED is not true. */
    public static void start() {
        try {
            runStartMillis = System.currentTimeMillis();
            if (SlackConfig.load().enabled) {
                LogTap.reset();
                LogTap.install();
            }
        } catch (Throwable t) {
            warn("could not start: " + t.getMessage());
        }
    }

    /** Call once when the suite has finished, after the Excel report is written. Never throws. */
    public static void notifyRun(RunResult result) {
        try {
            SlackConfig cfg = SlackConfig.load();
            if (!cfg.enabled) return;
            if (!cfg.hasCredentials()) {
                warn("SLACK_BOT_TOKEN or SLACK_CHANNEL_ID is missing in .env, nothing sent");
                return;
            }
            boolean failed = result.isFailure();
            if (cfg.notifyOnFailureOnly && !failed) {
                System.out.println("SLACK: run passed and SLACK_NOTIFY_ON=failure, nothing sent");
                return;
            }
            Thread sender = new Thread(() -> {
                try {
                    send(cfg, result, failed);
                } catch (Throwable t) {
                    warn("notification failed: " + safe(t));
                }
            }, "slack-notifier");
            sender.setDaemon(true);
            sender.start();
            sender.join(TOTAL_TIMEOUT.toMillis());
            if (sender.isAlive()) {
                sender.interrupt();
                warn("gave up after " + TOTAL_TIMEOUT.toMinutes() + " minutes, some files were not uploaded");
            }
        } catch (Throwable t) {
            warn("notification failed: " + safe(t));
        }
    }

    private static void send(SlackConfig cfg, RunResult r, boolean failed) {
        long start = runStartMillis > 0 ? runStartMillis : jvmStartMillis();
        SlackClient slack = new SlackClient(cfg.token);

        String ts;
        try {
            String body = slack.call("chat.postMessage", SlackClient.params(
                    "channel", cfg.channelId,
                    "text", summaryText(cfg, r, failed, System.currentTimeMillis() - start),
                    "unfurl_links", "false",
                    "unfurl_media", "false"));
            ts = Json.str(body, "ts");
            System.out.println("SLACK: summary posted");
        } catch (Throwable t) {
            warn("summary not posted: " + safe(t));
            return; // wrong token or channel: one warning and stop
        }

        // 1) Excel report
        Optional<Path> report = reportOfThisRun(start);
        if (report.isPresent()) {
            upload(slack, cfg, ts, report.get(), "Regression report", SlackClient.UPLOAD_TIMEOUT);
        } else {
            note(slack, cfg, ts, "No Excel report was written by this run.");
        }

        // 2) Video(s)
        if (cfg.uploadVideo) {
            List<Path> videos = videosOfThisRun(start);
            if (videos.isEmpty()) {
                note(slack, cfg, ts, "No video found for this run.");
            }
            for (Path video : videos) {
                waitUntilStable(video);
                long size = sizeOf(video);
                if (size > cfg.maxVideoBytes) {
                    String msg = "Video " + video.getFileName() + " not uploaded: " + mb(size)
                            + " is over SLACK_MAX_VIDEO_MB (" + mb(cfg.maxVideoBytes) + ").";
                    System.out.println("SLACK WARNING: " + msg);
                    note(slack, cfg, ts, msg);
                } else {
                    upload(slack, cfg, ts, video, "Run video", SlackClient.UPLOAD_TIMEOUT);
                }
            }
        }

        // 3) Screenshots, only on failure and only from this run
        if (failed) {
            for (Path png : filesNewerThan(SCREENSHOT_DIR, ".png", start, false)) {
                upload(slack, cfg, ts, png, "Failure screenshot", SlackClient.UPLOAD_TIMEOUT);
            }
        }
    }

    // ---------------------------------------------------------------- message

    static String summaryText(SlackConfig cfg, RunResult r, boolean failed, long durationMillis) {
        StringBuilder b = new StringBuilder();
        b.append(failed ? ":x: *GearMonkey run FAILED*" : ":white_check_mark: *GearMonkey run PASSED*");
        if (r.suiteName != null && !r.suiteName.isBlank()) b.append("  (").append(esc(r.suiteName)).append(')');
        b.append('\n');
        line(b, "Environment", cfg.environmentName);
        line(b, "Tests", r.testNames.isEmpty() ? "-" : String.join(", ", r.testNames));
        line(b, "Result", r.passed + " passed · " + r.failed + " failed · " + r.skipped + " skipped");
        line(b, "Duration", duration(durationMillis));
        List<ReportCollector.TestResult> flows = flowsToShow(r, failed);
        String lastStage = null;
        for (ReportCollector.TestResult f : flows) {
            lastStage = f.stages.isEmpty() ? null : f.lastStage();
        }
        line(b, "Last completed stage", orDash(lastStage));
        if (failed && !flows.isEmpty()) {
            // only completed stages are recorded, so the failure is in the stage after the last one
            line(b, "Failed at stage", lastStage == null ? "before the first stage was completed"
                    : "after \"" + lastStage + "\"");
        }
        if (LogTap.dbPassed + LogTap.dbFailed > 0) {
            line(b, "DB checks", LogTap.dbPassed + " passed · " + LogTap.dbFailed + " failed");
        }
        for (ReportCollector.TestResult f : flows) {
            String customer = "ID " + orDash(f.customerId);
            if (!f.mobile.isBlank()) customer += " · mobile " + maskMobile(f.mobile);
            if (flows.size() > 1) customer += " (" + f.id + ")";
            line(b, "Customer", customer);
        }
        if (failed && r.firstFailureMessage != null) {
            String msg = redact(r.firstFailureMessage);
            if (msg.length() > MAX_MESSAGE_CHARS) msg = msg.substring(0, MAX_MESSAGE_CHARS) + "…";
            b.append("*First failure:* ").append(esc(orDash(r.firstFailureTest))).append('\n')
                    .append("```").append(msg.replace("```", "'''")).append("```");
        }
        return b.toString();
    }

    /** The flow of the first failed test, or every flow when the run passed (a flow id is the test method name). */
    private static List<ReportCollector.TestResult> flowsToShow(RunResult r, boolean failed) {
        List<ReportCollector.TestResult> all = ReportCollector.all();
        if (!failed) return all;
        for (ReportCollector.TestResult f : all) {
            if (r.firstFailureTest != null && r.firstFailureTest.endsWith("." + f.id)) return List.of(f);
        }
        return List.of();
    }

    private static void line(StringBuilder b, String label, String value) {
        b.append('*').append(label).append(":* ").append(esc(value)).append('\n');
    }

    static String maskMobile(String mobile) {
        String digits = mobile.replaceAll("\\D", "");
        if (digits.length() <= 4) return "****";
        return "*".repeat(digits.length() - 4) + digits.substring(digits.length() - 4);
    }

    /** Removes things that must never reach Slack from free text such as exception messages. */
    static String redact(String s) {
        String out = s
                .replaceAll("fill\\(\"[^\"]*\"\\)", "fill([hidden])") // Playwright logs the typed value
                .replaceAll("xox[a-z]-[A-Za-z0-9-]+", "[token]")
                .replaceAll("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+", "[token]")
                .replaceAll("(?i)(password|passwd|pwd|otp|pin|pan|token|secret)(\\s*[:=]\\s*)\\S+", "$1$2[hidden]")
                .replaceAll("(?i)\\b[A-Z]{5}[0-9]{4}[A-Z]\\b", "[PAN]")
                .replaceAll("\\d{6,}(\\d{4})", "******$1");
        // e.g. "OTP must be 6 digits, got: 12345": hide every short number when an OTP is mentioned
        return out.toLowerCase().contains("otp") ? out.replaceAll("(?<![\\d*])\\d{4,8}(?!\\d)", "[hidden]") : out;
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String orDash(String s) {
        return s == null || s.isBlank() ? "-" : s;
    }

    private static String duration(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format("%dh %dm %ds", s / 3600, (s % 3600) / 60, s % 60)
                : s >= 60 ? String.format("%dm %ds", s / 60, s % 60) : s + "s";
    }

    // ---------------------------------------------------------------- uploads

    private static void upload(SlackClient slack, SlackConfig cfg, String threadTs, Path file, String comment, Duration timeout) {
        String name = file.getFileName().toString();
        try {
            long length = Files.size(file);
            String step1 = slack.call("files.getUploadURLExternal",
                    SlackClient.params("filename", name, "length", String.valueOf(length)));
            String uploadUrl = Json.str(step1, "upload_url");
            String fileId = Json.str(step1, "file_id");
            if (uploadUrl == null || fileId == null) throw new IOException("no upload_url/file_id in response");

            slack.uploadBytes(uploadUrl, file, timeout);

            String files = "[{\"id\":\"" + Json.escape(fileId) + "\",\"title\":\"" + Json.escape(name) + "\"}]";
            slack.call("files.completeUploadExternal", SlackClient.params(
                    "files", files,
                    "channel_id", cfg.channelId,
                    "thread_ts", threadTs,
                    "initial_comment", comment + ": " + name));
            System.out.println("SLACK: uploaded " + name + " (" + kb(length) + ")");
        } catch (Throwable t) {
            warn(kind(name) + " upload failed (" + name + "): " + safe(t));
        }
    }

    private static void note(SlackClient slack, SlackConfig cfg, String threadTs, String text) {
        try {
            slack.call("chat.postMessage", SlackClient.params(
                    "channel", cfg.channelId, "thread_ts", threadTs, "text", text));
        } catch (Throwable t) {
            warn("thread note failed: " + safe(t));
        }
    }

    // ---------------------------------------------------------------- files

    /** The file ExcelReport said it wrote, else the newest one of this run (never an older run's report). */
    private static Optional<Path> reportOfThisRun(long start) {
        String logged = LogTap.reportPath;
        if (logged != null && Files.isRegularFile(Paths.get(logged))) return Optional.of(Paths.get(logged));
        return newest(REPORTS_DIR, "Regression-Report-", ".xlsx").filter(p -> modified(p) >= start);
    }

    private static List<Path> videosOfThisRun(long start) {
        Set<Path> result = new LinkedHashSet<>();
        synchronized (LogTap.videoPaths) {
            for (String p : LogTap.videoPaths) {
                Path path = Paths.get(p);
                if (Files.isRegularFile(path)) result.add(path.toAbsolutePath().normalize());
            }
        }
        for (Path p : filesNewerThan(VIDEOS_DIR, ".webm", start, true)) {
            result.add(p.toAbsolutePath().normalize());
        }
        return new ArrayList<>(result);
    }

    private static List<Path> filesNewerThan(Path dir, String extension, long sinceMillis, boolean recursive) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        try (Stream<Path> s = recursive ? Files.walk(dir, 3) : Files.list(dir)) {
            s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(extension))
                    .filter(p -> modified(p) >= sinceMillis)
                    .sorted(Comparator.comparingLong(SlackNotifier::modified))
                    .forEach(out::add);
        } catch (IOException e) {
            warn("could not list " + dir + ": " + safe(e));
        }
        return out;
    }

    private static Optional<Path> newest(Path dir, String prefix, String suffix) {
        if (!Files.isDirectory(dir)) return Optional.empty();
        List<Path> matches = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, prefix + "*" + suffix)) {
            ds.forEach(matches::add);
        } catch (IOException e) {
            warn("could not list " + dir + ": " + safe(e));
        }
        return matches.stream().max(Comparator.comparingLong(SlackNotifier::modified));
    }

    /** The video is complete only after the context closes; wait (max 15 s) until its size stops changing. */
    private static void waitUntilStable(Path file) {
        try {
            long previous = -1;
            for (int i = 0; i < 15; i++) {
                long now = sizeOf(file);
                if (now > 0 && now == previous) return;
                previous = now;
                Thread.sleep(1000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long modified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    private static long sizeOf(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0;
        }
    }

    private static String kb(long bytes) {
        return bytes >= 1024 * 1024 ? mb(bytes) : Math.max(1, bytes / 1024) + " KB";
    }

    private static String mb(long bytes) {
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String kind(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".webm") ? "video" : n.endsWith(".xlsx") ? "report" : n.endsWith(".png") ? "screenshot" : "file";
    }

    private static long jvmStartMillis() {
        try {
            return java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime();
        } catch (Throwable t) {
            return System.currentTimeMillis();
        }
    }

    private static void warn(String message) {
        System.out.println("SLACK WARNING: " + message);
    }

    /** Exception text without anything token-like. */
    private static String safe(Throwable t) {
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        return redact(m);
    }

    // ---------------------------------------------------------------- smoke test

    /** Posts a test message and uploads a tiny text file into its thread. Ignores SLACK_ENABLED. */
    public static void main(String[] args) {
        try {
            SlackConfig cfg = SlackConfig.load();
            if (!cfg.hasCredentials()) {
                warn("set SLACK_BOT_TOKEN and SLACK_CHANNEL_ID in .env first");
                return;
            }
            SlackClient slack = new SlackClient(cfg.token);
            String body = slack.call("chat.postMessage", SlackClient.params(
                    "channel", cfg.channelId,
                    "text", ":wrench: GearMonkey Slack smoke test (environment: " + cfg.environmentName + ")"));
            String ts = Json.str(body, "ts");
            System.out.println("SLACK: summary posted");

            Path tmp = Files.createTempFile("gearmonkey-slack-smoke-", ".txt");
            Files.writeString(tmp, "Slack upload works. " + java.time.LocalDateTime.now() + System.lineSeparator(),
                    StandardCharsets.UTF_8);
            upload(slack, cfg, ts, tmp, "Smoke test file", SlackClient.UPLOAD_TIMEOUT);
            Files.deleteIfExists(tmp);
        } catch (Throwable t) {
            warn("smoke test failed: " + safe(t));
        }
    }
}
