package com.gearmonkey.pages;

import com.gearmonkey.db.DBQueries;
import com.gearmonkey.db.OtpDb;
import com.gearmonkey.db.OtpDecryptor;
import com.gearmonkey.utils.Mask;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.ConsoleMessage;
import com.microsoft.playwright.Dialog;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.BoundingBox;
import com.microsoft.playwright.options.WaitForSelectorState;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public class EsignPage {

    private final Page customerPage;
    private final BrowserContext context;
    private Page page;   // the page the customer is on right now

    public EsignPage(Page customerPage) {
        this.customerPage = customerPage;
        this.context = customerPage.context();
        this.page = customerPage;
        customerPage.onFrameNavigated(f -> {
            if (f == customerPage.mainFrame()) {
                System.out.println("ESIGN NAVIGATED -> " + f.url());
            }
        });
        context.onPage(p -> {
            System.out.println("ESIGN: a new tab opened");
            p.onFrameNavigated(f -> {
                if (f == p.mainFrame()) {
                    System.out.println("ESIGN NAVIGATED (tab) -> " + f.url());
                }
            });
        });
    }

    // ---------- whole stage ----------
    // optional: $env:ESIGN_STATUS_WAIT_SECONDS (default 600), $env:ESIGN_AFTER_SIGN_SECONDS (default 120)
    // returns the page the customer is on after logging in again
    public Page completeEsign(long customerId, String mobile, String loginUrl) throws Exception {
        return completeEsign(customerId, mobile, loginUrl, false);
    }

    // the most important terms & conditions after product selection (testcase2 does them before Video KYC):
    // stops here, with what the page did, when Proceed leaves the customer on the terms page
    public void acceptTerms() {
        List<String> seen = new ArrayList<>();
        Consumer<Response> responses = r -> {
            String type = r.request().resourceType();
            if (r.url().contains("finextqa") && !r.url().contains("cdn-cgi")
                    && ("document".equals(type) || "xhr".equals(type) || "fetch".equals(type))) {
                seen.add(r.status() + " " + r.request().method() + " " + r.url().split("\\?")[0]);
            }
        };
        Consumer<ConsoleMessage> console = m -> {
            if ("error".equals(m.type())) {
                seen.add("console error: " + m.text());
            }
        };
        // dismissing is what Playwright does without a handler; this one only records the text
        Consumer<Dialog> dialogs = d -> {
            seen.add("dialog (" + d.type() + "): " + d.message());
            d.dismiss();
        };
        customerPage.onResponse(responses);
        customerPage.onConsoleMessage(console);
        customerPage.onDialog(dialogs);
        try {
            termsAndConditionsProceed();
            if (!termsPageLeft()) {
                System.out.println("ESIGN: still on the terms page, scrolling to the bottom and clicking Proceed again");
                customerPage.keyboard().press("End");
                scrollViewerToBottom(customerPage);
                click(customerPage.locator("#ProceedBtn:visible").first());
                if (!termsPageLeft()) {
                    seen.forEach(line -> System.out.println("MITC SEEN: " + line));
                    System.out.println("MITC PAGE END: " + pageEnd(customerPage));
                    screenshot(customerPage, "target/mitc-stuck.png");
                    throw new IllegalStateException(
                            "Proceed on the terms & conditions page did nothing (see the MITC lines above)");
                }
            }
            System.out.println("ESIGN: the terms page was left. URL: " + customerPage.url().split("\\?")[0]);
        } finally {
            customerPage.offResponse(responses);
            customerPage.offConsoleMessage(console);
            customerPage.offDialog(dialogs);
        }
    }

    private boolean termsPageLeft() {
        return waitUntil(() -> !customerPage.url().contains("ShowMITCPreviewPageForPWA")
                || customerPage.locator("#videoKYCbtn").isVisible(), 20000);
    }

    // the last visible text of the page (a required checkbox or a message would be there)
    private static String pageEnd(Page p) {
        try {
            String body = p.locator("body").innerText().replaceAll("\\s+", " ").trim();
            return body.substring(Math.max(0, body.length() - 500))
                    + " | checkboxes: " + p.locator("input[type='checkbox']:visible").count();
        } catch (RuntimeException e) {
            return "(page text unavailable)";
        }
    }

    // productAndTermsDone = true: starts at "Proceed To E-Sign" (steps 1 to 4 are skipped)
    public Page completeEsign(long customerId, String mobile, String loginUrl, boolean productAndTermsDone)
            throws Exception {
        try {
            if (!productAndTermsDone) {
                waitForStatusAndCheck();
                proceedFromStatus();
                new ProductSelectionPage(customerPage).confirmLoanAmount();
                termsAndConditionsProceed();
            }
            proceedToEsign();
            giveConsent();
            agreeAndProceed();
            signOnZoop();

            leaveNsdlPage();
            runUpdateQuery(customerId);
            relogin(mobile, loginUrl);
            return page;
        } catch (RuntimeException e) {
            System.out.println("ESIGN FAILED: " + e.getMessage());
            describePages("failure");
            throw e;
        }
    }

    // ---------- helpers ----------

    private static int envInt(String name, int fallback) {
        String value = System.getenv(name);
        return (value != null && value.matches("\\d+")) ? Integer.parseInt(value) : fallback;
    }

    private static void step(String text) {
        System.out.println("ESIGN STEP: " + text);
    }

    private static String bodyText(Page p, int max) {
        if (p == null || p.isClosed()) {
            return "(page is closed)";
        }
        try {
            String body = p.locator("body").innerText().replaceAll("\\s+", " ").trim();
            return body.substring(0, Math.min(body.length(), max));
        } catch (RuntimeException e) {
            return "(page text unavailable)";
        }
    }

    private static void screenshot(Page p, String path) {
        try {
            if (p != null && !p.isClosed()) {
                p.screenshot(new Page.ScreenshotOptions().setPath(Paths.get(path)));
            }
        } catch (RuntimeException ignored) { }
    }

    private static void waitVisible(Locator l, int timeoutMs) {
        l.waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.VISIBLE).setTimeout(timeoutMs));
    }

    private static void click(Locator l) {
        try {
            l.click(new Locator.ClickOptions().setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("Normal click failed (" + String.valueOf(e.getMessage()).split("\n")[0]
                    + "), using a script click");
            l.evaluate("el => el.click()");
        }
    }

    private void pause(int ms) {
        try {
            if (page != null && !page.isClosed()) {
                page.waitForTimeout(ms);
                return;
            }
            if (!customerPage.isClosed()) {
                customerPage.waitForTimeout(ms);
                return;
            }
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private boolean waitUntil(BooleanSupplier condition, int timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            try {
                if (condition.getAsBoolean()) {
                    return true;
                }
            } catch (PlaywrightException ignored) { }
            pause(500);
        }
        return false;
    }

    private Page findPage(String part) {
        for (Page p : context.pages()) {
            try {
                if (!p.isClosed() && p.url().contains(part)) {
                    return p;
                }
            } catch (RuntimeException ignored) { }
        }
        return null;
    }

    private String openUrls() {
        StringBuilder sb = new StringBuilder();
        for (Page p : context.pages()) {
            try {
                if (!p.isClosed()) {
                    sb.append(p.url()).append("  ;  ");
                }
            } catch (RuntimeException ignored) { }
        }
        return sb.toString();
    }

    // URL, text and a screenshot of every open tab
    private void describePages(String label) {
        int n = 0;
        for (Page p : context.pages()) {
            n++;
            try {
                if (p.isClosed()) {
                    continue;
                }
                System.out.println("ESIGN TAB " + n + " (" + label + "): " + p.url());
                System.out.println("ESIGN TAB " + n + " TEXT: " + bodyText(p, 300));
                screenshot(p, "target/esign-" + label + "-tab" + n + ".png");
            } catch (RuntimeException ignored) { }
        }
    }

    // ---------- 1. documents are being verified: timer, Check Status ----------

    private String timerText() {
        try {
            return page.locator("#timer").first().innerText().replaceAll("\\s+", " ").trim();
        } catch (RuntimeException e) {
            return "";
        }
    }

    // Check Status is "disabled" through pointer-events: none until the timer ends
    private boolean checkStatusEnabled() {
        try {
            Locator link = page.locator("#checkStatus");
            if (link.count() == 0 || !link.first().isVisible()) {
                return false;
            }
            Object enabled = link.first().evaluate("el => getComputedStyle(el).pointerEvents !== 'none'");
            return Boolean.TRUE.equals(enabled);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean stepCloserShown() {
        return bodyText(page, 800).toLowerCase().contains("step closer to your credit");
    }

    private void waitForStatusAndCheck() {
        step("1 - documents are being verified: wait for the timer, then Check Status");
        int maxSeconds = envInt("ESIGN_STATUS_WAIT_SECONDS", 600);
        long start = System.currentTimeMillis();
        long lastPrint = 0;
        int clicks = 0;

        while ((System.currentTimeMillis() - start) / 1000 < maxSeconds) {
            long seconds = (System.currentTimeMillis() - start) / 1000;
            try {
                if (stepCloserShown()) {
                    System.out.println("ESIGN: 'You are 1 step closer to your credit' is displayed (after "
                            + seconds + "s)");
                    return;
                }
                if (System.currentTimeMillis() - lastPrint > 10000) {
                    lastPrint = System.currentTimeMillis();
                    System.out.println("ESIGN +" + seconds + "s | timer: '" + timerText()
                            + "' | Check Status enabled: " + checkStatusEnabled()
                            + " | " + bodyText(page, 90));
                }
                if (checkStatusEnabled()) {
                    clicks++;
                    System.out.println("ESIGN: the timer has ended, clicking Check Status (click " + clicks + ")");
                    click(page.locator("#checkStatus").first());
                    boolean moved = waitUntil(this::stepCloserShown, 20000);
                    if (moved) {
                        System.out.println("ESIGN: verification finished, 'You are 1 step closer' is displayed");
                        return;
                    }
                    System.out.println("ESIGN: still being verified after Check Status, waiting for the next timer");
                }
            } catch (PlaywrightException ignored) { }
            pause(1000);
        }
        screenshot(page, "target/esign-status-timeout.png");
        throw new IllegalStateException("The documents were still being verified after " + maxSeconds
                + "s (was Verify Now completed for this customer? see target\\esign-status-timeout.png)");
    }

    // ---------- 2. Proceed ----------

    private void proceedFromStatus() {
        step("2 - click Proceed on 'You are 1 step closer to your credit'");
        Locator proceed = page.locator("#ProceedBtn:visible").first();
        waitVisible(proceed, 60000);
        pause(1500);
        click(proceed);
        System.out.println("ESIGN: Proceed clicked");
    }

    // ---------- 4. most important terms & conditions ----------

    private void termsAndConditionsProceed() {
        step("4 - most important terms & conditions: Proceed");
        boolean onPage = waitUntil(() -> page.url().contains("ShowMITCPreviewPageForPWA")
                || bodyText(page, 500).toLowerCase().contains("most important terms"), 90000);
        if (!onPage) {
            screenshot(page, "target/esign-no-terms-page.png");
            throw new IllegalStateException("The terms & conditions page did not open. URL: " + page.url());
        }
        System.out.println("ESIGN: terms & conditions page reached. URL: " + page.url());
        Locator proceed = page.locator("#ProceedBtn:visible").first();
        waitVisible(proceed, 60000);
        pause(1500);
        click(proceed);
        System.out.println("ESIGN: Proceed clicked on the terms & conditions page");
    }

    // ---------- 5. Proceed To E-Sign ----------

    private void proceedToEsign() {
        step("5 - Aadhaar linked mobile number: Proceed To E-Sign");
        Locator button = page.locator("#eSignOptionSelected:visible").first();
        try {
            waitVisible(button, 90000);
        } catch (PlaywrightException e) {
            screenshot(page, "target/esign-no-proceed-to-esign.png");
            throw new IllegalStateException("The 'Proceed To E-Sign!' button did not appear. URL: " + page.url()
                    + " | " + bodyText(page, 300));
        }
        waitUntil(button::isEnabled, 30000);
        pause(1500);
        click(button);
        System.out.println("ESIGN: Proceed To E-Sign clicked");
    }

    // ---------- 6. Consent for Authentication ----------

    private void giveConsent() {
        step("6 - consent for authentication: I Agree");
        Locator agree = page.locator("button.eConsentAccept-Done:visible").first();
        try {
            waitVisible(agree, 90000);
        } catch (PlaywrightException e) {
            screenshot(page, "target/esign-no-consent.png");
            throw new IllegalStateException("The consent page did not appear. URL: " + page.url()
                    + " | " + bodyText(page, 300));
        }
        // the page asks to tick the box first, when there is one
        for (Locator box : page.locator("input[type='checkbox']").all()) {
            try {
                if (box.isVisible() && !box.isChecked()) {
                    box.check(new Locator.CheckOptions().setForce(true).setTimeout(3000));
                    System.out.println("ESIGN: consent checkbox ticked");
                }
            } catch (PlaywrightException ignored) { }
        }
        pause(1500);
        click(agree);
        System.out.println("ESIGN: I Agree clicked");
    }

    // ---------- 7. e-Sign agreement ----------

    private void agreeAndProceed() {
        step("7 - e-sign agreement: Agree & Proceed to E-Sign");
        Locator accept = page.locator("button.eAgreementAccept-Proceed:visible").first();
        try {
            waitVisible(accept, 90000);
        } catch (PlaywrightException e) {
            screenshot(page, "target/esign-no-agreement.png");
            throw new IllegalStateException("The e-sign agreement page did not appear. URL: " + page.url()
                    + " | " + bodyText(page, 300));
        }
        pause(2000);
        click(accept);
        System.out.println("ESIGN: Agree & Proceed to E-Sign clicked");
    }

    // ---------- 8. zoop viewer: scroll down, Sign now, Proceed ----------

    private void signOnZoop() {
        step("8 - e-sign viewer: scroll down, Sign now, then Proceed");
        boolean opened = waitUntil(() -> findPage("zoop") != null, 90000);
        if (!opened) {
            describePages("no-zoop-viewer");
            throw new IllegalStateException("The e-sign viewer (zoop) did not open. Open tabs: " + openUrls());
        }
        Page viewer = findPage("zoop");
        page = viewer;
        System.out.println("ESIGN: e-sign viewer opened. URL: " + viewer.url());
        try {
            viewer.waitForLoadState();
        } catch (PlaywrightException ignored) { }
        pause(2000);
        clickSignNowAndProceed(viewer);
    }

    private void scrollViewerToBottom(Page p) {
        // scroll every scrollable container plus the window, then press End as a backup
        for (int i = 0; i < 3; i++) {
            p.evaluate("() => {"
                    + " document.querySelectorAll('*').forEach(e => {"
                    + "   if (e.scrollHeight > e.clientHeight + 20) { e.scrollTop = e.scrollHeight; } });"
                    + " window.scrollTo(0, document.body.scrollHeight); }");
            try {
                p.keyboard().press("End");
            } catch (PlaywrightException ignored) { }
            p.waitForTimeout(700);
        }
    }

    private void clickSignNowAndProceed(Page p) {
        Locator signNow = p.getByRole(AriaRole.BUTTON,
                        new Page.GetByRoleOptions().setName(Pattern.compile("sign now", Pattern.CASE_INSENSITIVE)))
                .or(p.getByText(Pattern.compile("^\\s*sign now\\s*$", Pattern.CASE_INSENSITIVE)))
                .first();
        Locator proceed = p.getByRole(AriaRole.BUTTON,
                        new Page.GetByRoleOptions().setName(Pattern.compile("^\\s*proceed\\s*$", Pattern.CASE_INSENSITIVE)))
                .first();

        for (int attempt = 1; attempt <= 4; attempt++) {
            scrollViewerToBottom(p);
            signNow.waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.VISIBLE).setTimeout(20000));
            signNow.scrollIntoViewIfNeeded();

            // some viewers enable Sign now only after the last page has been reached
            long end = System.currentTimeMillis() + 15000;
            while (!signNow.isEnabled() && System.currentTimeMillis() < end) {
                p.waitForTimeout(500);
            }

            System.out.println("ESIGN: Sign now click attempt " + attempt);
            try {
                signNow.click(new Locator.ClickOptions().setTimeout(10000));   // real click
            } catch (PlaywrightException e) {
                System.out.println("ESIGN: normal click failed, using a real mouse click at the button position");
                BoundingBox b = signNow.boundingBox();
                if (b == null) {
                    System.out.println("ESIGN: Sign now has no position yet, retrying");
                    continue;
                }
                p.mouse().click(b.x + b.width / 2, b.y + b.height / 2);
            }
            System.out.println("ESIGN: Sign now clicked");

            try {
                proceed.waitFor(new Locator.WaitForOptions()
                        .setState(WaitForSelectorState.VISIBLE).setTimeout(10000));
                proceed.click(new Locator.ClickOptions().setTimeout(10000));
                System.out.println("ESIGN: Proceed clicked in the Sign now popup");
                return;
            } catch (PlaywrightException e) {
                System.out.println("ESIGN: popup did not open after attempt " + attempt + ", retrying");
            }
        }
        System.out.println("ESIGN FAILED at URL: " + p.url());
        screenshot(p, "target/esign-sign-now-failed.png");
        throw new IllegalStateException("The Proceed button did not appear in the Sign now popup");
    }

    // ---------- 9. NSDL e-sign portal: kill it and log out ----------

    private void leaveNsdlPage() {
        step("9 - NSDL e-sign portal: wait for it, then kill it and log out");
        int maxSeconds = envInt("ESIGN_AFTER_SIGN_SECONDS", 120);
        boolean opened = waitUntil(() -> findPage("nsdl-esp") != null || findPage("proteantech") != null,
                maxSeconds * 1000);
        if (opened) {
            Page esp = findPage("nsdl-esp") != null ? findPage("nsdl-esp") : findPage("proteantech");
            System.out.println("ESIGN: the NSDL e-sign portal is open: " + esp.url());
            screenshot(esp, "target/esign-nsdl-portal.png");
        } else {
            System.out.println("WARNING: the NSDL e-sign portal did not open within " + maxSeconds
                    + "s. Open tabs: " + openUrls());
            describePages("no-nsdl");
        }

        // kill: close every other tab, blank the main one, drop the session cookies (= logout)
        for (Page p : new ArrayList<>(context.pages())) {
            if (p != customerPage && !p.isClosed()) {
                try {
                    p.close();
                } catch (RuntimeException ignored) { }
            }
        }
        if (!customerPage.isClosed()) {
            try {
                customerPage.navigate("about:blank");
            } catch (RuntimeException ignored) { }
            page = customerPage;
        }
        context.clearCookies();
        System.out.println("ESIGN: the e-sign portal page is closed and the session cookies are cleared (logged out)");
    }

    // ---------- 10. update query ----------

    private void runUpdateQuery(long customerId) throws Exception {
        step("10 - update the e-sign status in the database (customer " + customerId + ")");
        DBQueries.completeEsignInDb(customerId);
    }

    // ---------- 11. log the customer in again ----------

    private String latestEncrypted(String mobile) {
        try {
            return OtpDb.getEncryptedCode(mobile);
        } catch (Exception e) {
            return "";
        }
    }

    // waits until the OTP row of this login shows up (it differs from the one used before)
    private String freshOtp(String mobile, String oldEncrypted) throws Exception {
        long end = System.currentTimeMillis() + 40000;
        String encrypted = oldEncrypted;
        while (System.currentTimeMillis() < end) {
            encrypted = OtpDb.getEncryptedCode(mobile);
            if (encrypted != null && !encrypted.equals(oldEncrypted)) {
                break;
            }
            pause(2000);
        }
        if (encrypted != null && encrypted.equals(oldEncrypted)) {
            System.out.println("WARNING: no new OTP row after 40s, using the latest one");
        }
        String otp = OtpDecryptor.decrypt(encrypted);
        System.out.println("ESIGN: OTP read from the database");
        return otp;
    }

    // the OTP of THIS login: only a row newer than the newest one that existed before the login
    private String freshOtp(String mobile, java.sql.Timestamp baseline) throws Exception {
        String encrypted = OtpDb.getEncryptedCodeNewerThan(mobile, baseline, 40);
        String otp = OtpDecryptor.decrypt(encrypted);
        System.out.println("ESIGN: OTP read from the database (newest row, after " + baseline + ")");
        return otp;
    }

    private void relogin(String mobile, String loginUrl) throws Exception {
        step("11 - log the customer in again (" + Mask.last4(mobile) + ")");
        Page p = customerPage.isClosed() ? context.newPage() : customerPage;
        page = p;

        java.sql.Timestamp baseline = OtpDb.getLatestInsertedDate(mobile);   // newest OTP row before this login

        LoginPage login = new LoginPage(p);
        login.open(loginUrl);
        boolean formShown = waitUntil(() -> p.locator("input[type='tel']").count() > 0
                || p.locator("#english-language").count() > 0, 30000);
        if (!formShown) {
            System.out.println("ESIGN: the login form is not shown (the customer may still be logged in). URL: "
                    + p.url() + " | " + bodyText(p, 300));
            screenshot(p, "target/esign-relogin-no-form.png");
            return;
        }
        if (waitUntil(() -> p.locator("#english-language").isVisible(), 8000)) {
            login.selectEnglish();
        } else {
            System.out.println("ESIGN: no language popup this time");
        }
        login.acceptCookies();
        login.enterMobileNumber(mobile);
        login.acceptTerms();
        login.clickProceed();

        OtpPage otpPage = new OtpPage(p);
        otpPage.waitForOtpScreen();
        String otp = freshOtp(mobile, baseline);
        otpPage.enterOtp(otp);
        otpPage.clickConfirm();

        waitUntil(() -> !p.url().contains("ConfirmOTPScreen"), 30000);
        pause(3000);
        System.out.println("ESIGN: customer logged in again. URL: " + p.url() + " | title: " + p.title());
        System.out.println("ESIGN PAGE TEXT: " + bodyText(p, 300));
        screenshot(p, "target/esign-after-relogin.png");
    }
}