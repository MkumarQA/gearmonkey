package com.gearmonkey.utils;

/** Hides sensitive values before they are printed. */
public final class Mask {
    private Mask() {}

    /** "****" plus the last 4 characters (mobile and account numbers). */
    public static String last4(String value) {
        if (value == null || value.length() <= 4) {
            return "****";
        }
        return "****" + value.substring(value.length() - 4);
    }
}