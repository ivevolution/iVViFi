package com.ivvifi.analyzer;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.OnNmeaMessageListener;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/**
 * Tab 2 (定位): Skyplot, fix info (bearing and compass heading), dense satellite table,
 * Offline Track Map, and Raw NMEA-0183 Stream.
 */
public class GnssPageController implements LocationListener, SensorEventListener {

    public interface Host {
        boolean isTrackRecording();
        void onToggleTrackRecording();
        void onClearTrack();
        void onExportTrackKml();
        void onExportTrackGpx();
        void onNewLocationFix(Models.GnssFixInfo fix);
        List<Models.TrackPoint> getTrackPoints();
        boolean isGnssTabVisible();
        void onGnssDataRefreshed(long dataTimeMs);
    }

    private final Context ctx;
    private final Host host;
    private final LinearLayout root;
    private final LocationManager locationManager;
    private final SensorManager sensorManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private GnssStatus.Callback gnssStatusCallback;
    private OnNmeaMessageListener nmeaListener;
    private boolean gnssRegistered = false;

    private boolean compassTabActive = false;
    private boolean compassRegistered = false;
    private final float[] accelVals = new float[3];
    private final float[] magVals = new float[3];
    private final float[] rotMat = new float[9];
    private final float[] orientVals = new float[3];
    private boolean hasAccel = false, hasMag = false;
    private boolean hasHeading = false;
    private float compassHeadingDeg = 0f;
    private long lastCompassUiMs = 0L;

    private int activeSubTab = 0;
    private final List<Button> subTabBtns = new ArrayList<>();
    private final List<View> subTabPanels = new ArrayList<>();

    private GnssSkyplotView skyplotView;
    private UiKit.KvTableHelper fixKv;
    private GnssSnrBarView snrBarView;
    private TextView satSummaryTv;
    private LinearLayout satListContainer;
    private TextView satEmptyTv;
    private UiKit.VirtualListHelper<Models.GnssSatInfo, SatRowHolder> satVirtualList;

    private static final class SatRowHolder {
        final LinearLayout row;
        final TextView tName, tBand, tCn0, tAng, tFlag;
        Models.GnssSatInfo boundSat;

        SatRowHolder(LinearLayout row, TextView tName, TextView tBand, TextView tCn0, TextView tAng, TextView tFlag) {
            this.row = row; this.tName = tName; this.tBand = tBand; this.tCn0 = tCn0; this.tAng = tAng; this.tFlag = tFlag;
        }
    }
    private Button trackToggleBtn;
    private TrackMapView trackMapView;
    private TextView nmeaLogTv;
    private final LinkedList<String> nmeaLines = new LinkedList<>();

    private final Models.GnssFixInfo latestGnss = new Models.GnssFixInfo();
    private static final String PREF_GNSS_REF = "ivvifi_gnss_ref";
    private boolean hasRefPoint = false;
    private double refLat = 0.0;
    private double refLon = 0.0;
    private Button refPointBtn;

    public GnssPageController(Context ctx, Host host) {
        this.ctx = ctx;
        this.host = host;
        this.locationManager = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        this.sensorManager = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        loadRefPoint();
        this.root = buildView();
    }

    public View getView() {
        return root;
    }

    public void attachScrollView(android.widget.ScrollView sv) {
        if (satVirtualList != null) satVirtualList.attachScrollView(sv);
    }

    public Models.GnssFixInfo getLatestGnss() {
        return latestGnss;
    }

    public String getCurrentGpsShort() {
        return latestGnss.hasFix
                ? String.format(Locale.US, "%.5f,%.5f", latestGnss.latitude, latestGnss.longitude) : "--";
    }

    public void setCompassActive(boolean active) {
        this.compassTabActive = active;
        syncCompassRegistration();
    }

