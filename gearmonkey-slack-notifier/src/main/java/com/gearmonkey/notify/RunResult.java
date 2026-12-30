package com.gearmonkey.notify;

import java.util.ArrayList;
import java.util.List;

/** Plain result of one suite run, filled from TestNG by SlackTestNgBridge. */
public final class RunResult {

    public String suiteName = "";
    public final List<String> testNames = new ArrayList<>();
    public int passed;
    public int failed;
    public int skipped;
    /** First failure: "Class.method" and its exception message (may be null). */
    public String firstFailureTest;
    public String firstFailureMessage;

    /** True when a @Before/@After configuration method failed (tests are then usually skipped). */
    public boolean configFailure;

    public boolean isFailure() {
        return failed > 0 || configFailure;
    }
}
