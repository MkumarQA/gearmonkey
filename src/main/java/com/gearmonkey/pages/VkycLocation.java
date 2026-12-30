package com.gearmonkey.pages;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.Geolocation;

public class VkycLocation {

    // used ONLY when neither VKYC_LAT / VKYC_LON nor the machine's own location is available
    private static final double FALLBACK_LATITUDE = 17.4221275;
    private static final double FALLBACK_LONGITUDE = 78.3819117;

    private static Geolocation current = new Geolocation(FALLBACK_LATITUDE, FALLBACK_LONGITUDE);

    // the location chosen by apply(); also used for the agent's browser window
    public static Geolocation current() {
        return current;
    }

    // call on the customer's page (https) after the permissions have been granted
    public static void apply(Page page) {
        BrowserContext context = page.context();

        // 1. explicit values: $env:VKYC_LAT="17.44"  $env:VKYC_LON="78.38"
        String lat = System.getenv("VKYC_LAT");
        String lon = System.getenv("VKYC_LON");
        if (lat != null && lon != null && !lat.isBlank() && !lon.isBlank()) {
            try {
                current = new Geolocation(Double.parseDouble(lat.trim()), Double.parseDouble(lon.trim()));
                context.setGeolocation(current);
                System.out.println("VKYC LOCATION: using VKYC_LAT / VKYC_LON = "
                        + lat.trim() + ", " + lon.trim());
                return;
            } catch (NumberFormatException e) {
                System.out.println("VKYC LOCATION: VKYC_LAT / VKYC_LON are not numbers, ignoring them");
            }
        }

        // 2. the real location of this machine, read once and then kept for the whole call
        Geolocation real = readDeviceLocation(page);
        if (real != null) {
            current = real;
            context.setGeolocation(real);
            System.out.println("VKYC LOCATION: using this machine's location = "
                    + real.latitude + ", " + real.longitude);
            return;
        }

        // 3. fallback
        context.setGeolocation(current);
        System.out.println("VKYC LOCATION: WARNING - this machine's location is not available "
                + "(turn on Windows Location services, or set VKYC_LAT / VKYC_LON). "
                + "Using the fixed fallback " + FALLBACK_LATITUDE + ", " + FALLBACK_LONGITUDE);
    }

    private static Geolocation readDeviceLocation(Page page) {
        String text = "";
        try {
            Object result = page.evaluate("() => new Promise(resolve => {"
                    + " if (!navigator.geolocation) { resolve('unsupported'); return; }"
                    + " navigator.geolocation.getCurrentPosition("
                    + " p => resolve(p.coords.latitude + ',' + p.coords.longitude),"
                    + " e => resolve('error ' + e.code + ': ' + e.message),"
                    + " { timeout: 20000, maximumAge: 0 }); })");
            text = String.valueOf(result);
            String[] parts = text.split(",");
            return new Geolocation(Double.parseDouble(parts[0].trim()), Double.parseDouble(parts[1].trim()));
        } catch (RuntimeException e) {
            System.out.println("VKYC LOCATION: could not read this machine's location (" + text + ")");
            return null;
        }
    }
}