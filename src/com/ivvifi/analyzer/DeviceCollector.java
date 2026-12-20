package com.ivvifi.analyzer;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Collects hardware, SoC, memory, battery, RF capabilities, local network interfaces,
 * and sensor inventory completely offline. Designed to run on a background ExecutorService.
 */
public final class DeviceCollector {

    private DeviceCollector() {}

    public static Models.DeviceSnapshot collectAll(Context ctx) {
        Models.DeviceSnapshot snap = new Models.DeviceSnapshot();
        snap.system = collectSystemInfo();
        snap.cpu = collectCpuInfo();
        snap.memoryDisplay = collectMemoryAndDisplay(ctx);
        snap.battery = collectBatteryInfo(ctx);
        snap.rfCaps = collectRfCapabilities(ctx);
        snap.interfaces = collectNetworkInterfaces();
        snap.sensors = collectSensorInventory(ctx);
        return snap;
    }

    public static Map<String, String> collectSystemInfo() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("制造商 / 品牌", Build.MANUFACTURER + " / " + Build.BRAND);
        m.put("设备型号", Build.MODEL + " (" + Build.DEVICE + ")");
        m.put("主板 / 硬件", Build.BOARD + " / " + Build.HARDWARE);
        if (Build.VERSION.SDK_INT >= 31) {
            String soc = Api31SocHelper.getSocInfo();
            if (soc != null && !soc.isEmpty()) {
                m.put("SoC 芯片", soc);
            }
        }
        m.put("Android 版本", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        m.put("安全补丁", Build.VERSION.SECURITY_PATCH);
        m.put("基带版本", safeStr(Build.getRadioVersion()));
        m.put("内核版本", safeStr(System.getProperty("os.version")));
        StringBuilder abis = new StringBuilder();
        for (int i = 0; i < Build.SUPPORTED_ABIS.length; i++) {
            if (i > 0) abis.append(", ");
            abis.append(Build.SUPPORTED_ABIS[i]);
        }
        m.put("支持 ABI", abis.toString());
        long upSec = SystemClock.elapsedRealtime() / 1000;
        m.put("开机运行时长", String.format(Locale.US, "%dd %02dh %02dm",
                upSec / 86400, (upSec % 86400) / 3600, (upSec % 3600) / 60));
        return m;
    }

    public static Map<String, String> collectCpuInfo() {
        Map<String, String> m = new LinkedHashMap<>();
        int cores = Runtime.getRuntime().availableProcessors();
        m.put("逻辑核心数", cores + " 核");
        StringBuilder freqSummary = new StringBuilder();
        for (int i = 0; i < Math.min(cores, 12); i++) {
            String cur = readSingleLine("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq");
            String max = readSingleLine("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            if (cur != null || max != null) {
                if (freqSummary.length() > 0) freqSummary.append(" | ");
                long curM = cur != null ? parseLongSafe(cur) / 1000 : -1;
                long maxM = max != null ? parseLongSafe(max) / 1000 : -1;
                freqSummary.append("C").append(i).append(":");
                if (curM > 0) freqSummary.append(curM);
                else freqSummary.append("--");
                if (maxM > 0) freqSummary.append("/").append(maxM);
            }
        }
        m.put("各核频率 (MHz)", freqSummary.length() > 0 ? freqSummary.toString() : "内核策略限制访问");
        return m;
    }

