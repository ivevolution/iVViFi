package com.ivvifi.analyzer;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Tab 0 (WiFi): Unified "概览" (Connection + Signal Trend + Spectrum/Channel + Dense AP Table),
 * "热力图", and "漫游".
 * Compact tabular AP layout with RSSI and SSID-grouped sorting.
 */
public class WifiPageController {

    public interface Host {
        void onRequestPickFloorplan();
        void onTriggerWifiScan();
    }

    private final Context ctx;
    private final Host host;
    private final LinearLayout root;

    private int activeSubTab = 0;
    private final List<Button> subTabBtns = new ArrayList<>();
    private final List<View> subTabPanels = new ArrayList<>();

    // Sub 0: 概览 (主要参数 -> 信号趋势 -> 信道 -> AP列表)
    private UiKit.KvTableHelper connKv;
    private Button scanIntervalBtn;
    private SignalChartView wifiChart;
    private Button trackApBtn;
    private final LinkedHashSet<String> trackedBssids = new LinkedHashSet<>();

    private WifiSpectrumView spectrumView;
    private LinearLayout sub5gRow;
    private boolean specShow24 = true, specShow56 = true;
    private Button btnSpec24, btnSpec56;
    private final List<Button> sub5gBtns = new ArrayList<>();
    private TextView channelRecSummaryTv;
    private Button channelRatingToggleBtn;
    private LinearLayout channelRatingContainer;
    private boolean showFullChannelRating = false;

    // AP Table controls: 0=信号, 1=SSID, 2=AP (strongest per SSID)
    private int apSortMode = 0;
    private boolean showVendorInApList = false;
    private boolean listShow24 = true, listShow56 = true;
    private Button btnSortRssi, btnSortSsid, btnSortAp;
    private Button btnList24, btnList56;
    private TextView apHdrCol1Tv;
    private TextView apSummaryTv;
    private LinearLayout apListContainer;
    private TextView apEmptyTv;
    private UiKit.VirtualListHelper<Models.WifiApInfo, ApRowHolder> apVirtualList;
    private List<Models.WifiApInfo> currentOrderedAps = Collections.emptyList();

    private static final class ApRowHolder {
        final LinearLayout wrapper;
        final View sep;
        final LinearLayout row;
        final TextView tSsid, tBssid, tCh, tBw, tFreq, tBand, tRssi, tSec, tMeta;
        Models.WifiApInfo boundAp;

        ApRowHolder(LinearLayout wrapper, View sep, LinearLayout row,
                    TextView tSsid, TextView tBssid, TextView tCh, TextView tBw,
                    TextView tFreq, TextView tBand, TextView tRssi, TextView tSec, TextView tMeta) {
            this.wrapper = wrapper; this.sep = sep; this.row = row;
            this.tSsid = tSsid; this.tBssid = tBssid; this.tCh = tCh; this.tBw = tBw;
            this.tFreq = tFreq; this.tBand = tBand; this.tRssi = tRssi; this.tSec = tSec; this.tMeta = tMeta;
        }
    }

    // Sub 1: 热力图
    private WifiHeatmapView heatmapView;
    private TextView heatmapStatusTv;

    // Sub 2: 漫游
    private LinearLayout roamContainer;
    private final List<Models.WifiRoamEvent> roamEvents = new ArrayList<>();
    private String lastConnectedBssid = "";
    private String lastConnectedSsid = "";
    private int lastConnectedChannel = 0;
    private int lastConnectedRssi = -100;

    // Latest data cache
    private Models.WifiConnectionInfo latestConn = new Models.WifiConnectionInfo();
    private List<Models.WifiApInfo> latestAps = new ArrayList<>();

    public WifiPageController(Context ctx, Host host) {
        this.ctx = ctx;
        this.host = host;
        this.root = buildView();
    }

    public View getView() {
        return root;
    }

    public void attachScrollView(android.widget.ScrollView sv) {
        if (apVirtualList != null) apVirtualList.attachScrollView(sv);
    }

    public void shutdown() {
        if (heatmapView != null) heatmapView.shutdown();
    }

    private LinearLayout buildView() {
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, 0, 0, UiKit.dp(ctx, 8));
        String[] labels = {"概览", "热力图", "漫游"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = UiKit.chipButton(ctx, labels[i], i == 0);
            b.setOnClickListener(v -> selectSubTab(idx));
            subTabBtns.add(b);
            bar.addView(b);
        }
        hsv.addView(bar);
        container.addView(hsv);

        subTabPanels.add(buildUnifiedOverviewPanel());
        subTabPanels.add(buildHeatmapPanel());
        subTabPanels.add(buildRoamPanel());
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

    private View buildUnifiedOverviewPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        // 1. 主要参数
        LinearLayout connCard = UiKit.card(ctx);
        LinearLayout hdrRow = new LinearLayout(ctx);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UiKit.cardTitle(ctx, "连接信息");
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        scanIntervalBtn = UiKit.chipButton(ctx, "", false);
        scanIntervalBtn.setTextColor(UiKit.ACCENT_CYAN);
        scanIntervalBtn.setOnClickListener(v -> showScanIntervalDialog());
        updateScanIntervalButton();
        Button scanBtn = UiKit.chipButton(ctx, "扫描", false);
        scanBtn.setOnClickListener(v -> { if (host != null) host.onTriggerWifiScan(); });
        hdrRow.addView(title);
        hdrRow.addView(scanIntervalBtn);
        hdrRow.addView(scanBtn);
        connCard.addView(hdrRow);

        LinearLayout connTable = new LinearLayout(ctx);
        connTable.setOrientation(LinearLayout.VERTICAL);
        connCard.addView(connTable);
        connKv = new UiKit.KvTableHelper(ctx, connTable);
        ll.addView(connCard);

