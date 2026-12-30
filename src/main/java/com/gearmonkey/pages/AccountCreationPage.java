package com.gearmonkey.pages;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.SelectOption;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.nio.file.Paths;
import java.util.List;
import java.util.Random;

public class AccountCreationPage {

    private static final Random RANDOM = new Random();
    private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private static final String[] FIRST_NAMES = {
        "Rahul", "Priya", "Amit", "Sneha", "Vikram", "Anjali", "Rohan", "Kavya",
        "Arjun", "Meera", "Karthik", "Divya", "Suresh", "Neha", "Manish", "Pooja"
    };

    private static final String[] LAST_NAMES = {
        "Sharma", "Reddy", "Verma", "Nair", "Patel", "Iyer", "Gupta", "Rao",
        "Mehta", "Kumar", "Joshi", "Singh", "Desai", "Menon", "Naidu", "Chopra"
    };

    private final Page page;
    private final String progressMask = "#globalProgressPopupMask";
    // popups / dialogs that can show up on the CIBIL page
    private final String popupSelector =
            ".modal.show, [role='dialog'], .swal2-popup, .swal-modal, .bootbox.show";

    public AccountCreationPage(Page page) {
        this.page = page;
    }

    // ---------- dummy data ----------

    public static String randomFirstName() {
        return FIRST_NAMES[RANDOM.nextInt(FIRST_NAMES.length)];
    }

    public static String randomLastName() {
        return LAST_NAMES[RANDOM.nextInt(LAST_NAMES.length)];
    }

    // PAN: 5 letters + 4 digits + 1 letter; first letter A-C, 4th letter always P
    public static String randomPan() {
        StringBuilder sb = new StringBuilder();
        sb.append("ABC".charAt(RANDOM.nextInt(3)));
        sb.append(LETTERS.charAt(RANDOM.nextInt(26)));
        sb.append(LETTERS.charAt(RANDOM.nextInt(26)));
        sb.append('P');
        sb.append(LETTERS.charAt(RANDOM.nextInt(26)));
        for (int i = 0; i < 4; i++) {
            sb.append(RANDOM.nextInt(10));
        }
        sb.append(LETTERS.charAt(RANDOM.nextInt(26)));
        return sb.toString();
    }

    // Short dummy email, no gmail
    public static String randomEmail() {
        return "qa" + (100000 + RANDOM.nextInt(900000)) + "@test.com";
    }

    // e.g. MH12AB4821 (max 20 characters allowed by the page)
    public static String randomVehicleNumber() {
        return "MH12AB" + (1000 + RANDOM.nextInt(9000));
    }

    // ---------- helpers ----------

    private void step(String text) {
        System.out.println("STEP: " + text);
    }

