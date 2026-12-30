package com.gearmonkey.db;

import com.gearmonkey.utils.Mask;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;

public class OtpDb {

    // the column that tells which OTP is the newest (change it here if it is named differently)
    private static final String DATE_COLUMN = "InsertedDate";

    // newest encrypted OTP of the number (retries: the row can appear a moment after the OTP screen)
    public static String getEncryptedCode(String mobile) throws Exception {
        String query = "SELECT TOP 1 verificationcode FROM vbtlog "
                     + "WHERE phonenumber = ? ORDER BY " + DATE_COLUMN + " DESC";

        for (int i = 0; i < 15; i++) {
            try (Connection c = DBConnection.getConnection();
                 PreparedStatement ps = c.prepareStatement(query)) {
                ps.setString(1, mobile);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return rs.getString(1);
                    }
                }
            }
            Thread.sleep(1000);
        }
        throw new IllegalStateException("No vbtlog row found for " + Mask.last4(mobile));
    }

    // date of the newest OTP row of the number (null when there is none yet)
    public static Timestamp getLatestInsertedDate(String mobile) throws Exception {
        String query = "SELECT MAX(" + DATE_COLUMN + ") FROM vbtlog WHERE phonenumber = ?";
        try (Connection c = DBConnection.getConnection();
             PreparedStatement ps = c.prepareStatement(query)) {
            ps.setString(1, mobile);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getTimestamp(1);
                }
            }
        }
        return null;
    }

    // waits for an OTP row that is newer than the baseline and returns the newest one
    public static String getEncryptedCodeNewerThan(String mobile, Timestamp baseline, int timeoutSeconds)
            throws Exception {
        String query = "SELECT TOP 1 verificationcode, " + DATE_COLUMN + " FROM vbtlog WHERE phonenumber = ?"
                     + (baseline != null ? " AND " + DATE_COLUMN + " > ?" : "")
                     + " ORDER BY " + DATE_COLUMN + " DESC";

        long end = System.currentTimeMillis() + timeoutSeconds * 1000L;
        while (System.currentTimeMillis() < end) {
            try (Connection c = DBConnection.getConnection();
                 PreparedStatement ps = c.prepareStatement(query)) {
                ps.setString(1, mobile);
                if (baseline != null) {
                    ps.setTimestamp(2, baseline);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        System.out.println("OTP row " + DATE_COLUMN + " = " + rs.getTimestamp(2)
                                + " (the newest row before this login was " + baseline + ")");
                        return rs.getString(1);
                    }
                }
            }
            Thread.sleep(1000);
        }
        throw new IllegalStateException("No new OTP row for " + Mask.last4(mobile) + " after " + baseline
                + " within " + timeoutSeconds + "s");
    }

    // reads the newest OTP and returns it (never printed)
    public static String getOtp(String mobile) throws Exception {
        String encrypted = getEncryptedCode(mobile);
        String otp = OtpDecryptor.decrypt(encrypted);
        System.out.println("OTP read from the database");

        return otp;
    }
}