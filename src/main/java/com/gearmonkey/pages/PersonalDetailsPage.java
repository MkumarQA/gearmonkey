package com.gearmonkey.pages;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.nio.file.Paths;
import java.util.List;
import java.util.Random;

public class PersonalDetailsPage {

    private static final Random RANDOM = new Random();

    private static final String[] CONTACT_NAMES = {
        "Ramesh Kumar", "Suresh Reddy", "Lakshmi Devi", "Prakash Rao", "Sunita Sharma"
    };

    private final Page page;
    private final String progressMask = "#globalProgressPopupMask";

    public PersonalDetailsPage(Page page) {
        this.page = page;
    }

    // ---------- dummy data ----------

    // 12-digit account number (the page needs 9 to 17 digits)
    public static String randomAccountNumber() {
        StringBuilder sb = new StringBuilder().append(1 + RANDOM.nextInt(9));
        for (int i = 0; i < 11; i++) {
            sb.append(RANDOM.nextInt(10));
        }
        return sb.toString();
    }

    // letters and spaces only: the page rejects anything else
    public static String randomContactName() {
        return CONTACT_NAMES[RANDOM.nextInt(CONTACT_NAMES.length)];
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

    private void type(String selector, String value) {
        waitForMaskGone();
        page.locator(selector).fill(value);
    }

    private Locator selectNear(String label) {
        return page.locator("xpath=//label[starts-with(normalize-space(.),'" + label
                + "')]/following::select[1]").first();
    }

    // the visible input that follows a label (used for Bank Name and Branch Name)
    private Locator inputNear(String label) {
        return page.locator("xpath=//label[starts-with(normalize-space(.),'" + label
                + "')]/following::input[not(@type='hidden')][1]").first();
    }

    private String selectedText(Locator select) {
        try {
            Object text = select.evaluate(
                    "el => el.selectedIndex >= 0 ? el.options[el.selectedIndex].text : ''");
            return text == null ? "" : text.toString().trim();
        } catch (PlaywrightException e) {
            return "";
        }
    }

    private String valueOf(Locator input) {
        try {
            return input.inputValue().trim();
        } catch (PlaywrightException e) {
            return "";
        }
    }

    // ---------- page ----------

    public void waitForPage() {
        step("wait for the personal details page");
        page.waitForURL(url -> url.contains("PersonalDetails"),
                new Page.WaitForURLOptions().setTimeout(60000));
        page.locator("#CompanyName").waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.VISIBLE).setTimeout(30000));
        waitForMaskGone();
    }

    // ---------- employment information ----------

    // types a few letters, then picks the first suggestion if the page offers any
    public void enterEmployer(String searchText) {
        step("employer name");
        waitForMaskGone();
        Locator field = page.locator("#CompanyName");
        field.click();
        field.pressSequentially(searchText, new Locator.PressSequentiallyOptions().setDelay(120));
        page.waitForTimeout(1500);
        Locator first = page.locator("#companySuggestions li").first();
        try {
            first.waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.VISIBLE).setTimeout(4000));
            String text = first.innerText().trim();
            first.click();
            System.out.println("Employer picked from suggestions: " + text);
        } catch (PlaywrightException e) {
            System.out.println("No employer suggestions, keeping the typed name: " + valueOf(field));
        }
        System.out.println("Employer field shows: " + valueOf(field));
    }

    public void selectSalaryDate(String day) {
        step("salary date");
        waitForMaskGone();
        page.locator("select[name='DateOfMonth']").selectOption(day);
    }

    // digits = ddmmyyyy; the year must be 2025 or later
    public void enterJoiningDate(String digits) {
        step("date of joining");
        int year = Integer.parseInt(digits.substring(4));
        if (year < 2025) {
            throw new IllegalArgumentException("Joining year must be 2025 or later, got " + year);
        }
        waitForMaskGone();
        Locator hire = page.locator("#HireDate");
        String expected = digits.substring(0, 2) + "/" + digits.substring(2, 4)
                + "/" + digits.substring(4);
        hire.click();
        hire.pressSequentially(digits, new Locator.PressSequentiallyOptions().setDelay(80));
        if (!expected.equals(hire.inputValue())) {
            hire.fill("");
            hire.pressSequentially(expected, new Locator.PressSequentiallyOptions().setDelay(80));
        }
        System.out.println("Joining date shows: " + hire.inputValue());
        hire.blur();
        // close the date picker, if it opened, by clicking on plain text
        try {
            page.locator("text=Fill below details to know your loan amount")
                    .click(new Locator.ClickOptions().setTimeout(2000));
        } catch (PlaywrightException ignored) { }
    }

    public void enterEmployerAddress(String line1, String line2) {
        step("employer address");
        type("#EmployerAddressLine1", line1);
        type("#EmployerAddressLine2", line2);
    }

    // same pin as before: type it key by key, then wait for State and City to fill in
    public void enterEmployerPinAndWait(String pin) {
        step("employer pin code");
        waitForMaskGone();
        Locator zip = page.locator("#CustomerIncomeZipCode");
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
                System.out.println("Employer State = " + s + " | City = " + c);
                waitForMaskGone();
                return;
            }
            page.waitForTimeout(500);
        }
        throw new IllegalStateException("Employer State and City were not filled after pin " + pin);
    }

    // ---------- bank information ----------

    public void enterBankDetails(String accountNumber, String ifsc) {
        step("bank details");
        type("#AccountNumber", accountNumber);
        page.locator("#AccountNumber").blur();
        waitForMaskGone();
        type("#ConfirmAccountNumber", accountNumber);
        page.locator("#ConfirmAccountNumber").blur();
        waitForMaskGone();

        type("#IFSC", ifsc);
        page.locator("#IFSC").blur();

        Locator bank = inputNear("Bank Name");
        Locator branch = inputNear("Branch Name");
        long end = System.currentTimeMillis() + 30000;
        while (System.currentTimeMillis() < end) {
            if (!valueOf(bank).isEmpty() && !valueOf(branch).isEmpty()) {
                break;
            }
            page.waitForTimeout(500);
        }
        waitForMaskGone();
        String bankName = valueOf(bank);
        String branchName = valueOf(branch);
        System.out.println("Account = " + com.gearmonkey.utils.Mask.last4(accountNumber) + " | IFSC = " + ifsc);
        System.out.println("Bank Name = " + bankName + " | Branch Name = " + branchName);
        if (bankName.isEmpty()) {
            throw new IllegalStateException("Bank Name was not auto-filled for IFSC " + ifsc
                    + " (try another HDFC IFSC with $env:HDFC_IFSC)");
        }
        if (branchName.isEmpty()) {
            System.out.println("WARNING: Branch Name stayed empty after 30s");
        }
    }

    // ---------- emergency contact ----------

    public void enterEmergencyContact(String name, String relation) {
        step("emergency contact");
        type("#RelativeFirstName", name);
        waitForMaskGone();
        page.locator("#RelativeType").selectOption(relation);
        System.out.println("Emergency contact = " + name + " | " + relation);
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

    public void submit() {
        step("wait 2 seconds, then click Submit");
        page.waitForTimeout(2000);
        waitForMaskGone();
        printValidationErrors();
        Locator submit = page.locator("#PersonalDetails");
        try {
            submit.click(new Locator.ClickOptions().setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("Normal click failed, using a script click");
            submit.dispatchEvent("click");
        }
    }

    // wait until the page moves on from PersonalDetails
    public void waitForNextPage() {
        step("waiting for the next page");
        long end = System.currentTimeMillis() + 60000;
        while (System.currentTimeMillis() < end) {
            try {
                if (!page.url().contains("PersonalDetails")) {
                    waitForMaskGone(30000);
                    page.waitForTimeout(2000);
                    System.out.println("Next page reached. URL: " + page.url());
                    return;
                }
            } catch (PlaywrightException ignored) { }
            page.waitForTimeout(1000);
        }
        printValidationErrors();
        try {
            for (Locator l : page.locator(".modal.show").all()) {
                if (l.isVisible()) {
                    System.out.println("POPUP: " + l.innerText().replaceAll("\\s+", " ").trim());
                }
            }
        } catch (PlaywrightException ignored) { }
        page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get("target/no-next-page.png")));
        throw new IllegalStateException(
                "Still on PersonalDetails 60s after Submit (see VALIDATION / POPUP lines above)");
    }
}