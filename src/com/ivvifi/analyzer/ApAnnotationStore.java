package com.ivvifi.analyzer;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local per-BSSID annotation storage with an in-memory cache.
 */
public final class ApAnnotationStore {

    private static final String PREF_NAME = "ivvifi_ap_notes";
    private static final ConcurrentHashMap<String, String> CACHE = new ConcurrentHashMap<>();
    private static volatile boolean loaded = false;

    private ApAnnotationStore() {}

    private static void ensureLoaded(Context ctx) {
        if (loaded || ctx == null) return;
        synchronized (ApAnnotationStore.class) {
            if (loaded) return;
            try {
                SharedPreferences sp = ctx.getApplicationContext()
                        .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
                Map<String, ?> all = sp.getAll();
                if (all != null) {
                    for (Map.Entry<String, ?> e : all.entrySet()) {
                        if (e.getKey() != null && e.getValue() instanceof String) {
                            CACHE.put(e.getKey(), (String) e.getValue());
                        }
                    }
                }
            } catch (Throwable ignored) {}
            loaded = true;
        }
    }

    public static String get(Context ctx, String bssid) {
        if (ctx == null || bssid == null || bssid.isEmpty()) return "";
        ensureLoaded(ctx);
        String val = CACHE.get(bssid.toUpperCase(Locale.US));
        return val != null ? val : "";
    }

    public static void set(Context ctx, String bssid, String note) {
        if (ctx == null || bssid == null || bssid.isEmpty()) return;
        ensureLoaded(ctx);
        String key = bssid.toUpperCase(Locale.US);
        String trimmed = note != null ? note.trim() : "";
        if (trimmed.isEmpty()) {
            CACHE.remove(key);
        } else {
            CACHE.put(key, trimmed);
        }
        ApLiveStore.bumpAnnotationVersion();
        try {
            SharedPreferences sp = ctx.getApplicationContext()
                    .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            if (trimmed.isEmpty()) {
                sp.edit().remove(key).apply();
            } else {
                sp.edit().putString(key, trimmed).apply();
            }
        } catch (Throwable ignored) {}
    }
}
