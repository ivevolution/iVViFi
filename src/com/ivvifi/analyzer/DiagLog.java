package com.ivvifi.analyzer;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/**
 * Lightweight in-memory diagnostic ring buffer (last 50 entries) for real-device troubleshooting.
 */
public final class DiagLog {

    private static final int MAX_ENTRIES = 50;
    private static final LinkedList<String> ENTRIES = new LinkedList<>();
    private static String lastMessage = "";

    private DiagLog() {}

    public static synchronized void log(String tag, String msg) {
        if (msg == null || msg.isEmpty()) return;
        String key = tag + ":" + msg;
        // Deduplicate consecutive identical messages to avoid spamming every 2s
        if (key.equals(lastMessage)) return;
        lastMessage = key;
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        ENTRIES.addFirst("[" + ts + "] [" + tag + "] " + msg);
        while (ENTRIES.size() > MAX_ENTRIES) {
            ENTRIES.removeLast();
        }
    }

    public static void warn(String tag, String context, Throwable t) {
        String detail = t == null ? "" : (t.getClass().getSimpleName() + (t.getMessage() != null ? ": " + t.getMessage() : ""));
        log(tag, context + (detail.isEmpty() ? "" : " -> " + detail));
    }

    public static synchronized List<String> snapshot() {
        return new ArrayList<>(ENTRIES);
    }

    public static synchronized String dumpText() {
        if (ENTRIES.isEmpty()) return "暂无异常或受限日志（运行正常）";
        StringBuilder sb = new StringBuilder();
        for (String s : ENTRIES) sb.append(s).append('\n');
        return sb.toString();
    }

    public static synchronized void clear() {
        ENTRIES.clear();
        lastMessage = "";
    }
}
