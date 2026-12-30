package com.gearmonkey.pages;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.nio.file.Paths;
import java.util.List;
import java.util.function.BooleanSupplier;

public class OpensQueue {

    private static final String QUEUE_SEARCH = "#responsive-datatable_filter input[type='search']";
    private static final String OPENS_TILE = ".card-body:has(h3.card-title:text-is('Pending Opens'))";
    private static final String DASHBOARD_MENU = "#menu-dashboard:visible";
    private static final String PROFILE_MARKER = "#ApprovalStatus, #AcceptEsignID";
    private static final String MESSAGE_OK = "#globalPopup a.popupDialogYes:visible";

    // the checked radios that are on screen: "name=value | name=value ..."
    private static final String CHECKED_RADIOS = """
            () => Array.from(document.querySelectorAll('input[type=radio]:checked'))
              .filter(e => e.offsetParent !== null)
              .map(e => (e.name || e.id) + '=' + e.value)
              .join(' | ')
            """;

    private final BrowserContext context;
    private Page page;   // the admin page (it becomes the customer profile tab when that opens in a new tab)

    // adminPage: the logged-in Lendez window, for example vcip.page()
    public OpensQueue(Page adminPage) {
        this.page = adminPage;
        this.context = adminPage.context();
        context.onPage(p -> p.onDialog(d -> {
            System.out.println("OPENS DIALOG (" + d.type() + "): " + d.message());
            try {
                d.accept();
            } catch (RuntimeException ignored) { }
        }));
    }

    public Page page() {
        return page;
    }

    // ---------- whole stage ----------

    public void approve(long customerId) {
        try {
            launchQueue();
            openCustomerProfile(customerId);
            approveApplication();
            confirmDisbursedPopup();
            finish();
        } catch (RuntimeException e) {
            System.out.println("OPENS FAILED: " + firstLine(e));
            if (page != null && !page.isClosed()) {
                System.out.println("OPENS URL: " + page.url());
                System.out.println("OPENS PAGE TEXT: " + bodyText(300));
                screenshot("target/opens-failure.png");
            }
            throw e;
        }
    }

