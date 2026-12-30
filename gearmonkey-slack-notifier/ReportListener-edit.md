# ReportListener.java: the only edit to existing code

Add **two lines** to `src/test/java/ReportListener.java`. Nothing else changes.

## 1. Import (top of the file)

```java
import com.gearmonkey.notify.SlackTestNgBridge;
```

## 2a. If ReportListener implements `ISuiteListener`

```java
@Override
public void onStart(ISuite suite) {
    SlackTestNgBridge.onStart();          // <-- add as the FIRST line
    // ... existing code unchanged ...
}

@Override
public void onFinish(ISuite suite) {
    // ... existing code that writes the Excel report, unchanged ...
    SlackTestNgBridge.onFinish(suite);    // <-- add as the LAST line
}
```

## 2b. If ReportListener implements `ITestListener` instead

```java
@Override
public void onStart(ITestContext context) {
    SlackTestNgBridge.onStart();          // <-- FIRST line
    // ... existing code ...
}

@Override
public void onFinish(ITestContext context) {
    // ... existing code that writes the Excel report ...
    SlackTestNgBridge.onFinish(context);  // <-- LAST line
}
```

If the class has neither `onStart` method, add it with just the one line inside.
If it isn't called at all, `SlackNotifier` falls back to the JVM start time, so the
video and screenshot filters still work. Only the stage, DB-check and customer lines
from the log are then missing from the message.

Both calls catch every exception and return quickly when `SLACK_ENABLED` is not `true`,
so the test result and console output stay exactly as they are today.
