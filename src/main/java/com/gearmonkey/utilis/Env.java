package com.gearmonkey.utils; // match your package

import java.io.IOException;
import java.nio.file.*;

public final class Env {
    private Env() {}

    /** Reads .env in the project root; falls back to system environment variables. */
    public static String get(String key) {
        Path file = Path.of(".env");
        try {
            if (Files.exists(file)) {
                for (String line : Files.readAllLines(file)) {
                    String[] pair = line.replace("\uFEFF", "").split("=", 2);
                    if (pair.length == 2 && pair[0].trim().equals(key) && !pair[1].isBlank()) {
                        return pair[1].trim().replaceAll("^\"|\"$", "");
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read .env", e);
        }
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing setting: " + key);
        }
        return value;
    }
}