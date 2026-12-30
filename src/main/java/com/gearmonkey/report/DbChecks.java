package com.gearmonkey.report;

import com.gearmonkey.db.DBConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// checks that the records of a customer (and of its loan) exist in the tables
// optional: $env:REPORT_MAX_ROWS = rows per table that are copied into the report (default 25)
public class DbChecks {

    public static class TableCheck {
        public String section = "";
        public String table = "";
        public String keyColumn = "";
        public String keyValue = "";
        public String query = "";
        public int rows;
        public boolean optional;
        public String error;   // set when the query failed
        public final List<String> columns = new ArrayList<>();
        public final List<List<String>> data = new ArrayList<>();

        // shown when a required table has no record; it counts as a failure
        public static final String NOT_INSERTED = "Record not inserted";

        // PASS = at least one record, NOT_INSERTED = none, OPTIONAL = none but not required, ERROR = the query failed
        public String status() {
            if (error != null) {
                return "ERROR";
            }
            if (rows > 0) {
                return "PASS";
            }
            return optional ? "OPTIONAL" : NOT_INSERTED;
        }
    }

    // tables with a customerid column
    public static final String[] CUSTOMER_TABLES = {
        "CustomerVehicleServiceData", "CustomerIncomeVerificationLog", "CustomerEligibility", "MLModelResult",
        "Customer", "CustomerPhone", "CustomerLogin", "CustomerLoginDetail", "CustomerConsent", "CustomerIncome",
        "CustomerIdentity", "CustomerAddress", "customerBank", "CustomerCibilStatusDetail", "CibilCommunicationLog",
        "CIBILInfo", "CanariFi", "CustomerDocument", "Automatedverificationqueue", "CustomerVKYCQueue",
        "AadhaarAPIEsign", "RazorpayTransaction", "CashFreeMandate", "IMPSRequest", "KotakPaymentTransaction",
        "MITCPreviewLog", "VcipAuditLogDetails", "loan"
    };

    // tables with a loanid column (the LoanID comes from the loan table)
    public static final String[] LOAN_TABLES = {"LoanDocument", "LoanSchedule", "LoanTransaction", "LoanComponents",
        "OpensQueueVerification"};

    // the queries of these tables end with "order by 1 desc" (newest row first)
    private static final Set<String> NEWEST_FIRST =
            Set.of("loan", "loandocument", "loantransaction", "loancomponents");

    private static int maxRows() {
        String v = System.getenv("REPORT_MAX_ROWS");
        return (v != null && v.matches("\\d+") && Integer.parseInt(v) > 0) ? Integer.parseInt(v) : 25;
    }

    private static String cell(ResultSet rs, int i) {
        try {
            String v = rs.getString(i);
            if (v == null) {
                return "";
            }
            return v.length() > 1000 ? v.substring(0, 1000) + "..." : v;
        } catch (SQLException e) {
            return "(unreadable)";
        }
    }

    private static TableCheck check(String section, String table, String keyColumn, String keyValue, boolean optional) {
        TableCheck c = new TableCheck();
        c.section = section;
        c.table = table;
        c.keyColumn = keyColumn;
        c.keyValue = keyValue;
        c.optional = optional;
        String order = NEWEST_FIRST.contains(table.toLowerCase()) ? " order by 1 desc" : "";
        c.query = "select * from " + table + " where " + keyColumn + " = " + keyValue + order;

        try (Connection con = DBConnection.getConnection()) {
            long key = Long.parseLong(keyValue);
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT COUNT(*) FROM [" + table + "] WHERE [" + keyColumn + "] = ?")) {
                ps.setLong(1, key);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        c.rows = rs.getInt(1);
                    }
                }
            }
            if (c.rows > 0) {
                String sql = "SELECT TOP (" + maxRows() + ") * FROM [" + table + "] WHERE [" + keyColumn + "] = ?" + order;
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    ps.setLong(1, key);
                    try (ResultSet rs = ps.executeQuery()) {
                        ResultSetMetaData md = rs.getMetaData();
                        for (int i = 1; i <= md.getColumnCount(); i++) {
                            c.columns.add(md.getColumnName(i));
                        }
                        while (rs.next()) {
                            List<String> row = new ArrayList<>();
                            for (int i = 1; i <= md.getColumnCount(); i++) {
                                row.add(cell(rs, i));
                            }
                            c.data.add(row);
                        }
                    }
                }
            }
        } catch (Exception e) {
            c.error = String.valueOf(e.getMessage()).split("\n")[0];
        }
        return c;
    }

    private static void add(ReportCollector.TestResult tc, TableCheck c) {
        tc.checks.add(c);
        System.out.println("DBCHECK " + c.section + " " + c.table + ": rows=" + c.rows + " -> " + c.status()
                + (c.error != null ? " (" + c.error + ")" : ""));
    }

    // runs all the checks of a customer and fills tc.checks and tc.loanId
    // optionalTables: tables that are not required to have a record in this test case
    public static void runAll(ReportCollector.TestResult tc, long customerId, Set<String> optionalTables) {
        tc.checks.clear();
        Set<String> optional = new HashSet<>();
        if (optionalTables != null) {
            for (String t : optionalTables) {
                optional.add(t.toLowerCase());
            }
        }
        String customerKey = String.valueOf(customerId);
        tc.customerId = customerKey;

        for (String table : CUSTOMER_TABLES) {
            add(tc, check("Customer", table, "customerid", customerKey, optional.contains(table.toLowerCase())));
        }

        // the LoanID from the loan table (newest loan of the customer)
        String loanId = "";
        for (TableCheck c : tc.checks) {
            if (c.table.equalsIgnoreCase("loan") && !c.data.isEmpty()) {
                int idx = -1;
                for (int i = 0; i < c.columns.size(); i++) {
                    if (c.columns.get(i).equalsIgnoreCase("loanid")) {
                        idx = i;
                    }
                }
                if (idx >= 0) {
                    loanId = c.data.get(0).get(idx);
                }
            }
        }
        tc.loanId = loanId;
        System.out.println("DBCHECK LoanID from the loan table: " + (loanId.isBlank() ? "(none)" : loanId));

        for (String table : LOAN_TABLES) {
            if (loanId.isBlank()) {
                TableCheck c = new TableCheck();
                c.section = "Loan";
                c.table = table;
                c.keyColumn = "loanid";
                c.keyValue = "";
                c.query = "select * from " + table + " where loanid = (no LoanID)";
                c.error = "skipped: no LoanID found in the loan table";
                add(tc, c);
            } else {
                add(tc, check("Loan", table, "loanid", loanId, optional.contains(table.toLowerCase())));
            }
        }
    }
}