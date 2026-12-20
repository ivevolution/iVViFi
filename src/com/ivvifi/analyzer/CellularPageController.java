package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Page controller for Tab 1: 5G NR / 4G LTE / 3G / 2G Cellular Engineering Analysis.
 * Features simultaneous 5G NSA EN-DC anchor + NR SCG card, Dual-SIM switcher,
 * RSRP-sorted neighbors with intra/inter-freq badges, handoff log, and 3GPP band table.
 */
public class CellularPageController {

    public interface Host {
        void onSimSelected(int subId);
        String getCurrentGpsShort();
    }

    private final Context ctx;
    private final Host host;
    private final LinearLayout root;

    private int activeSubTab = 0;
    private final List<Button> subTabBtns = new ArrayList<>();
    private final List<View> subTabPanels = new ArrayList<>();

    // SIM bar
    private LinearLayout simBar;
    private int selectedSubId = -1;

    // Sub 0: Serving Cell & 5G SCG
    private UiKit.KpiTileHolder kpiRsrp, kpiSinr, kpiBand, kpiPci;
    private TextView overrideBadgeTv;
    private TextView statusNoteTv;
    private UiKit.KvTableHelper servingKv;
    private LinearLayout nrScgCard;
    private UiKit.KvTableHelper nrScgKv;
    private SignalChartView cellChart;

    // Sub 1: Neighbors & Bar
    private CellBarView cellBarView;
    private TextView neighborHeaderTv;
    private LinearLayout neighborListContainer;

    // Sub 2: Handoff Log
    private LinearLayout handoffContainer;
    private final List<Models.CellEvent> handoffEvents = new ArrayList<>();
    private String lastCellKey = "";

    private Models.CellularSummary latestSummary = new Models.CellularSummary();

    public CellularPageController(Context ctx, Host host) {
        this.ctx = ctx;
        this.host = host;
        this.root = buildView();
    }

    public View getView() {
        return root;
    }

