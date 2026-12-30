package tests;

import com.gearmonkey.db.DBQueries;
import com.gearmonkey.pages.CustomerSession;
import com.gearmonkey.db.DBValidation;
import com.gearmonkey.db.OtpDb;
import com.gearmonkey.db.TestDataDb;
import com.gearmonkey.factory.RecordedSession;
import com.gearmonkey.pages.AccountCreationPage;
import com.gearmonkey.pages.CibilPage;
import com.gearmonkey.pages.DocumentDetailsPage;
import com.gearmonkey.pages.EbvPage;
import com.gearmonkey.pages.EsignPage;
import com.gearmonkey.pages.LoginPage;
import com.gearmonkey.pages.MandateCheckStatus;
import com.gearmonkey.pages.OpensQueue;
import com.gearmonkey.pages.OtpPage;
import com.gearmonkey.pages.PersonalDetailsPage;
import com.gearmonkey.pages.ProductSelectionPage;
import com.gearmonkey.pages.RazorpayMandate;
import com.gearmonkey.pages.RepaymentPage;
import com.gearmonkey.pages.VcipAudit;
import com.gearmonkey.pages.VerificationQueue;
import com.gearmonkey.pages.VideoKyc;
import com.gearmonkey.report.DbChecks;
import com.gearmonkey.report.ReportCollector;
import com.gearmonkey.utils.Env;
import com.gearmonkey.utils.Mask;
import com.microsoft.playwright.Page;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import org.testng.annotations.Listeners;
import org.testng.annotations.Test;

@Listeners(ReportListener.class)
public class LoginTest {

    private static final String LOGIN_URL = Env.get("BASE_URL");

    // Pin that auto-fetches state and city (override with $env:PINCODE); used for both addresses
    private static final String PINCODE = System.getenv("PINCODE") != null
            ? System.getenv("PINCODE") : "500081";

    // HDFC IFSC used for the salary account (override with $env:HDFC_IFSC)
    private static final String IFSC = System.getenv("HDFC_IFSC") != null
            ? System.getenv("HDFC_IFSC") : "HDFC0000001";

    // tables that are NOT required to have a record (reported as OPTIONAL when empty)
    private static final Set<String> OPTIONAL_TABLES = Set.of();

    // testcase4 runs the test cases in parallel, but they share one Lendez / admin account:
    // only one of them does back-office work (Video KYC, Verify Now, VCIP, Opens) at a time
    private static final ReentrantLock BACK_OFFICE = new ReentrantLock();

    private interface Turn extends AutoCloseable {
        @Override
        void close();
    }

    private static Turn backOfficeTurn(Page waiting) {
        boolean told = false;
        while (!BACK_OFFICE.tryLock()) {
            if (!told) {
                System.out.println("BACK OFFICE: another test case is using Lendez, waiting");
                told = true;
            }
            waiting.waitForTimeout(2000);
        }
        return BACK_OFFICE::unlock;
    }

    // 10-digit number starting with 6-9
    private static String randomMobileNumber() {
        Random r = new Random();
        StringBuilder sb = new StringBuilder().append(6 + r.nextInt(4));
        for (int i = 0; i < 9; i++) {
            sb.append(r.nextInt(10));
        }
        return sb.toString();
    }

    private static String pickNumber() {
        String fixed = System.getenv("TEST_MOBILE");
        return (fixed != null && !fixed.isBlank()) ? fixed : randomMobileNumber();
    }

    private static String safeBodyText(Page page) {
        try {
            String body = page.locator("body").innerText().replaceAll("\\s+", " ").trim();
            return body.substring(0, Math.min(body.length(), 400));
        } catch (RuntimeException e) {
            return "(page text unavailable)";
        }
    }

    // closes the Lendez admin browser window (all its tabs)
    private static void closeLendez(VcipAudit vcip) {
        try {
            if (vcip.context() != null) {
                vcip.context().close();
                System.out.println("LENDEZ: the Lendez admin window is closed");
            }
        } catch (RuntimeException e) {
            System.out.println("LENDEZ: could not close the Lendez admin window: " + e.getMessage());
        }
    }

    @Test(description = "testcase1: bank statements path")
    public void testcase1() throws Exception {
        runFlow("testcase1", "FlexPay origination (bank statements path) + DB checks", false, false);
    }

    @Test(description = "testcase2: paperless EBV path")
    public void testcase2() throws Exception {
        runFlow("testcase2", "FlexPay origination (paperless EBV path) + DB checks", true, false);
    }

    @Test(description = "testcase3: Verify Now before Video KYC")
    public void testcase3() throws Exception {
        runFlow("testcase3", "FlexPay origination (Verify Now before Video KYC) + DB checks", false, true);
    }

