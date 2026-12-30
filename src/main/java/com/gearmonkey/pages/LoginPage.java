package com.gearmonkey.pages;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.microsoft.playwright.options.WaitUntilState;
public class LoginPage {

    private Page page;

    private String languageModal = "#preferredLanguage";
    private String englishLanguage = "#english-language";
    private String progressMask = "#globalProgressPopupMask";
    private String cookieAccept = "#consent-accept";
    private String termsCheckbox = "#TNCCheckbox";
    private String proceedButton = "#Proceedbtn";

    public LoginPage(Page page) {
        this.page = page;
    }

    public void open(String url) {
    page.navigate(url, new Page.NavigateOptions()
            .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
            .setTimeout(60000));
}

    // Wait for network and the loading overlay to finish
    private void waitForPageIdle() {
        try {
            page.waitForLoadState(LoadState.NETWORKIDLE,
                    new Page.WaitForLoadStateOptions().setTimeout(15000));
        } catch (PlaywrightException ignored) { }
        try {
            page.locator(progressMask).waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.HIDDEN).setTimeout(20000));
        } catch (PlaywrightException ignored) { }
        page.waitForTimeout(1000);
    }

    // Nothing may cover the page before we type or click
    private void waitForOverlaysGone() {
        page.locator(progressMask).waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.HIDDEN).setTimeout(20000));
        page.locator(languageModal).waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.HIDDEN).setTimeout(15000));
    }

    // Step 1: click English, wait until the popup is really gone
    public void selectEnglish() {
        Locator modal = page.locator(languageModal);
        Locator english = page.locator(englishLanguage);

        for (int attempt = 1; attempt <= 3; attempt++) {
            english.waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.VISIBLE).setTimeout(15000));
            english.click();
            waitForPageIdle();

            boolean stillOpen = modal.isVisible();
            System.out.println("Attempt " + attempt + ": popup still open = "
                    + stillOpen + " | URL: " + page.url());
            if (!stillOpen) {
                return;
            }
        }
        throw new IllegalStateException("Language popup did not close after 3 attempts");
    }

    // Step 2: accept cookies in the footer banner
    public void acceptCookies() {
        try {
            page.locator(cookieAccept)
                .click(new Locator.ClickOptions().setTimeout(10000));
            System.out.println("Cookies accepted");
        } catch (PlaywrightException e) {
            System.out.println("Cookie banner not shown, continuing");
        }
    }

    // Step 3: phone number, terms, proceed
    public void enterMobileNumber(String number) {
        waitForOverlaysGone();
        Locator phone = page.locator("input[type='tel']").first();
        phone.click();
        phone.fill(number);
        String actual = phone.inputValue();
        if (!number.equals(actual)) {
            throw new IllegalStateException("The phone field does not hold the number that was typed");
        }
    }

    public void acceptTerms() {
        page.locator(termsCheckbox).check();
    }

    public void clickProceed() {
        waitForOverlaysGone();
        page.locator(proceedButton).click();
    }

    public boolean isProceedButtonVisible() {
        return page.locator(proceedButton).isVisible();
    }
}