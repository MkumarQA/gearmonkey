package com.gearmonkey.report;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

// writes the Excel report of the regression run: reports\Regression-Report-<date-time>.xlsx
// optional: $env:REPORT_DIR = another folder
public class ExcelReport {

    private static boolean written = false;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");


    public static synchronized void writeAll() {
        if (written) {
            return;
        }
        List<ReportCollector.TestResult> results = ReportCollector.all();
        if (results.isEmpty()) {
            return;
        }
        written = true;
        try (Workbook wb = new XSSFWorkbook()) {
            Styles s = new Styles(wb);
            summarySheet(wb, s, results);
            for (ReportCollector.TestResult r : results) {
                checksSheet(wb, s, r);
                dataSheet(wb, s, r);
            }
            String dirName = System.getenv("REPORT_DIR");
            Path dir = Paths.get(dirName == null || dirName.isBlank() ? "reports" : dirName);
            Files.createDirectories(dir);
            Path file = dir.resolve("Regression-Report-"
                    + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".xlsx");
            try (OutputStream out = Files.newOutputStream(file)) {
                wb.write(out);
            }
            System.out.println("REPORT: Excel report written: " + file.toAbsolutePath());
        } catch (Exception e) {
            System.out.println("REPORT: could not write the Excel report: " + e);
        }
    }

    // ---------- styles and helpers ----------

    private static class Styles {
        final CellStyle title;
        final CellStyle header;
        final CellStyle band;
        final CellStyle pass;
        final CellStyle fail;
        final CellStyle warn;

        Styles(Workbook wb) {
            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 14);
            title = wb.createCellStyle();
            title.setFont(big);

            Font bold = wb.createFont();
            bold.setBold(true);
            header = wb.createCellStyle();
            header.setFont(bold);
            header.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setBorderBottom(BorderStyle.THIN);

            band = filled(wb, IndexedColors.LIGHT_CORNFLOWER_BLUE, bold);
            pass = filled(wb, IndexedColors.LIGHT_GREEN, bold);
            fail = filled(wb, IndexedColors.ROSE, bold);
            warn = filled(wb, IndexedColors.LIGHT_YELLOW, bold);
        }

