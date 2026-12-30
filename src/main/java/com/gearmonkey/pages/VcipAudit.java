package com.gearmonkey.pages;

import com.gearmonkey.utils.Env;
import com.gearmonkey.factory.RecordedSession;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.microsoft.playwright.options.WaitUntilState;
import java.nio.file.Paths;
import java.util.List;
import java.util.function.BooleanSupplier;

public class VcipAudit {

    private static final String QUEUE_SEARCH = "#responsive-datatable_filter input[type='search']";
    private static final String VCIP_TILE = ".card-body:has(h3.card-title:text-is('VCIP Audit'))";
    private static final String DASHBOARD_MENU = "#menu-dashboard:visible";

    private final Page customerPage;
    private BrowserContext context;
    private Page page;   // the admin page (it becomes the customer profile tab when that opens in a new tab)

    public VcipAudit(Page customerPage) {
        this.customerPage = customerPage;
    }

    // the admin window; it stays open and logged in after approve() for the next steps
    public Page page() {
        return page;
    }

    public BrowserContext context() {
        return context;
    }

    // ---------- whole stage ----------
    // needs in .env: LENDEZ_USER, LENDEZ_PASSWORD and $env:LENDEZ_URL

    public void approve(long customerId) {
        try {
            start();
            openLendez();
            login();
            launchQueue();
            openCustomerProfile(customerId);
            approveApplication();
            addComment("approve");
            goToDashboard();
        } catch (RuntimeException e) {
            System.out.println("VCIP FAILED: " + e.getMessage());
            if (page != null && !page.isClosed()) {
                System.out.println("VCIP URL: " + page.url());
                System.out.println("VCIP PAGE TEXT: " + bodyText(300));
                screenshot("target/vcip-failure.png");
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
        System.out.println("VCIP STEP: " + text);
    }

    private static void attachDialogs(Page p) {
        p.onDialog(d -> {
            System.out.println("VCIP DIALOG (" + d.type() + "): " + d.message());
            try {
                d.accept();
            } catch (RuntimeException ignored) { }
        });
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

    // ---------- 1. own admin window ----------

    private void start() {
        if (context != null) {
            return;
        }
        context = customerPage.context().browser().newContext(
                RecordedSession.fitWindow(new Browser.NewContextOptions(), 1600, 900));
        context.onPage(VcipAudit::attachDialogs);   // also covers the profile when it opens in a new tab
        page = context.newPage();
    }

    // ---------- 2. open Lendez and log in ----------

    private void openLendez() {
        String url = Env.get("LENDEZ_URL");
        step("open " + url);
        try {
            page.navigate(url, new Page.NavigateOptions()
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(60000));
        } catch (PlaywrightException e) {
            screenshot("target/vcip-nav-failed.png");
            throw new IllegalStateException("The Lendez URL did not load: " + url + " (" + firstLine(e)
                    + "). Check VPN / network access to finextqa.xyz");
        }
        try {
            waitVisible(page.locator("#Username"), 30000);
        } catch (PlaywrightException e) {
            screenshot("target/vcip-login-missing.png");
            throw new IllegalStateException("The Lendez login page did not show the Username field at " + page.url());
        }
    }

    private void login() {
        String user = Env.get("LENDEZ_USER");
        String password = Env.get("LENDEZ_PASSWORD");
        step("login to Lendez");
        page.locator("#Username").fill(user);
        page.locator("#Password").fill(password);
        Locator button = page.locator("button:has-text('Login'), input[type='submit'][value='Login'],"
                + " input[type='button'][value='Login']").first();
        try {
            button.click(new Locator.ClickOptions().setTimeout(8000));
        } catch (PlaywrightException e) {
            System.out.println("Login button click failed (" + firstLine(e) + "), pressing Enter");
            page.locator("#Password").press("Enter");
        }
        try {
            waitVisible(page.locator("#menu-dashboard, #menu-VKYC").first(), 30000);
        } catch (PlaywrightException e) {
            screenshot("target/vcip-login-failed.png");
            throw new IllegalStateException("Lendez login did not reach the dashboard (wrong user or password?): "
                    + firstLine(e));
        }
        System.out.println("VCIP: dashboard reached. URL: " + page.url());
        page.waitForTimeout(2000);
    }

    // ---------- 3. VCIP Audit tile, Queue Filters, Launch Queue ----------

    private boolean filtersOpen() {
        return visible(".modal.show:has-text('Queue Filters')") || visible("#Launchqueue");
    }

    private void selectRadio(String what, String id) {
        Locator radio = page.locator("#" + id).first();
        try {
            waitVisible(radio, 10000);
        } catch (PlaywrightException e) {
            System.out.println("VCIP: radio #" + id + " (" + what + ") is not visible");
        }
        try {
            radio.check(new Locator.CheckOptions().setTimeout(4000));
        } catch (PlaywrightException e) {
            try {
                page.locator("label[for='" + id + "']").first().click(new Locator.ClickOptions().setTimeout(3000));
            } catch (PlaywrightException e2) {
                radio.evaluate("el => { el.checked = true; el.click();"
                        + " el.dispatchEvent(new Event('change', { bubbles: true })); }");
            }
        }
        boolean checked = radio.isChecked();
        System.out.println("VCIP: " + what + " selected, checked=" + checked);
        if (!checked) {
            System.out.println("WARNING: the radio '" + what + "' (#" + id + ") is not checked");
        }
    }

    private void launchQueue() {
        step("VCIP Audit tile -> Queue Filters -> Launch Queue");
        Locator tile = page.locator(VCIP_TILE).first();
        if (!visible(VCIP_TILE)) {
            // not on the dashboard (for example when the queue is launched again): go there first
            click(page.locator(DASHBOARD_MENU));
            page.waitForTimeout(2000);
        }
        try {
            waitVisible(tile, 30000);
        } catch (PlaywrightException e) {
            screenshot("target/vcip-no-tile.png");
            throw new IllegalStateException("The VCIP Audit tile did not appear on the dashboard");
        }
        page.waitForTimeout(1000);

        // the tile opens the Queue Filters popup: try the title, the Open Queue link, then a script click
        for (int way = 1; way <= 3 && !filtersOpen(); way++) {
            try {
                if (way == 1) {
                    tile.locator("h3.card-title").click(new Locator.ClickOptions().setTimeout(5000));
                } else if (way == 2) {
                    tile.locator(".open-queue").click(new Locator.ClickOptions().setTimeout(5000));
                } else {
                    tile.evaluate("el => { const t = el.querySelector('.open-queue') || el; t.click(); }");
                }
            } catch (PlaywrightException e) {
                System.out.println("VCIP: tile click way " + way + " failed: " + firstLine(e));
            }
            if (waitUntil(this::filtersOpen, 6000)) {
                System.out.println("VCIP: Queue Filters opened (tile click way " + way + ")");
            }
        }
        if (!filtersOpen()) {
            screenshot("target/vcip-no-filters.png");
            throw new IllegalStateException("The Queue Filters popup did not open after clicking the VCIP Audit tile");
        }
        page.waitForTimeout(1000);

        selectRadio("Product = All", "rdall");
        selectRadio("EBV Status = All", "rdebvstatusboth");
        selectRadio("Loan Status = All", "rdLoanstatusboth");
        selectRadio("KYC Status = Regular", "rdRegular");
        selectRadio("Verification Status = Regular", "rdvfspendingreview");
        // the date range stays as it is (default)

        Locator launch = page.locator("#Launchqueue");
        waitVisible(launch.first(), 15000);
        launch.first().scrollIntoViewIfNeeded();
        screenshot("target/vcip-filters.png");
        click(launch);
        System.out.println("VCIP: Launch Queue clicked");

        try {
            waitVisible(page.locator(QUEUE_SEARCH), 60000);
        } catch (PlaywrightException e) {
            screenshot("target/vcip-no-queue.png");
            throw new IllegalStateException("The VCIP Audit Customers list did not open after Launch Queue");
        }
        page.waitForTimeout(1500);
        System.out.println("VCIP: VCIP Audit Customers list is open");
    }

    // ---------- 4. search the customer, View ----------

    // the View control in the row of the customer: the row is found by its text, and View can be a
    // link, a button, an input or any element with a click handler
    private Locator findViewControl(String id) {
        String[] selectors = {
            "a:has-text('View')",
            "button:has-text('View')",
            "input[value='View']",
            "[onclick]:has-text('View')",
            "*:text-is('View')"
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
                            return control;   // the row whose first cell is the customer id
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

    // what the rows really contain (to see what the View control is)
    private void printRowHtml() {
        try {
            Locator rows = page.locator("table#responsive-datatable tbody tr");
            int n = Math.min(rows.count(), 3);
            for (int i = 0; i < n; i++) {
                Object html = rows.nth(i).evaluate(
                        "el => el.outerHTML.replace(/\\s+/g, ' ').substring(0, 900)");
                System.out.println("VCIP: row " + (i + 1) + " HTML: " + html);
            }
        } catch (RuntimeException e) {
            System.out.println("VCIP: could not read the rows: " + firstLine(e));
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
            System.out.println("VCIP: the View control for customer " + id + " was not found (attempt " + attempt
                    + "), first column: " + ids);
            if (attempt == 1 || attempt == 3) {
                printRowHtml();
            }
            if (attempt >= 3 && attempt % 2 == 1) {
                System.out.println("VCIP: launching the queue again");
                launchQueue();
            } else {
                page.waitForTimeout(5000);
            }
        }
        if (view == null) {
            screenshot("target/vcip-no-customer.png");
            throw new IllegalStateException("Customer " + id + " was not found in the VCIP Audit Customers list "
                    + "(or its View control could not be found, see the VCIP row HTML lines above)");
        }
        screenshot("target/vcip-customer-row.png");
        System.out.println("VCIP: customer " + id + " found, clicking View");
        click(view);

        // the profile opens in this page or in a new tab: wait for its Customer Application dropdown
        boolean opened = waitUntil(() -> {
            for (Page p : context.pages()) {
                if (!p.isClosed() && p.locator("#ApprovalStatus").count() > 0) {
                    page = p;
                    return true;
                }
            }
            return false;
        }, 90000);
        if (!opened) {
            screenshot("target/vcip-no-profile.png");
            throw new IllegalStateException("The customer profile (Customer Application dropdown) did not open");
        }
        page.waitForTimeout(2000);
        System.out.println("VCIP: customer profile open. URL: " + page.url());
    }

    // ---------- 5. Customer Application = Approve, Submit & back to Queue ----------

    private void approveApplication() {
        step("Customer Application: Approve, then Submit & back to Queue");
        Locator select = page.locator("#ApprovalStatus").first();
        select.scrollIntoViewIfNeeded();
        waitVisible(select, 30000);
        page.waitForTimeout(1000);

        try {
            select.selectOption("Approve", new Locator.SelectOptionOptions().setForce(true).setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("selectOption failed (" + firstLine(e) + "), setting the value directly");
            select.evaluate("el => { el.value = 'Approve'; el.dispatchEvent(new Event('change', { bubbles: true })); }");
        }
        select.evaluate("el => { if (window.jQuery) { window.jQuery(el).trigger('change'); } }");
        String value = select.inputValue();
        System.out.println("VCIP: Customer Application = " + value);
        if (!"Approve".equals(value)) {
            screenshot("target/vcip-approve-not-selected.png");
            throw new IllegalStateException("The Customer Application dropdown did not take Approve (value: " + value + ")");
        }

        Locator submit = page.locator("#SubmitID").first();
        submit.scrollIntoViewIfNeeded();
        waitVisible(submit, 30000);
        if (!waitUntil(submit::isEnabled, 15000)) {
            System.out.println("WARNING: Submit & back to Queue is still disabled");
        }
        page.waitForTimeout(1000);
        screenshot("target/vcip-approve-selected.png");
        click(submit);
        System.out.println("VCIP: Submit & back to Queue clicked");
    }

    // ---------- 6. Approve Application popup: comment, Add Comment ----------

    private void addComment(String comment) {
        step("Approve Application popup: comment '" + comment + "', Add Comment");
        Locator notes = page.locator("#ApproveNotestxt").first();
        try {
            waitVisible(notes, 30000);
        } catch (PlaywrightException e) {
            screenshot("target/vcip-no-approve-popup.png");
            throw new IllegalStateException("The Approve Application popup (comment box) did not appear");
        }
        page.waitForTimeout(1000);
        notes.fill(comment);
        System.out.println("VCIP: comment entered: " + notes.inputValue());

        Locator add = page.locator("#btnApproveStatusSubmit").first();
        waitVisible(add, 15000);
        waitUntil(add::isEnabled, 10000);
        screenshot("target/vcip-approve-popup.png");
        click(add);
        System.out.println("VCIP: Add Comment clicked");

        // a confirmation popup (OK / Yes) may follow: it is clicked and logged; done when nothing is left
        int quiet = 0;
        long end = System.currentTimeMillis() + 25000;
        while (System.currentTimeMillis() < end && quiet < 4) {
            Locator button = page.locator("#globalPopup a.popupDialogYes:visible,"
                    + " .modal.show a:text-is('OK'):visible, .modal.show button:text-is('OK'):visible").first();
            boolean popup = false;
            try {
                popup = button.count() > 0 && button.isVisible();
            } catch (PlaywrightException ignored) { }
            if (popup) {
                String text = "";
                try {
                    text = page.locator("#globalPopup, .modal.show").first().innerText().replaceAll("\\s+", " ").trim();
                } catch (RuntimeException ignored) { }
                System.out.println("VCIP POPUP: " + text.substring(0, Math.min(text.length(), 200)));
                click(button);
                System.out.println("VCIP POPUP: clicked");
                quiet = 0;
                page.waitForTimeout(1500);
                continue;
            }
            quiet = visible("#btnApproveStatusSubmit") ? 0 : quiet + 1;
            page.waitForTimeout(1000);
        }
        System.out.println("VCIP: the approval is submitted. URL: " + page.url() + " | " + bodyText(160));
    }

    // ---------- 7. Dashboard (no logout) ----------

    private void goToDashboard() {
        step("click Dashboard (staying logged in)");
        Locator dashboard = page.locator(DASHBOARD_MENU).first();
        waitVisible(dashboard, 30000);
        page.waitForTimeout(1000);
        click(dashboard);
        boolean onDashboard = waitUntil(() -> visible(VCIP_TILE), 30000);
        page.waitForTimeout(1500);
        screenshot("target/vcip-dashboard.png");
        System.out.println(onDashboard
                ? "VCIP: back on the dashboard, the admin window stays logged in. URL: " + page.url()
                : "WARNING: the dashboard tiles were not seen after clicking Dashboard. URL: " + page.url());
    }
}