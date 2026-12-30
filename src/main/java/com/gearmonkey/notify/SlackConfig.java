package com.gearmonkey.notify;

import com.gearmonkey.utils.Env; // the file is in the utilis folder, but its package is utils

/**
 * Slack settings, read from .env through Env.java.
 * Values are never printed. Only "set" / "missing" is ever reported.
 */
public final class SlackConfig {

    final boolean enabled;
    final String token;
    final String channelId;
    final boolean uploadVideo;
    final long maxVideoBytes;
    final boolean notifyOnFailureOnly;
    final String environmentName;

    private SlackConfig(boolean enabled, String token, String channelId, boolean uploadVideo,
                        long maxVideoBytes, boolean notifyOnFailureOnly, String environmentName) {
        this.enabled = enabled;
        this.token = token;
        this.channelId = channelId;
        this.uploadVideo = uploadVideo;
        this.maxVideoBytes = maxVideoBytes;
        this.notifyOnFailureOnly = notifyOnFailureOnly;
        this.environmentName = environmentName;
    }

    public static SlackConfig load() {
        boolean enabled = "true".equalsIgnoreCase(raw("SLACK_ENABLED"));
        String token = raw("SLACK_BOT_TOKEN");
        String channel = raw("SLACK_CHANNEL_ID");
        boolean uploadVideo = !"false".equalsIgnoreCase(raw("SLACK_UPLOAD_VIDEO"));
        long maxMb = parseLong(raw("SLACK_MAX_VIDEO_MB"), 100);
        boolean failureOnly = "failure".equalsIgnoreCase(raw("SLACK_NOTIFY_ON"));
        String env = firstNonBlank(raw("ENV"), raw("ENVIRONMENT"), "unknown");
        return new SlackConfig(enabled, token, channel, uploadVideo, maxMb * 1024L * 1024L, failureOnly, env);
    }

    boolean hasCredentials() {
        return token != null && !token.isBlank() && channelId != null && !channelId.isBlank();
    }

    /**
     * The only place that touches Env.java. Env.get(key) throws when a key is missing,
     * which is normal for the optional settings here.
     */
    private static String raw(String key) {
        String v = null;
        try {
            v = Env.get(key);
        } catch (Throwable ignored) {
            // missing key: treated as "not set" below
        }
        if (v == null || v.isBlank()) {
            v = System.getenv(key);
        }
        return v == null ? null : v.trim();
    }

    private static long parseLong(String s, long def) {
        try {
            return s == null || s.isBlank() ? def : Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }
}