        private static CellStyle filled(Workbook wb, IndexedColors color, Font font) {
            CellStyle st = wb.createCellStyle();
            st.setFont(font);
            st.setFillForegroundColor(color.getIndex());
            st.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            return st;
        }
    }

    private static Cell put(Row row, int col, String value, CellStyle style) {
        Cell c = row.createCell(col);
        String v = value == null ? "" : value;
        if (v.length() > 32000) {
            v = v.substring(0, 32000);
        }
        c.setCellValue(v);
        if (style != null) {
            c.setCellStyle(style);
        }
        return c;
    }

    private static CellStyle statusStyle(Styles s, String status) {
        if ("PASS".equals(status)) {
            return s.pass;
        }
        if ("OPTIONAL".equals(status)) {
            return s.warn;
        }
        return s.fail;
    }

    private static String uniqueName(Workbook wb, String wanted) {
        String base = wanted.replaceAll("[\\\\/?*\\[\\]:]", "_");
        if (base.length() > 28) {
            base = base.substring(0, 28);
        }
        String name = base;
        int i = 2;
        while (wb.getSheet(name) != null) {
            name = base + " " + i++;
        }
        return name;
    }

    private static String failureText(ReportCollector.TestResult r) {
        if (r.error != null && !r.error.isBlank()) {
            return r.error;
        }
        int f = r.failedChecks();
        return f > 0 ? f + " table(s) without records or with errors" : "";
    }

    private static int labelValue(Sheet sh, int rowNo, String label, String value) {
        Row row = sh.createRow(rowNo);
        put(row, 0, label, null);
        put(row, 1, value, null);
        return rowNo + 1;
    }

    // ---------- sheets ----------

    private static void summarySheet(Workbook wb, Styles s, List<ReportCollector.TestResult> results) {
        Sheet sh = wb.createSheet("Summary");
        int passed = 0;
        for (ReportCollector.TestResult r : results) {
            if ("PASS".equals(r.overall())) {
                passed++;
            }
        }
        put(sh.createRow(0), 0, "GearMonkey regression report", s.title);
        labelValue(sh, 1, "Generated", LocalDateTime.now().format(STAMP));
        labelValue(sh, 2, "Test cases", results.size() + "  |  passed: " + passed
                + "  |  failed: " + (results.size() - passed));

        String[] headers = {"Test case", "Name", "Result", "Flow", "Tables OK", "Customer ID", "Mobile", "Loan ID",
            "Last completed stage", "Failure", "Started", "Duration (s)"};
        Row h = sh.createRow(4);
        for (int i = 0; i < headers.length; i++) {
            put(h, i, headers[i], s.header);
        }
        int rowNo = 5;
        for (ReportCollector.TestResult r : results) {
            Row row = sh.createRow(rowNo++);
            int ok = 0;
            for (DbChecks.TableCheck c : r.checks) {
                String st = c.status();
                if ("PASS".equals(st) || "OPTIONAL".equals(st)) {
                    ok++;
                }
            }
            String overall = r.overall();
            long seconds = Duration.between(r.start, r.end == null ? LocalDateTime.now() : r.end).getSeconds();
            put(row, 0, r.id, null);
            put(row, 1, r.name, null);
            put(row, 2, overall, statusStyle(s, overall));
            put(row, 3, r.flowStatus, statusStyle(s, r.flowStatus));
            put(row, 4, ok + " / " + r.checks.size(), null);
            put(row, 5, r.customerId, null);
            put(row, 6, r.mobile, null);
            put(row, 7, r.loanId, null);
            put(row, 8, r.lastStage(), null);
            put(row, 9, failureText(r), null);
            put(row, 10, r.start.format(STAMP), null);
            put(row, 11, String.valueOf(seconds), null);
        }
        int[] widths = {14, 52, 10, 10, 12, 14, 14, 16, 36, 60, 20, 14};
        for (int i = 0; i < widths.length; i++) {
            sh.setColumnWidth(i, widths[i] * 256);
        }
    }

    private static void checksSheet(Workbook wb, Styles s, ReportCollector.TestResult r) {
        Sheet sh = wb.createSheet(uniqueName(wb, r.id + " Checks"));
        int n = 0;
        put(sh.createRow(n++), 0, r.id + " - " + r.name, s.title);
        n = labelValue(sh, n, "Customer ID", r.customerId);
        n = labelValue(sh, n, "Mobile", r.mobile);
        n = labelValue(sh, n, "Loan ID", r.loanId);
        n = labelValue(sh, n, "Flow", r.flowStatus);
        n = labelValue(sh, n, "Failure", failureText(r));
        n++;

        Row stageHeader = sh.createRow(n++);
        put(stageHeader, 0, "Flow stage completed", s.header);
        put(stageHeader, 1, "At", s.header);
        for (String[] stage : r.stages) {
            Row row = sh.createRow(n++);
            put(row, 0, stage[0], null);
            put(row, 1, stage[1], null);
        }
        n++;

        String[] headers = {"#", "Section", "Table", "Key", "Key value", "Rows found", "Result", "Error", "Query"};
        Row h = sh.createRow(n++);
        for (int i = 0; i < headers.length; i++) {
            put(h, i, headers[i], s.header);
        }
        int no = 1;
        for (DbChecks.TableCheck c : r.checks) {
            Row row = sh.createRow(n++);
            put(row, 0, String.valueOf(no++), null);
            put(row, 1, c.section, null);
            put(row, 2, c.table, null);
            put(row, 3, c.keyColumn, null);
            put(row, 4, c.keyValue, null);
            put(row, 5, String.valueOf(c.rows), null);
            put(row, 6, c.status(), statusStyle(s, c.status()));
            put(row, 7, c.error == null ? "" : c.error, null);
            put(row, 8, c.query, null);
        }
        int[] widths = {34, 12, 32, 14, 16, 12, 24, 40, 70};
        for (int i = 0; i < widths.length; i++) {
            sh.setColumnWidth(i, widths[i] * 256);
        }
    }

    // the real rows of every table that has records
    private static void dataSheet(Workbook wb, Styles s, ReportCollector.TestResult r) {
        Sheet sh = wb.createSheet(uniqueName(wb, r.id + " Data"));
        int n = 0;
        for (DbChecks.TableCheck c : r.checks) {
            if (c.data.isEmpty()) {
                continue;
            }
            put(sh.createRow(n++), 0, c.table + "  (" + c.section + ", " + c.keyColumn + " = " + c.keyValue + ")  -  "
                    + c.rows + " row(s), showing " + c.data.size(), s.band);
            Row h = sh.createRow(n++);
            for (int i = 0; i < c.columns.size(); i++) {
                put(h, i, c.columns.get(i), s.header);
            }
            for (List<String> values : c.data) {
                Row row = sh.createRow(n++);
                for (int i = 0; i < values.size(); i++) {
                    put(row, i, values.get(i), null);
                }
            }
            n++;   // an empty row between the tables
        }
        for (int i = 0; i < 30; i++) {
            sh.setColumnWidth(i, 24 * 256);
        }
    }
}