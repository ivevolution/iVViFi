package com.ivvifi.analyzer;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory snapshot of the latest scanned AP list, real scan wall-clock time,
 * annotation revision counter, shared pause state, and auto-scan interval config.
 */
public final class ApLiveStore {

    public static final int[] SCAN_INTERVAL_OPTIONS = {3, 5, 15, 30, 0};
    public static final int DEFAULT_SCAN_INTERVAL_SEC = 30;
    private static final String PREF_SCAN = "ivvifi_scan_prefs";
    private static final String KEY_SCAN_INTERVAL = "wifi_scan_interval_sec";

    private static volatile List<Models.WifiApInfo> latestAps = Collections.emptyList();
    private static volatile long updatedAtMs = 0L;
    private static volatile long lastScanWallMs = 0L;
    private static volatile boolean paused = false;
    private static final AtomicInteger annotationVersion = new AtomicInteger(0);

    private static volatile boolean scanPrefLoaded = false;
    private static volatile int scanIntervalSec = DEFAULT_SCAN_INTERVAL_SEC;
    private static long lastAutoScanElapsedMs = 0L;

    private ApLiveStore() {}

    public static void update(List<Models.WifiApInfo> aps) {
        update(aps, 0L);
    }

    public static void update(List<Models.WifiApInfo> aps, long scanWallMs) {
        if (aps == null) {
            latestAps = Collections.emptyList();
        } else {
            latestAps = new ArrayList<>(aps);
        }
        updatedAtMs = System.currentTimeMillis();
        if (scanWallMs > 0L) {
            lastScanWallMs = scanWallMs;
        }
    }

    public static List<Models.WifiApInfo> getLatest() {
        return latestAps;
    }

    public static long getUpdatedAtMs() {
        return updatedAtMs;
    }

    public static long getLastScanWallMs() {
        return lastScanWallMs;
    }

    public static int getAnnotationVersion() {
        return annotationVersion.get();
    }

    public static void bumpAnnotationVersion() {
        annotationVersion.incrementAndGet();
    }

    public static boolean isPaused() {
        return paused;
    }

    public static void setPaused(boolean p) {
        paused = p;
    }

    public static int getScanIntervalSec(Context ctx) {
        if (!scanPrefLoaded && ctx != null) {
            synchronized (ApLiveStore.class) {
                if (!scanPrefLoaded) {
                    try {
                        SharedPreferences sp = ctx.getApplicationContext()
                                .getSharedPreferences(PREF_SCAN, Context.MODE_PRIVATE);
                        int saved = sp.getInt(KEY_SCAN_INTERVAL, DEFAULT_SCAN_INTERVAL_SEC);
                        scanIntervalSec = isValidScanInterval(saved) ? saved : DEFAULT_SCAN_INTERVAL_SEC;
                    } catch (Throwable ignored) {}
                    scanPrefLoaded = true;
                }
            }
        }
        return scanIntervalSec;
    }

    public static void setScanIntervalSec(Context ctx, int sec) {
        int valid = isValidScanInterval(sec) ? sec : DEFAULT_SCAN_INTERVAL_SEC;
        synchronized (ApLiveStore.class) {
            scanIntervalSec = valid;
            scanPrefLoaded = true;
            lastAutoScanElapsedMs = 0L;
        }
        if (ctx != null) {
            try {
                ctx.getApplicationContext()
                        .getSharedPreferences(PREF_SCAN, Context.MODE_PRIVATE)
                        .edit()
                        .putInt(KEY_SCAN_INTERVAL, valid)
                        .apply();
            } catch (Throwable ignored) {}
        }
    }

    public static boolean isValidScanInterval(int sec) {
        for (int opt : SCAN_INTERVAL_OPTIONS) {
            if (opt == sec) return true;
        }
        return false;
    }

    public static String formatScanIntervalShort(int sec) {
        return sec <= 0 ? "手动" : (sec + "s");
    }

    public static String formatScanIntervalLabel(int sec) {
        return sec <= 0 ? "仅手动" : (sec + "秒");
    }

    public static long getPollDelayMs(Context ctx) {
        int sec = getScanIntervalSec(ctx);
        if (sec == 3) return 1500L;
        if (sec == 5) return 2500L;
        return 2000L;
    }

    public static synchronized boolean tryAcquireAutoScanSlot(long nowElapsedMs, long intervalMs) {
        if (intervalMs <= 0L) return false;
        if (lastAutoScanElapsedMs == 0L || (nowElapsedMs - lastAutoScanElapsedMs) >= intervalMs) {
            lastAutoScanElapsedMs = nowElapsedMs;
            return true;
        }
        return false;
    }

    public static synchronized void markAutoScanTriggered(long nowElapsedMs) {
        lastAutoScanElapsedMs = nowElapsedMs;
    }
}
