package com.gearmonkey.pages;

import com.gearmonkey.db.DBConnection;
import com.gearmonkey.db.DBValidation;
import com.gearmonkey.utils.Env;
import com.microsoft.playwright.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;

public class EbvPage {
    private static final Path PAYLOAD =
            Path.of("src/test/resources/payloads/ebv-success.json");

    private final Page page;

    public EbvPage(Page page) {
        this.page = page;
    }

    /** true = API accepted, CanariFiStatus is 80 and product selection is shown */
    public boolean completePaperless(long customerId, String mobile, String loginUrl) throws Exception {
        System.out.println("EBV: clicking YES! Paperless");
        page.getByText("Paperless & Fastest Approval").first().click();

        String requestCode = waitForRequestCode(customerId);
        if (requestCode == null) {
            System.out.println("EBV: no RequestCode in CanariFi for " + customerId);
            return false;
        }
        System.out.println("EBV: CustomerIdentifier=" + customerId + " RequestCode=" + requestCode);

        String body = Files.readString(PAYLOAD, StandardCharsets.UTF_8);
        body = setValue(body, "CustomerIdentifier", String.valueOf(customerId));
        body = setValue(body, "RequestCode", requestCode);

        // sent outside the browser, so it cannot touch the customer's session
        HttpRequest request = HttpRequest.newBuilder(URI.create(Env.get("EBV_API_URL")))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("AccessToken", Env.get("EBV_ACCESS_TOKEN"))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = HttpClient.newHttpClient()
                .send(request, HttpResponse.BodyHandlers.ofString());
        System.out.println("EBV API status: " + response.statusCode() + " " + response.body());
        if (response.statusCode() == 401) {
    throw new IllegalStateException(
        "EBV API rejected the token (401): check the AccessToken header and EBV_ACCESS_TOKEN in .env");
}
        if (response.statusCode() / 100 != 2) {
            return false;
        }

        boolean status80 = false;
        for (int i = 0; i < 30 && !status80; i++) {
            status80 = DBValidation.isCanariFiStatus80(customerId);
            if (!status80) {
                page.waitForTimeout(2000);
            }
        }
        System.out.println("EBV: CanariFiStatus 80 = " + status80);
        if (!status80) {
            return false;
        }

        // the OneMoney popup keeps waiting for its own OTP; after a logout and a new login
        // the application opens the product selection by itself (status 80)
        System.out.println("EBV: status is 80, logging out and in again to reach the product selection");
        CustomerSession.logoutAndRelogin(page, mobile, loginUrl);
        if (productShown(120_000)) {
            return true;
        }
        describeStuckPage();
        throw new IllegalStateException(
                "CanariFiStatus is 80 but product selection did not open. URL: " + page.url());
    }

    private boolean productShown(int timeoutMs) {
        try {
            // the page holds #ILChooseloan twice, only one of them is visible
            page.locator("#ILChooseloan:visible").first()
                .waitFor(new Locator.WaitForOptions().setTimeout(timeoutMs));
            System.out.println("EBV: the product selection page is open");
            return true;
        } catch (TimeoutError e) {
            return false;
        }
    }

    // what is open when the product page does not come up: tabs (without their query), popups, screenshot
    private void describeStuckPage() {
        try {
            for (Page p : page.context().pages()) {
                System.out.println("EBV TAB: " + p.url().split("\\?")[0]);
            }
            for (Locator popup : page.locator(".modal.show:visible, .popup:visible").all()) {
                System.out.println("EBV POPUP: " + popup.innerText().replaceAll("\\s+", " ").trim());
            }
            for (Locator frame : page.locator("iframe:visible").all()) {
                System.out.println("EBV IFRAME: " + String.valueOf(frame.getAttribute("src")).split("\\?")[0]);
            }
            System.out.println("EBV BUTTONS: " + page.locator(
                    "button:visible, a.btn:visible, input[type=button]:visible").evaluateAll(
                    "els => els.map(e => (e.id ? '#' + e.id + ' ' : '') + (e.innerText || e.value || '').trim())"));
            page.screenshot(new Page.ScreenshotOptions()
                    .setPath(Paths.get("target/ebv-no-product-page.png")).setFullPage(true));
        } catch (RuntimeException e) {
            System.out.println("EBV: could not describe the page: " + String.valueOf(e.getMessage()).split("\n")[0]);
        }
    }

    private static String setValue(String json, String key, String value) {
        return json.replaceFirst("(\"" + key + "\"\\s*:\\s*\")[^\"]*\"", "$1" + value + "\"");
    }

    private String waitForRequestCode(long customerId) throws SQLException {
        String sql = "SELECT TOP 1 RequestCode FROM CanariFi WHERE CustomerID = ? ORDER BY 1 DESC";
        for (int i = 0; i < 30; i++) {
            try (Connection con = DBConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setLong(1, customerId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && rs.getString(1) != null) {
                        return rs.getString(1).trim();
                    }
                }
            }
            page.waitForTimeout(2000);
        }
        return null;
    }
}