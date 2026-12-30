package com.gearmonkey.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class DBQueries {

    // as written in the SQL you sent (double backslashes); use single ones if that is what is stored
    private static final String PAN_PATH =
            "C:\\\\fiNextQA\\\\UploadedCustomerDocuments_v2\\\\198339420251016161603986_PANCR.pdf";

    private static final String LATEST_CKYC_ID =
            "SELECT TOP 1 CustomerCKYCDataid FROM CustomerCKYCData "
          + "WHERE customerid = ? ORDER BY 1 DESC";

    private static final String UPDATE_CKYC =
            "update CustomerCKYCData set CKYCNumber = '544548033713', search=1, download=1, "
          + "CKYCStatus=5, status=0 where CustomerCKYCDataID = ?";

    private static final String INSERT_DOCUMENT = """
            insert into CustomerDocument (CustomerID,LTDocumentTypeID,DocImage,DocFilePath,Status,
            PayStubAsAttachment,photoIDAttachment,IsPhotoID,InsertedBy,InsertedDate,UpdatedBy,UpdatedDate,
            remarks,ExpiryDate,FileId,OutletId,IsNewForVerification,SecuredFolderGridPath,IsSuspiciousDocument,
            AzureFilePath,ReasonForNoaa,PasswordForBankStament,AssignVerifyStatus,MappingStatus,AssignedBy,
            MappingRejectedReason,IdentityTypeCodeID,DocumentSource,DocumentIDNumber)
            Values(?, 22, NULL, ?, 0, NULL, NULL, 0, 'API', '2025-05-13 11:56:22.6673721', NULL, NULL,
            NULL, NULL, NULL, NULL, 0, NULL, NULL, '574a2488a2cc57980a2e40db9965f4df', NULL, NULL, NULL,
            NULL, NULL, NULL, 5, 5, NULL)
            """;

    // must run before the admin verification
    private static final String UPDATE_VERIFICATION_DATE =
            "update customer set VerificationStatusChangeDate='2026-11-18 11:50:01.9495558' "
          + "where customerid=?";

    // tables that must have a row for the customer (the second name is tried if the first is missing)
    private static final String[][] TABLES = {
        {"customer"},
        {"CustomerVehicleServiceData"},
        {"customerincome"},
        {"customeraddress"},
        {"customeridentity"},
        {"customerbank"},
        {"customerdocuments", "CustomerDocument"}
    };

    // ---------- CKYC update + document insert ----------

    // newest CustomerCKYCDataID for the customer (the row can appear a moment after the PAN upload)
    public static long getLatestCkycDataId(long customerId) throws Exception {
        for (int i = 0; i < 30; i++) {
            try (Connection c = DBConnection.getConnection();
                 PreparedStatement ps = c.prepareStatement(LATEST_CKYC_ID)) {
                ps.setLong(1, customerId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return rs.getLong(1);
                    }
                }
            }
            Thread.sleep(1000);
        }
        throw new IllegalStateException("No CustomerCKYCData row found for CustomerID " + customerId
                + " (30s). It may be created by a later step.");
    }

    // run this right after the PAN upload
    public static void simulateCkycForPan(long customerId) throws Exception {
        long ckycId = getLatestCkycDataId(customerId);
        System.out.println("Latest CustomerCKYCDataID = " + ckycId);

        try (Connection c = DBConnection.getConnection()) {
            c.setAutoCommit(false);
            try {
                int updated;
                try (PreparedStatement ps = c.prepareStatement(UPDATE_CKYC)) {
                    ps.setLong(1, ckycId);
                    updated = ps.executeUpdate();
                }
                System.out.println("CustomerCKYCData updated rows: " + updated);

                int inserted;
                try (PreparedStatement ps = c.prepareStatement(INSERT_DOCUMENT)) {
                    ps.setLong(1, customerId);
                    ps.setString(2, PAN_PATH);
                    inserted = ps.executeUpdate();
                }
                System.out.println("CustomerDocument inserted rows: " + inserted);

                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    // ---------- verification date ----------

    // run this first, before opening the admin verification queue
    public static void updateVerificationStatusChangeDate(long customerId) throws Exception {
        try (Connection c = DBConnection.getConnection();
             PreparedStatement ps = c.prepareStatement(UPDATE_VERIFICATION_DATE)) {
            ps.setLong(1, customerId);
            int rows = ps.executeUpdate();
            System.out.println("customer.VerificationStatusChangeDate updated rows: " + rows);
            if (rows == 0) {
                throw new IllegalStateException("No customer row updated for CustomerID " + customerId);
            }
        }
    }

    // ---------- e-sign ----------

    private static final String LATEST_ESIGN_ID =
            "SELECT TOP 1 AadhaarAPIEsignID FROM AadhaarAPIEsign WHERE CustomerID = ? ORDER BY 1 DESC";

    private static final String UPDATE_ESIGN_STATUS =
            "update AadhaarAPIEsign set EsignStatus=4 where AadhaarAPIEsignID = ?";

    // after the e-sign portal: the newest AadhaarAPIEsign row of the customer gets EsignStatus = 4
    public static void completeEsignInDb(long customerId) throws Exception {
        long id = -1;
        for (int i = 0; i < 20 && id < 0; i++) {
            try (Connection c = DBConnection.getConnection();
                 PreparedStatement ps = c.prepareStatement(LATEST_ESIGN_ID)) {
                ps.setLong(1, customerId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        id = rs.getLong(1);
                    }
                }
            }
            if (id < 0) {
                Thread.sleep(1000);
            }
        }
        if (id < 0) {
            throw new IllegalStateException("No AadhaarAPIEsign row found for CustomerID " + customerId);
        }
        System.out.println("Latest AadhaarAPIEsignID = " + id);

        try (Connection c = DBConnection.getConnection();
             PreparedStatement ps = c.prepareStatement(UPDATE_ESIGN_STATUS)) {
            ps.setLong(1, id);
            int rows = ps.executeUpdate();
            System.out.println("AadhaarAPIEsign updated rows: " + rows + " (EsignStatus = 4)");
            if (rows == 0) {
                throw new IllegalStateException("The AadhaarAPIEsign row " + id + " was not updated");
            }
        }
    }

   

    // ---------- Kotak payment ----------

    // the newest KotakPaymentTransaction row of the customer: column name (lower case) -> value; null when there is none
    public static java.util.Map<String, String> getLatestKotakPaymentTransaction(long customerId) throws Exception {
        String query = "SELECT TOP 1 * FROM KotakPaymentTransaction WHERE CustomerID = ? ORDER BY 1 DESC";
        try (Connection c = DBConnection.getConnection();
             PreparedStatement ps = c.prepareStatement(query)) {
            ps.setLong(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                java.sql.ResultSetMetaData md = rs.getMetaData();
                java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    row.put(md.getColumnName(i).toLowerCase(), rs.getString(i));
                }
                return row;
            }
        }
    }

    // ---------- record checks ----------

    private static class TableResult {
        boolean exists;
        int rows;
        String firstRow = "";
    }

    private static TableResult readTable(String table, long customerId) throws SQLException {
        String sql = "SELECT * FROM " + table + " WHERE customerID = ?";
        TableResult result = new TableResult();
        try (Connection c = DBConnection.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                result.exists = true;
                ResultSetMetaData md = rs.getMetaData();
                while (rs.next()) {
                    result.rows++;
                    if (result.rows == 1) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 1; i <= md.getColumnCount(); i++) {
                            String value;
                            try {
                                value = rs.getString(i);
                            } catch (SQLException e) {
                                value = "(unreadable)";
                            }
                            sb.append(md.getColumnName(i)).append('=').append(value).append(" | ");
                        }
                        String text = sb.toString();
                        result.firstRow = text.substring(0, Math.min(text.length(), 400));
                    }
                }
            }
        } catch (SQLException e) {
            if (String.valueOf(e.getMessage()).contains("Invalid object name")) {
                result.exists = false;
                return result;
            }
            throw e;
        }
        return result;
    }

    // run this after the last upload; prints the row count for every table
    // $env:DB_SHOW_ROWS="true" also prints the first row, $env:DB_CHECK_WARN_ONLY="true" only warns
    public static void verifyCustomerRecords(long customerId, String... notYetExpected) throws Exception {
        System.out.println("DB CHECK for CustomerID " + customerId);
        boolean showRows = "true".equalsIgnoreCase(System.getenv("DB_SHOW_ROWS"));
        boolean warnOnly = "true".equalsIgnoreCase(System.getenv("DB_CHECK_WARN_ONLY"));
        List<String> missing = new ArrayList<>();

        for (String[] names : TABLES) {
            // testcase3: the CustomerDocument row is inserted by the CKYC step, which comes later there
            if (java.util.Arrays.stream(notYetExpected).anyMatch(s -> java.util.Arrays.asList(names).contains(s))) {
                continue;
            }
            TableResult best = null;
            String usedName = names[0];

            for (int attempt = 1; attempt <= 3; attempt++) {
                for (String name : names) {
                    TableResult r = readTable(name, customerId);
                    if (r.exists) {
                        best = r;
                        usedName = name;
                        break;
                    }
                }
                if (best != null && best.rows > 0) {
                    break;
                }
                if (attempt < 3) {
                    Thread.sleep(2000);
                }
            }

            if (best == null) {
                System.out.println("DB CHECK " + usedName + ": TABLE NOT FOUND  <-- MISSING");
                missing.add(usedName + " (table not found)");
            } else if (best.rows == 0) {
                System.out.println("DB CHECK " + usedName + ": 0 row(s)  <-- MISSING");
                missing.add(usedName);
            } else {
                System.out.println("DB CHECK " + usedName + ": " + best.rows + " row(s)");
                if (showRows) {
                    System.out.println("   first row: " + best.firstRow);
                }
            }
        }

        if (!missing.isEmpty()) {
            String message = "No records for CustomerID " + customerId + " in: " + missing;
            if (warnOnly) {
                System.out.println("WARNING: " + message);
            } else {
                throw new IllegalStateException(message);
            }
        } else {
            System.out.println("DB CHECK passed: all " + (TABLES.length - notYetExpected.length) + " tables have records");
        }
    }
}