    private void waitForMaskGone(int timeoutMs) {
        try {
            page.locator(progressMask).waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.HIDDEN).setTimeout(timeoutMs));
        } catch (PlaywrightException ignored) { }
    }

    private void waitForMaskGone() {
        waitForMaskGone(20000);
    }

    // fill() focuses the field itself, so no extra click or scroll is needed
    private void type(String selector, String value) {
        waitForMaskGone();
        page.locator(selector).fill(value);
    }

    // The State and City dropdowns are found through their labels (first match only)
    private Locator selectNear(String label) {
        return page.locator("xpath=//label[starts-with(normalize-space(.),'" + label
                + "')]/following::select[1]").first();
    }

    private String selectedText(Locator select) {
        try {
            Object text = select.evaluate(
                    "el => el.selectedIndex >= 0 ? el.options[el.selectedIndex].text : ''");
            return text == null ? "" : text.toString().trim();
        } catch (PlaywrightException e) {
            System.out.println("Could not read dropdown: " + e.getMessage().split("\n")[0]);
            return "";
        }
    }

    // For fields whose id we have not seen: find the field through its label's "for"
    private void fillByLabel(String labelText, String value) {
        waitForMaskGone();
        Locator label = page.locator("xpath=//label[contains(normalize-space(.),'"
                + labelText + "')]").first();
        String forId = label.getAttribute("for");
        if (forId == null || forId.isEmpty()) {
            throw new IllegalStateException("Label '" + labelText + "' has no 'for' attribute");
        }
        Locator field = page.locator("[id='" + forId + "']");
        String tag = String.valueOf(field.evaluate("el => el.tagName"));
        if ("SELECT".equalsIgnoreCase(tag)) {
            try {
                field.selectOption(new SelectOption().setLabel(value),
                        new Locator.SelectOptionOptions().setTimeout(3000));
            } catch (PlaywrightException e) {
                field.selectOption(new SelectOption().setIndex(1));
            }
        } else {
            field.fill(value);
        }
        System.out.println(labelText + " -> #" + forId + " (" + tag + ")");
    }

    // ---------- personal information ----------

    public void waitForPage() {
        step("wait for account creation page");
        page.locator("#FirstName").waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.VISIBLE).setTimeout(30000));
        waitForMaskGone();
    }

    public void enterNames(String first, String last) {
        step("names");
        System.out.println("Name used: " + first + " " + last);
        type("#FirstName", first);
        type("#LastName", last);
    }

    // digits = ddmmyyyy, e.g. 01051996 (the field is masked and shows dd/mm/yyyy)
    public void enterDob(String digits) {
        step("date of birth");
        waitForMaskGone();
        Locator dob = page.locator("#FSDOB_Text");
        String expected = digits.substring(0, 2) + "/" + digits.substring(2, 4)
                + "/" + digits.substring(4);
        dob.click();
        dob.pressSequentially(digits, new Locator.PressSequentiallyOptions().setDelay(80));
        if (!expected.equals(dob.inputValue())) {
            dob.fill("");
            dob.pressSequentially(expected, new Locator.PressSequentiallyOptions().setDelay(80));
        }
        System.out.println("DOB field shows: " + dob.inputValue());
        dob.blur();   // triggers the tab-out validation without moving focus (no scrolling)
    }

    public void enterEmail(String email) {
        step("email");
        type("#Email", email);
    }

    // PAN is verified by the page on change, so blur and let it finish
    public void enterPan(String pan) {
        step("PAN");
        type("#PANNumber", pan);
        page.locator("#PANNumber").blur();
        page.waitForTimeout(1500);
        waitForMaskGone();
        String msg = page.locator("[data-valmsg-for='PANNumber']").innerText().trim();
        System.out.println("PAN message: " + (msg.isEmpty() ? "(none)" : msg));
    }

    public void enterAddress(String line1, String line2) {
        step("address");
        type("#AddressLine1", line1);
        if (line2 != null && !line2.isEmpty()) {
            type("#AddressLine2", line2);
        }
    }

    // Type the pin code key by key so the auto-fetch fires, then wait for State and City
    public void enterPinCodeAndWaitForCityState(String pin) {
        step("pin code");
        waitForMaskGone();
        Locator zip = page.locator("#CustomerZipCode");
        zip.pressSequentially(pin, new Locator.PressSequentiallyOptions().setDelay(100));
        zip.blur();

        Locator state = selectNear("State");
        Locator city = selectNear("City");

        long end = System.currentTimeMillis() + 30000;
        while (System.currentTimeMillis() < end) {
            String s = selectedText(state);
            String c = selectedText(city);
            if (!s.isEmpty() && !c.isEmpty()
                    && !s.startsWith("[Select") && !c.startsWith("[Select")) {
                System.out.println("State = " + s + " | City = " + c);
                waitForMaskGone();
                return;
            }
            page.waitForTimeout(500);
        }
        throw new IllegalStateException("State and City were not filled after pin code " + pin);
    }

    // ---------- service information ----------

    public void enterServiceInformation(String center, String make, String model,
                                        String year, String regNumber, String estimatedAmount) {
        step("service information");
        type("#ServiceCenter", center);
        type("#MakeOfVehicle", make);
        type("#VehicleModel", model);
        fillByLabel("Manufacturing Year", year);
        type("#VehicleLicenseNumber", regNumber);
        type("#InvoiceAmount", estimatedAmount);
    }

    // ---------- additional information ----------

    // employment = Salaried (value 6); loanAmountValue = one of the dropdown values, e.g. "50000"
    public void enterAdditionalInformation(String netMonthlyIncome, String loanAmountValue) {
        step("additional information");
        waitForMaskGone();
        page.locator("#LTSourceOfIncomeID").selectOption("6");
        type("#NetIncomeAmount", netMonthlyIncome);
        page.locator("#AmountRequired").selectOption(loanAmountValue);
        System.out.println("Employment = Salaried | Loan amount value = " + loanAmountValue);
    }

    // Both consent boxes are ticked by default; only click one if it is not
    public void tickConsents() {
        step("consent checkboxes");
        Locator boxes = page.locator("input[type='checkbox']");
        int count = boxes.count();
        for (int i = 0; i < count; i++) {
            Locator box = boxes.nth(i);
            try {
                if (!box.isChecked()) {
                    box.check(new Locator.CheckOptions().setTimeout(5000));
                }
            } catch (PlaywrightException e) {
                System.out.println("Checkbox " + i + " could not be ticked: "
                        + e.getMessage().split("\n")[0]);
            }
        }
        System.out.println("Checkboxes on page: " + count);
    }

    // ---------- submit ----------

    public void printValidationErrors() {
        List<String> errors = page.locator(".field-validation-error").allInnerTexts();
        for (String e : errors) {
            if (!e.isBlank()) {
                System.out.println("VALIDATION: " + e.trim());
            }
        }
    }

    public void clickCheckEligibility() {
        step("click Check Eligibility");
        waitForMaskGone();
        Locator btn = page.locator("#AccountCreation");

        try {
            btn.waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.VISIBLE).setTimeout(30000));
        } catch (PlaywrightException e) {
            System.out.println("Check Eligibility button is NOT visible after 30s");
            page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get("target/no-button.png")));
        }

        try {
            Object info = btn.evaluate("el => { const r = el.getBoundingClientRect();"
                    + " const s = getComputedStyle(el);"
                    + " return 'display=' + s.display + ' visibility=' + s.visibility"
                    + " + ' top=' + Math.round(r.top) + ' height=' + Math.round(r.height)"
                    + " + ' windowHeight=' + window.innerHeight; }");
            System.out.println("Check Eligibility button: visible=" + btn.isVisible() + " | " + info);
        } catch (PlaywrightException e) {
            System.out.println("Check Eligibility button NOT found: " + e.getMessage().split("\n")[0]);
        }

        printValidationErrors();

        try {
            btn.scrollIntoViewIfNeeded(new Locator.ScrollIntoViewIfNeededOptions().setTimeout(5000));
            btn.click(new Locator.ClickOptions().setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("Normal click failed (" + e.getMessage().split("\n")[0]
                    + "), using a script click");
            btn.dispatchEvent("click");
        }
    }

    // After Check Eligibility: wait until the CIBIL polling page (CibilPopup) shows up
    public void waitForCibilPage() {
        step("waiting for the CIBIL page");
        waitForMaskGone(10000);

        long end = System.currentTimeMillis() + 60000;
        boolean changed = false;
        while (System.currentTimeMillis() < end) {
            try {
                boolean onCibil = page.url().contains("CibilPopup");
                boolean formGone = !page.locator("#FirstName").isVisible();
                String body = page.locator("body").innerText().toLowerCase();
                if (onCibil || formGone || body.contains("cibil")
                        || body.contains("do not close the app")) {
                    changed = true;
                    break;
                }
            } catch (PlaywrightException e) {
                // the page is navigating right now: just try again
            }
            page.waitForTimeout(1000);
        }

        if (!changed) {
            printValidationErrors();
            page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get("target/no-cibil.png")));
            throw new IllegalStateException(
                    "The page did not change after Check Eligibility (see VALIDATION lines above)");
        }
        System.out.println("CIBIL page reached. URL: " + page.url());
    }

    // Text of a popup that is NOT the polling screen itself (null when none is visible)
    private String resultPopupText() {
        for (Locator l : page.locator(popupSelector).all()) {
            try {
                if (!l.isVisible()) {
                    continue;
                }
                String t = l.innerText().replaceAll("\\s+", " ").trim();
                String lower = t.toLowerCase();
                if (lower.contains("do not close") || lower.contains("verifying")
                        || lower.contains("evaluating") || lower.contains("finalising")) {
                    continue;
                }
                return t.isEmpty() ? "(popup without text)"
                        : t.substring(0, Math.min(t.length(), 300));
            } catch (PlaywrightException ignored) { }
        }
        return null;
    }

    // Stay on the CIBIL polling page (up to 50s) until a popup appears
    public void waitForCibilPolling() {
        step("waiting on the CIBIL polling page for the popup");
        String env = System.getenv("CIBIL_POLL_SECONDS");
        int maxSeconds = (env != null && env.matches("\\d+")) ? Integer.parseInt(env) : 50;

        long start = System.currentTimeMillis();
        long end = start + maxSeconds * 1000L;
        String lastText = "";
        boolean popupAppeared = false;
        long leftCibilAt = -1;

        while (System.currentTimeMillis() < end) {
            try {
                long seconds = (System.currentTimeMillis() - start) / 1000;

                String popup = resultPopupText();
                if (popup != null) {
                    System.out.println("CIBIL POPUP appeared +" + seconds + "s: " + popup);
                    popupAppeared = true;
                    page.waitForTimeout(2000);
                    break;
                }

                String body = page.locator("body").innerText().replaceAll("\\s+", " ").trim();
                String shortText = body.substring(0, Math.min(body.length(), 200));
                if (!shortText.equals(lastText)) {
                    System.out.println("CIBIL POLL +" + seconds + "s | " + page.url()
                            + " | " + shortText);
                    lastText = shortText;
                }

                // the page moved on to another URL and still shows no popup: give it 5 more seconds
                if (!page.url().contains("CibilPopup")) {
                    if (leftCibilAt < 0) {
                        leftCibilAt = System.currentTimeMillis();
                        System.out.println("Left the CIBIL polling page +" + seconds + "s -> " + page.url());
                    } else if (System.currentTimeMillis() - leftCibilAt > 5000) {
                        break;
                    }
                }
            } catch (PlaywrightException e) {
                // the page is navigating right now: just try again
            }
            page.waitForTimeout(1000);
        }

        long total = (System.currentTimeMillis() - start) / 1000;
        if (popupAppeared) {
            System.out.println("CIBIL popup shown after " + total + "s");
        } else {
            System.out.println("No CIBIL popup seen after " + total + "s (limit " + maxSeconds + "s)");
        }

        try {
            page.waitForLoadState(LoadState.NETWORKIDLE,
                    new Page.WaitForLoadStateOptions().setTimeout(10000));
        } catch (PlaywrightException ignored) { }
        System.out.println("After CIBIL polling. URL: " + page.url());
    }
}