    private void syncCompassRegistration() {
        if (sensorManager == null) return;
        boolean active = compassTabActive && activeSubTab == 0;
        if (active && !compassRegistered) {
            try {
                Sensor rot = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
                if (rot != null) {
                    sensorManager.registerListener(this, rot, SensorManager.SENSOR_DELAY_UI);
                } else {
                    Sensor acc = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                    Sensor mag = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
                    if (acc != null) sensorManager.registerListener(this, acc, SensorManager.SENSOR_DELAY_UI);
                    if (mag != null) sensorManager.registerListener(this, mag, SensorManager.SENSOR_DELAY_UI);
                }
                compassRegistered = true;
            } catch (Throwable t) {
                DiagLog.warn("GNSS", "指南针传感器注册失败", t);
            }
        } else if (!active && compassRegistered) {
            try { sensorManager.unregisterListener(this); } catch (Throwable ignored) {}
            compassRegistered = false;
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null) return;
        try {
            float rawDeg = -1f;
            int type = event.sensor.getType();
            if (type == Sensor.TYPE_ROTATION_VECTOR) {
                SensorManager.getRotationMatrixFromVector(rotMat, event.values);
                SensorManager.getOrientation(rotMat, orientVals);
                rawDeg = (float) ((Math.toDegrees(orientVals[0]) + 360.0) % 360.0);
            } else if (type == Sensor.TYPE_ACCELEROMETER) {
                System.arraycopy(event.values, 0, accelVals, 0, 3);
                hasAccel = true;
            } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
                System.arraycopy(event.values, 0, magVals, 0, 3);
                hasMag = true;
            }
            if (rawDeg < 0f && hasAccel && hasMag) {
                if (SensorManager.getRotationMatrix(rotMat, null, accelVals, magVals)) {
                    SensorManager.getOrientation(rotMat, orientVals);
                    rawDeg = (float) ((Math.toDegrees(orientVals[0]) + 360.0) % 360.0);
                }
            }
            if (rawDeg >= 0f) {
                if (!hasHeading) {
                    compassHeadingDeg = rawDeg;
                    hasHeading = true;
                } else {
                    float diff = ((rawDeg - compassHeadingDeg + 540f) % 360f) - 180f;
                    compassHeadingDeg = (compassHeadingDeg + 0.25f * diff + 360f) % 360f;
                }
                long now = System.currentTimeMillis();
                if (now - lastCompassUiMs >= 200L && host != null && host.isGnssTabVisible() && activeSubTab == 0) {
                    lastCompassUiMs = now;
                    updateHeadingRow();
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void updateHeadingRow() {
        if (fixKv == null) return;
        String headingStr = hasHeading
                ? String.format(Locale.US, "%.0f° (%s)", compassHeadingDeg, RFMath.bearingToCardinal(compassHeadingDeg))
                : "--";
        fixKv.set("朝向", headingStr, 0);
    }

    @SuppressLint("MissingPermission")
    public void startGnssUpdates() {
        if (gnssRegistered || locationManager == null) return;
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1500L, 0f, this, Looper.getMainLooper());
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 4000L, 0f, this, Looper.getMainLooper());
            }
            gnssStatusCallback = new GnssStatus.Callback() {
                @Override
                public void onFirstFix(int ttffMillis) {
                    if (ttffMillis > 0 && latestGnss.ttffMs <= 0) {
                        latestGnss.ttffMs = ttffMillis;
                    }
                }

                @Override
                public void onSatelliteStatusChanged(GnssStatus status) {
                    if (status == null) return;
                    try {
                        int total = status.getSatelliteCount();
                        int used = 0;
                        List<Models.GnssSatInfo> list = new ArrayList<>(total);
                        for (int i = 0; i < total; i++) {
                            Models.GnssSatInfo s = new Models.GnssSatInfo();
                            s.svid = status.getSvid(i);
                            s.constellationType = status.getConstellationType(i);
                            s.constellationName = mapConstellation(s.constellationType);
                            s.cn0DbHz = status.getCn0DbHz(i);
                            s.elevationDeg = status.getElevationDegrees(i);
                            s.azimuthDeg = status.getAzimuthDegrees(i);
                            s.usedInFix = status.usedInFix(i);
                            s.hasEphemeris = status.hasEphemerisData(i);
                            s.hasAlmanac = status.hasAlmanacData(i);
                            if (status.hasCarrierFrequencyHz(i)) s.carrierFreqMHz = status.getCarrierFrequencyHz(i) / 1e6f;
                            if (s.usedInFix) used++;
                            list.add(s);
                        }
                        Collections.sort(list, (a, b) -> {
                            if (a.usedInFix != b.usedInFix) return a.usedInFix ? -1 : 1;
                            return Float.compare(b.cn0DbHz, a.cn0DbHz);
                        });
                        latestGnss.satVisible = total;
                        latestGnss.satUsed = used;
                        latestGnss.satellites = list;
                        if (host != null) {
                            long t = (latestGnss.hasFix && latestGnss.timeMs > 0L)
                                    ? latestGnss.timeMs : System.currentTimeMillis();
                            host.onGnssDataRefreshed(t);
                            if (host.isGnssTabVisible()) renderCurrentSubTab();
                        }
                    } catch (Throwable t) {
                        DiagLog.warn("GNSS", "卫星状态回调异常", t);
                    }
                }
            };
            locationManager.registerGnssStatusCallback(gnssStatusCallback, mainHandler);
            nmeaListener = (message, timestamp) -> {
                try { onNmeaMessage(message); } catch (Throwable t) { DiagLog.warn("GNSS", "NMEA 回调异常", t); }
            };
            locationManager.addNmeaListener(nmeaListener, mainHandler);
            gnssRegistered = true;
        } catch (Throwable t) {
            DiagLog.warn("GNSS", "注册定位监听异常", t);
        }
    }

    public void stopGnssUpdates() {
        if (!gnssRegistered || locationManager == null) return;
        try { locationManager.removeUpdates(this); } catch (Throwable ignored) {}
        try { if (gnssStatusCallback != null) locationManager.unregisterGnssStatusCallback(gnssStatusCallback); } catch (Throwable ignored) {}
        try { if (nmeaListener != null) locationManager.removeNmeaListener(nmeaListener); } catch (Throwable ignored) {}
        gnssRegistered = false;
    }

    @Override
    public void onLocationChanged(Location loc) {
        if (loc == null) return;
        try {
            latestGnss.hasFix = true;
            latestGnss.latitude = loc.getLatitude();
            latestGnss.longitude = loc.getLongitude();
            latestGnss.altitudeM = loc.getAltitude();
            latestGnss.accuracyM = loc.getAccuracy();
            if (Build.VERSION.SDK_INT >= 26) latestGnss.verticalAccuracyM = loc.getVerticalAccuracyMeters();
            latestGnss.speedMps = loc.getSpeed();
            latestGnss.bearingDeg = loc.getBearing();
            long locTime = loc.getTime() > 0L ? loc.getTime() : System.currentTimeMillis();
            latestGnss.timeMs = locTime;
            latestGnss.provider = loc.getProvider();
            if (host != null) {
                host.onNewLocationFix(latestGnss);
                host.onGnssDataRefreshed(locTime);
                if (host.isGnssTabVisible()) renderCurrentSubTab();
            }
        } catch (Throwable t) {
            DiagLog.warn("GNSS", "位置更新回调异常", t);
        }
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    private String mapConstellation(int type) {
        switch (type) {
            case GnssStatus.CONSTELLATION_GPS: return "GPS";
            case GnssStatus.CONSTELLATION_BEIDOU: return "BDS";
            case GnssStatus.CONSTELLATION_GLONASS: return "GLO";
            case GnssStatus.CONSTELLATION_GALILEO: return "GAL";
            case GnssStatus.CONSTELLATION_QZSS: return "QZSS";
            case GnssStatus.CONSTELLATION_SBAS: return "SBAS";
            case 7: return "NavIC";
            default: return "GNSS";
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
        String[] labels = {"定位", "卫星", "轨迹", "NMEA"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = UiKit.chipButton(ctx, labels[i], i == 0);
            b.setOnClickListener(v -> selectSubTab(idx));
            subTabBtns.add(b);
            bar.addView(b);
        }
        hsv.addView(bar);
        container.addView(hsv);

        subTabPanels.add(buildSkyplotPanel());
        subTabPanels.add(buildSatPanel());
        subTabPanels.add(buildTrackPanel());
        subTabPanels.add(buildNmeaPanel());
        for (int i = 0; i < subTabPanels.size(); i++) {
            subTabPanels.get(i).setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            container.addView(subTabPanels.get(i));
        }
        return container;
    }

    private void selectSubTab(int idx) {
        activeSubTab = idx;
        syncCompassRegistration();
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

    private View buildSkyplotPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout skyCard = UiKit.card(ctx);
        skyCard.addView(UiKit.cardTitle(ctx, "天空图"));
        skyplotView = new GnssSkyplotView(ctx);
        skyplotView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 240)));
        skyCard.addView(skyplotView);
        ll.addView(skyCard);

        LinearLayout fixCard = UiKit.card(ctx);
        LinearLayout fixHdr = new LinearLayout(ctx);
        fixHdr.setOrientation(LinearLayout.HORIZONTAL);
        fixHdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView fixTitle = UiKit.cardTitle(ctx, "位置信息");
        fixTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        refPointBtn = UiKit.chipButton(ctx, hasRefPoint ? "基准点 ✓" : "基准校验", hasRefPoint);
        refPointBtn.setOnClickListener(v -> showRefPointDialog());
        fixHdr.addView(fixTitle);
        fixHdr.addView(refPointBtn);
        fixCard.addView(fixHdr);
        LinearLayout tbl = new LinearLayout(ctx);
        tbl.setOrientation(LinearLayout.VERTICAL);
        fixCard.addView(tbl);
        fixKv = new UiKit.KvTableHelper(ctx, tbl);
        ll.addView(fixCard);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "gnss_fix", ll);
        order.register("sky", "天空图", skyCard);
        order.register("fix", "位置信息", fixCard);
        order.applySavedOrder();

        renderSkyplotAndFix();
        return ll;
    }

    private View buildSatPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout barCard = UiKit.card(ctx);
        barCard.addView(UiKit.cardTitle(ctx, "载噪比 (dB-Hz)"));
        snrBarView = new GnssSnrBarView(ctx);
        snrBarView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 155)));
        barCard.addView(snrBarView);
        ll.addView(barCard);

        LinearLayout listCard = UiKit.card(ctx);
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UiKit.cardTitle(ctx, "卫星列表");
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        satSummaryTv = new TextView(ctx);
        satSummaryTv.setTextColor(UiKit.TEXT_SUB);
        satSummaryTv.setTextSize(10.5f);
        satSummaryTv.setTypeface(Typeface.MONOSPACE);
        hdr.addView(title);
        hdr.addView(satSummaryTv);
        listCard.addView(hdr);

        listCard.addView(buildSatTableHeader());

        satEmptyTv = new TextView(ctx);
        satEmptyTv.setText("暂无可见卫星");
        satEmptyTv.setTextColor(UiKit.TEXT_SUB);
        satEmptyTv.setTextSize(11.5f);
        satEmptyTv.setPadding(0, UiKit.dp(ctx, 8), 0, 0);
        satEmptyTv.setVisibility(View.GONE);
        listCard.addView(satEmptyTv);

        satListContainer = new LinearLayout(ctx);
        satListContainer.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(satListContainer);
        satVirtualList = new UiKit.VirtualListHelper<>(
                ctx, satListContainer, UiKit.dp(ctx, 28),
                new UiKit.VirtualListHelper.Adapter<Models.GnssSatInfo, SatRowHolder>() {
                    @Override public SatRowHolder createHolder(ViewGroup parent) { return createSatRowHolder(); }
                    @Override public View getRootView(SatRowHolder h) { return h.row; }
                    @Override public void bindHolder(SatRowHolder h, Models.GnssSatInfo s, int pos) { bindSatRow(h, s, pos); }
                    @Override public void unbindHolder(SatRowHolder h) { h.boundSat = null; }
                });
        ll.addView(listCard);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "gnss_sat", ll);
        order.register("snr", "载噪比", barCard);
        order.register("list", "卫星列表", listCard);
        order.setOnOrderChanged(() -> { if (satVirtualList != null) satVirtualList.syncViewport(); });
        order.applySavedOrder();

        return ll;
    }

    private LinearLayout buildSatTableHeader() {
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setBackgroundColor(UiKit.BG_ELEVATED);
        int p = UiKit.dp(ctx, 5);
        hdr.setPadding(p, p, p, p);
        hdr.addView(satCell("星座/ID", 1.3f, Gravity.START, UiKit.TEXT_SUB, 10f, true));
        hdr.addView(satCell("频段", 1.0f, Gravity.CENTER, UiKit.TEXT_SUB, 10f, true));
        hdr.addView(satCell("C/N0", 0.75f, Gravity.END, UiKit.TEXT_SUB, 10f, true));
        hdr.addView(satCell("仰角/方位", 1.15f, Gravity.END, UiKit.TEXT_SUB, 10f, true));
        hdr.addView(satCell("状态", 0.65f, Gravity.END, UiKit.TEXT_SUB, 10f, true));
        return hdr;
    }

    private TextView satCell(String txt, float weight, int gravity, int color, float sp, boolean bold) {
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

    private View buildTrackPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = UiKit.card(ctx);
        card.addView(UiKit.cardTitle(ctx, "轨迹"));

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, 0, 0, UiKit.dp(ctx, 8));

        trackToggleBtn = UiKit.chipButton(ctx, "开始记录", false);
        trackToggleBtn.setOnClickListener(v -> {
            if (host != null) host.onToggleTrackRecording();
            syncTrackButton();
        });
        Button clearBtn = UiKit.chipButton(ctx, "清空", false);
        clearBtn.setOnClickListener(v -> { if (host != null) host.onClearTrack(); refreshTrackMap(); });
        Button kmlBtn = UiKit.chipButton(ctx, "导出 KML", false);
        kmlBtn.setOnClickListener(v -> { if (host != null) host.onExportTrackKml(); });
        Button gpxBtn = UiKit.chipButton(ctx, "导出 GPX", false);
        gpxBtn.setOnClickListener(v -> { if (host != null) host.onExportTrackGpx(); });

        btnRow.addView(trackToggleBtn);
        btnRow.addView(clearBtn);
        btnRow.addView(kmlBtn);
        btnRow.addView(gpxBtn);
        hsv.addView(btnRow);
        card.addView(hsv);

        trackMapView = new TrackMapView(ctx);
        trackMapView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 280)));
        card.addView(trackMapView);
        ll.addView(card);
        return ll;
    }

    private View buildNmeaPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);
        LinearLayout card = UiKit.card(ctx);
        card.addView(UiKit.cardTitle(ctx, "NMEA"));
        nmeaLogTv = new TextView(ctx);
        nmeaLogTv.setText("等待 NMEA 数据...");
        nmeaLogTv.setTextColor(UiKit.TEXT_SUB);
        nmeaLogTv.setTextSize(10.5f);
        nmeaLogTv.setTypeface(Typeface.MONOSPACE);
        nmeaLogTv.setTextIsSelectable(true);
        card.addView(nmeaLogTv);
        ll.addView(card);
        return ll;
    }

    public void syncTrackButton() {
        boolean rec = host != null && host.isTrackRecording();
        trackToggleBtn.setText(rec ? "● 停止记录" : "开始记录");
        trackToggleBtn.setBackground(UiKit.roundedBg(ctx, rec ? RFMath.COLOR_POOR : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
    }

    private void onNmeaMessage(String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        String trimmed = raw.trim();
        nmeaLines.addFirst(trimmed);
        while (nmeaLines.size() > 40) nmeaLines.removeLast();

        int star = trimmed.indexOf('*');
        String noCs = star > 0 ? trimmed.substring(0, star) : trimmed;
        if (noCs.startsWith("$GNGSA,") || noCs.startsWith("$GPGSA,")) {
            String[] f = noCs.split(",", -1);
            if (f.length >= 18) {
                if (isValidDop(f[15])) latestGnss.pdop = f[15].trim();
                if (isValidDop(f[16])) latestGnss.hdop = f[16].trim();
                if (isValidDop(f[17])) latestGnss.vdop = f[17].trim();
            }
        }
        if (host != null && host.isGnssTabVisible() && activeSubTab == 3) {
            renderNmea();
        }
    }

    private boolean isValidDop(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty()) return false;
        try {
            double v = Double.parseDouble(t);
            return v > 0.0 && v < 99.9;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void refreshTrackMap() {
        if (trackMapView != null && host != null) {
            trackMapView.setPoints(host.getTrackPoints());
        }
    }

    public void renderCurrentSubTab() {
        switch (activeSubTab) {
            case 0: renderSkyplotAndFix(); break;
            case 1: renderSatellites(); break;
            case 2: syncTrackButton(); refreshTrackMap(); break;
            case 3: renderNmea(); break;
        }
    }

    private void renderSkyplotAndFix() {
        Models.GnssFixInfo g = latestGnss;
        skyplotView.setSatellites(g.satellites);
        fixKv.set("卫星 (用/见)", g.satUsed + " / " + g.satVisible, UiKit.ACCENT_GREEN);
        String dualBand = computeDualBandSummary(g.satellites);
        fixKv.set("双频 (L1/L5)", dualBand, dualBand.contains("L5: ") && !dualBand.contains("L5: 0") ? UiKit.ACCENT_CYAN : 0);

        if (g.hasFix) {
            double[] gcj = RFMath.wgs84ToGcj02(g.latitude, g.longitude);
            double[] bd = RFMath.gcj02ToBd09(gcj[0], gcj[1]);
            fixKv.set("WGS-84", String.format(Locale.US, "%.6f\n%.6f", g.latitude, g.longitude), UiKit.ACCENT_CYAN);
            fixKv.set("度分秒", RFMath.formatDms(g.latitude, true) + "\n" + RFMath.formatDms(g.longitude, false), 0);
            fixKv.set("GCJ-02", String.format(Locale.US, "%.6f\n%.6f", gcj[0], gcj[1]), 0);
            fixKv.set("BD-09", String.format(Locale.US, "%.6f\n%.6f", bd[0], bd[1]), 0);
            fixKv.set("水平精度", String.format(Locale.US, "±%.1f m", g.accuracyM),
                    g.accuracyM <= 10f ? RFMath.COLOR_EXCELLENT : RFMath.COLOR_FAIR);
            fixKv.set("垂直精度", g.verticalAccuracyM > 0f
                    ? String.format(Locale.US, "±%.1f m", g.verticalAccuracyM) : "--", 0);
            fixKv.set("海拔", String.format(Locale.US, "%.1f m", g.altitudeM), 0);
            fixKv.set("速度", String.format(Locale.US, "%.1f km/h\n%.2f m/s", g.speedMps * 3.6f, g.speedMps), 0);
            fixKv.set("航向", g.speedMps > 0.3f
                    ? String.format(Locale.US, "%.1f° (%s)", g.bearingDeg, RFMath.bearingToCardinal(g.bearingDeg)) : "--", 0);
        } else {
            fixKv.set("定位状态", "搜星中", RFMath.COLOR_FAIR);
            fixKv.set("海拔", "--", 0);
            fixKv.set("速度", "--", 0);
            fixKv.set("航向", "--", 0);
        }
        updateHeadingRow();
        fixKv.set("DOP (P/H/V)", g.pdop + " / " + g.hdop + " / " + g.vdop, 0);
        if (g.ttffMs > 0) {
            fixKv.set("首次定位", String.format(Locale.US, "%.1f s", g.ttffMs / 1000.0), UiKit.ACCENT_GREEN);
        }
        fixKv.set("定位源", g.provider != null && !g.provider.isEmpty() ? g.provider : "--", 0);
        if (g.hasFix && hasRefPoint) {
            double errM = RFMath.haversineMeters(g.latitude, g.longitude, refLat, refLon);
            double brg = RFMath.initialBearingDeg(refLat, refLon, g.latitude, g.longitude);
            int errCol = errM <= Math.max(1.0, g.accuracyM) ? RFMath.COLOR_EXCELLENT
                    : (errM <= Math.max(2.0, g.accuracyM * 2.0) ? RFMath.COLOR_FAIR : RFMath.COLOR_POOR);
            String errStr = String.format(Locale.US, "%.2f m (%s)", errM, RFMath.bearingToCardinal((float) brg))
                    + (g.accuracyM > 0f ? String.format(Locale.US, "\n标称 ±%.1f m", g.accuracyM) : "");
            fixKv.set("实测误差", errStr, errCol);
        }
        if (g.hasFix) {
            if (hasRefPoint) {
                fixKv.hideUnused("卫星 (用/见)", "双频 (L1/L5)", "WGS-84", "度分秒", "GCJ-02", "BD-09",
                        "水平精度", "实测误差", "垂直精度", "海拔", "速度", "航向", "朝向", "DOP (P/H/V)", "首次定位", "定位源");
            } else {
                fixKv.hideUnused("卫星 (用/见)", "双频 (L1/L5)", "WGS-84", "度分秒", "GCJ-02", "BD-09",
                        "水平精度", "垂直精度", "海拔", "速度", "航向", "朝向", "DOP (P/H/V)", "首次定位", "定位源");
            }
        } else {
            fixKv.hideUnused("卫星 (用/见)", "双频 (L1/L5)", "定位状态", "海拔", "速度", "航向", "朝向", "DOP (P/H/V)", "首次定位", "定位源");
        }
    }

    private void renderSatellites() {
        snrBarView.setSatellites(latestGnss.satellites);
        satSummaryTv.setText(latestGnss.satUsed + "/" + latestGnss.satVisible);
        satEmptyTv.setVisibility(latestGnss.satellites.isEmpty() ? View.VISIBLE : View.GONE);
        if (satVirtualList != null) {
            satVirtualList.setItems(latestGnss.satellites);
            satVirtualList.syncViewportAsync();
        }
    }

    private SatRowHolder createSatRowHolder() {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = UiKit.dp(ctx, 5);
        int pv = UiKit.dp(ctx, 4);
        row.setPadding(ph, pv, ph, pv);

        TextView tName = satCell("", 1.3f, Gravity.START, UiKit.TEXT_PRIMARY, 11f, true);
        TextView tBand = satCell("", 1.0f, Gravity.CENTER, UiKit.TEXT_SUB, 10f, false);
        TextView tCn0 = satCell("", 0.75f, Gravity.END, UiKit.TEXT_PRIMARY, 11f, true);
        TextView tAng = satCell("", 1.15f, Gravity.END, UiKit.TEXT_PRIMARY, 10f, false);
        TextView tFlag = satCell("", 0.65f, Gravity.END, UiKit.TEXT_SUB, 10.5f, false);
        row.addView(tName);
        row.addView(tBand);
        row.addView(tCn0);
        row.addView(tAng);
        row.addView(tFlag);

        final SatRowHolder h = new SatRowHolder(row, tName, tBand, tCn0, tAng, tFlag);
        row.setOnClickListener(vw -> {
            Models.GnssSatInfo s = h.boundSat;
            if (s == null) return;
            String freqStr = s.carrierFreqMHz > 0f
                    ? String.format(Locale.US, "%.2fMHz (%s)", s.carrierFreqMHz, RFMath.gnssCarrierBandLabel(s.carrierFreqMHz))
                    : "--";
            String detail = String.format(Locale.US,
                    "星座: %s\n编号 (SVID): %d\n参与解算: %s\n载噪比: %.1fdB-Hz\n" +
                    "仰角: %.1f°\n方位角: %.1f°\n载波频点: %s\n星历 / 历书: %s / %s",
                    s.constellationName, s.svid, s.usedInFix ? "是" : "否", s.cn0DbHz,
                    s.elevationDeg, s.azimuthDeg, freqStr,
                    s.hasEphemeris ? "有" : "无", s.hasAlmanac ? "有" : "无");
            UiKit.showDetailDialog(ctx, "卫星详情", detail);
        });
        return h;
    }

    private void bindSatRow(SatRowHolder h, Models.GnssSatInfo s, int idx) {
        h.boundSat = s;
        h.row.setVisibility(View.VISIBLE);
        h.row.setBackgroundColor((idx % 2 == 0) ? 0xFF162033 : 0xFF1B273C);

        int constCol = GnssSkyplotView.constellationColor(s.constellationType);
        int snrCol = s.cn0DbHz >= 35 ? RFMath.COLOR_EXCELLENT
                : (s.cn0DbHz >= 25 ? UiKit.ACCENT_CYAN : (s.cn0DbHz >= 15 ? RFMath.COLOR_FAIR : RFMath.COLOR_POOR));

        h.tName.setText(s.constellationName + " #" + s.svid);
        h.tName.setTextColor(constCol);
        h.tBand.setText(RFMath.gnssCarrierBandLabel(s.carrierFreqMHz));
        h.tCn0.setText(String.format(Locale.US, "%.1f", s.cn0DbHz));
        h.tCn0.setTextColor(snrCol);
        h.tAng.setText(String.format(Locale.US, "%2.0f°/%3.0f°", s.elevationDeg, s.azimuthDeg));
        String flag = (s.usedInFix ? "●" : "○") + (s.hasEphemeris ? "E" : "") + (s.hasAlmanac ? "A" : "");
        h.tFlag.setText(flag);
        h.tFlag.setTextColor(s.usedInFix ? RFMath.COLOR_EXCELLENT : UiKit.TEXT_SUB);
        h.tFlag.setTypeface(Typeface.MONOSPACE, s.usedInFix ? Typeface.BOLD : Typeface.NORMAL);
    }

    private void renderNmea() {
        if (nmeaLines.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (String s : nmeaLines) sb.append(s).append('\n');
        nmeaLogTv.setText(sb.toString());
    }

    public static String computeDualBandSummary(List<Models.GnssSatInfo> sats) {
        if (sats == null || sats.isEmpty()) return "--";
        int l1Cnt = 0, l5Cnt = 0;
        int l1Cn0N = 0, l5Cn0N = 0;
        double l1Cn0Sum = 0.0, l5Cn0Sum = 0.0;
        for (Models.GnssSatInfo s : sats) {
            if (s == null || s.carrierFreqMHz <= 0f) continue;
            float f = s.carrierFreqMHz;
            if (f >= 1500f && f <= 1650f) {
                l1Cnt++;
                if (s.cn0DbHz > 0f) { l1Cn0Sum += s.cn0DbHz; l1Cn0N++; }
            } else if (f >= 1150f && f <= 1300f) {
                l5Cnt++;
                if (s.cn0DbHz > 0f) { l5Cn0Sum += s.cn0DbHz; l5Cn0N++; }
            }
        }
        if (l1Cnt == 0 && l5Cnt == 0) return "--";
        String l1Part = l1Cnt > 0
                ? (l1Cn0N > 0 ? String.format(Locale.US, "L1: %d 颗 (%.1f)", l1Cnt, l1Cn0Sum / l1Cn0N)
                              : String.format(Locale.US, "L1: %d 颗", l1Cnt))
                : "L1: 0 颗";
        String l5Part = l5Cnt > 0
                ? (l5Cn0N > 0 ? String.format(Locale.US, "L5: %d 颗 (%.1f)", l5Cnt, l5Cn0Sum / l5Cn0N)
                              : String.format(Locale.US, "L5: %d 颗", l5Cnt))
                : "L5: 0 颗";
        return l1Part + "\n" + l5Part;
    }

    private void loadRefPoint() {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREF_GNSS_REF, Context.MODE_PRIVATE);
            hasRefPoint = sp.getBoolean("has_ref", false);
            if (hasRefPoint) {
                refLat = Double.parseDouble(sp.getString("ref_lat", "0"));
                refLon = Double.parseDouble(sp.getString("ref_lon", "0"));
            }
        } catch (Throwable ignored) {
            hasRefPoint = false;
        }
    }

    private void saveRefPoint(boolean enabled, double lat, double lon) {
        hasRefPoint = enabled;
        refLat = lat;
        refLon = lon;
        try {
            SharedPreferences.Editor ed = ctx.getSharedPreferences(PREF_GNSS_REF, Context.MODE_PRIVATE).edit();
            ed.putBoolean("has_ref", enabled);
            if (enabled) {
                ed.putString("ref_lat", String.format(Locale.US, "%.7f", lat));
                ed.putString("ref_lon", String.format(Locale.US, "%.7f", lon));
            }
            ed.apply();
        } catch (Throwable ignored) {}
        if (refPointBtn != null) {
            refPointBtn.setText(hasRefPoint ? "基准点 ✓" : "基准校验");
            refPointBtn.setTextColor(hasRefPoint ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
            refPointBtn.setBackground(UiKit.roundedBg(ctx,
                    hasRefPoint ? UiKit.ACCENT_CYAN : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
        }
        renderSkyplotAndFix();
    }

    private void showRefPointDialog() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(ctx, 16);
        box.setPadding(p, UiKit.dp(ctx, 10), p, UiKit.dp(ctx, 4));

        TextView hint = new TextView(ctx);
        hint.setText("输入已知 WGS-84 基准点坐标，实时对比实测水平误差与系统标称精度（纯离线计算）。");
        hint.setTextColor(UiKit.TEXT_SUB);
        hint.setTextSize(11.5f);
        hint.setPadding(0, 0, 0, UiKit.dp(ctx, 8));
        box.addView(hint);

        EditText latEd = new EditText(ctx);
        latEd.setHint("参考纬度 (-90 ~ 90)");
        latEd.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        if (hasRefPoint) latEd.setText(String.format(Locale.US, "%.6f", refLat));
        else if (latestGnss.hasFix) latEd.setText(String.format(Locale.US, "%.6f", latestGnss.latitude));
        box.addView(latEd);

        EditText lonEd = new EditText(ctx);
        lonEd.setHint("参考经度 (-180 ~ 180)");
        lonEd.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        if (hasRefPoint) lonEd.setText(String.format(Locale.US, "%.6f", refLon));
        else if (latestGnss.hasFix) lonEd.setText(String.format(Locale.US, "%.6f", latestGnss.longitude));
        box.addView(lonEd);

        AlertDialog.Builder b = new AlertDialog.Builder(ctx)
                .setTitle("离线基准点误差校验")
                .setView(box)
                .setPositiveButton("保存并校验", (d, w) -> {
                    try {
                        double la = Double.parseDouble(latEd.getText().toString().trim());
                        double lo = Double.parseDouble(lonEd.getText().toString().trim());
                        if (la < -90.0 || la > 90.0 || lo < -180.0 || lo > 180.0) {
                            Toast.makeText(ctx, "经纬度超出有效范围", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        saveRefPoint(true, la, lo);
                    } catch (Throwable ignored) {
                        Toast.makeText(ctx, "请输入有效数字坐标", Toast.LENGTH_SHORT).show();
                    }
                });
        if (latestGnss.hasFix) {
            b.setNeutralButton("锁定当前点", (d, w) -> saveRefPoint(true, latestGnss.latitude, latestGnss.longitude));
        }
        b.setNegativeButton(hasRefPoint ? "清除基准" : "取消", (d, w) -> {
            if (hasRefPoint) saveRefPoint(false, 0.0, 0.0);
        });
        b.show();
    }
}