    public void updateSimSlots(List<CellularCollector.SimSlotInfo> sims, int currentSubId) {
        this.selectedSubId = currentSubId;
        simBar.removeAllViews();
        if (sims == null || sims.size() <= 1) {
            simBar.setVisibility(View.GONE);
            return;
        }
        simBar.setVisibility(View.VISIBLE);
        for (final CellularCollector.SimSlotInfo si : sims) {
            boolean act = (si.subId == currentSubId) || (currentSubId == -1 && sims.indexOf(si) == 0);
            Button b = UiKit.chipButton(ctx, "SIM" + si.slotNumber + " " + si.carrier, act);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (host != null) host.onSimSelected(si.subId);
                }
            });
            simBar.addView(b);
        }
    }

    private LinearLayout buildView() {
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);

        // Dual-SIM selector bar
        simBar = new LinearLayout(ctx);
        simBar.setOrientation(LinearLayout.HORIZONTAL);
        simBar.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        simBar.setVisibility(View.GONE);
        container.addView(simBar);

        // Sub-tab bar
        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, 0, 0, UiKit.dp(ctx, 8));
        String[] labels = {"主小区", "邻区", "切换", "频段"};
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

        View p0 = buildServingPanel();
        View p1 = buildNeighborPanel();
        View p2 = buildHandoffPanel();
        View p3 = buildBandRefPanel();

        subTabPanels.add(p0);
        subTabPanels.add(p1);
        subTabPanels.add(p2);
        subTabPanels.add(p3);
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
        renderCurrentSubTab();
    }

    private View buildServingPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        // KPI row
        LinearLayout kpiRow = new LinearLayout(ctx);
        kpiRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        klp.bottomMargin = UiKit.dp(ctx, 10);
        kpiRow.setLayoutParams(klp);

        kpiRsrp = new UiKit.KpiTileHolder(ctx, "RSRP", "--", UiKit.TEXT_PRIMARY);
        kpiSinr = new UiKit.KpiTileHolder(ctx, "SINR", "--", UiKit.TEXT_PRIMARY);
        kpiBand = new UiKit.KpiTileHolder(ctx, "制式/频段", "--", UiKit.ACCENT_CYAN);
        kpiPci = new UiKit.KpiTileHolder(ctx, "PCI", "--", UiKit.TEXT_PRIMARY);
        kpiRow.addView(kpiRsrp.root);
        kpiRow.addView(kpiSinr.root);
        kpiRow.addView(kpiBand.root);
        kpiRow.addView(kpiPci.root);
        ll.addView(kpiRow);

        // Override network type highlight banner (5G NSA / 5G SA / 5G+ / LTE-CA)
        overrideBadgeTv = new TextView(ctx);
        overrideBadgeTv.setTextColor(UiKit.BG_DARK);
        overrideBadgeTv.setTextSize(12f);
        overrideBadgeTv.setTypeface(Typeface.DEFAULT_BOLD);
        overrideBadgeTv.setGravity(Gravity.CENTER);
        overrideBadgeTv.setBackground(UiKit.roundedBg(ctx, 0xFFA855F7, 0, 6));
        overrideBadgeTv.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 5), UiKit.dp(ctx, 10), UiKit.dp(ctx, 5));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = UiKit.dp(ctx, 8);
        overrideBadgeTv.setLayoutParams(blp);
        overrideBadgeTv.setVisibility(View.GONE);
        ll.addView(overrideBadgeTv);

        // Serving cell card
        LinearLayout card = UiKit.card(ctx);
        card.addView(UiKit.cardTitle(ctx, "主小区"));
        statusNoteTv = new TextView(ctx);
        statusNoteTv.setTextColor(RFMath.COLOR_FAIR);
        statusNoteTv.setTextSize(11.5f);
        statusNoteTv.setVisibility(View.GONE);
        card.addView(statusNoteTv);

        LinearLayout tbl = new LinearLayout(ctx);
        tbl.setOrientation(LinearLayout.VERTICAL);
        card.addView(tbl);
        servingKv = new UiKit.KvTableHelper(ctx, tbl);
        ll.addView(card);

        // 5G NR SCG secondary serving cell card (shown automatically on 5G NSA EN-DC)
        nrScgCard = UiKit.card(ctx);
        TextView scgTitle = UiKit.cardTitle(ctx, "5G NR (SCG)");
        scgTitle.setTextColor(0xFFA855F7);
        nrScgCard.addView(scgTitle);
        LinearLayout scgTbl = new LinearLayout(ctx);
        scgTbl.setOrientation(LinearLayout.VERTICAL);
        nrScgCard.addView(scgTbl);
        nrScgKv = new UiKit.KvTableHelper(ctx, scgTbl);
        nrScgCard.setVisibility(View.GONE);
        ll.addView(nrScgCard);

        // RSRP / SINR Trend chart
        LinearLayout chartCard = UiKit.card(ctx);
        chartCard.addView(UiKit.cardTitle(ctx, "RSRP 趋势"));
        cellChart = new SignalChartView(ctx);
        cellChart.setRange(-140f, -50f, "dBm");
        cellChart.setMaxSeries(2);
        cellChart.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 155)));
        chartCard.addView(cellChart);
        ll.addView(chartCard);

        return ll;
    }

    private View buildNeighborPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout barCard = UiKit.card(ctx);
        barCard.addView(UiKit.cardTitle(ctx, "信号对比"));
        cellBarView = new CellBarView(ctx);
        cellBarView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 210)));
        barCard.addView(cellBarView);
        ll.addView(barCard);

        LinearLayout listCard = UiKit.card(ctx);
        listCard.addView(UiKit.cardTitle(ctx, "邻区列表"));
        neighborHeaderTv = new TextView(ctx);
        neighborHeaderTv.setTextColor(UiKit.TEXT_SUB);
        neighborHeaderTv.setTextSize(11f);
        neighborHeaderTv.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        listCard.addView(neighborHeaderTv);
        neighborListContainer = new LinearLayout(ctx);
        neighborListContainer.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(neighborListContainer);
        ll.addView(listCard);

        return ll;
    }

    private View buildHandoffPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = UiKit.card(ctx);
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UiKit.cardTitle(ctx, "切换记录");
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button clearBtn = UiKit.chipButton(ctx, "清空日志", false);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                handoffEvents.clear();
                renderHandoffLog();
            }
        });
        hdr.addView(title);
        hdr.addView(clearBtn);
        card.addView(hdr);

        handoffContainer = new LinearLayout(ctx);
        handoffContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(handoffContainer);
        ll.addView(card);
        return ll;
    }

    private View buildBandRefPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = UiKit.card(ctx);
        card.addView(UiKit.cardTitle(ctx, "3GPP 频段"));
        String[][] rows = {
            {"LTE B1 / NR n1",  "FDD  DL 2110-2170 | UL 1920-1980 MHz"},
            {"LTE B3 / NR n3",  "FDD  DL 1805-1880 | UL 1710-1785 MHz"},
            {"LTE B5 / NR n5",  "FDD  DL 869-894   | UL 824-849 MHz"},
            {"LTE B8 / NR n8",  "FDD  DL 925-960   | UL 880-915 MHz"},
            {"LTE B28 / NR n28","FDD  DL 758-803   | UL 703-748 MHz (700M)"},
            {"LTE B34",         "TDD  2010-2025 MHz"},
            {"LTE B38 / B41",   "TDD  2570-2620 / 2496-2690 MHz"},
            {"LTE B39 / B40",   "TDD  1880-1920 / 2300-2400 MHz"},
            {"NR n41",          "TDD  2496-2690 MHz (2.6GHz 广电/移动)"},
            {"NR n78",          "TDD  3300-3800 MHz (3.5GHz 电信/联通)"},
            {"NR n77",          "TDD  3300-4200 MHz"},
            {"NR n79",          "TDD  4400-5000 MHz (4.9GHz 移动)"},
            {"NR n257 / n258",  "TDD  26.5-29.5 / 24.25-27.5 GHz (mmWave)"}
        };
        for (String[] r : rows) {
            card.addView(UiKit.kvRow(ctx, r[0], r[1], 0));
        }
        ll.addView(card);
        return ll;
    }

    public void onDataUpdated(Models.CellularSummary sum, boolean isVisible) {
        this.latestSummary = sum != null ? sum : new Models.CellularSummary();
        detectHandoff(this.latestSummary);

        if (this.latestSummary.servingCell != null
                && this.latestSummary.servingCell.rsrp != Integer.MAX_VALUE
                && this.latestSummary.servingCell.rsrp > -150) {
            cellChart.addSample(this.latestSummary.servingCell.rat + " " + this.latestSummary.servingCell.band,
                    this.latestSummary.servingCell.rsrp);
        }
        if (this.latestSummary.nrScgCell != null
                && this.latestSummary.nrScgCell.rsrp != Integer.MAX_VALUE
                && this.latestSummary.nrScgCell.rsrp > -150) {
            cellChart.addSample("5G SCG " + this.latestSummary.nrScgCell.band, this.latestSummary.nrScgCell.rsrp);
        }

        if (isVisible) {
            renderCurrentSubTab();
        }
    }

    private void detectHandoff(Models.CellularSummary s) {
        if (s.servingCell == null) return;
        Models.CellData c = s.servingCell;
        String key = c.rat + "|" + c.band + "|PCI:" + c.pci + "|CID:" + c.cellId;
        if (!lastCellKey.isEmpty() && !lastCellKey.equals(key)) {
            Models.CellEvent ev = new Models.CellEvent();
            ev.timeStr = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
            ev.type = "小区切换";
            ev.detail = lastCellKey + "  ->  " + key;
            ev.gpsCoords = host != null ? host.getCurrentGpsShort() : "";
            handoffEvents.add(0, ev);
            if (handoffEvents.size() > 60) handoffEvents.remove(handoffEvents.size() - 1);
        }
        lastCellKey = key;
    }

    public void renderCurrentSubTab() {
        switch (activeSubTab) {
            case 0: renderServing(); break;
            case 1: renderNeighbors(); break;
            case 2: renderHandoffLog(); break;
            case 3: break; // Static reference table
        }
    }

    private void renderServing() {
        Models.CellularSummary s = latestSummary;
        Models.CellData c = s.servingCell;

        if (s.overrideNetTypeStr != null && !s.overrideNetTypeStr.isEmpty()) {
            overrideBadgeTv.setVisibility(View.VISIBLE);
            overrideBadgeTv.setText("当前增强显示制式: " + s.overrideNetTypeStr
                    + (s.nrScgCell != null ? " (EN-DC 4G+5G 双连接活跃)" : ""));
        } else {
            overrideBadgeTv.setVisibility(View.GONE);
        }

        if (s.statusNote != null && !s.statusNote.isEmpty()) {
            statusNoteTv.setVisibility(View.VISIBLE);
            statusNoteTv.setText(s.statusNote);
        } else {
            statusNoteTv.setVisibility(View.GONE);
        }

        if (c == null) {
            kpiRsrp.update("--", RFMath.COLOR_MUTED);
            kpiSinr.update("--", RFMath.COLOR_MUTED);
            kpiBand.update(s.networkTypeStr, RFMath.COLOR_MUTED);
            kpiPci.update("--", RFMath.COLOR_MUTED);
            servingKv.set("运营商 / SIM", s.operatorName + " / " + s.simOperator, 0);
            servingKv.set("数据网络制式", s.networkTypeStr + " (" + s.dataStateStr + ")", 0);
            nrScgCard.setVisibility(View.GONE);
            return;
        }

        String rsrpStr = isValidDbm(c.rsrp) ? c.rsrp + " dBm" : "--";
        String sinrStr = isValidSinr(c.sinr) ? c.sinr + " dB" : "--";
        kpiRsrp.update(rsrpStr, RFMath.rsrpColor(c.rsrp));
        kpiSinr.update(sinrStr, RFMath.sinrColor(c.sinr));
        kpiBand.update(c.band + " " + c.duplex, UiKit.ACCENT_CYAN);
        kpiPci.update(c.pci >= 0 ? String.valueOf(c.pci) : "--", UiKit.TEXT_PRIMARY);

        servingKv.set("运营商 / PLMN", s.operatorName + " (" + c.plmn + ")" + (s.isRoaming ? " [漫游]" : ""), 0);
        servingKv.set("制式 / 数据状态", c.rat + " · " + s.networkTypeStr + " (" + s.dataStateStr + ")", 0);
        servingKv.set("频段 / 频点号", c.band + " (" + c.duplex + ") · ARFCN " + (c.arfcn >= 0 ? c.arfcn : "--"), 0);
        servingKv.set("下行 / 上行频率", c.dlFreqMHz > 0
                ? String.format(Locale.US, "%.1f / %.1f MHz", c.dlFreqMHz, c.ulFreqMHz) : "--", 0);
        servingKv.set("PCI / TAC", (c.pci >= 0 ? c.pci : "--") + " / " + (c.tac >= 0 ? c.tac : "--"), 0);

        if ("5G NR".equals(c.rat)) {
            servingKv.set("5G NCI / gNB拆分", RFMath.formatNrNciSplit(c.cellId), UiKit.ACCENT_CYAN);
        } else if ("4G LTE".equals(c.rat) && c.enbId >= 0) {
            servingKv.set("CI / eNB-Sector", c.cellId + " (eNB:" + c.enbId + " / S:" + c.sectorId + ")", 0);
        } else {
            servingKv.set("Cell ID", c.cellId >= 0 ? String.valueOf(c.cellId) : "--", 0);
        }

        String bwStr = c.bandwidthKhz > 0 ? String.format(Locale.US, "%.1f MHz", c.bandwidthKhz / 1000.0) : "--";
        if (s.caBandwidths != null && !s.caBandwidths.isEmpty()) bwStr = s.caBandwidths;
        servingKv.set("载波带宽 / CA", bwStr, 0);
        servingKv.set("RSRP / RSRQ", rsrpStr + " / " + (isValidRsrq(c.rsrq) ? c.rsrq + " dB" : "--"), RFMath.rsrpColor(c.rsrp));
        servingKv.set("SINR / CQI", sinrStr + " / " + (c.cqi != Integer.MAX_VALUE && c.cqi >= 0 ? c.cqi : "--"), RFMath.sinrColor(c.sinr));
        servingKv.set("TA 时间提前量", RFMath.formatTaDistance(c.rat, c.timingAdvance), 0);

        // 5G NR SCG card
        if (s.nrScgCell != null) {
            Models.CellData n = s.nrScgCell;
            nrScgCard.setVisibility(View.VISIBLE);
            nrScgKv.set("5G 频段 / NR-ARFCN", n.band + " (" + n.duplex + ") · " + (n.arfcn >= 0 ? n.arfcn : "--"), 0xFFA855F7);
            nrScgKv.set("下行频率", n.dlFreqMHz > 0 ? String.format(Locale.US, "%.2f MHz", n.dlFreqMHz) : "--", 0);
            nrScgKv.set("5G PCI / TAC", (n.pci >= 0 ? n.pci : "--") + " / " + (n.tac >= 0 ? n.tac : "--"), 0);
            nrScgKv.set("5G NCI / gNB拆分", RFMath.formatNrNciSplit(n.cellId), 0);
            nrScgKv.set("SS-RSRP / SS-RSRQ",
                    (isValidDbm(n.rsrp) ? n.rsrp + " dBm" : "--") + " / " + (isValidRsrq(n.rsrq) ? n.rsrq + " dB" : "--"),
                    RFMath.rsrpColor(n.rsrp));
            nrScgKv.set("SS-SINR / CSI-RSRP",
                    (isValidSinr(n.sinr) ? n.sinr + " dB" : "--") + " / " + (isValidDbm(n.csiRsrp) ? n.csiRsrp + " dBm" : "--"),
                    RFMath.sinrColor(n.sinr));
        } else {
            nrScgCard.setVisibility(View.GONE);
        }
    }

    private void renderNeighbors() {
        Models.CellularSummary s = latestSummary;
        cellBarView.update(s.servingCell, s.nrScgCell, s.neighborCells);
        neighborListContainer.removeAllViews();

        int servingArfcn = s.servingCell != null ? s.servingCell.arfcn : -1;
        neighborHeaderTv.setText("当前检测到邻区 " + s.neighborCells.size() + " 个（已按 RSRP 降序排序）");
        if (s.neighborCells.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText("暂无邻区上报（部分芯片或省电状态下需稍候）");
            tv.setTextColor(UiKit.TEXT_SUB);
            tv.setTextSize(12f);
            neighborListContainer.addView(tv);
            return;
        }
        int limit = Math.min(25, s.neighborCells.size());
        for (int i = 0; i < limit; i++) {
            final Models.CellData n = s.neighborCells.get(i);
            String freqTag = (servingArfcn > 0 && n.arfcn > 0)
                    ? (n.arfcn == servingArfcn ? "[同频]" : "[异频]")
                    : "";
            String k = String.format(Locale.US, "%s %s %s PCI:%s",
                    freqTag, n.rat, n.band, n.pci >= 0 ? String.valueOf(n.pci) : "--");
            String v = (isValidDbm(n.rsrp) ? n.rsrp + " dBm" : "--")
                    + " | ARFCN:" + (n.arfcn >= 0 ? n.arfcn : "--");
            LinearLayout row = UiKit.kvRow(ctx, k, v, RFMath.rsrpColor(n.rsrp));
            row.setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 5), UiKit.dp(ctx, 4), UiKit.dp(ctx, 5));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View vw) {
                    String detail = String.format(Locale.US,
                            "制式: %s (%s)\n频段: %s (%s)\nARFCN: %d\n下行频率: %.2f MHz\n" +
                            "PCI: %d\nTAC: %d\nCell ID: %d\nRSRP: %s\nRSRQ: %s\nSINR: %s",
                            n.rat, freqTag, n.band, n.duplex, n.arfcn, n.dlFreqMHz,
                            n.pci, n.tac, n.cellId,
                            isValidDbm(n.rsrp) ? n.rsrp + " dBm" : "--",
                            isValidRsrq(n.rsrq) ? n.rsrq + " dB" : "--",
                            isValidSinr(n.sinr) ? n.sinr + " dB" : "--");
                    UiKit.showDetailDialog(ctx, "邻区工程详情", detail);
                }
            });
            neighborListContainer.addView(row);
        }
    }

    private void renderHandoffLog() {
        handoffContainer.removeAllViews();
        if (handoffEvents.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText("暂无基站切换记录（移动位置发生 PCI/小区/制式切换后自动记录）");
            tv.setTextColor(UiKit.TEXT_SUB);
            tv.setTextSize(12f);
            handoffContainer.addView(tv);
            return;
        }
        for (Models.CellEvent ev : handoffEvents) {
            handoffContainer.addView(UiKit.kvRow(ctx, "[" + ev.timeStr + "] " + ev.type, ev.gpsCoords, UiKit.ACCENT_CYAN));
            TextView d = new TextView(ctx);
            d.setText(ev.detail);
            d.setTextColor(UiKit.TEXT_SUB);
            d.setTextSize(11f);
            d.setTypeface(Typeface.MONOSPACE);
            d.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
            handoffContainer.addView(d);
        }
    }

    private boolean isValidDbm(int v) {
        return v != Integer.MAX_VALUE && v >= -160 && v <= -20;
    }

    private boolean isValidRsrq(int v) {
        return v != Integer.MAX_VALUE && v >= -40 && v <= 5;
    }

    private boolean isValidSinr(int v) {
        return v != Integer.MAX_VALUE && v >= -30 && v <= 50;
    }
}
