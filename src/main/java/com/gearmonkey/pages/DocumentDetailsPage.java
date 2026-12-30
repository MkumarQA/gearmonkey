package com.gearmonkey.pages;

import com.microsoft.playwright.FileChooser;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.List;

public class DocumentDetailsPage {

    private final Page page;
    private final String progressMask = "#globalProgressPopupMask";

    public DocumentDetailsPage(Page page) {
        this.page = page;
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

    // A small valid PDF, padded to about 20 KB, built in memory (no files needed)
    private static byte[] dummyPdf(String title) {
        String text = "BT /F1 18 Tf 20 100 Td (" + title + ") Tj ET";
        StringBuilder sb = new StringBuilder();
        sb.append("%PDF-1.4\n");
        sb.append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        sb.append("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");
        sb.append("3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] "
                + "/Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>\nendobj\n");
        sb.append("4 0 obj\n<< /Length ").append(text.length()).append(" >>\nstream\n")
                .append(text).append("\nendstream\nendobj\n");
        sb.append("5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n");
        for (int i = 0; i < 300; i++) {
            sb.append("% dummy test document padding line ").append(i)
                    .append(" ..............................\n");
        }
        sb.append("trailer\n<< /Root 1 0 R /Size 6 >>\n%%EOF\n");
        return sb.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    // Click the page's own UPLOAD button and answer the file chooser; fall back to the hidden input
   // Set the file straight on the hidden input: no scrolling, no file chooser
private void upload(String label, String inputSelector, String fileName) {
    waitForMaskGone();
    FilePayload file = new FilePayload(fileName, "application/pdf", dummyPdf(label));
    page.locator(inputSelector).setInputFiles(file);
    System.out.println("Uploaded " + label + " (input): " + fileName);
    page.waitForTimeout(1500);
    waitForMaskGone(30000);
}

    // ---------- page ----------

    public void waitForPage() {
        step("wait for the document details page");
        page.waitForURL(url -> url.contains("DocumentDetails"),
                new Page.WaitForURLOptions().setTimeout(60000));
        waitForMaskGone(30000);
        page.waitForTimeout(2000);
        System.out.println("Document details page reached. URL: " + page.url());
    }

    // Path 2 of the page: "Upload Bank Statements" (the "Paperless" path will be a separate test)
   public void chooseUploadBankStatements() {
    step("click Upload Bank Statements");
    waitForMaskGone();
    page.locator("a.showUploadDocuments").first().dispatchEvent("click");
    page.locator("#Mdl_Documents_0__DocumentsExists").waitFor(new Locator.WaitForOptions()
            .setState(WaitForSelectorState.ATTACHED).setTimeout(20000));
    waitForMaskGone();
    page.waitForTimeout(1000);
}

    // ---------- uploads ----------

    public void uploadPhoto() {
    step("upload photo");
    upload("Photo", "#Mdl_Documents_0__DocumentsExists", "photo.pdf");
}

public void uploadPanCard() {
    step("upload PAN card");
    upload("PAN Card", "#Mdl_Documents_9__DocumentsExists", "pancard.pdf");
}

public void uploadBankStatement() {
    step("attach bank statement");
    upload("Bank Statement", "#Mdl_Documents_10__DocumentsExists", "bankstatement.pdf");
}

    public void uploadProofOfIncome() {
    step("proof of income: tick the checkbox, then upload");
    waitForMaskGone();
    Locator box = page.locator("#ISProofIncomeasBankST");
    try {
        // el.click() in the page's JS does not scroll, and still fires the click handlers
        box.evaluate("el => { if (!el.checked) el.click(); }");
        System.out.println("Proof of income checkbox ticked: " + box.isChecked());
    } catch (PlaywrightException e) {
        System.out.println("Could not tick the proof of income checkbox: "
                + e.getMessage().split("\n")[0]);
    }
    waitForMaskGone();
    upload("Proof of Income", "#Mdl_Documents_11__DocumentsExists", "proofofincome.pdf");
}

    // value 36 = Passport (35 UID, 37 Driving License, 38 Voters Identity Card ...)
   public void uploadProofOfAddress() {
    step("proof of address: select Passport, then upload");
    waitForMaskGone();
    page.locator("#Mdl_PhotoLTIdentityTypeCodeID").selectOption("36");
    System.out.println("Proof of address option selected: Passport");
    page.waitForTimeout(1500);
    upload("Proof of Address", "#Mdl_Documents_12__DocumentsExists", "proofofaddress.pdf");
}
    // ---------- finish ----------

    public void printValidationErrors() {
        List<String> errors = page.locator(".field-validation-error").allInnerTexts();
        for (String e : errors) {
            if (!e.isBlank()) {
                System.out.println("VALIDATION: " + e.trim());
            }
        }
    }

    public void clickFinish() {
        step("wait 2 seconds, then click Finish");
        page.waitForTimeout(2000);
        waitForMaskGone();
        printValidationErrors();
        Locator finish = page.locator("#DocumentDetails");
        try {
            finish.click(new Locator.ClickOptions().setTimeout(10000));
        } catch (PlaywrightException e) {
            System.out.println("Normal click failed, using a script click");
            finish.dispatchEvent("click");
        }
    }

    // wait until the page moves on from DocumentDetails
    public void waitForNextPage() {
        step("waiting for the page after Finish");
        long end = System.currentTimeMillis() + 90000;
        while (System.currentTimeMillis() < end) {
            try {
                if (!page.url().contains("DocumentDetails")) {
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
        page.screenshot(new Page.ScreenshotOptions().setPath(Paths.get("target/no-next-page-docs.png")));
        throw new IllegalStateException(
                "Still on DocumentDetails 90s after Finish (see VALIDATION / POPUP lines above)");
    }
}