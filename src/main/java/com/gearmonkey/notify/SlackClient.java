package com.gearmonkey.notify;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Minimal Slack Web API client (bot token). Uses java.net.http only.
 * Timeouts: 10 s connect, 60 s per API request, 5 min for a file body upload.
 * Retries up to 3 times on HTTP 429 (honouring Retry-After) and on 5xx.
 * The token is only ever placed in the Authorization header and is never printed.
 */
final class SlackClient {

    private static final String API = "https://slack.com/api/";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);
    static final Duration UPLOAD_TIMEOUT = Duration.ofMinutes(5);
    private static final int MAX_RETRIES = 3;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final String token;

    SlackClient(String token) {
        this.token = token;
    }

    /** Calls a Web API method with form parameters; throws SlackException when "ok" is false. */
    String call(String method, Map<String, String> params) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(API + method))
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(form(params)))
                .build();
        HttpResponse<String> response = send(request, method);
        String body = response.body();
        if (!Json.isOk(body)) {
            String error = Json.str(body, "error");
            throw new SlackException(method + " returned error: " + (error == null ? "unknown" : error));
        }
        return body;
    }

    /** Step 2 of the upload flow: POST the raw bytes to the upload URL Slack gave us. */
    void uploadBytes(String uploadUrl, Path file, Duration timeout) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(uploadUrl))
                .timeout(timeout)
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofFile(file))
                .build();
        send(request, "file upload");
    }

    private HttpResponse<String> send(HttpRequest request, String what) throws IOException, InterruptedException {
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            boolean retryable = status == 429 || status >= 500;
            if (!retryable) {
                if (status >= 400) {
                    throw new SlackException(what + " failed with HTTP " + status);
                }
                return response;
            }
            if (attempt >= MAX_RETRIES) {
                throw new SlackException(what + " failed with HTTP " + status + " after " + MAX_RETRIES + " retries");
            }
            long waitSeconds = status == 429
                    ? response.headers().firstValue("Retry-After").map(SlackClient::parseSeconds).orElse(5L)
                    : (long) Math.pow(2, attempt + 1);
            waitSeconds = Math.min(Math.max(waitSeconds, 1), 60);
            System.out.println("SLACK: " + what + " got HTTP " + status + ", retrying in " + waitSeconds + " s");
            Thread.sleep(waitSeconds * 1000L);
        }
    }

    private static long parseSeconds(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return 5L;
        }
    }

    private static String form(Map<String, String> params) {
        StringJoiner j = new StringJoiner("&");
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() == null) continue;
            j.add(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                    + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return j.toString();
    }

    static Map<String, String> params(String... keyValues) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            m.put(keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    static final class SlackException extends IOException {
        private static final long serialVersionUID = 1L;

        SlackException(String message) {
            super(message);
        }
    }
}
