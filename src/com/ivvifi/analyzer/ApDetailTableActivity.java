package com.ivvifi.analyzer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Full-screen detailed AP table with orientation control, synchronized pause,
 * background polling, and drag-and-drop column customization.
 */
public class ApDetailTableActivity extends Activity {

    public static final String EXTRA_SORT_MODE = "sort_mode";
    public static final String EXTRA_SHOW_24 = "show_24";
    public static final String EXTRA_SHOW_56 = "show_56";

    private static final long POLL_INTERVAL_MS = 2000L;
    private static final String PREF_COLS = "ivvifi_detail_cols";
    private static final String KEY_COL_ORDER = "order_v1";
    private static final String KEY_COL_HIDDEN = "hidden_v1";
    private static final String KEY_ORIENT_MODE = "orient_v1";
    private static final String KEY_ROW_SPACING = "row_spacing_v1";
    private static final String KEY_COL_WIDTHS = "col_widths_v1";

    public static final int DEFAULT_ROW_SPACING_DP = 4;
    public static final int MIN_ROW_SPACING_DP = 0;
    public static final int MAX_ROW_SPACING_DP = 14;
    public static final int MIN_COL_WIDTH_DP = 32;
    public static final int MAX_COL_WIDTH_DP = 260;
    private static final int COL_WIDTH_STEP_DP = 6;

    private static final int ORIENT_AUTO = 0;
    private static final int ORIENT_PORTRAIT = 1;
    private static final int ORIENT_LANDSCAPE = 2;

    private static final int COL_SSID = 0;
    private static final int COL_RSSI = 6;
    private static final int COL_UTIL = 17;

    private static final int COL_MAC_GROUP = 33;
    private static final int[] MAC_GROUP_COLORS = {
            0xFF38BDF8, 0xFF4ADE80, 0xFFFBBF24, 0xFFC084FC,
            0xFFFB7185, 0xFF2DD4BF, 0xFFFB923C, 0xFFA3E635
    };

    private static final String[] COL_KEYS = {
            "ssid", "bssid", "vendor", "ap_name", "ap_model", "note",
            "rssi", "sig_pct",
            "band", "pri_ch", "ctr_ch", "sec_ch", "ctr_freq", "bw", "gi",
            "streams", "stations", "util", "min_mcs", "max_mcs",
            "supp_rates", "ext_rates", "basic_rates",
            "type_11", "amendments", "wifi_gen", "country", "bss_type",
            "security", "grp_cipher", "pw_cipher", "akm", "max_pwr",
            "mac_group", "rssi_range", "detect_cnt", "ch_range", "detect_pct", "bss_color", "ie_stats", "diag_badges"
    };

    private static final String[] COL_HEADERS = {
            "SSID", "BSSID", "厂商", "AP 名称", "AP 型号", "备注",
            "RSSI", "信号质量",
            "频段", "主信道", "中心信道", "辅助信道", "中心频率", "频宽", "Guard Interval",
            "空间流", "在线终端数", "信道利用率", "最低 MCS 速率", "最高 MCS 速率",
            "支持速率", "扩展支持速率", "基本速率集",
            "802.11 协议", "802.11 修订", "Wi-Fi 世代", "国家/地区", "BSS 类型",
            "加密方式", "Group Cipher", "Pairwise Cipher", "AKM Suite", "最大发射功率",
            "MAC 组", "信号波动", "检出次数", "信道范围", "检出率", "BSS 着色", "IE 统计", "诊断提示"
    };

    static final int[] COL_WIDTH_DP = {
            124, 114, 104, 96, 92, 96,
            60, 54,
            44, 48, 54, 64, 66, 58, 74,
            48, 64, 64, 76, 78,
            116, 104, 96,
            96, 92, 68, 58, 56,
            86, 82, 96, 98, 74,
            50, 84, 56, 60, 50, 64, 76, 120
    };

    private static final int[] COL_GRAVITY = {
            Gravity.START, Gravity.START, Gravity.START, Gravity.START, Gravity.START, Gravity.START,
            Gravity.END, Gravity.END,
            Gravity.CENTER, Gravity.CENTER, Gravity.CENTER, Gravity.CENTER, Gravity.END, Gravity.CENTER, Gravity.CENTER,
            Gravity.CENTER, Gravity.END, Gravity.END, Gravity.END, Gravity.END,
            Gravity.START, Gravity.START, Gravity.START,
            Gravity.START, Gravity.START, Gravity.CENTER, Gravity.CENTER, Gravity.CENTER,
            Gravity.START, Gravity.START, Gravity.START, Gravity.START, Gravity.END,
            Gravity.CENTER, Gravity.END, Gravity.END, Gravity.CENTER, Gravity.END, Gravity.CENTER, Gravity.END, Gravity.START
    };

    private static final String[][] COL_PRESETS = {
            {"全部"},
            {"精简排障", "ssid", "bssid", "vendor", "rssi", "band", "pri_ch", "ch_range", "bw", "wifi_gen", "security", "util", "mac_group", "rssi_range", "detect_pct", "bss_color", "diag_badges"},
            {"射频规划", "ssid", "bssid", "rssi", "sig_pct", "band", "pri_ch", "ch_range", "ctr_ch", "sec_ch", "ctr_freq", "bw", "gi", "streams", "util", "stations", "max_pwr", "rssi_range", "bss_color", "diag_badges"},
            {"安全审计", "ssid", "bssid", "vendor", "security", "grp_cipher", "pw_cipher", "akm", "wifi_gen", "amendments", "bss_type", "mac_group", "detect_cnt", "detect_pct", "diag_badges", "note"}
    };

    private static final String[] DBM_CACHE = new String[121];
    private static final String[] PCT_CACHE = new String[101];
    static {
        for (int i = 0; i <= 120; i++) DBM_CACHE[i] = (-i) + " dBm";
        for (int i = 0; i <= 100; i++) PCT_CACHE[i] = i + "%";
    }
    private static String fastDbm(int rssi) {
        int idx = -rssi;
        return (idx >= 0 && idx <= 120) ? DBM_CACHE[idx] : (rssi + " dBm");
    }
    private static String fastPct(int pct) {
        return (pct >= 0 && pct <= 100) ? PCT_CACHE[pct] : (pct + "%");
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private WifiCollector wifiCollector;
    private List<Models.WifiApInfo> latestAps = new ArrayList<>();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private final List<Integer> colOrder = new ArrayList<>();
    private final Set<Integer> hiddenCols = new HashSet<>();
    private final List<Integer> visibleCols = new ArrayList<>();
    private final Map<Integer, Integer> colWidthOverrides = new LinkedHashMap<>();
    private int rowSpacingDp = DEFAULT_ROW_SPACING_DP;
    private int orientMode = ORIENT_AUTO;
    private String selectedBssid = "";
    private int macFmt = ApLiveStore.MAC_FMT_COLON;
    private boolean oledBlack = false;
    private boolean keepSel = true;
    private LinearLayout rootLayout;
    private int colsVersion = 0;

    private int apSortMode = 0;
    private int colSortIdx = -1;
    private boolean colSortAsc = false;
    private boolean listShow24 = true;
    private boolean listShow56 = true;
    private boolean filterPanelVisible = false;
    private String filterKeyword = "";
    private int filterSec = 0;
    private int filterMinRssi = -120;
    private boolean filterOnlyNoted = false;
    private Button btnFilterNoted;
    private volatile boolean pollBusy = false;
    private final AtomicInteger renderSeq = new AtomicInteger(0);
    private long lastDisplayedScanWallMs = 0L;
    private String lastRefreshStr = "--";

    private long lastRenderedScanWallMs = -1L;
    private int lastRenderedSortMode = -1;
    private boolean lastRenderedShow24 = true;
    private boolean lastRenderedShow56 = true;
    private int lastRenderedAnnotVer = -1;
    private int lastRenderedColsVer = -1;
    private int lastRenderedCount = -1;

    private TextView metaTv;
    private Button btnPause;
    private Button btnSortRssi, btnSortSsid, btnSortAp;
    private Button btnList24, btnList56, btnListFilter;
    private LinearLayout filterPanel;
    private EditText filterEdit;
    private final Button[] secFilterBtns = new Button[4];
    private final Button[] rssiFilterBtns = new Button[3];
    private HorizontalScrollView tableHsv;
    private LinearLayout headerRow;
    private View headerDivider;
    private FrameLayout bodyFrame;
    private HeaderDragReorderController headerDragCtrl;
    private boolean headerInteracting = false;
    private ListView listView;
    private ApTableAdapter tableAdapter;
    private TextView emptyTv;

    private static final class DetailRowHolder {
        final int colsVersion;
        final LinearLayout wrapper;
        final View sep;
        final LinearLayout row;
        final TextView[] cells;
        final String[] lastTexts;
        final int[] lastColors;
        int lastBg = 0;
        float lastAlpha = -1f;
        int lastSepVis = -1;
        Models.WifiApInfo boundAp;

        DetailRowHolder(int colsVersion, LinearLayout wrapper, View sep, LinearLayout row, TextView[] cells) {
            this.colsVersion = colsVersion;
            this.wrapper = wrapper;
            this.sep = sep;
            this.row = row;
            this.cells = cells;
            this.lastTexts = new String[cells.length];
            this.lastColors = new int[cells.length];
        }
    }

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (!ApLiveStore.isPaused() && !pollBusy) {
                triggerBackgroundRefresh();
            }
            mainHandler.postDelayed(this, ApLiveStore.getPollDelayMs(ApDetailTableActivity.this));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(UiKit.BG_SURFACE);
            getWindow().setNavigationBarColor(UiKit.BG_DARK);
        }

        apSortMode = getIntent().getIntExtra(EXTRA_SORT_MODE, 0);
        listShow24 = getIntent().getBooleanExtra(EXTRA_SHOW_24, true);
        listShow56 = getIntent().getBooleanExtra(EXTRA_SHOW_56, true);
        if (!listShow24 && !listShow56) {
            listShow24 = true;
            listShow56 = true;
        }

        loadPrefs();
        applyOrientationMode();

        wifiCollector = new WifiCollector(this);
        latestAps = new ArrayList<>(ApLiveStore.getLatest());
        long ts = ApLiveStore.getLastScanWallMs();
        if (ts > 0L) {
            lastDisplayedScanWallMs = ts;
            lastRefreshStr = timeFmt.format(new Date(ts));
        }

