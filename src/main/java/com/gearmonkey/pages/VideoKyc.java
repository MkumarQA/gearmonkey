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
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class VideoKyc {

    private static final List<String> PERMISSIONS = List.of("camera", "microphone", "geolocation");
    private static final String QUEUE_SEARCH = "#responsive-datatable_filter input[type='search']";

    // true while the customer must stay on the Video KYC page (until the agent has connected)
    private static final ThreadLocal<AtomicBoolean> STAY_ON_PAGE = ThreadLocal.withInitial(AtomicBoolean::new);

    private final Page page;   // the agent's page
    private final AtomicBoolean taskCompletedSeen = new AtomicBoolean(false);
    private final AtomicInteger locationAlerts = new AtomicInteger(0);

    private VideoKyc(Page page) {
        this.page = page;
        // native alerts: log them and press OK ("Task completed." after Finish,
        // "customer location is not available" when Save & Next is clicked too early)
        page.onDialog(d -> {
            String message = String.valueOf(d.message());
            System.out.println("VKYC AGENT DIALOG (" + d.type() + "): " + message);
            String lower = message.toLowerCase();
            if (lower.contains("task completed")) {
                taskCompletedSeen.set(true);
            }
            if (lower.contains("location is not available")) {
                locationAlerts.incrementAndGet();
            }
            try {
                d.accept();
            } catch (PlaywrightException ignored) { }
        });
    }

    // ---------- whole flow ----------
    // needs in .env: LENDEZ_USER, LENDEZ_PASSWORD and $env:LENDEZ_URL
    public static Page complete(Page customerPage, long customerId) {
        return complete(customerPage, customerId, false);
    }

    // extended = true: the 13-step wizard of testcase2 (VideoKycExtended) instead of the short one
    public static Page complete(Page customerPage, long customerId, boolean extended) {
        String url = Env.get("LENDEZ_URL");
        String user = Env.get("LENDEZ_USER");
        String password = Env.get("LENDEZ_PASSWORD");

        // permissions, location, fake camera, logging: nothing is clicked yet
        prepareCustomer(customerPage);

        BrowserContext agentContext = customerPage.context().browser().newContext(
                RecordedSession.fitWindow(new Browser.NewContextOptions(), 1600, 900)
                        .setPermissions(PERMISSIONS)
                        .setGeolocation(VkycLocation.current()));
        VkycMedia.install(agentContext);
        agentContext.onClose(c -> System.out.println("VKYC AGENT: browser context closed"));
        Page agent = agentContext.newPage();
        agent.onClose(p -> System.out.println("VKYC AGENT: page closed (last URL " + p.url() + ")"));
        VideoKyc vkyc = new VideoKyc(agent);

        Page customerVkyc = customerPage;
        try {
            // 1. the agent goes first: log in and wait on the Pending VKYC queue
            vkyc.open(url);
            vkyc.login(user, password);
            vkyc.openPendingVkyc();

            // 2. the customer starts Video KYC and stays on the page until the agent connects
            customerVkyc = startCustomer(customerPage);
            waitForAgentScreen(customerVkyc);

            // 3. the agent joins right away and completes the steps
            vkyc.joinCustomer(customerId);
            STAY_ON_PAGE.get().set(false);
            if (extended) {
                new VideoKycExtended(agent).run();
                // the alert after Finish is accepted by the dialog handler in the constructor
                System.out.println(vkyc.taskCompletedSeen.get()
                        ? "VKYC SUCCESS: 'Task completed.' alert received and accepted."
                        : "WARNING: no 'Task completed.' alert was seen after the extended Video KYC");
            } else {
                vkyc.runSteps();
            }
        } catch (RuntimeException e) {
            System.out.println("VKYC AGENT FAILED at URL: " + agent.url() + " (closed=" + agent.isClosed() + ")");
            System.out.println("VKYC AGENT PAGE TEXT: " + bodyText(agent, 300));
            System.out.println("VKYC AGENT: step on screen: '" + vkyc.currentTask() + "', customer location on the agent screen: '"
                    + vkyc.geoLocationText() + "'");
            screenshot(agent, "target/vkyc-agent-failure.png");
            System.out.println("VKYC CUSTOMER URL: " + customerVkyc.url() + " (closed=" + customerVkyc.isClosed() + ")");
            System.out.println("VKYC CUSTOMER PAGE TEXT: " + bodyText(customerVkyc, 300));
            screenshot(customerVkyc, "target/vkyc-customer-failure.png");
            throw e;
        } finally {
            STAY_ON_PAGE.get().set(false);
            agentContext.close();
            System.out.println("VKYC: agent window closed");
        }

        showCustomerResult(customerVkyc);
        return customerVkyc;
    }

    // ---------- helpers ----------

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? fallback : value;
    }

    private static String firstLine(Exception e) {
        return String.valueOf(e.getMessage()).split("\n")[0];
    }

    private static void step(String text) {
        System.out.println("VKYC STEP: " + text);
    }

    // text of the page, including text inside frames
    private static String bodyText(Page p, int max) {
        if (p.isClosed()) {
            return "(page is closed)";
        }
        StringBuilder sb = new StringBuilder();
        try {
            for (Frame f : p.frames()) {
                try {
                    String t = f.locator("body").innerText(new Locator.InnerTextOptions().setTimeout(3000))
                            .replaceAll("\\s+", " ").trim();
                    if (!t.isEmpty()) {
                        if (sb.length() > 0) {
                            sb.append(" || ");
                        }
                        sb.append(t);
                    }
                } catch (RuntimeException ignored) { }
                if (sb.length() >= max) {
                    break;
                }
            }
        } catch (RuntimeException e) {
            return "(page text unavailable)";
        }
        String body = sb.toString();
        return body.substring(0, Math.min(body.length(), max));
    }

    private static void screenshot(Page p, String path) {
        try {
            p.screenshot(new Page.ScreenshotOptions().setPath(Paths.get(path)));
        } catch (RuntimeException ignored) { }
    }

    private static void waitVisible(Locator l, int timeoutMs) {
        l.waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.VISIBLE).setTimeout(timeoutMs));
    }

    
