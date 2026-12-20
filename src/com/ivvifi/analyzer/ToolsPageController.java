package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Page controller for Tab 4: offline RF calculators, network/OUI/geodesic tools,
 * and snapshot/track export center.
 */
public class ToolsPageController {

    public interface Host {
        int getSnapshotCount();
        int getTrackPointCount();
        boolean isBgMonitorEnabled();
        void onToggleBgMonitor();
        void onCaptureSnapshot();
        void onClearSnapshots();
        void onExportCsv();
        void onExportJson();
        void onExportKml();
        void onExportGpx();
        void onShareLastExport();
    }

    private final Context ctx;
    private final Host host;
    private final LinearLayout root;

    private int activeSubTab = 0;
    private final List<Button> subTabBtns = new ArrayList<>();
    private final List<View> subTabPanels = new ArrayList<>();

    private UiKit.KvTableHelper exportStatsKv;
    private TextView lastExportTv;
    private Button shareExportBtn;
    private Button bgMonitorBtn;

    public ToolsPageController(Context ctx, Host host) {
        this.ctx = ctx;
        this.host = host;
        this.root = buildView();
    }

    public View getView() {
        return root;
    }

    public void updateExportStats() {
        if (exportStatsKv != null && host != null) {
            exportStatsKv.set("快照数量", host.getSnapshotCount() + " 条", 0);
            exportStatsKv.set("轨迹点数", host.getTrackPointCount() + " 个", 0);
            exportStatsKv.set("OUI 厂商库", RFMath.getOuiCount() + " 条", 0);
        }
        if (bgMonitorBtn != null && host != null) {
            boolean on = host.isBgMonitorEnabled();
            bgMonitorBtn.setText(on ? "● 后台监测运行中" : "开启后台监测");
            bgMonitorBtn.setBackground(UiKit.roundedBg(ctx, on ? RFMath.COLOR_EXCELLENT : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
            bgMonitorBtn.setTextColor(on ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
        }
    }

    public void onExportFinished(Models.ExportResult res) {
        if (res == null) return;
        if (lastExportTv != null) {
            lastExportTv.setText((res.success ? "已导出: " : "") + res.displayPath);
            lastExportTv.setTextColor(res.success ? RFMath.COLOR_EXCELLENT : RFMath.COLOR_POOR);
        }
        if (shareExportBtn != null) {
            shareExportBtn.setVisibility(res.success && res.shareUri != null ? View.VISIBLE : View.GONE);
        }
    }

    private LinearLayout buildView() {
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, 0, 0, UiKit.dp(ctx, 8));
        String[] labels = {"射频", "网络/坐标", "导出"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = UiKit.chipButton(ctx, labels[i], i == 0);
            b.setOnClickListener(v -> selectSubTab(idx));
            subTabBtns.add(b);
            bar.addView(b);
        }
        hsv.addView(bar);
        container.addView(hsv);

        subTabPanels.add(buildRfCalcPanel());
        subTabPanels.add(buildNetGeoPanel());
        subTabPanels.add(buildExportPanel());
        for (int i = 0; i < subTabPanels.size(); i++) {
            subTabPanels.get(i).setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            container.addView(subTabPanels.get(i));
        }
        return container;
    }

    private void selectSubTab(int idx) {
        activeSubTab = idx;
        for (int i = 0; i < subTabBtns.size(); i++) {
            boolean act = (i == idx);
            Button b = subTabBtns.get(i);
            b.setTextColor(act ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
            b.setTypeface(act ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            b.setBackground(UiKit.roundedBg(ctx, act ? UiKit.ACCENT_CYAN : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
            subTabPanels.get(i).setVisibility(act ? View.VISIBLE : View.GONE);
        }
        if (idx == 2) updateExportStats();
    }

    private View buildRfCalcPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        // 1. FSPL + Fresnel + Wavelength
        LinearLayout c1 = UiKit.card(ctx);
        c1.addView(UiKit.cardTitle(ctx, "路径损耗 / 菲涅尔"));
        final EditText etDist = UiKit.darkInput(ctx, "距离 (m)，如 100", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText etFreq = UiKit.darkInput(ctx, "频率 (MHz)，如 5180", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        etDist.setText("100");
        etFreq.setText("5180");
        final TextView out1 = monoResultTv();
        Button b1 = UiKit.chipButton(ctx, "计算", true);
        b1.setOnClickListener(v -> {
            try {
                double d = Double.parseDouble(etDist.getText().toString().trim());
                double f = Double.parseDouble(etFreq.getText().toString().trim());
                double wl = RFMath.wavelengthCm(f);
                out1.setText(String.format(Locale.US,
                        "FSPL: %.2f dB\n第 1 菲涅尔半径: %.2f m\n波长 λ: %.2f cm\n半波 λ/2: %.2f cm",
                        RFMath.fsplDb(d, f), RFMath.fresnelRadiusM(d, f), wl, wl / 2.0));
            } catch (Throwable t) {
                out1.setText("请输入有效数值");
            }
        });
        c1.addView(etDist);
        c1.addView(etFreq);
        c1.addView(b1);
        c1.addView(out1);
        ll.addView(c1);

        // 2. dBm <-> mW <-> Vrms
        LinearLayout c2 = UiKit.card(ctx);
        c2.addView(UiKit.cardTitle(ctx, "功率换算"));
        final EditText etDbm = UiKit.darkInput(ctx, "功率 (dBm)，如 20 或 -65",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        etDbm.setText("20");
        final TextView out2 = monoResultTv();
        Button b2 = UiKit.chipButton(ctx, "换算", true);
        b2.setOnClickListener(v -> {
            try {
                double dbm = Double.parseDouble(etDbm.getText().toString().trim());
                double mw = RFMath.dbmToMw(dbm);
                out2.setText(String.format(Locale.US,
                        "毫瓦: %.6g mW\n瓦特: %.6g W\n50Ω Vrms: %.6g V",
                        mw, mw / 1000.0, RFMath.dbmToVrms50(dbm)));
            } catch (Throwable t) {
                out2.setText("请输入有效 dBm 数值");
            }
        });
        c2.addView(etDbm);
        c2.addView(b2);
        c2.addView(out2);
        ll.addView(c2);

        // 3. EARFCN / NR-ARFCN Lookup
        LinearLayout c3 = UiKit.card(ctx);
        c3.addView(UiKit.cardTitle(ctx, "频点反查"));
        final EditText etArfcn = UiKit.darkInput(ctx, "频点号，如 1825 (LTE) 或 627264 (5G)", InputType.TYPE_CLASS_NUMBER);
        etArfcn.setText("627264");
        final TextView out3 = monoResultTv();
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button bLte = UiKit.chipButton(ctx, "4G EARFCN", true);
        Button bNr = UiKit.chipButton(ctx, "5G NR-ARFCN", false);
        bLte.setOnClickListener(v -> {
            try {
                int n = Integer.parseInt(etArfcn.getText().toString().trim());
                RFMath.BandFreq bf = RFMath.lteEarfcnToBandFreq(n);
                out3.setText(String.format(Locale.US,
                        "制式: 4G LTE %s (%s)\n下行: %.1f MHz\n上行: %.1f MHz",
                        bf.band, bf.duplex, bf.dlFreqMHz, bf.ulFreqMHz));
            } catch (Throwable t) {
                out3.setText("请输入有效整数");
            }
        });
        bNr.setOnClickListener(v -> {
            try {
                int n = Integer.parseInt(etArfcn.getText().toString().trim());
                RFMath.BandFreq bf = RFMath.nrArfcnToBandFreq(n, "46000");
                out3.setText(String.format(Locale.US,
                        "制式: 5G NR %s (%s)\n下行: %.2f MHz\n上行: %.2f MHz",
                        bf.band, bf.duplex, bf.dlFreqMHz, bf.ulFreqMHz));
            } catch (Throwable t) {
                out3.setText("请输入有效整数");
            }
        });
        btnRow.addView(bLte);
        btnRow.addView(bNr);
        c3.addView(etArfcn);
        c3.addView(btnRow);
        c3.addView(out3);
        ll.addView(c3);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "tools_rf", ll);
        order.register("fspl", "路径损耗 / 菲涅尔", c1);
        order.register("power", "功率换算", c2);
        order.register("arfcn", "频点反查", c3);
        order.applySavedOrder();

        return ll;
    }

    private View buildNetGeoPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        // 1. IPv4 CIDR
        LinearLayout c1 = UiKit.card(ctx);
        c1.addView(UiKit.cardTitle(ctx, "子网计算"));
        final EditText etCidr = UiKit.darkInput(ctx, "如 192.168.10.25/24", InputType.TYPE_CLASS_TEXT);
        etCidr.setText("192.168.10.25/24");
        final TextView out1 = monoResultTv();
        Button b1 = UiKit.chipButton(ctx, "解析", true);
        b1.setOnClickListener(v -> out1.setText(RFMath.calculateIpv4Subnet(etCidr.getText().toString())));
        c1.addView(etCidr);
        c1.addView(b1);
        c1.addView(out1);
        ll.addView(c1);

        // 2. Offline MAC OUI
        LinearLayout c2 = UiKit.card(ctx);
        c2.addView(UiKit.cardTitle(ctx, "OUI 查询"));
        final EditText etMac = UiKit.darkInput(ctx, "MAC / BSSID，如 00:E0:FC:11:22:33", InputType.TYPE_CLASS_TEXT);
        etMac.setText("00:E0:FC:11:22:33");
        final TextView out2 = monoResultTv();
        Button b2 = UiKit.chipButton(ctx, "查询", true);
        b2.setOnClickListener(v -> {
            String vdr = RFMath.lookupOuiVendor(etMac.getText().toString().trim());
            out2.setText("厂商: " + (vdr.isEmpty() ? "--" : vdr) + "\n本地库: " + RFMath.getOuiCount() + " 条");
        });
        c2.addView(etMac);
        c2.addView(b2);
        c2.addView(out2);
        ll.addView(c2);

        // 3. WGS-84 / GCJ-02 / BD-09 & Haversine
        LinearLayout c3 = UiKit.card(ctx);
        c3.addView(UiKit.cardTitle(ctx, "坐标与测距"));
        final EditText etP1 = UiKit.darkInput(ctx, "点 1 (WGS-84 纬度,经度)", InputType.TYPE_CLASS_TEXT);
        final EditText etP2 = UiKit.darkInput(ctx, "点 2 (可选测距 纬度,经度)", InputType.TYPE_CLASS_TEXT);
        etP1.setText("39.9042,116.4074");
        final TextView out3 = monoResultTv();
        Button b3 = UiKit.chipButton(ctx, "转换 / 测距", true);
        b3.setOnClickListener(v -> {
            try {
                String[] p1 = etP1.getText().toString().trim().split(",");
                double lat1 = Double.parseDouble(p1[0].trim());
                double lon1 = Double.parseDouble(p1[1].trim());
                double[] gcj = RFMath.wgs84ToGcj02(lat1, lon1);
                double[] bd = RFMath.gcj02ToBd09(gcj[0], gcj[1]);
                StringBuilder sb = new StringBuilder();
                sb.append(String.format(Locale.US, "GCJ-02: %.6f, %.6f\nBD-09 : %.6f, %.6f\n纬度  : %s\n经度  : %s",
                        gcj[0], gcj[1], bd[0], bd[1], RFMath.formatDms(lat1, true), RFMath.formatDms(lon1, false)));
                String s2 = etP2.getText().toString().trim();
                if (s2.contains(",")) {
                    String[] p2 = s2.split(",");
                    double lat2 = Double.parseDouble(p2[0].trim());
                    double lon2 = Double.parseDouble(p2[1].trim());
                    double dist = RFMath.haversineMeters(lat1, lon1, lat2, lon2);
                    double brg = RFMath.initialBearingDeg(lat1, lon1, lat2, lon2);
                    sb.append(String.format(Locale.US, "\n距离: %.1f m (%.3f km)\n方位: %.1f° (%s)",
                            dist, dist / 1000.0, brg, RFMath.bearingToCardinal((float) brg)));
                }
                out3.setText(sb.toString());
            } catch (Throwable t) {
                out3.setText("格式错误，请输入 纬度,经度");
            }
        });
        c3.addView(etP1);
        c3.addView(etP2);
        c3.addView(b3);
        c3.addView(out3);
        ll.addView(c3);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "tools_net", ll);
        order.register("cidr", "子网计算", c1);
        order.register("oui", "OUI 查询", c2);
        order.register("geo", "坐标与测距", c3);
        order.applySavedOrder();

        return ll;
    }

    private View buildExportPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout statsCard = UiKit.card(ctx);
        statsCard.addView(UiKit.cardTitle(ctx, "数据概览"));
        LinearLayout statsTbl = new LinearLayout(ctx);
        statsTbl.setOrientation(LinearLayout.VERTICAL);
        statsCard.addView(statsTbl);
        exportStatsKv = new UiKit.KvTableHelper(ctx, statsTbl);
        ll.addView(statsCard);

        LinearLayout c1 = UiKit.card(ctx);
        c1.addView(UiKit.cardTitle(ctx, "后台与导出"));

        bgMonitorBtn = UiKit.chipButton(ctx, "开启后台监测", false);
        LinearLayout.LayoutParams bmlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bmlp.bottomMargin = UiKit.dp(ctx, 8);
        bgMonitorBtn.setLayoutParams(bmlp);
        bgMonitorBtn.setOnClickListener(v -> {
            if (host != null) host.onToggleBgMonitor();
            updateExportStats();
        });
        c1.addView(bgMonitorBtn);

        LinearLayout row1 = new LinearLayout(ctx);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        Button snapBtn = UiKit.chipButton(ctx, "记录快照", true);
        snapBtn.setOnClickListener(v -> {
            if (host != null) host.onCaptureSnapshot();
            updateExportStats();
        });
        Button clearBtn = UiKit.chipButton(ctx, "清空快照", false);
        clearBtn.setOnClickListener(v -> {
            if (host != null) host.onClearSnapshots();
            updateExportStats();
        });
        Button diagBtn = UiKit.chipButton(ctx, "诊断日志", false);
        diagBtn.setOnClickListener(v -> UiKit.showDetailDialog(ctx, "诊断日志", DiagLog.dumpText()));
        row1.addView(snapBtn);
        row1.addView(clearBtn);
        row1.addView(diagBtn);
        c1.addView(row1);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row2 = new LinearLayout(ctx);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, 0, 0, UiKit.dp(ctx, 8));

        Button csvBtn = UiKit.chipButton(ctx, "导出 CSV", false);
        csvBtn.setOnClickListener(v -> { if (host != null) host.onExportCsv(); });
        Button jsonBtn = UiKit.chipButton(ctx, "导出 JSON", false);
        jsonBtn.setOnClickListener(v -> { if (host != null) host.onExportJson(); });
        Button kmlBtn = UiKit.chipButton(ctx, "导出 KML", false);
        kmlBtn.setOnClickListener(v -> { if (host != null) host.onExportKml(); });
        Button gpxBtn = UiKit.chipButton(ctx, "导出 GPX", false);
        gpxBtn.setOnClickListener(v -> { if (host != null) host.onExportGpx(); });

        row2.addView(csvBtn);
        row2.addView(jsonBtn);
        row2.addView(kmlBtn);
        row2.addView(gpxBtn);
        hsv.addView(row2);
        c1.addView(hsv);

        lastExportTv = new TextView(ctx);
        lastExportTv.setText("保存路径: Download/iVViFi/");
        lastExportTv.setTextColor(UiKit.TEXT_SUB);
        lastExportTv.setTextSize(11.5f);
        lastExportTv.setTypeface(Typeface.MONOSPACE);
        c1.addView(lastExportTv);

        shareExportBtn = UiKit.chipButton(ctx, "分享导出文件", true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = UiKit.dp(ctx, 8);
        shareExportBtn.setLayoutParams(slp);
        shareExportBtn.setVisibility(View.GONE);
        shareExportBtn.setOnClickListener(v -> {
            if (host != null) host.onShareLastExport();
        });
        c1.addView(shareExportBtn);

        ll.addView(c1);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "tools_export", ll);
        order.register("stats", "数据概览", statsCard);
        order.register("export", "后台与导出", c1);
        order.applySavedOrder();

        updateExportStats();
        return ll;
    }

    private TextView monoResultTv() {
        TextView tv = new TextView(ctx);
        tv.setTextColor(UiKit.TEXT_PRIMARY);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setLineSpacing(UiKit.dp(ctx, 2), 1.0f);
        tv.setTextIsSelectable(true);
        tv.setPadding(0, UiKit.dp(ctx, 8), 0, 0);
        return tv;
    }
}
