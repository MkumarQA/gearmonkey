package com.gearmonkey.pages;

import com.gearmonkey.utils.Env;
import com.gearmonkey.factory.RecordedSession;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.SelectOption;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.microsoft.playwright.options.WaitUntilState;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class VerificationQueue {

    private final Page page;

    private final String usernameField = "#Username";
    private final String passwordField = "#Password";
    private final String loginButton = "input.formsubmit[value='Login']";
    private final String verifyNowLink = "a[fnhref*='VerifyNowFilterQueue']";
    private final String regularRadio = "input[type='radio'][value='Regular']";
    private final String outletDropdown = "#AppOutletID";
    private final String incomeDropdown = "#SourceOfIncome";
    private final String filterSubmit = "a.filterBtn:visible";
    private final String customerSearch =
            "input.finext-grid-search[data-fieldname='CustomerID']:visible";
    private final String salaryModeDropdown = "#VerficationDetails_IncomeDetails_SalaryMode";
    private final String accountTypeDropdown = "#VerficationDetails_BankingDetails_AccountTypeID";
    // the two dropdowns in the footer bar, next to Save & Send (spelled like this on the page)
    private final String statusDropdown = "#VerficationDetails_StatusID";
    private final String incomeStatusDropdown =
            "#VerficationDetails_PersonalDetails_IncomeVerificationStatus";
    private final String saveAndSend = "#verifyData";
    // popups after Save & Send: the green button is "Yes" on the warning and "OK" on the message
    private final String popupButton = "#globalPopup a.popupDialogYes:visible";
    private final String popupCancel = "#globalPopup a.popupDialogNo:visible";

    // counts POST responses while the Save & Send click is being watched
    private final AtomicBoolean capture = new AtomicBoolean(false);
    private final AtomicInteger postsAfterClick = new AtomicInteger(0);
    private final AtomicInteger postsTotal = new AtomicInteger(0);

    public VerificationQueue(Page page) {
        this.page = page;
        // the admin site may show alert/confirm boxes: log them and accept
        page.onDialog(d -> {
            System.out.println("ADMIN DIALOG: " + d.message());
            d.accept();
        });
        page.onResponse(r -> {
            if (capture.get() && "POST".equalsIgnoreCase(r.request().method())) {
                postsAfterClick.incrementAndGet();
                postsTotal.incrementAndGet();
                System.out.println("ADMIN POST " + r.status() + " " + r.url());
            }
        });
    }

    // ---------- whole flow in its own browser window ----------
    // needs in .env: LENDEZ_USER, LENDEZ_PASSWORD and $env:ADMIN_URL
    public static void verifyCustomer(Page customerPage, long customerId) {
        String url = Env.get("ADMIN_URL");
        String user = Env.get("LENDEZ_USER");
        String password = Env.get("LENDEZ_PASSWORD");

        // maximized window (1600x900 only when headless)
        BrowserContext adminContext = customerPage.context().browser().newContext(
                RecordedSession.fitWindow(new Browser.NewContextOptions(), 1600, 900));
        Page admin = adminContext.newPage();
        VerificationQueue queue = new VerificationQueue(admin);
        try {
            queue.open(url);
            queue.login(user, password);
            queue.openVerifyNow();
            queue.filterRegularAllSalaried();
            queue.openCustomer(customerId);
            queue.acceptAndSend();
            queue.confirmPopups();
            queue.waitForResult();
        } catch (RuntimeException e) {
            System.out.println("ADMIN FAILED at URL: " + admin.url());
            try {
                admin.screenshot(new Page.ScreenshotOptions()
                        .setPath(Paths.get("target/admin-failure.png")));
            } catch (RuntimeException ignored) { }
            throw e;
        } finally {
            adminContext.close();   // closes the admin window
            System.out.println("ADMIN: admin window closed");
            customerPage.bringToFront();
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? fallback : value;
    }

    // ---------- helpers ----------

    private void step(String text) {
        System.out.println("ADMIN STEP: " + text);
    }

    private String firstLine(Exception e) {
        return String.valueOf(e.getMessage()).split("\n")[0];
    }

    private void waitVisible(String selector, int timeoutMs) {
        page.locator(selector).first().waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.VISIBLE).setTimeout(timeoutMs));
    }

    private void click(Locator locator) {
        try {
            locator.click(new Locator.ClickOptions().setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("Normal click failed (" + firstLine(e) + "), using a script click");
            locator.evaluate("el => el.click()");
        }
    }

    private String bodyText(int max) {
        String body = page.locator("body").innerText().replaceAll("\\s+", " ").trim();
        return body.substring(0, Math.min(body.length(), max));
    }

    // the element can be in the main page or inside a frame
    private Locator locate(String selector) {
        try {
            if (page.locator(selector).count() > 0) {
                return page.locator(selector).first();
            }
            for (Frame f : page.frames()) {
                if (f.locator(selector).count() > 0) {
                    return f.locator(selector).first();
                }
            }
        } catch (PlaywrightException ignored) { }
        return page.locator(selector).first();
    }

    private boolean anyVisible(String selector) {
        try {
            for (Locator l : page.locator(selector).all()) {
                if (l.isVisible()) {
                    return true;
                }
            }
            for (Frame f : page.frames()) {
                if (f == page.mainFrame()) {
                    continue;
                }
                for (Locator l : f.locator(selector).all()) {
                    if (l.isVisible()) {
                        return true;
                    }
                }
            }
        } catch (PlaywrightException ignored) { }
        return false;
    }

    // what is on the page: how many of each element exist and how many are visible
    private void dumpState(String reason) {
        try {
            System.out.println("ADMIN STATE (" + reason + "): url=" + page.url()
                    + " frames=" + page.frames().size());
            String[][] checks = {
                {"Regular radio", regularRadio},
                {"outlet dropdown", outletDropdown},
                {"income dropdown", incomeDropdown},
                {"filter Submit", "a.filterBtn"},
                {"CustomerID search", "input.finext-grid-search[data-fieldname='CustomerID']"},
                {"grid rows", "tr.finext-grid-tr"},
                {"Salary Mode dropdown", salaryModeDropdown},
                {"Account Type dropdown", accountTypeDropdown},
                {"Status dropdown", statusDropdown},
                {"Income status dropdown", incomeStatusDropdown},
                {"Save & Send", saveAndSend},
                {"popup button", "#globalPopup a.popupDialogYes"}
            };
            for (String[] c : checks) {
                Object visible = page.locator(c[1]).evaluateAll(
                        "els => els.filter(e => e.offsetParent !== null).length");
                System.out.println("   " + c[0] + ": total=" + page.locator(c[1]).count()
                        + " visible=" + visible);
            }
            System.out.println("   PAGE TEXT: " + bodyText(300));
            page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get("target/admin-state.png")));
        } catch (RuntimeException ignored) { }
    }

    // ---------- steps ----------

    public void open(String url) {
        step("open " + url);
        page.navigate(url, new Page.NavigateOptions()
                .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(60000));
        waitVisible(usernameField, 30000);
    }

    public void login(String user, String password) {
        step("login");
        page.locator(usernameField).fill(user);
        page.locator(passwordField).fill(password);
        click(page.locator(loginButton).first());
        try {
            waitVisible(verifyNowLink, 30000);
        } catch (PlaywrightException e) {
            System.out.println("PAGE TEXT: " + bodyText(300));
            throw new IllegalStateException(
                    "Admin login did not reach the home page (wrong user or password?)");
        }
        System.out.println("Admin home reached. URL: " + page.url());
    }

    public void openVerifyNow() {
        step("click Verify Now");
        click(page.locator(verifyNowLink).first());
        waitVisible(regularRadio, 30000);
    }

    // Regular, All, Salaried, then Submit
    public void filterRegularAllSalaried() {
        step("filter: Regular / All / Salaried");
        try {
            checkRegular();
            chooseOption(outletDropdown, "All");
            chooseOption(incomeDropdown, "Salaried");
            page.waitForTimeout(1000);
            submitFilter();
            waitForQueue();
        } catch (RuntimeException e) {
            dumpState("filter step");
            throw e;
        }
    }

    private void checkRegular() {
        Locator radio = page.locator(regularRadio).first();
        try {
            radio.check(new Locator.CheckOptions().setTimeout(8000));
        } catch (PlaywrightException e) {
            System.out.println("Radio check failed (" + firstLine(e) + "), forcing it");
            radio.check(new Locator.CheckOptions().setForce(true).setTimeout(5000));
        }
        System.out.println("Regular radio checked: " + radio.isChecked());
    }

    // select by value; if the normal way fails, set the value and fire the change event
    private void chooseOption(String selector, String value) {
        Locator select = page.locator(selector).first();
        try {
            select.selectOption(value, new Locator.SelectOptionOptions().setTimeout(8000));
        } catch (PlaywrightException e) {
            System.out.println("selectOption failed for " + selector + " (" + firstLine(e)
                    + "), setting the value directly");
            select.evaluate("(el, v) => { el.value = v;"
                    + " el.dispatchEvent(new Event('change', { bubbles: true })); }", value);
        }
        System.out.println(selector + " = " + select.inputValue());
    }

    private void submitFilter() {
        System.out.println("Visible filter Submit buttons: " + page.locator(filterSubmit).count());
        Locator submit = page.locator(filterSubmit).first();
        try {
            submit.click(new Locator.ClickOptions().setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("Submit click failed (" + firstLine(e) + "), using a script click");
            page.locator("a.filterBtn").evaluateAll(
                    "els => { const v = els.filter(e => e.offsetParent !== null);"
                  + " (v[0] || els[0]).click(); }");
        }
    }

    // the queue is ready when its CustomerID search box or any grid row shows up
    private void waitForQueue() {
        long end = System.currentTimeMillis() + 60000;
        while (System.currentTimeMillis() < end) {
            try {
                boolean searchShown = page.locator(customerSearch).count() > 0;
                int rows = page.locator("tr.finext-grid-tr").count();
                if (searchShown || rows > 0) {
                    System.out.println("Queue page reached (grid rows: " + rows + ")");
                    return;
                }
            } catch (PlaywrightException ignored) { }
            page.waitForTimeout(1000);
        }
        throw new IllegalStateException("The verification queue did not load within 60s after Submit");
    }

    // ---------- open the customer ----------

    // search by customer ID in the grid, then open the row
    public void openCustomer(long customerId) {
        step("search customer " + customerId + " and open it");
        String id = String.valueOf(customerId);
        Locator search = page.locator(customerSearch).first();
        search.click(new Locator.ClickOptions().setTimeout(15000));
        search.pressSequentially(id, new Locator.PressSequentiallyOptions().setDelay(80));

        Locator row = page.locator("tr.finext-grid-tr[data-rowid='" + id + "']").first();
        boolean found = waitForRow(row, 8000);
        if (!found) {
            search.press("Enter");
            found = waitForRow(row, 20000);
        }
        if (!found) {
            Object ids = page.locator("tr.finext-grid-tr").evaluateAll(
                    "els => els.map(e => e.getAttribute('data-rowid')).join(', ')");
            System.out.println("Customer IDs shown in the queue: " + ids);
            dumpState("customer not found");
            throw new IllegalStateException("Customer " + id + " was not found in the verification queue");
        }
        System.out.println("Customer row found: " + row.innerText().replaceAll("\\s+", " ").trim());

        if (!openRow(row)) {
            dumpState("verification page did not open");
            throw new IllegalStateException(
                    "Clicking customer " + id + " did not open the verification page");
        }
        System.out.println("Verification page opened for customer " + id);
    }

    private boolean waitForRow(Locator row, int timeoutMs) {
        try {
            row.waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.VISIBLE).setTimeout(timeoutMs));
            return true;
        } catch (PlaywrightException e) {
            return false;
        }
    }

    private boolean waitForVerificationPage(int timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (anyVisible(statusDropdown)) {
                return true;
            }
            page.waitForTimeout(500);
        }
        return false;
    }

    // tries a cell click, a double click and the row's own function, until the verification page shows up
    private boolean openRow(Locator row) {
        String[] cells = {"CustomerID", "CustomerName", "CibilStatusType"};
        for (String cell : cells) {
            Locator td = row.locator("td[data-fieldname='" + cell + "']");
            System.out.println("Clicking the " + cell + " cell");
            try {
                td.click(new Locator.ClickOptions().setTimeout(5000));
            } catch (PlaywrightException e) {
                System.out.println("   click failed: " + firstLine(e));
                continue;
            }
            if (waitForVerificationPage(12000)) {
                System.out.println("   verification page opened after clicking the " + cell + " cell");
                return true;
            }
        }

        System.out.println("Trying a double click on the row");
        try {
            row.dblclick(new Locator.DblclickOptions().setTimeout(5000));
        } catch (PlaywrightException e) {
            System.out.println("   double click failed: " + firstLine(e));
        }
        if (waitForVerificationPage(12000)) {
            System.out.println("   verification page opened after the double click");
            return true;
        }

        String func = row.getAttribute("data-javascriptfunc");
        String param = row.getAttribute("data-javascriptparam");
        System.out.println("Calling the row's own function: " + func + "(" + param + ")");
        if (func != null && !func.isEmpty()) {
            Object result = page.evaluate(
                    "([fn, p]) => { const f = window[fn]; if (typeof f === 'function')"
                  + " { f(p); return 'called ' + fn; } return 'function not found: ' + fn; }",
                    List.of(func, param == null ? "" : param));
            System.out.println("   " + result);
            return waitForVerificationPage(20000);
        }
        return false;
    }

    // ---------- verification page ----------

    // selects the first real option (index 0 is "--Select--", index 1 is the first option)
    private boolean selectFirstOption(String selector, String label) {
        Locator select = locate(selector);
        try {
            select.waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.VISIBLE).setTimeout(15000));
            select.scrollIntoViewIfNeeded();
            List<String> options = select.locator("option").allInnerTexts();
            System.out.println(label + " options: " + options);
            select.selectOption(new SelectOption().setIndex(1));
            Object chosen = select.evaluate("el => el.options[el.selectedIndex].text");
            System.out.println(label + " selected: " + chosen);
            page.waitForTimeout(800);
            return true;
        } catch (PlaywrightException e) {
            System.out.println(label + " dropdown not selected: " + firstLine(e));
            return false;
        }
    }

    // every visible required dropdown that is still on "--Select--" gets its first real option
    private void fillRequiredDropdowns() {
        try {
            for (Locator select : page.locator("select[data-required='true']").all()) {
                try {
                    if (!select.isVisible()) {
                        continue;
                    }
                    Object index = select.evaluate("el => el.selectedIndex");
                    int count = select.locator("option").count();
                    if (index instanceof Number && ((Number) index).intValue() <= 0 && count > 1) {
                        String id = String.valueOf(select.getAttribute("id"));
                        select.selectOption(new SelectOption().setIndex(1));
                        Object chosen = select.evaluate("el => el.options[el.selectedIndex].text");
                        System.out.println("Required dropdown " + id + " -> " + chosen);
                    }
                } catch (PlaywrightException e) {
                    System.out.println("Required dropdown skipped: " + firstLine(e));
                }
            }
        } catch (PlaywrightException ignored) { }
    }

    // red messages such as "Please select Account Type to proceed"
    private List<String> validationMessages() {
        List<String> found = new ArrayList<>();
        try {
            for (Locator l : page.locator(
                    "xpath=//*[not(*) and contains(normalize-space(.),'to proceed')]").all()) {
                if (l.isVisible()) {
                    String t = l.innerText().replaceAll("\\s+", " ").trim();
                    if (!t.isEmpty() && !found.contains(t)) {
                        found.add(t);
                    }
                }
            }
        } catch (PlaywrightException ignored) { }
        return found;
    }

    // select a footer dropdown by option value and print what it shows afterwards
    private void chooseFooterOption(String selector, String value, String label) {
        Locator select = locate(selector);
        try {
            select.scrollIntoViewIfNeeded();
            select.selectOption(value, new Locator.SelectOptionOptions().setTimeout(8000));
        } catch (PlaywrightException e) {
            System.out.println(label + ": selectOption failed (" + firstLine(e)
                    + "), setting the value directly");
            select.evaluate("(el, v) => { el.value = v;"
                    + " el.dispatchEvent(new Event('change', { bubbles: true })); }", value);
        }
        Object chosen = select.evaluate(
                "el => el.selectedIndex >= 0 ? el.options[el.selectedIndex].text : '(nothing)'");
        System.out.println(label + " selected: " + chosen);
    }

    // where the Save & Send button is, and which element is really on top of it
    private void describeButton(Locator button) {
        try {
            Object info = button.evaluate("el => { const r = el.getBoundingClientRect();"
                    + " const x = r.left + r.width / 2, y = r.top + r.height / 2;"
                    + " const top = document.elementFromPoint(x, y);"
                    + " const name = top ? (top.tagName + (top.id ? '#' + top.id : '')"
                    + " + (top.className ? '.' + String(top.className).split(' ').join('.') : '')) : 'none';"
                    + " return 'rect top=' + Math.round(r.top) + ' left=' + Math.round(r.left)"
                    + " + ' w=' + Math.round(r.width) + ' h=' + Math.round(r.height)"
                    + " + ' | window=' + window.innerWidth + 'x' + window.innerHeight"
                    + " + ' | element on top: ' + name + ' | same as button=' + (top === el); }");
            System.out.println("Save & Send button position: " + info);
        } catch (PlaywrightException e) {
            System.out.println("Save & Send button position unknown: " + firstLine(e));
        }
    }

    // ---------- popups ----------

    // true while the warning (Yes / Cancel) or the message (OK) popup is on screen
    private boolean popupShown() {
        try {
            return page.locator(popupButton).count() > 0 || page.locator(popupCancel).count() > 0;
        } catch (PlaywrightException e) {
            return false;
        }
    }

    private String popupText() {
        try {
            Locator content = page.locator("#globalPopup:visible .popupDialogCont").first();
            if (content.count() > 0) {
                return content.innerText().replaceAll("\\s+", " ").trim();
            }
        } catch (PlaywrightException ignored) { }
        return "";
    }

    // ---------- Save & Send ----------

    // Salary Mode + Account Type first options, then the footer: Accepted, Regular Income, Save & Send
    public void acceptAndSend() {
        step("Salary Mode / Account Type first options, then Accepted + Regular Income, then Save & Send");
        selectFirstOption(salaryModeDropdown, "Salary Mode");
        selectFirstOption(accountTypeDropdown, "Account Type");
        fillRequiredDropdowns();

        int pauseMs = Integer.parseInt(env("ADMIN_PAUSE_MS", "3000"));

        for (int attempt = 1; attempt <= 3; attempt++) {
            step("footer: Accepted, Regular Income, Save & Send (attempt " + attempt + ")");
            page.evaluate("window.scrollTo(0, document.body.scrollHeight)");
            page.waitForTimeout(500);

            chooseFooterOption(statusDropdown, "Accepted", "Verification status");
            chooseFooterOption(incomeStatusDropdown, "RegularIncome", "Income verification status");
            page.waitForTimeout(pauseMs);   // time to watch the page

            Locator button = locate(saveAndSend);
            button.scrollIntoViewIfNeeded();
            System.out.println("Save & Send button visible: " + button.isVisible());
            describeButton(button);
            page.screenshot(new Page.ScreenshotOptions()
                    .setPath(Paths.get("target/admin-before-save.png")));

            postsAfterClick.set(0);
            capture.set(true);
            click(button);
            System.out.println("Save & Send clicked (attempt " + attempt + ")");

            // wait up to 10s for a popup, a save request or a page change
            for (int i = 0; i < 10; i++) {
                if (popupShown() || postsAfterClick.get() > 0 || !anyVisible(statusDropdown)) {
                    break;
                }
                page.waitForTimeout(1000);
            }
            page.waitForTimeout(1000);
            capture.set(false);

            if (popupShown()) {
                System.out.println("ADMIN: a popup appeared after Save & Send");
                return;   // confirmPopups() answers it
            }
            if (!anyVisible(statusDropdown)) {
                return;   // the verification page is gone: saved
            }
            List<String> messages = validationMessages();
            if (postsAfterClick.get() > 0 && messages.isEmpty()) {
                System.out.println("ADMIN: " + postsAfterClick.get()
                        + " save request(s) sent after Save & Send");
                return;
            }
            for (String m : messages) {
                System.out.println("ADMIN VALIDATION: " + m);
            }
            fillRequiredDropdowns();
            selectFirstOption(accountTypeDropdown, "Account Type");
        }

        if (postsTotal.get() > 0) {
            System.out.println("WARNING: the page still shows validation messages, "
                    + "but save requests were sent (see ADMIN POST lines)");
            return;
        }
        dumpState("save did not go through");
        throw new IllegalStateException("Save & Send did not submit the verification after 3 attempts "
                + "(see the ADMIN VALIDATION lines and target\\admin-before-save.png)");
    }

    // After Save & Send: the warning popup (Yes / Cancel), then the message popup (OK)
    public void confirmPopups() {
        step("popups after Save & Send: click Yes on the warning, then OK on the message");
        boolean successSeen = false;
        int clicks = 0;
        long end = System.currentTimeMillis() + 60000;

        while (System.currentTimeMillis() < end && clicks < 5) {
            if (page.locator(popupButton).count() == 0) {
                if (successSeen) {
                    break;
                }
                page.waitForTimeout(500);   // the next popup is on its way
                continue;
            }

            Locator button = page.locator(popupButton).first();
            String label = button.innerText().replaceAll("\\s+", " ").trim();
            String text = popupText();
            System.out.println("ADMIN POPUP: " + text + " [button: " + label + "]");
            if (text.toLowerCase().contains("updated successfully")) {
                successSeen = true;
                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(Paths.get("target/admin-success-popup.png")));
            }

            page.waitForTimeout(1000);   // a moment to see it
            click(button);
            clicks++;
            System.out.println("ADMIN POPUP: clicked " + label);
            page.waitForTimeout(1500);

            if (successSeen) {
                // wait until the message popup has closed
                for (int i = 0; i < 10 && popupShown(); i++) {
                    page.waitForTimeout(1000);
                }
                break;
            }
        }

        if (!successSeen) {
            dumpState("success popup was not seen");
            throw new IllegalStateException("The popup 'Verification details has been updated "
                    + "successfully' did not appear after Save & Send");
        }
        System.out.println("ADMIN: verification saved (success popup confirmed)");
    }

    public void waitForResult() {
        step("waiting for the result after the popups");
        long end = System.currentTimeMillis() + 30000;
        boolean left = false;
        while (System.currentTimeMillis() < end) {
            if (!anyVisible(statusDropdown)) {
                left = true;
                break;
            }
            page.waitForTimeout(1000);
        }
        page.waitForTimeout(2000);
        System.out.println(left ? "ADMIN: left the verification page"
                                : "ADMIN: still on the verification page after 30s");
        for (String m : validationMessages()) {
            System.out.println("ADMIN VALIDATION: " + m);
        }
        System.out.println("ADMIN RESULT TEXT: " + bodyText(300));
        page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get("target/admin-after-save.png")));
        System.out.println("ADMIN URL: " + page.url());
    }
}