        // 2. 信号趋势
        LinearLayout chartCard = UiKit.card(ctx);
        LinearLayout chartHdr = new LinearLayout(ctx);
        chartHdr.setOrientation(LinearLayout.HORIZONTAL);
        chartHdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView chartTitle = UiKit.cardTitle(ctx, "信号趋势");
        chartTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        trackApBtn = UiKit.chipButton(ctx, "跟踪AP", false);
        trackApBtn.setOnClickListener(v -> showTrackApDialog());
        chartHdr.addView(chartTitle);
        chartHdr.addView(trackApBtn);
        chartCard.addView(chartHdr);
        wifiChart = new SignalChartView(ctx);
        wifiChart.setRange(-100f, -30f, "dBm");
        wifiChart.setMaxSeries(6);
        wifiChart.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 165)));
        chartCard.addView(wifiChart);
        ll.addView(chartCard);

        // 3. 信道 (Spectrum + compact channel rating)
        LinearLayout specCard = UiKit.card(ctx);
        LinearLayout specHdr = new LinearLayout(ctx);
        specHdr.setOrientation(LinearLayout.HORIZONTAL);
        specHdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView specTitle = UiKit.cardTitle(ctx, "信道");
        specTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        channelRatingToggleBtn = UiKit.chipButton(ctx, "信道评分", false);
        channelRatingToggleBtn.setOnClickListener(v -> {
            showFullChannelRating = !showFullChannelRating;
            channelRatingContainer.setVisibility(showFullChannelRating ? View.VISIBLE : View.GONE);
            channelRatingToggleBtn.setTextColor(showFullChannelRating ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
            channelRatingToggleBtn.setBackground(UiKit.roundedBg(ctx,
                    showFullChannelRating ? UiKit.ACCENT_CYAN : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
            if (showFullChannelRating) renderChannelRating();
        });
        specHdr.addView(specTitle);
        specHdr.addView(channelRatingToggleBtn);
        specCard.addView(specHdr);

        LinearLayout bandRow = new LinearLayout(ctx);
        bandRow.setOrientation(LinearLayout.HORIZONTAL);
        bandRow.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        btnSpec24 = UiKit.chipButton(ctx, "2.4G", true);
        btnSpec56 = UiKit.chipButton(ctx, "5G", true);
        btnSpec24.setOnClickListener(v -> {
            if (specShow24 && !specShow56) { specShow24 = false; specShow56 = true; }
            else { specShow24 = !specShow24; }
            applySpectrumBandFilter();
        });
        btnSpec56.setOnClickListener(v -> {
            if (specShow56 && !specShow24) { specShow56 = false; specShow24 = true; }
            else { specShow56 = !specShow56; }
            applySpectrumBandFilter();
        });
        bandRow.addView(btnSpec24);
        bandRow.addView(btnSpec56);
        specCard.addView(bandRow);

        sub5gRow = new LinearLayout(ctx);
        sub5gRow.setOrientation(LinearLayout.HORIZONTAL);
        sub5gRow.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        sub5gRow.setVisibility(View.GONE);
        String[] sub5Labels = {"全5G", "UNII-1~2", "DFS", "UNII-3"};
        for (int i = 0; i < sub5Labels.length; i++) {
            final int sbIdx = i;
            Button b = UiKit.chipButton(ctx, sub5Labels[i], i == 0);
            b.setOnClickListener(v -> {
                spectrumView.setSubBand5G(sbIdx);
                updateSub5Buttons(sbIdx);
            });
            sub5gBtns.add(b);
            sub5gRow.addView(b);
        }
        specCard.addView(sub5gRow);

        spectrumView = new WifiSpectrumView(ctx);
        spectrumView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 195)));
        specCard.addView(spectrumView);

        channelRecSummaryTv = new TextView(ctx);
        channelRecSummaryTv.setTextColor(UiKit.TEXT_SUB);
        channelRecSummaryTv.setTextSize(10.5f);
        channelRecSummaryTv.setTypeface(Typeface.MONOSPACE);
        channelRecSummaryTv.setPadding(0, UiKit.dp(ctx, 5), 0, 0);
        specCard.addView(channelRecSummaryTv);

        channelRatingContainer = new LinearLayout(ctx);
        channelRatingContainer.setOrientation(LinearLayout.VERTICAL);
        channelRatingContainer.setPadding(0, UiKit.dp(ctx, 6), 0, 0);
        channelRatingContainer.setVisibility(View.GONE);
        specCard.addView(channelRatingContainer);
        ll.addView(specCard);

        // 4. 列表
        LinearLayout listCard = UiKit.card(ctx);
        LinearLayout listHdr = new LinearLayout(ctx);
        listHdr.setOrientation(LinearLayout.HORIZONTAL);
        listHdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView listTitle = UiKit.cardTitle(ctx, "AP 列表");
        listTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        apSummaryTv = new TextView(ctx);
        apSummaryTv.setTextColor(UiKit.TEXT_SUB);
        apSummaryTv.setTextSize(10.5f);
        apSummaryTv.setTypeface(Typeface.MONOSPACE);
        listHdr.addView(listTitle);
        listHdr.addView(apSummaryTv);
        listCard.addView(listHdr);

        LinearLayout ctrlBar = new LinearLayout(ctx);
        ctrlBar.setOrientation(LinearLayout.HORIZONTAL);
        ctrlBar.setGravity(Gravity.CENTER_VERTICAL);
        ctrlBar.setPadding(0, 0, 0, UiKit.dp(ctx, 6));

        HorizontalScrollView ctrlHsv = new HorizontalScrollView(ctx);
        ctrlHsv.setHorizontalScrollBarEnabled(false);
        ctrlHsv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout ctrlRow = new LinearLayout(ctx);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);

        btnSortRssi = UiKit.chipButton(ctx, "信号", true);
        btnSortSsid = UiKit.chipButton(ctx, "SSID", false);
        btnSortAp = UiKit.chipButton(ctx, "AP", false);
        btnSortRssi.setOnClickListener(v -> onSortChipClicked(0));
        btnSortSsid.setOnClickListener(v -> onSortChipClicked(1));
        btnSortAp.setOnClickListener(v -> onSortChipClicked(2));
        ctrlRow.addView(btnSortRssi);
        ctrlRow.addView(btnSortSsid);
        ctrlRow.addView(btnSortAp);

        btnList24 = UiKit.chipButton(ctx, "2.4G", true);
        btnList56 = UiKit.chipButton(ctx, "5G", true);
        btnList24.setOnClickListener(v -> {
            if (listShow24 && !listShow56) { listShow24 = false; listShow56 = true; }
            else { listShow24 = !listShow24; }
            updateListBandButtons();
            renderApList();
        });
        btnList56.setOnClickListener(v -> {
            if (listShow56 && !listShow24) { listShow56 = false; listShow24 = true; }
            else { listShow56 = !listShow56; }
            updateListBandButtons();
            renderApList();
        });
        ctrlRow.addView(btnList24);
        ctrlRow.addView(btnList56);
        updateListBandButtons();
        ctrlHsv.addView(ctrlRow);
        ctrlBar.addView(ctrlHsv);

        Button btnListDetail = UiKit.chipButton(ctx, "详细", false);
        btnListDetail.setTextColor(UiKit.ACCENT_CYAN);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.setMargins(UiKit.dp(ctx, 4), 0, 0, 0);
        btnListDetail.setLayoutParams(dLp);
        btnListDetail.setOnClickListener(v -> openDetailedApPage());
        ctrlBar.addView(btnListDetail);
        listCard.addView(ctrlBar);

        // AP table header
        listCard.addView(buildApTableHeader());

        apEmptyTv = new TextView(ctx);
        apEmptyTv.setText("未发现热点（需开启定位权限）");
        apEmptyTv.setTextColor(UiKit.TEXT_SUB);
        apEmptyTv.setTextSize(11.5f);
        apEmptyTv.setPadding(0, UiKit.dp(ctx, 8), 0, 0);
        apEmptyTv.setVisibility(View.GONE);
        listCard.addView(apEmptyTv);

        apListContainer = new LinearLayout(ctx);
        apListContainer.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(apListContainer);
        apVirtualList = new UiKit.VirtualListHelper<>(
                ctx, apListContainer, UiKit.dp(ctx, 44),
                new UiKit.VirtualListHelper.Adapter<Models.WifiApInfo, ApRowHolder>() {
                    @Override public ApRowHolder createHolder(ViewGroup parent) { return createApRowHolder(); }
                    @Override public View getRootView(ApRowHolder h) { return h.wrapper; }
                    @Override public void bindHolder(ApRowHolder h, Models.WifiApInfo ap, int pos) {
                        boolean showSep = (apSortMode == 1 && pos > 0 && pos < currentOrderedAps.size()
                                && !TextUtils.equals(currentOrderedAps.get(pos - 1).ssid, ap.ssid));
                        bindApRow(h, ap, pos, showSep);
                    }
                    @Override public void unbindHolder(ApRowHolder h) { h.boundAp = null; }
                });
        ll.addView(listCard);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "wifi_overview", ll);
        order.register("conn", "连接信息", connCard);
        order.register("trend", "信号趋势", chartCard);
        order.register("spec", "信道", specCard);
        order.register("list", "AP 列表", listCard);
        order.setOnOrderChanged(() -> { if (apVirtualList != null) apVirtualList.syncViewport(); });
        order.applySavedOrder();

        return ll;
    }

    private LinearLayout buildApTableHeader() {
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setBackgroundColor(UiKit.BG_ELEVATED);
        int p = UiKit.dp(ctx, 5);
        hdr.setPadding(p, p, p, p);
        apHdrCol1Tv = tableCell("SSID / BSSID", 2.15f, Gravity.START, UiKit.TEXT_SUB, 10f, true);
        hdr.addView(apHdrCol1Tv);
        hdr.addView(tableCell("信道", 0.65f, Gravity.CENTER, UiKit.TEXT_SUB, 10f, true));
        hdr.addView(tableCell("频率", 0.85f, Gravity.CENTER, UiKit.TEXT_SUB, 10f, true));
        hdr.addView(tableCell("RSSI", 0.65f, Gravity.END, UiKit.TEXT_SUB, 10f, true));
        hdr.addView(tableCell("协议", 1.1f, Gravity.END, UiKit.TEXT_SUB, 10f, true));
        return hdr;
    }

    private TextView tableCell(String txt, float weight, int gravity, int color, float sp, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextColor(color);
        tv.setTextSize(sp);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        tv.setGravity(gravity);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return tv;
    }

    private void styleToggleBtn(Button b, boolean active, int activeColor) {
        if (b == null) return;
        b.setTextColor(active ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
        b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        b.setBackground(UiKit.roundedBg(ctx, active ? activeColor : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
    }

    private void applySpectrumBandFilter() {
        String band = (specShow24 && specShow56) ? WifiSpectrumView.BAND_ALL : (specShow24 ? "2.4G" : "5G");
        spectrumView.setBand(band);
        styleToggleBtn(btnSpec24, specShow24, UiKit.ACCENT_CYAN);
        styleToggleBtn(btnSpec56, specShow56, UiKit.ACCENT_CYAN);
        sub5gRow.setVisibility((!specShow24 && specShow56) ? View.VISIBLE : View.GONE);
        renderChannelRatingSummary();
        if (showFullChannelRating) renderChannelRating();
    }

    private void updateSub5Buttons(int activeIdx) {
        for (int i = 0; i < sub5gBtns.size(); i++) {
            styleToggleBtn(sub5gBtns.get(i), i == activeIdx, UiKit.ACCENT_CYAN);
        }
    }

    private void onSortChipClicked(int mode) {
        if (apSortMode == mode) {
            showVendorInApList = !showVendorInApList;
            if (apHdrCol1Tv != null) {
                apHdrCol1Tv.setText(showVendorInApList ? "SSID / 厂商" : "SSID / BSSID");
            }
        } else {
            apSortMode = mode;
        }
        updateSortButtons();
        renderApList();
    }

    private void updateSortButtons() {
        styleToggleBtn(btnSortRssi, apSortMode == 0, UiKit.ACCENT_CYAN);
        styleToggleBtn(btnSortSsid, apSortMode == 1, UiKit.ACCENT_CYAN);
        styleToggleBtn(btnSortAp, apSortMode == 2, UiKit.ACCENT_CYAN);
    }

    private void updateListBandButtons() {
        styleToggleBtn(btnList24, listShow24, UiKit.ACCENT_GREEN);
        styleToggleBtn(btnList56, listShow56, UiKit.ACCENT_GREEN);
    }

    private View buildHeatmapPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = UiKit.card(ctx);
        card.addView(UiKit.cardTitle(ctx, "室内热力图"));

        HorizontalScrollView btnScroll = new HorizontalScrollView(ctx);
        btnScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, 0, 0, UiKit.dp(ctx, 8));

        Button pickBtn = UiKit.chipButton(ctx, "底图", false);
        pickBtn.setOnClickListener(v -> { if (host != null) host.onRequestPickFloorplan(); });
        Button targetBtn = UiKit.chipButton(ctx, "目标AP", false);
        targetBtn.setOnClickListener(v -> showTargetApChooser());
        Button undoBtn = UiKit.chipButton(ctx, "撤销", false);
        undoBtn.setOnClickListener(v -> { heatmapView.undoLastSample(); updateHeatmapStatus(); });
        Button resetZoomBtn = UiKit.chipButton(ctx, "复位", false);
        resetZoomBtn.setOnClickListener(v -> heatmapView.resetZoom());
        Button clearBtn = UiKit.chipButton(ctx, "清采样", false);
        clearBtn.setOnClickListener(v -> { heatmapView.clearSamples(); updateHeatmapStatus(); });
        Button clearFpBtn = UiKit.chipButton(ctx, "清底图", false);
        clearFpBtn.setOnClickListener(v -> { heatmapView.clearFloorplan(); Toast.makeText(ctx, "已清除底图", Toast.LENGTH_SHORT).show(); });

        btnRow.addView(pickBtn);
        btnRow.addView(targetBtn);
        btnRow.addView(undoBtn);
        btnRow.addView(resetZoomBtn);
        btnRow.addView(clearBtn);
        btnRow.addView(clearFpBtn);
        btnScroll.addView(btnRow);
        card.addView(btnScroll);

        heatmapView = new WifiHeatmapView(ctx);
        heatmapView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 320)));
        heatmapView.setOnSampleTapListener(this::recordHeatmapSample);
        card.addView(heatmapView);

        heatmapStatusTv = new TextView(ctx);
        heatmapStatusTv.setTextColor(UiKit.TEXT_SUB);
        heatmapStatusTv.setTextSize(10.5f);
        heatmapStatusTv.setPadding(0, UiKit.dp(ctx, 6), 0, 0);
        card.addView(heatmapStatusTv);
        updateHeatmapStatus();

        ll.addView(card);
        return ll;
    }

    private void recordHeatmapSample(float normX, float normY) {
        Models.HeatmapSample s = new Models.HeatmapSample();
        s.normX = normX;
        s.normY = normY;
        if (latestConn != null && latestConn.connected) {
            s.rssiDbm = latestConn.rssiDbm;
            s.ssid = latestConn.ssid;
            s.bssid = latestConn.bssid;
            s.channel = latestConn.channel;
        } else if (!latestAps.isEmpty()) {
            Models.WifiApInfo top = latestAps.get(0);
            s.rssiDbm = top.rssiDbm;
            s.ssid = top.ssid;
            s.bssid = top.bssid;
            s.channel = top.channel;
        } else {
            s.rssiDbm = -95;
            s.ssid = "未连接";
        }
        for (Models.WifiApInfo ap : latestAps) {
            if (ap.bssid != null && !ap.bssid.isEmpty()) {
                s.allApRssi.put(ap.bssid.toUpperCase(Locale.US), ap.rssiDbm);
            }
        }
        heatmapView.addSample(s);
        updateHeatmapStatus();
        Toast.makeText(ctx, s.ssid + " " + s.rssiDbm + "dBm", Toast.LENGTH_SHORT).show();
    }

    private void showTargetApChooser() {
        Map<String, String> choices = heatmapView.getAvailableTargetAps();
        for (Models.WifiApInfo ap : latestAps) {
            if (ap.bssid != null && !ap.bssid.isEmpty()) {
                choices.put(ap.bssid.toUpperCase(Locale.US),
                        ap.ssid + " (CH" + ap.channel + " " + ap.bssid + ")");
            }
        }
        final List<String> keys = new ArrayList<>(choices.keySet());
        final String[] labels = choices.values().toArray(new String[0]);
        new AlertDialog.Builder(ctx)
                .setTitle("选择目标 AP")
                .setItems(labels, (d, which) -> {
                    heatmapView.setTargetAp(keys.get(which), labels[which]);
                    updateHeatmapStatus();
                })
                .show();
    }

    private void updateHeatmapStatus() {
        if (heatmapStatusTv != null && heatmapView != null) {
            heatmapStatusTv.setText("采样点: " + heatmapView.getSampleCount() + " · 轻触打点，双指缩放");
        }
    }

    public void loadFloorplanFromUri(Uri uri) {
        if (uri == null) return;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            try (InputStream is1 = ctx.getContentResolver().openInputStream(uri)) {
                if (is1 == null) return;
                BitmapFactory.decodeStream(is1, null, opts);
            }
            int origW = opts.outWidth, origH = opts.outHeight;
            if (origW <= 0 || origH <= 0) {
                Toast.makeText(ctx, "无法解析图片", Toast.LENGTH_SHORT).show();
                return;
            }
            int inSampleSize = 1;
            while ((origW / inSampleSize) > 2048 || (origH / inSampleSize) > 2048) inSampleSize *= 2;
            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = inSampleSize;
            decodeOpts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp;
            try (InputStream is2 = ctx.getContentResolver().openInputStream(uri)) {
                if (is2 == null) return;
                bmp = BitmapFactory.decodeStream(is2, null, decodeOpts);
            }
            if (bmp != null) {
                heatmapView.setFloorplanBitmap(bmp, true);
                Toast.makeText(ctx, "底图已加载 (" + bmp.getWidth() + "×" + bmp.getHeight() + ")", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            DiagLog.warn("Heatmap", "解码户型图失败", t);
            Toast.makeText(ctx, "加载失败", Toast.LENGTH_SHORT).show();
        }
    }

    private View buildRoamPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = UiKit.card(ctx);
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UiKit.cardTitle(ctx, "漫游记录");
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button clearBtn = UiKit.chipButton(ctx, "清空", false);
        clearBtn.setOnClickListener(v -> { roamEvents.clear(); renderRoamLog(); });
        hdr.addView(title);
        hdr.addView(clearBtn);
        card.addView(hdr);

        roamContainer = new LinearLayout(ctx);
        roamContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(roamContainer);
        ll.addView(card);
        return ll;
    }

    public void onDataUpdated(Models.WifiConnectionInfo conn, List<Models.WifiApInfo> aps, boolean isVisible) {
        this.latestConn = conn != null ? conn : new Models.WifiConnectionInfo();
        this.latestAps = aps != null ? aps : new ArrayList<Models.WifiApInfo>();

        detectRoaming(this.latestConn);

        feedSignalTrendChart(System.currentTimeMillis());

        if (isVisible) {
            renderCurrentSubTab();
        }
    }

    private void detectRoaming(Models.WifiConnectionInfo c) {
        if (!c.connected || c.bssid == null || "--".equals(c.bssid)) return;
        if (!lastConnectedBssid.isEmpty()) {
            boolean bssidChanged = !lastConnectedBssid.equalsIgnoreCase(c.bssid);
            boolean chChanged = lastConnectedChannel > 0 && c.channel > 0 && lastConnectedChannel != c.channel;
            if (bssidChanged || chChanged) {
                Models.WifiRoamEvent ev = new Models.WifiRoamEvent();
                ev.timeStr = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
                if (bssidChanged && lastConnectedSsid.equals(c.ssid)) {
                    ev.type = "漫游";
                    ev.detail = c.ssid + "  " + lastConnectedBssid + "(CH" + lastConnectedChannel + ") -> "
                            + c.bssid + "(CH" + c.channel + ")";
                } else if (bssidChanged) {
                    ev.type = "切换";
                    ev.detail = lastConnectedSsid + " -> " + c.ssid + " (CH" + c.channel + ")";
                } else {
                    ev.type = "信道";
                    ev.detail = c.ssid + "  CH" + lastConnectedChannel + " -> CH" + c.channel;
                }
                ev.rssiBefore = lastConnectedRssi;
                ev.rssiAfter = c.rssiDbm;
                roamEvents.add(0, ev);
                if (roamEvents.size() > 60) roamEvents.remove(roamEvents.size() - 1);
            }
        }
        lastConnectedBssid = c.bssid;
        lastConnectedSsid = c.ssid;
        lastConnectedChannel = c.channel;
        lastConnectedRssi = c.rssiDbm;
    }

    public void renderCurrentSubTab() {
        switch (activeSubTab) {
            case 0:
                updateScanIntervalButton();
                renderConnectionInfo();
                spectrumView.setAps(latestAps);
                renderChannelRatingSummary();
                if (showFullChannelRating) renderChannelRating();
                renderApList();
                if (apVirtualList != null) apVirtualList.syncViewportAsync();
                break;
            case 1:
                updateHeatmapStatus();
                break;
            case 2:
                renderRoamLog();
                break;
        }
    }

    private void updateScanIntervalButton() {
        if (scanIntervalBtn == null) return;
        int sec = ApLiveStore.getScanIntervalSec(ctx);
        scanIntervalBtn.setText("间隔 " + ApLiveStore.formatScanIntervalShort(sec));
    }

    private void showScanIntervalDialog() {
        final int[] opts = ApLiveStore.SCAN_INTERVAL_OPTIONS;
        String[] labels = new String[opts.length];
        int cur = ApLiveStore.getScanIntervalSec(ctx);
        int checked = 3;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i] == ApLiveStore.DEFAULT_SCAN_INTERVAL_SEC
                    ? (ApLiveStore.formatScanIntervalLabel(opts[i]) + "（默认）")
                    : ApLiveStore.formatScanIntervalLabel(opts[i]);
            if (opts[i] == cur) checked = i;
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Wi-Fi 自动扫描间隔")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    int sec = opts[which];
                    ApLiveStore.setScanIntervalSec(ctx, sec);
                    updateScanIntervalButton();
                    d.dismiss();
                    if (sec > 0 && sec < 30) {
                        Toast.makeText(ctx, "已设为 " + sec + "秒（高频扫描需在开发者选项关闭 WLAN 扫描限制）",
                                Toast.LENGTH_LONG).show();
                    } else if (sec == 30) {
                        Toast.makeText(ctx, "已设为 30秒", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(ctx, "已设为仅手动扫描", Toast.LENGTH_SHORT).show();
                    }
                    if (sec > 0 && !ApLiveStore.isPaused() && host != null) {
                        host.onTriggerWifiScan();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void renderConnectionInfo() {
        Models.WifiConnectionInfo c = latestConn;
        if (!c.connected) {
            connKv.set("状态", "未连接", RFMath.COLOR_MUTED);
            connKv.set("周围 AP", String.valueOf(latestAps.size()), UiKit.TEXT_PRIMARY);
            connKv.hideUnused("状态", "周围 AP");
            return;
        }
        int coCh = countCoChannelAps(c.channel, c.band, c.bssid);
        String vendorPart = (c.vendor == null || c.vendor.isEmpty()) ? "" : " · " + c.vendor;
        connKv.set("SSID", c.ssid, UiKit.ACCENT_CYAN);
        connKv.set("BSSID", c.bssid + vendorPart, 0);
        connKv.set("信号", c.rssiDbm + "dBm (" + RFMath.wifiSignalQualityPercent(c.rssiDbm) + "%)",
                RFMath.wifiRssiColor(c.rssiDbm));
        connKv.set("信道", c.channel + " · " + c.band + " (" + c.frequencyMHz + "MHz)", 0);
        connKv.set("频宽", c.channelWidthMHz + "MHz", 0);
        connKv.set("速率 (TX/RX)", c.txLinkSpeedMbps + " / " + c.rxLinkSpeedMbps + "Mbps", UiKit.ACCENT_GREEN);
        connKv.set("标准", c.standard, 0);
        connKv.set("加密", c.security, 0);
        connKv.set("同频干扰", coCh + " 个", coCh <= 2 ? RFMath.COLOR_EXCELLENT : RFMath.COLOR_POOR);
        String qbssStr = (c.channelUtilPct >= 0 || c.stationCount >= 0)
                ? String.format(Locale.US, "利用率 %d%% · 终端 %d", Math.max(0, c.channelUtilPct), Math.max(0, c.stationCount))
                : "未广播";
        int qbssCol = c.channelUtilPct > 75 ? RFMath.COLOR_POOR
                : (c.channelUtilPct > 50 ? RFMath.COLOR_FAIR : (c.channelUtilPct >= 0 ? RFMath.COLOR_EXCELLENT : UiKit.TEXT_SUB));
        connKv.set("QBSS 负载", qbssStr, qbssCol);
        connKv.set("IP", c.ipv4, 0);
        connKv.set("网关", c.gateway, 0);
        connKv.set("DNS", c.dns, 0);
        connKv.hideUnused("SSID", "BSSID", "信号", "信道", "频宽", "速率 (TX/RX)", "标准", "加密", "同频干扰", "QBSS 负载", "IP", "网关", "DNS");
    }

    private int countCoChannelAps(int channel, String band, String excludeBssid) {
        int co = 0;
        for (Models.WifiApInfo ap : latestAps) {
            if (ap.channel == channel && band != null && band.equals(ap.band)
                    && (excludeBssid == null || !excludeBssid.equalsIgnoreCase(ap.bssid))
                    && ap.rssiDbm >= -85) {
                co++;
            }
        }
        return co;
    }

    private void renderChannelRatingSummary() {
        if (channelRecSummaryTv == null) return;
        String b = spectrumView.getBand();
        if (WifiSpectrumView.BAND_ALL.equals(b)) {
            String r24 = topRecommendedChannel("2.4G");
            String r5 = topRecommendedChannel("5G");
            String r6 = topRecommendedChannel("6G");
            channelRecSummaryTv.setText("推荐信道  2.4G:" + r24 + "  5G:" + r5 + "  6G:" + r6);
        } else {
            channelRecSummaryTv.setText("推荐信道 (" + b + "): " + topRecommendedChannel(b));
        }
    }

    private String topRecommendedChannel(String band) {
        List<RFMath.ChannelRating> list = RFMath.evaluateChannels(latestAps, band);
        int bestCh = -1, bestStars = -1, bestCo = 999;
        for (RFMath.ChannelRating r : list) {
            if (r.stars > bestStars || (r.stars == bestStars && r.coChannelAps < bestCo)) {
                bestStars = r.stars;
                bestCo = r.coChannelAps;
                bestCh = r.channel;
            }
        }
        return bestCh > 0 ? "CH" + bestCh : "--";
    }

    private void renderChannelRating() {
        channelRatingContainer.removeAllViews();
        String band = spectrumView.getBand();
        if (WifiSpectrumView.BAND_ALL.equals(band)) band = "2.4G";
        List<RFMath.ChannelRating> list = RFMath.evaluateChannels(latestAps, band);
        for (RFMath.ChannelRating r : list) {
            StringBuilder stars = new StringBuilder();
            for (int i = 0; i < 5; i++) stars.append(i < r.stars ? "★" : "☆");
            String dfsTag = r.dfs ? " DFS" : "";
            String key = "CH" + r.channel + " (" + r.freqMHz + "M)" + dfsTag;
            String val = stars + "  同" + r.coChannelAps + " 邻" + r.adjChannelAps;
            int col = r.recommended ? RFMath.COLOR_EXCELLENT
                    : (r.stars >= 4 ? UiKit.ACCENT_CYAN : (r.stars == 3 ? RFMath.COLOR_FAIR : RFMath.COLOR_POOR));
            channelRatingContainer.addView(UiKit.kvRow(ctx, key, val, col));
        }
    }

    private void renderApList() {
        if (latestAps.isEmpty()) {
            apSummaryTv.setText("0");
            apEmptyTv.setVisibility(View.VISIBLE);
            currentOrderedAps = Collections.emptyList();
            if (apVirtualList != null) apVirtualList.setItems(currentOrderedAps);
            return;
        }

        int c24 = 0, c5 = 0, c6 = 0;
        List<Models.WifiApInfo> filtered = new ArrayList<>();
        for (Models.WifiApInfo ap : latestAps) {
            if ("2.4G".equals(ap.band)) c24++;
            else if ("5G".equals(ap.band)) c5++;
            else if ("6G".equals(ap.band)) c6++;
            boolean is24 = "2.4G".equals(ap.band);
            boolean is56 = "5G".equals(ap.band) || "6G".equals(ap.band);
            if ((is24 && listShow24) || (is56 && listShow56)) {
                filtered.add(ap);
            }
        }
        apSummaryTv.setText(String.format(Locale.US, "%d (2.4:%d 5/6:%d)", filtered.size(), c24, c5 + c6));

        List<Models.WifiApInfo> ordered = sortAps(filtered, apSortMode);
        currentOrderedAps = ordered;
        apEmptyTv.setVisibility(ordered.isEmpty() ? View.VISIBLE : View.GONE);
        if (apVirtualList != null) {
            apVirtualList.setItems(ordered);
        }
    }

    private ApRowHolder createApRowHolder() {
        LinearLayout wrapper = new LinearLayout(ctx);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        View sep = new View(ctx);
        sep.setBackgroundColor(UiKit.BORDER_COLOR);
        sep.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 1)));
        sep.setVisibility(View.INVISIBLE);
        wrapper.addView(sep);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        int ph = UiKit.dp(ctx, 5);
        int pv = UiKit.dp(ctx, 4);
        row.setPadding(ph, pv, ph, pv);

        // Col 1: SSID + BSSID
        LinearLayout c1 = new LinearLayout(ctx);
        c1.setOrientation(LinearLayout.VERTICAL);
        c1.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2.15f));
        TextView tSsid = new TextView(ctx);
        tSsid.setTextSize(11f);
        tSsid.setTypeface(Typeface.DEFAULT_BOLD);
        tSsid.setSingleLine(true);
        tSsid.setEllipsize(TextUtils.TruncateAt.END);
        TextView tBssid = new TextView(ctx);
        tBssid.setTextColor(UiKit.TEXT_SUB);
        tBssid.setTextSize(9f);
        tBssid.setTypeface(Typeface.MONOSPACE);
        tBssid.setSingleLine(true);
        tBssid.setEllipsize(TextUtils.TruncateAt.END);
        c1.addView(tSsid);
        c1.addView(tBssid);

        // Col 2: Channel / BW
        LinearLayout c2 = new LinearLayout(ctx);
        c2.setOrientation(LinearLayout.VERTICAL);
        c2.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.65f));
        TextView tCh = new TextView(ctx);
        tCh.setTextColor(UiKit.ACCENT_CYAN);
        tCh.setTextSize(11f);
        tCh.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tCh.setGravity(Gravity.CENTER);
        TextView tBw = new TextView(ctx);
        tBw.setTextColor(UiKit.TEXT_SUB);
        tBw.setTextSize(9f);
        tBw.setTypeface(Typeface.MONOSPACE);
        tBw.setGravity(Gravity.CENTER);
        c2.addView(tCh);
        c2.addView(tBw);

        // Col 3: Center Frequency / Band
        LinearLayout cFreq = new LinearLayout(ctx);
        cFreq.setOrientation(LinearLayout.VERTICAL);
        cFreq.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f));
        TextView tFreq = new TextView(ctx);
        tFreq.setTextColor(UiKit.TEXT_PRIMARY);
        tFreq.setTextSize(10.5f);
        tFreq.setTypeface(Typeface.MONOSPACE);
        tFreq.setGravity(Gravity.CENTER);
        TextView tBand = new TextView(ctx);
        tBand.setTextColor(UiKit.TEXT_SUB);
        tBand.setTextSize(9f);
        tBand.setTypeface(Typeface.MONOSPACE);
        tBand.setGravity(Gravity.CENTER);
        cFreq.addView(tFreq);
        cFreq.addView(tBand);

        // Col 4: RSSI
        LinearLayout c3 = new LinearLayout(ctx);
        c3.setOrientation(LinearLayout.VERTICAL);
        c3.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.65f));
        TextView tRssi = new TextView(ctx);
        tRssi.setTextSize(11.5f);
        tRssi.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tRssi.setGravity(Gravity.END);
        TextView tUnit = new TextView(ctx);
        tUnit.setText("dBm");
        tUnit.setTextColor(UiKit.TEXT_SUB);
        tUnit.setTextSize(8.5f);
        tUnit.setTypeface(Typeface.MONOSPACE);
        tUnit.setGravity(Gravity.END);
        c3.addView(tRssi);
        c3.addView(tUnit);

        // Col 5: Circled Standard + Security / 11kvr + QBSS
        LinearLayout c4 = new LinearLayout(ctx);
        c4.setOrientation(LinearLayout.VERTICAL);
        c4.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f));
        TextView tSec = new TextView(ctx);
        tSec.setTextColor(UiKit.TEXT_PRIMARY);
        tSec.setTextSize(10f);
        tSec.setTypeface(Typeface.MONOSPACE);
        tSec.setGravity(Gravity.END);
        tSec.setSingleLine(true);
        tSec.setEllipsize(TextUtils.TruncateAt.END);
        TextView tMeta = new TextView(ctx);
        tMeta.setTextSize(9f);
        tMeta.setTypeface(Typeface.MONOSPACE);
        tMeta.setGravity(Gravity.END);
        tMeta.setSingleLine(true);
        c4.addView(tSec);
        c4.addView(tMeta);

        row.addView(c1);
        row.addView(c2);
        row.addView(cFreq);
        row.addView(c3);
        row.addView(c4);
        wrapper.addView(row);

        final ApRowHolder h = new ApRowHolder(wrapper, sep, row, tSsid, tBssid, tCh, tBw, tFreq, tBand, tRssi, tSec, tMeta);
        row.setOnClickListener(v -> {
            if (h.boundAp != null) showApDetailDialog(h.boundAp);
        });
        return h;
    }

    private void bindApRow(ApRowHolder h, Models.WifiApInfo ap, int idx, boolean showSep) {
        h.boundAp = ap;
        h.wrapper.setVisibility(View.VISIBLE);
        h.sep.setVisibility(showSep ? View.VISIBLE : View.INVISIBLE);
        int bg = ap.isConnected ? 0xFF132A2E : ((idx % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
        h.row.setBackgroundColor(bg);

        boolean isTracked = ap.bssid != null && trackedBssids.contains(ap.bssid.toUpperCase(Locale.US));
        h.tSsid.setText((ap.isConnected ? "● " : "") + ap.ssid + (isTracked ? " ★" : ""));
        h.tSsid.setTextColor(ap.isConnected ? UiKit.ACCENT_GREEN : UiKit.TEXT_PRIMARY);
        String subLabel = (showVendorInApList && ap.vendor != null && !ap.vendor.isEmpty())
                ? ap.vendor : ap.bssid;
        h.tBssid.setText(subLabel);

        h.tCh.setText(String.valueOf(ap.channel));
        h.tBw.setText(ap.channelWidthMHz + "M");

        int cf = ap.centerFreqMHz > 0 ? ap.centerFreqMHz : ap.frequencyMHz;
        h.tFreq.setText(String.valueOf(cf));
        h.tBand.setText(ap.band);

        h.tRssi.setText(String.valueOf(ap.rssiDbm));
        h.tRssi.setTextColor(RFMath.wifiRssiColor(ap.rssiDbm));

        h.tSec.setText(shortStandard(ap.standard) + " " + shortSecurity(ap.security));
        StringBuilder meta = new StringBuilder();
        if (ap.has11k || ap.has11v || ap.has11r) {
            if (ap.has11k) meta.append("k");
            if (ap.has11v) meta.append("v");
            if (ap.has11r) meta.append("r");
        }
        if (ap.channelUtilPct >= 0) {
            if (meta.length() > 0) meta.append(" ");
            meta.append(ap.channelUtilPct).append("%");
            if (ap.stationCount >= 0) meta.append("/").append(ap.stationCount);
        }
        h.tMeta.setText(meta.length() > 0 ? meta.toString() : "--");
        h.tMeta.setTextColor(ap.channelUtilPct > 75 ? RFMath.COLOR_POOR
                : (ap.channelUtilPct > 50 ? RFMath.COLOR_FAIR : UiKit.TEXT_SUB));
    }

    private String shortStandard(String s) {
        if (s == null) return "";
        if (s.contains("11be") || s.contains("Wi-Fi 7")) return "❼";
        if (s.contains("11ax") || s.contains("Wi-Fi 6")) return "❻";
        if (s.contains("11ac") || s.contains("Wi-Fi 5")) return "❺";
        if (s.contains("11n") || s.contains("Wi-Fi 4")) return "❹";
        return "a/g";
    }

    private String shortSecurity(String s) {
        if (s == null) return "";
        if (s.contains("WPA2/WPA3")) return "WPA2/3";
        if (s.contains("WPA3")) return "WPA3";
        if (s.contains("WPA2")) return "WPA2";
        if (s.contains("WPA")) return "WPA";
        return s;
    }

    private void updateTrackBtnLabel() {
        if (trackApBtn == null) return;
        int n = trackedBssids.size();
        trackApBtn.setText(n > 0 ? "跟踪AP(" + n + ")" : "跟踪AP");
        trackApBtn.setTextColor(n > 0 ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
        trackApBtn.setBackground(UiKit.roundedBg(ctx, n > 0 ? UiKit.ACCENT_CYAN : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
    }

    private String seriesLabelFor(String ssid, String bssid, boolean disambiguate) {
        String base = (ssid == null || ssid.isEmpty()) ? "<隐藏>" : ssid;
        if (disambiguate && bssid != null && bssid.length() >= 5) {
            return base + "(" + bssid.substring(bssid.length() - 5) + ")";
        }
        return base;
    }

    private void feedSignalTrendChart(long nowMs) {
        if (wifiChart == null) return;
        if (trackedBssids.isEmpty()) {
            if (latestConn != null && latestConn.connected && latestConn.rssiDbm > -120) {
                String lbl = seriesLabelFor(latestConn.ssid, latestConn.bssid, false);
                Set<String> keep = new LinkedHashSet<>();
                keep.add(lbl);
                wifiChart.retainSeries(keep);
                wifiChart.addSample(lbl, latestConn.rssiDbm, nowMs);
            }
            return;
        }
        Map<String, Models.WifiApInfo> byBssid = new LinkedHashMap<>();
        for (Models.WifiApInfo ap : latestAps) {
            if (ap.bssid != null) byBssid.put(ap.bssid.toUpperCase(Locale.US), ap);
        }
        // Check if multiple tracked APs share the same SSID
        Map<String, Integer> ssidCounts = new LinkedHashMap<>();
        for (String b : trackedBssids) {
            Models.WifiApInfo ap = byBssid.get(b);
            String ss = ap != null ? ap.ssid : ((latestConn != null && b.equalsIgnoreCase(latestConn.bssid)) ? latestConn.ssid : b);
            Integer c = ssidCounts.get(ss);
            ssidCounts.put(ss, c == null ? 1 : c + 1);
        }
        Set<String> keep = new LinkedHashSet<>();
        for (String b : trackedBssids) {
            Models.WifiApInfo ap = byBssid.get(b);
            if (ap != null && ap.rssiDbm > -120) {
                boolean dup = ssidCounts.containsKey(ap.ssid) && ssidCounts.get(ap.ssid) > 1;
                String lbl = seriesLabelFor(ap.ssid, ap.bssid, dup);
                keep.add(lbl);
                wifiChart.addSample(lbl, ap.rssiDbm, nowMs);
            } else if (latestConn != null && latestConn.connected && b.equalsIgnoreCase(latestConn.bssid) && latestConn.rssiDbm > -120) {
                boolean dup = ssidCounts.containsKey(latestConn.ssid) && ssidCounts.get(latestConn.ssid) > 1;
                String lbl = seriesLabelFor(latestConn.ssid, latestConn.bssid, dup);
                keep.add(lbl);
                wifiChart.addSample(lbl, latestConn.rssiDbm, nowMs);
            }
        }
        if (!keep.isEmpty()) wifiChart.retainSeries(keep);
    }

    private void showTrackApDialog() {
        List<Models.WifiApInfo> list = new ArrayList<>(latestAps);
        Collections.sort(list, (a, b) -> Integer.compare(b.rssiDbm, a.rssiDbm));
        if (list.isEmpty()) {
            Toast.makeText(ctx, "暂无可跟踪的 AP", Toast.LENGTH_SHORT).show();
            return;
        }
        int limit = Math.min(40, list.size());
        final String[] bssids = new String[limit];
        final String[] labels = new String[limit];
        final boolean[] checked = new boolean[limit];
        String connBssid = (latestConn != null && latestConn.connected && latestConn.bssid != null)
                ? latestConn.bssid.toUpperCase(Locale.US) : "";
        for (int i = 0; i < limit; i++) {
            Models.WifiApInfo ap = list.get(i);
            String b = ap.bssid != null ? ap.bssid.toUpperCase(Locale.US) : "";
            bssids[i] = b;
            String tail = b.length() >= 5 ? b.substring(b.length() - 5) : b;
            labels[i] = (ap.isConnected ? "● " : "") + ap.ssid + " (" + ap.rssiDbm + "dBm · " + ap.channel + " · " + tail + ")";
            checked[i] = trackedBssids.isEmpty() ? (!connBssid.isEmpty() && connBssid.equals(b)) : trackedBssids.contains(b);
        }
        new AlertDialog.Builder(ctx)
                .setTitle("选择跟踪 AP（最多 6 个）")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("确定", (d, w) -> {
                    trackedBssids.clear();
                    for (int i = 0; i < limit; i++) {
                        if (checked[i] && !bssids[i].isEmpty() && trackedBssids.size() < 6) {
                            trackedBssids.add(bssids[i]);
                        }
                    }
                    updateTrackBtnLabel();
                    feedSignalTrendChart(System.currentTimeMillis());
                    renderApList();
                })
                .setNeutralButton("仅当前", (d, w) -> {
                    trackedBssids.clear();
                    wifiChart.clear();
                    updateTrackBtnLabel();
                    feedSignalTrendChart(System.currentTimeMillis());
                    renderApList();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public static List<Models.WifiApInfo> filterAndSortAps(
            List<Models.WifiApInfo> src, int sortMode, boolean show24, boolean show56) {
        List<Models.WifiApInfo> filtered = new ArrayList<>();
        if (src != null) {
            for (Models.WifiApInfo ap : src) {
                boolean is24 = "2.4G".equals(ap.band);
                boolean is56 = "5G".equals(ap.band) || "6G".equals(ap.band);
                if ((is24 && show24) || (is56 && show56)) {
                    filtered.add(ap);
                }
            }
        }
        return sortAps(filtered, sortMode);
    }

    private static List<Models.WifiApInfo> sortAps(List<Models.WifiApInfo> filtered, int sortMode) {
        if (sortMode == 0) {
            List<Models.WifiApInfo> ordered = new ArrayList<>(filtered);
            Collections.sort(ordered, (a, b) -> Integer.compare(b.rssiDbm, a.rssiDbm));
            return ordered;
        } else if (sortMode == 1) {
            Map<String, List<Models.WifiApInfo>> groups = new LinkedHashMap<>();
            for (Models.WifiApInfo ap : filtered) {
                List<Models.WifiApInfo> g = groups.get(ap.ssid);
                if (g == null) { g = new ArrayList<>(); groups.put(ap.ssid, g); }
                g.add(ap);
            }
            List<List<Models.WifiApInfo>> groupList = new ArrayList<>(groups.values());
            for (List<Models.WifiApInfo> g : groupList) {
                Collections.sort(g, (a, b) -> Integer.compare(b.rssiDbm, a.rssiDbm));
            }
            Collections.sort(groupList, (g1, g2) -> Integer.compare(g2.get(0).rssiDbm, g1.get(0).rssiDbm));
            List<Models.WifiApInfo> ordered = new ArrayList<>(filtered.size());
            for (List<Models.WifiApInfo> g : groupList) ordered.addAll(g);
            return ordered;
        } else {
            Map<String, Models.WifiApInfo> bestBySsid = new LinkedHashMap<>();
            for (Models.WifiApInfo ap : filtered) {
                Models.WifiApInfo cur = bestBySsid.get(ap.ssid);
                if (cur == null || ap.rssiDbm > cur.rssiDbm) bestBySsid.put(ap.ssid, ap);
            }
            List<Models.WifiApInfo> ordered = new ArrayList<>(bestBySsid.values());
            Collections.sort(ordered, (a, b) -> Integer.compare(b.rssiDbm, a.rssiDbm));
            return ordered;
        }
    }

    private void openDetailedApPage() {
        ApLiveStore.update(latestAps);
        Intent intent = new Intent(ctx, ApDetailTableActivity.class);
        intent.putExtra(ApDetailTableActivity.EXTRA_SORT_MODE, apSortMode);
        intent.putExtra(ApDetailTableActivity.EXTRA_SHOW_24, listShow24);
        intent.putExtra(ApDetailTableActivity.EXTRA_SHOW_56, listShow56);
        ctx.startActivity(intent);
    }

    private static void addDetailSectionTitleStatic(Context ctx, LinearLayout parent, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(UiKit.ACCENT_CYAN);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, UiKit.dp(ctx, 8), 0, UiKit.dp(ctx, 3));
        parent.addView(tv);
    }

    private static String valOrDash(String s) {
        return (s != null && !s.isEmpty()) ? s : "--";
    }

    private static int countCoChannelInList(List<Models.WifiApInfo> aps, int channel, String band, String selfBssid) {
        if (aps == null) return 0;
        int n = 0;
        for (Models.WifiApInfo a : aps) {
            if (a.channel == channel && a.band.equals(band) && !a.bssid.equalsIgnoreCase(selfBssid)) n++;
        }
        return n;
    }

    private static ScrollView buildApDetailView(
            final Context ctx, final Models.WifiApInfo ap, List<Models.WifiApInfo> allAps,
            final Runnable onNoteChanged) {
        int co = countCoChannelInList(allAps, ap.channel, ap.band, ap.bssid);
        double estDist = RFMath.estimateDistanceMeters(ap.rssiDbm, ap.frequencyMHz);
        ap.annotation = ApAnnotationStore.get(ctx, ap.bssid);

        ScrollView sv = new ScrollView(ctx);
        sv.setBackgroundColor(UiKit.BG_DARK);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(ctx, 14);
        box.setPadding(p, UiKit.dp(ctx, 8), p, p);

        addDetailSectionTitleStatic(ctx, box, "基本信息");
        box.addView(UiKit.kvRow(ctx, "SSID", ap.ssid, ap.isConnected ? UiKit.ACCENT_GREEN : UiKit.TEXT_PRIMARY));
        box.addView(UiKit.kvRow(ctx, "BSSID", valOrDash(ap.bssid), 0));
        box.addView(UiKit.kvRow(ctx, "厂商", valOrDash(ap.vendor), 0));
        box.addView(UiKit.kvRow(ctx, "AP 名称", valOrDash(ap.apName), 0));
        box.addView(UiKit.kvRow(ctx, "AP 型号", valOrDash(ap.apModel), 0));
        final LinearLayout noteRow = UiKit.kvRow(ctx, "备注",
                ap.annotation.isEmpty() ? "添加备注" : ap.annotation,
                ap.annotation.isEmpty() ? UiKit.TEXT_SUB : UiKit.ACCENT_CYAN);
        noteRow.setOnClickListener(v -> {
            final EditText et = new EditText(ctx);
            et.setText(ap.annotation);
            et.setHint("备注");
            et.setSingleLine(true);
            int pad = UiKit.dp(ctx, 14);
            et.setPadding(pad, pad, pad, pad);
            new AlertDialog.Builder(ctx)
                    .setTitle("备注")
                    .setView(et)
                    .setPositiveButton("保存", (d, w) -> {
                        String val = et.getText() != null ? et.getText().toString().trim() : "";
                        ApAnnotationStore.set(ctx, ap.bssid, val);
                        ap.annotation = val;
                        if (noteRow.getChildCount() >= 2 && noteRow.getChildAt(1) instanceof TextView) {
                            TextView tv = (TextView) noteRow.getChildAt(1);
                            tv.setText(val.isEmpty() ? "添加备注" : val);
                            tv.setTextColor(val.isEmpty() ? UiKit.TEXT_SUB : UiKit.ACCENT_CYAN);
                        }
                        if (onNoteChanged != null) onNoteChanged.run();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        box.addView(noteRow);
        box.addView(UiKit.kvRow(ctx, "国家/地区", valOrDash(ap.countryCode), 0));
        box.addView(UiKit.kvRow(ctx, "BSS 类型", valOrDash(ap.bssType), 0));

        addDetailSectionTitleStatic(ctx, box, "信号");
        box.addView(UiKit.kvRow(ctx, "RSSI",
                String.format(Locale.US, "%ddBm · 约%.1fm", ap.rssiDbm, estDist),
                RFMath.wifiRssiColor(ap.rssiDbm)));
        box.addView(UiKit.kvRow(ctx, "信号质量", ap.signalPct + "%", RFMath.wifiRssiColor(ap.rssiDbm)));
        box.addView(UiKit.kvRow(ctx, "同频干扰", co + " 个同频 AP", co <= 2 ? RFMath.COLOR_EXCELLENT : RFMath.COLOR_POOR));

        addDetailSectionTitleStatic(ctx, box, "射频参数");
        box.addView(UiKit.kvRow(ctx, "频段", valOrDash(ap.band), 0));
        box.addView(UiKit.kvRow(ctx, "主信道", String.valueOf(ap.channel), 0));
        box.addView(UiKit.kvRow(ctx, "中心信道", ap.centerChannel > 0 ? String.valueOf(ap.centerChannel) : "--", 0));
        box.addView(UiKit.kvRow(ctx, "辅助信道", valOrDash(ap.secondaryChannel), 0));
        int cf = ap.centerFreqMHz > 0 ? ap.centerFreqMHz : ap.frequencyMHz;
        box.addView(UiKit.kvRow(ctx, "中心频率", cf + "MHz", 0));
        box.addView(UiKit.kvRow(ctx, "频宽", ap.channelWidthMHz + "MHz", 0));
        box.addView(UiKit.kvRow(ctx, "Guard Interval", valOrDash(ap.guardInterval), 0));
        box.addView(UiKit.kvRow(ctx, "空间流", ap.spatialStreams > 0 ? (ap.spatialStreams + "SS") : "--", 0));
        box.addView(UiKit.kvRow(ctx, "最大发射功率", ap.maxPowerDbm != Integer.MIN_VALUE ? (ap.maxPowerDbm + "dBm") : "--", 0));

        addDetailSectionTitleStatic(ctx, box, "速率与协议");
        box.addView(UiKit.kvRow(ctx, "Wi-Fi 世代", valOrDash(ap.wifiGeneration), 0));
        box.addView(UiKit.kvRow(ctx, "802.11 协议", valOrDash(ap.type80211), 0));
        box.addView(UiKit.kvRow(ctx, "802.11 修订", valOrDash(ap.amendments), 0));
        box.addView(UiKit.kvRow(ctx, "最低 MCS 速率", WifiIeParser.formatRateMbps(ap.minMcsRateMbps), 0));
        box.addView(UiKit.kvRow(ctx, "最高 MCS 速率", WifiIeParser.formatRateMbps(ap.maxMcsRateMbps), 0));
        box.addView(UiKit.kvRow(ctx, "支持速率", ap.supportedRates.isEmpty() ? "--" : (ap.supportedRates + "Mbps"), 0));
        box.addView(UiKit.kvRow(ctx, "扩展支持速率", ap.extSupportedRates.isEmpty() ? "--" : (ap.extSupportedRates + "Mbps"), 0));
        box.addView(UiKit.kvRow(ctx, "基本速率集", ap.basicRateSet.isEmpty() ? "--" : (ap.basicRateSet + "Mbps"), 0));
        box.addView(UiKit.kvRow(ctx, "信道利用率", ap.channelUtilPct >= 0 ? ap.channelUtilPct + "%" : "--",
                ap.channelUtilPct > 75 ? RFMath.COLOR_POOR : (ap.channelUtilPct > 50 ? RFMath.COLOR_FAIR : 0)));
        box.addView(UiKit.kvRow(ctx, "在线终端数", ap.stationCount >= 0 ? String.valueOf(ap.stationCount) : "--", 0));

        addDetailSectionTitleStatic(ctx, box, "安全与加密");
        box.addView(UiKit.kvRow(ctx, "加密方式", valOrDash(ap.security), 0));
        box.addView(UiKit.kvRow(ctx, "Group Cipher", valOrDash(ap.groupCipher), 0));
        box.addView(UiKit.kvRow(ctx, "Pairwise Cipher", valOrDash(ap.pairwiseCipher), 0));
        box.addView(UiKit.kvRow(ctx, "AKM Suite", valOrDash(ap.akmSuite), 0));
        box.addView(UiKit.kvRow(ctx, "PMF (802.11w)", valOrDash(ap.pmfStatus), 0));

        if (ap.capabilities != null && !ap.capabilities.isEmpty()) {
            addDetailSectionTitleStatic(ctx, box, "原始能力集");
            TextView capTv = new TextView(ctx);
            String formattedCaps = ap.capabilities.replace("][", "]\n[");
            capTv.setText(formattedCaps);
            capTv.setTextColor(UiKit.TEXT_SUB);
            capTv.setTextSize(10.5f);
            capTv.setTypeface(Typeface.MONOSPACE);
            capTv.setTextIsSelectable(true);
            capTv.setLineSpacing(UiKit.dp(ctx, 2), 1.0f);
            capTv.setBackground(UiKit.roundedBg(ctx, UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
            int cp = UiKit.dp(ctx, 8);
            capTv.setPadding(cp, cp, cp, cp);
            box.addView(capTv);
        }

        sv.addView(box);
        return sv;
    }

    public static void showApDetailDialogStatic(
            final Context ctx, final Models.WifiApInfo ap, List<Models.WifiApInfo> allAps,
            final Runnable onNoteChanged) {
        ScrollView sv = buildApDetailView(ctx, ap, allAps, onNoteChanged);
        new AlertDialog.Builder(ctx)
                .setTitle("AP 详情")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void showApDetailDialog(final Models.WifiApInfo ap) {
        ScrollView sv = buildApDetailView(ctx, ap, latestAps, () -> renderApList());
        final String bKey = ap.bssid != null ? ap.bssid.toUpperCase(Locale.US) : "";
        final boolean alreadyTracked = !bKey.isEmpty() && trackedBssids.contains(bKey);
        new AlertDialog.Builder(ctx)
                .setTitle("AP 详情")
                .setView(sv)
                .setNeutralButton(alreadyTracked ? "取消跟踪" : "跟踪趋势", (d, w) -> {
                    if (bKey.isEmpty()) return;
                    if (alreadyTracked) {
                        trackedBssids.remove(bKey);
                        if (trackedBssids.isEmpty()) wifiChart.clear();
                        Toast.makeText(ctx, "已取消跟踪 " + ap.ssid, Toast.LENGTH_SHORT).show();
                    } else {
                        if (trackedBssids.size() >= 6) {
                            Toast.makeText(ctx, "最多同时跟踪 6 个 AP", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (trackedBssids.isEmpty() && latestConn != null && latestConn.connected && latestConn.bssid != null) {
                            trackedBssids.add(latestConn.bssid.toUpperCase(Locale.US));
                        }
                        trackedBssids.add(bKey);
                        Toast.makeText(ctx, "已加入信号趋势跟踪", Toast.LENGTH_SHORT).show();
                    }
                    updateTrackBtnLabel();
                    feedSignalTrendChart(System.currentTimeMillis());
                    renderApList();
                })
                .setPositiveButton("关闭", null)
                .show();
    }

    private void renderRoamLog() {
        roamContainer.removeAllViews();
        if (roamEvents.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText("暂无记录");
            tv.setTextColor(UiKit.TEXT_SUB);
            tv.setTextSize(11.5f);
            roamContainer.addView(tv);
            return;
        }
        for (Models.WifiRoamEvent ev : roamEvents) {
            String k = "[" + ev.timeStr + "] " + ev.type;
            String v = ev.rssiBefore + " -> " + ev.rssiAfter + "dBm";
            roamContainer.addView(UiKit.kvRow(ctx, k, v, UiKit.ACCENT_CYAN));
            TextView d = new TextView(ctx);
            d.setText(ev.detail);
            d.setTextColor(UiKit.TEXT_SUB);
            d.setTextSize(10.5f);
            d.setTypeface(Typeface.MONOSPACE);
            d.setPadding(0, 0, 0, UiKit.dp(ctx, 5));
            roamContainer.addView(d);
        }
    }
}
