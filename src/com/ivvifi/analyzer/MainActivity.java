package com.ivvifi.analyzer;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
/**
 * Main coordinator Activity managing navigation, lifecycle, permissions, and telemetry polling.
 */
public class MainActivity extends Activity {
    private static final int REQ_PERMS = 1001, REQ_PICK_FLOORPLAN = 1002;
    private static final long POLL_INTERVAL_MS = 2000L;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat hhmmss = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final Date tmpDate = new Date(); private final long[] tabRefreshMs = new long[4]; private String lastTopTimeText = "";
    private WifiCollector wifiCollector; private CellularCollector cellularCollector; private SnapshotManager snapshotManager;
    private WifiPageController wifiPage; private CellularPageController cellPage; private GnssPageController gnssPage;
    private DevicePageController devicePage; private ToolsPageController toolsPage;
    private LinearLayout topBar, bottomBar;
    private FrameLayout contentHost;
    private TextView timeStatusTv;
    private Button pauseBtn;
    private final List<Button> navBtns = new ArrayList<>();
    private final List<View> pageViews = new ArrayList<>();
    private int activeTab = 0;
    private boolean paused = false, trackRecording = false, bgMonitorEnabled = false, initialized = false, resumed = false;
    private final UiKit.TabSwipeHelper swipeHelper = new UiKit.TabSwipeHelper();
    private final UiKit.TabSwipeHelper.Callback swipeCallback = new UiKit.TabSwipeHelper.Callback() {
        @Override public int getActiveTab() { return activeTab; }
        @Override public int getTabCount() { return pageViews.size(); }
        @Override public View getActivePageView() { return pageViews.get(activeTab); }
        @Override public void onSwitchTab(int nextTab) { selectTab(nextTab, true); }
        @Override public void onCancelChildTouch(MotionEvent c) { MainActivity.super.dispatchTouchEvent(c); }
    };
    private volatile boolean pollBusy = false;
    private volatile Models.WifiConnectionInfo latestWifiConn = new Models.WifiConnectionInfo();
    private volatile Models.CellularSummary latestCellular = new Models.CellularSummary();
    private Models.ExportResult lastExportResult = null;
    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            if (!resumed && (!isBackgroundActive() || ApLiveStore.isDetailTableVisible())) return;
            if (initialized && !paused && !pollBusy && !ApLiveStore.isDetailTableVisible()) triggerBackgroundPoll(false);
            mainHandler.postDelayed(this, activeTab == 0 ? ApLiveStore.getPollDelayMs(MainActivity.this) : POLL_INTERVAL_MS);
        }
    };
    private final Runnable clockTask = new Runnable() {
        @Override public void run() { updateTopTimeText(); mainHandler.postDelayed(this, 1000L); }
    };
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            wifiCollector = new WifiCollector(this);
            cellularCollector = new CellularCollector(this);
            snapshotManager = new SnapshotManager();
            buildRootLayout();
            initialized = true;
            requestNeededPermissions();
            mainHandler.postDelayed(this::startDeferredTelemetry, 600L);
        } catch (Throwable t) {
            DiagLog.warn("Startup", "onCreate 异常", t);
            setContentView(UiKit.buildCrashFallbackView(this, t));
        }
    }
    private void startDeferredTelemetry() {
        if (!initialized || isFinishing() || isDestroyed()) return;
        try {
            wifiCollector.registerCallbacks(bgExecutor, () -> mainHandler.post(() -> {
                if (initialized && !paused && (resumed || isBackgroundActive()) && !ApLiveStore.isDetailTableVisible()) triggerBackgroundPoll(true);
            }));
        } catch (Throwable t) { DiagLog.warn("Startup", "WiFi 回调注册异常", t); }
        try {
            cellularCollector.registerListeners(bgExecutor);
            cellPage.updateSimSlots(cellularCollector.getActiveSims(), cellularCollector.getSelectedSubId());
        } catch (Throwable t) { DiagLog.warn("Startup", "蜂窝监听注册异常", t); }
        mainHandler.removeCallbacks(pollTask);
        mainHandler.post(pollTask);
    }
    @Override
    protected void onResume() {
        super.onResume(); resumed = true;
        if (!initialized) return;
        try {
            if (wifiCollector != null) wifiCollector.refreshNetworkCallbackIfNeeded();
            if (hasLocationPerm() && gnssPage != null) gnssPage.startGnssUpdates();
            if (devicePage != null) devicePage.setSensorsActive(activeTab == 3); if (gnssPage != null) gnssPage.setCompassActive(activeTab == 2);
            paused = ApLiveStore.isPaused(); if (pauseBtn != null) { pauseBtn.setText(paused ? "继续" : "暂停"); pauseBtn.setBackground(UiKit.roundedBg(this, paused ? RFMath.COLOR_FAIR : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6)); pauseBtn.setTextColor(paused ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY); }
            mainHandler.removeCallbacks(clockTask); mainHandler.post(clockTask); mainHandler.removeCallbacks(pollTask); mainHandler.post(pollTask);
        } catch (Throwable t) { DiagLog.warn("Lifecycle", "onResume 异常", t); }
    }
    @Override
    protected void onPause() {
        super.onPause(); resumed = false;
        if (!initialized) return;
        mainHandler.removeCallbacks(clockTask); if (!isBackgroundActive() || ApLiveStore.isDetailTableVisible()) mainHandler.removeCallbacks(pollTask);
        try {
            if (devicePage != null) devicePage.setSensorsActive(false); if (gnssPage != null) gnssPage.setCompassActive(false);
            if (!isBackgroundActive() && gnssPage != null) gnssPage.stopGnssUpdates();
        } catch (Throwable ignored) {}
    }
    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        try { if (gnssPage != null) { gnssPage.stopGnssUpdates(); gnssPage.setCompassActive(false); } if (devicePage != null) devicePage.setSensorsActive(false); } catch (Throwable ignored) {}
        try { if (wifiCollector != null) wifiCollector.unregisterCallbacks(); if (cellularCollector != null) cellularCollector.unregisterListeners(); } catch (Throwable ignored) {}
        try { ApLocatorBeep.stop(); if (wifiPage != null) wifiPage.shutdown(); TrackingForegroundService.stop(this); bgExecutor.shutdownNow(); } catch (Throwable ignored) {}
        super.onDestroy();
    }
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (initialized && contentHost != null && swipeHelper.onTouch(this, contentHost, ev, swipeCallback)) return true;
        return super.dispatchTouchEvent(ev);
    }
    private boolean isBackgroundActive() { return trackRecording || bgMonitorEnabled; }
    private void syncForegroundService() {
        if (isBackgroundActive()) {
            String st = (trackRecording ? "轨迹点:" + snapshotManager.getTrackPointCount() + " " : "")
                    + (bgMonitorEnabled ? "基站/Wi-Fi监测中" : "后台路测中");
            TrackingForegroundService.startOrUpdate(this, st);
        } else TrackingForegroundService.stop(this);
    }
    private void buildRootLayout() {
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(UiKit.BG_DARK);
        topBar = new LinearLayout(this); topBar.setOrientation(LinearLayout.HORIZONTAL); topBar.setGravity(Gravity.CENTER_VERTICAL); topBar.setBackgroundColor(UiKit.BG_ELEVATED);
        topBar.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 8), UiKit.dp(this, 12), UiKit.dp(this, 8));
        TextView titleTv = new TextView(this); titleTv.setText("iVViFi"); titleTv.setTextColor(UiKit.ACCENT_CYAN); titleTv.setTextSize(18f); titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setOnClickListener(v -> showAboutDialog());
        timeStatusTv = new TextView(this); timeStatusTv.setTextColor(UiKit.TEXT_SUB); timeStatusTv.setTextSize(9.5f); timeStatusTv.setTypeface(Typeface.MONOSPACE);
        timeStatusTv.setMaxLines(2); timeStatusTv.setLineSpacing(0f, 0.95f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMargins(UiKit.dp(this, 10), 0, UiKit.dp(this, 6), 0);
        timeStatusTv.setLayoutParams(tlp);
        pauseBtn = UiKit.chipButton(this, "暂停", false);
        pauseBtn.setOnClickListener(v -> {
            paused = !paused; ApLiveStore.setPaused(paused);
            pauseBtn.setText(paused ? "继续" : "暂停");
            pauseBtn.setBackground(UiKit.roundedBg(this, paused ? RFMath.COLOR_FAIR : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
            pauseBtn.setTextColor(paused ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
        });
        Button snapBtn = UiKit.chipButton(this, "快照", true);
        snapBtn.setOnClickListener(v -> captureSnapshotNow());
        topBar.addView(titleTv); topBar.addView(timeStatusTv); topBar.addView(pauseBtn); topBar.addView(snapBtn);
        root.addView(topBar);
        initPageControllers();
        contentHost = new FrameLayout(this);
        contentHost.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        View[] pages = {wifiPage.getView(), cellPage.getView(), gnssPage.getView(), devicePage.getView(), toolsPage.getView()};
        int pad = UiKit.dp(this, 10);
        for (int i = 0; i < pages.length; i++) {
            ScrollView sv = new ScrollView(this);
            sv.setFillViewport(true); sv.setPadding(pad, pad, pad, pad); sv.addView(pages[i]);
            sv.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            if (i == 0) wifiPage.attachScrollView(sv); else if (i == 1) cellPage.attachScrollView(sv); else if (i == 2) gnssPage.attachScrollView(sv);
            pageViews.add(sv); contentHost.addView(sv);
        }
        root.addView(contentHost);
        bottomBar = new LinearLayout(this); bottomBar.setOrientation(LinearLayout.HORIZONTAL); bottomBar.setBackgroundColor(UiKit.BG_ELEVATED);
        bottomBar.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 6), UiKit.dp(this, 4), UiKit.dp(this, 6));
        String[] navTitles = {"WiFi", "蜂窝", "定位", "设备", "工具"};
        for (int i = 0; i < navTitles.length; i++) {
            final int idx = i;
            Button nb = new Button(this);
            nb.setText(navTitles[i]); nb.setAllCaps(false); nb.setTextSize(12.5f); nb.setBackgroundColor(0);
            nb.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            nb.setOnClickListener(v -> selectTab(idx, true));
            navBtns.add(nb); bottomBar.addView(nb);
        }
        root.addView(bottomBar);
        selectTab(0, false);
        applyEdgeToEdgeInsets(root);
        setContentView(root);
    }
    private void showAboutDialog() {
        new AlertDialog.Builder(this).setTitle("iVViFi")
                .setMessage("版本 " + SnapshotManager.getAppVersion(this)
                        + "\n\n离线无线射频与设备诊断工具，支持 Wi-Fi 频谱与信道分析、4G/5G 蜂窝信号监测、GNSS 卫星定位、设备传感器检测及数据导出。")
                .setPositiveButton("确定", null).show();
    }
    private void updateTopTimeText() {
        if (timeStatusTv == null) return;
        if (activeTab >= 4) { if (timeStatusTv.getVisibility() != View.INVISIBLE) timeStatusTv.setVisibility(View.INVISIBLE); return; }
        if (timeStatusTv.getVisibility() != View.VISIBLE) timeStatusTv.setVisibility(View.VISIBLE);
        tmpDate.setTime(System.currentTimeMillis()); String nowStr = hhmmss.format(tmpDate);
        long r = tabRefreshMs[activeTab]; String refStr = "--"; if (r > 0L) { tmpDate.setTime(r); refStr = hhmmss.format(tmpDate); }
        String txt = "当前 " + nowStr + "\n刷新 " + refStr; if (!txt.equals(lastTopTimeText)) { lastTopTimeText = txt; timeStatusTv.setText(txt); }
    }
    @SuppressWarnings("deprecation")
    private void applyEdgeToEdgeInsets(View root) {
        final int baseTop = topBar.getPaddingTop(), baseBot = bottomBar.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (insets == null) return null;
            try {
                int[] tb = Build.VERSION.SDK_INT >= 30 ? Api30InsetsHelper.getTopBottom(insets)
                        : new int[]{insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetBottom()};
                topBar.setPadding(topBar.getPaddingLeft(), baseTop + tb[0], topBar.getPaddingRight(), topBar.getPaddingBottom());
                bottomBar.setPadding(bottomBar.getPaddingLeft(), bottomBar.getPaddingTop(), bottomBar.getPaddingRight(), baseBot + tb[1]);
            } catch (Throwable t) { DiagLog.warn("Insets", "WindowInsets 适配异常", t); }
            return insets;
        });
    }
    private void initPageControllers() {
        wifiPage = new WifiPageController(this, new WifiPageController.Host() {
            @Override public void onRequestPickFloorplan() { openFloorplanPicker(); }
            @Override public void onRequestPermissions() { requestNeededPermissions(); }
            @Override public void onTriggerWifiScan() {
                bgExecutor.execute(() -> {
                    boolean ok = wifiCollector.triggerScan();
                    mainHandler.post(() -> { toast(ok ? "正在扫描" : "扫描受限，已刷新缓存"); triggerBackgroundPoll(true); });
                });
            }
        });
        cellPage = new CellularPageController(this, new CellularPageController.Host() {
            @Override public void onSimSelected(int subId) {
                cellularCollector.setSelectedSubId(subId, bgExecutor);
                cellPage.updateSimSlots(cellularCollector.getActiveSims(), subId);
                triggerBackgroundPoll(false);
            }
            @Override public String getCurrentGpsShort() { return gnssPage.getCurrentGpsShort(); }
        });
        gnssPage = new GnssPageController(this, new GnssPageController.Host() {
            @Override public boolean isTrackRecording() { return trackRecording; }
            @Override public void onToggleTrackRecording() {
                trackRecording = !trackRecording; syncForegroundService();
                toast(trackRecording ? "已开始记录轨迹" : "已停止轨迹记录");
            }
            @Override public void onClearTrack() { snapshotManager.clearTrack(); }
            @Override public void onExportTrackKml() { runExport("ivvifi_track", "kml", "application/vnd.google-earth.kml+xml", snapshotManager.buildKmlTrack()); }
            @Override public void onExportTrackGpx() { runExport("ivvifi_track", "gpx", "application/gpx+xml", snapshotManager.buildGpxTrack()); }
            @Override public List<Models.TrackPoint> getTrackPoints() { return snapshotManager.getTrackPoints(); }
            @Override public boolean isGnssTabVisible() { return activeTab == 2; }
            @Override public void onNewLocationFix(Models.GnssFixInfo fix) { recordTrackPointIfActive(fix); }
            @Override public void onGnssDataRefreshed(long t) { if (t > 0L) { tabRefreshMs[2] = t; updateTopTimeText(); } }
        });
        devicePage = new DevicePageController(this);
        toolsPage = new ToolsPageController(this, new ToolsPageController.Host() {
            @Override public int getSnapshotCount() { return snapshotManager.getSnapshotCount(); }
            @Override public int getTrackPointCount() { return snapshotManager.getTrackPointCount(); }
            @Override public boolean isBgMonitorEnabled() { return bgMonitorEnabled; }
            @Override public void onToggleBgMonitor() { bgMonitorEnabled = !bgMonitorEnabled; syncForegroundService(); }
            @Override public void onCaptureSnapshot() { captureSnapshotNow(); }
            @Override public void onClearSnapshots() { snapshotManager.clearSnapshots(); }
            @Override public void onExportCsv() { runExport("ivvifi_summary", "csv", "text/csv", snapshotManager.buildCsvSummary()); }
            @Override public void onExportJson() { runExport("ivvifi_report", "json", "application/json", snapshotManager.buildJsonReport(MainActivity.this)); }
            @Override public void onExportKml() { runExport("ivvifi_track", "kml", "application/vnd.google-earth.kml+xml", snapshotManager.buildKmlTrack()); }
            @Override public void onExportGpx() { runExport("ivvifi_track", "gpx", "application/gpx+xml", snapshotManager.buildGpxTrack()); }
            @Override public void onShareLastExport() { shareLastExport(); }
        });
    }
    private void recordTrackPointIfActive(Models.GnssFixInfo fix) {
        if (!trackRecording || fix == null) return;
        Models.TrackPoint tp = new Models.TrackPoint();
        tp.timeMs = fix.timeMs; tp.lat = fix.latitude; tp.lon = fix.longitude; tp.altM = fix.altitudeM; tp.accM = fix.accuracyM;
        if (latestCellular != null && latestCellular.servingCell != null) {
            tp.cellRsrp = latestCellular.servingCell.rsrp; tp.cellRat = latestCellular.servingCell.rat; tp.cellPci = latestCellular.servingCell.pci;
        }
        if (latestWifiConn != null && latestWifiConn.connected) { tp.wifiRssi = latestWifiConn.rssiDbm; tp.wifiSsid = latestWifiConn.ssid; }
        snapshotManager.addTrackPoint(tp);
        if (activeTab == 2) gnssPage.refreshTrackMap();
    }
    private void selectTab(int idx, boolean triggerPoll) {
        int prev = activeTab; activeTab = idx;
        for (int i = 0; i < pageViews.size(); i++) {
            boolean act = (i == idx);
            navBtns.get(i).setTextColor(act ? UiKit.ACCENT_CYAN : UiKit.TEXT_SUB);
            navBtns.get(i).setTypeface(act ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            if (!triggerPoll || prev == idx) {
                View pv = pageViews.get(i); pv.animate().cancel(); pv.setTranslationX(0f); pv.setAlpha(1f);
                pv.setTag(act); pv.setVisibility(act ? View.VISIBLE : View.GONE);
            } else if (i != prev && i != idx) {
                View pv = pageViews.get(i); pv.animate().cancel(); pv.setTranslationX(0f); pv.setAlpha(1f);
                pv.setTag(Boolean.FALSE); pv.setVisibility(View.GONE);
            }
        }
        if (triggerPoll && prev != idx) {
            UiKit.animatePageSwitch(pageViews.get(prev), pageViews.get(idx), idx > prev ? 1 : -1, contentHost.getWidth());
        }
        devicePage.setSensorsActive(idx == 3);
        gnssPage.setCompassActive(idx == 2);
        updateTopTimeText();
        if (idx == 0) wifiPage.renderCurrentSubTab();
        else if (idx == 1) cellPage.renderCurrentSubTab();
        else if (idx == 2) gnssPage.renderCurrentSubTab();
        else if (idx == 3) devicePage.renderCurrentSubTab();
        else if (idx == 4) toolsPage.updateExportStats();
        if (triggerPoll) triggerBackgroundPoll(false);
    }
    private void triggerBackgroundPoll(final boolean wifiScanOnly) {
        if (!initialized || pollBusy) return;
        pollBusy = true;
        final int tab = activeTab;
        final boolean needBg = isBackgroundActive();
        bgExecutor.execute(() -> {
            try {
                final boolean doWifi = wifiScanOnly || tab == 0 || needBg;
                final boolean doCell = !wifiScanOnly && (tab == 1 || needBg);
                final boolean doDev = !wifiScanOnly && tab == 3;
                if (!wifiScanOnly && doWifi) wifiCollector.maybeAutoTriggerScan();
                final List<Models.WifiApInfo> wAps = doWifi ? wifiCollector.collectScanResults(wifiCollector.getConnectedBssid()) : null;
                final Models.WifiConnectionInfo wConn = doWifi ? wifiCollector.collectConnection(wAps) : null;
                if (wConn != null) latestWifiConn = wConn;
                final Models.CellularSummary cSum = doCell ? cellularCollector.collect(bgExecutor) : null;
                if (cSum != null) latestCellular = cSum;
                final Models.DeviceSnapshot dSnap = doDev ? DeviceCollector.collectAll(MainActivity.this) : null;
                mainHandler.post(() -> {
                    try {
                        if (!isFinishing() && !isDestroyed()) {
                            if (doWifi) { wifiPage.onDataUpdated(wConn, wAps, activeTab == 0); long ts = ApLiveStore.getLastScanWallMs(); if (ts > 0L) tabRefreshMs[0] = ts; }
                            if (doCell) { cellPage.onDataUpdated(cSum, activeTab == 1); if (cSum != null && cSum.dataTimestampMs > 0L) tabRefreshMs[1] = cSum.dataTimestampMs; }
                            if (doDev) { devicePage.onDataUpdated(dSnap, activeTab == 3); tabRefreshMs[3] = System.currentTimeMillis(); }
                            updateTopTimeText();
                            if (needBg) syncForegroundService();
                        }
                    } catch (Throwable uiErr) { DiagLog.warn("UI", "界面刷新异常", uiErr); }
                    finally { pollBusy = false; }
                });
            } catch (Throwable t) { DiagLog.warn("Poll", "后台采集循环异常", t); pollBusy = false; }
        });
    }
    private void captureSnapshotNow() {
        bgExecutor.execute(() -> {
            try {
                List<Models.WifiApInfo> aps = wifiCollector.collectScanResults(wifiCollector.getConnectedBssid());
                snapshotManager.addSnapshot(wifiCollector.collectConnection(aps), aps, cellularCollector.collect(bgExecutor), gnssPage.getLatestGnss());
                final int cnt = snapshotManager.getSnapshotCount();
                mainHandler.post(() -> { toolsPage.updateExportStats(); toast("已保存快照 (" + cnt + " 条)"); });
            } catch (Throwable t) { DiagLog.warn("Snapshot", "记录快照失败", t); }
        });
    }
    private void runExport(String prefix, String ext, String mime, String content) {
        bgExecutor.execute(() -> {
            try {
                final Models.ExportResult res = snapshotManager.exportText(MainActivity.this, prefix, ext, mime, content);
                mainHandler.post(() -> { lastExportResult = res; toolsPage.onExportFinished(res); toast(res.displayPath); });
            } catch (Throwable t) { DiagLog.warn("Export", "导出异常", t); }
        });
    }
    private void shareLastExport() {
        if (lastExportResult == null || !lastExportResult.success) { toast("无可分享的导出文件"); return; }
        if (lastExportResult.shareUri == null) {
            try { ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE); if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("iVViFiExport", lastExportResult.displayPath)); } catch (Throwable ignored) {}
            Toast.makeText(this, "当前系统版本请前往文件管理器查看导出文件（路径已复制）：" + lastExportResult.displayPath, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent share = new Intent(Intent.ACTION_SEND).setType(lastExportResult.mimeType).putExtra(Intent.EXTRA_STREAM, lastExportResult.shareUri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "分享 iVViFi 导出文件"));
        } catch (Throwable t) { toast("分享失败: " + t.getMessage()); }
    }
    private void openFloorplanPicker() {
        try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_PICK_FLOORPLAN); }
        catch (Throwable t) { toast("无法打开图片选择器"); }
    }
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FLOORPLAN && resultCode == RESULT_OK && data != null && data.getData() != null && wifiPage != null) {
            wifiPage.loadFloorplanFromUri(data.getData());
        }
    }
    private boolean hasLocationPerm() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
    private void requestNeededPermissions() {
        List<String> req = new ArrayList<>();
        String[] perms = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.READ_PHONE_STATE};
        for (String p : perms) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) req.add(p);
        if (Build.VERSION.SDK_INT >= 33) for (String p33 : new String[]{"android.permission.POST_NOTIFICATIONS", "android.permission.NEARBY_WIFI_DEVICES"}) if (checkSelfPermission(p33) != PackageManager.PERMISSION_GRANTED) req.add(p33);
        if (!req.isEmpty()) requestPermissions(req.toArray(new String[0]), REQ_PERMS);
    }
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS && initialized) {
            try {
                if (wifiCollector != null) { wifiCollector.refreshNetworkCallbackIfNeeded(); bgExecutor.execute(() -> wifiCollector.triggerScan()); }
                if (hasLocationPerm() && gnssPage != null) gnssPage.startGnssUpdates();
                cellularCollector.registerListeners(bgExecutor); cellPage.updateSimSlots(cellularCollector.getActiveSims(), cellularCollector.getSelectedSubId());
                triggerBackgroundPoll(false);
            } catch (Throwable t) { DiagLog.warn("Perm", "权限回调刷新异常", t); }
        }
    }
    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }
    private static final class Api30InsetsHelper {
        static int[] getTopBottom(WindowInsets insets) {
            if (Build.VERSION.SDK_INT < 30 || insets == null) return new int[]{0, 0};
            android.graphics.Insets st = insets.getInsets(WindowInsets.Type.statusBars());
            android.graphics.Insets nv = insets.getInsets(WindowInsets.Type.navigationBars());
            return new int[]{st != null ? st.top : 0, nv != null ? nv.bottom : 0};
        }
    }
}
