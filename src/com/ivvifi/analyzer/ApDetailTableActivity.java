package com.ivvifi.analyzer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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

    private static final int ORIENT_AUTO = 0;
    private static final int ORIENT_PORTRAIT = 1;
    private static final int ORIENT_LANDSCAPE = 2;

    private static final int COL_SSID = 0;
    private static final int COL_RSSI = 6;
    private static final int COL_UTIL = 17;

    private static final String[] COL_KEYS = {
            "ssid", "bssid", "vendor", "ap_name", "ap_model", "note",
            "rssi", "sig_pct",
            "band", "pri_ch", "ctr_ch", "sec_ch", "ctr_freq", "bw", "gi",
            "streams", "stations", "util", "min_mcs", "max_mcs",
            "supp_rates", "ext_rates", "basic_rates",
            "type_11", "amendments", "wifi_gen", "country", "bss_type",
            "security", "grp_cipher", "pw_cipher", "akm", "max_pwr"
    };

    private static final String[] COL_HEADERS = {
            "SSID", "BSSID", "厂商", "AP 名称", "AP 型号", "备注",
            "RSSI", "信号质量",
            "频段", "主信道", "中心信道", "辅助信道", "中心频率", "频宽", "Guard Interval",
            "空间流", "在线终端数", "信道利用率", "最低 MCS 速率", "最高 MCS 速率",
            "支持速率", "扩展支持速率", "基本速率集",
            "802.11 协议", "802.11 修订", "Wi-Fi 世代", "国家/地区", "BSS 类型",
            "加密方式", "Group Cipher", "Pairwise Cipher", "AKM Suite", "最大发射功率"
    };

    private static final int[] COL_WIDTH_DP = {
            132, 126, 114, 108, 108, 104,
            66, 66,
            52, 58, 64, 78, 76, 60, 92,
            56, 72, 72, 92, 92,
            126, 118, 108,
            104, 104, 76, 68, 66,
            94, 92, 112, 114, 84
    };

    private static final int[] COL_GRAVITY = {
            Gravity.START, Gravity.START, Gravity.START, Gravity.START, Gravity.START, Gravity.START,
            Gravity.END, Gravity.END,
            Gravity.CENTER, Gravity.CENTER, Gravity.CENTER, Gravity.CENTER, Gravity.END, Gravity.CENTER, Gravity.CENTER,
            Gravity.CENTER, Gravity.END, Gravity.END, Gravity.END, Gravity.END,
            Gravity.START, Gravity.START, Gravity.START,
            Gravity.START, Gravity.START, Gravity.CENTER, Gravity.CENTER, Gravity.CENTER,
            Gravity.START, Gravity.START, Gravity.START, Gravity.START, Gravity.END
    };

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private WifiCollector wifiCollector;
    private List<Models.WifiApInfo> latestAps = new ArrayList<>();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private final List<Integer> colOrder = new ArrayList<>();
    private final Set<Integer> hiddenCols = new HashSet<>();
    private final List<Integer> visibleCols = new ArrayList<>();
    private int orientMode = ORIENT_AUTO;
    private int colsVersion = 0;

    private int apSortMode = 0;
    private boolean listShow24 = true;
    private boolean listShow56 = true;
    private volatile boolean pollBusy = false;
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
    private Button btnList24, btnList56;
    private LinearLayout headerRow;
    private View headerDivider;
    private FrameLayout bodyFrame;
    private ListView listView;
    private ApTableAdapter tableAdapter;
    private TextView emptyTv;

    private static final class DetailRowHolder {
        final int colsVersion;
        final LinearLayout wrapper;
        final View sep;
        final LinearLayout row;
        final TextView[] cells;
        Models.WifiApInfo boundAp;

        DetailRowHolder(int colsVersion, LinearLayout wrapper, View sep, LinearLayout row, TextView[] cells) {
            this.colsVersion = colsVersion;
            this.wrapper = wrapper;
            this.sep = sep;
            this.row = row;
            this.cells = cells;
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
        updatePauseButtonUi();
        mainHandler.removeCallbacks(pollTask);
        mainHandler.post(pollTask);
    }

    @Override
    protected void onPause() {
        super.onPause();
        mainHandler.removeCallbacks(pollTask);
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
        if (savedHidden != null && !savedHidden.isEmpty()) {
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

    private View buildContentView() {
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_DARK);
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
                        latestAps, apSortMode, listShow24, listShow56).size());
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
        btnSortRssi.setOnClickListener(v -> { apSortMode = 0; updateSortButtons(); renderRows(); });
        btnSortSsid.setOnClickListener(v -> { apSortMode = 1; updateSortButtons(); renderRows(); });
        btnSortAp.setOnClickListener(v -> { apSortMode = 2; updateSortButtons(); renderRows(); });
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
        ctrlHsv.addView(ctrlRow);
        root.addView(ctrlHsv);

        // Sticky header + vertical ScrollView inside synchronized HorizontalScrollView
        HorizontalScrollView tableHsv = new HorizontalScrollView(this);
        tableHsv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        tableHsv.setFillViewport(true);

        LinearLayout tableWrap = new LinearLayout(this);
        tableWrap.setOrientation(LinearLayout.VERTICAL);

        headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setBackgroundColor(UiKit.BG_ELEVATED);
        tableWrap.addView(headerRow);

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
        if (metaTv == null) return;
        String suffix = ApLiveStore.isPaused() ? "已暂停" : lastRefreshStr;
        metaTv.setText(count + " · " + suffix);
    }

    private int computeVisibleTableWidthPx() {
        int total = 0;
        for (int colIdx : visibleCols) {
            total += UiKit.dp(this, COL_WIDTH_DP[colIdx]);
        }
        return Math.max(total, UiKit.dp(this, 120));
    }

    private void syncTableWidth(int totalW) {
        if (headerRow != null) {
            headerRow.setLayoutParams(new LinearLayout.LayoutParams(totalW, ViewGroup.LayoutParams.WRAP_CONTENT));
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
        headerRow.removeAllViews();
        int cellPadH = UiKit.dp(this, 6);
        int cellPadV = UiKit.dp(this, 7);
        for (int colIdx : visibleCols) {
            TextView tv = new TextView(this);
            tv.setText(COL_HEADERS[colIdx]);
            tv.setTextColor(UiKit.ACCENT_CYAN);
            tv.setTextSize(10f);
            tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tv.setGravity(COL_GRAVITY[colIdx] | Gravity.CENTER_VERTICAL);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setPadding(cellPadH, cellPadV, cellPadH, cellPadV);
            tv.setLayoutParams(new LinearLayout.LayoutParams(
                    UiKit.dp(this, COL_WIDTH_DP[colIdx]), ViewGroup.LayoutParams.WRAP_CONTENT));
            headerRow.addView(tv);
        }
        syncTableWidth(computeVisibleTableWidthPx());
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
        final int[] draftOrient = {orientMode};
        final int[] draftScanSec = {ApLiveStore.getScanIntervalSec(this)};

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

        TextView colTitle = new TextView(this);
        colTitle.setText("显示列");
        colTitle.setTextColor(UiKit.ACCENT_CYAN);
        colTitle.setTextSize(11.5f);
        colTitle.setTypeface(Typeface.DEFAULT_BOLD);
        colTitle.setPadding(0, 0, 0, UiKit.dp(this, 6));
        container.addView(colTitle);

        final ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 320)));
        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        container.addView(sv);

        final DragReorderController dragCtrl = new DragReorderController(this, sv, listBox, draftOrder);
        for (int pos = 0; pos < draftOrder.size(); pos++) {
            listBox.addView(buildDraggableColRow(draftOrder.get(pos), pos, draftOrder, draftHidden, dragCtrl));
        }

        new AlertDialog.Builder(this)
                .setTitle("设置")
                .setView(container)
                .setNeutralButton("恢复默认", (d, w) -> {
                    orientMode = ORIENT_AUTO;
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
                    ApLiveStore.setScanIntervalSec(this, draftScanSec[0]);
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
            final Set<Integer> draftHidden, final DragReorderController dragCtrl) {
        final LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setBackgroundColor((pos % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
        item.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 3), UiKit.dp(this, 4), UiKit.dp(this, 3));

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
        label.setTextSize(12.5f);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        item.addView(label);

        TextView handle = new TextView(this);
        handle.setText("≡");
        handle.setTextColor(UiKit.ACCENT_CYAN);
        handle.setTextSize(18f);
        handle.setGravity(Gravity.CENTER);
        handle.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(this, 44), UiKit.dp(this, 34)));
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
        styleToggleBtn(btnSortRssi, apSortMode == 0, UiKit.ACCENT_CYAN);
        styleToggleBtn(btnSortSsid, apSortMode == 1, UiKit.ACCENT_CYAN);
        styleToggleBtn(btnSortAp, apSortMode == 2, UiKit.ACCENT_CYAN);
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
        List<Models.WifiApInfo> list = WifiPageController.filterAndSortAps(
                latestAps, apSortMode, listShow24, listShow56);
        lastRenderedScanWallMs = ApLiveStore.getLastScanWallMs();
        lastRenderedSortMode = apSortMode;
        lastRenderedShow24 = listShow24;
        lastRenderedShow56 = listShow56;
        lastRenderedAnnotVer = ApLiveStore.getAnnotationVersion();
        lastRenderedColsVer = colsVersion;
        lastRenderedCount = latestAps.size();

        updateMetaText(list.size());
        if (emptyTv != null) {
            emptyTv.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (tableAdapter != null) {
            tableAdapter.setItems(list);
        }
    }

    private final class ApTableAdapter extends BaseAdapter {
        private List<Models.WifiApInfo> items = new ArrayList<>();

        void setItems(List<Models.WifiApInfo> next) {
            this.items = next != null ? next : new ArrayList<>();
            notifyDataSetChanged();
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
            boolean showSep = (apSortMode == 1 && position > 0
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
        TextView[] cells = new TextView[visibleCols.size()];
        int cellPadH = UiKit.dp(this, 6);
        int cellPadV = UiKit.dp(this, 7);
        for (int i = 0; i < visibleCols.size(); i++) {
            int colIdx = visibleCols.get(i);
            TextView tv = new TextView(this);
            tv.setTextColor(UiKit.TEXT_PRIMARY);
            tv.setTextSize(10f);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setGravity(COL_GRAVITY[colIdx] | Gravity.CENTER_VERTICAL);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setPadding(cellPadH, cellPadV, cellPadH, cellPadV);
            tv.setLayoutParams(new LinearLayout.LayoutParams(
                    UiKit.dp(this, COL_WIDTH_DP[colIdx]), ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(tv);
            cells[i] = tv;
        }
        wrapper.addView(row);

        final DetailRowHolder h = new DetailRowHolder(colsVersion, wrapper, sep, row, cells);
        row.setOnClickListener(v -> {
            if (h.boundAp != null) {
                WifiPageController.showApDetailDialogStatic(
                        ApDetailTableActivity.this, h.boundAp, latestAps, () -> renderRows());
            }
        });
        return h;
    }

    private void bindRowHolder(DetailRowHolder h, Models.WifiApInfo ap, int idx, boolean showSep) {
        h.boundAp = ap;
        h.sep.setVisibility(showSep ? View.VISIBLE : View.GONE);
        int bg = ap.isConnected ? 0xFF132A2E : ((idx % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
        h.row.setBackgroundColor(bg);

        for (int i = 0; i < visibleCols.size(); i++) {
            int colIdx = visibleCols.get(i);
            String val = cellValue(ap, colIdx);
            TextView tv = h.cells[i];
            if (!TextUtils.equals(tv.getText(), val)) {
                tv.setText(val);
            }
            int color = UiKit.TEXT_PRIMARY;
            if (colIdx == COL_SSID && ap.isConnected) {
                color = UiKit.ACCENT_GREEN;
            } else if (colIdx == COL_RSSI) {
                color = RFMath.wifiRssiColor(ap.rssiDbm);
            } else if (colIdx == COL_UTIL && ap.channelUtilPct >= 0) {
                color = ap.channelUtilPct > 75 ? RFMath.COLOR_POOR
                        : (ap.channelUtilPct > 50 ? RFMath.COLOR_FAIR : UiKit.TEXT_PRIMARY);
            } else if ("--".equals(val)) {
                color = UiKit.TEXT_SUB;
            }
            tv.setTextColor(color);
        }
    }

    private String cellValue(Models.WifiApInfo ap, int colIdx) {
        switch (colIdx) {
            case 0: return (ap.isConnected ? "● " : "") + ap.ssid;
            case 1: return orDash(ap.bssid);
            case 2: return orDash(ap.vendor);
            case 3: return orDash(ap.apName);
            case 4: return orDash(ap.apModel);
            case 5:
                ap.annotation = ApAnnotationStore.get(this, ap.bssid);
                return orDash(ap.annotation);
            case 6: return ap.rssiDbm + "dBm";
            case 7: return ap.signalPct + "%";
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
            default: return "--";
        }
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
