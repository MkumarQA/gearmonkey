package com.gearmonkey.notify;

import java.util.LinkedHashSet;
import java.util.Set;

import org.testng.ISuite;
import org.testng.ISuiteResult;
import org.testng.ITestContext;
import org.testng.ITestResult;

/**
 * Turns TestNG results into a RunResult and hands it to SlackNotifier.
 * Lives in src/test because TestNG is a test-scoped dependency.
 * Called from ReportListener; never throws.
 */
public final class SlackTestNgBridge {

    private SlackTestNgBridge() {
    }

    public static void onStart() {
        SlackNotifier.start();
    }

    /** For an ISuiteListener: onFinish(ISuite suite). */
    public static void onFinish(ISuite suite) {
        try {
            RunResult r = new RunResult();
            r.suiteName = suite.getName();
            Set<String> names = new LinkedHashSet<>();
            for (ISuiteResult sr : suite.getResults().values()) {
                add(r, names, sr.getTestContext());
            }
            r.testNames.addAll(names);
            SlackNotifier.notifyRun(r);
        } catch (Throwable t) {
            System.out.println("SLACK WARNING: could not read TestNG results: " + t.getMessage());
        }
    }

    /** For an ITestListener: onFinish(ITestContext context). */
    public static void onFinish(ITestContext context) {
        try {
            RunResult r = new RunResult();
            r.suiteName = context.getSuite() != null ? context.getSuite().getName() : context.getName();
            Set<String> names = new LinkedHashSet<>();
            add(r, names, context);
            r.testNames.addAll(names);
            SlackNotifier.notifyRun(r);
        } catch (Throwable t) {
            System.out.println("SLACK WARNING: could not read TestNG results: " + t.getMessage());
        }
    }

    private static void add(RunResult r, Set<String> names, ITestContext ctx) {
        for (ITestResult t : ctx.getPassedTests().getAllResults()) {
            r.passed++;
            names.add(name(t));
        }
        for (ITestResult t : ctx.getFailedTests().getAllResults()) {
            r.failed++;
            names.add(name(t));
            firstFailure(r, t);
        }
        for (ITestResult t : ctx.getSkippedTests().getAllResults()) {
            r.skipped++;
            names.add(name(t));
        }
        for (ITestResult t : ctx.getFailedConfigurations().getAllResults()) {
            r.configFailure = true;
            firstFailure(r, t);
        }
    }

    private static void firstFailure(RunResult r, ITestResult t) {
        if (r.firstFailureTest != null) return;
        r.firstFailureTest = name(t);
        Throwable e = t.getThrowable();
        if (e != null) {
            r.firstFailureMessage = e.getClass().getSimpleName()
                    + (e.getMessage() != null ? ": " + e.getMessage().strip() : "");
        }
    }

    private static String name(ITestResult t) {
        return t.getTestClass().getRealClass().getSimpleName() + "." + t.getMethod().getMethodName();
    }
}