    // verifyFirst (testcase3): documents, logout, Verify Now, CKYC update, login, product, MITC, Video KYC
    private void runFlow(String name, String title, boolean paperless, boolean verifyFirst) throws Exception {

        ReportCollector.TestResult tc = ReportCollector.start(name, title);

        Page page = RecordedSession.start();   // customer browser, recorded on video
        long customerId = 0;

        try {
            // 1. Login page
            LoginPage loginPage = new LoginPage(page);
            loginPage.open(LOGIN_URL);
            loginPage.selectEnglish();
            loginPage.acceptCookies();

            String number = pickNumber();
            tc.mobile = number;
            System.out.println("Using number: " + Mask.last4(number));

            loginPage.enterMobileNumber(number);
            loginPage.acceptTerms();
            loginPage.clickProceed();

            // 2. OTP
            OtpPage otpPage = new OtpPage(page);
            otpPage.waitForOtpScreen();
            String otp = OtpDb.getOtp(number);
            otpPage.enterOtp(otp);
            otpPage.clickConfirm();

            page.waitForURL(url -> url.contains("AccountCreation"),
                    new Page.WaitForURLOptions().setTimeout(30000));

            // 3. ML model + CIBIL data for this customer
            customerId = TestDataDb.insertAll(number);
            tc.customerId = String.valueOf(customerId);
            tc.stage("Login, OTP and test data");

            // 4. Account creation form
            AccountCreationPage form = new AccountCreationPage(page);
            form.waitForPage();
            form.enterNames(AccountCreationPage.randomFirstName(), AccountCreationPage.randomLastName());
            form.enterDob("01051996");
            form.enterEmail(AccountCreationPage.randomEmail());
            form.enterPan(AccountCreationPage.randomPan());
            form.enterAddress("12 Test Street", "Qa Colony");
            form.enterPinCodeAndWaitForCityState(PINCODE);
            form.enterServiceInformation("Test Service Center", "Honda", "Activa",
                    "2020", AccountCreationPage.randomVehicleNumber(), "50000");
            form.enterAdditionalInformation("50000", "50000");
            form.tickConsents();
            form.clickCheckEligibility();
            form.waitForCibilPage();
            tc.stage("Account creation");

            // 5. CIBIL
            new CibilPage(page).waitForResultAndProceed();
            tc.stage("CIBIL");

            // 6. Personal details
            PersonalDetailsPage details = new PersonalDetailsPage(page);
            details.waitForPage();
            details.enterEmployer("Infosys");
            details.selectSalaryDate("5");
            details.enterJoiningDate("01062025");
            details.enterEmployerAddress("45 Business Park Road", "Phase 2 Madhapur");
            details.enterEmployerPinAndWait(PINCODE);
            details.enterBankDetails(PersonalDetailsPage.randomAccountNumber(), IFSC);
            details.enterEmergencyContact(PersonalDetailsPage.randomContactName(), "Father");
            details.submit();
            details.waitForNextPage();
            tc.stage("Personal details");

            // 7. Documents: testcase2 tries the paperless EBV first
            DocumentDetailsPage docs = new DocumentDetailsPage(page);
            docs.waitForPage();

            boolean ebvPassed = paperless && new EbvPage(page).completePaperless(customerId, number, LOGIN_URL);
            Page esignStart;

            if (ebvPassed) {
                if (!DBValidation.isCanariFiStatus80(customerId)) {
                    throw new IllegalStateException(
                            "CanariFi status is not 80 for customer " + customerId);
                }
                tc.stage("Paperless EBV");

                EsignPage terms = new EsignPage(page);
                new ProductSelectionPage(page).confirmLoanAmount();
                tc.stage("Product selection");

                // before Proceed on the terms page, otherwise the site asks for the CKYC OTP
                DBQueries.simulateCkycForPan(customerId);
                tc.stage("CKYC update");

                terms.acceptTerms();
                tc.stage("MITC");

                try (Turn turn = backOfficeTurn(page)) {
                    esignStart = VideoKyc.complete(page, customerId, true);
                }
                tc.stage("Video KYC (extended)");
            } else if (verifyFirst) {
                docs.chooseUploadBankStatements();
                docs.uploadPhoto();
                docs.uploadPanCard();
                docs.uploadBankStatement();
                docs.uploadProofOfIncome();
                docs.uploadProofOfAddress();
                DBQueries.verifyCustomerRecords(customerId, "CustomerDocument");

                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(Paths.get("target/documents-filled.png")).setFullPage(true));

                docs.clickFinish();
                docs.waitForNextPage();
                tc.stage("Documents");

                page = CustomerSession.logout(page);
                tc.stage("Logout");

                try (Turn turn = backOfficeTurn(page)) {
                    DBQueries.updateVerificationStatusChangeDate(customerId);
                    VerificationQueue.verifyCustomer(page, customerId);
                }
                tc.stage("Verify Now");

                DBQueries.simulateCkycForPan(customerId);
                tc.stage("CKYC update");

                CustomerSession.login(page, number, LOGIN_URL);
                tc.stage("Login again");

                EsignPage terms = new EsignPage(page);
                new ProductSelectionPage(page).confirmLoanAmount();
                tc.stage("Product selection");

                terms.acceptTerms();
                tc.stage("MITC");

                try (Turn turn = backOfficeTurn(page)) {
                    esignStart = VideoKyc.complete(page, customerId, true);
                }
                tc.stage("Video KYC (extended)");
            } else {
                // no reload or navigate: it logs the customer out
                if (paperless && !page.url().contains("DocumentDetails")) {
                    page.goBack();
                    docs.waitForPage();
                }
                docs.chooseUploadBankStatements();
                docs.uploadPhoto();
                docs.uploadPanCard();
                DBQueries.simulateCkycForPan(customerId);
                docs.uploadBankStatement();
                docs.uploadProofOfIncome();
                docs.uploadProofOfAddress();
                DBQueries.verifyCustomerRecords(customerId);

                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(Paths.get("target/documents-filled.png")).setFullPage(true));

                docs.clickFinish();
                docs.waitForNextPage();
                tc.stage("Documents");

                try (Turn turn = backOfficeTurn(page)) {
                    esignStart = VideoKyc.complete(page, customerId);
                }
                tc.stage("Video KYC");

                try (Turn turn = backOfficeTurn(esignStart)) {
                    DBQueries.updateVerificationStatusChangeDate(customerId);
                    VerificationQueue.verifyCustomer(esignStart, customerId);
                }
                tc.stage("Verify Now");
            }

