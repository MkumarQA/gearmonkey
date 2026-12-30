package com.gearmonkey.notify;

import com.gearmonkey.utils.Env;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Starts test cases from the Slack channel. Any member of SLACK_CHANNEL_ID may type:
 * run testcase1 | run testcase2 | run testcase3 | run testcase4 | status | help
 *
 * Start it with start-slack-listener.ps1 (it is compiled outside target\, because every run does "mvn clean").
 * The text typed in Slack is only compared with the fixed list below; it is never passed to a shell.
 * One run at a time. Needs the bot scope channels:history (private channel: groups:history).
 */
public final class SlackCommandListener {

    private static final Map<String, String> RUNS = Map.of(
            "run testcase1", "-Dtest=LoginTest#testcase1",
            "run testcase2", "-Dtest=LoginTest#testcase2",
            "run testcase3", "-Dtest=LoginTest#testcase3",
            "run testcase4", "-Dsurefire.suiteXmlFiles=testcase4.xml");

    private static final String HELP =
            "Commands: `run testcase1`, `run testcase2`, `run testcase3`, `run testcase4` (1, 2 and 3 in parallel), `status`, `help`";
    private static final String LOG_FILE = "run-slack.log";
    private static final long POLL_MILLIS = 5_000;
    // a command older than this (PC was asleep, network was down) is not executed
    private static final long MAX_AGE_SECONDS = 120;

    private final SlackClient slack;
    private final String channel;

    private Process process;
    private String running;
    private Instant startedAt;

    private SlackCommandListener(SlackClient slack, String channel) {
        this.slack = slack;
        this.channel = channel;
    }

    public static void main(String[] args) throws InterruptedException {
        SlackConfig config = SlackConfig.load();
        if (!config.hasCredentials()) {
            System.out.println("LISTENER: SLACK_BOT_TOKEN or SLACK_CHANNEL_ID is missing in .env");
            return;
        }
        for (String key : new String[] {"BASE_URL", "LENDEZ_PASSWORD", "DB_URL", "DB_USER", "DB_PASSWORD", "OTP_DECRYPT_KEY"}) {
            try {
                Env.get(key);
            } catch (IllegalStateException e) {
                System.out.println("LISTENER WARNING: " + key + " is not set, runs will fail until it is");
            }
        }
        new SlackCommandListener(new SlackClient(config.token), config.channelId).listen();
    }

    private void listen() throws InterruptedException {
        String lastTs = Instant.now().getEpochSecond() + ".000000";
        String lastError = null;
        System.out.println("LISTENER: waiting for commands in the Slack channel (Ctrl+C to stop)");
        while (true) {
            try {
                String body = slack.call("conversations.history",
                        SlackClient.params("channel", channel, "oldest", lastTs, "limit", "50"));
                List<String> messages = messages(body);
                Collections.reverse(messages);   // Slack sends the newest first
                for (String message : messages) {
                    String ts = field(message, "ts");
                    if (ts == null) {
                        continue;
                    }
                    lastTs = ts;
                    handle(message, ts);
                }
                if (lastError != null) {
                    System.out.println("LISTENER: connected again");
                    lastError = null;
                }
            } catch (IOException e) {
                // print once per kind of problem, not every 5 seconds
                if (!String.valueOf(e.getMessage()).equals(lastError)) {
                    lastError = String.valueOf(e.getMessage());
                    System.out.println("LISTENER WARNING: " + lastError);
                }
            }
            reportIfFinished();
            Thread.sleep(POLL_MILLIS);
        }
    }

    private void handle(String message, String ts) throws InterruptedException {
        String user = field(message, "user");
        // bots (including this one), joins, edits and file shares are not commands
        if (user == null || field(message, "bot_id") != null || field(message, "subtype") != null) {
            return;
        }
        String command = normalize(field(message, "text"));
        boolean known = RUNS.containsKey(command) || command.equals("status") || command.equals("help");
        if (!known) {
            return;
        }
        if (Instant.now().getEpochSecond() - (long) Double.parseDouble(ts) > MAX_AGE_SECONDS) {
            post("Ignored an old command `" + command + "`. Send it again if you still want it.");
            return;
        }
        System.out.println("LISTENER: command '" + command + "' from member " + user);
        reportIfFinished();
        if (command.equals("help")) {
            post(HELP);
        } else if (command.equals("status")) {
            post(running == null ? "Nothing is running." : "Running: " + running + " (" + elapsed() + " so far)");
        } else if (running != null) {
            post("Busy: " + running + " is running (" + elapsed() + " so far). Try again when it finishes.");
        } else {
            start(command.substring("run ".length()), RUNS.get(command), user);
        }
    }

