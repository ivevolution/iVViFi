package com.ivvifi.analyzer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.DhcpInfo;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.RouteInfo;
import android.net.TransportInfo;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Collects Wi-Fi scan results (with IEEE 802.11 IE 11 QBSS Load, IE 70 11k, IE 127 11v)
 * and active connection info (using API 31+ NetworkCallback TransportInfo when available).
 * All API 29+/30+/31+/33+ calls are strictly isolated into static helper classes,
 * and every system callback is guarded against null / OEM exceptions.
 */
public class WifiCollector {

    private final Context ctx;
    private final WifiManager wm;
    private final ConnectivityManager cm;

    private volatile WifiInfo callbackWifiInfo;
    private Object scanResultsCallbackObj;
    private BroadcastReceiver scanReceiver;
    private ConnectivityManager.NetworkCallback wifiNetCallback;
    private boolean registered = false;

    private static final long STALE_GRACE_MS = 60_000L;

    private static final class CachedAp {
        long timestampUs;
        long firstSeenMs;
        long lastSeenMs;
        long rssiSum;
        int detectCount;
        int minRssi;
        int maxRssi;
        Models.WifiApInfo ap;
    }

    private final Map<String, CachedAp> apCache = new HashMap<>();
    private final Set<String> seenBssids = new HashSet<>();
    private final WifiIeParser.ParseState reusableIeState = new WifiIeParser.ParseState();
    private byte[] ieScratchBuf = new byte[256];
    private int lastResetVersion = 0;
    private int sessionScanCount = 0;
    private long lastMaxScanTsUs = 0L;
    private int lastRawCount = -1;
    private long lastStaleCheckElapsed = 0L;
    private List<Models.WifiApInfo> lastResultCache = null;
    private String lastRoamBssid = "";
    private int lastRoamRssi = -100;
    private long lastRoamAtMs = 0L;
    private int lastAnnotVersion = -1;

    public WifiCollector(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.wm = (WifiManager) this.ctx.getSystemService(Context.WIFI_SERVICE);
        this.cm = (ConnectivityManager) this.ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    public void registerCallbacks(Executor executor, final Runnable onScanAvailable) {
        if (registered) return;
        registered = true;

        // 1. Scan results listener
        if (wm != null && onScanAvailable != null) {
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    scanResultsCallbackObj = Api30WifiHelper.registerScanCallback(wm, executor, onScanAvailable);
                } else {
                    scanReceiver = new BroadcastReceiver() {
                        @Override
                        public void onReceive(Context context, Intent intent) {
                            try {
                                if (intent != null && WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(intent.getAction())) {
                                    onScanAvailable.run();
                                }
                            } catch (Throwable t) {
                                DiagLog.warn("WiFi", "扫描广播回调异常", t);
                            }
                        }
                    };
                    Api33ReceiverHelper.register(ctx, scanReceiver, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
                }
            } catch (Throwable t) {
                DiagLog.warn("WiFi", "注册扫描回调失败", t);
            }
        }

        // 2. API 31+ ConnectivityManager NetworkCallback with TransportInfo
        if (cm != null && Build.VERSION.SDK_INT >= 31) {
            try {
                wifiNetCallback = Api31WifiHelper.registerNetworkCallback(cm, new Api31WifiHelper.WifiInfoSink() {
                    @Override
                    public void onWifiInfo(WifiInfo info) {
                        callbackWifiInfo = info;
                    }
                });
            } catch (Throwable t) {
                DiagLog.warn("WiFi", "注册 API31 NetworkCallback 失败", t);
            }
        }
    }

    public void unregisterCallbacks() {
        if (!registered) return;
        registered = false;
        try {
            if (Build.VERSION.SDK_INT >= 30 && wm != null && scanResultsCallbackObj != null) {
                Api30WifiHelper.unregisterScanCallback(wm, scanResultsCallbackObj);
                scanResultsCallbackObj = null;
            }
        } catch (Throwable ignored) {}
        try {
            if (scanReceiver != null) {
                ctx.unregisterReceiver(scanReceiver);
                scanReceiver = null;
            }
        } catch (Throwable ignored) {}
        try {
            if (cm != null && wifiNetCallback != null) {
                cm.unregisterNetworkCallback(wifiNetCallback);
                wifiNetCallback = null;
            }
        } catch (Throwable ignored) {}
        callbackWifiInfo = null;
    }

    public static final class WifiAccessState {
        public boolean wifiEnabled;
        public boolean hasFineLocation;
        public boolean hasCoarseOnly;
        public boolean hasNearbyWifi;
        public boolean locationServiceEnabled;
    }

