package com.ivvifi.analyzer;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * Side-by-side comparison modal for two APs with a "differences only" filter.
 */
public final class ApDiffDialog {

    private static final int COLOR_AMBER = 0xFFF59E0B;

    private ApDiffDialog() {}

    public static final class DiffRow {
        public final String label;
        public final String valA;
        public final String valB;
        public final boolean differs;

        public DiffRow(String label, String valA, String valB) {
            this.label = label;
            this.valA = (valA == null || valA.isEmpty()) ? "--" : valA;
            this.valB = (valB == null || valB.isEmpty()) ? "--" : valB;
            this.differs = !this.valA.equals(this.valB);
        }
    }

    public static List<DiffRow> buildRows(Models.WifiApInfo a, Models.WifiApInfo b) {
        List<DiffRow> rows = new ArrayList<>(22);
        if (a == null || b == null) return rows;
        rows.add(new DiffRow("SSID", a.ssid, b.ssid));
        rows.add(new DiffRow("BSSID", a.bssid, b.bssid));
        rows.add(new DiffRow("厂商", a.vendor, b.vendor));
        rows.add(new DiffRow("AP 名称", a.apName, b.apName));
        rows.add(new DiffRow("型号", a.apModel, b.apModel));
        rows.add(new DiffRow("信号", a.rssiDbm + " dBm", b.rssiDbm + " dBm"));
        rows.add(new DiffRow("检出率", a.detectPct + "%", b.detectPct + "%"));
        rows.add(new DiffRow("频段/信道", a.band + " CH" + a.channel, b.band + " CH" + b.channel));
        rows.add(new DiffRow("信道范围", a.channelRange, b.channelRange));
        rows.add(new DiffRow("带宽", a.channelWidthMHz + " MHz", b.channelWidthMHz + " MHz"));
        rows.add(new DiffRow("世代", a.wifiGeneration, b.wifiGeneration));
        rows.add(new DiffRow("空间流", a.spatialStreams > 0 ? (a.spatialStreams + "SS") : "--",
                b.spatialStreams > 0 ? (b.spatialStreams + "SS") : "--"));
        rows.add(new DiffRow("最大速率", WifiIeParser.formatRateMbps(a.maxMcsRateMbps),
                WifiIeParser.formatRateMbps(b.maxMcsRateMbps)));
        rows.add(new DiffRow("安全", a.security, b.security));
        rows.add(new DiffRow("PMF", a.pmfStatus, b.pmfStatus));
        rows.add(new DiffRow("RSNXE", a.rsnxFlags, b.rsnxFlags));
        rows.add(new DiffRow("BSS 着色", formatBssColor(a), formatBssColor(b)));
        rows.add(new DiffRow("QBSS 负载", formatQbss(a), formatQbss(b)));
        rows.add(new DiffRow("漫游", formatRoam(a), formatRoam(b)));
        rows.add(new DiffRow("国家码", a.countryCode, b.countryCode));
        rows.add(new DiffRow("IE 统计", a.ieCount > 0 ? (a.ieCount + "项/" + a.ieTotalBytes + "B") : "--",
                b.ieCount > 0 ? (b.ieCount + "项/" + b.ieTotalBytes + "B") : "--"));
        rows.add(new DiffRow("诊断提示", a.diagBadges, b.diagBadges));
        return rows;
    }

    private static String formatBssColor(Models.WifiApInfo ap) {
        if (ap.bssColor <= 0) return "--";
        if (ap.bssColorDisabled) return ap.bssColor + " (禁用)";
        return ap.bssColorConflict ? (ap.bssColor + " (冲突)") : String.valueOf(ap.bssColor);
    }

