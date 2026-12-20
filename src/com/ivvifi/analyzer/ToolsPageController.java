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
 * Page controller for Tab 4: Offline RF Calculators, Network/OUI/Geodesic Tools,
 * and Snapshot / Drive-Test Export & Share Center.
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

    // Export center widgets
    private TextView exportStatsTv;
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
        if (exportStatsTv != null && host != null) {
            exportStatsTv.setText(String.format(Locale.US,
                    "已记录快照: %d 条 | 已记录路测轨迹点: %d 个 | 离线 OUI 厂商库: %d 条",
                    host.getSnapshotCount(), host.getTrackPointCount(), RFMath.getOuiCount()));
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
            lastExportTv.setText((res.success ? "导出成功: " : "") + res.displayPath);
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
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectSubTab(idx);
                }
            });
            subTabBtns.add(b);
            bar.addView(b);
        }
        hsv.addView(bar);
        container.addView(hsv);

        View p0 = buildRfCalcPanel();
        View p1 = buildNetGeoPanel();
        View p2 = buildExportPanel();

        subTabPanels.add(p0);
        subTabPanels.add(p1);
        subTabPanels.add(p2);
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
        final EditText etDist = UiKit.darkInput(ctx, "传播距离 (米)，如 100", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText etFreq = UiKit.darkInput(ctx, "载波频率 (MHz)，如 5180", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        etDist.setText("100");
        etFreq.setText("5180");
        final TextView out1 = monoResultTv();
        Button b1 = UiKit.chipButton(ctx, "计算 FSPL & 菲涅尔区", true);
        b1.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    double d = Double.parseDouble(etDist.getText().toString().trim());
                    double f = Double.parseDouble(etFreq.getText().toString().trim());
                    out1.setText(String.format(Locale.US,
                            "FSPL 路径损耗: %.2f dB\n第1菲涅尔区半径: %.2f m\n电磁波波长 λ: %.2f cm (半波 %.2f cm)",
                            RFMath.fsplDb(d, f), RFMath.fresnelRadiusM(d, f),
                            RFMath.wavelengthCm(f), RFMath.wavelengthCm(f) / 2.0));
                } catch (Throwable t) {
                    out1.setText("请输入有效数值");
                }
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
        final EditText etDbm = UiKit.darkInput(ctx, "输入 dBm 功率，如 20 或 -65",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        etDbm.setText("20");
        final TextView out2 = monoResultTv();
        Button b2 = UiKit.chipButton(ctx, "换算功率", true);
        b2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    double dbm = Double.parseDouble(etDbm.getText().toString().trim());
                    out2.setText(String.format(Locale.US,
                            "功率: %.6g mW (%.6g W)\n50Ω 有效电压 Vrms: %.6g V",
                            RFMath.dbmToMw(dbm), RFMath.dbmToMw(dbm) / 1000.0, RFMath.dbmToVrms50(dbm)));
                } catch (Throwable t) {
                    out2.setText("请输入有效 dBm 数值");
                }
            }
        });
        c2.addView(etDbm);
        c2.addView(b2);
        c2.addView(out2);
        ll.addView(c2);

        // 3. EARFCN / NR-ARFCN Lookup
        LinearLayout c3 = UiKit.card(ctx);
        c3.addView(UiKit.cardTitle(ctx, "频点反查"));
        final EditText etArfcn = UiKit.darkInput(ctx, "输入频点号，如 1825 (LTE) 或 627264 (5G)", InputType.TYPE_CLASS_NUMBER);
        etArfcn.setText("627264");
        final TextView out3 = monoResultTv();
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button bLte = UiKit.chipButton(ctx, "按 4G EARFCN 查", true);
        Button bNr = UiKit.chipButton(ctx, "按 5G NR-ARFCN 查", false);
        bLte.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    int n = Integer.parseInt(etArfcn.getText().toString().trim());
                    RFMath.BandFreq bf = RFMath.lteEarfcnToBandFreq(n);
                    out3.setText(String.format(Locale.US, "4G LTE %s (%s)\nDL: %.1f MHz | UL: %.1f MHz",
                            bf.band, bf.duplex, bf.dlFreqMHz, bf.ulFreqMHz));
                } catch (Throwable t) {
                    out3.setText("请输入有效整数");
                }
            }
        });
        bNr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    int n = Integer.parseInt(etArfcn.getText().toString().trim());
                    RFMath.BandFreq bf = RFMath.nrArfcnToBandFreq(n, "46000");
                    out3.setText(String.format(Locale.US, "5G NR %s (%s)\nDL: %.2f MHz | UL: %.2f MHz",
                            bf.band, bf.duplex, bf.dlFreqMHz, bf.ulFreqMHz));
                } catch (Throwable t) {
                    out3.setText("请输入有效整数");
                }
            }
        });
        btnRow.addView(bLte);
        btnRow.addView(bNr);
        c3.addView(etArfcn);
        c3.addView(btnRow);
        c3.addView(out3);
        ll.addView(c3);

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
        Button b1 = UiKit.chipButton(ctx, "解析子网", true);
        b1.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                out1.setText(RFMath.calculateIpv4Subnet(etCidr.getText().toString()));
            }
        });
        c1.addView(etCidr);
        c1.addView(b1);
        c1.addView(out1);
        ll.addView(c1);

        // 2. Offline MAC OUI
        LinearLayout c2 = UiKit.card(ctx);
        c2.addView(UiKit.cardTitle(ctx, "OUI 查询"));
        final EditText etMac = UiKit.darkInput(ctx, "输入 MAC/BSSID，如 00:E0:FC:11:22:33", InputType.TYPE_CLASS_TEXT);
        etMac.setText("00:E0:FC:11:22:33");
        final TextView out2 = monoResultTv();
        Button b2 = UiKit.chipButton(ctx, "查询厂商", true);
        b2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String vdr = RFMath.lookupOuiVendor(etMac.getText().toString().trim());
                out2.setText("识别厂商: " + (vdr.isEmpty() ? "未命中本地 OUI 库" : vdr)
                        + " (当前库容量 " + RFMath.getOuiCount() + " 条)");
            }
        });
        c2.addView(etMac);
        c2.addView(b2);
        c2.addView(out2);
        ll.addView(c2);

        // 3. WGS-84 / GCJ-02 / BD-09 & Haversine
        LinearLayout c3 = UiKit.card(ctx);
        c3.addView(UiKit.cardTitle(ctx, "坐标与测距"));
        final EditText etP1 = UiKit.darkInput(ctx, "点1 纬度,经度 (WGS-84)，如 39.9042,116.4074", InputType.TYPE_CLASS_TEXT);
        final EditText etP2 = UiKit.darkInput(ctx, "点2 纬度,经度 (可选测距)，如 39.9142,116.4174", InputType.TYPE_CLASS_TEXT);
        etP1.setText("39.9042,116.4074");
        final TextView out3 = monoResultTv();
        Button b3 = UiKit.chipButton(ctx, "转换 / 测距", true);
        b3.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    String[] p1 = etP1.getText().toString().trim().split(",");
                    double lat1 = Double.parseDouble(p1[0].trim());
                    double lon1 = Double.parseDouble(p1[1].trim());
                    double[] gcj = RFMath.wgs84ToGcj02(lat1, lon1);
                    double[] bd = RFMath.gcj02ToBd09(gcj[0], gcj[1]);
                    StringBuilder sb = new StringBuilder();
                    sb.append(String.format(Locale.US, "GCJ-02: %.6f, %.6f\nBD-09 : %.6f, %.6f\nDMS   : %s %s",
                            gcj[0], gcj[1], bd[0], bd[1], RFMath.formatDms(lat1, true), RFMath.formatDms(lon1, false)));
                    String s2 = etP2.getText().toString().trim();
                    if (s2.contains(",")) {
                        String[] p2 = s2.split(",");
                        double lat2 = Double.parseDouble(p2[0].trim());
                        double lon2 = Double.parseDouble(p2[1].trim());
                        double dist = RFMath.haversineMeters(lat1, lon1, lat2, lon2);
                        double brg = RFMath.initialBearingDeg(lat1, lon1, lat2, lon2);
                        sb.append(String.format(Locale.US, "\n两点距离: %.1f m (%.3f km) | 方位角: %.1f° (%s)",
                                dist, dist / 1000.0, brg, RFMath.bearingToCardinal((float) brg)));
                    }
                    out3.setText(sb.toString());
                } catch (Throwable t) {
                    out3.setText("格式错误，请输入 纬度,经度");
                }
            }
        });
        c3.addView(etP1);
        c3.addView(etP2);
        c3.addView(b3);
        c3.addView(out3);
        ll.addView(c3);

        return ll;
    }

    private View buildExportPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout c1 = UiKit.card(ctx);
        c1.addView(UiKit.cardTitle(ctx, "后台与导出"));

        exportStatsTv = new TextView(ctx);
        exportStatsTv.setTextColor(UiKit.TEXT_PRIMARY);
        exportStatsTv.setTextSize(12f);
        exportStatsTv.setPadding(0, 0, 0, UiKit.dp(ctx, 8));
        c1.addView(exportStatsTv);

        bgMonitorBtn = UiKit.chipButton(ctx, "开启后台监测", false);
        LinearLayout.LayoutParams bmlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bmlp.bottomMargin = UiKit.dp(ctx, 8);
        bgMonitorBtn.setLayoutParams(bmlp);
        bgMonitorBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (host != null) host.onToggleBgMonitor();
                updateExportStats();
            }
        });
        c1.addView(bgMonitorBtn);

        LinearLayout row1 = new LinearLayout(ctx);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        Button snapBtn = UiKit.chipButton(ctx, "立即记录快照", true);
        snapBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (host != null) host.onCaptureSnapshot();
                updateExportStats();
            }
        });
        Button clearBtn = UiKit.chipButton(ctx, "清空快照", false);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (host != null) host.onClearSnapshots();
                updateExportStats();
            }
        });
        Button diagBtn = UiKit.chipButton(ctx, "查看诊断日志", false);
        diagBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                UiKit.showDetailDialog(ctx, "内存诊断日志 (最近50条)", DiagLog.dumpText());
            }
        });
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
        csvBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (host != null) host.onExportCsv(); } });
        Button jsonBtn = UiKit.chipButton(ctx, "导出 JSON", false);
        jsonBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (host != null) host.onExportJson(); } });
        Button kmlBtn = UiKit.chipButton(ctx, "导出 KML", false);
        kmlBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (host != null) host.onExportKml(); } });
        Button gpxBtn = UiKit.chipButton(ctx, "导出 GPX", false);
        gpxBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (host != null) host.onExportGpx(); } });

        row2.addView(csvBtn);
        row2.addView(jsonBtn);
        row2.addView(kmlBtn);
        row2.addView(gpxBtn);
        hsv.addView(row2);
        c1.addView(hsv);

        lastExportTv = new TextView(ctx);
        lastExportTv.setText("导出文件将保存至 Download/iVViFi/（纯离线，无网络上传）");
        lastExportTv.setTextColor(UiKit.TEXT_SUB);
        lastExportTv.setTextSize(11.5f);
        lastExportTv.setTypeface(Typeface.MONOSPACE);
        c1.addView(lastExportTv);

        shareExportBtn = UiKit.chipButton(ctx, "分享最近导出文件 (ACTION_SEND)", true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = UiKit.dp(ctx, 8);
        shareExportBtn.setLayoutParams(slp);
        shareExportBtn.setVisibility(View.GONE);
        shareExportBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (host != null) host.onShareLastExport();
            }
        });
        c1.addView(shareExportBtn);

        ll.addView(c1);
        updateExportStats();
        return ll;
    }

    private TextView monoResultTv() {
        TextView tv = new TextView(ctx);
        tv.setTextColor(UiKit.TEXT_PRIMARY);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setPadding(0, UiKit.dp(ctx, 8), 0, 0);
        return tv;
    }
}