        setContentView(buildContentView());
        rebuildHeader();
        updateSortButtons();
        updateBandButtons();
        updatePauseButtonUi();
        renderRows();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ApLiveStore.setDetailTableVisible(true);
        updatePauseButtonUi();
        mainHandler.removeCallbacks(pollTask);
        mainHandler.post(pollTask);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ApLiveStore.setDetailTableVisible(false);
        mainHandler.removeCallbacks(pollTask);
        if (headerDragCtrl != null) headerDragCtrl.cancel();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        bgExecutor.shutdownNow();
        super.onDestroy();
    }

    private void loadPrefs() {
        colOrder.clear();
        hiddenCols.clear();
        SharedPreferences sp = getSharedPreferences(PREF_COLS, Context.MODE_PRIVATE);
        orientMode = sp.getInt(KEY_ORIENT_MODE, ORIENT_AUTO);
        rowSpacingDp = clampRowSpacingDp(sp.getInt(KEY_ROW_SPACING, DEFAULT_ROW_SPACING_DP));
        colWidthOverrides.clear();
        colWidthOverrides.putAll(parseColWidths(sp.getString(KEY_COL_WIDTHS, "")));
        String savedOrder = sp.getString(KEY_COL_ORDER, "");
        String savedHidden = sp.getString(KEY_COL_HIDDEN, "");

        Set<Integer> seen = new HashSet<>();
        if (savedOrder != null && !savedOrder.isEmpty()) {
            for (String k : savedOrder.split(",")) {
                int idx = findColIndex(k.trim());
                if (idx >= 0 && seen.add(idx)) colOrder.add(idx);
            }
        }
        for (int i = 0; i < COL_KEYS.length; i++) {
            if (seen.add(i)) colOrder.add(i);
        }
        if ((savedOrder == null || savedOrder.isEmpty()) && (savedHidden == null || savedHidden.isEmpty())) {
            Set<Integer> keep = new HashSet<>();
            String[] preset = COL_PRESETS[1];
            for (int j = 1; j < preset.length; j++) {
                int idx = findColIndex(preset[j]);
                if (idx >= 0) keep.add(idx);
            }
            for (int i = 0; i < COL_KEYS.length; i++) {
                if (!keep.contains(i)) hiddenCols.add(i);
            }
        } else if (savedHidden != null && !savedHidden.isEmpty()) {
            for (String k : savedHidden.split(",")) {
                int idx = findColIndex(k.trim());
                if (idx >= 0) hiddenCols.add(idx);
            }
        }
        rebuildVisibleCols();
    }

    private void savePrefs() {
        StringBuilder ord = new StringBuilder();
        for (int i = 0; i < colOrder.size(); i++) {
            if (i > 0) ord.append(',');
            ord.append(COL_KEYS[colOrder.get(i)]);
        }
        StringBuilder hid = new StringBuilder();
        for (Integer idx : hiddenCols) {
            if (hid.length() > 0) hid.append(',');
            hid.append(COL_KEYS[idx]);
        }
        getSharedPreferences(PREF_COLS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_ORIENT_MODE, orientMode)
                .putInt(KEY_ROW_SPACING, rowSpacingDp)
                .putString(KEY_COL_WIDTHS, serializeColWidths(colWidthOverrides))
                .putString(KEY_COL_ORDER, ord.toString())
                .putString(KEY_COL_HIDDEN, hid.toString())
                .apply();
    }

    private void applyOrientationMode() {
        if (orientMode == ORIENT_PORTRAIT) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } else if (orientMode == ORIENT_LANDSCAPE) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
        }
    }

    private void rebuildVisibleCols() {
        visibleCols.clear();
        for (int idx : colOrder) {
            if (!hiddenCols.contains(idx)) visibleCols.add(idx);
        }
        if (visibleCols.isEmpty()) {
            hiddenCols.remove(COL_SSID);
            visibleCols.add(COL_SSID);
        }
    }

    private static int findColIndex(String key) {
        for (int i = 0; i < COL_KEYS.length; i++) {
            if (COL_KEYS[i].equals(key)) return i;
        }
        return -1;
    }

    public static int clampRowSpacingDp(int dp) {
        return Math.max(MIN_ROW_SPACING_DP, Math.min(MAX_ROW_SPACING_DP, dp));
    }

    public static int clampColWidthDp(int dp) {
        return Math.max(MIN_COL_WIDTH_DP, Math.min(MAX_COL_WIDTH_DP, dp));
    }

    public static int getDefaultColWidthDp(int colIdx) {
        if (colIdx < 0 || colIdx >= COL_WIDTH_DP.length) return 72;
        return COL_WIDTH_DP[colIdx];
    }

    public static int getEffectiveColWidthDp(int colIdx, Map<Integer, Integer> overrides) {
        if (overrides != null) {
            Integer custom = overrides.get(colIdx);
            if (custom != null) return clampColWidthDp(custom);
        }
        return getDefaultColWidthDp(colIdx);
    }

    public static String serializeColWidths(Map<Integer, Integer> overrides) {
        if (overrides == null || overrides.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, Integer> e : overrides.entrySet()) {
            int idx = e.getKey() != null ? e.getKey() : -1;
            int w = e.getValue() != null ? clampColWidthDp(e.getValue()) : -1;
            if (idx >= 0 && idx < COL_KEYS.length && w > 0 && w != COL_WIDTH_DP[idx]) {
                if (sb.length() > 0) sb.append(',');
                sb.append(COL_KEYS[idx]).append(':').append(w);
            }
        }
        return sb.toString();
    }

    public static Map<Integer, Integer> parseColWidths(String raw) {
        Map<Integer, Integer> out = new LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String part : raw.split(",")) {
            int sep = part.indexOf(':');
            if (sep <= 0 || sep >= part.length() - 1) continue;
            int idx = findColIndex(part.substring(0, sep).trim());
            if (idx < 0) continue;
            try {
                int w = clampColWidthDp(Integer.parseInt(part.substring(sep + 1).trim()));
                if (w != COL_WIDTH_DP[idx]) out.put(idx, w);
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    private View buildContentView() {
        macFmt = ApLiveStore.getMacFormat(this);
        oledBlack = ApLiveStore.isOledBlackMode(this);
        keepSel = ApLiveStore.isKeepSelectedVisible(this);
        final LinearLayout root = new LinearLayout(this);
        this.rootLayout = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(oledBlack ? 0xFF000000 : UiKit.BG_DARK);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (Build.VERSION.SDK_INT >= 30) {
            Api30InsetsHelper.applySystemBarPadding(root);
        }

        // Top bar: [←] [AP 列表 / meta] [设置] [暂停/继续]
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(UiKit.BG_SURFACE);
        int hp = UiKit.dp(this, 10);
        int vp = UiKit.dp(this, 8);
        topBar.setPadding(hp, vp, hp, vp);

        Button btnBack = UiKit.chipButton(this, "←", false);
        btnBack.setTextColor(UiKit.TEXT_PRIMARY);
        btnBack.setTextSize(14f);
        btnBack.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 3), UiKit.dp(this, 10), UiKit.dp(this, 3));
        btnBack.setOnClickListener(v -> finish());
        topBar.addView(btnBack);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleBox.setPadding(UiKit.dp(this, 6), 0, UiKit.dp(this, 6), 0);

        TextView titleTv = new TextView(this);
        titleTv.setText("AP 列表");
        titleTv.setTextColor(UiKit.TEXT_PRIMARY);
        titleTv.setTextSize(14f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleBox.addView(titleTv);

        metaTv = new TextView(this);
        metaTv.setTextColor(UiKit.TEXT_SUB);
        metaTv.setTextSize(10f);
        metaTv.setTypeface(Typeface.MONOSPACE);
        titleBox.addView(metaTv);
        topBar.addView(titleBox);

        Button btnSettings = UiKit.chipButton(this, "设置", false);
        btnSettings.setTextColor(UiKit.ACCENT_CYAN);
        btnSettings.setOnClickListener(v -> showSettingsDialog());
        topBar.addView(btnSettings);

        btnPause = UiKit.chipButton(this, "暂停", false);
        btnPause.setOnClickListener(v -> {
            boolean nextPaused = !ApLiveStore.isPaused();
            ApLiveStore.setPaused(nextPaused);
            updatePauseButtonUi();
            if (!nextPaused) {
                triggerBackgroundRefresh();
            } else {
                updateMetaText(WifiPageController.filterAndSortAps(
                        latestAps, apSortMode, listShow24, listShow56,
                        filterKeyword, filterSec, filterMinRssi).size());
            }
        });
        topBar.addView(btnPause);
        root.addView(topBar);

        // Filter & sort bar
        HorizontalScrollView ctrlHsv = new HorizontalScrollView(this);
        ctrlHsv.setHorizontalScrollBarEnabled(false);
        ctrlHsv.setBackgroundColor(UiKit.BG_DARK);
        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setPadding(hp, UiKit.dp(this, 6), hp, UiKit.dp(this, 6));

        btnSortRssi = UiKit.chipButton(this, "信号", true);
        btnSortSsid = UiKit.chipButton(this, "SSID", false);
        btnSortAp = UiKit.chipButton(this, "AP", false);
        btnSortRssi.setOnClickListener(v -> { apSortMode = 0; colSortIdx = -1; updateSortButtons(); rebuildHeader(); renderRows(); });
        btnSortSsid.setOnClickListener(v -> { apSortMode = 1; colSortIdx = -1; updateSortButtons(); rebuildHeader(); renderRows(); });
        btnSortAp.setOnClickListener(v -> { apSortMode = 2; colSortIdx = -1; updateSortButtons(); rebuildHeader(); renderRows(); });
        ctrlRow.addView(btnSortRssi);
        ctrlRow.addView(btnSortSsid);
        ctrlRow.addView(btnSortAp);

        btnList24 = UiKit.chipButton(this, "2.4G", true);
        btnList56 = UiKit.chipButton(this, "5G", true);
        btnList24.setOnClickListener(v -> {
            if (listShow24 && !listShow56) { listShow24 = false; listShow56 = true; }
            else { listShow24 = !listShow24; }
            updateBandButtons();
            renderRows();
        });
        btnList56.setOnClickListener(v -> {
            if (listShow56 && !listShow24) { listShow56 = false; listShow24 = true; }
            else { listShow56 = !listShow56; }
            updateBandButtons();
            renderRows();
        });
        ctrlRow.addView(btnList24);
        ctrlRow.addView(btnList56);
        btnListFilter = UiKit.chipButton(this, "筛选", false);
        btnListFilter.setOnClickListener(v -> {
            filterPanelVisible = !filterPanelVisible;
            if (filterPanel != null) filterPanel.setVisibility(filterPanelVisible ? View.VISIBLE : View.GONE);
            updateFilterButtonUi();
        });
        ctrlRow.addView(btnListFilter);
        Button btnSummary = UiKit.chipButton(this, "汇总", false);
        btnSummary.setOnClickListener(v -> WifiSummaryDialog.show(this, latestAps, this::triggerBackgroundRefresh));
        ctrlRow.addView(btnSummary);
        Button btnEvents = UiKit.chipButton(this, "事件", false);
        btnEvents.setOnClickListener(v -> WifiSummaryDialog.showEventTimeline(this));
        ctrlRow.addView(btnEvents);
        Button btnExport = UiKit.chipButton(this, "导出", false);
        btnExport.setOnClickListener(v -> WifiPageController.showWifiExportMenu(this, latestAps));
        ctrlRow.addView(btnExport);
        updateFilterButtonUi();
        ctrlHsv.addView(ctrlRow);
        root.addView(ctrlHsv);

        filterPanel = buildFilterPanel(hp);
        root.addView(filterPanel);

        // Sticky header + vertical ScrollView inside synchronized HorizontalScrollView
        tableHsv = new HorizontalScrollView(this);
        tableHsv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        tableHsv.setFillViewport(true);

        LinearLayout tableWrap = new LinearLayout(this);
        tableWrap.setOrientation(LinearLayout.VERTICAL);
        tableWrap.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setBaselineAligned(false);
        headerRow.setBackgroundColor(UiKit.BG_ELEVATED);
        headerRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, computeHeaderHeightPx()));
        tableWrap.addView(headerRow);
        headerDragCtrl = new HeaderDragReorderController();

        headerDivider = new View(this);
        headerDivider.setBackgroundColor(UiKit.BORDER_COLOR);
        headerDivider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 1)));
        tableWrap.addView(headerDivider);

        bodyFrame = new FrameLayout(this);
        bodyFrame.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setCacheColorHint(0);
        listView.setScrollingCacheEnabled(false);
        listView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tableAdapter = new ApTableAdapter();
        listView.setAdapter(tableAdapter);
        bodyFrame.addView(listView);

        emptyTv = new TextView(this);
        emptyTv.setText("暂无热点");
        emptyTv.setTextColor(UiKit.TEXT_SUB);
        emptyTv.setTextSize(12f);
        emptyTv.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 16));
        emptyTv.setVisibility(View.GONE);
        bodyFrame.addView(emptyTv);

        tableWrap.addView(bodyFrame);
        tableHsv.addView(tableWrap);
        root.addView(tableHsv);

        return root;
    }

    private void updatePauseButtonUi() {
        if (btnPause == null) return;
        boolean p = ApLiveStore.isPaused();
        btnPause.setText(p ? "继续" : "暂停");
        btnPause.setBackground(UiKit.roundedBg(this, p ? RFMath.COLOR_FAIR : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
        btnPause.setTextColor(p ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
    }

    private void updateMetaText(int count) {
        if (metaTv == null || headerInteracting) return;
        String suffix = ApLiveStore.isPaused() ? "已暂停" : lastRefreshStr;
        metaTv.setText(count + " · " + suffix);
    }

    private static void triggerHaptic(View v, int constant) {
        if (v == null) return;
        try {
            v.performHapticFeedback(constant);
        } catch (Throwable ignored) {}
    }

    public static void moveVisibleColumn(List<Integer> colOrder, List<Integer> visibleCols,
                                         int fromVisIdx, int toVisIdx) {
        if (colOrder == null || visibleCols == null) return;
        int n = visibleCols.size();
        if (fromVisIdx < 0 || fromVisIdx >= n || toVisIdx < 0 || toVisIdx >= n || fromVisIdx == toVisIdx) {
            return;
        }
        int movedCol = visibleCols.get(fromVisIdx);
        int targetCol = visibleCols.get(toVisIdx);
        visibleCols.remove(fromVisIdx);
        visibleCols.add(toVisIdx, movedCol);

        int fromOrd = colOrder.indexOf(movedCol);
        if (fromOrd < 0) return;
        colOrder.remove(fromOrd);
        int targetOrd = colOrder.indexOf(targetCol);
        if (targetOrd < 0) {
            colOrder.add(movedCol);
            return;
        }
        int insertOrd = (toVisIdx < fromVisIdx) ? targetOrd : (targetOrd + 1);
        if (insertOrd < 0) insertOrd = 0;
        if (insertOrd > colOrder.size()) insertOrd = colOrder.size();
        colOrder.add(insertOrd, movedCol);
    }

    private int computeVisibleTableWidthPxWithOverride(int overrideColIdx, int overrideDp) {
        int total = 0;
        for (int colIdx : visibleCols) {
            int dpVal = (colIdx == overrideColIdx) ? overrideDp : getEffectiveColWidthDp(colIdx, colWidthOverrides);
            total += UiKit.dp(this, dpVal);
        }
        return Math.max(total, UiKit.dp(this, 120));
    }

    private void applyLiveColumnWidth(int visPos, int newWidthPx) {
        if (listView == null || visPos < 0) return;
        int childCount = listView.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = listView.getChildAt(i);
            if (child != null && child.getTag() instanceof DetailRowHolder) {
                DetailRowHolder h = (DetailRowHolder) child.getTag();
                if (h.colsVersion == colsVersion && visPos < h.cells.length) {
                    ViewGroup.LayoutParams lp = h.cells[visPos].getLayoutParams();
                    if (lp != null && lp.width != newWidthPx) {
                        lp.width = newWidthPx;
                        h.cells[visPos].setLayoutParams(lp);
                    }
                }
            }
        }
    }

    private int computeVisibleTableWidthPx() {
        int total = 0;
        for (int colIdx : visibleCols) {
            total += UiKit.dp(this, getEffectiveColWidthDp(colIdx, colWidthOverrides));
        }
        return Math.max(total, UiKit.dp(this, 120));
    }

    public static int computeHeaderHeightDp(int rowSpacingDp, float fontScale) {
        float fs = Math.max(1f, Math.min(2f, fontScale));
        int twoLineDp = Math.round(24f * fs);
        return twoLineDp + Math.max(2, clampRowSpacingDp(rowSpacingDp)) * 2;
    }

    private int computeHeaderHeightPx() {
        float fs = getResources().getConfiguration().fontScale;
        return UiKit.dp(this, computeHeaderHeightDp(rowSpacingDp, fs));
    }

    private void syncTableWidth(int totalW) {
        if (headerRow != null) {
            headerRow.setLayoutParams(new LinearLayout.LayoutParams(totalW, computeHeaderHeightPx()));
        }
        if (headerDivider != null) {
            headerDivider.setLayoutParams(new LinearLayout.LayoutParams(totalW, UiKit.dp(this, 1)));
        }
        if (bodyFrame != null) {
            bodyFrame.setLayoutParams(new LinearLayout.LayoutParams(totalW, 0, 1f));
        }
    }

    private void rebuildHeader() {
        if (headerRow == null) return;
        if (headerDragCtrl != null) headerDragCtrl.cancel();
        headerRow.removeAllViews();
        final float density = Math.max(1f, getResources().getDisplayMetrics().density);
        final int cellPadH = UiKit.dp(this, 5);
        final int handleW = UiKit.dp(this, 12);
        final int divW = Math.max(1, UiKit.dp(this, 1));
        final int divActiveW = Math.max(2, UiKit.dp(this, 2));
        final int divMarginV = UiKit.dp(this, 5);

        for (final int colIdx : visibleCols) {
            final FrameLayout cellWrap = new FrameLayout(this);
            cellWrap.setLayoutParams(new LinearLayout.LayoutParams(
                    UiKit.dp(this, getEffectiveColWidthDp(colIdx, colWidthOverrides)),
                    ViewGroup.LayoutParams.MATCH_PARENT));

            final TextView tv = new TextView(this);
            String title = COL_HEADERS[colIdx];
            if (colIdx == colSortIdx) {
                title = title + (colSortAsc ? " ▲" : " ▼");
            }
            tv.setText(title);
            tv.setTextColor(colIdx == colSortIdx ? UiKit.ACCENT_GREEN : UiKit.ACCENT_CYAN);
            tv.setTextSize(10f);
            tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tv.setIncludeFontPadding(false);
            tv.setGravity(COL_GRAVITY[colIdx] | Gravity.CENTER_VERTICAL);
            tv.setMaxLines(2);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setPadding(cellPadH, 0, cellPadH + UiKit.dp(this, 4), 0);
            tv.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            cellWrap.addView(tv);

            final FrameLayout resizeHandle = new FrameLayout(this);
            resizeHandle.setLayoutParams(new FrameLayout.LayoutParams(
                    handleW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
            final View divider = new View(this);
            divider.setBackgroundColor(0x55334155);
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                    divW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
            dlp.topMargin = divMarginV;
            dlp.bottomMargin = divMarginV;
            divider.setLayoutParams(dlp);
            resizeHandle.addView(divider);
            cellWrap.addView(resizeHandle);

            if (headerDragCtrl != null) {
                headerDragCtrl.attachHeaderTitle(cellWrap, tv, colIdx);
            }

            final float[] downX = {0f};
            final int[] startDp = {0};
            final int[] curDp = {0};
            final boolean[] hitLimit = {false};
            resizeHandle.setOnTouchListener((v, ev) -> {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (headerDragCtrl != null) headerDragCtrl.cancel();
                        headerInteracting = true;
                        if (tableHsv != null) tableHsv.requestDisallowInterceptTouchEvent(true);
                        downX[0] = ev.getRawX();
                        startDp[0] = getEffectiveColWidthDp(colIdx, colWidthOverrides);
                        curDp[0] = startDp[0];
                        hitLimit[0] = false;
                        divider.setBackgroundColor(UiKit.ACCENT_CYAN);
                        FrameLayout.LayoutParams adlp = (FrameLayout.LayoutParams) divider.getLayoutParams();
                        adlp.width = divActiveW;
                        adlp.topMargin = 0;
                        adlp.bottomMargin = 0;
                        divider.setLayoutParams(adlp);
                        triggerHaptic(resizeHandle, HapticFeedbackConstants.VIRTUAL_KEY);
                        if (metaTv != null) {
                            metaTv.setText("调列宽 · " + COL_HEADERS[colIdx] + ": " + curDp[0] + " dp");
                        }
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        int deltaDp = Math.round((ev.getRawX() - downX[0]) / density);
                        int nextDp = clampColWidthDp(startDp[0] + deltaDp);
                        if (nextDp != curDp[0]) {
                            boolean atLimit = (nextDp == MIN_COL_WIDTH_DP || nextDp == MAX_COL_WIDTH_DP);
                            if (atLimit && !hitLimit[0]) {
                                triggerHaptic(resizeHandle, HapticFeedbackConstants.CLOCK_TICK);
                                hitLimit[0] = true;
                            } else if (!atLimit) {
                                hitLimit[0] = false;
                            }
                            curDp[0] = nextDp;
                            int newPx = UiKit.dp(ApDetailTableActivity.this, nextDp);
                            ViewGroup.LayoutParams wlp = cellWrap.getLayoutParams();
                            if (wlp != null) {
                                wlp.width = newPx;
                                cellWrap.setLayoutParams(wlp);
                            }
                            int visPos = headerRow.indexOfChild(cellWrap);
                            applyLiveColumnWidth(visPos, newPx);
                            syncTableWidth(computeVisibleTableWidthPxWithOverride(colIdx, nextDp));
                            if (metaTv != null) {
                                metaTv.setText("调列宽 · " + COL_HEADERS[colIdx] + ": " + nextDp + " dp");
                            }
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (tableHsv != null) tableHsv.requestDisallowInterceptTouchEvent(false);
                        divider.setBackgroundColor(0x55334155);
                        FrameLayout.LayoutParams rdlp = (FrameLayout.LayoutParams) divider.getLayoutParams();
                        rdlp.width = divW;
                        rdlp.topMargin = divMarginV;
                        rdlp.bottomMargin = divMarginV;
                        divider.setLayoutParams(rdlp);
                        headerInteracting = false;
                        if (curDp[0] != startDp[0]) {
                            if (curDp[0] == COL_WIDTH_DP[colIdx]) {
                                colWidthOverrides.remove(colIdx);
                            } else {
                                colWidthOverrides.put(colIdx, curDp[0]);
                            }
                            savePrefs();
                            colsVersion++;
                            if (tableAdapter != null) tableAdapter.notifyDataSetChanged();
                            triggerHaptic(resizeHandle, HapticFeedbackConstants.VIRTUAL_KEY);
                        }
                        updateMetaText(Math.max(0, lastRenderedCount));
                        return true;

                    default:
                        return false;
                }
            });

            headerRow.addView(cellWrap);
        }
        syncTableWidth(computeVisibleTableWidthPx());
    }

    private void onHeaderSortClicked(int colIdx) {
        if (colSortIdx == colIdx) {
            colSortAsc = !colSortAsc;
        } else {
            colSortIdx = colIdx;
            colSortAsc = defaultSortAscForColumn(colIdx);
        }
        updateSortButtons();
        rebuildHeader();
        renderRows();
    }

    private final class HeaderDragReorderController {
        private static final long LONG_PRESS_MS = 320L;
        private final int touchSlop;
        private final int edgeZonePx;
        private final int scrollStepPx;

        private View pendingCell;
        private int pendingColIdx = -1;
        private float downRawX;
        private float downRawY;
        private boolean movedBeforeTrigger = false;

        private View dragCell;
        private int dragColIdx = -1;
        private int startVisIdx = -1;
        private int curVisIdx = -1;
        private float anchorRawX;
        private float lastRawX;
        private int autoScrollDir = 0;

        private final Runnable longPressTask = () -> {
            if (pendingCell == null || movedBeforeTrigger || headerRow == null) return;
            int idx = headerRow.indexOfChild(pendingCell);
            if (idx < 0 || idx >= visibleCols.size()) return;
            dragCell = pendingCell;
            dragColIdx = pendingColIdx;
            startVisIdx = idx;
            curVisIdx = idx;
            anchorRawX = lastRawX;
            headerInteracting = true;
            if (tableHsv != null) tableHsv.requestDisallowInterceptTouchEvent(true);
            dragCell.setBackground(UiKit.roundedBg(ApDetailTableActivity.this, 0xFF1E3A5F, UiKit.ACCENT_CYAN, 4));
            dragCell.setAlpha(0.92f);
            if (Build.VERSION.SDK_INT >= 21) dragCell.setTranslationZ(UiKit.dp(ApDetailTableActivity.this, 6));
            triggerHaptic(dragCell, HapticFeedbackConstants.LONG_PRESS);
            if (metaTv != null) {
                metaTv.setText("调列序 · " + COL_HEADERS[dragColIdx] + " (第 " + (curVisIdx + 1) + " 列)");
            }
        };

        private final Runnable autoScrollTask = new Runnable() {
            @Override
            public void run() {
                if (dragCell == null || autoScrollDir == 0 || tableHsv == null) return;
                int beforeX = tableHsv.getScrollX();
                tableHsv.scrollBy(autoScrollDir * scrollStepPx, 0);
                int deltaScroll = tableHsv.getScrollX() - beforeX;
                if (deltaScroll != 0) {
                    anchorRawX -= deltaScroll;
                    updateDragPosition(lastRawX);
                }
                mainHandler.postDelayed(this, 16L);
            }
        };

        HeaderDragReorderController() {
            this.touchSlop = ViewConfiguration.get(ApDetailTableActivity.this).getScaledTouchSlop();
            this.edgeZonePx = UiKit.dp(ApDetailTableActivity.this, 40);
            this.scrollStepPx = UiKit.dp(ApDetailTableActivity.this, 8);
        }

        void attachHeaderTitle(final View cellWrap, final TextView titleTv, final int colIdx) {
            titleTv.setOnTouchListener((v, ev) -> onTitleTouch(cellWrap, colIdx, ev));
        }

        private boolean onTitleTouch(View cellWrap, int colIdx, MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancel();
                    pendingCell = cellWrap;
                    pendingColIdx = colIdx;
                    downRawX = ev.getRawX();
                    downRawY = ev.getRawY();
                    lastRawX = downRawX;
                    movedBeforeTrigger = false;
                    mainHandler.postDelayed(longPressTask, LONG_PRESS_MS);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    lastRawX = ev.getRawX();
                    if (dragCell != null) {
                        updateDragPosition(lastRawX);
                        updateAutoScroll(lastRawX);
                        return true;
                    }
                    if (!movedBeforeTrigger) {
                        float dx = Math.abs(ev.getRawX() - downRawX);
                        float dy = Math.abs(ev.getRawY() - downRawY);
                        if (dx > touchSlop || dy > touchSlop) {
                            movedBeforeTrigger = true;
                            mainHandler.removeCallbacks(longPressTask);
                        }
                    }
                    return false;

                case MotionEvent.ACTION_UP:
                    mainHandler.removeCallbacks(longPressTask);
                    if (dragCell != null) {
                        finishDrag(true);
                        return true;
                    }
                    boolean wasTap = (!movedBeforeTrigger && pendingCell == cellWrap);
                    pendingCell = null;
                    pendingColIdx = -1;
                    if (wasTap) {
                        onHeaderSortClicked(colIdx);
                    }
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    mainHandler.removeCallbacks(longPressTask);
                    if (dragCell != null) {
                        finishDrag(true);
                    } else {
                        pendingCell = null;
                        pendingColIdx = -1;
                    }
                    return false;

                default:
                    return false;
            }
        }

        private void updateDragPosition(float rawX) {
            View dv = dragCell;
            if (dv == null || headerRow == null) return;
            float dx = rawX - anchorRawX;
            dv.setTranslationX(dx);
            float centerX = dv.getLeft() + dx + dv.getWidth() * 0.5f;

            if (curVisIdx > 0) {
                View prev = headerRow.getChildAt(curVisIdx - 1);
                if (prev != null && prev.getWidth() > 0 && centerX < prev.getLeft() + prev.getWidth() * 0.5f) {
                    int w = prev.getWidth();
                    swapWithNeighbor(curVisIdx, curVisIdx - 1);
                    curVisIdx--;
                    anchorRawX -= w;
                    dv.setTranslationX(rawX - anchorRawX);
                    return;
                }
            }
            if (curVisIdx < headerRow.getChildCount() - 1) {
                View next = headerRow.getChildAt(curVisIdx + 1);
                if (next != null && next.getWidth() > 0 && centerX > next.getLeft() + next.getWidth() * 0.5f) {
                    int w = next.getWidth();
                    swapWithNeighbor(curVisIdx, curVisIdx + 1);
                    curVisIdx++;
                    anchorRawX += w;
                    dv.setTranslationX(rawX - anchorRawX);
                }
            }
        }

        private void swapWithNeighbor(int fromIdx, int toIdx) {
            if (headerRow == null) return;
            View sibling = headerRow.getChildAt(toIdx);
            if (sibling == null) return;
            headerRow.removeView(sibling);
            headerRow.addView(sibling, fromIdx);
            moveVisibleColumn(colOrder, visibleCols, fromIdx, toIdx);
            triggerHaptic(dragCell, HapticFeedbackConstants.CLOCK_TICK);
            if (metaTv != null && dragColIdx >= 0) {
                metaTv.setText("调列序 · " + COL_HEADERS[dragColIdx] + " → 第 " + (toIdx + 1) + " 列");
            }
        }

        private void updateAutoScroll(float rawX) {
            if (tableHsv == null) return;
            int[] loc = new int[2];
            tableHsv.getLocationOnScreen(loc);
            int leftEdge = loc[0] + edgeZonePx;
            int rightEdge = loc[0] + tableHsv.getWidth() - edgeZonePx;
            int newDir = 0;
            if (rawX < leftEdge) newDir = -1;
            else if (rawX > rightEdge) newDir = 1;
            if (newDir != autoScrollDir) {
                autoScrollDir = newDir;
                mainHandler.removeCallbacks(autoScrollTask);
                if (autoScrollDir != 0) {
                    mainHandler.post(autoScrollTask);
                }
            }
        }

        private void finishDrag(boolean commit) {
            mainHandler.removeCallbacks(longPressTask);
            mainHandler.removeCallbacks(autoScrollTask);
            autoScrollDir = 0;
            View dv = dragCell;
            boolean changed = (commit && dv != null && curVisIdx != startVisIdx);
            dragCell = null;
            pendingCell = null;
            pendingColIdx = -1;
            dragColIdx = -1;
            headerInteracting = false;
            if (tableHsv != null) tableHsv.requestDisallowInterceptTouchEvent(false);
            if (dv != null) {
                dv.setTranslationX(0f);
                dv.setAlpha(1f);
                if (Build.VERSION.SDK_INT >= 21) dv.setTranslationZ(0f);
                dv.setBackground(null);
            }
            if (changed) {
                savePrefs();
                triggerHaptic(headerRow, HapticFeedbackConstants.VIRTUAL_KEY);
                rebuildHeader();
                colsVersion++;
                if (tableAdapter != null) tableAdapter.notifyDataSetChanged();
            }
            updateMetaText(Math.max(0, lastRenderedCount));
        }

        void cancel() {
            if (dragCell != null) {
                finishDrag(true);
            } else {
                mainHandler.removeCallbacks(longPressTask);
                mainHandler.removeCallbacks(autoScrollTask);
                pendingCell = null;
                pendingColIdx = -1;
                autoScrollDir = 0;
            }
        }
    }

    private void resetRowPool() {
        colsVersion++;
        if (listView != null && tableAdapter != null) {
            listView.setAdapter(tableAdapter);
        }
    }

    private void showSettingsDialog() {
        final List<Integer> draftOrder = new ArrayList<>(colOrder);
        final Set<Integer> draftHidden = new HashSet<>(hiddenCols);
        final Map<Integer, Integer> draftWidths = new LinkedHashMap<>(colWidthOverrides);
        final int[] draftRowSpacing = {rowSpacingDp};
        final int[] draftOrient = {orientMode};
        final int[] draftScanSec = {ApLiveStore.getScanIntervalSec(this)};
        final int[] draftMacFmt = {macFmt};
        final boolean[] draftOled = {oledBlack};
        final boolean[] draftKeepSel = {keepSel};
        final boolean[] draftLowMem = {ApLiveStore.isLowMemMode(this)};

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundColor(UiKit.BG_DARK);
        int p = UiKit.dp(this, 12);
        container.setPadding(p, UiKit.dp(this, 8), p, UiKit.dp(this, 6));

        TextView orientTitle = new TextView(this);
        orientTitle.setText("方向");
        orientTitle.setTextColor(UiKit.ACCENT_CYAN);
        orientTitle.setTextSize(11.5f);
        orientTitle.setTypeface(Typeface.DEFAULT_BOLD);
        orientTitle.setPadding(0, 0, 0, UiKit.dp(this, 6));
        container.addView(orientTitle);

        LinearLayout orientRow = new LinearLayout(this);
        orientRow.setOrientation(LinearLayout.HORIZONTAL);
        orientRow.setPadding(0, 0, 0, UiKit.dp(this, 10));
        final Button btnAuto = UiKit.chipButton(this, "自动", false);
        final Button btnPort = UiKit.chipButton(this, "竖屏", false);
        final Button btnLand = UiKit.chipButton(this, "横屏", false);
        final Runnable refreshOrientBtns = () -> {
            styleToggleBtn(btnAuto, draftOrient[0] == ORIENT_AUTO, UiKit.ACCENT_CYAN);
            styleToggleBtn(btnPort, draftOrient[0] == ORIENT_PORTRAIT, UiKit.ACCENT_CYAN);
            styleToggleBtn(btnLand, draftOrient[0] == ORIENT_LANDSCAPE, UiKit.ACCENT_CYAN);
        };
        btnAuto.setOnClickListener(v -> { draftOrient[0] = ORIENT_AUTO; refreshOrientBtns.run(); });
        btnPort.setOnClickListener(v -> { draftOrient[0] = ORIENT_PORTRAIT; refreshOrientBtns.run(); });
        btnLand.setOnClickListener(v -> { draftOrient[0] = ORIENT_LANDSCAPE; refreshOrientBtns.run(); });
        orientRow.addView(btnAuto);
        orientRow.addView(btnPort);
        orientRow.addView(btnLand);
        refreshOrientBtns.run();
        container.addView(orientRow);

        TextView macTitle = new TextView(this);
        macTitle.setText("MAC 格式");
        macTitle.setTextColor(UiKit.ACCENT_CYAN);
        macTitle.setTextSize(11.5f);
        macTitle.setTypeface(Typeface.DEFAULT_BOLD);
        macTitle.setPadding(0, 0, 0, UiKit.dp(this, 6));
        container.addView(macTitle);

        LinearLayout macRow = new LinearLayout(this);
        macRow.setOrientation(LinearLayout.HORIZONTAL);
        macRow.setPadding(0, 0, 0, UiKit.dp(this, 10));
        final Button bMac0 = UiKit.chipButton(this, "AA:BB", false);
        final Button bMac1 = UiKit.chipButton(this, "AA-BB", false);
        final Button bMac2 = UiKit.chipButton(this, "AABB", false);
        final Runnable refreshMacBtns = () -> {
            styleToggleBtn(bMac0, draftMacFmt[0] == ApLiveStore.MAC_FMT_COLON, UiKit.ACCENT_CYAN);
            styleToggleBtn(bMac1, draftMacFmt[0] == ApLiveStore.MAC_FMT_DASH, UiKit.ACCENT_CYAN);
            styleToggleBtn(bMac2, draftMacFmt[0] == ApLiveStore.MAC_FMT_PLAIN, UiKit.ACCENT_CYAN);
        };
        bMac0.setOnClickListener(v -> { draftMacFmt[0] = ApLiveStore.MAC_FMT_COLON; refreshMacBtns.run(); });
        bMac1.setOnClickListener(v -> { draftMacFmt[0] = ApLiveStore.MAC_FMT_DASH; refreshMacBtns.run(); });
        bMac2.setOnClickListener(v -> { draftMacFmt[0] = ApLiveStore.MAC_FMT_PLAIN; refreshMacBtns.run(); });
        refreshMacBtns.run();
        macRow.addView(bMac0);
        macRow.addView(bMac1);
        macRow.addView(bMac2);
        container.addView(macRow);

        TextView perfTitle = new TextView(this);
        perfTitle.setText("显示与省电");
        perfTitle.setTextColor(UiKit.ACCENT_CYAN);
        perfTitle.setTextSize(11.5f);
        perfTitle.setTypeface(Typeface.DEFAULT_BOLD);
        perfTitle.setPadding(0, 0, 0, UiKit.dp(this, 6));
        container.addView(perfTitle);

        LinearLayout perfRow = new LinearLayout(this);
        perfRow.setOrientation(LinearLayout.HORIZONTAL);
        perfRow.setPadding(0, 0, 0, UiKit.dp(this, 10));
        final Button bOled = UiKit.chipButton(this, "纯黑底色", false);
        final Button bKeep = UiKit.chipButton(this, "锁定选中行", false);
        final Button bLowM = UiKit.chipButton(this, "低内存模式", false);
        final Runnable refreshPerfBtns = () -> {
            styleToggleBtn(bOled, draftOled[0], UiKit.ACCENT_CYAN);
            styleToggleBtn(bKeep, draftKeepSel[0], UiKit.ACCENT_CYAN);
            styleToggleBtn(bLowM, draftLowMem[0], UiKit.ACCENT_GREEN);
        };
        bOled.setOnClickListener(v -> { draftOled[0] = !draftOled[0]; refreshPerfBtns.run(); });
        bKeep.setOnClickListener(v -> { draftKeepSel[0] = !draftKeepSel[0]; refreshPerfBtns.run(); });
        bLowM.setOnClickListener(v -> { draftLowMem[0] = !draftLowMem[0]; refreshPerfBtns.run(); });
        refreshPerfBtns.run();
        perfRow.addView(bOled);
        perfRow.addView(bKeep);
        perfRow.addView(bLowM);
        container.addView(perfRow);

        TextView scanTitle = new TextView(this);
        scanTitle.setText("扫描间隔");
        scanTitle.setTextColor(UiKit.ACCENT_CYAN);
        scanTitle.setTextSize(11.5f);
        scanTitle.setTypeface(Typeface.DEFAULT_BOLD);
        scanTitle.setPadding(0, 0, 0, UiKit.dp(this, 6));
        container.addView(scanTitle);

        HorizontalScrollView scanHsv = new HorizontalScrollView(this);
        scanHsv.setHorizontalScrollBarEnabled(false);
        LinearLayout scanRow = new LinearLayout(this);
        scanRow.setOrientation(LinearLayout.HORIZONTAL);
        scanRow.setPadding(0, 0, 0, UiKit.dp(this, 10));
        final int[] scanOpts = ApLiveStore.SCAN_INTERVAL_OPTIONS;
        final Button[] scanBtns = new Button[scanOpts.length];
        final Runnable refreshScanBtns = () -> {
            for (int i = 0; i < scanOpts.length; i++) {
                styleToggleBtn(scanBtns[i], draftScanSec[0] == scanOpts[i], UiKit.ACCENT_CYAN);
            }
        };
        for (int i = 0; i < scanOpts.length; i++) {
            final int sec = scanOpts[i];
            Button b = UiKit.chipButton(this, sec <= 0 ? "手动" : (sec + "秒"), false);
            b.setOnClickListener(v -> { draftScanSec[0] = sec; refreshScanBtns.run(); });
            scanBtns[i] = b;
            scanRow.addView(b);
        }
        refreshScanBtns.run();
        scanHsv.addView(scanRow);
        container.addView(scanHsv);

        if (Boolean.TRUE.equals(ApLiveStore.getScanThrottleEnabled())) {
            TextView throttleNote = new TextView(this);
            throttleNote.setText("系统已启用扫描节流，点击前往开发者选项关闭");
            throttleNote.setTextColor(RFMath.COLOR_FAIR);
            throttleNote.setTextSize(10.5f);
            throttleNote.setPadding(0, 0, 0, UiKit.dp(this, 8));
            throttleNote.setOnClickListener(v -> WifiPageController.openDeveloperSettings(ApDetailTableActivity.this));
            container.addView(throttleNote);
        }

        TextView rowSpTitle = new TextView(this);
        rowSpTitle.setText("行间距（全部行）");
        rowSpTitle.setTextColor(UiKit.ACCENT_CYAN);
        rowSpTitle.setTextSize(11.5f);
        rowSpTitle.setTypeface(Typeface.DEFAULT_BOLD);
        rowSpTitle.setPadding(0, 0, 0, UiKit.dp(this, 6));
        container.addView(rowSpTitle);

        HorizontalScrollView rowSpHsv = new HorizontalScrollView(this);
        rowSpHsv.setHorizontalScrollBarEnabled(false);
        LinearLayout rowSpRow = new LinearLayout(this);
        rowSpRow.setOrientation(LinearLayout.HORIZONTAL);
        rowSpRow.setGravity(Gravity.CENTER_VERTICAL);
        rowSpRow.setPadding(0, 0, 0, UiKit.dp(this, 10));
        final Button bSpMinus = UiKit.chipButton(this, "−", false);
        final TextView tvSpVal = new TextView(this);
        tvSpVal.setTextColor(UiKit.ACCENT_CYAN);
        tvSpVal.setTextSize(11.5f);
        tvSpVal.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvSpVal.setPadding(UiKit.dp(this, 6), 0, UiKit.dp(this, 6), 0);
        final Button bSpPlus = UiKit.chipButton(this, "+", false);
        final int[] spPresets = {0, 2, 4, 8};
        final String[] spLabels = {"极限", "紧凑", "标准", "宽松"};
        final Button[] spPresetBtns = new Button[spPresets.length];
        final Runnable refreshRowSpUi = () -> {
            tvSpVal.setText(draftRowSpacing[0] + "dp");
            for (int i = 0; i < spPresets.length; i++) {
                styleToggleBtn(spPresetBtns[i], draftRowSpacing[0] == spPresets[i], UiKit.ACCENT_CYAN);
            }
        };
        bSpMinus.setOnClickListener(v -> { draftRowSpacing[0] = clampRowSpacingDp(draftRowSpacing[0] - 1); refreshRowSpUi.run(); });
        bSpPlus.setOnClickListener(v -> { draftRowSpacing[0] = clampRowSpacingDp(draftRowSpacing[0] + 1); refreshRowSpUi.run(); });
        rowSpRow.addView(bSpMinus);
        rowSpRow.addView(tvSpVal);
        rowSpRow.addView(bSpPlus);
        for (int i = 0; i < spPresets.length; i++) {
            final int spVal = spPresets[i];
            Button pb = UiKit.chipButton(this, spLabels[i], false);
            pb.setOnClickListener(v -> { draftRowSpacing[0] = spVal; refreshRowSpUi.run(); });
            spPresetBtns[i] = pb;
            rowSpRow.addView(pb);
        }
        refreshRowSpUi.run();
        rowSpHsv.addView(rowSpRow);
        container.addView(rowSpHsv);

        TextView colTitle = new TextView(this);
        colTitle.setText("显示列与列宽（表头长按可拖拽换序，右边缘可拉调列宽）");
        colTitle.setTextColor(UiKit.ACCENT_CYAN);
        colTitle.setTextSize(11.5f);
        colTitle.setTypeface(Typeface.DEFAULT_BOLD);
        colTitle.setPadding(0, 0, 0, UiKit.dp(this, 6));
        container.addView(colTitle);

        HorizontalScrollView presetHsv = new HorizontalScrollView(this);
        presetHsv.setHorizontalScrollBarEnabled(false);
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetRow.setPadding(0, 0, 0, UiKit.dp(this, 8));
        presetHsv.addView(presetRow);
        container.addView(presetHsv);

        final ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 290)));
        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        container.addView(sv);

        final DragReorderController dragCtrl = new DragReorderController(this, sv, listBox, draftOrder);
        final Runnable rebuildColList = () -> {
            listBox.removeAllViews();
            for (int pos = 0; pos < draftOrder.size(); pos++) {
                listBox.addView(buildDraggableColRow(draftOrder.get(pos), pos, draftOrder, draftHidden, draftWidths, dragCtrl));
            }
        };
        for (int pi = 0; pi < COL_PRESETS.length; pi++) {
            final String[] preset = COL_PRESETS[pi];
            Button pb = UiKit.chipButton(this, preset[0], false);
            pb.setTextColor(UiKit.ACCENT_CYAN);
            pb.setOnClickListener(v -> {
                applyPresetToDraft(preset, draftOrder, draftHidden);
                rebuildColList.run();
                sv.scrollTo(0, 0);
            });
            presetRow.addView(pb);
        }
        rebuildColList.run();

        new AlertDialog.Builder(this)
                .setTitle("设置")
                .setView(container)
                .setNeutralButton("恢复默认", (d, w) -> {
                    orientMode = ORIENT_AUTO;
                    rowSpacingDp = DEFAULT_ROW_SPACING_DP;
                    colWidthOverrides.clear();
                    ApLiveStore.setScanIntervalSec(this, ApLiveStore.DEFAULT_SCAN_INTERVAL_SEC);
                    colOrder.clear();
                    for (int i = 0; i < COL_KEYS.length; i++) colOrder.add(i);
                    hiddenCols.clear();
                    rebuildVisibleCols();
                    savePrefs();
                    applyOrientationMode();
                    rebuildHeader();
                    resetRowPool();
                    renderRows();
                })
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    int prevSec = ApLiveStore.getScanIntervalSec(this);
                    orientMode = draftOrient[0];
                    rowSpacingDp = clampRowSpacingDp(draftRowSpacing[0]);
                    colWidthOverrides.clear();
                    colWidthOverrides.putAll(draftWidths);
                    macFmt = draftMacFmt[0];
                    oledBlack = draftOled[0];
                    keepSel = draftKeepSel[0];
                    ApLiveStore.setScanIntervalSec(this, draftScanSec[0]);
                    ApLiveStore.setMacFormat(this, macFmt);
                    ApLiveStore.setOledBlackMode(this, oledBlack);
                    ApLiveStore.setKeepSelectedVisible(this, keepSel);
                    ApLiveStore.setLowMemMode(this, draftLowMem[0]);
                    if (rootLayout != null) rootLayout.setBackgroundColor(oledBlack ? 0xFF000000 : UiKit.BG_DARK);
                    colsVersion++;
                    colOrder.clear();
                    colOrder.addAll(draftOrder);
                    hiddenCols.clear();
                    hiddenCols.addAll(draftHidden);
                    rebuildVisibleCols();
                    savePrefs();
                    applyOrientationMode();
                    rebuildHeader();
                    resetRowPool();
                    renderRows();
                    if (draftScanSec[0] != prevSec && draftScanSec[0] > 0 && draftScanSec[0] < 30) {
                        Toast.makeText(this, "高频扫描需在开发者选项关闭 WLAN 扫描限制", Toast.LENGTH_LONG).show();
                    }
                    if (!ApLiveStore.isPaused() && draftScanSec[0] > 0) {
                        triggerBackgroundRefresh();
                    }
                })
                .show();
    }

    private LinearLayout buildDraggableColRow(
            final int colIdx, int pos, final List<Integer> draftOrder,
            final Set<Integer> draftHidden, final Map<Integer, Integer> draftWidths,
            final DragReorderController dragCtrl) {
        final LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setBackgroundColor((pos % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
        item.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 2), UiKit.dp(this, 2));

        CheckBox cb = new CheckBox(this);
        cb.setChecked(!draftHidden.contains(colIdx));
        cb.setOnCheckedChangeListener((btn, isChecked) -> {
            if (isChecked) {
                draftHidden.remove(colIdx);
            } else {
                if (draftOrder.size() - draftHidden.size() <= 1) {
                    btn.setChecked(true);
                    Toast.makeText(this, "至少保留 1 列", Toast.LENGTH_SHORT).show();
                    return;
                }
                draftHidden.add(colIdx);
            }
        });
        item.addView(cb);

        TextView label = new TextView(this);
        label.setText(COL_HEADERS[colIdx]);
        label.setTextColor(UiKit.TEXT_PRIMARY);
        label.setTextSize(12f);
        label.setMaxLines(2);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        item.addView(label);

        final TextView wMinus = new TextView(this);
        wMinus.setText("−");
        wMinus.setTextColor(UiKit.TEXT_PRIMARY);
        wMinus.setTextSize(13f);
        wMinus.setGravity(Gravity.CENTER);
        wMinus.setBackground(UiKit.roundedBg(this, UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 4));
        wMinus.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(this, 26), UiKit.dp(this, 26)));

        final TextView wVal = new TextView(this);
        wVal.setTextSize(10f);
        wVal.setTypeface(Typeface.MONOSPACE);
        wVal.setGravity(Gravity.CENTER);
        wVal.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(this, 40), UiKit.dp(this, 26)));

        final TextView wPlus = new TextView(this);
        wPlus.setText("+");
        wPlus.setTextColor(UiKit.TEXT_PRIMARY);
        wPlus.setTextSize(13f);
        wPlus.setGravity(Gravity.CENTER);
        wPlus.setBackground(UiKit.roundedBg(this, UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 4));
        wPlus.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(this, 26), UiKit.dp(this, 26)));

        final Runnable refreshW = () -> {
            int eff = getEffectiveColWidthDp(colIdx, draftWidths);
            boolean custom = draftWidths.containsKey(colIdx) && eff != COL_WIDTH_DP[colIdx];
            wVal.setText(eff + "dp");
            wVal.setTextColor(custom ? UiKit.ACCENT_CYAN : UiKit.TEXT_SUB);
        };
        refreshW.run();

        wMinus.setOnClickListener(v -> {
            int next = clampColWidthDp(getEffectiveColWidthDp(colIdx, draftWidths) - COL_WIDTH_STEP_DP);
            if (next == COL_WIDTH_DP[colIdx]) draftWidths.remove(colIdx);
            else draftWidths.put(colIdx, next);
            refreshW.run();
        });
        wPlus.setOnClickListener(v -> {
            int next = clampColWidthDp(getEffectiveColWidthDp(colIdx, draftWidths) + COL_WIDTH_STEP_DP);
            if (next == COL_WIDTH_DP[colIdx]) draftWidths.remove(colIdx);
            else draftWidths.put(colIdx, next);
            refreshW.run();
        });
        wVal.setOnClickListener(v -> {
            final EditText et = new EditText(this);
            et.setInputType(InputType.TYPE_CLASS_NUMBER);
            et.setText(String.valueOf(getEffectiveColWidthDp(colIdx, draftWidths)));
            et.setSelection(et.getText().length());
            int ep = UiKit.dp(this, 14);
            et.setPadding(ep, ep, ep, ep);
            new AlertDialog.Builder(this)
                    .setTitle(COL_HEADERS[colIdx] + " 列宽 (" + MIN_COL_WIDTH_DP + "~" + MAX_COL_WIDTH_DP + " dp)")
                    .setView(et)
                    .setNeutralButton("默认 (" + COL_WIDTH_DP[colIdx] + "dp)", (d, w) -> {
                        draftWidths.remove(colIdx);
                        refreshW.run();
                    })
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确定", (d, w) -> {
                        try {
                            int parsed = clampColWidthDp(Integer.parseInt(et.getText().toString().trim()));
                            if (parsed == COL_WIDTH_DP[colIdx]) draftWidths.remove(colIdx);
                            else draftWidths.put(colIdx, parsed);
                            refreshW.run();
                        } catch (NumberFormatException ignored) {}
                    })
                    .show();
        });

        item.addView(wMinus);
        item.addView(wVal);
        item.addView(wPlus);

        TextView handle = new TextView(this);
        handle.setText("≡");
        handle.setTextColor(UiKit.ACCENT_CYAN);
        handle.setTextSize(18f);
        handle.setGravity(Gravity.CENTER);
        handle.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(this, 36), UiKit.dp(this, 32)));
        handle.setOnTouchListener((v, ev) -> dragCtrl.onHandleTouch(item, ev));
        item.addView(handle);

        return item;
    }

    /**
     * Drag-and-drop reorder controller that moves only the sibling view during swaps
     * so the actively touched row is never detached from its parent.
     */
    private static final class DragReorderController {
        private final Context ctx;
        private final ScrollView scrollView;
        private final LinearLayout listBox;
        private final List<Integer> order;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final int edgeZonePx;
        private final int scrollStepPx;

        private View dragView;
        private int dragIndex = -1;
        private float startRawY;
        private float lastRawY;
        private int autoScrollDir = 0;

        private final Runnable autoScrollTask = new Runnable() {
            @Override
            public void run() {
                if (dragView == null || autoScrollDir == 0) return;
                int beforeY = scrollView.getScrollY();
                scrollView.scrollBy(0, autoScrollDir * scrollStepPx);
                int deltaScroll = scrollView.getScrollY() - beforeY;
                if (deltaScroll != 0) {
                    startRawY -= deltaScroll;
                    updateDragPosition(lastRawY);
                }
                handler.postDelayed(this, 16L);
            }
        };

        DragReorderController(Context ctx, ScrollView sv, LinearLayout listBox, List<Integer> order) {
            this.ctx = ctx;
            this.scrollView = sv;
            this.listBox = listBox;
            this.order = order;
            this.edgeZonePx = UiKit.dp(ctx, 44);
            this.scrollStepPx = UiKit.dp(ctx, 8);
        }

        boolean onHandleTouch(View row, MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    int idx = listBox.indexOfChild(row);
                    if (idx < 0) return false;
                    dragView = row;
                    dragIndex = idx;
                    startRawY = ev.getRawY();
                    lastRawY = startRawY;
                    scrollView.requestDisallowInterceptTouchEvent(true);
                    row.setBackground(UiKit.roundedBg(ctx, 0xFF22334D, UiKit.ACCENT_CYAN, 4));
                    row.setAlpha(0.92f);
                    if (Build.VERSION.SDK_INT >= 21) row.setTranslationZ(UiKit.dp(ctx, 4));
                    triggerHaptic(row, HapticFeedbackConstants.LONG_PRESS);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (dragView == null) return false;
                    lastRawY = ev.getRawY();
                    updateDragPosition(lastRawY);
                    updateAutoScroll(lastRawY);
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    finishDrag();
                    return true;

                default:
                    return false;
            }
        }

        private void updateDragPosition(float rawY) {
            View dv = dragView;
            if (dv == null) return;
            float dy = rawY - startRawY;
            dv.setTranslationY(dy);
            float centerY = dv.getTop() + dy + dv.getHeight() * 0.5f;

            if (dragIndex > 0) {
                View prev = listBox.getChildAt(dragIndex - 1);
                if (prev != null && prev.getHeight() > 0 && centerY < prev.getTop() + prev.getHeight() * 0.5f) {
                    int h = prev.getHeight();
                    swapWithNeighbor(dragIndex, dragIndex - 1);
                    triggerHaptic(dv, HapticFeedbackConstants.CLOCK_TICK);
                    dragIndex--;
                    startRawY -= h;
                    dv.setTranslationY(rawY - startRawY);
                    return;
                }
            }
            if (dragIndex < listBox.getChildCount() - 1) {
                View next = listBox.getChildAt(dragIndex + 1);
                if (next != null && next.getHeight() > 0 && centerY > next.getTop() + next.getHeight() * 0.5f) {
                    int h = next.getHeight();
                    swapWithNeighbor(dragIndex, dragIndex + 1);
                    triggerHaptic(dv, HapticFeedbackConstants.CLOCK_TICK);
                    dragIndex++;
                    startRawY += h;
                    dv.setTranslationY(rawY - startRawY);
                }
            }
        }

        private void swapWithNeighbor(int from, int to) {
            // Detach and reinsert only the neighbor view so dragView retains touch focus
            Integer item = order.remove(from);
            order.add(to, item);
            View neighbor = listBox.getChildAt(to);
            if (neighbor == null) return;
            listBox.removeViewAt(to);
            listBox.addView(neighbor, from);
        }

        private void updateAutoScroll(float rawY) {
            int[] loc = new int[2];
            scrollView.getLocationOnScreen(loc);
            int top = loc[1];
            int bottom = top + scrollView.getHeight();
            int newDir = 0;
            if (rawY < top + edgeZonePx) newDir = -1;
            else if (rawY > bottom - edgeZonePx) newDir = 1;
            if (newDir != autoScrollDir) {
                autoScrollDir = newDir;
                handler.removeCallbacks(autoScrollTask);
                if (autoScrollDir != 0) handler.post(autoScrollTask);
            }
        }

        private void finishDrag() {
            autoScrollDir = 0;
            handler.removeCallbacks(autoScrollTask);
            if (dragView != null) {
                dragView.setTranslationY(0f);
                dragView.setAlpha(1f);
                if (Build.VERSION.SDK_INT >= 21) dragView.setTranslationZ(0f);
                dragView = null;
                dragIndex = -1;
            }
            for (int i = 0; i < listBox.getChildCount(); i++) {
                listBox.getChildAt(i).setBackgroundColor((i % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
            }
            scrollView.requestDisallowInterceptTouchEvent(false);
        }
    }

    private void styleToggleBtn(Button b, boolean active, int activeColor) {
        if (b == null) return;
        b.setTextColor(active ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
        b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        b.setBackground(UiKit.roundedBg(this, active ? activeColor : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
    }

    private void updateSortButtons() {
        styleToggleBtn(btnSortRssi, colSortIdx < 0 && apSortMode == 0, UiKit.ACCENT_CYAN);
        styleToggleBtn(btnSortSsid, colSortIdx < 0 && apSortMode == 1, UiKit.ACCENT_CYAN);
        styleToggleBtn(btnSortAp, colSortIdx < 0 && apSortMode == 2, UiKit.ACCENT_CYAN);
    }

    private void updateBandButtons() {
        styleToggleBtn(btnList24, listShow24, UiKit.ACCENT_GREEN);
        styleToggleBtn(btnList56, listShow56, UiKit.ACCENT_GREEN);
    }

    private void triggerBackgroundRefresh() {
        if (pollBusy || isFinishing() || isDestroyed()) return;
        pollBusy = true;
        try {
            bgExecutor.execute(() -> {
                List<Models.WifiApInfo> scanned = null;
                try {
                    wifiCollector.maybeAutoTriggerScan();
                    String connBssid = wifiCollector.getConnectedBssid();
                    scanned = wifiCollector.collectScanResults(connBssid);
                } catch (Throwable ignored) {}
                final List<Models.WifiApInfo> result = scanned;
                mainHandler.post(() -> {
                    pollBusy = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (result != null && !result.isEmpty()) {
                        latestAps = result;
                    } else if (latestAps.isEmpty()) {
                        latestAps = new ArrayList<>(ApLiveStore.getLatest());
                    }
                    long scanWallMs = ApLiveStore.getLastScanWallMs();
                    if (scanWallMs > 0L && scanWallMs != lastDisplayedScanWallMs) {
                        lastDisplayedScanWallMs = scanWallMs;
                        lastRefreshStr = timeFmt.format(new Date(scanWallMs));
                    }
                    int annotVer = ApLiveStore.getAnnotationVersion();
                    if (scanWallMs == lastRenderedScanWallMs
                            && apSortMode == lastRenderedSortMode
                            && listShow24 == lastRenderedShow24
                            && listShow56 == lastRenderedShow56
                            && annotVer == lastRenderedAnnotVer
                            && colsVersion == lastRenderedColsVer
                            && latestAps.size() == lastRenderedCount) {
                        return;
                    }
                    renderRows();
                });
            });
        } catch (Throwable t) {
            pollBusy = false;
        }
    }

    private void renderRows() {
        final int seq = renderSeq.incrementAndGet();
        final List<Models.WifiApInfo> snap = new ArrayList<>(latestAps);
        final int sortM = apSortMode;
        final boolean s24 = listShow24;
        final boolean s56 = listShow56;
        final String kw = filterKeyword;
        final int sec = filterSec;
        final int minR = filterMinRssi;
        final boolean onlyNoted = filterOnlyNoted;
        final int cSort = colSortIdx;
        final boolean cAsc = colSortAsc;
        final long scanMs = ApLiveStore.getLastScanWallMs();
        final int annotVer = ApLiveStore.getAnnotationVersion();
        final int cVer = colsVersion;
        final int rawCnt = snap.size();
        try {
            bgExecutor.execute(() -> {
                if (seq != renderSeq.get()) return;
                List<Models.WifiApInfo> list = WifiPageController.filterAndSortAps(
                        snap, sortM, s24, s56, kw, sec, minR);
                if (onlyNoted) {
                    List<Models.WifiApInfo> noted = new ArrayList<>();
                    for (Models.WifiApInfo ap : list) {
                        if (ap.annotation != null && !ap.annotation.isEmpty()) noted.add(ap);
                    }
                    list = noted;
                }
                if (cSort >= 0) {
                    sortByColumn(list, cSort, cAsc);
                }
                final List<Models.WifiApInfo> immutable = Collections.unmodifiableList(list);
                if (seq != renderSeq.get()) return;
                mainHandler.post(() -> {
                    if (seq != renderSeq.get() || isFinishing() || isDestroyed()) return;
                    lastRenderedScanWallMs = scanMs;
                    lastRenderedSortMode = sortM;
                    lastRenderedShow24 = s24;
                    lastRenderedShow56 = s56;
                    lastRenderedAnnotVer = annotVer;
                    lastRenderedColsVer = cVer;
                    lastRenderedCount = rawCnt;
                    updateMetaText(immutable.size());
                    if (emptyTv != null) {
                        emptyTv.setVisibility(immutable.isEmpty() ? View.VISIBLE : View.GONE);
                    }
                    if (tableAdapter != null) {
                        tableAdapter.setItems(immutable);
                    }
                });
            });
        } catch (Throwable ignored) {}
    }

    private final class ApTableAdapter extends BaseAdapter {
        private List<Models.WifiApInfo> items = new ArrayList<>();

        void setItems(List<Models.WifiApInfo> next) {
            this.items = next != null ? next : new ArrayList<>();
            notifyDataSetChanged();
            if (keepSel && !selectedBssid.isEmpty() && listView != null && !this.items.isEmpty()) {
                for (int i = 0; i < this.items.size(); i++) {
                    if (selectedBssid.equalsIgnoreCase(this.items.get(i).bssid)) {
                        int first = listView.getFirstVisiblePosition();
                        int last = listView.getLastVisiblePosition();
                        if (last >= first && (i < first || i > last)) {
                            listView.setSelection(i);
                        }
                        break;
                    }
                }
            }
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            DetailRowHolder h = null;
            if (convertView != null && convertView.getTag() instanceof DetailRowHolder) {
                DetailRowHolder candidate = (DetailRowHolder) convertView.getTag();
                if (candidate.colsVersion == colsVersion) {
                    h = candidate;
                }
            }
            if (h == null) {
                h = createRowHolder();
                convertView = h.wrapper;
                convertView.setTag(h);
            }
            Models.WifiApInfo ap = items.get(position);
            boolean showSep = (colSortIdx < 0 && apSortMode == 1 && position > 0
                    && !TextUtils.equals(items.get(position - 1).ssid, ap.ssid));
            bindRowHolder(h, ap, position, showSep);
            return convertView;
        }
    }

    private DetailRowHolder createRowHolder() {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        View sep = new View(this);
        sep.setBackgroundColor(UiKit.BORDER_COLOR);
        sep.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 1)));
        sep.setVisibility(View.GONE);
        wrapper.addView(sep);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        TextView[] cells = new TextView[visibleCols.size()];
        int cellPadH = UiKit.dp(this, 5);
        int cellPadV = (rowSpacingDp <= 0) ? 1 : UiKit.dp(this, rowSpacingDp);
        for (int i = 0; i < visibleCols.size(); i++) {
            int colIdx = visibleCols.get(i);
            TextView tv = new TextView(this);
            tv.setTextColor(UiKit.TEXT_PRIMARY);
            tv.setTextSize(10f);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setIncludeFontPadding(false);
            tv.setGravity(COL_GRAVITY[colIdx] | Gravity.CENTER_VERTICAL);
            tv.setMaxLines(Integer.MAX_VALUE);
            tv.setPadding(cellPadH, cellPadV, cellPadH, cellPadV);
            tv.setLayoutParams(new LinearLayout.LayoutParams(
                    UiKit.dp(this, getEffectiveColWidthDp(colIdx, colWidthOverrides)), ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(tv);
            cells[i] = tv;
        }
        wrapper.addView(row);

        final DetailRowHolder h = new DetailRowHolder(colsVersion, wrapper, sep, row, cells);
        row.setOnClickListener(v -> {
            if (h.boundAp != null) {
                selectedBssid = orEmpty(h.boundAp.bssid);
                WifiPageController.showApDetailDialogStatic(
                        ApDetailTableActivity.this, h.boundAp, latestAps, () -> renderRows());
            }
        });
        row.setOnLongClickListener(v -> {
            if (h.boundAp != null) {
                showRowQuickActions(h.boundAp);
                return true;
            }
            return false;
        });
        return h;
    }

    private void bindRowHolder(DetailRowHolder h, Models.WifiApInfo ap, int idx, boolean showSep) {
        h.boundAp = ap;
        int sepVis = showSep ? View.VISIBLE : View.GONE;
        if (h.lastSepVis != sepVis) {
            h.sep.setVisibility(sepVis);
            h.lastSepVis = sepVis;
        }
        boolean isSel = !selectedBssid.isEmpty() && selectedBssid.equalsIgnoreCase(ap.bssid);
        int evenBg = oledBlack ? 0xFF000000 : 0xFF162033;
        int oddBg = oledBlack ? 0xFF0A0F1A : 0xFF1B273C;
        int bg = ap.isConnected ? 0xFF132A2E : (isSel ? 0xFF1A2E44 : ((idx % 2 == 0) ? evenBg : oddBg));
        if (h.lastBg != bg) {
            h.row.setBackgroundColor(bg);
            h.lastBg = bg;
        }
        float alpha = ap.stale ? 0.55f : 1.0f;
        if (h.lastAlpha != alpha) {
            h.row.setAlpha(alpha);
            h.lastAlpha = alpha;
        }

        long nowMs = System.currentTimeMillis();
        int n = Math.min(visibleCols.size(), h.cells.length);
        for (int i = 0; i < n; i++) {
            int colIdx = visibleCols.get(i);
            String val = cellValue(ap, colIdx);
            TextView tv = h.cells[i];
            if (!TextUtils.equals(h.lastTexts[i], val)) {
                tv.setText(val);
                h.lastTexts[i] = val;
            }
            int color = UiKit.TEXT_PRIMARY;
            if (colIdx == COL_SSID) {
                if (ap.isConnected) {
                    color = UiKit.ACCENT_GREEN;
                } else {
                    long ageMs = ap.lastSeenMs > 0L ? (nowMs - ap.lastSeenMs) : 0L;
                    if (ap.stale || ageMs > 60_000L) color = 0xFFF87171;
                    else if (ageMs > 10_000L) color = 0xFFFBBF24;
                }
            } else if (colIdx == COL_RSSI) {
                color = RFMath.wifiRssiColor(ap.rssiDbm);
            } else if (colIdx == 38 && ap.bssColorConflict) {
                color = 0xFFEF4444;
            } else if (colIdx == 40 && ap.diagBadges != null && !ap.diagBadges.isEmpty()) {
                color = 0xFFF59E0B;
            } else if (colIdx == COL_UTIL && ap.channelUtilPct >= 0) {
                color = ap.channelUtilPct > 75 ? RFMath.COLOR_POOR
                        : (ap.channelUtilPct > 50 ? RFMath.COLOR_FAIR : UiKit.TEXT_PRIMARY);
            } else if (colIdx == COL_MAC_GROUP && ap.macGroupId > 0) {
                color = MAC_GROUP_COLORS[(ap.macGroupId - 1) % MAC_GROUP_COLORS.length];
            } else if ("--".equals(val)) {
                color = UiKit.TEXT_SUB;
            }
            if (h.lastColors[i] != color) {
                tv.setTextColor(color);
                h.lastColors[i] = color;
            }
        }
    }

    private String cellValue(Models.WifiApInfo ap, int colIdx) {
        switch (colIdx) {
            case 0: return (ap.isConnected ? "● " : "") + ap.ssid;
            case 1: return ApLiveStore.formatMac(ap.bssid, macFmt);
            case 2: return orDash(ap.vendor);
            case 3: return orDash(ap.apName);
            case 4: return orDash(ap.apModel);
            case 5:
                ap.annotation = ApAnnotationStore.get(this, ap.bssid);
                return orDash(ap.annotation);
            case 6: return ap.rssiDbm + "dBm";
            case 7: return fastPct(ap.signalPct);
            case 8: return orDash(ap.band);
            case 9: return String.valueOf(ap.channel);
            case 10: return ap.centerChannel > 0 ? String.valueOf(ap.centerChannel) : "--";
            case 11: return orDash(ap.secondaryChannel);
            case 12: return (ap.centerFreqMHz > 0 ? ap.centerFreqMHz : ap.frequencyMHz) + "MHz";
            case 13: return ap.channelWidthMHz + "MHz";
            case 14: return orDash(ap.guardInterval);
            case 15: return ap.spatialStreams > 0 ? (ap.spatialStreams + "SS") : "--";
            case 16: return ap.stationCount >= 0 ? String.valueOf(ap.stationCount) : "--";
            case 17: return ap.channelUtilPct >= 0 ? (ap.channelUtilPct + "%") : "--";
            case 18: return WifiIeParser.formatRateMbps(ap.minMcsRateMbps);
            case 19: return WifiIeParser.formatRateMbps(ap.maxMcsRateMbps);
            case 20: return orDash(ap.supportedRates);
            case 21: return orDash(ap.extSupportedRates);
            case 22: return orDash(ap.basicRateSet);
            case 23: return orDash(ap.type80211);
            case 24: return orDash(ap.amendments);
            case 25: return orDash(ap.wifiGeneration);
            case 26: return orDash(ap.countryCode);
            case 27: return orDash(ap.bssType);
            case 28: return orDash(ap.security);
            case 29: return orDash(ap.groupCipher);
            case 30: return orDash(ap.pairwiseCipher);
            case 31: return orDash(ap.akmSuite);
            case 32: return ap.maxPowerDbm != Integer.MIN_VALUE ? (ap.maxPowerDbm + "dBm") : "--";
            case 33: return ap.macGroupId > 0 ? ("#" + ap.macGroupId) : "--";
            case 34:
                return (ap.detectCount > 0 && ap.minRssiDbm <= ap.maxRssiDbm)
                        ? (ap.minRssiDbm + "/" + ap.avgRssiDbm + "/" + ap.maxRssiDbm) : "--";
            case 35: return ap.detectCount > 0 ? String.valueOf(ap.detectCount) : "--";
            case 36: return orDash(ap.channelRange);
            case 37: return ap.sessionScans > 0 ? fastPct(ap.detectPct) : "--";
            case 38: return ap.bssColor > 0 ? (ap.bssColor + (ap.bssColorDisabled ? " 禁" : (ap.bssColorConflict ? " 冲" : ""))) : "--";
            case 39: return ap.ieCount > 0 ? (ap.ieCount + " / " + ap.ieTotalBytes + "B") : "--";
            case 40: return orDash(ap.diagBadges);
            default: return "--";
        }
    }

    private LinearLayout buildFilterPanel(int hp) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(UiKit.BG_ELEVATED);
        panel.setPadding(hp, UiKit.dp(this, 6), hp, UiKit.dp(this, 6));
        panel.setVisibility(View.GONE);

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        filterEdit = new EditText(this);
        filterEdit.setHint("搜索 SSID / BSSID / 厂商 / 备注");
        filterEdit.setHintTextColor(UiKit.TEXT_SUB);
        filterEdit.setTextColor(UiKit.TEXT_PRIMARY);
        filterEdit.setTextSize(11.5f);
        filterEdit.setSingleLine(true);
        filterEdit.setBackground(UiKit.roundedBg(this, UiKit.BG_DARK, UiKit.BORDER_COLOR, 4));
        int ep = UiKit.dp(this, 6);
        filterEdit.setPadding(ep, UiKit.dp(this, 4), ep, UiKit.dp(this, 4));
        filterEdit.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        filterEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                filterKeyword = s != null ? s.toString().trim() : "";
                updateFilterButtonUi();
                renderRows();
            }
        });
        Button clearBtn = UiKit.chipButton(this, "重置", false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = UiKit.dp(this, 6);
        clearBtn.setLayoutParams(clp);
        clearBtn.setOnClickListener(v -> {
            filterKeyword = "";
            filterSec = 0;
            filterMinRssi = -120;
            filterOnlyNoted = false;
            if (filterEdit != null && filterEdit.length() > 0) filterEdit.setText("");
            updateFilterChipStates();
            updateFilterButtonUi();
            renderRows();
        });
        searchRow.addView(filterEdit);
        searchRow.addView(clearBtn);
        panel.addView(searchRow);

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(0, UiKit.dp(this, 5), 0, 0);

        String[] secLabels = {"全部加密", "开放", "WPA2", "WPA3"};
        for (int i = 0; i < secLabels.length; i++) {
            final int secIdx = i;
            Button b = UiKit.chipButton(this, secLabels[i], i == 0);
            b.setOnClickListener(v -> {
                filterSec = secIdx;
                updateFilterChipStates();
                updateFilterButtonUi();
                renderRows();
            });
            secFilterBtns[i] = b;
            chipRow.addView(b);
        }
        final int[] rssiVals = {-120, -70, -80};
        String[] rssiLabels = {"不限信号", "≥-70", "≥-80"};
        for (int i = 0; i < rssiVals.length; i++) {
            final int rv = rssiVals[i];
            Button b = UiKit.chipButton(this, rssiLabels[i], i == 0);
            b.setOnClickListener(v -> {
                filterMinRssi = rv;
                updateFilterChipStates();
                updateFilterButtonUi();
                renderRows();
            });
            rssiFilterBtns[i] = b;
            chipRow.addView(b);
        }
        btnFilterNoted = UiKit.chipButton(this, "已备注", false);
        btnFilterNoted.setOnClickListener(v -> {
            filterOnlyNoted = !filterOnlyNoted;
            updateFilterChipStates();
            updateFilterButtonUi();
            renderRows();
        });
        chipRow.addView(btnFilterNoted);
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
    }

    private void updateFilterButtonUi() {
        if (btnListFilter == null) return;
        boolean hasActive = !filterKeyword.isEmpty() || filterSec != 0 || filterMinRssi > -120 || filterOnlyNoted;
        btnListFilter.setText(hasActive ? "筛选●" : "筛选");
        styleToggleBtn(btnListFilter, filterPanelVisible || hasActive, UiKit.ACCENT_CYAN);
    }

    private static void applyPresetToDraft(String[] preset, List<Integer> draftOrder, Set<Integer> draftHidden) {
        draftOrder.clear();
        draftHidden.clear();
        if (preset.length <= 1) {
            for (int i = 0; i < COL_KEYS.length; i++) draftOrder.add(i);
            return;
        }
        Set<Integer> picked = new HashSet<>();
        for (int i = 1; i < preset.length; i++) {
            int idx = findColIndex(preset[i]);
            if (idx >= 0 && picked.add(idx)) draftOrder.add(idx);
        }
        for (int i = 0; i < COL_KEYS.length; i++) {
            if (!picked.contains(i)) {
                draftOrder.add(i);
                draftHidden.add(i);
            }
        }
    }

    private static boolean defaultSortAscForColumn(int colIdx) {
        switch (colIdx) {
            case 6: case 7: case 12: case 13: case 15: case 16:
            case 17: case 18: case 19: case 32: case 34: case 35: case 37:
                return false;
            default:
                return true;
        }
    }

    private void sortByColumn(List<Models.WifiApInfo> list, final int colIdx, final boolean asc) {
        Collections.sort(list, (a, b) -> {
            int cmp = compareByColumn(a, b, colIdx);
            if (cmp != 0) return asc ? cmp : -cmp;
            int tie = Integer.compare(b.rssiDbm, a.rssiDbm);
            if (tie != 0) return tie;
            return orEmpty(a.bssid).compareToIgnoreCase(orEmpty(b.bssid));
        });
    }

    private int compareByColumn(Models.WifiApInfo a, Models.WifiApInfo b, int colIdx) {
        switch (colIdx) {
            case 6: return Integer.compare(a.rssiDbm, b.rssiDbm);
            case 7: return Integer.compare(a.signalPct, b.signalPct);
            case 9: return Integer.compare(a.channel, b.channel);
            case 10: return Integer.compare(a.centerChannel, b.centerChannel);
            case 12: return Integer.compare(a.centerFreqMHz > 0 ? a.centerFreqMHz : a.frequencyMHz,
                    b.centerFreqMHz > 0 ? b.centerFreqMHz : b.frequencyMHz);
            case 13: return Integer.compare(a.channelWidthMHz, b.channelWidthMHz);
            case 15: return Integer.compare(a.spatialStreams, b.spatialStreams);
            case 16: return Integer.compare(a.stationCount, b.stationCount);
            case 17: return Integer.compare(a.channelUtilPct, b.channelUtilPct);
            case 18: return Double.compare(a.minMcsRateMbps, b.minMcsRateMbps);
            case 19: return Double.compare(a.maxMcsRateMbps, b.maxMcsRateMbps);
            case 32: return Integer.compare(a.maxPowerDbm, b.maxPowerDbm);
            case 33: return Integer.compare(a.macGroupId, b.macGroupId);
            case 34: return Integer.compare(a.avgRssiDbm, b.avgRssiDbm);
            case 35: return Integer.compare(a.detectCount, b.detectCount);
            case 37: return Integer.compare(a.detectPct, b.detectPct);
            case 38: return Integer.compare(a.bssColor, b.bssColor);
            case 39: return Integer.compare(a.ieCount, b.ieCount);
            case 40: return orEmpty(a.diagBadges).compareToIgnoreCase(orEmpty(b.diagBadges));
            default: {
                String sa = cellValue(a, colIdx);
                String sb = cellValue(b, colIdx);
                return sa.compareToIgnoreCase(sb);
            }
        }
    }

    private void showRowQuickActions(final Models.WifiApInfo ap) {
        selectedBssid = orEmpty(ap.bssid);
        String fmtMac = ApLiveStore.formatMac(ap.bssid, macFmt);
        boolean locating = ApLocatorBeep.isTargeting(ap.bssid);
        String[] items = {
                "复制 BSSID (" + fmtMac + ")",
                "复制指定列值",
                "复制完整参数报告",
                locating ? "停止声学寻源" : "声学寻源 (盖革提示音)",
                "与另一 AP 对比",
                "查看详情 / 备注",
                "导出 Beacon (.pcap)"
        };
        new AlertDialog.Builder(this)
                .setTitle(ap.ssid + " (" + fmtMac + ")")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        copyText("BSSID", fmtMac, "已复制 BSSID: " + fmtMac);
                    } else if (which == 1) {
                        showSingleCellCopyPicker(ap);
                    } else if (which == 2) {
                        copyText("AP_Report", WifiIeParser.formatApTextReport(ap), "已复制 AP 参数报告");
                    } else if (which == 3) {
                        if (locating) {
                            ApLocatorBeep.stop();
                            Toast.makeText(this, "已停止声学寻源", Toast.LENGTH_SHORT).show();
                        } else {
                            ApLocatorBeep.start(ap.bssid, ap.ssid, ap.rssiDbm);
                            Toast.makeText(this, "已开启声学寻源（越近音越高越密）", Toast.LENGTH_SHORT).show();
                        }
                    } else if (which == 4) {
                        ApDiffDialog.showPickerAndDiff(this, ap, latestAps);
                    } else if (which == 5) {
                        WifiPageController.showApDetailDialogStatic(
                                ApDetailTableActivity.this, ap, latestAps, () -> renderRows());
                    } else if (which == 6) {
                        WifiPageController.exportSingleApPcap(ApDetailTableActivity.this, ap);
                    }
                })
                .show();
    }

    private void showSingleCellCopyPicker(final Models.WifiApInfo ap) {
        if (visibleCols.isEmpty()) return;
        final String[] labels = new String[visibleCols.size()];
        final String[] values = new String[visibleCols.size()];
        for (int i = 0; i < visibleCols.size(); i++) {
            int colIdx = visibleCols.get(i);
            String val = cellValue(ap, colIdx);
            values[i] = val;
            labels[i] = COL_HEADERS[colIdx] + ": " + val;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择要复制的列")
                .setItems(labels, (d, which) -> copyText(COL_HEADERS[visibleCols.get(which)],
                        values[which], "已复制: " + values[which]))
                .setNegativeButton("取消", null)
                .show();
    }

    private void copyText(String label, String text, String toastMsg) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
                Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {}
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String orDash(String s) {
        return (s != null && !s.isEmpty()) ? s : "--";
    }

    private static final class Api30InsetsHelper {
        static void applySystemBarPadding(final View root) {
            if (Build.VERSION.SDK_INT < 30) return;
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
                return insets;
            });
            root.requestApplyInsets();
        }
    }
}