private static void click(Locator locator) {

    try {
        locator.click(
            new Locator.ClickOptions()
                .setTimeout(10000)
        );

    } catch (PlaywrightException e) {

        String message = String.valueOf(e.getMessage());

        // Do not reuse a locator after its frame has detached.
        if (message.contains("Frame was detached")
                || message.contains("Execution context was destroyed")
                || message.contains("Target closed")) {

            System.out.println(
                "VKYC: Frame/navigation changed during click. "
                + "Not retrying with a stale locator."
            );

            throw e;
        }

        System.out.println(
            "VKYC: Click failed: "
            + message.split("\n")[0]
        );

        throw e;
    }
}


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

    private static int visibleCount(Locator l) {
        int n = 0;
        for (Locator one : l.all()) {
            try {
                if (one.isVisible()) {
                    n++;
                }
            } catch (PlaywrightException ignored) { }
        }
        return n;
    }

    // ---------- customer side ----------

    // permissions, location, fake camera and logging; nothing is clicked
    private static void prepareCustomer(Page customerPage) {
        BrowserContext ctx = customerPage.context();
        ctx.grantPermissions(PERMISSIONS);
        VkycLocation.apply(customerPage);
        VkycMedia.install(ctx);
        System.out.println("VKYC CUSTOMER: camera, microphone and location permissions granted");
        attachCustomerListeners(customerPage);
        ctx.onPage(VideoKyc::attachCustomerListeners);   // also covers new tabs
    }

    private static void attachCustomerListeners(Page p) {
        VkycMedia.watch(p);
        traceNavigation(p, "CUSTOMER");
        p.onClose(pg -> System.out.println("VKYC CUSTOMER: page closed (last URL " + pg.url() + ")"));
        p.onDialog(d -> {
            // while waiting for the agent, a "leave this page?" prompt is declined: the page stays
            if ("beforeunload".equals(d.type()) && STAY_ON_PAGE.get().get()) {
                System.out.println("VKYC CUSTOMER: the page tried to leave (beforeunload) - staying on the page");
                try {
                    d.dismiss();
                } catch (PlaywrightException ignored) { }
                return;
            }
            System.out.println("VKYC CUSTOMER DIALOG (" + d.type() + "): " + d.message());
            try {
                d.accept();
            } catch (PlaywrightException ignored) { }
        });
    }

    // prints every main-page navigation and redirect, so a logout can be traced to its cause
    private static void traceNavigation(Page p, String label) {
        long t0 = System.currentTimeMillis();
        p.onFrameNavigated(f -> {
            if (f == p.mainFrame()) {
                System.out.println("VKYC " + label + " NAVIGATED +" + (System.currentTimeMillis() - t0) / 1000
                        + "s -> " + f.url());
            }
        });
        p.onResponse(r -> {
            try {
                if (r.request().isNavigationRequest() && r.request().frame() == p.mainFrame()) {
                    String location = r.headers().get("location");
                    System.out.println("VKYC " + label + " NAVIGATION " + r.status() + " " + r.url()
                            + (location == null ? "" : " -> " + location));
                }
            } catch (RuntimeException ignored) { }
        });
    }

    // clicks Start Video KYC and returns the compatibility page
    private static Page startCustomer(Page customerPage) {
        BrowserContext ctx = customerPage.context();

        Locator start = customerPage.locator("#videoKYCbtn");
        try {
            waitVisible(start, 60000);
        } catch (PlaywrightException e) {
            System.out.println("VKYC CUSTOMER: Start Video KYC button not visible. URL: "
                    + customerPage.url() + " | " + bodyText(customerPage, 300));
            throw new IllegalStateException("The Start Video KYC button (#videoKYCbtn) did not appear");
        }
        System.out.println("VKYC CUSTOMER: clicking Start Video KYC");
        click(start);

        // the compatibility page opens in this tab (or a new one)
        Page[] found = new Page[1];
        boolean opened = waitUntil(customerPage, () -> {
            for (Page pg : ctx.pages()) {
                if (pg.url().contains("VKYCIndexFromMobileView")) {
                    found[0] = pg;
                    return true;
                }
            }
            return false;
        }, 60000);
        if (!opened) {
            System.out.println("VKYC CUSTOMER: the compatibility page did not open. URL: "
                    + customerPage.url() + " | " + bodyText(customerPage, 300));
            screenshot(customerPage, "target/vkyc-customer-no-compat.png");
            throw new IllegalStateException("Start Video KYC did not open the VKYC compatibility page");
        }

        STAY_ON_PAGE.get().set(true);   // from now on the customer page is not allowed to leave
        System.out.println("VKYC CUSTOMER: compatibility page opened. URL: " + found[0].url());
        return found[0];
    }

    private static boolean clickRetryNow(Page p) {
        for (Frame f : p.frames()) {
            try {
                Locator retry = f.getByText("Retry Now").first();
                if (retry.isVisible()) {
                    click(retry);
                    return true;
                }
            } catch (PlaywrightException ignored) { }
        }
        return false;
    }

    // camera / location / network checks, then "Waiting for agent to connect..."
    private static void waitForAgentScreen(Page vkyc) {
        long start = System.currentTimeMillis();
        long end = start + 120000;
        long lastRetry = 0;
        long blankSince = 0;
        boolean diagnosed = false;
        String last = "";
        int tick = 0;

        while (System.currentTimeMillis() < end) {
            tick++;
            try {
                if (vkyc.isClosed()) {
                    throw new IllegalStateException("The customer page was closed while waiting for the agent screen");
                }
                String address = vkyc.url();
                if (address.contains("fnhrefurl") || address.contains("InitiateGearMonkeyCustomerLogin")) {
                    screenshot(vkyc, "target/vkyc-customer-logged-out.png");
                    throw new IllegalStateException("The customer was sent to the login page (logged out) after "
                            + (System.currentTimeMillis() - start) / 1000 + "s: " + address
                            + " (see the VKYC CUSTOMER NAVIGATED / NAVIGATION lines above for the cause)");
                }

                String text = bodyText(vkyc, 4000);
                String shortText = text.substring(0, Math.min(text.length(), 160));
                if (!shortText.equals(last)) {
                    System.out.println("VKYC CUSTOMER +" + (System.currentTimeMillis() - start) / 1000
                            + "s | " + shortText);
                    last = shortText;
                }

                if (text.isEmpty()) {
                    if (blankSince == 0) {
                        blankSince = System.currentTimeMillis();
                    }
                    if (!diagnosed && System.currentTimeMillis() - blankSince > 25000) {
                        diagnosed = true;
                        System.out.println("VKYC CUSTOMER: the page has shown no text for 25s");
                        VkycMedia.diagnose(vkyc);
                        screenshot(vkyc, "target/vkyc-customer-blank.png");
                    }
                } else {
                    blankSince = 0;
                }

                if (text.toLowerCase().contains("waiting for agent")) {
                    vkyc.waitForTimeout(1000);
                    screenshot(vkyc, "target/vkyc-customer-waiting.png");
                    System.out.println("VKYC CUSTOMER: 'Waiting for agent to connect' is displayed (after "
                            + (System.currentTimeMillis() - start) / 1000 + "s)");
                    return;
                }
                if (System.currentTimeMillis() - lastRetry > 10000 && clickRetryNow(vkyc)) {
                    System.out.println("VKYC CUSTOMER: clicked Retry Now");
                    lastRetry = System.currentTimeMillis();
                }
                vkyc.mouse().move(200 + tick % 40, 300 + tick % 25);   // keeps idle timers alive
            } catch (PlaywrightException ignored) { }
            vkyc.waitForTimeout(1000);
        }

        VkycMedia.diagnose(vkyc);
        screenshot(vkyc, "target/vkyc-customer-stuck.png");
        System.out.println("VKYC CUSTOMER PAGE TEXT: " + bodyText(vkyc, 400));
        throw new IllegalStateException("The 'Waiting for agent to connect' screen did not appear within 120s "
                + "(see target\\vkyc-customer-stuck.png; camera / location check may have failed)");
    }

    private static void showCustomerResult(Page customerVkyc) {
        STAY_ON_PAGE.get().set(false);
        customerVkyc.bringToFront();
        waitUntil(customerVkyc, () -> customerVkyc.url().contains("CongratulationsILV1") || !customerVkyc.url().contains("VKYCIndexFromMobileView"), 90000);
        customerVkyc.waitForTimeout(3000);
        System.out.println("VKYC CUSTOMER back on the application. URL: " + customerVkyc.url());
        System.out.println("VKYC CUSTOMER PAGE TEXT: " + bodyText(customerVkyc, 300));
        screenshot(customerVkyc, "target/vkyc-customer-final.png");
    }

    // ---------- agent: finding elements (the interface lives in an iframe) ----------

    // all frames of the agent page, the Video KYC interface frame (.../agentindex) first
    private List<Frame> frames() {
        List<Frame> ordered = new ArrayList<>();
        for (Frame f : page.frames()) {
            if (f.url().toLowerCase().contains("agentindex")) {
                ordered.add(f);
            }
        }
        for (Frame f : page.frames()) {
            if (!ordered.contains(f)) {
                ordered.add(f);
            }
        }
        return ordered;
    }

    private String frameUrls() {
        StringBuilder sb = new StringBuilder();
        for (Frame f : page.frames()) {
            sb.append(f.url()).append(" ; ");
        }
        return sb.toString();
    }

    private int countAll(String selector) {
        int n = 0;
        for (Frame f : frames()) {
            try {
                n += f.locator(selector).count();
            } catch (PlaywrightException ignored) { }
        }
        return n;
    }

    // the first match in the first frame that has one (the interface frame first)
    private Locator find(String selector) {
        for (Frame f : frames()) {
            try {
                if (f.locator(selector).count() > 0) {
                    return f.locator(selector).first();
                }
            } catch (PlaywrightException ignored) { }
        }
        return page.mainFrame().locator(selector).first();
    }

    // waits until the selector matches in any frame and returns it
    private Locator waitForAny(String selector, int timeoutMs) {
        boolean found = waitUntil(page, () -> countAll(selector) > 0, timeoutMs);
        if (!found) {
            System.out.println("VKYC AGENT: '" + selector + "' not found within " + timeoutMs / 1000
                    + "s. Step on screen: '" + currentTask() + "'. Frames: " + frameUrls());
            screenshot(page, "target/vkyc-agent-missing.png");
            throw new IllegalStateException("Element not found in any frame: " + selector
                    + " (step on screen: '" + currentTask() + "')");
        }
        return find(selector);
    }

    // ---------- agent: login and queue ----------

    private void open(String url) {
        step("agent: open " + url);
        // show every page navigation with its status, so redirects and failures are visible
        page.onResponse(r -> {
            if (r.request().isNavigationRequest()) {
                System.out.println("VKYC AGENT NAVIGATION " + r.status() + " " + r.url());
            }
        });
        page.onRequestFailed(r -> {
            if (r.isNavigationRequest()) {
                System.out.println("VKYC AGENT NAVIGATION FAILED " + r.url() + " - " + r.failure());
            }
        });

        try {
            page.navigate(url, new Page.NavigateOptions()
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(60000));
        } catch (PlaywrightException e) {
            System.out.println("VKYC AGENT: navigation to " + url + " failed: " + firstLine(e));
            screenshot(page, "target/vkyc-agent-nav-failed.png");
            throw new IllegalStateException("The agent URL did not load: " + url + " (" + firstLine(e)
                    + "). Check VPN / network access to finextqa.xyz");
        }
        System.out.println("VKYC AGENT: loaded " + page.url() + " | title: " + page.title());

        try {
            waitVisible(page.locator("#Username"), 30000);
        } catch (PlaywrightException e) {
            System.out.println("VKYC AGENT PAGE TEXT: " + bodyText(page, 300));
            screenshot(page, "target/vkyc-agent-login-missing.png");
            throw new IllegalStateException(
                    "The agent login page did not show the Username field at " + page.url());
        }
        screenshot(page, "target/vkyc-agent-login.png");
    }

    private void login(String user, String password) {
        step("agent: login");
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
            waitVisible(page.locator("#menu-VKYC"), 30000);
        } catch (PlaywrightException e) {
            System.out.println("VKYC AGENT PAGE TEXT: " + bodyText(page, 300));
            screenshot(page, "target/vkyc-agent-login-failed.png");
            throw new IllegalStateException("Agent login did not reach the dashboard (wrong user or password?)");
        }
        System.out.println("VKYC AGENT: dashboard reached. URL: " + page.url());
    }

    private void dumpAgent(String reason) {
        try {
            System.out.println("VKYC AGENT STATE (" + reason + "): url=" + page.url());
            System.out.println("VKYC AGENT FRAMES: " + frameUrls());
            String[][] checks = {
                {"Pending VKYC menu", "#menu-VKYC"},
                {"queue search box", QUEUE_SEARCH},
                {"open popups", ".modal.show"},
                {"Join links", "a[onclick*='JoinVKYC2']"}
            };
            for (String[] c : checks) {
                Object visible = page.locator(c[1]).evaluateAll(
                        "els => els.filter(e => e.offsetParent !== null).length");
                System.out.println("   " + c[0] + ": total=" + page.locator(c[1]).count() + " visible=" + visible);
            }
            System.out.println("   PAGE TEXT: " + bodyText(page, 300));
            screenshot(page, "target/vkyc-agent-state.png");
        } catch (RuntimeException ignored) { }
    }

    // click "Pending VKYC" in the side menu: several ways, until the queue (search box) shows up
    private void openPendingVkyc() {
        step("agent: open Pending VKYC");
        Locator menu = page.locator("#menu-VKYC");
        waitVisible(menu, 30000);
        page.waitForTimeout(2000);   // let the dashboard scripts attach their click handlers

        for (int way = 1; way <= 5; way++) {
            try {
                switch (way) {
                    case 1:
                        menu.click(new Locator.ClickOptions().setTimeout(5000));
                        break;
                    case 2:
                        page.locator("#menu-VKYC .side-menu__label")
                                .click(new Locator.ClickOptions().setTimeout(4000));
                        break;
                    case 3:
                        page.locator("li.slide:has(#menu-VKYC)")
                                .click(new Locator.ClickOptions().setTimeout(4000));
                        break;
                    case 4:
                        menu.evaluate("el => { if (window.jQuery) { window.jQuery(el).trigger('click'); } }");
                        break;
                    default:
                        menu.evaluate("el => el.click()");
                        break;
                }
            } catch (PlaywrightException e) {
                System.out.println("VKYC AGENT: Pending VKYC click way " + way + " failed: " + firstLine(e));
            }
            if (waitUntil(page, () -> page.locator(QUEUE_SEARCH).first().isVisible(), 8000)) {
                System.out.println("VKYC AGENT: Pending VKYC queue open (click way " + way + ")");
                page.waitForTimeout(1500);
                return;
            }
            System.out.println("VKYC AGENT: the queue did not show after click way " + way);
        }
        dumpAgent("Pending VKYC did not open");
        throw new IllegalStateException("Clicking Pending VKYC (#menu-VKYC) did not open the queue");
    }

    private void joinCustomer(long customerId) {
        String id = String.valueOf(customerId);
        step("agent: Pending VKYC queue, search " + id + ", Join");
        Locator join = page.locator("a[onclick*='JoinVKYC2(" + id + ")'],"
                + " tr:has(td:text-is('" + id + "')) a:has-text('Join')").first();

        boolean listed = false;
        for (int attempt = 1; attempt <= 8 && !listed; attempt++) {
            openPendingVkyc();   // re-opening the menu refreshes the list
            Locator search = page.locator(QUEUE_SEARCH);
            search.fill("");
            search.pressSequentially(id, new Locator.PressSequentiallyOptions().setDelay(60));
            page.waitForTimeout(1500);
            try {
                waitVisible(join, 8000);
                listed = true;
            } catch (PlaywrightException e) {
                List<String> ids = page.locator("table#responsive-datatable tbody tr td:first-child")
                        .allInnerTexts();
                System.out.println("VKYC AGENT: customer " + id + " not in the queue yet (attempt "
                        + attempt + "), rows shown: " + ids);
                page.waitForTimeout(3000);
            }
        }
        if (!listed) {
            dumpAgent("customer not in the queue");
            throw new IllegalStateException("Customer " + id + " was not found in the Pending VKYC queue "
                    + "(is the customer on 'Waiting for agent to connect'?)");
        }

        System.out.println("VKYC AGENT: clicking Join for customer " + id);
        click(join);

        // the Video KYC interface opens in an iframe: wait until its first step is there
        boolean ready = waitUntil(page, () ->
                countAll("select:has(option:text-is('English'))") > 0, 90000);
        System.out.println("VKYC AGENT FRAMES: " + frameUrls());
        if (!ready) {
            dumpAgent("interface did not open after Join");
            throw new IllegalStateException("The Video KYC interface did not open after Join");
        }
        page.waitForTimeout(3000);   // let the call connect
        System.out.println("VKYC AGENT: Video KYC interface open. " + currentTask());
        screenshot(page, "target/vkyc-agent-joined.png");
    }

    // ---------- agent: the steps ----------

    private void runSteps() {
        // 1. greeting: English
        chooseEnglish();

        // the customer's location must reach the agent first, otherwise Save & Next shows an alert
        waitForCustomerLocation();

        // Greetings -> ... -> Location and Photo (Save & Next, repeated if a click is refused)
        goToStep("Location", 8, "to step 4");

        // 4. location and photo
        step("4 - " + currentTask());
        captureImage(1, "step 4");
        goToStep("PAN", 4, "to step 5");

        // 5. PAN card
        step("5 - " + currentTask());
        captureImage(2, "step 5");
        goToStep("KYC Verification", 4, "to step 6");

        // 6. KYC verification
        step("6 - " + currentTask());
        verifyCustomerDetails();
        finishTask();

        screenshot(page, "target/vkyc-agent-finished.png");
        System.out.println("VKYC AGENT: finished. URL: " + page.url());
        System.out.println("VKYC AGENT PAGE TEXT: " + bodyText(page, 300));
    }

    // text of the step that is on screen (e.g. Greetings, Location and Photo)
    private String currentTask() {
        for (Frame f : frames()) {
            try {
                Object text = f.locator("p.agentTaskName").evaluateAll(
                        "els => els.filter(e => e.offsetParent !== null).map(e => e.innerText.trim()).join(' | ')");
                if (text != null && !text.toString().isEmpty()) {
                    return text.toString();
                }
            } catch (PlaywrightException ignored) { }
        }
        return "";
    }

    // the customer's location as shown next to "GeoLocation:" on the agent screen ("" until it arrives)
    private String geoLocationText() {
        for (Frame f : frames()) {
            try {
                String text = f.locator("body").innerText(new Locator.InnerTextOptions().setTimeout(3000));
                int at = text.toLowerCase().indexOf("geolocation");
                if (at >= 0) {
                    String after = text.substring(at, Math.min(text.length(), at + 80));
                    Matcher m = Pattern.compile("-?\\d{1,3}\\.\\d{3,}").matcher(after);
                    if (m.find()) {
                        return after.replaceAll("\\s+", " ").trim();
                    }
                }
            } catch (RuntimeException ignored) { }
        }
        return "";
    }

    private void waitForCustomerLocation() {
        step("waiting for the customer's location to reach the agent");
        long start = System.currentTimeMillis();
        boolean got = waitUntil(page, () -> !geoLocationText().isEmpty(), 10000);
        if (got) {
            System.out.println("VKYC AGENT: customer location received after "
                    + (System.currentTimeMillis() - start) / 1000 + "s: " + geoLocationText());
        } else {
            System.out.println("WARNING: no customer location on the agent screen after 10s; "
                    + "Save & Next will wait and retry if the page complains");
        }
    }

    private void chooseEnglish() {
        step("1 - choose English (" + currentTask() + ")");
        Locator select = waitForAny("select:has(option:text-is('English'))", 60000);
        try {
            select.selectOption(new SelectOption().setLabel("English"),
                    new Locator.SelectOptionOptions().setForce(true).setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("selectOption failed (" + firstLine(e) + "), setting the value directly");
            select.evaluate("el => { const o = Array.from(el.options).find(x => x.text.trim() === 'English');"
                    + " if (o) { el.value = o.value; el.dispatchEvent(new Event('change', { bubbles: true })); } }");
        }
        Object chosen = select.evaluate("el => el.options[el.selectedIndex].text");
        Object shown = select.evaluate("el => { const s = el.parentElement.querySelector("
                + "'.select2-selection__rendered'); return s ? s.innerText.trim() : '(no select2 text)'; }");
        if (!String.valueOf(shown).contains("English") && !String.valueOf(shown).contains("no select2")) {
            select.evaluate("el => { if (window.jQuery) { window.jQuery(el).trigger('change'); } }");
            shown = select.evaluate("el => { const s = el.parentElement.querySelector("
                    + "'.select2-selection__rendered'); return s ? s.innerText.trim() : '(no select2 text)'; }");
        }
        System.out.println("VKYC: language selected: " + chosen + " | shown as: " + shown);
        page.waitForTimeout(1000);
    }

    // clicks Save & Next until the step title contains titlePart
    private void goToStep(String titlePart, int maxClicks, String label) {
        String wanted = titlePart.toLowerCase();
        for (int i = 1; i <= maxClicks; i++) {
            String now = currentTask();
            if (now.isEmpty()) {   // the title can be empty for a moment between steps
                waitUntil(page, () -> !currentTask().isEmpty(), 5000);
                now = currentTask();
            }
            if (now.toLowerCase().contains(wanted)) {
                System.out.println("VKYC: on step '" + now + "'");
                return;
            }
            saveAndNext(label + ", click " + i);
        }
        String last = currentTask();
        if (!last.toLowerCase().contains(wanted)) {
            screenshot(page, "target/vkyc-agent-step.png");
            throw new IllegalStateException("Could not reach the step '" + titlePart + "' after " + maxClicks
                    + " Save & Next clicks (still on: '" + last + "', customer location: '"
                    + geoLocationText() + "')");
        }
    }

    // footer "Save & Next": click it and wait until the step title changes;
    // when the page answers "customer location is not available" it waits and clicks again
    private boolean saveAndNext(String label) {
        String before = currentTask();
        for (int attempt = 1; attempt <= 6; attempt++) {
            Locator next = waitForAny("a.vkycActionNext:visible", 30000);
            int alertsBefore = locationAlerts.get();
            click(next);
            System.out.println("VKYC: Save & Next clicked (" + label + ", attempt " + attempt + ")");
            page.waitForTimeout(1500);

            if (locationAlerts.get() > alertsBefore) {
                System.out.println("VKYC: the customer location is not available yet; waiting 6s before "
                        + "clicking Save & Next again (" + attempt + "/6). Location on the agent screen: '"
                        + geoLocationText() + "'");
                page.waitForTimeout(6000);
                continue;
            }
            if (before.isEmpty()) {
                page.waitForTimeout(3000);
                return true;
            }
            long end = System.currentTimeMillis() + 15000;
            while (System.currentTimeMillis() < end) {
                String now = currentTask();
                if (!now.isEmpty() && !now.equals(before)) {
                    System.out.println("VKYC: now on step: " + now);
                    page.waitForTimeout(1500);
                    return true;
                }
                page.waitForTimeout(500);
            }
            System.out.println("WARNING: the step title did not change after Save & Next (" + label
                    + "), still: " + currentTask());
            return false;
        }
        screenshot(page, "target/vkyc-agent-location.png");
        throw new IllegalStateException("Save & Next kept answering 'customer location is not available' "
                + "(customer location on the agent screen: '" + geoLocationText() + "')");
    }

    private void tickCheckbox(Locator box, String label) {
        try {
            box.check(new Locator.CheckOptions().setTimeout(5000));
        } catch (PlaywrightException e) {
            try {
                box.check(new Locator.CheckOptions().setForce(true).setTimeout(3000));
            } catch (PlaywrightException e2) {
                box.evaluate("el => { if (!el.checked) { el.click(); } }");
            }
        }
        System.out.println("VKYC: " + label + " checked=" + box.isChecked());
    }

    // Capture Image, tick the approve checkbox(es), Save Image
    private void captureImage(int expectedCheckboxes, String label) {
        System.out.println("VKYC: " + label + " - Capture Image");
        Locator capture = waitForAny("button.capImgBtn:visible", 60000);
        page.waitForTimeout(1500);
        click(capture);

        Locator modal = waitForAny(".modal.show:visible", 30000);
        page.waitForTimeout(2000);

        Locator boxes = modal.locator("input.vkyccheckboxreq[type='checkbox']");
        boolean enough = waitUntil(page, () -> visibleCount(boxes) >= expectedCheckboxes, 60000);
        if (!enough) {
            System.out.println("WARNING: expected " + expectedCheckboxes + " checkbox(es) but "
                    + visibleCount(boxes) + " are visible; ticking what is there");
        }
        int number = 0;
        for (Locator box : boxes.all()) {
            if (box.isVisible()) {
                number++;
                tickCheckbox(box, "checkbox " + number);
            }
        }

        Locator save = modal.locator("button.btn-save:visible").first();
        waitVisible(save, 30000);
        boolean enabled = waitUntil(page, save::isEnabled, 30000);
        if (!enabled) {
            System.out.println("WARNING: Save Image stayed disabled after ticking the checkbox(es)");
            screenshot(page, "target/vkyc-save-image-disabled.png");
        }
        screenshot(page, "target/vkyc-" + label.replace(' ', '-') + "-capture.png");
        click(save);
        System.out.println("VKYC: " + label + " - Save Image clicked");

        boolean closed = waitUntil(page, () -> countAll(".modal.show") == 0, 25000);
        if (!closed) {
            System.out.println("WARNING: the capture popup is still open after Save Image");
        }
        page.waitForTimeout(2000);
    }

    private void tickRadio(Locator radio, String label) {
        try {
            radio.check(new Locator.CheckOptions().setTimeout(3000));
        } catch (PlaywrightException e) {
            try {
                // the radio is hidden behind a styled tile: click the tile
                radio.locator("xpath=following-sibling::div[contains(@class,'radio-tile-yes')]")
                        .first().click(new Locator.ClickOptions().setTimeout(3000));
            } catch (PlaywrightException e2) {
                radio.evaluate("el => { el.checked = true; el.click();"
                        + " el.dispatchEvent(new Event('change', { bubbles: true })); }");
            }
        }
        System.out.println("VKYC: " + label + " checked=" + radio.isChecked());
    }

    // the Document Type dropdown has a single real option: pick it
    // Document Type: select AadhaarFront (the list holds "--Select--" and AadhaarFront)
    private void selectAadhaarFront(Locator modal) {
        Locator found = modal.locator("#docType_Kyc").first();
        if (found.count() == 0) {
            found = modal.locator("select").first();
        }
        if (found.count() == 0) {
            System.out.println("VKYC: no Document Type dropdown in the popup");
            return;
        }
        Locator dropdown = found;

        // AadhaarFront is added to the list once the documents have loaded
        boolean listed = waitUntil(page,
                () -> dropdown.locator("option[value='AadhaarFront']").count() > 0, 30000);
        System.out.println("VKYC: Document Type options: " + dropdown.locator("option").allInnerTexts()
                + " | AadhaarFront listed: " + listed);

        try {
            dropdown.selectOption("AadhaarFront",
                    new Locator.SelectOptionOptions().setForce(true).setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("selectOption failed (" + firstLine(e) + "), setting the value directly");
            dropdown.evaluate("el => { el.value = 'AadhaarFront';"
                    + " el.dispatchEvent(new Event('change', { bubbles: true })); }");
        }
        Object shown = dropdown.evaluate("el => { const s = el.parentElement.querySelector("
                + "'.select2-selection__rendered'); return s ? s.innerText.trim() : '(no select2 text)'; }");
        if (!String.valueOf(shown).contains("Aadhaar") && !String.valueOf(shown).contains("no select2")) {
            dropdown.evaluate("el => { if (window.jQuery) { window.jQuery(el).trigger('change'); } }");
            shown = dropdown.evaluate("el => { const s = el.parentElement.querySelector("
                    + "'.select2-selection__rendered'); return s ? s.innerText.trim() : '(no select2 text)'; }");
        }
        String value = dropdown.inputValue();
        System.out.println("VKYC: Document Type selected: value=" + value + " | shown as: " + shown);
        if (!value.contains("Aadhaar")) {
            throw new IllegalStateException("The Document Type dropdown did not take AadhaarFront (value: " + value + ")");
        }
        page.waitForTimeout(1000);
    }

    // (old version, no longer used)
    private void selectOnlyDocumentType(Locator modal) {
        Locator select = modal.locator("select").first();
        if (select.count() == 0) {
            System.out.println("VKYC: no Document Type dropdown in the popup");
            return;
        }
        List<String> options = select.locator("option").allInnerTexts();
        Object index = select.evaluate("el => Array.from(el.options).findIndex("
                + "o => o.value && !/^select/i.test(o.text.trim()))");
        int target = index instanceof Number ? ((Number) index).intValue() : -1;
        Object currentValid = select.evaluate("el => { const o = el.options[el.selectedIndex];"
                + " return !!(o && o.value && !/^select/i.test(o.text.trim())); }");
        System.out.println("VKYC: Document Type options: " + options);
        if (!Boolean.TRUE.equals(currentValid) && target >= 0) {
            select.selectOption(new SelectOption().setIndex(target),
                    new Locator.SelectOptionOptions().setForce(true).setTimeout(5000));
        }
        Object chosen = select.evaluate("el => el.options[el.selectedIndex].text");
        System.out.println("VKYC: Document Type selected: " + chosen);
    }

    private void verifyCustomerDetails() {
        step("6 - Verify Customer Details");
        Locator verify = waitForAny("#verifyKycDetails:visible", 90000);
        page.waitForTimeout(2000);
        click(verify);

        Locator modal = waitForAny(".modal.show:visible", 30000);
        page.waitForTimeout(1500);

        Locator radios = modal.locator("input[type='radio'][id$='Yes_Kyc']");
        waitUntil(page, () -> radios.count() >= 3, 30000);
        int count = radios.count();
        System.out.println("VKYC: 'Yes' radio buttons found: " + count);
        for (int i = 0; i < count; i++) {
            tickRadio(radios.nth(i), String.valueOf(radios.nth(i).getAttribute("id")));
        }

        selectAadhaarFront(modal);
        screenshot(page, "target/vkyc-verify-details.png");

        Locator submit = find("#kycVerifySubmitBtn");
        boolean enabled = waitUntil(page, submit::isEnabled, 30000);
        if (!enabled) {
            System.out.println("WARNING: Submit stayed disabled (are all 3 radios ticked?)");
        }
        click(submit);
        System.out.println("VKYC: Submit clicked");

        waitUntil(page, () -> countAll(".modal.show") == 0, 25000);
        page.waitForTimeout(3000);
    }

    // footer Finish button, then OK on the "Task completed." alert (handled by onDialog)
    
private void finishTask() {
    step("Finish");

    Locator finish = waitForAny("a.vkycActionFinish:visible", 90000);
    page.waitForTimeout(1500);

    // Reset before clicking Finish.
    taskCompletedSeen.set(false);

    PlaywrightException clickError = null;

    try {
        finish.click(new Locator.ClickOptions().setTimeout(10000));
        System.out.println("VKYC: Finish click completed");

    } catch (PlaywrightException e) {
        clickError = e;

        System.out.println("VKYC: Finish click raised an exception: "
                + firstLine(e));

        // The application may have completed the task and detached
        // the iframe while Playwright was processing the click.
    }

    // The dialog handler sets this flag when it receives
    // and accepts the "Task completed." alert.
    boolean completed = waitUntil(
            page,
            taskCompletedSeen::get,
            20000
    );

    if (completed) {
        System.out.println(
                "VKYC SUCCESS: 'Task completed.' alert received and accepted."
        );

        System.out.println(
                "VKYC: Agent interface may have navigated or detached after completion."
        );

        // Do not access the old Finish locator or iframe again.
        page.waitForTimeout(1000);
        return;
    }

    if (clickError != null) {
        throw new IllegalStateException(
                "Finish action failed and the Task completed alert was not received.",
                clickError
        );
    }

    throw new IllegalStateException(
            "Finish was clicked, but the 'Task completed.' alert was not received."
    );
}

}