    // ---------- helpers ----------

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
        System.out.println("OPENS STEP: " + text);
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
            page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get(path)));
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

    private boolean visible(String selector) {
        try {
            return page.locator(selector).first().isVisible();
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---------- 1. Pending Opens tile, Queue Filters, Launch Queue ----------

    // only a radio that is on screen is clicked; a hidden one is an error (a hidden radio must never be clicked)
    private void selectRadio(String what, String id) {
        Locator radio = page.locator("#" + id + ":visible").first();
        try {
            waitVisible(radio, 10000);
        } catch (PlaywrightException e) {
            throw new IllegalStateException("The radio '" + what + "' (#" + id + ") is not visible");
        }
        try {
            radio.check(new Locator.CheckOptions().setTimeout(4000));
        } catch (PlaywrightException e) {
            try {
                page.locator("label[for='" + id + "']:visible").first().click(new Locator.ClickOptions().setTimeout(3000));
            } catch (PlaywrightException e2) {
                radio.evaluate("el => { el.checked = true; el.click();"
                        + " el.dispatchEvent(new Event('change', { bubbles: true })); }");
            }
        }
        boolean checked = radio.isChecked();
        System.out.println("OPENS: " + what + " selected, checked=" + checked);
        if (!checked) {
            System.out.println("WARNING: the radio '" + what + "' (#" + id + ") is not checked");
        }
    }

    private String checkedFilters() {
        try {
            return String.valueOf(page.evaluate(CHECKED_RADIOS));
        } catch (RuntimeException e) {
            return "(could not read the filters)";
        }
    }

    // prints what is selected before Launch Queue; the Product has to be FlexPay
    // (Pending Status = Regular is the default and is not clicked)
    private void verifyFilters() {
        String checked = checkedFilters();
        System.out.println("OPENS: filters before Launch Queue: " + checked);
        if (!checked.contains("product-type=Flexpay")) {
            System.out.println("WARNING: the Product is not FlexPay any more, selecting it again");
            selectRadio("Product = FlexPay", "rdflexpay");
            System.out.println("OPENS: filters now: " + checkedFilters());
        }
        if (!checked.contains("=Regular")) {
            System.out.println("WARNING: Pending Status = Regular is not selected: " + checked);
        }
    }

    // opens the Queue Filters popup from the Pending Opens tile (title, Open Queue link, script click)
    private void openFilters() {
        if (visible("#Launchqueue")) {
            return;   // already open
        }
        if (!visible(OPENS_TILE)) {
            // not on the dashboard: go there first
            click(page.locator(DASHBOARD_MENU));
            page.waitForTimeout(2000);
        }
        Locator tile = page.locator(OPENS_TILE).first();
        try {
            waitVisible(tile, 30000);
        } catch (PlaywrightException e) {
            screenshot("target/opens-no-tile.png");
            throw new IllegalStateException("The Pending Opens tile did not appear on the dashboard");
        }
        page.waitForTimeout(1000);

        for (int way = 1; way <= 3 && !visible("#Launchqueue"); way++) {
            try {
                if (way == 1) {
                    tile.locator("h3.card-title").click(new Locator.ClickOptions().setTimeout(5000));
                } else if (way == 2) {
                    tile.locator(".open-queue a").first().click(new Locator.ClickOptions().setTimeout(5000));
                } else {
                    tile.evaluate("el => { const t = el.querySelector('.open-queue a') || el; t.click(); }");
                }
            } catch (PlaywrightException e) {
                System.out.println("OPENS: tile click way " + way + " failed: " + firstLine(e));
            }
            if (waitUntil(() -> visible("#Launchqueue"), 6000)) {
                System.out.println("OPENS: Queue Filters opened (tile click way " + way + ")");
            }
        }
        if (!visible("#Launchqueue")) {
            screenshot("target/opens-no-filters.png");
            throw new IllegalStateException("The Queue Filters popup did not open after clicking the Pending Opens tile");
        }
        page.waitForTimeout(1000);
    }

    private void launchQueue() {
        step("Pending Opens tile -> Queue Filters -> Launch Queue");
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                openFilters();
                selectRadio("Product = FlexPay", "rdflexpay");
                selectRadio("FlowType = Origination", "rdOrigination");
                selectRadio("Flow Status = Both", "rdBoth");
                // Pending Status = Regular and the date range (7 days) stay as they are (defaults)
                verifyFilters();

                Locator launch = page.locator("#Launchqueue:visible").first();
                waitVisible(launch, 15000);
                launch.scrollIntoViewIfNeeded();
                screenshot("target/opens-filters.png");
                click(launch);
                System.out.println("OPENS: Launch Queue clicked");

                waitVisible(page.locator(QUEUE_SEARCH), 60000);
                page.waitForTimeout(1500);
                System.out.println("OPENS: the Customers list is open: " + bodyText(260));
                return;
            } catch (RuntimeException e) {
                System.out.println("OPENS: launching the queue failed (attempt " + attempt + "): " + firstLine(e));
                screenshot("target/opens-launch-attempt" + attempt + ".png");
                page.waitForTimeout(2000);
            }
        }
        throw new IllegalStateException("The Pending Opens queue could not be launched (3 attempts, see the OPENS lines above)");
    }

    // ---------- 2. search the customer, View ----------

    // the View control in the row of the customer (<a class="view-button" onclick="getCustomerQueue(...)">View</a>)
    private Locator findViewControl(String id) {
        String[] selectors = {
            "a.view-button", "a:has-text('View')", "button:has-text('View')",
            "input[value='View']", "[onclick]:has-text('View')"
        };
        Locator rows = page.locator("table#responsive-datatable tbody tr");
        int count = rows.count();
        Locator fallback = null;
        for (int i = 0; i < count; i++) {
            Locator row = rows.nth(i);
            String rowText;
            String firstCell;
            try {
                rowText = row.innerText();
                firstCell = row.locator("td").first().innerText().trim();
            } catch (RuntimeException e) {
                continue;
            }
            if (!rowText.contains(id)) {
                continue;
            }
            for (String selector : selectors) {
                try {
                    Locator control = row.locator(selector).first();
                    if (control.count() > 0 && control.isVisible()) {
                        if (firstCell.equals(id)) {
                            return control;
                        }
                        if (fallback == null) {
                            fallback = control;
                        }
                        break;
                    }
                } catch (RuntimeException ignored) { }
            }
        }
        return fallback;
    }

    private void printRowHtml() {
        try {
            Locator rows = page.locator("table#responsive-datatable tbody tr");
            int n = Math.min(rows.count(), 3);
            for (int i = 0; i < n; i++) {
                Object html = rows.nth(i).evaluate(
                        "el => el.outerHTML.replace(/\\s+/g, ' ').substring(0, 900)");
                System.out.println("OPENS: row " + (i + 1) + " HTML: " + html);
            }
        } catch (RuntimeException e) {
            System.out.println("OPENS: could not read the rows: " + firstLine(e));
        }
    }

    private void openCustomerProfile(long customerId) {
        String id = String.valueOf(customerId);
        step("search customer " + id + ", then View");

        Locator view = null;
        for (int attempt = 1; attempt <= 8 && view == null; attempt++) {
            Locator search = page.locator(QUEUE_SEARCH);
            waitVisible(search, 30000);
            search.fill("");
            search.pressSequentially(id, new Locator.PressSequentiallyOptions().setDelay(60));
            page.waitForTimeout(1500);

            Locator[] holder = new Locator[1];
            boolean listed = waitUntil(() -> {
                holder[0] = findViewControl(id);
                return holder[0] != null;
            }, 8000);
            if (listed) {
                view = holder[0];
                break;
            }

            List<String> ids = page.locator("table#responsive-datatable tbody tr td:first-child").allInnerTexts();
            System.out.println("OPENS: customer " + id + " is not in the list yet (attempt " + attempt
                    + "), first column: " + ids);
            if (attempt == 1 || attempt == 3) {
                printRowHtml();
                System.out.println("OPENS: filters on screen: " + bodyText(260));
            }
            if (attempt >= 3 && attempt % 2 == 1) {
                System.out.println("OPENS: launching the queue again");
                launchQueue();
            } else {
                page.waitForTimeout(5000);
            }
        }
        if (view == null) {
            screenshot("target/opens-no-customer.png");
            throw new IllegalStateException("Customer " + id + " was not found in the Pending Opens Customers list "
                    + "(or its View control could not be found, see the OPENS lines above)");
        }
        screenshot("target/opens-customer-row.png");
        System.out.println("OPENS: customer " + id + " found, clicking View");
        click(view);

        // the profile opens in this page or in a new tab
        boolean opened = waitUntil(() -> {
            for (Page p : context.pages()) {
                if (!p.isClosed() && p.locator(PROFILE_MARKER).count() > 0) {
                    page = p;
                    return true;
                }
            }
            return false;
        }, 90000);
        if (!opened) {
            screenshot("target/opens-no-profile.png");
            throw new IllegalStateException("The customer profile did not open (no Customer Application dropdown)");
        }
        page.waitForTimeout(2000);
        System.out.println("OPENS: customer profile open. URL: " + page.url());
    }

    // ---------- 3. Customer Application = Approved, Submit & back to Queue ----------

    private void approveApplication() {
        step("Customer Application: Approved, then Submit & back to Queue");
        Locator select = page.locator("#ApprovalStatus").first();
        try {
            select.scrollIntoViewIfNeeded();
            waitVisible(select, 30000);
        } catch (PlaywrightException e) {
            screenshot("target/opens-no-approval-dropdown.png");
            throw new IllegalStateException("The Customer Application dropdown did not appear: " + firstLine(e));
        }
        page.waitForTimeout(1000);

        try {
            select.selectOption("Approved", new Locator.SelectOptionOptions().setForce(true).setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("selectOption failed (" + firstLine(e) + "), setting the value directly");
            select.evaluate("el => { el.value = 'Approved'; el.dispatchEvent(new Event('change', { bubbles: true })); }");
        }
        select.evaluate("el => { if (window.jQuery) { window.jQuery(el).trigger('change'); } }");
        String value = select.inputValue();
        System.out.println("OPENS: Customer Application = " + value);
        if (!"Approved".equals(value)) {
            screenshot("target/opens-approved-not-selected.png");
            throw new IllegalStateException("The Customer Application dropdown did not take Approved (value: " + value + ")");
        }

        Locator submit = page.locator("#SubmitID").first();
        submit.scrollIntoViewIfNeeded();
        waitVisible(submit, 30000);
        if (!waitUntil(submit::isEnabled, 15000)) {
            System.out.println("WARNING: Submit & back to Queue is still disabled");
        }
        page.waitForTimeout(1000);
        screenshot("target/opens-approved-selected.png");
        click(submit);
        System.out.println("OPENS: Submit & back to Queue clicked");
    }

    // ---------- 4. "Message: Loan Amount Disbursed Successfully" -> OK ----------

    private void confirmDisbursedPopup() {
        step("wait for the 'Loan Amount Disbursed Successfully' message, then click OK");
        boolean disbursed = false;
        int quiet = 0;
        long end = System.currentTimeMillis() + 60000;

        while (System.currentTimeMillis() < end) {
            Locator ok = page.locator(MESSAGE_OK).first();
            boolean shown = false;
            try {
                shown = ok.count() > 0 && ok.isVisible();
            } catch (PlaywrightException ignored) { }

            if (shown) {
                String text = "";
                try {
                    text = page.locator("#globalPopup").first().innerText().replaceAll("\\s+", " ").trim();
                } catch (RuntimeException ignored) { }
                System.out.println("OPENS POPUP: " + text.substring(0, Math.min(text.length(), 200)));
                if (text.toLowerCase().contains("disbursed successfully")) {
                    disbursed = true;
                }
                screenshot("target/opens-message-popup.png");
                click(ok);
                System.out.println("OPENS POPUP: OK clicked");
                quiet = 0;
                page.waitForTimeout(1500);
                continue;
            }
            quiet++;
            if (disbursed && quiet >= 2) {
                break;   // the message was confirmed and nothing else is left
            }
            page.waitForTimeout(1000);
        }
        if (!disbursed) {
            screenshot("target/opens-no-disbursed-message.png");
            System.out.println("WARNING: the 'Loan Amount Disbursed Successfully' message was not seen. Page: " + bodyText(200));
        } else {
            System.out.println("OPENS: the loan amount is disbursed (message confirmed, OK clicked)");
        }
    }

    private void finish() {
        page.waitForTimeout(2000);
        screenshot("target/opens-after-submit.png");
        System.out.println("OPENS: done. URL: " + page.url() + " | " + bodyText(160));
    }
}