package com.ivvifi.analyzer;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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

    private static final class CachedAp {
        long timestampUs;
        Models.WifiApInfo ap;
    }

    private final Map<String, CachedAp> apCache = new HashMap<>();
    private final Set<String> seenBssids = new HashSet<>();
    private final WifiIeParser.ParseState reusableIeState = new WifiIeParser.ParseState();
    private byte[] ieScratchBuf = new byte[256];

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
    }

    public boolean isWifiEnabled() {
        try {
            return wm != null && wm.isWifiEnabled();
        } catch (Throwable t) {
            return false;
        }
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
            WifiInfo wi = callbackWifiInfo;
            if (wi == null) wi = wm.getConnectionInfo();
            if (wi == null) return "";
            String bssid = wi.getBSSID();
            if (bssid == null || "00:00:00:00:00:00".equals(bssid)) return "";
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
            long maxScanTsUs = 0L;
            synchronized (apCache) {
                seenBssids.clear();
                for (ScanResult sr : raw) {
                    if (sr == null) continue;
                    long srTsUs = sr.timestamp;
                    if (srTsUs > maxScanTsUs) {
                        maxScanTsUs = srTsUs;
                    }
                    String bssid = sr.BSSID != null ? sr.BSSID.toUpperCase(Locale.US) : "";
                    if (!bssid.isEmpty()) {
                        seenBssids.add(bssid);
                        CachedAp cached = apCache.get(bssid);
                        if (cached != null && srTsUs > 0L && cached.timestampUs == srTsUs) {
                            Models.WifiApInfo ap = cached.ap;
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
                                sr, ap, reusableIeState, ieScratchBuf);
                    }
                    try {
                        if (sr.is80211mcResponder()) reusableIeState.hasMc = true;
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
                    ap.annotation = ApAnnotationStore.get(this.ctx, ap.bssid);
                    ap.extraFlags = buildExtraFlags(ap);
                    ap.isConnected = connectedBssid != null && !connectedBssid.isEmpty()
                            && connectedBssid.equalsIgnoreCase(ap.bssid);
                    list.add(ap);

                    if (!bssid.isEmpty() && srTsUs > 0L) {
                        CachedAp entry = apCache.get(bssid);
                        if (entry == null) {
                            entry = new CachedAp();
                            apCache.put(bssid, entry);
                        }
                        entry.timestampUs = srTsUs;
                        entry.ap = ap;
                    }
                }
                Iterator<String> it = apCache.keySet().iterator();
                while (it.hasNext()) {
                    if (!seenBssids.contains(it.next())) {
                        it.remove();
                    }
                }
            }
            Collections.sort(list, new Comparator<Models.WifiApInfo>() {
                @Override
                public int compare(Models.WifiApInfo a, Models.WifiApInfo b) {
                    if (a.isConnected != b.isConnected) return a.isConnected ? -1 : 1;
                    return Integer.compare(b.rssiDbm, a.rssiDbm);
                }
            });
            long scanWallMs = 0L;
            if (maxScanTsUs > 0L) {
                long ageMs = Math.max(0L, SystemClock.elapsedRealtime() - (maxScanTsUs / 1000L));
                scanWallMs = System.currentTimeMillis() - ageMs;
            }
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
            WifiInfo wi = callbackWifiInfo;
            if (wi == null) {
                wi = wm.getConnectionInfo();
            }
            if (wi == null || (wi.getNetworkId() == -1 && wi.getRssi() <= -127)) {
                if (wi == null || wi.getBSSID() == null || "00:00:00:00:00:00".equals(wi.getBSSID())) {
                    return info;
                }
            }
            String rawSsid = wi.getSSID();
            if (rawSsid != null && rawSsid.startsWith("\"") && rawSsid.endsWith("\"") && rawSsid.length() >= 2) {
                rawSsid = rawSsid.substring(1, rawSsid.length() - 1);
            }
            if ("<unknown ssid>".equalsIgnoreCase(rawSsid)) rawSsid = "需开启定位服务";

            info.connected = true;
            info.ssid = (rawSsid == null || rawSsid.isEmpty()) ? "<隐藏网络>" : rawSsid;
            info.bssid = wi.getBSSID() != null ? wi.getBSSID().toUpperCase(Locale.US) : "--";
            info.vendor = RFMath.lookupOuiVendor(info.bssid);
            info.rssiDbm = wi.getRssi();
            info.frequencyMHz = wi.getFrequency();
            info.channel = RFMath.wifiFreqToChannel(info.frequencyMHz);
            info.band = RFMath.wifiBandLabel(info.frequencyMHz);
            info.linkSpeedMbps = wi.getLinkSpeed();
            if (Build.VERSION.SDK_INT >= 29) {
                info.txLinkSpeedMbps = Api29WifiHelper.getTxLinkSpeed(wi, info.linkSpeedMbps);
                info.rxLinkSpeedMbps = Api29WifiHelper.getRxLinkSpeed(wi, info.linkSpeedMbps);
            } else {
                info.txLinkSpeedMbps = info.linkSpeedMbps;
                info.rxLinkSpeedMbps = info.linkSpeedMbps;
            }
            if (Build.VERSION.SDK_INT >= 30) {
                info.standard = Api30WifiHelper.getWifiInfoStandard(wi);
            } else {
                info.standard = info.frequencyMHz >= 5000 ? "802.11a/n/ac" : "802.11b/g/n";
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

    // API 29-33 helpers

    private static final class Api29WifiHelper {
        static int getTxLinkSpeed(WifiInfo wi, int fallback) {
            if (Build.VERSION.SDK_INT < 29 || wi == null) return fallback;
            try { return wi.getTxLinkSpeedMbps(); } catch (Throwable t) { return fallback; }
        }
        static int getRxLinkSpeed(WifiInfo wi, int fallback) {
            if (Build.VERSION.SDK_INT < 29 || wi == null) return fallback;
            try { return wi.getRxLinkSpeedMbps(); } catch (Throwable t) { return fallback; }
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

        static byte[] parseInformationElements(
                ScanResult sr, Models.WifiApInfo ap, WifiIeParser.ParseState st, byte[] scratch) {
            if (Build.VERSION.SDK_INT < 30) return scratch;
            try {
                List<ScanResult.InformationElement> ies = sr.getInformationElements();
                if (ies == null) return scratch;
                for (ScanResult.InformationElement ie : ies) {
                    int id = ie.getId();
                    int idExt = ie.getIdExt();
                    if (!WifiIeParser.isSupportedIe(id, idExt)) continue;
                    ByteBuffer buf = ie.getBytes();
                    if (buf == null) continue;
                    int rem = buf.remaining();
                    if (rem <= 0) continue;
                    if (scratch == null || rem > scratch.length) {
                        scratch = new byte[Math.max(256, rem)];
                    }
                    buf.get(scratch, 0, rem);
                    WifiIeParser.parseIe(id, idExt, scratch, rem, ap, st);
                }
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