            // 10. e-sign
            Page afterEsign = new EsignPage(esignStart).completeEsign(customerId, number, LOGIN_URL, ebvPassed || verifyFirst);
            tc.stage("E-sign");

            // 11. E-Mandate
            Page afterMandate = new RazorpayMandate(afterEsign).completeMandate(number, LOGIN_URL);
            tc.stage("E-Mandate (Razorpay)");

            try (Turn turn = backOfficeTurn(afterMandate)) {
                // 12. Lendez VCIP audit
                VcipAudit vcip = new VcipAudit(afterMandate);
                vcip.approve(customerId);
                tc.stage("VCIP audit");

                // 13. Lendez Pending Opens queue
                OpensQueue opens = new OpensQueue(vcip.page());
                opens.approve(customerId);
                tc.stage("Opens queue (loan disbursed)");

                // 14. close the Lendez admin window
                closeLendez(vcip);
            }

            // 15. Check Status
            new MandateCheckStatus(afterMandate).checkStatusToPayment();
            tc.stage("Check Status (home page)");

            // 16. repayment
            new RepaymentPage(afterMandate).payInstallment(customerId);
            tc.stage("Repayment (UPI, Kotak callback, receipt)");

            // 17. database checks
            page.waitForTimeout(5000);
            DbChecks.runAll(tc, customerId, OPTIONAL_TABLES);
            int failed = tc.failedChecks();
            tc.stage("Database checks (" + (tc.checks.size() - failed) + " of " + tc.checks.size() + " OK)");
            tc.flowStatus = "PASS";

            System.out.println("REPORT: database checks: " + (tc.checks.size() - failed) + " of "
                    + tc.checks.size() + " tables OK, loan id " + tc.loanId);
            System.out.println("FLOW COMPLETE for customer " + customerId + " (mobile " + Mask.last4(number) + ")");

            if (failed > 0 && "true".equalsIgnoreCase(System.getenv("DB_CHECK_FAIL"))) {
                throw new AssertionError(failed + " table(s) have no record or an error (see the Excel report)");
            }

        } catch (Exception e) {
            tc.flowStatus = "FAIL";
            tc.error = String.valueOf(e.getMessage()).split("\n")[0];
            System.out.println("FAILED [" + name + "] at URL: " + page.url());
            System.out.println("PAGE TEXT: " + safeBodyText(page));
            try {
                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(Paths.get("target/failure.png")).setFullPage(true));
            } catch (RuntimeException ignored) { }
            throw e;
        } finally {
            // a failed run gets the database checks too
            if (customerId > 0 && tc.checks.isEmpty()) {
                try {
                    DbChecks.runAll(tc, customerId, OPTIONAL_TABLES);
                } catch (RuntimeException ignored) { }
            }
            tc.end = LocalDateTime.now();
            RecordedSession.stop();   // closes the browser and saves the videos
        }
    }
}