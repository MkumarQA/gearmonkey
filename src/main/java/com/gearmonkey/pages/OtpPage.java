package com.gearmonkey.pages;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitForSelectorState;

public class OtpPage {

    private final Page page;

    private final String progressMask = "#globalProgressPopupMask";
    private final String confirmButton =
            "button:has-text('Confirm OTP'), a:has-text('Confirm OTP'), input[value='Confirm OTP']";

    public OtpPage(Page page) {
        this.page = page;
    }

    private boolean stillOnOtpScreen() {
        return page.url().contains("ConfirmOTPScreen");
    }

    // Wait until the OTP boxes are on screen (after Proceed)
    public void waitForOtpScreen() {
        page.locator("#otp-1").waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.VISIBLE).setTimeout(30000));
    }

    // Type one digit per box; tolerate the page moving on by itself
    public void enterOtp(String otp) {
        if (otp == null || !otp.matches("\\d{6}")) {
            throw new IllegalArgumentException("OTP must be 6 digits");
        }

        // The loading mask blocks clicks, so wait for it to go away first
        try {
            page.locator(progressMask).waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.HIDDEN).setTimeout(15000));
        } catch (PlaywrightException ignored) { }

        if (!stillOnOtpScreen()) {
            System.out.println("Page already moved on, skipping OTP entry. URL: " + page.url());
            return;
        }

        try {
            for (int i = 0; i < 6; i++) {
                Locator box = page.locator("#otp-" + (i + 1));
                box.click();
                box.fill(String.valueOf(otp.charAt(i)));
            }
        } catch (PlaywrightException e) {
            if (stillOnOtpScreen()) {
                throw e;   // still on the OTP screen, so typing really failed
            }
            System.out.println("Page moved on while typing the OTP, continuing");
        }
    }

    // The page may submit by itself after the last digit, so Confirm is optional
    public void clickConfirm() {
        if (!stillOnOtpScreen()) {
            System.out.println("Page already moved on, no Confirm click needed");
            return;
        }
        try {
            page.locator(confirmButton).first()
                .click(new Locator.ClickOptions().setTimeout(5000));
        } catch (PlaywrightException e) {
            if (stillOnOtpScreen()) {
                throw e;
            }
            System.out.println("Page moved on while clicking Confirm, continuing");
        }
    }
}