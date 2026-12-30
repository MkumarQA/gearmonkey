package com.gearmonkey.pages;

import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.SelectOption;
import com.microsoft.playwright.options.WaitForSelectorState;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Agent side of the extended Video KYC (testcase2).
 *
 * Fixed start:
 *   1 language, 2-4 Save & Next, 5 Location and Photo, 6 Capture PAN Card.
 * Then the wizard is followed screen by screen (the order depends on the customer's CKYC data):
 *   KYC Verification ..... Verify Customer Details, 3 Yes radios, document type, Submit  (CKYC available)
 *   KYC Document ......... choose a type, capture front and back                         (CKYC unavailable)
 *   Capture Address Proof  choose a type, capture front and back                         (CKYC unavailable)
 *   MITC / KFS ........... close the popup with the cross
 *   Self Declaration ..... tick the checkbox
 *   Esign ................ Finish, then wait 10 seconds
 * Every screen ends with Save & Next, except the last one.
 *
 * Usage (agent page = the Lendez page where the Video KYC interface is open, after Join):
 *     new VideoKycExtended(agentPage).run();
 *
 * The native "Task completed." alert after Finish is NOT handled here: keep the dialog
 * handler you already have in VideoKyc (a second handler would fail with "already handled").
 *
 * Locators:
 *   current wizard step ...... section.body.current  (id example-vertical-p-N, N = step - 1)
 *   Save & Next .............. a.vkycActionNext          Finish ... a.vkycActionFinish
 *   Capture Image buttons .... .capImgBtn (front / single)  .capImgBackBtn (back)
 *   popup checkboxes ......... #disclaimer, #approveDocumentDisclaimer, #approveImageDisclaimer
 *   popup Save Image ......... button.btn-save           ID number ... #IDNumber
 *   address Yes radio ........ #addressProofDetailsYes   Self declaration ... #selfdeclarationcheckbox
 *   KYC verification ......... #verifyKycDetails, radios #customerNameYes_Kyc #dobYes_Kyc
 *                              #currentAddressYes_Kyc, select #docType_Kyc, Submit #kycVerifySubmitBtn
 *   MITC / KFS popup close ... button.close inside .modal.show (the MITC popup is in an iframe,
 *                              so popups are searched in every frame)
 */
public class VideoKycExtended {

    private static final String STEP_BODY = "section.body.current";
    private static final String OPEN_MODAL = ".modal.show:visible";

    private final Page agent;
    private Frame ui;   // the frame that holds the wizard (found automatically)

    public VideoKycExtended(Page agent) {
        this.agent = agent;
    }

    // ------------------------------------------------------------------
    // The whole sequence
    // ------------------------------------------------------------------
    public void run() {
        System.out.println("VKYC EXT: starting the extended Video KYC steps");
        waitUntil(() -> currentStep() == 1, 60_000);

        step("choose a language");
        chooseLanguage();
        saveAndNext();                            // -> 2
        saveAndNext();                            // -> 3
        saveAndNext();                            // -> 4
        saveAndNext();                            // -> 5

        step("Location and Photo: Capture Image, tick the checkbox, Save Image");
        captureWithPopup(".capImgBtn", "photo", false, false);
        saveAndNext();                            // -> 6

        step("Capture PAN Card: Capture Image, tick the checkboxes, Save Image");
        captureWithPopup(".capImgBtn", "PAN card", false, false);
        saveAndNext();                            // -> 7

        runRemainingSteps();
    }

    /** Follows the wizard from step 7 until the Finish button shows up. */
    private void runRemainingSteps() {
        for (int i = 0; i < 15; i++) {
            if (isVisible("a.vkycActionFinish")) {
                finishEsign();
                return;
            }
            String title = stepTitle().toLowerCase();

            // every element check is limited to the CURRENT step: the step that was just left can
            // still be on screen for a moment (slide animation) and must not be picked up
            if (title.contains("kyc verification") || isVisible(STEP_BODY + " #verifyKycDetails")) {
                kycVerification();
            } else if (title.contains("kyc document")) {
                kycDocument();
            } else if (title.contains("address")) {
                addressProof();
            } else if (title.contains("self declaration") || isVisible(STEP_BODY + " #selfdeclarationcheckbox")) {
                selfDeclaration();
            } else {
                step("popup or plain step: close the popup with the cross if one shows, then Save & Next");
                closePopup(stepTitle(), 10_000);
            }
            saveAndNext();
        }
        throw new IllegalStateException("The Finish button never appeared after 15 steps. Last screen: "
                + stepTitle() + " (step " + currentStep() + ")");
    }

    // ------------------------------------------------------------------
    // Step 1: language
    // ------------------------------------------------------------------
    private void chooseLanguage() {
        Locator select = ui().locator(STEP_BODY + " select").first();
        select.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(30_000));
        select.selectOption(new SelectOption().setIndex(1), selectOptions(10_000));
        System.out.println("VKYC EXT: language selected: " + selectedText(select));
    }

    // ------------------------------------------------------------------
    // KYC Verification: Verify Customer Details, 3 Yes radios, AadhaarFront, Submit
    // ------------------------------------------------------------------
    private void kycVerification() {
        step("KYC Verification: Verify Customer Details, 3 Yes radios, document type, Submit");
        Locator verify = ui().locator("#verifyKycDetails:visible").first();
        verify.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(30_000));
        realClick(verify, "Verify Customer Details");

        Locator modal = ui().locator(OPEN_MODAL).first();
        try {
            modal.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(20_000));
        } catch (PlaywrightException e) {
            throw new IllegalStateException("The KYC verification popup did not open after Verify Customer Details");
        }
        pause(1000);

        checkRadio("customerNameYes_Kyc");
        checkRadio("dobYes_Kyc");
        checkRadio("currentAddressYes_Kyc");

        Locator select = ui().locator("#docType_Kyc").first();
        select.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(15_000));
        try {
            select.selectOption(new SelectOption().setValue("AadhaarFront"), selectOptions(5_000));
        } catch (PlaywrightException e) {
            select.selectOption(new SelectOption().setIndex(1), selectOptions(10_000));
        }
        System.out.println("VKYC EXT: document type selected: " + selectedText(select));

        Locator submit = ui().locator("#kycVerifySubmitBtn").first();
        submit.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(15_000));
        for (int attempt = 1; attempt <= 3; attempt++) {
            waitUntil(submit::isEnabled, 10_000);
            realClick(submit, "Submit (KYC verification)");
            System.out.println("VKYC EXT: Submit clicked (attempt " + attempt + ")");
            if (waitUntil(() -> ui().locator(OPEN_MODAL).count() == 0, 10_000)) {
                System.out.println("VKYC EXT: KYC verification popup closed");
                return;
            }
            System.out.println("VKYC EXT: the popup is still open after Submit, checking the radios again");
            checkRadio("customerNameYes_Kyc");
            checkRadio("dobYes_Kyc");
            checkRadio("currentAddressYes_Kyc");
        }
        throw new IllegalStateException("The KYC verification popup did not close after Submit");
    }

    // ------------------------------------------------------------------
    // KYC document, front (random ID number) and back (default ID number)
    // ------------------------------------------------------------------
    private void kycDocument() {
        step("KYC Document: choose a type, capture front and back");
        chooseType("Driving License");
        captureWithPopup(".capImgBtn", "document front", true, false);
        captureWithPopup(".capImgBackBtn", "document back", true, false);
    }

    // ------------------------------------------------------------------
    // Address proof, front (address Yes radio) and back (radio is default)
    // ------------------------------------------------------------------
    private void addressProof() {
        step("Capture Address Proof: choose a type, capture front and back");
        chooseType("Aadhar Card");
        captureWithPopup(".capImgBtn", "address proof front", false, true);
        captureWithPopup(".capImgBackBtn", "address proof back", false, false);
    }

    // ------------------------------------------------------------------
    // Self declaration
    // ------------------------------------------------------------------
    private void selfDeclaration() {
        step("Self Declaration: tick the checkbox");
        Locator box = ui().locator("#selfdeclarationcheckbox").first();
        box.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(30_000));
        tick(box, "self declaration");
    }

    // ------------------------------------------------------------------
    // Esign: Finish, wait 10 seconds
    // ------------------------------------------------------------------
    private void finishEsign() {
        step("Esign: click Finish, then wait 10 seconds");
        Locator finish = ui().locator("a.vkycActionFinish:visible").first();
        finish.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(30_000));
        realClick(finish, "Finish");
        System.out.println("VKYC EXT: Finish clicked");
        pause(10_000);
        System.out.println("VKYC EXT: waited 10 seconds after Finish");
    }

    // ------------------------------------------------------------------
    // Building blocks
    // ------------------------------------------------------------------

    /** Clicks a Capture Image button, works the popup that opens, and saves the image. */
    private void captureWithPopup(String buttonClass, String what, boolean idNumber, boolean addressYes) {
        Locator button = ui().locator(STEP_BODY + " " + buttonClass + ":visible").first();
        button.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(30_000));
        realClick(button, "Capture Image (" + what + ")");

        Locator modal = ui().locator(OPEN_MODAL).first();
        try {
            modal.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(20_000));
        } catch (PlaywrightException e) {
            throw new IllegalStateException("The capture popup did not open for: " + what);
        }
        pause(1000);   // let the camera snapshot render in the popup
        System.out.println("VKYC EXT: capture popup open for " + what);

        if (idNumber) {
            fillIdNumberIfEmpty();
        }
        if (addressYes) {
            checkRadio("addressProofDetailsYes");
        }
        tickAllCheckboxesInPopup();
        saveImage(what);
    }

    private void fillIdNumberIfEmpty() {
        Locator id = ui().locator(OPEN_MODAL + " #IDNumber").first();
        try {
            if (id.count() == 0 || !id.isVisible()) {
                return;
            }
            String current = id.inputValue();
            if (current == null || current.trim().isEmpty()) {
                String value = String.valueOf(10_000_000_000L + ThreadLocalRandom.current().nextLong(89_999_999_999L));
                id.click();
                id.pressSequentially(value);
                System.out.println("VKYC EXT: ID number entered");
            } else {
                System.out.println("VKYC EXT: ID number is already filled by the page");
            }
        } catch (PlaywrightException e) {
            System.out.println("VKYC EXT WARNING: could not handle the ID number field: " + firstLine(e));
        }
    }

    /** Checks a Yes radio by id (the input sits under a styled tile, so the check is forced). */
    private void checkRadio(String id) {
        Locator radio = ui().locator("#" + id).first();
        try {
            radio.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(15_000));
        } catch (PlaywrightException e) {
            System.out.println("VKYC EXT WARNING: radio #" + id + " not found");
            return;
        }
        try {
            radio.check(new Locator.CheckOptions().setForce(true).setTimeout(5_000));
        } catch (PlaywrightException e) {
            radio.evaluate("el => el.click()");
        }
        boolean on = false;
        try {
            on = radio.isChecked();
        } catch (PlaywrightException ignored) { }
        System.out.println("VKYC EXT: radio #" + id + " checked=" + on);
    }

    private void tickAllCheckboxesInPopup() {
        Locator boxes = ui().locator(OPEN_MODAL + " input[type='checkbox']:visible");
        int count = boxes.count();
        if (count == 0) {
            System.out.println("VKYC EXT WARNING: no checkbox found in the popup");
            return;
        }
        for (int i = 0; i < count; i++) {
            tick(boxes.nth(i), "popup checkbox " + (i + 1) + " of " + count);
        }
    }

    private void saveImage(String what) {
        Locator save = ui().locator(OPEN_MODAL + " button.btn-save").first();
        save.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(15_000));
        for (int attempt = 1; attempt <= 3; attempt++) {
            waitUntil(save::isEnabled, 10_000);
            realClick(save, "Save Image (" + what + ")");
            System.out.println("VKYC EXT: Save Image clicked for " + what + " (attempt " + attempt + ")");
            if (waitUntil(() -> ui().locator(OPEN_MODAL).count() == 0, 10_000)) {
                System.out.println("VKYC EXT: popup closed, " + what + " saved");
                return;
            }
            System.out.println("VKYC EXT: popup is still open after Save Image, trying again");
            tickAllCheckboxesInPopup();
        }
        throw new IllegalStateException("The capture popup did not close after Save Image: " + what);
    }

    /**
     * Waits up to waitMs for a popup with a cross button (MITC, KFS) and closes it; continues when none shows.
     * The MITC popup is inside an iframe, so every frame of the page is searched.
     */
    private void closePopup(String name, int waitMs) {
        Locator close = null;
        long end = System.currentTimeMillis() + waitMs;
        while (close == null && System.currentTimeMillis() < end) {
            close = findCloseButton();
            if (close == null) {
                pause(500);
            }
        }
        if (close == null) {
            System.out.println("VKYC EXT: no popup on this screen (" + name + "), continuing");
            return;
        }
        pause(1000);   // let the popup content render
        realClick(close, name + " popup close (x)");
        if (waitUntil(() -> !anyModalOpen(), 10_000)) {
            System.out.println("VKYC EXT: popup closed (" + name + ")");
        } else {
            System.out.println("VKYC EXT WARNING: the popup is still open after clicking the cross (" + name + ")");
        }
    }

    /** The cross button of an open popup, in the wizard frame or in any iframe; null when there is none. */
    private Locator findCloseButton() {
        for (Frame f : agent.frames()) {
            try {
                Locator l = f.locator(".modal.show button.close:visible").first();
                if (l.count() > 0) {
                    return l;
                }
            } catch (RuntimeException ignored) { }
        }
        return null;
    }

    private boolean anyModalOpen() {
        for (Frame f : agent.frames()) {
            try {
                if (f.locator(OPEN_MODAL).count() > 0) {
                    return true;
                }
            } catch (RuntimeException ignored) { }
        }
        return false;
    }

    private void chooseType(String preferredLabel) {
        Locator select = ui().locator(STEP_BODY + " select.form-select").first();
        select.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(30_000));
        try {
            select.selectOption(new SelectOption().setLabel(preferredLabel), selectOptions(5_000));
        } catch (PlaywrightException e) {
            select.selectOption(new SelectOption().setIndex(1), selectOptions(10_000));
        }
        System.out.println("VKYC EXT: type selected: " + selectedText(select));
        pause(1000);   // the capture buttons show up after the type is chosen
    }

    /**
     * Clicks Save & Next and waits until the wizard really moves on. When it does not
     * (for example the customer's location has not arrived yet) it tries again.
     */
    private void saveAndNext() {
        int before = currentStep();
        String beforeTitle = stepTitle();
        for (int attempt = 1; attempt <= 8; attempt++) {
            Locator next = ui().locator("a.vkycActionNext:visible").first();
            try {
                next.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE).setTimeout(20_000));
            } catch (PlaywrightException e) {
                System.out.println("VKYC EXT: Save & Next is not visible yet (attempt " + attempt + ")");
                pause(2000);
                continue;
            }
            realClick(next, "Save & Next");
            System.out.println("VKYC EXT: Save & Next clicked (from step " + before + ", attempt " + attempt + ")");
            if (waitUntil(() -> moved(before, beforeTitle), 8_000)) {
                pause(1000);   // let the slide animation finish before the new screen is looked at
                System.out.println("VKYC EXT: now on step " + currentStep() + ": " + stepTitle());
                return;
            }
            System.out.println("VKYC EXT: still on step " + currentStep() + ". Page says: " + pageMessage());
            pause(2000);
        }
        throw new IllegalStateException("Save & Next did not move the Video KYC on from step " + before
                + " (" + beforeTitle + "). Page says: " + pageMessage());
    }

    private boolean moved(int before, String beforeTitle) {
        int now = currentStep();
        if (before > 0 && now > 0) {
            return now > before;
        }
        return !stepTitle().equals(beforeTitle);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------
    private void step(String text) {
        System.out.println("VKYC EXT STEP: " + currentStep() + " - " + text + "  [screen: " + stepTitle() + "]");
    }

    private boolean isVisible(String selector) {
        try {
            Locator l = ui().locator(selector).first();
            return l.count() > 0 && l.isVisible();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Wizard step number (1-based), read from the id of the current step section (example-vertical-p-N). */
    private int currentStep() {
        try {
            String id = ui().locator(STEP_BODY).first().getAttribute("id");
            Matcher m = Pattern.compile("-p-(\\d+)$").matcher(id == null ? "" : id);
            return m.find() ? Integer.parseInt(m.group(1)) + 1 : -1;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private String stepTitle() {
        try {
            return ui().locator(STEP_BODY + " .agentTaskName").first().innerText().trim();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private String pageMessage() {
        try {
            String text = ui().locator(".swal2-popup:visible, .toast:visible, .alert:visible, " + OPEN_MODAL)
                    .first().innerText().replaceAll("\\s+", " ").trim();
            return text.substring(0, Math.min(text.length(), 150));
        } catch (RuntimeException e) {
            return "(nothing visible)";
        }
    }

    /** The frame that holds the wizard; falls back to the main frame. */
    private Frame ui() {
        if (ui != null && !ui.isDetached()) {
            return ui;
        }
        for (Frame f : agent.frames()) {
            try {
                if (f.locator(STEP_BODY).count() > 0) {
                    ui = f;
                    return f;
                }
            } catch (RuntimeException ignored) { }
        }
        return agent.mainFrame();
    }

    private void tick(Locator box, String name) {
        try {
            if (box.isChecked()) {
                return;
            }
            box.check(new Locator.CheckOptions().setTimeout(5_000));
        } catch (PlaywrightException e) {
            try {
                String id = box.getAttribute("id");
                if (id == null) {
                    throw e;
                }
                ui().locator("label[for='" + id + "']").first().click(new Locator.ClickOptions().setTimeout(5_000));
            } catch (PlaywrightException e2) {
                box.check(new Locator.CheckOptions().setForce(true).setTimeout(5_000));
            }
        }
        System.out.println("VKYC EXT: ticked " + name);
    }

    /** Normal click first; if that fails, a forced click. */
    private void realClick(Locator target, String what) {
        try {
            target.scrollIntoViewIfNeeded();
            target.click(new Locator.ClickOptions().setTimeout(10_000));
        } catch (PlaywrightException e) {
            System.out.println("VKYC EXT: normal click on '" + what + "' failed, forcing it: " + reason(e));
            target.click(new Locator.ClickOptions().setForce(true).setTimeout(10_000));
        }
    }

    private static Locator.SelectOptionOptions selectOptions(int timeoutMs) {
        return new Locator.SelectOptionOptions().setForce(true).setTimeout(timeoutMs);
    }

    private static String selectedText(Locator select) {
        try {
            return String.valueOf(select.evaluate(
                    "e => e.options[e.selectedIndex] ? e.options[e.selectedIndex].text.trim() : ''"));
        } catch (RuntimeException e) {
            return "(unknown)";
        }
    }

    // Playwright puts the cause of a failed click on the later lines of the message
    private static String reason(Exception e) {
        String all = String.valueOf(e.getMessage()).replaceAll("\\s+", " ").trim();
        return all.substring(0, Math.min(all.length(), 900));
    }

    private static String firstLine(Exception e) {
        return String.valueOf(e.getMessage()).split("\n")[0];
    }

    private boolean waitUntil(BooleanSupplier condition, int timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            try {
                if (condition.getAsBoolean()) {
                    return true;
                }
            } catch (RuntimeException ignored) { }
            pause(500);
        }
        return false;
    }

    private void pause(int ms) {
        try {
            if (!agent.isClosed()) {
                agent.waitForTimeout(ms);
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
}