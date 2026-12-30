package com.gearmonkey.pages;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.microsoft.playwright.options.WaitUntilState;
import java.nio.file.Paths;
import java.util.function.BooleanSupplier;

public class ProductSelectionPage {

    private final Page page;

    // the page can hold the button twice (a Without_Slider and a slider variant): only the visible one counts
    private final String confirmButton = "input.Analytics_ILChooseloan:visible, #ILChooseloan:visible,"
            + " input[value='Confirm Loan Amount']:visible, button:has-text('Confirm Loan Amount'):visible";
    private final String progressMask = "#globalProgressPopupMask";

    private static final String DESCRIBE = """
            () => {
              const rows = [];
              document.querySelectorAll('#ILChooseloan, .Analytics_ILChooseloan').forEach(e => {
                const r = e.getBoundingClientRect();
                const s = getComputedStyle(e);
                rows.push('ILChooseloan element: tag=' + e.tagName + ' data-type=' + e.getAttribute('data-type')
                  + ' value=' + e.value + ' display=' + s.display + ' visibility=' + s.visibility
                  + ' opacity=' + s.opacity + ' size=' + Math.round(r.width) + 'x' + Math.round(r.height)
                  + ' disabled=' + e.disabled);
              });
              document.querySelectorAll('input[type=button], input[type=submit], button, a.btn').forEach(e => {
                if (e.offsetParent !== null) {
                  rows.push('visible control: ' + e.tagName + ' id=' + e.id + ' text=['
                    + (e.innerText || e.value || '').trim() + ']');
                }
              });
              return rows.join('\\n');
            }
            """;

    public ProductSelectionPage(Page page) {
        this.page = page;
    }

    private static int envInt(String name, int fallback) {
        String value = System.getenv(name);
        return (value != null && value.matches("\\d+")) ? Integer.parseInt(value) : fallback;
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
            return "(title unavailable)";
        }
    }

    private void screenshot(String path) {
        try {
            page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get(path)));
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

    // what the page really contains around the button
    private void describeButtons() {
        try {
            Object info = page.evaluate(DESCRIBE);
            String text = String.valueOf(info);
            if (text.isBlank() || "null".equals(text)) {
                System.out.println("PRODUCT:    (no ILChooseloan element and no visible controls found)");
                return;
            }
            for (String line : text.split("\n")) {
                System.out.println("PRODUCT:    " + line);
            }
        } catch (PlaywrightException e) {
            System.out.println("PRODUCT:    could not inspect the page: "
                    + String.valueOf(e.getMessage()).split("\n")[0]);
        }
    }

    // waits for the visible Confirm Loan Amount button; reloads the page once if it does not show up
    private Locator waitForConfirmButton() {
        int maxSeconds = envInt("PRODUCT_BUTTON_WAIT_SECONDS", 90);
        long start = System.currentTimeMillis();
        long lastPrint = 0;
        boolean reloaded = false;

        while ((System.currentTimeMillis() - start) / 1000 < maxSeconds) {
            long seconds = (System.currentTimeMillis() - start) / 1000;
            try {
                if (page.locator(confirmButton).count() > 0) {
                    return page.locator(confirmButton).first();
                }
            } catch (PlaywrightException ignored) { }

            if (System.currentTimeMillis() - lastPrint > 10000) {
                lastPrint = System.currentTimeMillis();
                System.out.println("PRODUCT +" + seconds + "s: the Confirm Loan Amount button is not visible yet");
                describeButtons();
            }
            if (!reloaded && seconds >= 40) {
                reloaded = true;
                System.out.println("PRODUCT: reloading the page once");
                try {
                    page.reload(new Page.ReloadOptions()
                            .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(60000));
                } catch (PlaywrightException e) {
                    System.out.println("PRODUCT: reload failed: " + String.valueOf(e.getMessage()).split("\n")[0]);
                }
            }
            page.waitForTimeout(1000);
        }
        return null;
    }

    // "You are approved for a loan" page: click Confirm Loan Amount
    public void confirmLoanAmount() {
        System.out.println("PRODUCT STEP: waiting for the product selection page");
        boolean onPage = waitUntil(() -> page.url().contains("CongratulationsILV1"), 90000);
        if (!onPage) {
            System.out.println("PRODUCT: the product selection page did not open. URL: " + page.url()
                    + " | " + bodyText(300));
            screenshot("target/product-selection-missing.png");
            throw new IllegalStateException("The product selection page (CongratulationsILV1) did not open. "
                    + "Current URL: " + page.url());
        }
        System.out.println("PRODUCT: product selection page reached. URL: " + page.url());

        Locator button = waitForConfirmButton();
        if (button == null) {
            System.out.println("PRODUCT: the Confirm Loan Amount button never became visible. Page: " + bodyText(300));
            describeButtons();
            screenshot("target/product-selection-no-button.png");
            throw new IllegalStateException("The Confirm Loan Amount button did not become visible "
                    + "(see the PRODUCT lines above and target\\product-selection-no-button.png)");
        }
        System.out.println("PRODUCT: button found: data-type=" + button.getAttribute("data-type")
                + " value=" + button.getAttribute("value") + " id=" + button.getAttribute("id"));

        try {
            page.locator(progressMask).waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.HIDDEN).setTimeout(10000));
        } catch (PlaywrightException ignored) { }
        page.waitForTimeout(1500);   // let the page settle

        System.out.println("PRODUCT: " + bodyText(300));
        screenshot("target/product-selection.png");

        try {
            button.click(new Locator.ClickOptions().setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("Normal click failed, using a script click");
            button.evaluate("el => el.click()");
        }
        System.out.println("PRODUCT: Confirm Loan Amount clicked");

        // the page leaves the product selection page (its own #x hash changes do not count)
        boolean moved = waitUntil(() -> !page.url().contains("CongratulationsILV1"), 60000);
        page.waitForTimeout(3000);
        System.out.println(moved ? "PRODUCT: the page moved on after Confirm Loan Amount"
                                 : "WARNING: the page is still the product selection page 60s after Confirm Loan Amount");
        System.out.println("PRODUCT: now at " + page.url() + " | title: " + title());
        System.out.println("PRODUCT PAGE TEXT: " + bodyText(300));
        screenshot("target/after-confirm-loan.png");
    }
}