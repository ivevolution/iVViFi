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
        m.put("制造商", safeStr(Build.MANUFACTURER));
        m.put("品牌", safeStr(Build.BRAND));
        m.put("型号", safeStr(Build.MODEL));
        m.put("设备代号", safeStr(Build.DEVICE));
        m.put("主板", safeStr(Build.BOARD));
        m.put("硬件平台", safeStr(Build.HARDWARE));
        if (Build.VERSION.SDK_INT >= 31) {
            String soc = Api31SocHelper.getSocInfo();
            if (soc != null && !soc.isEmpty()) {
                m.put("SoC 芯片", soc);
            }
        }
        m.put("Android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        m.put("安全补丁", safeStr(Build.VERSION.SECURITY_PATCH));
        m.put("基带版本", safeStr(Build.getRadioVersion()));
        m.put("内核版本", safeStr(System.getProperty("os.version")));
        StringBuilder abis = new StringBuilder();
        for (int i = 0; i < Build.SUPPORTED_ABIS.length; i++) {
            if (i > 0) abis.append('\n');
            abis.append(Build.SUPPORTED_ABIS[i]);
        }
        m.put("支持 ABI", abis.length() > 0 ? abis.toString() : "--");
        long upSec = SystemClock.elapsedRealtime() / 1000;
        m.put("运行时长", String.format(Locale.US, "%dd %02dh %02dm",
                upSec / 86400, (upSec % 86400) / 3600, (upSec % 3600) / 60));
        return m;
    }

    public static Map<String, String> collectCpuInfo() {
        Map<String, String> m = new LinkedHashMap<>();
        int cores = Runtime.getRuntime().availableProcessors();
        m.put("逻辑核心数", cores + " 核");
        int readable = 0;
        for (int i = 0; i < Math.min(cores, 12); i++) {
            String cur = readSingleLine("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq");
            String max = readSingleLine("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            if (cur != null || max != null) {
                readable++;
                long curM = cur != null ? parseLongSafe(cur) / 1000 : -1;
                long maxM = max != null ? parseLongSafe(max) / 1000 : -1;
                String curStr = curM > 0 ? String.format(Locale.US, "%4d", curM) : "  --";
                String val = maxM > 0
                        ? String.format(Locale.US, "%s / %4dMHz", curStr, maxM)
                        : String.format(Locale.US, "%sMHz", curStr);
                m.put("核心 " + i, val);
            }
        }
        if (readable == 0) {
            m.put("核心频率", "系统限制读取");
        }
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
                m.put("已用内存", RFMath.formatBytes(used) + " / " + RFMath.formatBytes(mi.totalMem));
                m.put("可用内存", RFMath.formatBytes(mi.availMem));
            }
        } catch (Throwable t) {
            DiagLog.warn("Device", "读取内存信息异常", t);
        }
        try {
            StatFs sf = new StatFs(Environment.getDataDirectory().getPath());
            long total = sf.getTotalBytes();
            long avail = sf.getAvailableBytes();
            m.put("已用存储", RFMath.formatBytes(total - avail) + " / " + RFMath.formatBytes(total));
            m.put("可用存储", RFMath.formatBytes(avail));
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
            m.put("分辨率", dm.widthPixels + " × " + dm.heightPixels + "px");
            m.put("像素密度", dm.densityDpi + "dpi");
            m.put("刷新率", String.format(Locale.US, "%.0fHz", refresh));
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

                m.put("电量", pct + "%");
                m.put("充电状态", mapBatteryStatus(status));
                m.put("温度", String.format(Locale.US, "%.1f°C", temp / 10.0));
                m.put("电压", String.format(Locale.US, "%.3fV", volt / 1000.0));

                BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    int currUa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    if (currUa != Integer.MIN_VALUE && currUa != 0) {
                        double ma = Math.abs(currUa) > 10000 ? (currUa / 1000.0) : currUa;
                        m.put("实时电流", String.format(Locale.US, "%+.1fmA", ma));
                    }
                }
                m.put("健康状态", mapBatteryHealth(health));
                m.put("电池材质", safeStr(tech));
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
                if (Build.VERSION.SDK_INT >= 28) {
                    boolean rtt = ctx.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_WIFI_RTT);
                    m.put("Wi-Fi RTT (11mc)", rtt ? "支持" : "不支持");
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    Api29WifiCapsHelper.fill(wm, m);
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    Api30WifiCapHelper.fillWifiCaps(wm, m);
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    Api31WifiCapHelper.fill(wm, m);
                }
                m.put("Wi-Fi P2P", wm.isP2pSupported() ? "支持" : "不支持");
                m.put("Wi-Fi Aware", pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE) ? "支持" : "不支持");
                if (Build.VERSION.SDK_INT >= 28) {
                    m.put("Wi-Fi RTT", pm.hasSystemFeature("android.hardware.wifi.rtt") ? "支持" : "不支持");
                }
            } catch (Throwable t) {
                DiagLog.warn("Device", "读取 Wi-Fi 能力异常", t);
            }
        }
        m.put("蓝牙", pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) ? "支持" : "不支持");
        m.put("低功耗蓝牙", pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ? "支持" : "不支持");
        m.put("NFC", pm.hasSystemFeature(PackageManager.FEATURE_NFC) ? "支持" : "不支持");
        m.put("UWB", (Build.VERSION.SDK_INT >= 31 && pm.hasSystemFeature("android.hardware.uwb")) ? "支持" : "不支持");
        m.put("GNSS", pm.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS) ? "支持" : "不支持");
        m.put("OUI 厂商库", RFMath.getOuiCount() + " 条");
        return m;
    }

    public static List<String> collectNetworkInterfaces() {
        List<String> out = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            if (nis == null) return out;
            for (NetworkInterface ni : Collections.list(nis)) {
                if (!ni.isUp()) continue;
                List<String> addrList = new ArrayList<>();
                for (InetAddress ia : Collections.list(ni.getInetAddresses())) {
                    String ha = ia.getHostAddress();
                    if (ha != null && !ha.isEmpty()) {
                        int pct = ha.indexOf('%');
                        addrList.add(pct > 0 ? ha.substring(0, pct) : ha);
                    }
                }
                if (addrList.isEmpty()) continue;
                int mtu = -1;
                try { mtu = ni.getMTU(); } catch (Throwable ignored) {}
                StringBuilder sb = new StringBuilder();
                sb.append(ni.getName());
                if (mtu > 0) sb.append("  (MTU ").append(mtu).append(')');
                for (String a : addrList) {
                    sb.append("\n  ").append(a);
                }
                out.add(sb.toString());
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
                out.add(String.format(Locale.US, "%s\n  %s · %.2fmA · 量程 %.1f",
                        safeStr(s.getName()), safeStr(s.getVendor()), s.getPower(), s.getMaximumRange()));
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
                m.put("Wi-Fi 6GHz", wm.is6GHzBandSupported() ? "支持" : "不支持");
                m.put("Wi-Fi 6 (11ax)", wm.isWifiStandardSupported(6) ? "支持" : "不支持");
                if (Build.VERSION.SDK_INT >= 33) {
                    m.put("Wi-Fi 7 (11be)", wm.isWifiStandardSupported(8) ? "支持" : "不支持");
                }
            } catch (Throwable ignored) {}
        }
    }

    private static final class Api31WifiCapHelper {
        static void fill(WifiManager wm, Map<String, String> m) {
            if (Build.VERSION.SDK_INT < 31 || wm == null) return;
            try {
                m.put("WPA3-SAE H2E", wm.isWpa3SaeH2eSupported() ? "支持" : "不支持");
            } catch (Throwable ignored) {}
        }
    }

    private static final class Api29WifiCapsHelper {
        static void fill(WifiManager wm, Map<String, String> m) {
            if (Build.VERSION.SDK_INT < 29 || wm == null) return;
            try {
                m.put("WPA3-SAE", wm.isWpa3SaeSupported() ? "支持" : "不支持");
                m.put("Enhanced Open (OWE)", wm.isEnhancedOpenSupported() ? "支持" : "不支持");
                m.put("WPA3 Suite-B", wm.isWpa3SuiteBSupported() ? "支持" : "不支持");
                m.put("Easy Connect (DPP)", wm.isEasyConnectSupported() ? "支持" : "不支持");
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
