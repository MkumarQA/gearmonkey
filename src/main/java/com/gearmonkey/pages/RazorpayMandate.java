package com.gearmonkey.pages;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

public class RazorpayMandate {

    // the field is a readonly input: <input name="bank_account.account_type" placeholder="Type of Bank Account" readonly>
    private static final String ACCOUNT_TYPE_INPUT = "input[name='bank_account.account_type']";
    private static final String SAVINGS_OPTION = "div[role='button']:has-text('Savings Account')";
    private static final String CURRENT_OPTION = "div[role='button']:has-text('Current Account')";
    // the "Thank you! Your E-Mandate has been Registered" page has <a class="... popupDialogYes LgBtnGreen">OK</a>
    private static final String OK_BUTTON = "a.popupDialogYes.LgBtnGreen, button:text-is('OK'), button:text-is('Ok'),"
            + " a:text-is('OK'), a:text-is('Ok'), input[value='OK'], input[value='Ok'],"
            + " [role='button']:text-is('OK'), [role='button']:text-is('Ok')";

    // lists the visible controls of a frame (what the checkout really contains)
    private static final String DUMP_CONTROLS = """
            () => {
              const out = [];
              const nodes = document.querySelectorAll(
                'input, select, textarea, label, button, [role=button], [role=combobox], [role=listbox], [role=option]');
              for (const e of nodes) {
                if (e.offsetParent === null) { continue; }
                const r = e.getBoundingClientRect();
                if (r.width === 0 || r.height === 0) { continue; }
                out.push(e.tagName.toLowerCase()
                  + ' id=' + (e.id || '')
                  + ' name=' + (e.getAttribute('name') || '')
                  + ' placeholder=[' + (e.getAttribute('placeholder') || '') + ']'
                  + ' aria=[' + (e.getAttribute('aria-label') || '') + ']'
                  + ' role=' + (e.getAttribute('role') || '')
                  + ' text=[' + (e.innerText || '').replace(/\\s+/g, ' ').trim().substring(0, 40) + ']');
                if (out.length >= 40) { break; }
              }
              return out.join('\\n');
            }
            """;

    private final Page startPage;
    private final BrowserContext context;
    private Page page;
    private final AtomicReference<String> lastAlert = new AtomicReference<>(null);

    public RazorpayMandate(Page page) {
        this.startPage = page;
        this.context = page.context();
        this.page = page;
        // a native alert may be the "OK": it is recorded here and accepted
        page.onDialog(d -> recordAlert(d.message(), d));
        context.onPage(p -> p.onDialog(d -> recordAlert(d.message(), d)));
    }

    private void recordAlert(String message, com.microsoft.playwright.Dialog dialog) {
        System.out.println("MANDATE ALERT (" + dialog.type() + "): " + message);
        lastAlert.set(message);
        try {
            dialog.accept();
        } catch (RuntimeException ignored) { }
    }

    // ---------- whole stage ----------
    // after the OK page the customer is logged out and logs in again; returns the page after the login

    public Page completeMandate(String mobile, String loginUrl) throws Exception {
        try {
            clickEmandate();
            waitForRazorpay();
            chooseSavingsAccount();
            chooseDebitCard();
            authenticate();
            continueToBank();
            clickSuccess();
            clickOk();
        } catch (RuntimeException e) {
            System.out.println("MANDATE FAILED: " + e.getMessage());
            describePages("failure");
            throw e;
        }
        return CustomerSession.logoutAndRelogin(mainPage(), mobile, loginUrl);
    }

    private Page mainPage() {
        if (!startPage.isClosed()) {
            return startPage;
        }
        for (Page p : context.pages()) {
            if (!p.isClosed()) {
                return p;
            }
        }
        return context.newPage();
    }

    // ---------- helpers ----------

