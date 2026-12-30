package com.gearmonkey.pages;

import com.gearmonkey.db.DBQueries;
import com.gearmonkey.utils.Env;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Map;
import java.util.function.BooleanSupplier;

public class RepaymentPage {

    private static final String HOME_URL = Env.get("HOME_URL");

    private Page page;   // the customer's tab (it can become a new tab when the receipt opens in one)

    // page: the customer's GearMonkey tab, on the home page after Check Status
    public RepaymentPage(Page page) {
        this.page = page;
    }

    // ---------- whole stage ----------
    // optional: $env:UPI_ID, $env:KOTAK_CALLBACK_URL, $env:KOTAK_PAYLOAD_FILE

    public void payInstallment(long customerId) throws Exception {
        try {
            openRepayment();
            confirmInstallmentAmount();
            payWithUpi();
            hitKotakCallback(customerId);
            waitForReceipt();
        } catch (RuntimeException e) {
            System.out.println("REPAY FAILED: " + firstLine(e));
            if (page != null && !page.isClosed()) {
                System.out.println("REPAY URL: " + page.url());
                System.out.println("REPAY PAGE TEXT: " + bodyText(300));
                screenshot("target/repay-failure.png");
            }
            throw e;
        }
    }

    // ---------- helpers ----------

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? fallback : value;
    }

    private static String firstLine(Exception e) {
        // Playwright messages start with "Error {": the real text is on the "message=" line
        for (String line : String.valueOf(e.getMessage()).split("\n")) {
            String t = line.trim();
            if (t.startsWith("message=")) {
                return t;
            }
        }
        return String.valueOf(e.getMessage()).split("\n")[0];
    }

    private static void step(String text) {
        System.out.println("REPAY STEP: " + text);
    }

    private String bodyText(int max) {
        try {
            String body = page.locator("body").innerText().replaceAll("\\s+", " ").trim();
            return body.substring(0, Math.min(body.length(), max));
        } catch (RuntimeException e) {
            return "(page text unavailable)";
        }
    }

    private String title() {
        try {
            return page.title();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private void screenshot(String path) {
        try {
            page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get(path)).setFullPage(true));
        } catch (RuntimeException ignored) { }
    }

    private static void waitVisible(Locator l, int timeoutMs) {
        l.waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.VISIBLE).setTimeout(timeoutMs));
    }

    private static void click(Locator l) {
        try {
            l.first().click(new Locator.ClickOptions().setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("Normal click failed (" + firstLine(e) + "), using a script click");
            l.first().evaluate("el => el.click()");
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
            page.waitForTimeout(500);
        }
        return false;
    }

    // ---------- 1. home page: Repayment ----------

    private void openRepayment() {
        step("home page: click Repayment");
        System.out.println("REPAY: customer page: " + page.url() + " | " + bodyText(120));

        boolean found = waitUntil(() -> page.locator("#repayDues").count() > 0, 45000);
        if (!found && !page.url().contains("CustomerAccountSummary")) {
            System.out.println("REPAY: the Repayment option is not on this page, opening the home page");
            page.navigate(HOME_URL);
            found = waitUntil(() -> page.locator("#repayDues").count() > 0, 45000);
        }
        if (!found) {
            screenshot("target/repay-no-home.png");
            throw new IllegalStateException("The Repayment option (#repayDues) did not appear on " + page.url());
        }
        Locator repay = page.locator("#repayDues").first();
        repay.scrollIntoViewIfNeeded();
        waitVisible(repay, 30000);
        page.waitForTimeout(1500);
        click(repay);
        System.out.println("REPAY: Repayment clicked");

        if (!waitUntil(() -> page.url().contains("GetPaymentDueDetails"), 60000)) {
            screenshot("target/repay-no-due-details.png");
            throw new IllegalStateException("The payment due details page did not open. URL: " + page.url());
        }
        page.waitForTimeout(2000);
        System.out.println("REPAY: payment due details page open. URL: " + page.url());
    }

    // ---------- 2. Pay installment Amount, Confirm Amount ----------

    private void confirmInstallmentAmount() {
        step("Pay installment Amount, then Confirm Amount");
        Locator card = page.locator("div.selectable-card[data-amount-due-type='MONTHLYPAYMENT']").first();
        waitVisible(card, 30000);
        System.out.println("REPAY: installment amount: " + card.getAttribute("data-amount"));
        card.scrollIntoViewIfNeeded();
        click(card);
        page.waitForTimeout(1000);
        boolean selected = Boolean.TRUE.equals(card.evaluate("el => el.classList.contains('selected')"));
        if (!selected) {
            System.out.println("REPAY: the installment card is not marked selected, clicking it again");
            click(card);
            page.waitForTimeout(1000);
            selected = Boolean.TRUE.equals(card.evaluate("el => el.classList.contains('selected')"));
        }
        System.out.println("REPAY: Pay installment Amount selected=" + selected);

        Locator confirm = page.locator("#payAmountBtn:visible").first();
        waitVisible(confirm, 30000);
        screenshot("target/repay-confirm-amount.png");
        click(confirm);
        System.out.println("REPAY: Confirm Amount clicked");

        if (!waitUntil(() -> page.url().contains("RepaymentAmountMethods"), 60000)) {
            screenshot("target/repay-no-methods.png");
            throw new IllegalStateException("The payment methods page did not open. URL: " + page.url());
        }
        page.waitForTimeout(2000);
        System.out.println("REPAY: payment methods page open");
    }

    // ---------- 3. Pay using UPI Id, Verify and Pay ----------

    private void payWithUpi() {
        step("Pay using UPI Id, then Verify and Pay");
        String upiId = env("UPI_ID", "qa.test@okhdfcbank");
        Locator upi = page.locator("#UpiId:visible").first();
        upi.scrollIntoViewIfNeeded();
        waitVisible(upi, 60000);
        try {
            upi.fill(upiId, new Locator.FillOptions().setTimeout(5000));
        } catch (PlaywrightException e) {
            System.out.println("REPAY: the UPI field is read-only, clicking Edit first");
            click(page.locator("#editUpiID:visible"));
            page.waitForTimeout(500);
            upi.fill(upiId);
        }
        System.out.println("REPAY: UPI id entered: " + upi.inputValue());

        Locator verify = page.locator("#verifyAndPayBtn:visible").first();
        verify.scrollIntoViewIfNeeded();
        waitVisible(verify, 30000);
        page.waitForTimeout(1000);
        screenshot("target/repay-upi.png");
        click(verify);
        System.out.println("REPAY: Verify and Pay clicked");

        page.waitForTimeout(4000);
        try {
            String error = page.locator("#errorMessage").first().innerText().trim();
            if (!error.isEmpty()) {
                System.out.println("WARNING: the page shows an error message: " + error);
            }
        } catch (RuntimeException ignored) { }
        System.out.println("REPAY: polling page: " + page.url() + " | " + bodyText(120));
    }

    // ---------- 4. Kotak collect callback (the payload comes from a file) ----------

    private static String pick(Map<String, String> row, String... names) {
        for (String name : names) {
            String value = row.get(name);
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private Map<String, String> waitForKotakRow(long customerId) throws Exception {
        long end = System.currentTimeMillis() + 90000;
        while (System.currentTimeMillis() < end) {
            Map<String, String> row = DBQueries.getLatestKotakPaymentTransaction(customerId);
            if (row != null && pick(row, "kotaktranscationid", "kotaktransactionid") != null) {
                return row;
            }
            page.waitForTimeout(2000);
        }
        throw new IllegalStateException("No KotakPaymentTransaction row (with kotakTranscationID) for customer "
                + customerId + " within 90s (did Verify and Pay create the payment request?)");
    }

    // sets transactionid, transactionreferencenumber and amount by their key, whatever the file has there
    private String buildPayloadByKeys(String transactionId, String reference, String amount) throws Exception {
        Path file = Paths.get(env("KOTAK_PAYLOAD_FILE", "src/test/resources/payloads/kotak-collect-callback.json"));
        if (!Files.exists(file)) {
            throw new IllegalStateException("The payload file was not found: " + file.toAbsolutePath());
        }
        String json = Files.readString(file, StandardCharsets.UTF_8).replace("\uFEFF", "");
        String cleanAmount = new BigDecimal(amount).stripTrailingZeros().toPlainString();
        json = setJsonValue(json, "transactionid", "\"" + transactionId + "\"");
        json = setJsonValue(json, "transactionreferencenumber", "\"" + reference + "\"");
        json = setJsonValue(json, "amount", cleanAmount);
        return json;
    }

    // replaces the value of one key: a quoted text, a number, null, {} or a {{marker}}
    private static String setJsonValue(String json, String key, String jsonValue) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                "(\"" + java.util.regex.Pattern.quote(key) + "\"\\s*:\\s*)"
                + "(\"[^\"]*\"|\\{\\s*\\}|\\{\\{[^}]*\\}\\}|[^,}\\s]+)",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.regex.Matcher m = p.matcher(json);
        if (!m.find()) {
            throw new IllegalStateException("The payload file has no \"" + key + "\" field");
        }
        return m.replaceFirst(java.util.regex.Matcher.quoteReplacement(m.group(1) + jsonValue));
    }

    // (old version, no longer used)
    private String buildPayload(String transactionId, String reference, String amount) throws Exception {
        Path file = Paths.get(env("KOTAK_PAYLOAD_FILE", "src/test/resources/payloads/kotak-collect-callback.json"));
        if (!Files.exists(file)) {
            throw new IllegalStateException("The payload file was not found: " + file.toAbsolutePath());
        }
        String template = Files.readString(file, StandardCharsets.UTF_8).replace("\uFEFF", "");
        String cleanAmount = new BigDecimal(amount).stripTrailingZeros().toPlainString();
        String payload = template
                .replace("{{kotakTranscationID}}", transactionId)
                .replace("{{TransactionReferenceNumber}}", reference)
                .replace("{{Amount}}", cleanAmount);
        if (payload.contains("{{")) {
            throw new IllegalStateException("The payload still has an unreplaced {{...}} marker: " + payload);
        }
        return payload;
    }

    private void hitKotakCallback(long customerId) throws Exception {
        step("Kotak collect callback for customer " + customerId);
        Map<String, String> row = waitForKotakRow(customerId);
        System.out.println("KOTAK: KotakPaymentTransaction columns: " + row.keySet());

        String transactionId = pick(row, "kotaktranscationid", "kotaktransactionid");
        String reference = pick(row, "transactionreferencenumber");
        String amount = pick(row, "amount");
        System.out.println("KOTAK: kotakTranscationID=" + transactionId + " | TransactionReferenceNumber="
                + reference + " | Amount=" + amount);
        if (reference == null || amount == null) {
            throw new IllegalStateException("The Kotak row has no TransactionReferenceNumber / Amount yet: " + row);
        }

        String payload = buildPayloadByKeys(transactionId, reference, amount);
        String url = Env.get("KOTAK_CALLBACK_URL");
        System.out.println("KOTAK: POST " + url);
        System.out.println("KOTAK: payload: " + payload.replaceAll("\\s+", " "));

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        System.out.println("KOTAK: response status " + response.statusCode() + " | body: " + response.body());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("The Kotak callback returned " + response.statusCode()
                    + " (expected 200): " + response.body());
        }
        System.out.println("KOTAK: callback accepted (status 200)");
        Map<String, String> after = DBQueries.getLatestKotakPaymentTransaction(customerId);
        System.out.println("KOTAK: the transaction row now: status=" + (after == null ? "?" : after.get("status")) + " | response=" + (after == null ? "?" : after.get("response")));
    }

    // ---------- 5. transaction receipt ----------

    private Page receiptPage() {
        for (Page p : page.context().pages()) {
            try {
                if (p.isClosed()) {
                    continue;
                }
                if (p.url().toLowerCase().contains("receipt") || p.title().toLowerCase().contains("receipt")) {
                    return p;
                }
            } catch (RuntimeException ignored) { }
        }
        return null;
    }

    private void waitForReceipt() {
        step("wait for the transaction receipt");
        long start = System.currentTimeMillis();
        long lastPrint = 0;
        while (System.currentTimeMillis() - start < 120000) {
            Page found = receiptPage();
            if (found != null) {
                page = found;
                page.waitForTimeout(2000);
                System.out.println("REPAY: the transaction receipt is displayed (after "
                        + (System.currentTimeMillis() - start) / 1000 + "s). URL: " + page.url());
                System.out.println("REPAY: title: " + title());
                System.out.println("REPAY: receipt text: " + bodyText(400));
                screenshot("target/transaction-receipt.png");
                return;
            }
            if (System.currentTimeMillis() - lastPrint > 15000) {
                lastPrint = System.currentTimeMillis();
                System.out.println("REPAY +" + (System.currentTimeMillis() - start) / 1000 + "s | " + page.url()
                        + " | " + bodyText(100));
            }
            page.waitForTimeout(1000);
        }
        screenshot("target/repay-no-receipt.png");
        throw new IllegalStateException("The transaction receipt did not appear within 120s after the callback "
                + "(still on " + page.url() + ")");
    }
}