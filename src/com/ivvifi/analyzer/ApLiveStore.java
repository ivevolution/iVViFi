package com.ivvifi.analyzer;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private static final String KEY_LOW_MEM = "wifi_low_mem_mode";
    private static final String KEY_MAC_FMT = "wifi_mac_format";
    private static final String KEY_OLED_BLACK = "wifi_oled_black";
    private static final String KEY_KEEP_SEL = "wifi_keep_selected";

    public static final int MAC_FMT_COLON = 0;
    public static final int MAC_FMT_DASH = 1;
    public static final int MAC_FMT_PLAIN = 2;

    private static volatile boolean uiPrefsLoaded = false;
    private static volatile boolean lowMemMode = false;
    private static volatile int macFormat = MAC_FMT_COLON;
    private static volatile boolean oledBlackMode = false;
    private static volatile boolean keepSelectedVisible = true;

    private static volatile List<Models.WifiApInfo> latestAps = Collections.emptyList();
    private static volatile long updatedAtMs = 0L;
    private static volatile long lastScanWallMs = 0L;
    private static volatile boolean paused = false;
    private static final AtomicInteger annotationVersion = new AtomicInteger(0);
    private static final AtomicInteger sessionResetVersion = new AtomicInteger(0);
    private static volatile int sessionScanCount = 0;

    private static volatile boolean scanPrefLoaded = false;
    private static volatile int scanIntervalSec = DEFAULT_SCAN_INTERVAL_SEC;
    private static long lastAutoScanElapsedMs = 0L;
    private static volatile Boolean scanThrottleEnabled = null;
    private static final int MAX_ENV_EVENTS = 120;
    private static final java.util.ArrayDeque<Models.WifiEnvEvent> envEvents = new java.util.ArrayDeque<>();
    private static final AtomicInteger envEventVersion = new AtomicInteger(0);
    private static final java.util.concurrent.ConcurrentHashMap<String, android.net.wifi.ScanResult> rttScanCache = new java.util.concurrent.ConcurrentHashMap<>();

    public static void putRttScanResult(String bssid, android.net.wifi.ScanResult sr) {
        if (bssid != null && !bssid.isEmpty() && sr != null) {
            rttScanCache.put(bssid.toUpperCase(), sr);
        }
    }

    public static android.net.wifi.ScanResult getRttScanResult(String bssid) {
        if (bssid == null || bssid.isEmpty()) return null;
        return rttScanCache.get(bssid.toUpperCase());
    }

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

    public static int getSessionResetVersion() {
        return sessionResetVersion.get();
    }

    public static void requestSessionReset() {
        sessionResetVersion.incrementAndGet();
        sessionScanCount = 0;
        clearEnvEvents();
    }

    public static void recordEnvEvent(long wallMs, String type, String bssid, String ssid, String detail) {
        synchronized (envEvents) {
            if (envEvents.size() >= MAX_ENV_EVENTS) envEvents.removeLast();
            envEvents.addFirst(new Models.WifiEnvEvent(wallMs, type, bssid != null ? bssid : "",
                    ssid != null ? ssid : "", detail != null ? detail : ""));
            envEventVersion.incrementAndGet();
        }
    }

    public static List<Models.WifiEnvEvent> getEnvEvents() {
        synchronized (envEvents) {
            return new ArrayList<>(envEvents);
        }
    }

    public static int getEnvEventVersion() {
        return envEventVersion.get();
    }

    public static void clearEnvEvents() {
        synchronized (envEvents) {
            envEvents.clear();
            envEventVersion.incrementAndGet();
        }
    }

    /**
     * Detect co-channel BSS Color collisions among active Wi-Fi 6/7 APs and refresh diagnostic badges.
     */
    public static void detectBssColorConflicts(List<Models.WifiApInfo> aps) {
        if (aps == null || aps.isEmpty()) return;
        Map<String, Integer> colorCounts = new LinkedHashMap<>();
        for (Models.WifiApInfo ap : aps) {
            ap.bssColorConflict = false;
            if (!ap.stale && ap.bssColor > 0 && !ap.bssColorDisabled && ap.rssiDbm >= -85 && ap.channel > 0) {
                String k = ap.band + ":" + ap.channel + ":" + ap.bssColor;
                Integer c = colorCounts.get(k);
                colorCounts.put(k, c == null ? 1 : (c + 1));
            }
        }
        for (Models.WifiApInfo ap : aps) {
            if (!ap.stale && ap.bssColor > 0 && !ap.bssColorDisabled && ap.rssiDbm >= -85 && ap.channel > 0) {
                Integer c = colorCounts.get(ap.band + ":" + ap.channel + ":" + ap.bssColor);
                if (c != null && c >= 2) ap.bssColorConflict = true;
            }
            ap.diagBadges = WifiIeParser.computeDiagBadges(ap);
        }
    }

    public static int getSessionScanCount() {
        return sessionScanCount;
    }

    public static void setSessionScanCount(int count) {
        sessionScanCount = Math.max(0, count);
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

    public static Boolean getScanThrottleEnabled() {
        return scanThrottleEnabled;
    }

    public static void setScanThrottleEnabled(Boolean enabled) {
        scanThrottleEnabled = enabled;
    }

    /**
     * Groups BSSIDs that share the same first 5 octets (multi-SSID / multi-radio physical AP).
     * Assigns sequential group IDs (1..N) only when 2+ distinct BSSIDs share a prefix.
     */
    public static void assignMacGroups(List<Models.WifiApInfo> aps) {
        if (aps == null || aps.isEmpty()) return;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Models.WifiApInfo ap : aps) {
            ap.macGroupId = 0;
            String pfx = extractRadioPrefix(ap.bssid);
            if (pfx != null) {
                Integer c = counts.get(pfx);
                counts.put(pfx, c == null ? 1 : (c + 1));
            }
        }
        Map<String, Integer> groupIds = new LinkedHashMap<>();
        int nextId = 1;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() >= 2) {
                groupIds.put(e.getKey(), nextId++);
            }
        }
        if (groupIds.isEmpty()) return;
        for (Models.WifiApInfo ap : aps) {
            String pfx = extractRadioPrefix(ap.bssid);
            if (pfx != null) {
                Integer gid = groupIds.get(pfx);
                if (gid != null) ap.macGroupId = gid;
            }
        }
    }

    private static String extractRadioPrefix(String bssid) {
        if (bssid == null || bssid.length() < 14) return null;
        return bssid.substring(0, 14);
    }

    private static void ensureUiPrefs(Context ctx) {
        if (uiPrefsLoaded || ctx == null) return;
        synchronized (ApLiveStore.class) {
            if (!uiPrefsLoaded) {
                try {
                    SharedPreferences sp = ctx.getApplicationContext()
                            .getSharedPreferences(PREF_SCAN, Context.MODE_PRIVATE);
                    lowMemMode = sp.getBoolean(KEY_LOW_MEM, false);
                    int mf = sp.getInt(KEY_MAC_FMT, MAC_FMT_COLON);
                    macFormat = (mf >= 0 && mf <= 2) ? mf : MAC_FMT_COLON;
                    oledBlackMode = sp.getBoolean(KEY_OLED_BLACK, false);
                    keepSelectedVisible = sp.getBoolean(KEY_KEEP_SEL, true);
                } catch (Throwable ignored) {}
                uiPrefsLoaded = true;
            }
        }
    }

    public static boolean isLowMemMode(Context ctx) {
        ensureUiPrefs(ctx);
        return lowMemMode;
    }

    public static void setLowMemMode(Context ctx, boolean enabled) {
        lowMemMode = enabled;
        uiPrefsLoaded = true;
        if (ctx != null) {
            try {
                ctx.getApplicationContext().getSharedPreferences(PREF_SCAN, Context.MODE_PRIVATE)
                        .edit().putBoolean(KEY_LOW_MEM, enabled).apply();
            } catch (Throwable ignored) {}
        }
    }

    public static int getMacFormat(Context ctx) {
        ensureUiPrefs(ctx);
        return macFormat;
    }

    public static void setMacFormat(Context ctx, int fmt) {
        macFormat = (fmt >= 0 && fmt <= 2) ? fmt : MAC_FMT_COLON;
        uiPrefsLoaded = true;
        if (ctx != null) {
            try {
                ctx.getApplicationContext().getSharedPreferences(PREF_SCAN, Context.MODE_PRIVATE)
                        .edit().putInt(KEY_MAC_FMT, macFormat).apply();
            } catch (Throwable ignored) {}
        }
    }

    public static String formatMac(String bssid, int fmt) {
        if (bssid == null || bssid.isEmpty()) return "--";
        if (fmt == MAC_FMT_DASH) return bssid.replace(':', '-');
        if (fmt == MAC_FMT_PLAIN) return bssid.replace(":", "");
        return bssid;
    }

    public static boolean isOledBlackMode(Context ctx) {
        ensureUiPrefs(ctx);
        return oledBlackMode;
    }

    public static void setOledBlackMode(Context ctx, boolean enabled) {
        oledBlackMode = enabled;
        uiPrefsLoaded = true;
        if (ctx != null) {
            try {
                ctx.getApplicationContext().getSharedPreferences(PREF_SCAN, Context.MODE_PRIVATE)
                        .edit().putBoolean(KEY_OLED_BLACK, enabled).apply();
            } catch (Throwable ignored) {}
        }
    }

    public static boolean isKeepSelectedVisible(Context ctx) {
        ensureUiPrefs(ctx);
        return keepSelectedVisible;
    }

    public static void setKeepSelectedVisible(Context ctx, boolean enabled) {
        keepSelectedVisible = enabled;
        uiPrefsLoaded = true;
        if (ctx != null) {
            try {
                ctx.getApplicationContext().getSharedPreferences(PREF_SCAN, Context.MODE_PRIVATE)
                        .edit().putBoolean(KEY_KEEP_SEL, enabled).apply();
            } catch (Throwable ignored) {}
        }
    }

    private static volatile boolean detailTableVisible = false;

    public static void setDetailTableVisible(boolean visible) {
        detailTableVisible = visible;
    }

    public static boolean isDetailTableVisible() {
        return detailTableVisible;
    }
}
