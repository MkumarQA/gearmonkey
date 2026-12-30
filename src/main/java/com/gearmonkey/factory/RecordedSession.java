package com.gearmonkey.factory;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.ViewportSize;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.stream.Stream;

// Opens the GearMonkey (customer) browser and records it on video.
// The Lendez admin / agent windows are other browser contexts and are NOT recorded.
//   $env:RECORD_VIDEO="false"   turns the recording off
//   $env:VIDEO_DIR="D:\videos"  changes the folder (default target\videos)
//   $env:HEADLESS="true"        runs without a visible window (default: visible)
public class RecordedSession {

    // one browser per thread: testcase4 runs several test cases at the same time
    private static final class Session {
        Playwright playwright;
        Browser browser;
        BrowserContext context;
        Path videoDir;
    }

    private static final ThreadLocal<Session> CURRENT = new ThreadLocal<>();

    public static Page start() {
        boolean record = !"false".equalsIgnoreCase(System.getenv("RECORD_VIDEO"));
        boolean headless = "true".equalsIgnoreCase(System.getenv("HEADLESS"));

        Session s = new Session();
        CURRENT.set(s);
        s.playwright = Playwright.create();
        BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions().setHeadless(headless);
        if (!headless) {
            launch.setArgs(List.of("--start-maximized"));
        }
        s.browser = s.playwright.chromium().launch(launch);

        Browser.NewContextOptions options = fitWindow(new Browser.NewContextOptions(), 1280, 720);
        if (record) {
            String base = System.getenv("VIDEO_DIR");
            if (base == null || base.isBlank()) {
                base = "target/videos";
            }
            // the thread id keeps parallel runs that start in the same second apart
            s.videoDir = Paths.get(base, new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date())
                    + "-" + Thread.currentThread().getId());
            options.setRecordVideoDir(s.videoDir).setRecordVideoSize(1280, 720);
            System.out.println("VIDEO: recording the GearMonkey (customer) browser to "
                    + s.videoDir.toAbsolutePath());
        } else {
            System.out.println("VIDEO: recording is off (RECORD_VIDEO=false)");
        }

        s.context = s.browser.newContext(options);
        return s.context.newPage();
    }

    // visible window: the page fills the maximized window; headless has no screen, so keep a fixed size
    public static Browser.NewContextOptions fitWindow(Browser.NewContextOptions options, int width, int height) {
        if ("true".equalsIgnoreCase(System.getenv("HEADLESS"))) {
            return options.setViewportSize(width, height);
        }
        return options.setViewportSize((ViewportSize) null);
    }

    // closes the browser (this is what finishes the video files) and names the videos
    public static void stop() {
        Session s = CURRENT.get();
        if (s == null) {
            return;
        }
        try {
            if (s.context != null) {
                s.context.close();   // videos are written when the context closes
            }
        } catch (RuntimeException ignored) { }
        try {
            if (s.browser != null) {
                s.browser.close();
            }
        } catch (RuntimeException ignored) { }
        try {
            if (s.playwright != null) {
                s.playwright.close();
            }
        } catch (RuntimeException ignored) { }
        CURRENT.remove();

        nameVideos(s.videoDir);
    }
    // every tab of the customer browser gets its own file: gearmonkey-1.webm is the first one opened
    private static void nameVideos(Path videoDir) {
        if (videoDir == null || !Files.isDirectory(videoDir)) {
            return;
        }
        try (Stream<Path> stream = Files.list(videoDir)) {
            List<Path> files = new ArrayList<>();
            stream.filter(p -> p.getFileName().toString().endsWith(".webm")).forEach(files::add);
            files.sort(Comparator.comparing(p -> {
                try {
                    return Files.readAttributes(p, BasicFileAttributes.class).creationTime();
                } catch (IOException e) {
                    return null;
                }
            }, Comparator.nullsLast(Comparator.naturalOrder())));

            int n = 0;
            for (Path file : files) {
                n++;
                Path target = videoDir.resolve("gearmonkey-" + n + ".webm");
                try {
                    Files.move(file, target);
                    System.out.println("VIDEO: saved " + target.toAbsolutePath()
                            + " (" + Files.size(target) / 1024 + " KB)");
                } catch (IOException e) {
                    System.out.println("VIDEO: saved " + file.toAbsolutePath() + " (could not rename it)");
                }
            }
            if (files.isEmpty()) {
                System.out.println("VIDEO: no video file was written in " + videoDir.toAbsolutePath());
            }
        } catch (IOException e) {
            System.out.println("VIDEO: could not list " + videoDir.toAbsolutePath() + ": " + e.getMessage());
        }
    }
}