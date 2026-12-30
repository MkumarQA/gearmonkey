package com.gearmonkey.report;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// collects the results of the test cases of one regression run (the Excel report is built from this)
public class ReportCollector {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static class TestResult {
        public final String id;
        public final String name;
        public String customerId = "";
        public String mobile = "";
        public String loanId = "";
        public String flowStatus = "RUNNING";   // PASS or FAIL
        public String error = "";
        public final LocalDateTime start = LocalDateTime.now();
        public LocalDateTime end;
        public final List<String[]> stages = new CopyOnWriteArrayList<>();   // {stage, time}
        public final List<DbChecks.TableCheck> checks = new ArrayList<>();

        public TestResult(String id, String name) {
            this.id = id;
            this.name = name;
        }

        // call after every completed stage of the flow
        public void stage(String stageName) {
            stages.add(new String[] {stageName, LocalDateTime.now().format(TIME)});
            System.out.println("REPORT: stage done - " + stageName + " [" + id + "]");
        }

        public int failedChecks() {
            int n = 0;
            for (DbChecks.TableCheck c : checks) {
                String s = c.status();
                if (DbChecks.TableCheck.NOT_INSERTED.equals(s) || "ERROR".equals(s)) {
                    n++;
                }
            }
            return n;
        }

        // PASS only when the flow passed and every required table has its record(s)
        public String overall() {
            return "PASS".equals(flowStatus) && failedChecks() == 0 ? "PASS" : "No record";
        }

        public String lastStage() {
            return stages.isEmpty() ? "(none)" : stages.get(stages.size() - 1)[0];
        }
    }

    private static final List<TestResult> RESULTS = new CopyOnWriteArrayList<>();
    private static boolean hookRegistered = false;

    public static synchronized TestResult start(String id, String name) {
        TestResult r = new TestResult(id, name);
        RESULTS.add(r);
        if (!hookRegistered) {
            hookRegistered = true;
            // fallback: the report is also written when the JVM ends, in case the suite listener was not called
            Runtime.getRuntime().addShutdownHook(new Thread(ExcelReport::writeAll));
        }
        return r;
    }

    public static List<TestResult> all() {
        return RESULTS;
    }
}