package com.gearmonkey.pages;

import com.gearmonkey.db.OtpDb;
import com.gearmonkey.db.OtpDecryptor;
import com.gearmonkey.utils.Mask;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.function.BooleanSupplier;

public class CustomerSession {

    private static boolean waitUntil(Page p, BooleanSupplier condition, int timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            try {
                if (condition.getAsBoolean()) {
                    return true;
                }
            } catch (PlaywrightException ignored) { }
            p.waitForTimeout(500);
        }
        return false;
    }

    private static String bodyText(Page p, int max) {
        try {
            String body = p.locator("body").innerText().replaceAll("\\s+", " ").trim();
            return body.substring(0, Math.min(body.length(), max));
        } catch (RuntimeException e) {
            return "(page text unavailable)";
        }
    }

    private static void screenshot(Page p, String path) {
        try {
            p.screenshot(new Page.ScreenshotOptions().setPath(Paths.get(path)));
        } catch (RuntimeException ignored) { }
    }

    // logs the customer out (other tabs closed, session cookies cleared) and logs in again
    // with the same mobile number; the OTP is the newest row of vbtlog, newer than the one before this login
    public static Page logoutAndRelogin(Page customerPage, String mobile, String loginUrl) throws Exception {
        return login(logout(customerPage), mobile, loginUrl);
    }

    // only the logout (testcase3 does back-office work before logging in again); returns the blank page
    public static Page logout(Page customerPage) {
        BrowserContext context = customerPage.context();

        // let the application finish what it is doing after the last click
        customerPage.waitForTimeout(3000);

        System.out.println("SESSION STEP: logout");
        for (Page p : new ArrayList<>(context.pages())) {
            if (p != customerPage && !p.isClosed()) {
                try {
                    p.close();
                } catch (RuntimeException ignored) { }
            }
        }
        Page page = customerPage.isClosed() ? context.newPage() : customerPage;
        try {
            page.navigate("about:blank");
        } catch (RuntimeException ignored) { }
        context.clearCookies();
        System.out.println("SESSION: logged out (other tabs closed, session cookies cleared)");
        return page;
    }

    public static Page login(Page page, String mobile, String loginUrl) throws Exception {
        System.out.println("SESSION STEP: log in again with " + Mask.last4(mobile));
        Timestamp baseline = OtpDb.getLatestInsertedDate(mobile);   // newest OTP row before this login

        LoginPage login = new LoginPage(page);
        login.open(loginUrl);
        boolean formShown = waitUntil(page, () -> page.locator("input[type='tel']").count() > 0
                || page.locator("#english-language").count() > 0, 30000);
        if (!formShown) {
            System.out.println("SESSION: the login form is not shown. URL: " + page.url()
                    + " | " + bodyText(page, 300));
            screenshot(page, "target/session-no-login-form.png");
            throw new IllegalStateException("The login form did not appear after the logout");
        }
        if (waitUntil(page, () -> page.locator("#english-language").isVisible(), 8000)) {
            login.selectEnglish();
        } else {
            System.out.println("SESSION: no language popup this time");
        }
        login.acceptCookies();
        login.enterMobileNumber(mobile);
        login.acceptTerms();
        login.clickProceed();

        OtpPage otpPage = new OtpPage(page);
        otpPage.waitForOtpScreen();
        String encrypted = OtpDb.getEncryptedCodeNewerThan(mobile, baseline, 40);
        String otp = OtpDecryptor.decrypt(encrypted);
        System.out.println("SESSION: OTP read from the database (newest row, after " + baseline + ")");
        otpPage.enterOtp(otp);
        otpPage.clickConfirm();

        waitUntil(page, () -> !page.url().contains("ConfirmOTPScreen"), 30000);
        page.waitForTimeout(3000);
        System.out.println("SESSION: logged in again. URL: " + page.url());
        System.out.println("SESSION PAGE TEXT: " + bodyText(page, 300));
        screenshot(page, "target/session-after-relogin.png");
        return page;
    }
}