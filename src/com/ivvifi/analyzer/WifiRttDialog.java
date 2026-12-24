package com.ivvifi.analyzer;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.wifi.ScanResult;
import android.net.wifi.rtt.RangingRequest;
import android.net.wifi.rtt.RangingResult;
import android.net.wifi.rtt.RangingResultCallback;
import android.net.wifi.rtt.ResponderLocation;
import android.net.wifi.rtt.WifiRttManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;

/**
 * Hardware 802.11mc / 802.11az Wi-Fi RTT ranging dialog using native WifiRttManager.
 */
public final class WifiRttDialog {

    private WifiRttDialog() {}

    public static boolean isHardwareSupported(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < 28) return false;
        try {
            return ctx.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI_RTT);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void show(final Context ctx, final Models.WifiApInfo ap) {
        if (ctx == null || ap == null) return;
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_DARK);
        int p = UiKit.dp(ctx, 14);
        root.setPadding(p, UiKit.dp(ctx, 10), p, UiKit.dp(ctx, 8));

        final TextView distTv = new TextView(ctx);
        distTv.setText("-- m");
        distTv.setTextColor(UiKit.ACCENT_CYAN);
        distTv.setTextSize(26f);
        distTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        root.addView(distTv);

        final TextView metaTv = new TextView(ctx);
        metaTv.setText("准备发起 802.11mc RTT 硬件测距...");
        metaTv.setTextColor(UiKit.TEXT_SUB);
        metaTv.setTextSize(11.5f);
        metaTv.setPadding(0, UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 10));
        root.addView(metaTv);

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        final Button btnOnce = UiKit.chipButton(ctx, "单次测距", true);
        final Button btnLoop = UiKit.chipButton(ctx, "连续测距", false);
        btnRow.addView(btnOnce);
        btnRow.addView(btnLoop);
        root.addView(btnRow);

        final Handler handler = new Handler(Looper.getMainLooper());
        final boolean[] looping = { false };
        final boolean[] dismissed = { false };
        final int[] reqSeq = { 0 };

        final Runnable[] runOnceRef = new Runnable[1];
        runOnceRef[0] = () -> {
            if (dismissed[0]) return;
            final int seq = ++reqSeq[0];
            if (!isHardwareSupported(ctx)) {
                distTv.setText("不支持");
                metaTv.setText("当前设备未声明硬件 Wi-Fi RTT (802.11mc) 特性");
                looping[0] = false;
                return;
            }
            ScanResult sr = ApLiveStore.getRttScanResult(ap.bssid);
            if (sr == null) {
                distTv.setText("等待扫描");
                metaTv.setText("未找到该 AP 的最新底层 ScanResult，请先刷新 Wi-Fi 扫描");
                looping[0] = false;
                return;
            }
            if (Build.VERSION.SDK_INT >= 28) {
                Api28RttHelper.startSingleRanging(ctx, sr, (ok, distM, stdM, rssi, succ, att, locStr, errMsg) -> {
                    handler.post(() -> {
                        if (dismissed[0] || seq != reqSeq[0]) return;
                        if (ok) {
                            distTv.setText(String.format(Locale.US, "%.2f m  ±%.2f m", distM, stdM));
                            distTv.setTextColor(UiKit.ACCENT_GREEN);
                            StringBuilder sb = new StringBuilder();
                            sb.append(String.format(Locale.US, "RSSI: %d dBm", rssi));
                            if (att > 0) sb.append(String.format(Locale.US, " · 成功率: %d/%d", succ, att));
                            if (locStr != null && !locStr.isEmpty()) {
                                sb.append('\n').append("AP 广播位置: ").append(locStr);
                            }
                            metaTv.setText(sb.toString());
                        } else {
                            distTv.setText("测距失败");
                            distTv.setTextColor(0xFFEF4444);
                            metaTv.setText(errMsg != null ? errMsg : "AP 未响应 RTT 请求");
                        }
                        if (looping[0] && !dismissed[0]) {
                            handler.removeCallbacks(runOnceRef[0]);
                            handler.postDelayed(runOnceRef[0], 1500L);
                        }
                    });
                });
            }
        };

        btnOnce.setOnClickListener(v -> {
            looping[0] = false;
            btnLoop.setText("连续测距");
            btnLoop.setTextColor(UiKit.TEXT_PRIMARY);
            btnLoop.setBackground(UiKit.roundedBg(ctx, UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
            handler.removeCallbacksAndMessages(null);
            runOnceRef[0].run();
        });

        btnLoop.setOnClickListener(v -> {
            looping[0] = !looping[0];
            if (looping[0]) {
                btnLoop.setText("停止连续");
                btnLoop.setTextColor(UiKit.BG_DARK);
                btnLoop.setBackground(UiKit.roundedBg(ctx, UiKit.ACCENT_CYAN, UiKit.BORDER_COLOR, 6));
                handler.removeCallbacks(runOnceRef[0]);
                runOnceRef[0].run();
            } else {
                btnLoop.setText("连续测距");
                btnLoop.setTextColor(UiKit.TEXT_PRIMARY);
                btnLoop.setBackground(UiKit.roundedBg(ctx, UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
                handler.removeCallbacksAndMessages(null);
            }
        });

        String title = (ap.ssid == null || ap.ssid.isEmpty() ? ap.bssid : ap.ssid) + " · RTT 测距";
        AlertDialog dlg = new AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(root)
                .setPositiveButton("关闭", null)
                .create();
        dlg.setOnDismissListener(d -> {
            dismissed[0] = true;
            looping[0] = false;
            handler.removeCallbacksAndMessages(null);
        });
        dlg.show();
        runOnceRef[0].run();
    }

    private interface RttSink {
        void onResult(boolean ok, double distM, double stdM, int rssi, int succ, int att, String locStr, String err);
    }

    private static final class Api28RttHelper {
        @SuppressLint("MissingPermission")
        static void startSingleRanging(Context ctx, ScanResult sr, final RttSink sink) {
            if (Build.VERSION.SDK_INT < 28) {
                sink.onResult(false, 0, 0, 0, 0, 0, null, "需要 Android 9+ (API 28)");
                return;
            }
            try {
                WifiRttManager mgr = (WifiRttManager) ctx.getApplicationContext().getSystemService(Context.WIFI_RTT_RANGING_SERVICE);
                if (mgr == null || !mgr.isAvailable()) {
                    sink.onResult(false, 0, 0, 0, 0, 0, null, "Wi-Fi RTT 服务当前不可用（请检查 Wi-Fi 与定位开关）");
                    return;
                }
                RangingRequest req = new RangingRequest.Builder().addAccessPoint(sr).build();
                mgr.startRanging(req, ctx.getMainExecutor(), new RangingResultCallback() {
                    @Override
                    public void onRangingFailure(int code) {
                        sink.onResult(false, 0, 0, 0, 0, 0, null, "测距失败 (错误码 " + code + ")");
                    }

                    @Override
                    public void onRangingResults(List<RangingResult> results) {
                        if (results == null || results.isEmpty()) {
                            sink.onResult(false, 0, 0, 0, 0, 0, null, "未返回测距结果");
                            return;
                        }
                        RangingResult r = results.get(0);
                        if (r.getStatus() != RangingResult.STATUS_SUCCESS) {
                            sink.onResult(false, 0, 0, 0, 0, 0, null, "目标 AP 拒绝或超时 (status=" + r.getStatus() + ")");
                            return;
                        }
                        double distM = r.getDistanceMm() / 1000.0;
                        double stdM = r.getDistanceStdDevMm() / 1000.0;
                        String locStr = "";
                        if (Build.VERSION.SDK_INT >= 29) {
                            locStr = Api29RttLocHelper.formatLocation(r);
                        }
                        sink.onResult(true, distM, stdM, r.getRssi(),
                                r.getNumSuccessfulMeasurements(), r.getNumAttemptedMeasurements(), locStr, null);
                    }
                });
            } catch (SecurityException se) {
                sink.onResult(false, 0, 0, 0, 0, 0, null, "缺少定位或附近 Wi-Fi 设备权限");
            } catch (Throwable t) {
                sink.onResult(false, 0, 0, 0, 0, 0, null, "测距异常: " + t.getMessage());
            }
        }
    }

    private static final class Api29RttLocHelper {
        static String formatLocation(RangingResult r) {
            if (Build.VERSION.SDK_INT < 29 || r == null) return "";
            try {
                ResponderLocation loc = r.getUnverifiedResponderLocation();
                if (loc != null && loc.isLciSubelementValid()) {
                    return String.format(Locale.US, "%.6f, %.6f (%.1fm)",
                            loc.getLatitude(), loc.getLongitude(), loc.getAltitude());
                }
            } catch (Throwable ignored) {}
            return "";
        }
    }
}
