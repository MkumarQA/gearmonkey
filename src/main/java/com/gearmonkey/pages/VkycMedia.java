package com.gearmonkey.pages;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitUntilState;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;

public class VkycMedia {

    // replaces the camera and microphone with a canvas video and a silent audio track
    private static final String FAKE_MEDIA = """
            (() => {
              if (window.__vkycFake) { return; }
              window.__vkycFake = true;
              const md = navigator.mediaDevices;
              if (!md) { return; }

              function makeStream(constraints) {
                const tracks = [];
                if (!constraints || constraints.video) {
                  const canvas = document.createElement('canvas');
                  canvas.width = 640;
                  canvas.height = 480;
                  const g = canvas.getContext('2d');
                  let t = 0;
                  setInterval(() => {
                    t += 1;
                    g.fillStyle = 'rgb(' + ((t * 3) % 200) + ',120,170)';
                    g.fillRect(0, 0, 640, 480);
                    g.fillStyle = '#ffffff';
                    g.font = '32px sans-serif';
                    g.fillText('QA camera ' + t, 40, 240);
                  }, 200);
                  canvas.captureStream(10).getVideoTracks().forEach(tr => tracks.push(tr));
                }
                if (constraints && constraints.audio) {
                  const AC = window.AudioContext || window.webkitAudioContext;
                  const ac = new AC();
                  const dest = ac.createMediaStreamDestination();
                  const osc = ac.createOscillator();
                  const gain = ac.createGain();
                  gain.gain.value = 0.0001;
                  osc.connect(gain);
                  gain.connect(dest);
                  osc.start();
                  dest.stream.getAudioTracks().forEach(tr => tracks.push(tr));
                }
                return new MediaStream(tracks);
              }

              md.getUserMedia = async (constraints) => makeStream(constraints);
              md.enumerateDevices = async () => [
                { kind: 'videoinput', deviceId: 'qa-video', label: 'QA camera', groupId: 'qa' },
                { kind: 'audioinput', deviceId: 'qa-audio', label: 'QA microphone', groupId: 'qa' },
                { kind: 'audiooutput', deviceId: 'qa-speaker', label: 'QA speaker', groupId: 'qa' }
              ];
            })();
            """;

    private static final String DIAGNOSE = """
            async () => {
              const out = [];
              const withTimeout = (p, ms) => Promise.race([p,
                new Promise((_, rej) => setTimeout(() => rej(new Error('timeout after ' + ms + 'ms')), ms))]);

              out.push('fakeCamera=' + !!window.__vkycFake + ' secureContext=' + window.isSecureContext);
              out.push('userAgent=' + navigator.userAgent + ' webdriver=' + navigator.webdriver);
              out.push('document: readyState=' + document.readyState + ' title="' + document.title
                + '" frames=' + window.frames.length);
              const html = document.body ? document.body.innerHTML : '';
              out.push('body html length=' + html.length + ' text length='
                + (document.body ? document.body.innerText.trim().length : 0));
              out.push('body html start: ' + html.replace(/\\s+/g, ' ').substring(0, 300));

              for (const name of ['camera', 'microphone', 'geolocation']) {
                try {
                  const s = await navigator.permissions.query({ name });
                  out.push('permission ' + name + '=' + s.state);
                } catch (e) {
                  out.push('permission ' + name + ' query failed: ' + e.name);
                }
              }
              try {
                const d = await withTimeout(navigator.mediaDevices.enumerateDevices(), 5000);
                out.push('devices: ' + d.map(x => x.kind).join(','));
              } catch (e) {
                out.push('enumerateDevices failed: ' + e.message);
              }
              try {
                const s = await withTimeout(navigator.mediaDevices.getUserMedia({ video: true, audio: true }), 8000);
                out.push('getUserMedia OK: ' + s.getTracks().map(t => t.kind + ':' + t.label).join(', '));
                s.getTracks().forEach(t => t.stop());
              } catch (e) {
                out.push('getUserMedia FAILED: ' + e.name + ' - ' + e.message);
              }
              try {
                const pos = await new Promise((res, rej) =>
                  navigator.geolocation.getCurrentPosition(res, rej, { timeout: 8000 }));
                out.push('geolocation OK: ' + pos.coords.latitude + ',' + pos.coords.longitude);
              } catch (e) {
                out.push('geolocation FAILED: code ' + e.code + ' ' + e.message);
              }
              const buttons = Array.from(document.querySelectorAll(
                  'button, a.btn, input[type=button], input[type=submit]'))
                .filter(e => e.offsetParent !== null)
                .map(e => (e.innerText || e.value || '').trim())
                .filter(x => x);
              out.push('visible buttons: ' + buttons.join(' | '));
              return out.join('\\n');
            }
            """;