    public static Map<String, String> collectMemoryAndDisplay(Context ctx) {
        Map<String, String> m = new LinkedHashMap<>();
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long used = mi.totalMem - mi.availMem;
                m.put("运行内存 (RAM)", RFMath.formatBytes(used) + " / " + RFMath.formatBytes(mi.totalMem)
                        + " (可用 " + RFMath.formatBytes(mi.availMem) + ")");
            }
        } catch (Throwable t) {
            DiagLog.warn("Device", "读取内存信息异常", t);
        }
        try {
            StatFs sf = new StatFs(Environment.getDataDirectory().getPath());
            long total = sf.getTotalBytes();
            long avail = sf.getAvailableBytes();
            m.put("内部存储", RFMath.formatBytes(total - avail) + " / " + RFMath.formatBytes(total)
                    + " (可用 " + RFMath.formatBytes(avail) + ")");
        } catch (Throwable t) {
            DiagLog.warn("Device", "读取存储信息异常", t);
        }
        try {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            float refresh = 60f;
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                Display d = wm.getDefaultDisplay();
                if (d != null) refresh = d.getRefreshRate();
            }
            m.put("屏幕规格", String.format(Locale.US, "%dx%d px | %d dpi | %.0f Hz",
                    dm.widthPixels, dm.heightPixels, dm.densityDpi, refresh));
        } catch (Throwable ignored) {}
        return m;
    }

    public static Map<String, String> collectBatteryInfo(Context ctx) {
        Map<String, String> m = new LinkedHashMap<>();
        try {
            Intent bi = WifiCollector.Api33ReceiverHelper.register(ctx, null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bi != null) {
                int level = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int pct = scale > 0 ? (level * 100 / scale) : level;
                int temp = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                int volt = bi.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
                int status = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                int health = bi.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
                String tech = bi.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY);

                m.put("电量 / 状态", pct + "% (" + mapBatteryStatus(status) + ")");
                m.put("温度 / 电压", String.format(Locale.US, "%.1f °C | %.3f V", temp / 10.0, volt / 1000.0));
                m.put("健康度 / 材质", mapBatteryHealth(health) + " / " + safeStr(tech));

                BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    int currUa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    if (currUa != Integer.MIN_VALUE && currUa != 0) {
                        double ma = Math.abs(currUa) > 10000 ? (currUa / 1000.0) : currUa;
                        m.put("实时电流", String.format(Locale.US, "%.1f mA", ma));
                    }
                }
            }
        } catch (Throwable t) {
            DiagLog.warn("Device", "读取电池信息异常", t);
        }
        return m;
    }

    public static Map<String, String> collectRfCapabilities(Context ctx) {
        Map<String, String> m = new LinkedHashMap<>();
        PackageManager pm = ctx.getPackageManager();
        WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);

        if (wm != null) {
            try {
                m.put("Wi-Fi 5GHz", wm.is5GHzBandSupported() ? "支持" : "不支持");
                if (Build.VERSION.SDK_INT >= 30) {
                    Api30WifiCapHelper.fillWifiCaps(wm, m);
                }
                m.put("Wi-Fi P2P / Aware", (wm.isP2pSupported() ? "P2P✓ " : "P2P✗ ")
                        + (pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE) ? "Aware✓" : "Aware✗"));
                if (Build.VERSION.SDK_INT >= 28) {
                    m.put("Wi-Fi RTT (802.11mc)", pm.hasSystemFeature("android.hardware.wifi.rtt") ? "支持" : "不支持");
                }
            } catch (Throwable t) {
                DiagLog.warn("Device", "读取 Wi-Fi 能力异常", t);
            }
        }
        m.put("蓝牙 / BLE", (pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) ? "BT✓ " : "BT✗ ")
                + (pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ? "BLE✓" : "BLE✗"));
        m.put("NFC / UWB", (pm.hasSystemFeature(PackageManager.FEATURE_NFC) ? "NFC✓ " : "NFC✗ ")
                + (Build.VERSION.SDK_INT >= 31 && pm.hasSystemFeature("android.hardware.uwb") ? "UWB✓" : "UWB✗"));
        m.put("GNSS 定位芯片", pm.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS) ? "支持" : "不支持");
        m.put("离线 OUI 厂商库", RFMath.getOuiCount() + " 条");
        return m;
    }

    public static List<String> collectNetworkInterfaces() {
        List<String> out = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            if (nis == null) return out;
            for (NetworkInterface ni : Collections.list(nis)) {
                if (!ni.isUp()) continue;
                StringBuilder addrs = new StringBuilder();
                for (InetAddress ia : Collections.list(ni.getInetAddresses())) {
                    if (addrs.length() > 0) addrs.append(", ");
                    String ha = ia.getHostAddress();
                    if (ha != null) {
                        int pct = ha.indexOf('%');
                        addrs.append(pct > 0 ? ha.substring(0, pct) : ha);
                    }
                }
                if (addrs.length() == 0) continue;
                int mtu = -1;
                try { mtu = ni.getMTU(); } catch (Throwable ignored) {}
                out.add(ni.getName() + " (MTU " + mtu + "): " + addrs);
            }
        } catch (Throwable t) {
            DiagLog.warn("Device", "枚举网络接口异常", t);
        }
        return out;
    }

    public static List<String> collectSensorInventory(Context ctx) {
        List<String> out = new ArrayList<>();
        try {
            SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
            if (sm == null) return out;
            List<Sensor> list = sm.getSensorList(Sensor.TYPE_ALL);
            for (Sensor s : list) {
                out.add(String.format(Locale.US, "%s [%s] | 功耗 %.2fmA | 量程 %.1f",
                        s.getName(), s.getVendor(), s.getPower(), s.getMaximumRange()));
            }
        } catch (Throwable t) {
            DiagLog.warn("Device", "读取传感器列表异常", t);
        }
        return out;
    }

    private static final class Api31SocHelper {
        static String getSocInfo() {
            if (Build.VERSION.SDK_INT < 31) return null;
            try {
                return Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL;
            } catch (Throwable t) {
                return null;
            }
        }
    }

    private static final class Api30WifiCapHelper {
        static void fillWifiCaps(WifiManager wm, Map<String, String> m) {
            if (Build.VERSION.SDK_INT < 30 || wm == null) return;
            try {
                m.put("Wi-Fi 6GHz (6E)", wm.is6GHzBandSupported() ? "支持" : "不支持");
                m.put("Wi-Fi 6 (11ax)", wm.isWifiStandardSupported(6) ? "支持" : "不支持");
                if (Build.VERSION.SDK_INT >= 33) {
                    m.put("Wi-Fi 7 (11be)", wm.isWifiStandardSupported(8) ? "支持" : "不支持");
                }
            } catch (Throwable ignored) {}
        }
    }

    private static String readSingleLine(String path) {
        File f = new File(path);
        if (!f.canRead()) return null;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            return br.readLine();
        } catch (Throwable t) {
            return null;
        }
    }

    private static long parseLongSafe(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String safeStr(String s) {
        return (s == null || s.trim().isEmpty()) ? "--" : s.trim();
    }

    private static String mapBatteryStatus(int s) {
        switch (s) {
            case BatteryManager.BATTERY_STATUS_CHARGING: return "充电中";
            case BatteryManager.BATTERY_STATUS_DISCHARGING: return "放电中";
            case BatteryManager.BATTERY_STATUS_FULL: return "已充满";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING: return "未充电";
            default: return "未知";
        }
    }

    private static String mapBatteryHealth(int h) {
        switch (h) {
            case BatteryManager.BATTERY_HEALTH_GOOD: return "良好";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT: return "过热";
            case BatteryManager.BATTERY_HEALTH_DEAD: return "损坏";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: return "过压";
            case BatteryManager.BATTERY_HEALTH_COLD: return "过冷";
            default: return "未知";
        }
    }
}
