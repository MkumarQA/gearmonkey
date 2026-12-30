package tests;

import com.gearmonkey.notify.SlackTestNgBridge;
import com.gearmonkey.report.ExcelReport;
import org.testng.ISuite;
import org.testng.ISuiteListener;

// writes the Excel report when the regression suite has finished
public class ReportListener implements ISuiteListener {

    @Override
    public void onStart(ISuite suite) {
        SlackTestNgBridge.onStart();
    }

    @Override
    public void onFinish(ISuite suite) {
        ExcelReport.writeAll();
        SlackTestNgBridge.onFinish(suite);
    }
}