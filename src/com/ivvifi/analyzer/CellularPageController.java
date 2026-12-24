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
 * Page controller for Tab 1: 5G NR / 4G LTE / 3G / 2G cellular analysis.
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

    private LinearLayout simBar;
    private int selectedSubId = -1;

    private UiKit.KpiTileHolder kpiRsrp, kpiSinr, kpiBand, kpiPci;
    private TextView overrideBadgeTv;
    private TextView statusNoteTv;
    private UiKit.KvTableHelper servingKv;
    private LinearLayout nrScgCard;
    private UiKit.KvTableHelper nrScgKv;
    private SignalChartView cellChart;

    private CellBarView cellBarView;
    private TextView neighborHeaderTv;
    private LinearLayout neighborListContainer;
    private TextView neighborEmptyTv;
    private UiKit.VirtualListHelper<Models.CellData, NeighborRowHolder> neighborVirtualList;
    private int currentServingArfcn = -1;
    private long lastNeighborTs = -1L;
    private int lastNeighborCount = -1;
    private int lastNeighborServingArfcn = Integer.MIN_VALUE;
    private int lastNeighborServingRsrp = Integer.MIN_VALUE;
    private final SimpleDateFormat handoffTimeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final Date handoffTmpDate = new Date();

    private static final class NeighborRowHolder {
        final LinearLayout row;
        final TextView tTitle, tSub, tRsrp;
        Models.CellData boundCell;
        String boundFreqTag = "";

        NeighborRowHolder(LinearLayout row, TextView tTitle, TextView tSub, TextView tRsrp) {
            this.row = row; this.tTitle = tTitle; this.tSub = tSub; this.tRsrp = tRsrp;
        }
    }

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

    public void attachScrollView(android.widget.ScrollView sv) {
        if (neighborVirtualList != null) neighborVirtualList.attachScrollView(sv);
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
            b.setOnClickListener(v -> {
                if (host != null) host.onSimSelected(si.subId);
            });
            simBar.addView(b);
        }
    }

    private LinearLayout buildView() {
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);

        simBar = new LinearLayout(ctx);
        simBar.setOrientation(LinearLayout.HORIZONTAL);
        simBar.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        simBar.setVisibility(View.GONE);
        container.addView(simBar);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, 0, 0, UiKit.dp(ctx, 8));
        String[] labels = {"主小区", "邻区", "切换", "频段"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = UiKit.chipButton(ctx, labels[i], i == 0);
            b.setOnClickListener(v -> selectSubTab(idx));
            subTabBtns.add(b);
            bar.addView(b);
        }
        hsv.addView(bar);
        container.addView(hsv);

        subTabPanels.add(buildServingPanel());
        subTabPanels.add(buildNeighborPanel());
        subTabPanels.add(buildHandoffPanel());
        subTabPanels.add(buildBandRefPanel());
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

        LinearLayout chartCard = UiKit.card(ctx);
        chartCard.addView(UiKit.cardTitle(ctx, "RSRP 趋势"));
        cellChart = new SignalChartView(ctx);
        cellChart.setRange(-140f, -50f, "dBm");
        cellChart.setMaxSeries(2);
        cellChart.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 155)));
        chartCard.addView(cellChart);
        ll.addView(chartCard);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "cell_serving", ll);
        order.register("serving", "主小区", card);
        order.register("nr_scg", "5G NR (SCG)", nrScgCard);
        order.register("trend", "RSRP 趋势", chartCard);
        order.applySavedOrder();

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
        neighborEmptyTv = new TextView(ctx);
        neighborEmptyTv.setText("暂无邻区数据");
        neighborEmptyTv.setTextColor(UiKit.TEXT_SUB);
        neighborEmptyTv.setTextSize(12f);
        neighborEmptyTv.setVisibility(View.GONE);
        listCard.addView(neighborEmptyTv);

        neighborListContainer = new LinearLayout(ctx);
        neighborListContainer.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(neighborListContainer);
        neighborVirtualList = new UiKit.VirtualListHelper<>(
                ctx, neighborListContainer, UiKit.dp(ctx, 44),
                new UiKit.VirtualListHelper.Adapter<Models.CellData, NeighborRowHolder>() {
                    @Override public NeighborRowHolder createHolder(ViewGroup parent) { return createNeighborRowHolder(); }
                    @Override public View getRootView(NeighborRowHolder h) { return h.row; }
                    @Override public void bindHolder(NeighborRowHolder h, Models.CellData n, int pos) { bindNeighborRow(h, n, pos); }
                    @Override public void unbindHolder(NeighborRowHolder h) { h.boundCell = null; }
                });
        ll.addView(listCard);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "cell_neighbors", ll);
        order.register("bar", "信号对比", barCard);
        order.register("list", "邻区列表", listCard);
        order.setOnOrderChanged(() -> { if (neighborVirtualList != null) neighborVirtualList.syncViewport(); });
        order.applySavedOrder();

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
        Button clearBtn = UiKit.chipButton(ctx, "清空", false);
        clearBtn.setOnClickListener(v -> {
            handoffEvents.clear();
            renderHandoffLog();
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
            {"LTE B1 / NR n1",   "FDD  DL 2110-2170MHz\nUL 1920-1980MHz"},
            {"LTE B3 / NR n3",   "FDD  DL 1805-1880MHz\nUL 1710-1785MHz"},
            {"LTE B5 / NR n5",   "FDD  DL 869-894MHz\nUL 824-849MHz"},
            {"LTE B8 / NR n8",   "FDD  DL 925-960MHz\nUL 880-915MHz"},
            {"LTE B28 / NR n28", "FDD  DL 758-803MHz\nUL 703-748MHz"},
            {"LTE B34",          "TDD  2010-2025MHz"},
            {"LTE B38 / B41",    "TDD  2570-2620MHz\n2496-2690MHz"},
            {"LTE B39 / B40",    "TDD  1880-1920MHz\n2300-2400MHz"},
            {"NR n41",           "TDD  2496-2690MHz"},
            {"NR n78",           "TDD  3300-3800MHz"},
            {"NR n77",           "TDD  3300-4200MHz"},
            {"NR n79",           "TDD  4400-5000MHz"},
            {"NR n257 / n258",   "TDD  26.5-29.5GHz\n24.25-27.5GHz"}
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
        String key = c.rat + " " + c.band + " PCI:" + c.pci + " CID:" + c.cellId;
        if (!lastCellKey.isEmpty() && !lastCellKey.equals(key)) {
            Models.CellEvent ev = new Models.CellEvent();
            handoffTmpDate.setTime(System.currentTimeMillis());
            ev.timeStr = handoffTimeFmt.format(handoffTmpDate);
            ev.type = "切换";
            ev.detail = lastCellKey + "\n-> " + key;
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
            case 3: break;
        }
    }

    private void renderServing() {
        Models.CellularSummary s = latestSummary;
        Models.CellData c = s.servingCell;

        if (s.overrideNetTypeStr != null && !s.overrideNetTypeStr.isEmpty()) {
            overrideBadgeTv.setVisibility(View.VISIBLE);
            overrideBadgeTv.setText(s.overrideNetTypeStr + (s.nrScgCell != null ? " · EN-DC 双连接" : ""));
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
            servingKv.set("运营商", s.operatorName, 0);
            servingKv.set("SIM", s.simOperator, 0);
            servingKv.set("制式", s.networkTypeStr, 0);
            servingKv.set("数据状态", s.dataStateStr, 0);
            servingKv.hideUnused("运营商", "SIM", "制式", "数据状态");
            nrScgCard.setVisibility(View.GONE);
            return;
        }

        String rsrpStr = isValidDbm(c.rsrp) ? c.rsrp + "dBm" : "--";
        String sinrStr = isValidSinr(c.sinr) ? c.sinr + "dB" : "--";
        kpiRsrp.update(rsrpStr, RFMath.rsrpColor(c.rsrp));
        kpiSinr.update(sinrStr, RFMath.sinrColor(c.sinr));
        kpiBand.update(c.band + " " + c.duplex, UiKit.ACCENT_CYAN);
        kpiPci.update(c.pci >= 0 ? String.valueOf(c.pci) : "--", UiKit.TEXT_PRIMARY);

        List<String> usedKeys = new ArrayList<>();
        putKv(servingKv, usedKeys, "运营商", s.operatorName + (s.isRoaming ? " [漫游]" : ""), 0);
        putKv(servingKv, usedKeys, "PLMN", c.plmn != null && !c.plmn.isEmpty() ? c.plmn : "--", 0);
        putKv(servingKv, usedKeys, "制式", c.rat + " (" + s.networkTypeStr + ")", 0);
        putKv(servingKv, usedKeys, "数据状态", s.dataStateStr, 0);
        putKv(servingKv, usedKeys, "频段", c.band + " (" + c.duplex + ")", 0);
        putKv(servingKv, usedKeys, "ARFCN", c.arfcn >= 0 ? String.valueOf(c.arfcn) : "--", 0);
        putKv(servingKv, usedKeys, "下行频率", c.dlFreqMHz > 0 ? String.format(Locale.US, "%.1fMHz", c.dlFreqMHz) : "--", 0);
        putKv(servingKv, usedKeys, "上行频率", c.ulFreqMHz > 0 ? String.format(Locale.US, "%.1fMHz", c.ulFreqMHz) : "--", 0);
        putKv(servingKv, usedKeys, "PCI", c.pci >= 0 ? String.valueOf(c.pci) : "--", 0);
        putKv(servingKv, usedKeys, "TAC", c.tac >= 0 ? String.valueOf(c.tac) : "--", 0);

        if ("5G NR".equals(c.rat)) {
            putKv(servingKv, usedKeys, "5G NCI", c.cellId >= 0 ? String.format(Locale.US, "%d\n0x%09X", c.cellId, c.cellId) : "--", UiKit.ACCENT_CYAN);
            if (c.cellId >= 0) {
                putKv(servingKv, usedKeys, "gNB (24/12)", ((c.cellId >> 12) & 0xFFFFFFL) + " / " + (c.cellId & 0xFFFL), 0);
                putKv(servingKv, usedKeys, "gNB (22/14)", ((c.cellId >> 14) & 0x3FFFFFL) + " / " + (c.cellId & 0x3FFFL), 0);
            }
        } else if ("4G LTE".equals(c.rat) && c.enbId >= 0) {
            putKv(servingKv, usedKeys, "Cell ID", String.valueOf(c.cellId), 0);
            putKv(servingKv, usedKeys, "eNB ID", String.valueOf(c.enbId), 0);
            putKv(servingKv, usedKeys, "扇区 ID", String.valueOf(c.sectorId), 0);
        } else {
            putKv(servingKv, usedKeys, "Cell ID", c.cellId >= 0 ? String.valueOf(c.cellId) : "--", 0);
        }

        String bwStr = c.bandwidthKhz > 0 ? String.format(Locale.US, "%.1fMHz", c.bandwidthKhz / 1000.0) : "--";
        if (s.caBandwidths != null && !s.caBandwidths.isEmpty()) bwStr = s.caBandwidths;
        putKv(servingKv, usedKeys, "带宽", bwStr, 0);
        putKv(servingKv, usedKeys, "RSRP", rsrpStr, RFMath.rsrpColor(c.rsrp));
        putKv(servingKv, usedKeys, "RSRQ", isValidRsrq(c.rsrq) ? c.rsrq + "dB" : "--", 0);
        putKv(servingKv, usedKeys, "SINR", sinrStr, RFMath.sinrColor(c.sinr));
        putKv(servingKv, usedKeys, "CQI", c.cqi != Integer.MAX_VALUE && c.cqi >= 0 ? String.valueOf(c.cqi) : "--", 0);
        putKv(servingKv, usedKeys, "TA", RFMath.formatTaDistance(c.rat, c.timingAdvance), 0);
        servingKv.hideUnused(usedKeys.toArray(new String[0]));

        if (s.nrScgCell != null) {
            Models.CellData n = s.nrScgCell;
            nrScgCard.setVisibility(View.VISIBLE);
            nrScgKv.set("频段", n.band + " (" + n.duplex + ")", 0xFFA855F7);
            nrScgKv.set("NR-ARFCN", n.arfcn >= 0 ? String.valueOf(n.arfcn) : "--", 0);
            nrScgKv.set("下行频率", n.dlFreqMHz > 0 ? String.format(Locale.US, "%.2fMHz", n.dlFreqMHz) : "--", 0);
            nrScgKv.set("PCI", n.pci >= 0 ? String.valueOf(n.pci) : "--", 0);
            nrScgKv.set("TAC", n.tac >= 0 ? String.valueOf(n.tac) : "--", 0);
            nrScgKv.set("5G NCI", n.cellId >= 0 ? String.format(Locale.US, "%d\n0x%09X", n.cellId, n.cellId) : "--", 0);
            nrScgKv.set("gNB (24/12)", n.cellId >= 0 ? (((n.cellId >> 12) & 0xFFFFFFL) + " / " + (n.cellId & 0xFFFL)) : "--", 0);
            nrScgKv.set("SS-RSRP", isValidDbm(n.rsrp) ? n.rsrp + "dBm" : "--", RFMath.rsrpColor(n.rsrp));
            nrScgKv.set("SS-RSRQ", isValidRsrq(n.rsrq) ? n.rsrq + "dB" : "--", 0);
            nrScgKv.set("SS-SINR", isValidSinr(n.sinr) ? n.sinr + "dB" : "--", RFMath.sinrColor(n.sinr));
            nrScgKv.set("CSI-RSRP", isValidDbm(n.csiRsrp) ? n.csiRsrp + "dBm" : "--", 0);
        } else {
            nrScgCard.setVisibility(View.GONE);
        }
    }

    private void putKv(UiKit.KvTableHelper kv, List<String> keys, String k, String v, int color) {
        kv.set(k, v, color);
        keys.add(k);
    }

    private void renderNeighbors() {
        Models.CellularSummary s = latestSummary;
        int srvArfcn = s.servingCell != null ? s.servingCell.arfcn : -1;
        int srvRsrp = s.servingCell != null ? s.servingCell.rsrp : Integer.MIN_VALUE;
        int nCnt = s.neighborCells.size();
        if (s.dataTimestampMs > 0L
                && s.dataTimestampMs == lastNeighborTs
                && nCnt == lastNeighborCount
                && srvArfcn == lastNeighborServingArfcn
                && srvRsrp == lastNeighborServingRsrp) {
            return;
        }
        lastNeighborTs = s.dataTimestampMs;
        lastNeighborCount = nCnt;
        lastNeighborServingArfcn = srvArfcn;
        lastNeighborServingRsrp = srvRsrp;

        cellBarView.update(s.servingCell, s.nrScgCell, s.neighborCells);

        currentServingArfcn = srvArfcn;
        neighborHeaderTv.setText("邻区 " + nCnt + " 个");
        neighborEmptyTv.setVisibility(nCnt == 0 ? View.VISIBLE : View.GONE);
        if (neighborVirtualList != null) {
            neighborVirtualList.setItems(s.neighborCells);
            neighborVirtualList.syncViewportAsync();
        }
    }

    private void bindNeighborRow(NeighborRowHolder h, Models.CellData n, int i) {
        String freqTag = (currentServingArfcn > 0 && n.arfcn > 0)
                ? (n.arfcn == currentServingArfcn ? "[同频]" : "[异频]")
                : "";
        h.boundCell = n;
        h.boundFreqTag = freqTag;
        h.row.setBackgroundColor((i % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
        h.tTitle.setText(String.format(Locale.US, "%s%s %s",
                freqTag.isEmpty() ? "" : freqTag + " ", n.rat, n.band));
        h.tSub.setText(String.format(Locale.US, "PCI %s · ARFCN %s",
                n.pci >= 0 ? String.valueOf(n.pci) : "--",
                n.arfcn >= 0 ? String.valueOf(n.arfcn) : "--"));
        h.tRsrp.setText(isValidDbm(n.rsrp) ? (n.rsrp + "dBm") : "--");
        h.tRsrp.setTextColor(RFMath.rsrpColor(n.rsrp));
    }

    private NeighborRowHolder createNeighborRowHolder() {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = UiKit.dp(ctx, 6);
        int pv = UiKit.dp(ctx, 5);
        row.setPadding(ph, pv, ph, pv);

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.5f));
        TextView tTitle = new TextView(ctx);
        tTitle.setTextColor(UiKit.TEXT_PRIMARY);
        tTitle.setTextSize(11.5f);
        tTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tTitle.setSingleLine(true);
        TextView tSub = new TextView(ctx);
        tSub.setTextColor(UiKit.TEXT_SUB);
        tSub.setTextSize(10f);
        tSub.setTypeface(Typeface.MONOSPACE);
        tSub.setSingleLine(true);
        left.addView(tTitle);
        left.addView(tSub);

        TextView tRsrp = new TextView(ctx);
        tRsrp.setTextSize(12f);
        tRsrp.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tRsrp.setGravity(Gravity.END);
        tRsrp.setSingleLine(true);
        tRsrp.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f));

        row.addView(left);
        row.addView(tRsrp);
        final NeighborRowHolder h = new NeighborRowHolder(row, tTitle, tSub, tRsrp);
        row.setOnClickListener(vw -> {
            Models.CellData n = h.boundCell;
            if (n == null) return;
            String freqTag = h.boundFreqTag;
            StringBuilder sb = new StringBuilder();
            sb.append("制式: ").append(n.rat).append(freqTag.isEmpty() ? "" : " " + freqTag).append('\n');
            sb.append("频段: ").append(n.band).append(" (").append(n.duplex).append(")\n");
            sb.append("ARFCN: ").append(n.arfcn >= 0 ? n.arfcn : "--").append('\n');
            sb.append("下行频率: ").append(n.dlFreqMHz > 0 ? String.format(Locale.US, "%.2fMHz", n.dlFreqMHz) : "--").append('\n');
            sb.append("PCI: ").append(n.pci >= 0 ? n.pci : "--").append('\n');
            sb.append("TAC: ").append(n.tac >= 0 ? n.tac : "--").append('\n');
            sb.append("Cell ID: ").append(n.cellId >= 0 ? n.cellId : "--").append('\n');
            sb.append("RSRP: ").append(isValidDbm(n.rsrp) ? n.rsrp + "dBm" : "--").append('\n');
            sb.append("RSRQ: ").append(isValidRsrq(n.rsrq) ? n.rsrq + "dB" : "--").append('\n');
            sb.append("SINR: ").append(isValidSinr(n.sinr) ? n.sinr + "dB" : "--");
            UiKit.showDetailDialog(ctx, "邻区详情", sb.toString());
        });
        return h;
    }

    private void renderHandoffLog() {
        handoffContainer.removeAllViews();
        if (handoffEvents.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText("暂无切换记录");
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