    private static void step(String text) {
        System.out.println("MANDATE STEP: " + text);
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
            if (!startPage.isClosed()) {
                startPage.waitForTimeout(ms);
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

    private Page pageWithUrl(String part) {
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

    private void describePages(String label) {
        int n = 0;
        for (Page p : context.pages()) {
            n++;
            try {
                if (p.isClosed()) {
                    continue;
                }
                System.out.println("MANDATE TAB " + n + " (" + label + "): " + p.url());
                System.out.println("MANDATE TAB " + n + " TEXT: " + bodyText(p, 300));
                System.out.println("MANDATE TAB " + n + " FRAMES: " + p.frames().size());
                screenshot(p, "target/mandate-" + label + "-tab" + n + ".png");
            } catch (RuntimeException ignored) { }
        }
    }

    // the visible controls of every frame: id, placeholder, aria-label, text
    private void dumpFrames(String label) {
        int n = 0;
        for (Page p : context.pages()) {
            if (p.isClosed()) {
                continue;
            }
            for (Frame f : p.frames()) {
                n++;
                try {
                    String text = String.valueOf(f.evaluate(DUMP_CONTROLS));
                    System.out.println("MANDATE FRAME " + n + " (" + label + "): " + f.url());
                    if (!text.isBlank() && !"null".equals(text)) {
                        for (String line : text.split("\n")) {
                            System.out.println("MANDATE    " + line);
                        }
                    }
                } catch (RuntimeException e) {
                    System.out.println("MANDATE FRAME " + n + " (" + label + "): " + f.url() + " (not readable)");
                }
            }
        }
    }

    // first visible match in any frame of any open tab (the Razorpay checkout lives in a frame)
    private Locator findVisible(String selector) {
        for (Page p : context.pages()) {
            if (p.isClosed()) {
                continue;
            }
            for (Frame f : p.frames()) {
                try {
                    Locator all = f.locator(selector);
                    int n = Math.min(all.count(), 20);
                    for (int i = 0; i < n; i++) {
                        Locator one = all.nth(i);
                        if (one.isVisible()) {
                            return one;
                        }
                    }
                } catch (RuntimeException ignored) { }
            }
        }
        return null;
    }

    // waits until one of the selectors is visible somewhere; fails with a state dump otherwise
    private Locator waitForVisible(int timeoutMs, String what, String... selectors) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            for (String selector : selectors) {
                Locator found = findVisible(selector);
                if (found != null) {
                    return found;
                }
            }
            pause(500);
        }
        System.out.println("MANDATE: '" + what + "' not found within " + timeoutMs / 1000
                + "s. Open tabs: " + openUrls());
        dumpFrames("missing");
        describePages("missing");
        throw new IllegalStateException("Not found: " + what);
    }

    // ---------- 1. E-Mandate page ----------

    private void clickEmandate() {
        step("1 - E-Mandate page: click E-MANDATE");
        Locator button = waitForVisible(90000, "E-MANDATE button (#proceedToEmandate)",
                "#proceedToEmandate", "button:has-text('E-MANDATE')");
        System.out.println("MANDATE: E-Mandate page reached. URL: " + page.url());
        screenshot(page, "target/mandate-emandate-page.png");
        pause(1500);
        click(button);
        System.out.println("MANDATE: E-MANDATE clicked");
    }

    // ---------- 2. Razorpay page ----------

    private void addVisible(List<Locator> list, Locator all) {
        int n = Math.min(all.count(), 10);
        for (int i = 0; i < n; i++) {
            Locator one = all.nth(i);
            if (one.isVisible()) {
                list.add(one);
            }
        }
    }

    // every visible element that could be the "Type of Bank Account" field; the exact input comes first
    private List<Locator> accountTypeFieldCandidates() {
        List<Locator> list = new ArrayList<>();
        Pattern typeOfBank = Pattern.compile("type of bank", Pattern.CASE_INSENSITIVE);
        for (Page pg : context.pages()) {
            if (pg.isClosed()) {
                continue;
            }
            for (Frame f : pg.frames()) {
                try {
                    addVisible(list, f.locator(ACCOUNT_TYPE_INPUT));
                    addVisible(list, f.getByPlaceholder(typeOfBank));
                    addVisible(list, f.getByLabel(typeOfBank));
                    addVisible(list, f.getByText(typeOfBank));
                    addVisible(list, f.locator("label:has-text('Type of Bank')"));
                } catch (RuntimeException ignored) { }
            }
        }
        return list;
    }

    private void waitForAccountTypeField() {
        long start = System.currentTimeMillis();
        boolean dumped = false;
        while (System.currentTimeMillis() - start < 60000) {
            List<Locator> candidates = accountTypeFieldCandidates();
            if (!candidates.isEmpty()) {
                System.out.println("MANDATE: the Type of Bank Account field is there ("
                        + candidates.size() + " matching element(s))");
                return;
            }
            if (!dumped && System.currentTimeMillis() - start > 25000) {
                dumped = true;
                System.out.println("MANDATE: the field is still not found after 25s; the checkout contains:");
                dumpFrames("waiting");
                screenshot(page, "target/mandate-razorpay-waiting.png");
            }
            pause(1000);
        }
        dumpFrames("no-field");
        describePages("no-field");
        throw new IllegalStateException("Not found: Type of Bank Account field "
                + "(see the MANDATE FRAME lines above for what the checkout contains)");
    }

    private void waitForRazorpay() {
        step("2 - Razorpay: wait for the page to load");
        boolean opened = waitUntil(() -> pageWithUrl("InitiateRazorPayWebViewByRequestID") != null
                || pageWithUrl("razorpay.com") != null, 90000);
        if (!opened) {
            describePages("no-razorpay");
            throw new IllegalStateException("The Razorpay page did not open. Open tabs: " + openUrls());
        }
        Page p = pageWithUrl("InitiateRazorPayWebViewByRequestID");
        page = p != null ? p : pageWithUrl("razorpay.com");
        System.out.println("MANDATE: Razorpay page opened. URL: " + page.url());
        page.onRequestFailed(r -> {
            if (r.url().contains("razorpay")) {
                System.out.println("MANDATE REQUEST FAILED: " + r.url() + " - " + r.failure());
            }
        });

        pause(10000);   // the checkout needs about 10 seconds to load
        waitForAccountTypeField();
        screenshot(page, "target/mandate-razorpay.png");
        System.out.println("MANDATE: the Razorpay checkout is loaded");
    }

    // ---------- 3. Type of Bank Account = Savings Account ----------

    private String accountTypeValue() {
        try {
            Locator input = findVisible(ACCOUNT_TYPE_INPUT);
            return input == null ? "" : input.inputValue();
        } catch (RuntimeException e) {
            return "";
        }
    }

    // opens the Savings Account / Current Account list: click, forced click, click on the label, Enter
    private boolean openAccountTypeList() {
        if (findVisible(SAVINGS_OPTION) != null) {
            return true;   // already open
        }
        for (Locator field : accountTypeFieldCandidates()) {
            for (int way = 1; way <= 4; way++) {
                try {
                    if (way == 1) {
                        field.click(new Locator.ClickOptions().setTimeout(4000));
                    } else if (way == 2) {
                        field.click(new Locator.ClickOptions().setForce(true).setTimeout(4000));
                    } else if (way == 3) {
                        field.evaluate("el => { const t = el.closest('label') || el; t.click(); }");
                    } else {
                        field.focus();
                        field.press("Enter");
                    }
                } catch (PlaywrightException e) {
                    System.out.println("MANDATE: opening the list, way " + way + " failed ("
                            + String.valueOf(e.getMessage()).split("\n")[0] + ")");
                    continue;
                }
                if (waitUntil(() -> findVisible(SAVINGS_OPTION) != null, 2500)) {
                    System.out.println("MANDATE: the account type list is open (way " + way + ")");
                    return true;
                }
            }
        }
        return false;
    }

    private void chooseSavingsAccount() {
        step("3 - Type of Bank Account: Savings Account");
        if (!openAccountTypeList()) {
            dumpFrames("no-dropdown");
            describePages("no-dropdown");
            throw new IllegalStateException("The Type of Bank Account list did not open (no Savings Account option)");
        }
        screenshot(page, "target/mandate-account-type-open.png");

        boolean selected = false;
        for (int way = 1; way <= 3 && !selected; way++) {
            Locator option = findVisible(SAVINGS_OPTION);
            if (option == null) {
                break;   // the list is already closed
            }
            try {
                if (way == 1) {
                    option.click(new Locator.ClickOptions().setTimeout(5000));
                } else if (way == 2) {
                    option.locator("xpath=ancestor::label[1]").first()
                            .click(new Locator.ClickOptions().setTimeout(5000));
                } else {
                    option.locator("xpath=ancestor::label[1]//input[@type='radio']").first()
                            .evaluate("el => el.click()");
                }
            } catch (PlaywrightException e) {
                System.out.println("MANDATE: Savings Account click way " + way + " failed ("
                        + String.valueOf(e.getMessage()).split("\n")[0] + ")");
            }
            // selected when the field shows Savings Account or the list has closed
            selected = waitUntil(() -> accountTypeValue().toLowerCase().contains("saving")
                    || findVisible(CURRENT_OPTION) == null, 3000);
            if (!selected) {
                System.out.println("MANDATE: the list is still open after click way " + way);
            }
        }
        if (!selected) {
            dumpFrames("savings-not-selected");
            screenshot(page, "target/mandate-savings-not-selected.png");
            throw new IllegalStateException("Savings Account could not be selected");
        }
        pause(1000);
        System.out.println("MANDATE: Savings Account selected (the field shows: '" + accountTypeValue() + "')");
        if (findVisible("text=Please select a bank account type") != null) {
            System.out.println("WARNING: 'Please select a bank account type' is still shown");
        }
    }

    // ---------- 4. Debit Card ----------

    private void chooseDebitCard() {
        step("4 - Authenticate using: Debit Card");
        Locator debit = waitForVisible(30000, "Debit Card option",
                "div[role='button']:has-text('Debit Card')", "span.font-medium:has-text('Debit Card')",
                "text=\"Debit Card\"");
        click(debit);
        pause(1000);
        System.out.println("MANDATE: Debit Card clicked");
    }

    // ---------- 5. Authenticate ----------

    private void authenticate() {
        step("5 - Authenticate");
        Locator button = waitForVisible(30000, "Authenticate button",
                "button[type='submit']:has-text('Authenticate')", "button:has-text('Authenticate')");
        pause(1000);
        screenshot(page, "target/mandate-before-authenticate.png");
        click(button);
        System.out.println("MANDATE: Authenticate clicked");
    }

    // ---------- 6. Bank verification needed: Continue ----------

    private void continueToBank() {
        step("6 - 'Bank verification needed': wait for Continue, then click it");
        Locator cont = waitForVisible(90000, "Continue button ('Bank verification needed')",
                "button:has-text('Continue')");
        pause(1000);
        screenshot(page, "target/mandate-continue.png");
        click(cont);
        System.out.println("MANDATE: Continue clicked");
    }

    // ---------- 7. Razorpay demo bank page (opens in its own window): Success ----------

    private void clickSuccess() {
        step("7 - Razorpay demo bank page: Success");
        Locator success = waitForVisible(90000, "Success button on the Razorpay bank page",
                "button.success", "button[data-val='S']");
        System.out.println("MANDATE: the Razorpay bank page is open. Tabs: " + openUrls());
        pause(1000);
        screenshot(pageWithUrl("razorpay.com/v1/gateway") != null ? pageWithUrl("razorpay.com/v1/gateway") : page,
                "target/mandate-bank-page.png");
        click(success);
        System.out.println("MANDATE: Success clicked");
    }

    // ---------- 8. back on fponline: OK ----------

    private void clickOk() {
        step("8 - wait for the application page ('E-Mandate has been Registered'), then click OK");
        lastAlert.set(null);
        long start = System.currentTimeMillis();
        long lastPrint = 0;

        while (System.currentTimeMillis() - start < 90000) {
            Locator ok = findVisible(OK_BUTTON);
            if (ok != null) {
                Page fp = pageWithUrl("fponline.finextqa.xyz");
                if (fp != null) {
                    page = fp;
                }
                System.out.println("MANDATE: the OK page is displayed: " + bodyText(page, 160));
                System.out.println("MANDATE: tabs: " + openUrls());
                pause(1000);
                screenshot(page, "target/mandate-ok-page.png");
                click(ok);
                System.out.println("MANDATE: OK clicked");
                pause(3000);
                finish();
                return;
            }
            if (lastAlert.get() != null) {
                System.out.println("MANDATE: an alert was shown and accepted (OK): " + lastAlert.get());
                pause(3000);
                finish();
                return;
            }
            if (System.currentTimeMillis() - lastPrint > 10000) {
                lastPrint = System.currentTimeMillis();
                System.out.println("MANDATE +" + (System.currentTimeMillis() - start) / 1000 + "s | tabs: "
                        + openUrls() + " | " + bodyText(page, 120));
            }
            pause(1000);
        }
        dumpFrames("no-ok");
        describePages("no-ok");
        throw new IllegalStateException("The OK button did not appear within 90s after Success. Open tabs: " + openUrls());
    }

    private void finish() {
        for (Page p : context.pages()) {
            try {
                if (!p.isClosed()) {
                    System.out.println("MANDATE: after OK: " + p.url() + " | " + bodyText(p, 250));
                    screenshot(p, "target/mandate-final.png");
                }
            } catch (RuntimeException ignored) { }
        }
    }
}