    private static final AtomicInteger EVENTS = new AtomicInteger();

    private static void log(String text) {
        if ((text.startsWith("VKYC REQUEST FAILED") || text.startsWith("VKYC HTTP")) && !text.contains("finextqa.xyz")) {
            return;
        }
        if ((text.startsWith("VKYC REQUEST FAILED") || text.startsWith("VKYC HTTP")) && !text.contains("finextqa.xyz")) {
            return;
        }
        if (EVENTS.incrementAndGet() <= 60) {   // never flood the console
            System.out.println(text.substring(0, Math.min(text.length(), 300)));
        }
    }

    // fake camera and microphone, unless $env:VKYC_FAKE_CAMERA='false'
    public static void install(BrowserContext context) {
        if ("false".equalsIgnoreCase(System.getenv("VKYC_FAKE_CAMERA"))) {
            System.out.println("VKYC MEDIA: using the real camera and microphone");
            return;
        }
        context.addInitScript(FAKE_MEDIA);
        System.out.println("VKYC MEDIA: fake camera and microphone installed "
                + "(set VKYC_FAKE_CAMERA=false to use the real ones)");
    }

    // prints browser console errors, page errors, failed requests and HTTP errors of a page
    public static void watch(Page p) {
        p.onConsoleMessage(m -> {
            String type = m.type();
            if (("error".equals(type) || "warning".equals(type)) && !m.text().contains("ERR_CERT_AUTHORITY_INVALID") && !m.text().contains("Permissions-Policy") && !m.text().contains("Meta Pixel")) {
                log("VKYC CONSOLE " + type + ": " + m.text());
            }
        });
        p.onPageError(e -> log("VKYC PAGE ERROR: " + e));
        p.onRequestFailed(r -> log("VKYC REQUEST FAILED: " + r.method() + " " + r.url()
                + " - " + r.failure()));
        p.onResponse(r -> {
            if (r.status() >= 400) {
                log("VKYC HTTP " + r.status() + " " + r.url());
            }
        });
    }

    private static int textLength(Page p) {
        try {
            return p.locator("body").innerText().trim().length();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // the compatibility page must show some text; if not: diagnose, reload once, check again
    public static void ensureRendered(Page p) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            long end = System.currentTimeMillis() + 20000;
            while (System.currentTimeMillis() < end) {
                int length = textLength(p);
                if (length > 0) {
                    System.out.println("VKYC MEDIA: the page shows text (" + length + " characters)");
                    return;
                }
                p.waitForTimeout(500);
            }
            System.out.println("VKYC MEDIA: the page body is still empty after 20s (attempt " + attempt + ")");
            diagnose(p);
            if (attempt == 1) {
                System.out.println("VKYC MEDIA: reloading the page once");
                try {
                    p.reload(new Page.ReloadOptions()
                            .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(60000));
                } catch (PlaywrightException e) {
                    System.out.println("VKYC MEDIA: reload failed: "
                            + String.valueOf(e.getMessage()).split("\n")[0]);
                }
            }
        }
        try {
            p.screenshot(new Page.ScreenshotOptions().setPath(Paths.get("target/vkyc-customer-blank.png")));
        } catch (RuntimeException ignored) { }
        throw new IllegalStateException("The Video KYC compatibility page stays blank "
                + "(see the VKYC MEDIA, VKYC CONSOLE and VKYC PAGE ERROR lines above)");
    }

    // prints what the browser can see; every line starts with VKYC MEDIA so filters show it
    public static void diagnose(Page page) {
        try {
            Object result = page.evaluate(DIAGNOSE);
            System.out.println("VKYC MEDIA: DIAGNOSIS for " + page.url());
            for (String line : String.valueOf(result).split("\n")) {
                System.out.println("VKYC MEDIA:    " + line);
            }
        } catch (PlaywrightException e) {
            System.out.println("VKYC MEDIA: DIAGNOSIS failed: " + String.valueOf(e.getMessage()).split("\n")[0]);
        }
    }
}