    public static WifiAccessState diagnoseAccess(Context ctx, boolean wifiEnabled) {
        WifiAccessState st = new WifiAccessState();
        st.wifiEnabled = wifiEnabled;
        if (ctx == null) return st;
        try {
            st.hasFineLocation = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            boolean coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            st.hasCoarseOnly = coarse && !st.hasFineLocation;
            st.hasNearbyWifi = Build.VERSION.SDK_INT < 33
                    || ctx.checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES")
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {}
        st.locationServiceEnabled = isLocationServiceEnabled(ctx);
        return st;
    }

    public static boolean isLocationServiceEnabled(Context ctx) {
        if (ctx == null) return false;
        try {
            LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return false;
            if (Build.VERSION.SDK_INT >= 28) {
                return Api28LocationHelper.isLocationEnabled(lm);
            }
            return lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isPlaceholderBssid(String bssid) {
        if (bssid == null) return true;
        String b = bssid.trim();
        return b.isEmpty() || "00:00:00:00:00:00".equals(b) || "02:00:00:00:00:00".equals(b);
    }

    public static String stripSsidQuotes(String raw) {
        if (raw == null) return "";
        if (raw.startsWith("\"") && raw.endsWith("\"") && raw.length() >= 2) {
            return raw.substring(1, raw.length() - 1);
        }
        return raw;
    }

    public static boolean isUnknownSsid(String raw) {
        String s = stripSsidQuotes(raw).trim();
        return s.isEmpty() || "<unknown ssid>".equalsIgnoreCase(s);
    }

    public static int scoreWifiInfo(WifiInfo wi) {
        if (wi == null) return -1;
        int score = 0;
        if (!isPlaceholderBssid(wi.getBSSID())) score += 4;
        if (!isUnknownSsid(wi.getSSID())) score += 4;
        if (wi.getRssi() > -127) score += 2;
        if (wi.getFrequency() > 0) score += 1;
        if (wi.getLinkSpeed() > 0) score += 1;
        return score;
    }

    public static boolean isRedactedWifiInfo(WifiInfo wi) {
        if (wi == null) return true;
        return isPlaceholderBssid(wi.getBSSID()) || isUnknownSsid(wi.getSSID()) || wi.getRssi() <= -127;
    }

    public void refreshNetworkCallbackIfNeeded() {
        if (!registered || cm == null || Build.VERSION.SDK_INT < 31) return;
        if (callbackWifiInfo != null && !isRedactedWifiInfo(callbackWifiInfo)) return;
        try {
            if (wifiNetCallback != null) {
                cm.unregisterNetworkCallback(wifiNetCallback);
                wifiNetCallback = null;
            }
            callbackWifiInfo = null;
            wifiNetCallback = Api31WifiHelper.registerNetworkCallback(cm, new Api31WifiHelper.WifiInfoSink() {
                @Override
                public void onWifiInfo(WifiInfo info) {
                    callbackWifiInfo = info;
                }
            });
        } catch (Throwable t) {
            DiagLog.warn("WiFi", "重建 API31 NetworkCallback 失败", t);
        }
    }

    private boolean isActiveNetworkWifi() {
        if (cm == null) return false;
        try {
            Network active = cm.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private WifiInfo resolveBestWifiInfo() {
        WifiInfo best = callbackWifiInfo;
        int bestScore = scoreWifiInfo(best);
        if (best == null || isRedactedWifiInfo(best)) {
            if (wm != null) {
                try {
                    WifiInfo direct = wm.getConnectionInfo();
                    int s = scoreWifiInfo(direct);
                    if (s > bestScore) {
                        best = direct;
                        bestScore = s;
                    }
                } catch (Throwable ignored) {}
            }
            if (Build.VERSION.SDK_INT >= 31 && cm != null && (best == null || isRedactedWifiInfo(best))) {
                WifiInfo capWi = Api31WifiHelper.getActiveWifiInfo(cm);
                int s = scoreWifiInfo(capWi);
                if (s > bestScore) {
                    best = capWi;
                }
            }
        }
        return best;
    }

    public boolean isWifiEnabled() {
        try {
            return wm != null && wm.isWifiEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    public Boolean isScanThrottleEnabled() {
        if (wm == null || Build.VERSION.SDK_INT < 30) return null;
        return Api30WifiHelper.isScanThrottleEnabled(wm);
    }

    @SuppressWarnings("deprecation")
    public boolean triggerScan() {
        if (wm == null) return false;
        ApLiveStore.markAutoScanTriggered(SystemClock.elapsedRealtime());
        try {
            return wm.startScan();
        } catch (Throwable t) {
            DiagLog.warn("WiFi", "触发扫描受限(系统节流)", t);
            return false;
        }
    }

    public void maybeAutoTriggerScan() {
        int sec = ApLiveStore.getScanIntervalSec(this.ctx);
        if (sec <= 0 || ApLiveStore.isPaused()) return;
        long now = SystemClock.elapsedRealtime();
        if (ApLiveStore.tryAcquireAutoScanSlot(now, sec * 1000L)) {
            triggerScan();
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    public String getConnectedBssid() {
        if (wm == null) return "";
        try {
            WifiInfo wi = resolveBestWifiInfo();
            if (wi == null) return "";
            String bssid = wi.getBSSID();
            if (isPlaceholderBssid(bssid)) return "";
            return bssid.toUpperCase(Locale.US);
        } catch (Throwable t) {
            return "";
        }
    }

    @SuppressLint("MissingPermission")
    public List<Models.WifiApInfo> collectScanResults(String connectedBssid) {
        RFMath.initOuiAssets(this.ctx);
        List<Models.WifiApInfo> list = new ArrayList<>();
        if (wm == null) return list;
        try {
            List<ScanResult> raw = wm.getScanResults();
            if (raw == null) return list;
            ApLiveStore.setScanThrottleEnabled(isScanThrottleEnabled());
            long nowWall = System.currentTimeMillis();
            long nowElapsed = SystemClock.elapsedRealtime();
            long maxScanTsUs = 0L;
            synchronized (apCache) {
                int resetVer = ApLiveStore.getSessionResetVersion();
                if (resetVer != lastResetVersion) {
                    lastResetVersion = resetVer;
                    apCache.clear();
                    sessionScanCount = 0;
                    lastMaxScanTsUs = 0L;
                    lastRawCount = -1;
                    lastResultCache = null;
                }
                for (ScanResult sr : raw) {
                    if (sr != null && sr.timestamp > maxScanTsUs) {
                        maxScanTsUs = sr.timestamp;
                    }
                }
                if (maxScanTsUs > 0L && maxScanTsUs == lastMaxScanTsUs
                        && lastResultCache != null && raw.size() == lastRawCount
                        && (nowElapsed - lastStaleCheckElapsed) < 5000L) {
                    int curAnnotVer = ApLiveStore.getAnnotationVersion();
                    boolean refreshAnnot = (curAnnotVer != lastAnnotVersion);
                    for (Models.WifiApInfo ap : lastResultCache) {
                        if (refreshAnnot) ap.annotation = ApAnnotationStore.get(this.ctx, ap.bssid);
                        ap.isConnected = !ap.stale && connectedBssid != null && !connectedBssid.isEmpty()
                                && connectedBssid.equalsIgnoreCase(ap.bssid);
                    }
                    if (refreshAnnot) lastAnnotVersion = curAnnotVer;
                    return lastResultCache;
                }
                lastAnnotVersion = ApLiveStore.getAnnotationVersion();
                lastStaleCheckElapsed = nowElapsed;
                boolean isNewEpoch = (maxScanTsUs > 0L && maxScanTsUs != lastMaxScanTsUs)
                        || (sessionScanCount == 0 && !raw.isEmpty());
                if (isNewEpoch) {
                    sessionScanCount++;
                    lastMaxScanTsUs = maxScanTsUs;
                    ApLiveStore.setSessionScanCount(sessionScanCount);
                }
                lastRawCount = raw.size();
                seenBssids.clear();
                for (ScanResult sr : raw) {
                    if (sr == null) continue;
                    long srTsUs = sr.timestamp;
                    long srWallMs = srTsUs > 0L
                            ? (nowWall - Math.max(0L, nowElapsed - (srTsUs / 1000L)))
                            : nowWall;
                    String bssid = sr.BSSID != null ? sr.BSSID.toUpperCase(Locale.US) : "";
                    CachedAp cached = !bssid.isEmpty() ? apCache.get(bssid) : null;
                    if (!bssid.isEmpty()) {
                        seenBssids.add(bssid);
                        if (cached != null && srTsUs > 0L && cached.timestampUs == srTsUs) {
                            Models.WifiApInfo ap = cached.ap;
                            ap.stale = false;
                            ap.sessionScans = sessionScanCount;
                            ap.detectPct = sessionScanCount > 0
                                    ? Math.min(100, (int) Math.round(cached.detectCount * 100.0 / sessionScanCount)) : 100;
                            ap.annotation = ApAnnotationStore.get(this.ctx, ap.bssid);
                            ap.isConnected = connectedBssid != null && !connectedBssid.isEmpty()
                                    && connectedBssid.equalsIgnoreCase(ap.bssid);
                            list.add(ap);
                            continue;
                        }
                    }

                    Models.WifiApInfo ap = new Models.WifiApInfo();
                    String s = extractSsid(sr);
                    ap.ssid = (s == null || s.isEmpty()) ? "<隐藏网络>" : s;
                    ap.bssid = bssid;
                    ap.vendor = RFMath.lookupOuiVendor(ap.bssid);
                    ap.rssiDbm = sr.level;
                    ap.frequencyMHz = sr.frequency;
                    ap.channel = RFMath.wifiFreqToChannel(sr.frequency);
                    ap.band = RFMath.wifiBandLabel(sr.frequency);
                    ap.channelWidthMHz = mapChannelWidth(sr.channelWidth);
                    ap.centerFreqMHz = sr.centerFreq0 > 0 ? sr.centerFreq0 : sr.frequency;
                    ap.capabilities = sr.capabilities != null ? sr.capabilities : "";
                    ap.security = parseSecurity(ap.capabilities);
                    ap.standard = parseStandard(sr);

                    reusableIeState.reset();
                    if (Build.VERSION.SDK_INT >= 30) {
                        ieScratchBuf = Api30WifiHelper.parseInformationElements(
                                sr, ap, reusableIeState, ieScratchBuf, ApLiveStore.isLowMemMode(this.ctx));
                    }
                    try {
                        if (sr.is80211mcResponder()) { reusableIeState.hasMc = true; ApLiveStore.putRttScanResult(bssid, sr); }
                    } catch (Throwable ignored) {}
                    if (ap.apName.isEmpty()) {
                        CharSequence vn = sr.venueName;
                        if (vn != null && vn.length() > 0) {
                            ap.apName = vn.toString().trim();
                        } else if (sr.operatorFriendlyName != null && sr.operatorFriendlyName.length() > 0) {
                            ap.apName = sr.operatorFriendlyName.toString().trim();
                        }
                    }
                    if (ap.capabilities.contains("FT/") || ap.capabilities.contains("FT-")) {
                        ap.has11r = true;
                    }
                    WifiIeParser.finalizeAp(ap, reusableIeState);
                    ap.has80211mc = reusableIeState.hasMc;
                    ap.channelRange = WifiIeParser.computeChannelRange(
                            ap.channel, ap.centerChannel, ap.channelWidthMHz, ap.band);
                    if (Build.VERSION.SDK_INT >= 33) {
                        Api33WifiHelper.fillMloInfo(sr, ap);
                    }
                    ap.annotation = ApAnnotationStore.get(this.ctx, ap.bssid);
                    ap.extraFlags = buildExtraFlags(ap);
                    ap.isConnected = connectedBssid != null && !connectedBssid.isEmpty()
                            && connectedBssid.equalsIgnoreCase(ap.bssid);
                    ap.stale = false;

                    if (!bssid.isEmpty()) {
                        CachedAp entry = cached;
                        if (entry == null) {
                            entry = new CachedAp();
                            entry.firstSeenMs = srWallMs;
                            entry.lastSeenMs = srWallMs;
                            entry.detectCount = 1;
                            entry.rssiSum = ap.rssiDbm;
                            entry.minRssi = ap.rssiDbm;
                            entry.maxRssi = ap.rssiDbm;
                            apCache.put(bssid, entry);
                            if (sessionScanCount > 1) {
                                ApLiveStore.recordEnvEvent(srWallMs, "新发现", bssid, ap.ssid,
                                        ap.band + " CH" + ap.channel + " · " + ap.rssiDbm + " dBm");
                            }
                        } else {
                            if (entry.ap != null && sessionScanCount > 1) {
                                if (entry.ap.channel != ap.channel || entry.ap.channelWidthMHz != ap.channelWidthMHz) {
                                    ApLiveStore.recordEnvEvent(srWallMs, "信道变更", bssid, ap.ssid,
                                            "CH" + entry.ap.channel + "/" + entry.ap.channelWidthMHz + "M → CH" + ap.channel + "/" + ap.channelWidthMHz + "M");
                                }
                                if (entry.ap.security != null && !entry.ap.security.equals(ap.security)) {
                                    ApLiveStore.recordEnvEvent(srWallMs, "加密变更", bssid, ap.ssid,
                                            entry.ap.security + " → " + ap.security);
                                }
                            }
                            if (srTsUs <= 0L || entry.timestampUs != srTsUs) {
                                entry.detectCount++;
                                entry.rssiSum += ap.rssiDbm;
                                if (ap.rssiDbm < entry.minRssi) entry.minRssi = ap.rssiDbm;
                                if (ap.rssiDbm > entry.maxRssi) entry.maxRssi = ap.rssiDbm;
                            }
                            entry.lastSeenMs = srWallMs;
                        }
                        entry.timestampUs = srTsUs;
                        entry.ap = ap;
                        ap.firstSeenMs = entry.firstSeenMs;
                        ap.lastSeenMs = entry.lastSeenMs;
                        ap.detectCount = entry.detectCount;
                        ap.minRssiDbm = entry.minRssi;
                        ap.maxRssiDbm = entry.maxRssi;
                        ap.avgRssiDbm = (int) Math.round((double) entry.rssiSum / entry.detectCount);
                        ap.sessionScans = sessionScanCount;
                        ap.detectPct = sessionScanCount > 0
                                ? Math.min(100, (int) Math.round(entry.detectCount * 100.0 / sessionScanCount)) : 100;
                    } else {
                        ap.firstSeenMs = srWallMs;
                        ap.lastSeenMs = srWallMs;
                        ap.detectCount = 1;
                        ap.minRssiDbm = ap.rssiDbm;
                        ap.maxRssiDbm = ap.rssiDbm;
                        ap.avgRssiDbm = ap.rssiDbm;
                    }
                    list.add(ap);
                }
                Iterator<Map.Entry<String, CachedAp>> it = apCache.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<String, CachedAp> e = it.next();
                    if (!seenBssids.contains(e.getKey())) {
                        CachedAp staleEntry = e.getValue();
                        if (staleEntry != null && staleEntry.ap != null
                                && (nowWall - staleEntry.lastSeenMs) <= STALE_GRACE_MS) {
                            if (!staleEntry.ap.stale && sessionScanCount > 1) {
                                ApLiveStore.recordEnvEvent(nowWall, "消失", staleEntry.ap.bssid, staleEntry.ap.ssid,
                                        "最后信号 " + staleEntry.ap.rssiDbm + " dBm");
                            }
                            staleEntry.ap.stale = true;
                            staleEntry.ap.isConnected = false;
                            staleEntry.ap.rawIes = null;
                            staleEntry.ap.sessionScans = sessionScanCount;
                            staleEntry.ap.detectPct = sessionScanCount > 0
                                    ? Math.min(100, (int) Math.round(staleEntry.detectCount * 100.0 / sessionScanCount)) : 0;
                            staleEntry.ap.annotation = ApAnnotationStore.get(this.ctx, staleEntry.ap.bssid);
                            list.add(staleEntry.ap);
                        } else {
                            it.remove();
                        }
                    }
                }
            }
            ApLiveStore.assignMacGroups(list);
            ApLiveStore.detectBssColorConflicts(list);
            if (connectedBssid != null && !connectedBssid.isEmpty() && !"00:00:00:00:00:00".equals(connectedBssid)) {
                int curRssi = -100;
                String curSsid = "";
                for (Models.WifiApInfo a : list) {
                    if (a.isConnected) { curRssi = a.rssiDbm; curSsid = a.ssid; break; }
                }
                if (!lastRoamBssid.isEmpty() && !lastRoamBssid.equalsIgnoreCase(connectedBssid)) {
                    long dwellSec = lastRoamAtMs > 0L ? Math.max(0L, (nowWall - lastRoamAtMs) / 1000L) : 0L;
                    ApLiveStore.recordEnvEvent(nowWall, "漫游", connectedBssid, curSsid,
                            lastRoamBssid + " (" + lastRoamRssi + ") → " + connectedBssid + " (" + curRssi + " dBm, 驻留" + dwellSec + "s)");
                    lastRoamAtMs = nowWall;
                } else if (lastRoamBssid.isEmpty()) {
                    lastRoamAtMs = nowWall;
                }
                lastRoamBssid = connectedBssid;
                lastRoamRssi = curRssi;
            }
            Collections.sort(list, new Comparator<Models.WifiApInfo>() {
                @Override
                public int compare(Models.WifiApInfo a, Models.WifiApInfo b) {
                    if (a.isConnected != b.isConnected) return a.isConnected ? -1 : 1;
                    if (a.stale != b.stale) return a.stale ? 1 : -1;
                    return Integer.compare(b.rssiDbm, a.rssiDbm);
                }
            });
            long scanWallMs = 0L;
            if (maxScanTsUs > 0L) {
                long ageMs = Math.max(0L, SystemClock.elapsedRealtime() - (maxScanTsUs / 1000L));
                scanWallMs = System.currentTimeMillis() - ageMs;
            }
            synchronized (apCache) { lastResultCache = list; }
            ApLiveStore.update(list, scanWallMs);
        } catch (SecurityException se) {
            DiagLog.log("WiFi", "读取扫描列表缺少定位权限");
        } catch (Throwable t) {
            DiagLog.warn("WiFi", "采集 Wi-Fi 列表异常", t);
        }
        return list;
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    public Models.WifiConnectionInfo collectConnection(List<Models.WifiApInfo> scannedAps) {
        Models.WifiConnectionInfo info = new Models.WifiConnectionInfo();
        if (wm == null) return info;
        try {
            boolean activeWifi = isActiveNetworkWifi();
            WifiInfo wi = resolveBestWifiInfo();
            if (wi == null) return info;
            boolean badBssid = isPlaceholderBssid(wi.getBSSID());
            int rawRssi = wi.getRssi();
            int rawFreq = wi.getFrequency();
            int rawSpeed = wi.getLinkSpeed();
            if (!activeWifi && badBssid && rawRssi <= -127 && rawSpeed <= 0 && rawFreq <= 0) {
                return info;
            }
            if (wi.getNetworkId() == -1 && rawRssi <= -127 && !activeWifi && rawSpeed <= 0) {
                return info;
            }
            String rawSsid = stripSsidQuotes(wi.getSSID());
            if ("<unknown ssid>".equalsIgnoreCase(rawSsid)) {
                WifiAccessState st = diagnoseAccess(this.ctx, isWifiEnabled());
                if (!st.hasFineLocation) {
                    rawSsid = st.hasCoarseOnly ? "需授予精确位置权限" : "需授予定位权限";
                } else if (!st.locationServiceEnabled) {
                    rawSsid = "需开启系统位置信息";
                } else {
                    rawSsid = "系统限制读取 SSID";
                }
            }

            info.connected = true;
            info.ssid = (rawSsid == null || rawSsid.isEmpty()) ? "<隐藏网络>" : rawSsid;
            info.bssid = badBssid ? "--" : wi.getBSSID().toUpperCase(Locale.US);
            info.vendor = badBssid ? "" : RFMath.lookupOuiVendor(info.bssid);
            info.rssiDbm = rawRssi;
            info.frequencyMHz = rawFreq > 0 ? rawFreq : 0;
            info.channel = info.frequencyMHz > 0 ? RFMath.wifiFreqToChannel(info.frequencyMHz) : 0;
            info.band = info.frequencyMHz > 0 ? RFMath.wifiBandLabel(info.frequencyMHz) : "--";
            info.linkSpeedMbps = Math.max(0, rawSpeed);
            if (Build.VERSION.SDK_INT >= 29) {
                info.txLinkSpeedMbps = Api29WifiHelper.getTxLinkSpeed(wi, info.linkSpeedMbps);
                info.rxLinkSpeedMbps = Api29WifiHelper.getRxLinkSpeed(wi, info.linkSpeedMbps);
            } else {
                info.txLinkSpeedMbps = info.linkSpeedMbps;
                info.rxLinkSpeedMbps = info.linkSpeedMbps;
            }
            if (Build.VERSION.SDK_INT >= 30) {
                info.standard = Api30WifiHelper.getWifiInfoStandard(wi);
                info.maxSupportedTxMbps = Api30WifiHelper.getMaxSupportedTxMbps(wi);
                info.maxSupportedRxMbps = Api30WifiHelper.getMaxSupportedRxMbps(wi);
            } else if (info.frequencyMHz > 0) {
                info.standard = info.frequencyMHz >= 5000 ? "802.11a/n/ac" : "802.11b/g/n";
            } else {
                info.standard = "--";
            }

            if (Build.VERSION.SDK_INT >= 33) {
                Api33WifiHelper.fillConnectionMlo(wi, info);
            }
            if (scannedAps != null) {
                for (Models.WifiApInfo ap : scannedAps) {
                    if (ap.bssid.equalsIgnoreCase(info.bssid)) {
                        info.channelWidthMHz = ap.channelWidthMHz;
                        info.security = ap.security;
                        info.stationCount = ap.stationCount;
                        info.channelUtilPct = ap.channelUtilPct;
                        if (!ap.standard.isEmpty() && !ap.standard.equals("802.11") && !"--".equals(ap.standard)) {
                            info.standard = ap.standard;
                        }
                        break;
                    }
                }
            }

            fillLinkProperties(info);
            if ("--".equals(info.ipv4)) {
                DhcpInfo dhcp = wm.getDhcpInfo();
                if (dhcp != null && dhcp.ipAddress != 0) {
                    info.ipv4 = intToIp(dhcp.ipAddress);
                    if ("--".equals(info.gateway) && dhcp.gateway != 0) info.gateway = intToIp(dhcp.gateway);
                    if ("--".equals(info.dns) && dhcp.dns1 != 0) {
                        info.dns = intToIp(dhcp.dns1) + (dhcp.dns2 != 0 ? ", " + intToIp(dhcp.dns2) : "");
                    }
                }
            }
        } catch (Throwable t) {
            DiagLog.warn("WiFi", "读取当前连接信息异常", t);
        }
        return info;
    }

    private void fillLinkProperties(Models.WifiConnectionInfo info) {
        if (cm == null) return;
        try {
            Network active = cm.getActiveNetwork();
            if (active == null) return;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return;
            LinkProperties lp = cm.getLinkProperties(active);
            if (lp == null) return;
            for (LinkAddress la : lp.getLinkAddresses()) {
                InetAddress addr = la.getAddress();
                if (addr instanceof Inet4Address && "--".equals(info.ipv4)) {
                    info.ipv4 = addr.getHostAddress() + "/" + la.getPrefixLength();
                } else if (addr instanceof Inet6Address && !addr.isLinkLocalAddress() && "--".equals(info.ipv6)) {
                    info.ipv6 = addr.getHostAddress();
                }
            }
            for (RouteInfo ri : lp.getRoutes()) {
                if (ri.isDefaultRoute() && ri.getGateway() instanceof Inet4Address) {
                    info.gateway = ri.getGateway().getHostAddress();
                    break;
                }
            }
            List<InetAddress> dnsList = lp.getDnsServers();
            if (dnsList != null && !dnsList.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < Math.min(2, dnsList.size()); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(dnsList.get(i).getHostAddress());
                }
                info.dns = sb.toString();
            }
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private String extractSsid(ScanResult sr) {
        if (Build.VERSION.SDK_INT >= 33) {
            String s = Api33WifiHelper.getSsid(sr);
            if (s != null) return s;
        }
        return sr.SSID;
    }

    private int mapChannelWidth(int cw) {
        switch (cw) {
            case ScanResult.CHANNEL_WIDTH_40MHZ: return 40;
            case ScanResult.CHANNEL_WIDTH_80MHZ: return 80;
            case ScanResult.CHANNEL_WIDTH_160MHZ:
            case ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ: return 160;
            case 5: return 320;
            default: return 20;
        }
    }

    private String parseSecurity(String cap) {
        if (cap == null || cap.isEmpty()) return "Open";
        if (cap.contains("SAE") && cap.contains("PSK")) return "WPA2/WPA3";
        if (cap.contains("SAE")) return "WPA3-SAE";
        if (cap.contains("EAP_SUITE_B")) return "WPA3-Enterprise";
        if (cap.contains("WPA2") && cap.contains("EAP")) return "WPA2-Ent";
        if (cap.contains("WPA2")) return "WPA2-PSK";
        if (cap.contains("WPA-")) return "WPA-PSK";
        if (cap.contains("OWE")) return "OWE";
        if (cap.contains("WEP")) return "WEP";
        return "Open";
    }

    private String parseStandard(ScanResult sr) {
        if (Build.VERSION.SDK_INT >= 30) {
            String s = Api30WifiHelper.getScanStandard(sr);
            if (!"--".equals(s)) return s;
        }
        return sr.frequency >= 5000 ? "802.11a/n/ac" : "802.11b/g/n";
    }

    private String buildExtraFlags(Models.WifiApInfo ap) {
        StringBuilder sb = new StringBuilder();
        if (ap.has11k || ap.has11v || ap.has11r) {
            sb.append("802.11");
            if (ap.has11k) sb.append("k");
            if (ap.has11v) sb.append("v");
            if (ap.has11r) sb.append("r");
        }
        if (ap.capabilities.contains("WPS")) {
            if (sb.length() > 0) sb.append(" ");
            sb.append("WPS");
        }
        if (ap.capabilities.contains("MFP")) {
            if (sb.length() > 0) sb.append(" ");
            sb.append("PMF");
        }
        return sb.toString();
    }

    private String intToIp(int ip) {
        return (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "."
                + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF);
    }

    // API 28-33 helpers

    private static final class Api28LocationHelper {
        static boolean isLocationEnabled(LocationManager lm) {
            if (Build.VERSION.SDK_INT < 28 || lm == null) return false;
            try { return lm.isLocationEnabled(); } catch (Throwable t) { return false; }
        }
    }

    private static final class Api29WifiHelper {
        static int getTxLinkSpeed(WifiInfo wi, int fallback) {
            if (Build.VERSION.SDK_INT < 29 || wi == null) return fallback;
            try { int v = wi.getTxLinkSpeedMbps(); return v > 0 ? v : fallback; } catch (Throwable t) { return fallback; }
        }
        static int getRxLinkSpeed(WifiInfo wi, int fallback) {
            if (Build.VERSION.SDK_INT < 29 || wi == null) return fallback;
            try { int v = wi.getRxLinkSpeedMbps(); return v > 0 ? v : fallback; } catch (Throwable t) { return fallback; }
        }
    }

    private static final class Api30WifiHelper {
        static Object registerScanCallback(WifiManager wm, Executor executor, final Runnable onScan) {
            if (Build.VERSION.SDK_INT < 30) return null;
            WifiManager.ScanResultsCallback cb = new WifiManager.ScanResultsCallback() {
                @Override
                public void onScanResultsAvailable() {
                    try {
                        onScan.run();
                    } catch (Throwable t) {
                        DiagLog.warn("WiFi", "ScanResultsCallback 异常", t);
                    }
                }
            };
            wm.registerScanResultsCallback(executor, cb);
            return cb;
        }

        static void unregisterScanCallback(WifiManager wm, Object cb) {
            if (Build.VERSION.SDK_INT >= 30 && cb instanceof WifiManager.ScanResultsCallback) {
                wm.unregisterScanResultsCallback((WifiManager.ScanResultsCallback) cb);
            }
        }

        static String getWifiInfoStandard(WifiInfo wi) {
            if (Build.VERSION.SDK_INT < 30 || wi == null) return "--";
            try { return standardToString(wi.getWifiStandard()); } catch (Throwable t) { return "--"; }
        }

        static String getScanStandard(ScanResult sr) {
            if (Build.VERSION.SDK_INT < 30 || sr == null) return "--";
            try { return standardToString(sr.getWifiStandard()); } catch (Throwable t) { return "--"; }
        }

        static Boolean isScanThrottleEnabled(WifiManager wm) {
            if (Build.VERSION.SDK_INT < 30 || wm == null) return null;
            try {
                return wm.isScanThrottleEnabled();
            } catch (Throwable t) {
                return null;
            }
        }

        static String standardToString(int std) {
            switch (std) {
                case ScanResult.WIFI_STANDARD_LEGACY: return "802.11a/b/g";
                case ScanResult.WIFI_STANDARD_11N: return "Wi-Fi 4 (11n)";
                case ScanResult.WIFI_STANDARD_11AC: return "Wi-Fi 5 (11ac)";
                case ScanResult.WIFI_STANDARD_11AX: return "Wi-Fi 6 (11ax)";
                case 8: return "Wi-Fi 7 (11be)";
                default: return "--";
            }
        }

        static int getMaxSupportedTxMbps(WifiInfo wi) {
            if (Build.VERSION.SDK_INT < 30 || wi == null) return 0;
            try { int v = wi.getMaxSupportedTxLinkSpeedMbps(); return v > 0 ? v : 0; } catch (Throwable t) { return 0; }
        }

        static int getMaxSupportedRxMbps(WifiInfo wi) {
            if (Build.VERSION.SDK_INT < 30 || wi == null) return 0;
            try { int v = wi.getMaxSupportedRxLinkSpeedMbps(); return v > 0 ? v : 0; } catch (Throwable t) { return 0; }
        }

        static byte[] parseInformationElements(
                ScanResult sr, Models.WifiApInfo ap, WifiIeParser.ParseState st, byte[] scratch, boolean lowMem) {
            if (Build.VERSION.SDK_INT < 30) return scratch;
            try {
                List<ScanResult.InformationElement> ies = sr.getInformationElements();
                if (ies == null) return scratch;
                List<Models.RawIeEntry> rawList = lowMem ? null : new ArrayList<>(ies.size());
                int totalBytes = 0;
                for (ScanResult.InformationElement ie : ies) {
                    int id = ie.getId();
                    int idExt = ie.getIdExt();
                    ByteBuffer buf = ie.getBytes();
                    int rem = buf != null ? buf.remaining() : 0;
                    totalBytes += rem + 2;
                    boolean supported = rem > 0 && WifiIeParser.isSupportedIe(id, idExt);
                    if (lowMem) {
                        if (supported) {
                            if (scratch == null || scratch.length < rem) scratch = new byte[Math.max(256, rem)];
                            buf.get(scratch, 0, rem);
                            WifiIeParser.parseIe(id, idExt, scratch, rem, ap, st);
                        }
                    } else {
                        byte[] copy = rem > 0 ? new byte[rem] : new byte[0];
                        if (rem > 0) buf.get(copy, 0, rem);
                        rawList.add(new Models.RawIeEntry(id, idExt, copy));
                        if (supported) {
                            WifiIeParser.parseIe(id, idExt, copy, rem, ap, st);
                        }
                    }
                }
                ap.ieCount = ies.size();
                ap.ieTotalBytes = totalBytes;
                ap.rawIes = rawList;
            } catch (Throwable ignored) {}
            return scratch;
        }
    }

    private static final class Api31WifiHelper {
        interface WifiInfoSink {
            void onWifiInfo(WifiInfo info);
        }

        static ConnectivityManager.NetworkCallback registerNetworkCallback(
                ConnectivityManager cm, final WifiInfoSink sink) {
            if (Build.VERSION.SDK_INT < 31) return null;
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build();
            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback(
                    ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    try {
                        if (caps == null) return;
                        TransportInfo ti = caps.getTransportInfo();
                        if (ti instanceof WifiInfo) {
                            sink.onWifiInfo((WifiInfo) ti);
                        }
                    } catch (Throwable t) {
                        DiagLog.warn("WiFi", "NetworkCallback 能力回调异常", t);
                    }
                }

                @Override
                public void onLost(Network network) {
                    try {
                        sink.onWifiInfo(null);
                    } catch (Throwable ignored) {}
                }
            };
            cm.registerNetworkCallback(req, cb);
            return cb;
        }

        static WifiInfo getActiveWifiInfo(ConnectivityManager cm) {
            if (Build.VERSION.SDK_INT < 31 || cm == null) return null;
            try {
                Network active = cm.getActiveNetwork();
                if (active == null) return null;
                NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null;
                TransportInfo ti = caps.getTransportInfo();
                return (ti instanceof WifiInfo) ? (WifiInfo) ti : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    private static final class Api33WifiHelper {
        static String getSsid(ScanResult sr) {
            if (Build.VERSION.SDK_INT < 33) return null;
            try {
                android.net.wifi.WifiSsid ws = sr.getWifiSsid();
                if (ws == null) return "";
                byte[] bytes = ws.getBytes();
                return bytes != null ? new String(bytes, java.nio.charset.StandardCharsets.UTF_8) : "";
            } catch (Throwable t) {
                return null;
            }
        }

        static void fillMloInfo(ScanResult sr, Models.WifiApInfo ap) {
            if (Build.VERSION.SDK_INT < 33 || sr == null || ap == null) return;
            try {
                android.net.MacAddress mld = sr.getApMldMacAddress();
                if (mld != null) ap.mldMac = mld.toString().toUpperCase(Locale.US);
                int lid = sr.getApMloLinkId();
                if (lid >= 0 && lid <= 15) ap.mloLinkId = lid;
                List<android.net.wifi.MloLink> links = sr.getAffiliatedMloLinks();
                if (links != null) ap.mloAffiliatedCount = links.size();
            } catch (Throwable ignored) {}
        }

        static void fillConnectionMlo(WifiInfo wi, Models.WifiConnectionInfo info) {
            if (Build.VERSION.SDK_INT < 33 || wi == null || info == null) return;
            try {
                android.net.MacAddress mld = wi.getApMldMacAddress();
                if (mld != null) info.mldMac = mld.toString().toUpperCase(Locale.US);
                int lid = wi.getApMloLinkId();
                if (lid >= 0 && lid <= 15) info.mloLinkId = lid;
            } catch (Throwable ignored) {}
        }
    }

    /** Isolated API 33+ BroadcastReceiver registration helper. */
    static final class Api33ReceiverHelper {
        static Intent register(Context ctx, BroadcastReceiver receiver, IntentFilter filter) {
            if (Build.VERSION.SDK_INT >= 33) {
                return ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            }
            return ctx.registerReceiver(receiver, filter);
        }
    }
}
