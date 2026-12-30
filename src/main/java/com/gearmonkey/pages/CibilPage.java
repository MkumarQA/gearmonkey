package com.gearmonkey.pages;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.nio.file.Paths;

public class CibilPage {

    private final Page page;
    private final String proceedButton = "#btnProcessCibilHit";
    private final String progressMask = "#globalProgressPopupMask";

    public CibilPage(Page page) {
        this.page = page;
    }

    private static int envInt(String name, int fallback) {
        String value = System.getenv(name);
        return (value != null && value.matches("\\d+")) ? Integer.parseInt(value) : fallback;
    }

    private void step(String text) {
        System.out.println("STEP: " + text);
    }

    private String bodyText(int max) {
        try {
            String body = page.locator("body").innerText().replaceAll("\\s+", " ").trim();
            return body.substring(0, Math.min(body.length(), max));
        } catch (RuntimeException e) {
            return "";
        }
    }

    private boolean proceedVisible() {
        try {
            return page.locator(proceedButton).isVisible();
        } catch (PlaywrightException e) {
            return false;
        }
    }

    // text of a popup that is open but is not the "pre-approved" one (null when there is none)
    private String otherPopupText() {
        try {
            for (Locator modal : page.locator(".modal.show").all()) {
                if (modal.isVisible()) {
                    String text = modal.innerText().replaceAll("\\s+", " ").trim();
                    if (!text.isEmpty()) {
                        return text;
                    }
                }
            }
        } catch (PlaywrightException ignored) { }
        return null;
    }

    // Stay on the CIBIL polling page until the "pre-approved" popup shows, then click Proceed
    // $env:CIBIL_POLL_SECONDS = normal wait (default 60)
    // $env:CIBIL_POLL_MAX_SECONDS = hard limit while the page is still polling (default 180)
    public void waitForResultAndProceed() {
        step("waiting for the CIBIL result popup");
        int baseSeconds = envInt("CIBIL_POLL_SECONDS", 60);
        int maxSeconds = Math.max(baseSeconds, envInt("CIBIL_POLL_MAX_SECONDS", 180));

        long start = System.currentTimeMillis();
        String lastText = "";
        String lastPopup = "";
        boolean shown = false;
        boolean extendedNoticed = false;

        while ((System.currentTimeMillis() - start) / 1000 < maxSeconds) {
            long seconds = (System.currentTimeMillis() - start) / 1000;
            try {
                if (proceedVisible()) {
                    System.out.println("CIBIL popup shown after " + seconds + "s");
                    shown = true;
                    break;
                }

                // already on the next page without the popup
                if (page.url().contains("PersonalDetails")) {
                    System.out.println("CIBIL: already on the Personal details page after " + seconds + "s");
                    return;
                }

                String body = bodyText(2000);
                String shortText = body.substring(0, Math.min(body.length(), 150));
                if (!shortText.equals(lastText)) {
                    System.out.println("CIBIL POLL +" + seconds + "s | " + page.url() + " | " + shortText);
                    lastText = shortText;
                }

                String popup = otherPopupText();
                if (popup != null && !popup.equals(lastPopup)) {
                    lastPopup = popup;
                    System.out.println("CIBIL POPUP +" + seconds + "s: "
                            + popup.substring(0, Math.min(popup.length(), 300)));
                    String lower = popup.toLowerCase();
                    if (lower.contains("sorry") || lower.contains("not eligible") || lower.contains("failed")) {
                        page.screenshot(new Page.ScreenshotOptions()
                                .setPath(Paths.get("target/cibil-negative-result.png")));
                        throw new IllegalStateException("The CIBIL result popup says: " + popup);
                    }
                }

                boolean stillPolling = page.url().contains("CibilPopup")
                        || body.toLowerCase().contains("do not close the app");
                if (seconds >= baseSeconds) {
                    if (!stillPolling) {
                        break;   // the polling page is gone and no popup showed: nothing left to wait for
                    }
                    if (!extendedNoticed) {
                        extendedNoticed = true;
                        System.out.println("CIBIL: still polling after " + baseSeconds
                                + "s, waiting up to " + maxSeconds + "s while the page is loading");
                    }
                }
            } catch (PlaywrightException e) {
                // the page is changing right now: try again
            }
            page.waitForTimeout(1000);
        }

        if (!shown) {
            long total = (System.currentTimeMillis() - start) / 1000;
            try {
                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(Paths.get("target/no-cibil-popup.png")));
            } catch (RuntimeException ignored) { }
            System.out.println("CIBIL: no popup after " + total + "s. URL: " + page.url()
                    + " | " + bodyText(300));
            throw new IllegalStateException("The CIBIL popup did not appear within " + total
                    + "s (set $env:CIBIL_POLL_MAX_SECONDS to wait longer; see target\\no-cibil-popup.png)");
        }

        try {
            String popup = page.locator(".modal.show").first().innerText()
                    .replaceAll("\\s+", " ").trim();
            System.out.println("CIBIL POPUP: " + popup);
        } catch (PlaywrightException ignored) { }

        page.waitForTimeout(2000);
        step("click Proceed on the CIBIL popup");
        Locator proceed = page.locator(proceedButton);
        try {
            proceed.click(new Locator.ClickOptions().setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("Normal click failed, using a script click");
            proceed.dispatchEvent("click");
        }

        page.waitForURL(url -> url.contains("PersonalDetails"),
                new Page.WaitForURLOptions().setTimeout(60000));
        try {
            page.locator(progressMask).waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.HIDDEN).setTimeout(20000));
        } catch (PlaywrightException ignored) { }
        System.out.println("Personal details page reached. URL: " + page.url());
    }
}