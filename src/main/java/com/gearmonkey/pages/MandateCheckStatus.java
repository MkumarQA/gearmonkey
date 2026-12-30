package com.gearmonkey.pages;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import java.nio.file.Paths;
import java.util.function.BooleanSupplier;

public class MandateCheckStatus {

    private static final String STATUS_PAGE = "MandateCheckStatusPageForPWA";

    // lists the visible controls of the page that opens after Check Status (for the next step)
    private static final String DUMP_CONTROLS = """
            () => {
              const out = [];
              const nodes = document.querySelectorAll('button, a.btn, input, select, textarea, [role=button]');
              for (const e of nodes) {
                if (e.offsetParent === null) { continue; }
                const r = e.getBoundingClientRect();
                if (r.width === 0 || r.height === 0) { continue; }
                out.push(e.tagName.toLowerCase()
                  + ' id=' + (e.id || '')
                  + ' type=' + (e.getAttribute('type') || '')
                  + ' name=' + (e.getAttribute('name') || '')
                  + ' text=[' + (e.innerText || e.value || '').replace(/\\s+/g, ' ').trim().substring(0, 40) + ']');
                if (out.length >= 30) { break; }
              }
              return out.join('\\n');
            }
            """;

    private final Page page;

    // page: the customer's GearMonkey tab (afterMandate)
    public MandateCheckStatus(Page page) {
        this.page = page;
    }

    private static int envInt(String name, int fallback) {
        String value = System.getenv(name);
        return (value != null && value.matches("\\d+")) ? Integer.parseInt(value) : fallback;
    }

    private static void step(String text) {
        System.out.println("MANDATE-STATUS STEP: " + text);
    }

    private String bodyText(int max) {
        try {
            String body = page.locator("body").innerText().replaceAll("\\s+", " ").trim();
            return body.substring(0, Math.min(body.length(), max));
        } catch (RuntimeException e) {
            return "(page text unavailable)";
        }
    }

    private void screenshot(String path) {
        try {
            page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get(path)).setFullPage(true));
        } catch (RuntimeException ignored) { }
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

    private boolean leftStatusPage() {
        return !page.url().contains(STATUS_PAGE);
    }

    private boolean loggedOut() {
        return page.url().contains("CustomerLogin");
    }

    // waits for the timer, clicks Check Status (again after the next timer if the mandate is still being verified)
    // until the payment page opens. optional: $env:MANDATE_STATUS_WAIT_SECONDS (default 600)
    public void checkStatusToPayment() {
        step("the mandate documents are being verified: wait for the timer, then Check Status");
        System.out.println("MANDATE-STATUS: customer page: " + page.url() + " | " + bodyText(120));
        if (leftStatusPage()) {
            System.out.println("WARNING: the customer page is not the mandate status page (" + STATUS_PAGE
                    + "); continuing with what is on screen");
            describePaymentPage();
            return;
        }

        int maxSeconds = envInt("MANDATE_STATUS_WAIT_SECONDS", 600);
        long start = System.currentTimeMillis();
        long lastPrint = 0;
        int clicks = 0;

        while ((System.currentTimeMillis() - start) / 1000 < maxSeconds) {
            long seconds = (System.currentTimeMillis() - start) / 1000;
            try {
                if (loggedOut()) {
                    screenshot("target/mandate-status-logged-out.png");
                    throw new IllegalStateException("The customer was logged out while waiting (URL: " + page.url()
                            + "). The session has expired; the customer has to log in again");
                }
                if (leftStatusPage()) {
                    System.out.println("MANDATE-STATUS: the page moved on (after " + seconds + "s)");
                    break;
                }
                if (System.currentTimeMillis() - lastPrint > 10000) {
                    lastPrint = System.currentTimeMillis();
                    System.out.println("MANDATE-STATUS +" + seconds + "s | timer: '" + timerText()
                            + "' | Check Status enabled: " + checkStatusEnabled() + " | " + bodyText(90));
                }
                if (checkStatusEnabled()) {
                    clicks++;
                    System.out.println("MANDATE-STATUS: the timer has ended, clicking Check Status (click " + clicks + ")");
                    try {
                        page.locator("#checkStatus").first().click(new Locator.ClickOptions().setTimeout(8000));
                    } catch (PlaywrightException e) {
                        page.locator("#checkStatus").first().evaluate("el => el.click()");
                    }
                    if (waitUntil(this::leftStatusPage, 20000)) {
                        System.out.println("MANDATE-STATUS: the page moved on after Check Status");
                        break;
                    }
                    System.out.println("MANDATE-STATUS: still on the status page after Check Status, waiting for the next timer");
                }
            } catch (PlaywrightException ignored) { }
            page.waitForTimeout(1000);
        }

        if (!leftStatusPage()) {
            screenshot("target/mandate-status-timeout.png");
            throw new IllegalStateException("The payment page did not open within " + maxSeconds
                    + "s (still on the mandate status page, see target\\mandate-status-timeout.png)");
        }
        page.waitForTimeout(3000);
        describePaymentPage();
    }

    // what the page after Check Status contains (to build the payment step)
    private void describePaymentPage() {
        System.out.println("MANDATE-STATUS: payment page URL: " + page.url());
        try {
            System.out.println("MANDATE-STATUS: title: " + page.title());
        } catch (RuntimeException ignored) { }
        System.out.println("MANDATE-STATUS: payment page text: " + bodyText(400));
        try {
            String controls = String.valueOf(page.evaluate(DUMP_CONTROLS));
            for (String line : controls.split("\n")) {
                if (!line.isBlank() && !"null".equals(line)) {
                    System.out.println("MANDATE-STATUS:    " + line);
                }
            }
        } catch (RuntimeException ignored) { }
        screenshot("target/payment-page.png");
    }
}