    private static String formatQbss(Models.WifiApInfo ap) {
        if (ap.stationCount < 0 && ap.channelUtilPct < 0) return "--";
        StringBuilder sb = new StringBuilder();
        if (ap.stationCount >= 0) sb.append(ap.stationCount).append("STA");
        if (ap.channelUtilPct >= 0) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(ap.channelUtilPct).append('%');
        }
        return sb.toString();
    }

    private static String formatRoam(Models.WifiApInfo ap) {
        StringBuilder sb = new StringBuilder();
        if (ap.has11k) sb.append("11k ");
        if (ap.has11v) sb.append("11v ");
        if (ap.has11r) sb.append("11r");
        return sb.toString().trim();
    }

    public static void showPickerAndDiff(Context ctx, Models.WifiApInfo baseAp, List<Models.WifiApInfo> allAps) {
        if (ctx == null || baseAp == null || allAps == null || allAps.size() < 2) return;
        List<Models.WifiApInfo> peers = new ArrayList<>();
        for (Models.WifiApInfo ap : allAps) {
            if (ap != null && !ap.bssid.equalsIgnoreCase(baseAp.bssid)) peers.add(ap);
        }
        if (peers.isEmpty()) return;
        String[] labels = new String[peers.size()];
        for (int i = 0; i < peers.size(); i++) {
            Models.WifiApInfo p = peers.get(i);
            String s = (p.ssid == null || p.ssid.isEmpty()) ? "<隐藏>" : p.ssid;
            labels[i] = s + " · CH" + p.channel + " · " + p.rssiDbm + " dBm (" + p.bssid + ")";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("选择对比 AP")
                .setItems(labels, (d, which) -> show(ctx, baseAp, peers.get(which)))
                .setNegativeButton("取消", null)
                .show();
    }

    public static void show(Context ctx, Models.WifiApInfo a, Models.WifiApInfo b) {
        if (ctx == null || a == null || b == null) return;
        List<DiffRow> allRows = buildRows(a, b);
        int diffCount = 0;
        for (DiffRow r : allRows) if (r.differs) diffCount++;

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_DARK);
        int pad = UiKit.dp(ctx, 12);
        root.setPadding(pad, UiKit.dp(ctx, 8), pad, UiKit.dp(ctx, 6));

        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvInfo = makeTv(ctx, "共 " + diffCount + " 项差异 / " + allRows.size() + " 项", 11f, UiKit.TEXT_SUB, false);
        topRow.addView(tvInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final boolean[] onlyDiff = { true };
        Button btnMode = UiKit.chipButton(ctx, "仅看差异", true);
        topRow.addView(btnMode);
        root.addView(topRow);

        ScrollView sv = new ScrollView(ctx);
        LinearLayout listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 340));
        svLp.topMargin = UiKit.dp(ctx, 8);
        root.addView(sv, svLp);

        Runnable render = () -> {
            listBox.removeAllViews();
            btnMode.setText(onlyDiff[0] ? "仅看差异" : "全部字段");
            btnMode.setTextColor(onlyDiff[0] ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
            btnMode.setBackground(UiKit.roundedBg(ctx,
                    onlyDiff[0] ? UiKit.ACCENT_CYAN : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
            int shown = 0;
            for (DiffRow r : allRows) {
                if (onlyDiff[0] && !r.differs) continue;
                shown++;
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(UiKit.dp(ctx, 6), UiKit.dp(ctx, 5), UiKit.dp(ctx, 6), UiKit.dp(ctx, 5));
                row.setBackgroundColor(r.differs ? 0x1AF59E0B : ((shown % 2 == 0) ? 0xFF162033 : 0xFF1B273C));

                TextView tLab = makeTv(ctx, r.label, 11f, r.differs ? COLOR_AMBER : UiKit.TEXT_SUB, r.differs);
                tLab.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(ctx, 72), ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView tA = makeTv(ctx, r.valA, 11f, r.differs ? UiKit.TEXT_PRIMARY : UiKit.TEXT_SUB, false);
                tA.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                tA.setPadding(UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, 4), 0);
                TextView tB = makeTv(ctx, r.valB, 11f, r.differs ? UiKit.ACCENT_CYAN : UiKit.TEXT_SUB, false);
                tB.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                tB.setPadding(UiKit.dp(ctx, 4), 0, 0, 0);
                row.addView(tLab);
                row.addView(tA);
                row.addView(tB);
                listBox.addView(row);
            }
            if (shown == 0) {
                TextView empty = makeTv(ctx, "两台 AP 的对比字段完全一致", 12f, UiKit.TEXT_SUB, false);
                empty.setPadding(UiKit.dp(ctx, 6), UiKit.dp(ctx, 16), UiKit.dp(ctx, 6), UiKit.dp(ctx, 16));
                listBox.addView(empty);
            }
        };
        btnMode.setOnClickListener(v -> {
            onlyDiff[0] = !onlyDiff[0];
            render.run();
        });
        render.run();

        String titleA = (a.ssid == null || a.ssid.isEmpty()) ? a.bssid : a.ssid;
        String titleB = (b.ssid == null || b.ssid.isEmpty()) ? b.bssid : b.ssid;
        new AlertDialog.Builder(ctx)
                .setTitle("对比: " + titleA + " vs " + titleB)
                .setView(root)
                .setPositiveButton("关闭", null)
                .show();
    }

    private static TextView makeTv(Context ctx, String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }
}