    private void start(String name, String mavenArgument, String user) throws InterruptedException {
        try {
            ProcessBuilder builder = new ProcessBuilder("cmd", "/c", "mvn", "clean", "test", mavenArgument);
            builder.redirectErrorStream(true);
            builder.redirectOutput(new File(LOG_FILE));
            process = builder.start();
            running = name;
            startedAt = Instant.now();
            System.out.println("LISTENER: started " + name + ", log in " + LOG_FILE);
            post("Started " + name + ", requested by <@" + user + ">. A full run takes about 8 to 15 minutes.");
        } catch (IOException e) {
            System.out.println("LISTENER WARNING: could not start " + name + ": " + e.getMessage());
            post("Could not start " + name + ". See the listener window.");
        }
    }

    private void reportIfFinished() throws InterruptedException {
        if (process == null || process.isAlive()) {
            return;
        }
        int exit = process.exitValue();
        String result = exit == 0 ? "finished: PASSED" : "finished: FAILED (details in " + LOG_FILE + " on the test PC)";
        System.out.println("LISTENER: " + running + " finished with exit code " + exit);
        String text = running + " " + result + " after " + elapsed() + ".";
        process = null;
        running = null;
        post(text);
    }

    private String elapsed() {
        Duration d = Duration.between(startedAt, Instant.now());
        return d.toMinutes() + "m " + d.toSecondsPart() + "s";
    }

    private void post(String text) throws InterruptedException {
        try {
            slack.call("chat.postMessage", SlackClient.params("channel", channel, "text", text));
        } catch (IOException e) {
            System.out.println("LISTENER WARNING: could not post to Slack: " + e.getMessage());
        }
    }

    static String normalize(String text) {
        return text == null ? "" : text.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    /** The objects of the "messages" array of a conversations.history response. */
    static List<String> messages(String body) {
        List<String> result = new ArrayList<>();
        int at = body == null ? -1 : body.indexOf("\"messages\"");
        if (at < 0 || (at = body.indexOf('[', at)) < 0) {
            return result;
        }
        int depth = 0;
        int start = -1;
        for (int i = at + 1; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '"') {
                i = endOfString(body, i);
            } else if (c == '{' || c == '[') {
                if (depth == 0) {
                    start = i;
                }
                depth++;
            } else if (c == '}' || c == ']') {
                if (depth == 0) {
                    break;   // end of the messages array
                }
                if (--depth == 0) {
                    result.add(body.substring(start, i + 1));
                }
            }
        }
        return result;
    }

    /** A string value of the object itself; values with the same key deeper inside (blocks) are skipped. */
    static String field(String object, String key) {
        int depth = 0;
        for (int i = 0; i < object.length(); i++) {
            char c = object.charAt(i);
            if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
            } else if (c == '"') {
                int end = endOfString(object, i);
                if (depth == 1 && object.substring(i + 1, end).equals(key)) {
                    int colon = skipSpaces(object, end + 1);
                    if (colon < object.length() && object.charAt(colon) == ':') {
                        int value = skipSpaces(object, colon + 1);
                        if (value < object.length() && object.charAt(value) == '"') {
                            return Json.str("{\"v\":" + object.substring(value, endOfString(object, value) + 1) + "}", "v");
                        }
                    }
                }
                i = end;
            }
        }
        return null;
    }

    private static int skipSpaces(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    // index of the closing quote of the string that opens at 'quote'
    private static int endOfString(String s, int quote) {
        for (int i = quote + 1; i < s.length(); i++) {
            if (s.charAt(i) == '\\') {
                i++;
            } else if (s.charAt(i) == '"') {
                return i;
            }
        }
        return s.length() - 1;
    }
}
