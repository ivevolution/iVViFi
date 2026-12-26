package com.ivvifi.analyzer;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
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
import android.os.Handler;
import android.os.Looper;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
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
        void onRequestPermissions();
    }

    private final Context ctx;
    private final Host host;
    private final LinearLayout root;

    private int activeSubTab = 0;
    private final List<Button> subTabBtns = new ArrayList<>();
    private final List<View> subTabPanels = new ArrayList<>();

    // Sub 0: 概览 (主要参数 -> 信号趋势 -> 信道 -> AP列表)
    private LinearLayout accessBannerCard;
    private TextView accessBannerTv;
    private Button accessPrimaryBtn;
    private Button accessSecondaryBtn;
    private UiKit.KvTableHelper connKv;
    private Button connDetailBtn;
    private TextView connDiagTv;
    private Button throttleBadgeBtn;
    private Button scanIntervalBtn;
    private String lastScanIntervalText = "";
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
    private static final String PREF_UI = "ivvifi_ui_prefs";
    private static final String KEY_AP_LIST_COMPACT = "ap_list_compact_v1";
    // Compact single-row column widths (dp), calibrated to character counts & glyph widths
    static final int[] COMPACT_COL_DP = { 96, 102, 30, 34, 38, 32, 36, 58, 56 };
    private static final int COMPACT_ROW_HEIGHT_DP = 18;
    private static final int STANDARD_ROW_HEIGHT_DP = 44;

    private int apSortMode = 0;
    private boolean showVendorInApList = false;
    private boolean compactApList = false;
    private boolean listShow24 = true, listShow56 = true;
    private Button btnSortRssi, btnSortSsid, btnSortAp;
    private Button btnList24, btnList56, btnListFilter, btnListCompact;
    private HorizontalScrollView apTableHsv;
    private LinearLayout apTableHeaderHost;
    private TextView apHdrBssidTv;
    private boolean filterPanelVisible = false;
    private String filterKeyword = "";
    private int filterSec = 0; // 0=全部, 1=开放, 2=WPA2, 3=WPA3
    private int filterMinRssi = -120; // -120=不限, -70, -80
    private boolean filterOnlyNoted = false;
    private boolean filterOnlyTracked = false;
    private Button btnFilterNoted, btnFilterTracked;
    private LinearLayout apFilterPanel;
    private EditText apFilterEdit;
    private final Button[] secFilterBtns = new Button[4];
    private final Button[] rssiFilterBtns = new Button[3];
    private long lastRenderedScanWallMs = -1L;
    private int lastRenderedApCount = -1;
    private String lastRenderedConnBssid = null;
    private int lastRenderedAnnotVer = -1;
    private boolean forceOverviewRefresh = true;
    private TextView apHdrCol1Tv;
    private TextView apSummaryTv;
    private LinearLayout apListContainer;
    private TextView apEmptyTv;
    private UiKit.VirtualListHelper<Models.WifiApInfo, ApRowHolder> apVirtualList;
    private List<Models.WifiApInfo> currentOrderedAps = Collections.emptyList();
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger listSeq = new AtomicInteger(0);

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
        mainHandler.removeCallbacksAndMessages(null);
        bgExecutor.shutdownNow();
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
        if (idx == 0) forceOverviewRefresh = true;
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

        // 0. 定位权限/服务异常诊断提示条（正常时隐藏）
        accessBannerCard = UiKit.card(ctx);
        accessBannerCard.setBackground(UiKit.roundedBg(ctx, 0xFF2B2111, 0xFFB45309, 8));
        accessBannerTv = new TextView(ctx);
        accessBannerTv.setTextColor(0xFFFDE68A);
        accessBannerTv.setTextSize(12f);
        accessBannerTv.setLineSpacing(UiKit.dp(ctx, 2), 1.05f);
        accessBannerCard.addView(accessBannerTv);
        LinearLayout bannerBtnRow = new LinearLayout(ctx);
        bannerBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bRowLp.topMargin = UiKit.dp(ctx, 6);
        bannerBtnRow.setLayoutParams(bRowLp);
        accessPrimaryBtn = UiKit.chipButton(ctx, "", true);
        accessSecondaryBtn = UiKit.chipButton(ctx, "", false);
        bannerBtnRow.addView(accessPrimaryBtn);
        bannerBtnRow.addView(accessSecondaryBtn);
        accessBannerCard.addView(bannerBtnRow);
        accessBannerCard.setVisibility(View.GONE);
        ll.addView(accessBannerCard);

        // 1. 主要参数
        LinearLayout connCard = UiKit.card(ctx);
        LinearLayout hdrRow = new LinearLayout(ctx);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UiKit.cardTitle(ctx, "连接信息");
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        connDetailBtn = UiKit.chipButton(ctx, "详情", false);
        connDetailBtn.setTextColor(UiKit.ACCENT_CYAN);
        connDetailBtn.setVisibility(View.GONE);
        connDetailBtn.setOnClickListener(v -> {
            Models.WifiApInfo cap = findConnectedAp(latestConn, latestAps);
            if (cap != null) showApDetailDialog(cap);
        });
        throttleBadgeBtn = UiKit.chipButton(ctx, "节流中", false);
        throttleBadgeBtn.setTextColor(UiKit.BG_DARK);
        throttleBadgeBtn.setBackground(UiKit.roundedBg(ctx, RFMath.COLOR_FAIR, UiKit.BORDER_COLOR, 6));
        throttleBadgeBtn.setVisibility(View.GONE);
        throttleBadgeBtn.setOnClickListener(v -> showThrottleGuideDialog());
        scanIntervalBtn = UiKit.chipButton(ctx, "", false);
        scanIntervalBtn.setTextColor(UiKit.ACCENT_CYAN);
        scanIntervalBtn.setOnClickListener(v -> showScanIntervalDialog());
        updateScanIntervalButton();
        Button scanBtn = UiKit.chipButton(ctx, "扫描", false);
        scanBtn.setOnClickListener(v -> { if (host != null) host.onTriggerWifiScan(); });
        hdrRow.addView(title);
        hdrRow.addView(connDetailBtn);
        hdrRow.addView(throttleBadgeBtn);
        hdrRow.addView(scanIntervalBtn);
        hdrRow.addView(scanBtn);
        connCard.addView(hdrRow);

        LinearLayout connTable = new LinearLayout(ctx);
        connTable.setOrientation(LinearLayout.VERTICAL);
        connCard.addView(connTable);
        connKv = new UiKit.KvTableHelper(ctx, connTable);

        connDiagTv = new TextView(ctx);
        connDiagTv.setTextColor(0xFFFDE68A);
        connDiagTv.setTextSize(11.5f);
        connDiagTv.setLineSpacing(UiKit.dp(ctx, 2), 1.05f);
        int dp8 = UiKit.dp(ctx, 8);
        connDiagTv.setPadding(dp8, UiKit.dp(ctx, 6), dp8, UiKit.dp(ctx, 6));
        connDiagTv.setBackground(UiKit.roundedBg(ctx, 0xFF2B2111, 0xFF78350F, 6));
        LinearLayout.LayoutParams connDiagLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        connDiagLp.topMargin = UiKit.dp(ctx, 6);
        connDiagTv.setLayoutParams(connDiagLp);
        connDiagTv.setVisibility(View.GONE);
        connCard.addView(connDiagTv);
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
        btnListFilter = UiKit.chipButton(ctx, "筛选", false);
        btnListFilter.setOnClickListener(v -> {
            filterPanelVisible = !filterPanelVisible;
            if (apFilterPanel != null) {
                apFilterPanel.setVisibility(filterPanelVisible ? View.VISIBLE : View.GONE);
            }
            updateFilterButtonUi();
        });
        ctrlRow.addView(btnListFilter);
        compactApList = ctx.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE)
                .getBoolean(KEY_AP_LIST_COMPACT, false);
        btnListCompact = UiKit.chipButton(ctx, "紧凑", compactApList);
        btnListCompact.setOnClickListener(v -> {
            compactApList = !compactApList;
            ctx.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_AP_LIST_COMPACT, compactApList).apply();
            updateCompactButtonUi();
            applyApListLayoutMode();
        });
        updateCompactButtonUi();
        ctrlRow.addView(btnListCompact);
        Button btnSummary = UiKit.chipButton(ctx, "汇总", false);
        btnSummary.setOnClickListener(v -> WifiSummaryDialog.show(ctx, latestAps, () -> {
            forceOverviewRefresh = true;
            if (host != null) host.onTriggerWifiScan();
        }));
        ctrlRow.addView(btnSummary);
        Button btnEvents = UiKit.chipButton(ctx, "事件", false);
        btnEvents.setOnClickListener(v -> WifiSummaryDialog.showEventTimeline(ctx));
        ctrlRow.addView(btnEvents);
        Button btnExport = UiKit.chipButton(ctx, "导出", false);
        btnExport.setOnClickListener(v -> showWifiExportMenu(ctx, latestAps));
        ctrlRow.addView(btnExport);
        updateListBandButtons();
        updateFilterButtonUi();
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

        apFilterPanel = buildApFilterPanel();
        listCard.addView(apFilterPanel);

        apEmptyTv = new TextView(ctx);
        apEmptyTv.setText("未发现热点（需开启定位权限）");
        apEmptyTv.setTextColor(UiKit.TEXT_SUB);
        apEmptyTv.setTextSize(11.5f);
        apEmptyTv.setPadding(0, UiKit.dp(ctx, 8), 0, 0);
        apEmptyTv.setVisibility(View.GONE);
        listCard.addView(apEmptyTv);

        apTableHsv = new HorizontalScrollView(ctx);
        apTableHsv.setHorizontalScrollBarEnabled(false);
        apTableHsv.setFillViewport(true);
        LinearLayout apTableWrap = new LinearLayout(ctx);
        apTableWrap.setOrientation(LinearLayout.VERTICAL);

        apTableHeaderHost = new LinearLayout(ctx);
        apTableHeaderHost.setOrientation(LinearLayout.VERTICAL);
        apTableHeaderHost.addView(buildApTableHeader());
        apTableWrap.addView(apTableHeaderHost);

        apListContainer = new LinearLayout(ctx);
        apListContainer.setOrientation(LinearLayout.VERTICAL);
        apTableWrap.addView(apListContainer);
        apTableHsv.addView(apTableWrap);
        listCard.addView(apTableHsv);

        apVirtualList = new UiKit.VirtualListHelper<>(
                ctx, apListContainer, UiKit.dp(ctx, compactApList ? COMPACT_ROW_HEIGHT_DP : STANDARD_ROW_HEIGHT_DP),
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
        if (compactApList) {
            apVirtualList.reconfigure(UiKit.dp(ctx, COMPACT_ROW_HEIGHT_DP), true);
        }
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
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setBaselineAligned(false);
        hdr.setBackgroundColor(UiKit.BG_ELEVATED);
        apHdrBssidTv = null;
        if (!compactApList) {
            int p = UiKit.dp(ctx, 5);
            hdr.setPadding(p, p, p, p);
            apHdrCol1Tv = tableCell(showVendorInApList ? "SSID / 厂商" : "SSID / BSSID", 2.15f, Gravity.START, UiKit.TEXT_SUB, 10f, true);
            hdr.addView(apHdrCol1Tv);
            hdr.addView(tableCell("信道", 0.65f, Gravity.CENTER, UiKit.TEXT_SUB, 10f, true));
            hdr.addView(tableCell("频率", 0.85f, Gravity.CENTER, UiKit.TEXT_SUB, 10f, true));
            hdr.addView(tableCell("RSSI", 0.65f, Gravity.END, UiKit.TEXT_SUB, 10f, true));
            hdr.addView(tableCell("协议", 1.1f, Gravity.END, UiKit.TEXT_SUB, 10f, true));
            return hdr;
        }
        int ph = UiKit.dp(ctx, 3);
        int pv = UiKit.dp(ctx, 4);
        hdr.setPadding(ph, pv, ph, pv);
        apHdrCol1Tv = fixedTableCell("SSID", COMPACT_COL_DP[0], Gravity.START, UiKit.TEXT_SUB, 9.5f, true);
        apHdrBssidTv = fixedTableCell(showVendorInApList ? "厂商" : "BSSID", COMPACT_COL_DP[1], Gravity.START, UiKit.TEXT_SUB, 9.5f, true);
        hdr.addView(apHdrCol1Tv);
        hdr.addView(apHdrBssidTv);
        hdr.addView(fixedTableCell("信道", COMPACT_COL_DP[2], Gravity.CENTER, UiKit.TEXT_SUB, 9.5f, true));
        hdr.addView(fixedTableCell("频宽", COMPACT_COL_DP[3], Gravity.CENTER, UiKit.TEXT_SUB, 9.5f, true));
        hdr.addView(fixedTableCell("频率", COMPACT_COL_DP[4], Gravity.CENTER, UiKit.TEXT_SUB, 9.5f, true));
        hdr.addView(fixedTableCell("频段", COMPACT_COL_DP[5], Gravity.CENTER, UiKit.TEXT_SUB, 9.5f, true));
        hdr.addView(fixedTableCell("RSSI", COMPACT_COL_DP[6], Gravity.END, UiKit.TEXT_SUB, 9.5f, true));
        hdr.addView(fixedTableCell("协议", COMPACT_COL_DP[7], Gravity.END, UiKit.TEXT_SUB, 9.5f, true));
        hdr.addView(fixedTableCell("特性", COMPACT_COL_DP[8], Gravity.END, UiKit.TEXT_SUB, 9.5f, true));
        return hdr;
    }

    private TextView fixedTableCell(String text, int widthDp, int gravity, int color, float sp, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(sp);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(gravity | Gravity.CENTER_VERTICAL);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        int pad = UiKit.dp(ctx, 2);
        tv.setPadding(pad, 0, pad, 0);
        tv.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(ctx, widthDp), ViewGroup.LayoutParams.WRAP_CONTENT));
        return tv;
    }

    private void updateCompactButtonUi() {
        if (btnListCompact == null) return;
        btnListCompact.setText(compactApList ? "紧凑" : "标准");
        btnListCompact.setTextColor(compactApList ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
        btnListCompact.setTypeface(compactApList ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        btnListCompact.setBackground(UiKit.roundedBg(ctx,
                compactApList ? UiKit.ACCENT_CYAN : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
    }

    private void applyApListLayoutMode() {
        if (apTableHeaderHost != null) {
            apTableHeaderHost.removeAllViews();
            apTableHeaderHost.addView(buildApTableHeader());
        }
        if (apTableHsv != null) {
            apTableHsv.scrollTo(0, 0);
        }
        if (apVirtualList != null) {
            apVirtualList.reconfigure(
                    UiKit.dp(ctx, compactApList ? COMPACT_ROW_HEIGHT_DP : STANDARD_ROW_HEIGHT_DP),
                    compactApList);
        }
    }

    private LinearLayout buildApFilterPanel() {
        LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(UiKit.roundedBg(ctx, UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
        int p = UiKit.dp(ctx, 6);
        panel.setPadding(p, p, p, p);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.bottomMargin = UiKit.dp(ctx, 6);
        panel.setLayoutParams(plp);
        panel.setVisibility(View.GONE);

        LinearLayout searchRow = new LinearLayout(ctx);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        apFilterEdit = new EditText(ctx);
        apFilterEdit.setHint("搜索 SSID / BSSID / 厂商 / 备注");
        apFilterEdit.setHintTextColor(UiKit.TEXT_SUB);
        apFilterEdit.setTextColor(UiKit.TEXT_PRIMARY);
        apFilterEdit.setTextSize(11.5f);
        apFilterEdit.setSingleLine(true);
        apFilterEdit.setBackground(UiKit.roundedBg(ctx, UiKit.BG_DARK, UiKit.BORDER_COLOR, 4));
        int ep = UiKit.dp(ctx, 6);
        apFilterEdit.setPadding(ep, UiKit.dp(ctx, 4), ep, UiKit.dp(ctx, 4));
        apFilterEdit.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        apFilterEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                filterKeyword = s != null ? s.toString().trim() : "";
                updateFilterButtonUi();
                renderApList();
            }
        });
        Button clearBtn = UiKit.chipButton(ctx, "重置", false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = UiKit.dp(ctx, 6);
        clearBtn.setLayoutParams(clp);
        clearBtn.setOnClickListener(v -> {
            filterKeyword = "";
            filterSec = 0;
            filterMinRssi = -120;
            filterOnlyNoted = false;
            filterOnlyTracked = false;
            if (apFilterEdit != null && apFilterEdit.length() > 0) apFilterEdit.setText("");
            updateFilterChipStates();
            updateFilterButtonUi();
            renderApList();
        });
        searchRow.addView(apFilterEdit);
        searchRow.addView(clearBtn);
        panel.addView(searchRow);

        HorizontalScrollView chipScroll = new HorizontalScrollView(ctx);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(ctx);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(0, UiKit.dp(ctx, 5), 0, 0);

        String[] secLabels = {"全部加密", "开放", "WPA2", "WPA3"};
        for (int i = 0; i < secLabels.length; i++) {
            final int secIdx = i;
            Button b = UiKit.chipButton(ctx, secLabels[i], i == 0);
            b.setOnClickListener(v -> {
                filterSec = secIdx;
                updateFilterChipStates();
                updateFilterButtonUi();
                renderApList();
            });
            secFilterBtns[i] = b;
            chipRow.addView(b);
        }
        final int[] rssiVals = {-120, -70, -80};
        String[] rssiLabels = {"不限信号", "≥-70", "≥-80"};
        for (int i = 0; i < rssiVals.length; i++) {
            final int rv = rssiVals[i];
            Button b = UiKit.chipButton(ctx, rssiLabels[i], i == 0);
            b.setOnClickListener(v -> {
                filterMinRssi = rv;
                updateFilterChipStates();
                updateFilterButtonUi();
                renderApList();
            });
            rssiFilterBtns[i] = b;
            chipRow.addView(b);
        }
        btnFilterNoted = UiKit.chipButton(ctx, "已备注", false);
        btnFilterNoted.setOnClickListener(v -> {
            filterOnlyNoted = !filterOnlyNoted;
            updateFilterChipStates();
            updateFilterButtonUi();
            renderApList();
        });
        btnFilterTracked = UiKit.chipButton(ctx, "已跟踪", false);
        btnFilterTracked.setOnClickListener(v -> {
            filterOnlyTracked = !filterOnlyTracked;
            updateFilterChipStates();
            updateFilterButtonUi();
            renderApList();
        });
        chipRow.addView(btnFilterNoted);
        chipRow.addView(btnFilterTracked);
        chipScroll.addView(chipRow);
        panel.addView(chipScroll);
        updateFilterChipStates();
        return panel;
    }

    private void updateFilterChipStates() {
        for (int i = 0; i < secFilterBtns.length; i++) {
            styleToggleBtn(secFilterBtns[i], filterSec == i, UiKit.ACCENT_CYAN);
        }
        int[] rssiVals = {-120, -70, -80};
        for (int i = 0; i < rssiFilterBtns.length; i++) {
            styleToggleBtn(rssiFilterBtns[i], filterMinRssi == rssiVals[i], UiKit.ACCENT_GREEN);
        }
        styleToggleBtn(btnFilterNoted, filterOnlyNoted, UiKit.ACCENT_CYAN);
        styleToggleBtn(btnFilterTracked, filterOnlyTracked, UiKit.ACCENT_CYAN);
    }

    private void updateFilterButtonUi() {
        if (btnListFilter == null) return;
        boolean hasActive = !filterKeyword.isEmpty() || filterSec != 0 || filterMinRssi > -120
                || filterOnlyNoted || filterOnlyTracked;
        btnListFilter.setText(hasActive ? "筛选●" : "筛选");
        styleToggleBtn(btnListFilter, filterPanelVisible || hasActive, UiKit.ACCENT_CYAN);
    }

    private TextView tableCell(String txt, float weight, int gravity, int color, float sp, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextColor(color);
        tv.setTextSize(sp);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        tv.setGravity(gravity | Gravity.CENTER_VERTICAL);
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
            if (compactApList) {
                if (apHdrBssidTv != null) apHdrBssidTv.setText(showVendorInApList ? "厂商" : "BSSID");
            } else if (apHdrCol1Tv != null) {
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
        ApLocatorBeep.updateFromList(this.latestAps);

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
                long scanWallMs = ApLiveStore.getLastScanWallMs();
                int annotVer = ApLiveStore.getAnnotationVersion();
                String connBssid = (latestConn != null && latestConn.connected && latestConn.bssid != null)
                        ? latestConn.bssid : "";
                boolean scanChanged = forceOverviewRefresh
                        || scanWallMs != lastRenderedScanWallMs
                        || latestAps.size() != lastRenderedApCount
                        || !TextUtils.equals(connBssid, lastRenderedConnBssid)
                        || annotVer != lastRenderedAnnotVer;
                if (scanChanged) {
                    forceOverviewRefresh = false;
                    lastRenderedScanWallMs = scanWallMs;
                    lastRenderedApCount = latestAps.size();
                    lastRenderedConnBssid = connBssid;
                    lastRenderedAnnotVer = annotVer;
                    spectrumView.setAps(latestAps);
                    renderChannelRatingSummary();
                    if (showFullChannelRating) renderChannelRating();
                    renderApList();
                    if (apVirtualList != null) apVirtualList.syncViewportAsync();
                }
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
        int sec = ApLiveStore.getScanIntervalSec(ctx);
        if (scanIntervalBtn != null) {
            String txt = "间隔 " + ApLiveStore.formatScanIntervalShort(sec);
            if (!txt.equals(lastScanIntervalText)) {
                lastScanIntervalText = txt;
                scanIntervalBtn.setText(txt);
            }
        }
        if (throttleBadgeBtn != null) {
            boolean showThrottle = sec > 0 && sec < 30 && Boolean.TRUE.equals(ApLiveStore.getScanThrottleEnabled());
            int vis = showThrottle ? View.VISIBLE : View.GONE;
            if (throttleBadgeBtn.getVisibility() != vis) {
                throttleBadgeBtn.setVisibility(vis);
            }
        }
    }

    private void showThrottleGuideDialog() {
        new AlertDialog.Builder(ctx)
                .setTitle("系统扫描节流已启用")
                .setMessage("当前系统限制前台应用每 2 分钟最多主动扫描 4 次 Wi-Fi。如需启用 3 秒/5 秒/15 秒高频扫描，可在系统「开发者选项」中关闭「WLAN 扫描限制」。")
                .setPositiveButton("前往开发者选项", (d, w) -> openDeveloperSettings(ctx))
                .setNegativeButton("知道了", null)
                .show();
    }

    public static void openDeveloperSettings(Context ctx) {
        if (ctx == null) return;
        try {
            ctx.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Throwable t) {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignored) {
                Toast.makeText(ctx, "无法打开系统设置", Toast.LENGTH_SHORT).show();
            }
        }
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
        updateAccessBanner();
        Models.WifiConnectionInfo c = latestConn;
        if (!c.connected) {
            if (connDetailBtn != null) connDetailBtn.setVisibility(View.GONE);
            if (connDiagTv != null) connDiagTv.setVisibility(View.GONE);
            connKv.set("状态", "未连接", RFMath.COLOR_MUTED);
            connKv.set("周围 AP", String.valueOf(latestAps.size()), UiKit.TEXT_PRIMARY);
            connKv.hideUnused("状态", "周围 AP");
            return;
        }
        Models.WifiApInfo cap = findConnectedAp(c, latestAps);
        if (connDetailBtn != null) {
            connDetailBtn.setVisibility(cap != null ? View.VISIBLE : View.GONE);
        }

        int coCh = countCoChannelAps(c.channel, c.band, c.bssid);
        String vendorStr = isDisplayableVendor(c.vendor) ? c.vendor
                : (cap != null && isDisplayableVendor(cap.vendor) ? cap.vendor : "");
        boolean hasVendor = !vendorStr.isEmpty();
        String apNameStr = (cap != null && cap.apName != null) ? cap.apName.trim() : "";
        String apModelStr = (cap != null && cap.apModel != null) ? cap.apModel.trim() : "";
        boolean hasFluct = cap != null && cap.detectCount > 0 && cap.minRssiDbm <= cap.maxRssiDbm;
        boolean hasSs = cap != null && cap.spatialStreams > 0;
        boolean hasMaxMcs = cap != null && cap.maxMcsRateMbps > 0.0;
        String pmfStr = (cap != null && cap.pmfStatus != null) ? cap.pmfStatus.trim() : "";
        boolean hasPmf = !pmfStr.isEmpty() && !"--".equals(pmfStr);
        String roamProtoStr = formatRoamingProtocols(cap);
        boolean hasRoamProto = !roamProtoStr.isEmpty();

        String mldMac = (c.mldMac != null && !c.mldMac.isEmpty()) ? c.mldMac
                : (cap != null && cap.mldMac != null ? cap.mldMac : "");
        int mloLinkId = c.mloLinkId >= 0 ? c.mloLinkId : (cap != null ? cap.mloLinkId : -1);
        boolean hasMld = !mldMac.isEmpty();
        boolean hasPuncture = cap != null && cap.puncturedBitmap != 0;
        boolean hasBssColor = cap != null && cap.bssColor > 0;
        boolean hasRtt = cap != null && cap.has80211mc;

        List<String> activeKeys = new ArrayList<>(24);

        connKv.set("SSID", c.ssid, UiKit.ACCENT_CYAN);
        activeKeys.add("SSID");
        connKv.set("BSSID", c.bssid, 0);
        activeKeys.add("BSSID");
        if (hasVendor) {
            connKv.set("厂商", vendorStr, 0);
            activeKeys.add("厂商");
        }
        if (!apNameStr.isEmpty()) {
            connKv.set("AP 名称", apNameStr, 0);
            activeKeys.add("AP 名称");
        }
        if (!apModelStr.isEmpty()) {
            connKv.set("AP 型号", apModelStr, 0);
            activeKeys.add("AP 型号");
        }

        if (c.rssiDbm > -127) {
            connKv.set("信号", c.rssiDbm + " dBm (" + RFMath.wifiSignalQualityPercent(c.rssiDbm) + "%)",
                    RFMath.wifiRssiColor(c.rssiDbm));
        } else {
            connKv.set("信号", "--", RFMath.COLOR_MUTED);
        }
        activeKeys.add("信号");
        if (hasFluct) {
            connKv.set("信号波动\n(Min/Avg/Max)",
                    String.format(Locale.US, "%d / %d / %d dBm", cap.minRssiDbm, cap.avgRssiDbm, cap.maxRssiDbm), 0);
            activeKeys.add("信号波动\n(Min/Avg/Max)");
        }

        String chStr = c.channel > 0
                ? (c.channel + " · " + c.band + (c.frequencyMHz > 0 ? (" (" + c.frequencyMHz + " MHz)") : ""))
                : (c.frequencyMHz > 0 ? (c.frequencyMHz + " MHz") : "--");
        connKv.set("信道", chStr, 0);
        activeKeys.add("信道");
        connKv.set("频宽", c.channelWidthMHz > 0 ? (c.channelWidthMHz + " MHz") : "--", 0);
        activeKeys.add("频宽");

        String rateStr = formatConnectionRate(c.txLinkSpeedMbps, c.rxLinkSpeedMbps, c.maxSupportedTxMbps, c.maxSupportedRxMbps);
        connKv.set("速率 (TX/RX)", rateStr, UiKit.ACCENT_GREEN);
        activeKeys.add("速率 (TX/RX)");
        if (hasSs) {
            String ssVal = cap.spatialStreams + " SS"
                    + (cap.guardInterval != null && !cap.guardInterval.isEmpty() ? (" · GI " + cap.guardInterval) : "");
            connKv.set("空间流", ssVal, 0);
            activeKeys.add("空间流");
        }
        if (hasMaxMcs) {
            connKv.set("最高 MCS 速率", WifiIeParser.formatRateMbps(cap.maxMcsRateMbps), 0);
            activeKeys.add("最高 MCS 速率");
        }

        connKv.set("标准", c.standard, 0);
        activeKeys.add("标准");
        connKv.set("加密", c.security, 0);
        activeKeys.add("加密");
        if (hasPmf) {
            connKv.set("PMF (802.11w)", pmfStr, 0);
            activeKeys.add("PMF (802.11w)");
        }
        if (hasRoamProto) {
            connKv.set("漫游协议", roamProtoStr, UiKit.ACCENT_CYAN);
            activeKeys.add("漫游协议");
        }
        if (hasMld) {
            connKv.set("Wi-Fi 7 MLD", mldMac + (mloLinkId >= 0 ? ("\nLink " + mloLinkId) : ""), UiKit.ACCENT_CYAN);
            activeKeys.add("Wi-Fi 7 MLD");
        }
        if (hasPuncture) {
            connKv.set("Wi-Fi 7 打孔", WifiIeParser.formatPuncturedBitmap(cap.puncturedBitmap), 0xFFF59E0B);
            activeKeys.add("Wi-Fi 7 打孔");
        }
        if (hasBssColor) {
            String bcVal = String.valueOf(cap.bssColor)
                    + (cap.bssColorDisabled ? " (禁用)" : (cap.bssColorConflict ? " (同频冲突)" : ""));
            connKv.set("BSS 着色", bcVal, cap.bssColorConflict ? 0xFFEF4444 : UiKit.ACCENT_CYAN);
            activeKeys.add("BSS 着色");
        }
        if (hasRtt) {
            connKv.set("802.11mc RTT", "支持", UiKit.ACCENT_GREEN);
            activeKeys.add("802.11mc RTT");
        }

        if (c.channel > 0) {
            connKv.set("同频干扰", coCh + " 个", coCh <= 2 ? RFMath.COLOR_EXCELLENT : RFMath.COLOR_POOR);
        } else {
            connKv.set("同频干扰", "--", RFMath.COLOR_MUTED);
        }
        activeKeys.add("同频干扰");
        int utilPct = c.channelUtilPct >= 0 ? c.channelUtilPct : (cap != null ? cap.channelUtilPct : -1);
        int staCnt = c.stationCount >= 0 ? c.stationCount : (cap != null ? cap.stationCount : -1);
        String qbssStr = formatQbssLoad(utilPct, staCnt);
        int qbssCol = utilPct > 75 ? RFMath.COLOR_POOR
                : (utilPct > 50 ? RFMath.COLOR_FAIR : (utilPct >= 0 ? RFMath.COLOR_EXCELLENT : UiKit.TEXT_SUB));
        connKv.set("QBSS 负载", qbssStr, qbssCol);
        activeKeys.add("QBSS 负载");
        WifiIeParser.RoamMarginInfo rm = WifiIeParser.computeRoamMargin(c, latestAps);
        connKv.set("漫游余量", rm.summary, rm.stickyWarning ? 0xFFF59E0B : (rm.peerCount > 0 ? UiKit.ACCENT_CYAN : UiKit.TEXT_SUB));
        activeKeys.add("漫游余量");

        connKv.set("IP", c.ipv4, 0);
        activeKeys.add("IP");
        connKv.set("网关", c.gateway, 0);
        activeKeys.add("网关");
        String dnsStr = (c.dns != null && c.dns.contains(", ")) ? c.dns.replace(", ", "\n") : c.dns;
        connKv.set("DNS", dnsStr, 0);
        activeKeys.add("DNS");

        connKv.hideUnused(activeKeys.toArray(new String[0]));

        if (connDiagTv != null) {
            List<String> diagDetails = cap != null ? WifiIeParser.buildDiagDetails(cap) : Collections.emptyList();
            if (diagDetails.isEmpty()) {
                connDiagTv.setVisibility(View.GONE);
            } else {
                StringBuilder dsb = new StringBuilder();
                for (int i = 0; i < diagDetails.size(); i++) {
                    if (i > 0) dsb.append("\n");
                    dsb.append("• ").append(diagDetails.get(i));
                }
                connDiagTv.setText(dsb.toString());
                connDiagTv.setVisibility(View.VISIBLE);
            }
        }
    }

    public static Models.WifiApInfo findConnectedAp(Models.WifiConnectionInfo conn, List<Models.WifiApInfo> aps) {
        if (conn == null || !conn.connected || aps == null || aps.isEmpty()) return null;
        if (conn.bssid != null && !conn.bssid.isEmpty()) {
            for (Models.WifiApInfo ap : aps) {
                if (ap != null && ap.bssid != null && ap.bssid.equalsIgnoreCase(conn.bssid)) {
                    return ap;
                }
            }
        }
        for (Models.WifiApInfo ap : aps) {
            if (ap != null && ap.isConnected) return ap;
        }
        return null;
    }

    public static String formatRoamingProtocols(Models.WifiApInfo ap) {
        if (ap == null) return "";
        StringBuilder sb = new StringBuilder();
        if (ap.has11k) sb.append("11k");
        if (ap.has11v) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append("11v");
        }
        if (ap.has11r) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append("11r");
        }
        return sb.length() > 0 ? ("802." + sb) : "";
    }

    private void updateAccessBanner() {
        if (accessBannerCard == null || accessBannerTv == null) return;
        boolean wifiOn = true;
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) wifiOn = wm.isWifiEnabled();
        } catch (Throwable ignored) {}
        WifiCollector.WifiAccessState st = WifiCollector.diagnoseAccess(ctx, wifiOn);
        Models.WifiConnectionInfo c = latestConn;
        boolean connRedacted = c != null && c.connected
                && ("--".equals(c.bssid) || (c.ssid != null && c.ssid.startsWith("需")) || "系统限制读取 SSID".equals(c.ssid));
        boolean emptyScans = latestAps == null || latestAps.isEmpty();

        if (!st.hasFineLocation) {
            accessBannerTv.setText(st.hasCoarseOnly
                    ? "当前仅授予了「大致/模糊位置」，Android 12+ 扫描 Wi-Fi 与读取 SSID 必须开启「精确位置」。"
                    : "未授予「精确定位」权限，无法扫描周围 AP 或读取完整 Wi-Fi 连接信息。");
            accessPrimaryBtn.setText(st.hasCoarseOnly ? "申请精确位置" : "授予权限");
            accessPrimaryBtn.setVisibility(View.VISIBLE);
            accessPrimaryBtn.setOnClickListener(v -> { if (host != null) host.onRequestPermissions(); });
            accessSecondaryBtn.setText("应用权限设置");
            accessSecondaryBtn.setVisibility(View.VISIBLE);
            accessSecondaryBtn.setOnClickListener(v -> openAppSettings());
            accessBannerCard.setVisibility(View.VISIBLE);
        } else if (!st.locationServiceEnabled) {
            accessBannerTv.setText("系统「位置信息」总开关未开启。即使已授予定位权限，Android 仍会拦截 Wi-Fi 扫描与 SSID 读取。");
            accessPrimaryBtn.setText("开启位置信息");
            accessPrimaryBtn.setVisibility(View.VISIBLE);
            accessPrimaryBtn.setOnClickListener(v -> openLocationSettings());
            accessSecondaryBtn.setVisibility(View.GONE);
            accessBannerCard.setVisibility(View.VISIBLE);
        } else if (st.wifiEnabled && (emptyScans || connRedacted)) {
            accessBannerTv.setText("已授予定位权限且位置服务已开启，但系统仍未返回 AP/SSID。MIUI 等系统请检查：应用权限中已开启「精确位置」、关闭「空白通行证/模糊定位」，并开启系统「WLAN 扫描」。");
            accessPrimaryBtn.setText("应用权限设置");
            accessPrimaryBtn.setVisibility(View.VISIBLE);
            accessPrimaryBtn.setOnClickListener(v -> openAppSettings());
            accessSecondaryBtn.setText("重新扫描");
            accessSecondaryBtn.setVisibility(View.VISIBLE);
            accessSecondaryBtn.setOnClickListener(v -> { if (host != null) host.onTriggerWifiScan(); });
            accessBannerCard.setVisibility(View.VISIBLE);
        } else {
            accessBannerCard.setVisibility(View.GONE);
        }
    }

    private void openLocationSettings() {
        try {
            ctx.startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        } catch (Throwable ignored) {}
    }

    private void openAppSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", ctx.getPackageName(), null));
            ctx.startActivity(i);
        } catch (Throwable ignored) {}
    }

    public static boolean isDisplayableVendor(String vendor) {
        if (vendor == null) return false;
        String v = vendor.trim();
        if (v.isEmpty() || "--".equals(v) || "未知".equals(v)) return false;
        return !v.contains("随机") && !v.contains("本地 MAC");
    }

    public static String formatConnectionRate(int tx, int rx, int maxTx, int maxRx) {
        if (tx > 0 && rx > 0) {
            String base = tx + " / " + rx + " Mbps";
            if (maxTx >= tx && maxRx >= rx) {
                return base + "\n上限 " + maxTx + " / " + maxRx + " Mbps";
            }
            return base;
        }
        if (tx > 0) {
            return maxTx >= tx ? (tx + " Mbps\n上限 " + maxTx + " Mbps") : (tx + " Mbps");
        }
        if (rx > 0) {
            return maxRx >= rx ? (rx + " Mbps\n上限 " + maxRx + " Mbps") : (rx + " Mbps");
        }
        return "--";
    }

    public static String formatQbssLoad(int utilPct, int staCount) {
        if (utilPct >= 0 && staCount >= 0) {
            return String.format(Locale.US, "利用率 %d%% · 终端 %d", utilPct, staCount);
        }
        if (utilPct >= 0) {
            return String.format(Locale.US, "利用率 %d%%", utilPct);
        }
        if (staCount >= 0) {
            return String.format(Locale.US, "终端 %d", staCount);
        }
        return "未广播";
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
        final int seq = listSeq.incrementAndGet();
        if (latestAps.isEmpty()) {
            apSummaryTv.setText("0");
            apEmptyTv.setVisibility(View.VISIBLE);
            currentOrderedAps = Collections.emptyList();
            if (apVirtualList != null) apVirtualList.setItems(currentOrderedAps);
            return;
        }
        final List<Models.WifiApInfo> snap = new ArrayList<>(latestAps);
        final int sortM = apSortMode;
        final boolean s24 = listShow24;
        final boolean s56 = listShow56;
        final String kw = filterKeyword;
        final int sec = filterSec;
        final int minR = filterMinRssi;
        final boolean onlyNoted = filterOnlyNoted;
        final boolean onlyTracked = filterOnlyTracked;
        final Set<String> trackedSnap = onlyTracked ? new HashSet<>(trackedBssids) : Collections.emptySet();
        try {
            bgExecutor.execute(() -> {
                if (seq != listSeq.get()) return;
                int c24 = 0, c5 = 0, c6 = 0;
                for (Models.WifiApInfo ap : snap) {
                    if ("2.4G".equals(ap.band)) c24++;
                    else if ("5G".equals(ap.band)) c5++;
                    else if ("6G".equals(ap.band)) c6++;
                }
                List<Models.WifiApInfo> ordered = filterAndSortAps(snap, sortM, s24, s56, kw, sec, minR);
                if (onlyNoted || onlyTracked) {
                    List<Models.WifiApInfo> narrowed = new ArrayList<>();
                    for (Models.WifiApInfo ap : ordered) {
                        if (onlyNoted && (ap.annotation == null || ap.annotation.isEmpty())) continue;
                        if (onlyTracked && (ap.bssid == null || !trackedSnap.contains(ap.bssid.toUpperCase(Locale.US)))) continue;
                        narrowed.add(ap);
                    }
                    ordered = narrowed;
                }
                final List<Models.WifiApInfo> immutable = Collections.unmodifiableList(ordered);
                final String summary = String.format(Locale.US, "%d (2.4:%d 5/6:%d)", immutable.size(), c24, c5 + c6);
                if (seq != listSeq.get()) return;
                mainHandler.post(() -> {
                    if (seq != listSeq.get()) return;
                    apSummaryTv.setText(summary);
                    currentOrderedAps = immutable;
                    apEmptyTv.setVisibility(immutable.isEmpty() ? View.VISIBLE : View.GONE);
                    if (apVirtualList != null) {
                        apVirtualList.setItems(immutable);
                    }
                });
            });
        } catch (Throwable ignored) {}
    }

    private ApRowHolder createApRowHolder() {
        if (compactApList) {
            return createCompactApRowHolder();
        }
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
        row.setBaselineAligned(false);
        row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        int ph = UiKit.dp(ctx, 5);
        int pv = UiKit.dp(ctx, 4);
        row.setPadding(ph, pv, ph, pv);

        // Col 1: SSID + BSSID
        LinearLayout c1 = new LinearLayout(ctx);
        c1.setOrientation(LinearLayout.VERTICAL);
        c1.setGravity(Gravity.CENTER_VERTICAL);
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
        c2.setGravity(Gravity.CENTER_VERTICAL);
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
        cFreq.setGravity(Gravity.CENTER_VERTICAL);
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
        c3.setGravity(Gravity.CENTER_VERTICAL);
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
        c4.setGravity(Gravity.CENTER_VERTICAL);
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

    private TextView compactRowCell(int widthDp, int gravity, int color, float sp, Typeface tf, int maxLines) {
        TextView tv = new TextView(ctx);
        if (color != 0) tv.setTextColor(color);
        tv.setTextSize(sp);
        if (tf != null) tv.setTypeface(tf);
        tv.setIncludeFontPadding(false);
        tv.setGravity(gravity | Gravity.CENTER_VERTICAL);
        tv.setMaxLines(maxLines);
        if (maxLines == 1) {
            tv.setEllipsize(TextUtils.TruncateAt.END);
        }
        int pad = UiKit.dp(ctx, 2);
        tv.setPadding(pad, 0, pad, 0);
        tv.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(ctx, widthDp), ViewGroup.LayoutParams.WRAP_CONTENT));
        return tv;
    }

    private ApRowHolder createCompactApRowHolder() {
        LinearLayout wrapper = new LinearLayout(ctx);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        View sep = new View(ctx);
        sep.setBackgroundColor(UiKit.BORDER_COLOR);
        sep.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 1)));
        sep.setVisibility(View.GONE);
        wrapper.addView(sep);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int ph = UiKit.dp(ctx, 3);
        int pv = UiKit.dp(ctx, 1);
        row.setPadding(ph, pv, ph, pv);

        TextView tSsid = compactRowCell(COMPACT_COL_DP[0], Gravity.START, 0, 10f, Typeface.DEFAULT_BOLD, Integer.MAX_VALUE);
        TextView tBssid = compactRowCell(COMPACT_COL_DP[1], Gravity.START, UiKit.TEXT_SUB, 8.5f, Typeface.MONOSPACE, Integer.MAX_VALUE);
        TextView tCh = compactRowCell(COMPACT_COL_DP[2], Gravity.CENTER, UiKit.ACCENT_CYAN, 9.5f, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), 1);
        TextView tBw = compactRowCell(COMPACT_COL_DP[3], Gravity.CENTER, UiKit.TEXT_SUB, 9f, Typeface.MONOSPACE, 1);
        TextView tFreq = compactRowCell(COMPACT_COL_DP[4], Gravity.CENTER, UiKit.TEXT_PRIMARY, 9.5f, Typeface.MONOSPACE, 1);
        TextView tBand = compactRowCell(COMPACT_COL_DP[5], Gravity.CENTER, UiKit.TEXT_SUB, 9f, Typeface.MONOSPACE, 1);
        TextView tRssi = compactRowCell(COMPACT_COL_DP[6], Gravity.END, 0, 10f, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), 1);
        TextView tSec = compactRowCell(COMPACT_COL_DP[7], Gravity.END, UiKit.TEXT_PRIMARY, 9f, Typeface.MONOSPACE, Integer.MAX_VALUE);
        TextView tMeta = compactRowCell(COMPACT_COL_DP[8], Gravity.END, UiKit.TEXT_SUB, 8.5f, Typeface.MONOSPACE, Integer.MAX_VALUE);

        row.addView(tSsid);
        row.addView(tBssid);
        row.addView(tCh);
        row.addView(tBw);
        row.addView(tFreq);
        row.addView(tBand);
        row.addView(tRssi);
        row.addView(tSec);
        row.addView(tMeta);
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
        h.sep.setVisibility(showSep ? View.VISIBLE : (compactApList ? View.GONE : View.INVISIBLE));
        int bg = ap.isConnected ? 0xFF132A2E : ((idx % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
        h.row.setBackgroundColor(bg);
        h.row.setAlpha(ap.stale ? 0.55f : 1.0f);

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
        return filterAndSortAps(src, sortMode, show24, show56, "", 0, -120);
    }

    public static List<Models.WifiApInfo> filterAndSortAps(
            List<Models.WifiApInfo> src, int sortMode, boolean show24, boolean show56,
            String keyword, int secFilter, int minRssiDbm) {
        List<Models.WifiApInfo> filtered = new ArrayList<>();
        String kw = keyword != null ? keyword.trim().toLowerCase(Locale.US) : "";
        if (src != null) {
            for (Models.WifiApInfo ap : src) {
                boolean is24 = "2.4G".equals(ap.band);
                boolean is56 = "5G".equals(ap.band) || "6G".equals(ap.band);
                if (!((is24 && show24) || (is56 && show56))) continue;
                if (minRssiDbm > -120 && ap.rssiDbm < minRssiDbm) continue;
                if (secFilter != 0 && !matchesSecurityFilter(ap.security, secFilter)) continue;
                if (!kw.isEmpty() && !matchesKeyword(ap, kw)) continue;
                filtered.add(ap);
            }
        }
        return sortAps(filtered, sortMode);
    }

    private static boolean matchesSecurityFilter(String sec, int secFilter) {
        String s = sec != null ? sec.toUpperCase(Locale.US) : "";
        if (secFilter == 1) {
            return s.isEmpty() || s.contains("OPEN") || s.contains("开放") || s.equals("OWE");
        } else if (secFilter == 2) {
            return s.contains("WPA2");
        } else if (secFilter == 3) {
            return s.contains("WPA3");
        }
        return true;
    }

    private static boolean matchesKeyword(Models.WifiApInfo ap, String kwLower) {
        if (ap.ssid != null && ap.ssid.toLowerCase(Locale.US).contains(kwLower)) return true;
        if (ap.bssid != null && ap.bssid.toLowerCase(Locale.US).contains(kwLower)) return true;
        if (ap.vendor != null && ap.vendor.toLowerCase(Locale.US).contains(kwLower)) return true;
        if (ap.annotation != null && ap.annotation.toLowerCase(Locale.US).contains(kwLower)) return true;
        if (ap.apName != null && ap.apName.toLowerCase(Locale.US).contains(kwLower)) return true;
        return false;
    }

    private static int compareActiveThenRssi(Models.WifiApInfo a, Models.WifiApInfo b) {
        if (a.stale != b.stale) return a.stale ? 1 : -1;
        return Integer.compare(b.rssiDbm, a.rssiDbm);
    }

    private static List<Models.WifiApInfo> sortAps(List<Models.WifiApInfo> filtered, int sortMode) {
        if (sortMode == 0) {
            List<Models.WifiApInfo> ordered = new ArrayList<>(filtered);
            Collections.sort(ordered, WifiPageController::compareActiveThenRssi);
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
                Collections.sort(g, WifiPageController::compareActiveThenRssi);
            }
            Collections.sort(groupList, (g1, g2) -> compareActiveThenRssi(g1.get(0), g2.get(0)));
            List<Models.WifiApInfo> ordered = new ArrayList<>(filtered.size());
            for (List<Models.WifiApInfo> g : groupList) ordered.addAll(g);
            return ordered;
        } else {
            Map<String, Models.WifiApInfo> bestBySsid = new LinkedHashMap<>();
            for (Models.WifiApInfo ap : filtered) {
                Models.WifiApInfo cur = bestBySsid.get(ap.ssid);
                if (cur == null || compareActiveThenRssi(ap, cur) < 0) bestBySsid.put(ap.ssid, ap);
            }
            List<Models.WifiApInfo> ordered = new ArrayList<>(bestBySsid.values());
            Collections.sort(ordered, WifiPageController::compareActiveThenRssi);
            return ordered;
        }
    }

    private void openDetailedApPage() {
        ApLiveStore.update(latestAps);
        ApLiveStore.setDetailTableVisible(true);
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
        if (ap.macGroupId > 0) {
            int sibs = 0;
            if (allAps != null) {
                for (Models.WifiApInfo other : allAps) {
                    if (other.macGroupId == ap.macGroupId) sibs++;
                }
            }
            box.addView(UiKit.kvRow(ctx, "物理 AP 组",
                    "#" + ap.macGroupId + (sibs > 1 ? (" (同设备 " + sibs + " 个 BSSID)") : ""),
                    UiKit.ACCENT_CYAN));
        }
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
                String.format(Locale.US, "%d dBm · 约 %.1f m", ap.rssiDbm, estDist),
                RFMath.wifiRssiColor(ap.rssiDbm)));
        box.addView(UiKit.kvRow(ctx, "信号质量", ap.signalPct + "%", RFMath.wifiRssiColor(ap.rssiDbm)));
        if (ap.detectCount > 0 && ap.minRssiDbm <= ap.maxRssiDbm) {
            box.addView(UiKit.kvRow(ctx, "信号波动\n(Min/Avg/Max)",
                    String.format(Locale.US, "%d / %d / %d dBm",
                            ap.minRssiDbm, ap.avgRssiDbm, ap.maxRssiDbm), 0));
        }
        if (ap.detectCount > 0) {
            String cntVal = ap.detectCount + " 次";
            if (ap.sessionScans > 0) {
                cntVal = ap.detectPct + "% (" + ap.detectCount + "/" + ap.sessionScans + ")";
            }
            if (ap.stale) cntVal += " · 暂未检出";
            box.addView(UiKit.kvRow(ctx, "检出率", cntVal, ap.stale ? RFMath.COLOR_FAIR : 0));
        }
        if (ap.firstSeenMs > 0L && ap.lastSeenMs > 0L) {
            SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
            box.addView(UiKit.kvRow(ctx, "首次 / 末次",
                    fmt.format(new Date(ap.firstSeenMs)) + " / " + fmt.format(new Date(ap.lastSeenMs)), 0));
        }
        box.addView(UiKit.kvRow(ctx, "同频干扰", co + " 个同频 AP", co <= 2 ? RFMath.COLOR_EXCELLENT : RFMath.COLOR_POOR));

        addDetailSectionTitleStatic(ctx, box, "射频参数");
        box.addView(UiKit.kvRow(ctx, "频段", valOrDash(ap.band), 0));
        box.addView(UiKit.kvRow(ctx, "主信道", String.valueOf(ap.channel), 0));
        if (ap.channelRange != null && !ap.channelRange.isEmpty()) {
            box.addView(UiKit.kvRow(ctx, "信道范围", ap.channelRange, 0));
        }
        box.addView(UiKit.kvRow(ctx, "中心信道", ap.centerChannel > 0 ? String.valueOf(ap.centerChannel) : "--", 0));
        box.addView(UiKit.kvRow(ctx, "辅助信道", valOrDash(ap.secondaryChannel), 0));
        int cf = ap.centerFreqMHz > 0 ? ap.centerFreqMHz : ap.frequencyMHz;
        box.addView(UiKit.kvRow(ctx, "中心频率", cf > 0 ? (cf + " MHz") : "--", 0));
        box.addView(UiKit.kvRow(ctx, "频宽", ap.channelWidthMHz > 0 ? (ap.channelWidthMHz + " MHz") : "--", 0));
        box.addView(UiKit.kvRow(ctx, "Guard Interval", valOrDash(ap.guardInterval), 0));
        box.addView(UiKit.kvRow(ctx, "空间流", ap.spatialStreams > 0 ? (ap.spatialStreams + " SS") : "--", 0));
        box.addView(UiKit.kvRow(ctx, "最大发射功率", ap.maxPowerDbm != Integer.MIN_VALUE ? (ap.maxPowerDbm + " dBm") : "--", 0));

        addDetailSectionTitleStatic(ctx, box, "速率与协议");
        box.addView(UiKit.kvRow(ctx, "Wi-Fi 世代", valOrDash(ap.wifiGeneration), 0));
        box.addView(UiKit.kvRow(ctx, "802.11 协议", valOrDash(ap.type80211), 0));
        box.addView(UiKit.kvRow(ctx, "802.11 修订", valOrDash(ap.amendments), 0));
        box.addView(UiKit.kvRow(ctx, "最低 MCS 速率", WifiIeParser.formatRateMbps(ap.minMcsRateMbps), 0));
        box.addView(UiKit.kvRow(ctx, "最高 MCS 速率", WifiIeParser.formatRateMbps(ap.maxMcsRateMbps), 0));
        box.addView(UiKit.kvRow(ctx, "支持速率", ap.supportedRates.isEmpty() ? "--" : (ap.supportedRates + " Mbps"), 0));
        box.addView(UiKit.kvRow(ctx, "扩展支持速率", ap.extSupportedRates.isEmpty() ? "--" : (ap.extSupportedRates + " Mbps"), 0));
        box.addView(UiKit.kvRow(ctx, "基本速率集", ap.basicRateSet.isEmpty() ? "--" : (ap.basicRateSet + " Mbps"), 0));
        box.addView(UiKit.kvRow(ctx, "信道利用率", ap.channelUtilPct >= 0 ? ap.channelUtilPct + "%" : "--",
                ap.channelUtilPct > 75 ? RFMath.COLOR_POOR : (ap.channelUtilPct > 50 ? RFMath.COLOR_FAIR : 0)));
        box.addView(UiKit.kvRow(ctx, "在线终端数", ap.stationCount >= 0 ? String.valueOf(ap.stationCount) : "--", 0));

        addDetailSectionTitleStatic(ctx, box, "安全与加密");
        box.addView(UiKit.kvRow(ctx, "加密方式", valOrDash(ap.security), 0));
        box.addView(UiKit.kvRow(ctx, "Group Cipher", valOrDash(ap.groupCipher), 0));
        box.addView(UiKit.kvRow(ctx, "Pairwise Cipher", valOrDash(ap.pairwiseCipher), 0));
        box.addView(UiKit.kvRow(ctx, "AKM Suite", valOrDash(ap.akmSuite), 0));
        box.addView(UiKit.kvRow(ctx, "PMF (802.11w)", valOrDash(ap.pmfStatus), 0));
        if (ap.mldMac != null && !ap.mldMac.isEmpty()) {
            String mloVal = ap.mldMac
                    + (ap.mloLinkId >= 0 ? (" · Link " + ap.mloLinkId) : "")
                    + (ap.mloAffiliatedCount > 0 ? (" · " + ap.mloAffiliatedCount + "链路") : "");
            box.addView(UiKit.kvRow(ctx, "Wi-Fi 7 MLO", mloVal, UiKit.ACCENT_CYAN));
        }
        if (ap.has80211mc) {
            box.addView(UiKit.kvRow(ctx, "802.11mc RTT", "支持", UiKit.ACCENT_GREEN));
        }
        if (ap.bssColor > 0) {
            String bcVal = String.valueOf(ap.bssColor) + (ap.bssColorDisabled ? " (禁用)" : (ap.bssColorConflict ? " (同频冲突)" : ""));
            box.addView(UiKit.kvRow(ctx, "BSS 着色", bcVal, ap.bssColorConflict ? 0xFFEF4444 : UiKit.ACCENT_CYAN));
        }
        if (ap.rsnxFlags != null && !ap.rsnxFlags.isEmpty()) {
            box.addView(UiKit.kvRow(ctx, "RSNXE", ap.rsnxFlags, UiKit.ACCENT_GREEN));
        }
        if (ap.puncturedBitmap != 0) {
            box.addView(UiKit.kvRow(ctx, "Wi-Fi 7 打孔", WifiIeParser.formatPuncturedBitmap(ap.puncturedBitmap), 0xFFF59E0B));
        }
        if (ap.spatialReuseInfo != null && !ap.spatialReuseInfo.isEmpty()) {
            box.addView(UiKit.kvRow(ctx, "空间复用 (SR)", ap.spatialReuseInfo, UiKit.ACCENT_CYAN));
        }
        if (ap.wpsLocked) {
            box.addView(UiKit.kvRow(ctx, "WPS 锁定", "已锁定", UiKit.ACCENT_GREEN));
        }
        if (ap.ieCount > 0) {
            box.addView(UiKit.kvRow(ctx, "IE 统计", ap.ieCount + " 项 / " + ap.ieTotalBytes + " B", UiKit.TEXT_SUB));
        }
        List<String> diagDetails = WifiIeParser.buildDiagDetails(ap);
        if (!diagDetails.isEmpty()) {
            addDetailSectionTitleStatic(ctx, box, "诊断提示");
            StringBuilder dsb = new StringBuilder();
            for (int i = 0; i < diagDetails.size(); i++) {
                if (i > 0) dsb.append("\n\n");
                dsb.append("• ").append(diagDetails.get(i));
            }
            TextView diagTv = new TextView(ctx);
            diagTv.setText(dsb.toString());
            diagTv.setTextColor(0xFFFDE68A);
            diagTv.setTextSize(11.5f);
            diagTv.setLineSpacing(UiKit.dp(ctx, 2), 1.05f);
            diagTv.setTextIsSelectable(true);
            diagTv.setBackground(UiKit.roundedBg(ctx, 0xFF292112, 0xFF78350F, 6));
            int dp = UiKit.dp(ctx, 10);
            diagTv.setPadding(dp, dp, dp, dp);
            box.addView(diagTv);
        }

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

        // Action bar: Export Beacon PCAP + Raw IE Inspector toggle
        LinearLayout actionRow = new LinearLayout(ctx);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 4));
        HorizontalScrollView actHsv = new HorizontalScrollView(ctx);
        actHsv.setHorizontalScrollBarEnabled(false);
        LinearLayout actInner = new LinearLayout(ctx);
        actInner.setOrientation(LinearLayout.HORIZONTAL);
        final Button locBtn = UiKit.chipButton(ctx, ApLocatorBeep.isTargeting(ap.bssid) ? "停止寻源" : "声学寻源", ApLocatorBeep.isTargeting(ap.bssid));
        locBtn.setOnClickListener(v -> {
            if (ApLocatorBeep.isTargeting(ap.bssid)) {
                ApLocatorBeep.stop();
                locBtn.setText("声学寻源");
                locBtn.setTextColor(UiKit.TEXT_PRIMARY);
                locBtn.setBackground(UiKit.roundedBg(ctx, UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
                Toast.makeText(ctx, "已停止声学寻源", Toast.LENGTH_SHORT).show();
            } else {
                ApLocatorBeep.start(ap.bssid, ap.ssid, ap.rssiDbm);
                locBtn.setText("停止寻源");
                locBtn.setTextColor(UiKit.BG_DARK);
                locBtn.setBackground(UiKit.roundedBg(ctx, UiKit.ACCENT_CYAN, UiKit.BORDER_COLOR, 6));
                Toast.makeText(ctx, "已开启声学寻源（越近音越高越密）", Toast.LENGTH_SHORT).show();
            }
        });
        actInner.addView(locBtn);

        Button cmpBtn = UiKit.chipButton(ctx, "对比 AP", false);
        cmpBtn.setOnClickListener(v -> ApDiffDialog.showPickerAndDiff(ctx, ap, ApLiveStore.getLatest()));
        actInner.addView(cmpBtn);

        Button copyParamBtn = UiKit.chipButton(ctx, "复制参数", false);
        copyParamBtn.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("AP_Report", WifiIeParser.formatApTextReport(ap)));
                Toast.makeText(ctx, "已复制 AP 参数报告", Toast.LENGTH_SHORT).show();
            }
        });
        actInner.addView(copyParamBtn);

        if (ap.has80211mc) {
            Button rttBtn = UiKit.chipButton(ctx, "RTT 测距", false);
            rttBtn.setTextColor(UiKit.ACCENT_GREEN);
            rttBtn.setOnClickListener(v -> WifiRttDialog.show(ctx, ap));
            actInner.addView(rttBtn);
        }

        Button pcapBtn = UiKit.chipButton(ctx, "导出 Beacon (.pcap)", false);
        pcapBtn.setTextColor(UiKit.ACCENT_CYAN);
        pcapBtn.setOnClickListener(v -> exportSingleApPcap(ctx, ap));
        actInner.addView(pcapBtn);
        actHsv.addView(actInner);
        actionRow.addView(actHsv);

        final int rawCount = ap.rawIes != null ? ap.rawIes.size() : 0;
        final LinearLayout rawIeContainer = new LinearLayout(ctx);
        rawIeContainer.setOrientation(LinearLayout.VERTICAL);
        rawIeContainer.setVisibility(View.GONE);
        if (rawCount > 0) {
            final Button ieToggleBtn = UiKit.chipButton(ctx, "原始 IE (" + rawCount + ") ▸", false);
            final boolean[] built = {false};
            ieToggleBtn.setOnClickListener(v -> {
                boolean show = rawIeContainer.getVisibility() != View.VISIBLE;
                if (show && !built[0]) {
                    built[0] = true;
                    populateRawIeInspector(ctx, rawIeContainer, ap.rawIes);
                }
                rawIeContainer.setVisibility(show ? View.VISIBLE : View.GONE);
                ieToggleBtn.setText("原始 IE (" + rawCount + ") " + (show ? "▾" : "▸"));
            });
            actionRow.addView(ieToggleBtn);
        }
        box.addView(actionRow);
        if (rawCount > 0) {
            box.addView(rawIeContainer);
        }

        sv.addView(box);
        return sv;
    }

    public static void exportSingleApPcap(Context ctx, Models.WifiApInfo ap) {
        if (ctx == null || ap == null) return;
        try {
            byte[] pcap = PcapExporter.buildBeaconPcap(Collections.singletonList(ap));
            String safeMac = ap.bssid != null ? ap.bssid.replace(":", "") : "ap";
            Models.ExportResult res = SnapshotManager.exportBytes(
                    ctx, "ivvifi_beacon_" + safeMac, "pcap", "application/vnd.tcpdump.pcap", pcap);
            Toast.makeText(ctx, res.success ? ("已导出: " + res.displayPath) : res.displayPath, Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(ctx, "导出 PCAP 失败", Toast.LENGTH_SHORT).show();
        }
    }

    private static void populateRawIeInspector(Context ctx, LinearLayout container, List<Models.RawIeEntry> ies) {
        final StringBuilder fullHex = new StringBuilder();
        for (int i = 0; i < ies.size(); i++) {
            Models.RawIeEntry ie = ies.get(i);
            int len = ie.payload != null ? ie.payload.length : 0;
            String idTag = ie.id == 255 ? ("255/" + ie.idExt) : String.valueOf(ie.id);
            String title = String.format(Locale.US, "[%s] %s (%dB)",
                    idTag, WifiIeParser.ieName(ie.id, ie.idExt), len);
            String hex = WifiIeParser.formatHex(ie.payload, 64);
            fullHex.append(title).append('\n').append(hex).append('\n');

            LinearLayout item = new LinearLayout(ctx);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setBackgroundColor((i % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
            int ip = UiKit.dp(ctx, 6);
            item.setPadding(ip, UiKit.dp(ctx, 4), ip, UiKit.dp(ctx, 4));
            TextView tHdr = new TextView(ctx);
            tHdr.setText(title);
            tHdr.setTextColor(UiKit.ACCENT_CYAN);
            tHdr.setTextSize(10f);
            tHdr.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            TextView tHex = new TextView(ctx);
            tHex.setText(hex.isEmpty() ? "(空)" : hex);
            tHex.setTextColor(UiKit.TEXT_SUB);
            tHex.setTextSize(9.5f);
            tHex.setTypeface(Typeface.MONOSPACE);
            item.addView(tHdr);
            item.addView(tHex);
            container.addView(item);
        }
        Button copyAllBtn = UiKit.chipButton(ctx, "复制全部 IE Hex", false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiKit.dp(ctx, 6);
        copyAllBtn.setLayoutParams(lp);
        copyAllBtn.setOnClickListener(v -> {
            try {
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("RawIEs", fullHex.toString()));
                    Toast.makeText(ctx, "已复制全部原始 IE", Toast.LENGTH_SHORT).show();
                }
            } catch (Throwable ignored) {}
        });
        container.addView(copyAllBtn);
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

    public static void showWifiExportMenu(Context ctx, List<Models.WifiApInfo> aps) {
        if (ctx == null || aps == null || aps.isEmpty()) {
            if (ctx != null) Toast.makeText(ctx, "当前无热点可导出", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] opts = {"导出 CSV 表格 (.csv)", "导出 HTML 诊断报告 (.html)"};
        new AlertDialog.Builder(ctx)
                .setTitle("导出当前列表 (" + aps.size() + " AP)")
                .setItems(opts, (d, which) -> {
                    byte[] data = (which == 0) ? WifiIeParser.exportTableCsv(aps) : WifiIeParser.exportTableHtml(aps);
                    String prefix = (which == 0) ? "iVViFi_AP" : "iVViFi_Report";
                    String ext = (which == 0) ? "csv" : "html";
                    String mime = (which == 0) ? "text/csv" : "text/html";
                    Models.ExportResult res = SnapshotManager.exportBytes(ctx, prefix, ext, mime, data);
                    if (res != null && res.success) {
                        Toast.makeText(ctx, "已导出: " + res.displayPath, Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(ctx, "导出失败", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
