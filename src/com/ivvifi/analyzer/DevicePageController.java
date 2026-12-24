package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Page controller for Tab 3: device hardware, RF capabilities, live sensors,
 * network interfaces, and in-memory diagnostic log.
 */
public class DevicePageController implements SensorEventListener {

    private final Context ctx;
    private final LinearLayout root;
    private final SensorManager sensorManager;

    private int activeSubTab = 0;
    private final List<Button> subTabBtns = new ArrayList<>();
    private final List<View> subTabPanels = new ArrayList<>();

    private UiKit.KvTableHelper sysKv, cpuKv, memKv, batKv, rfKv, liveSensorKv;
    private LinearLayout ifListContainer, sensorInvContainer;
    private TextView diagLogTv;

    private Models.DeviceSnapshot latestSnap = new Models.DeviceSnapshot();
    private boolean tabActive = false;
    private boolean sensorsRegistered = false;
    private final float[] lastAccel = new float[3];
    private final float[] lastMag = new float[3];
    private boolean hasAccel = false, hasMag = false;
    private long lastSensorUiMs = 0L;

    public DevicePageController(Context ctx) {
        this.ctx = ctx;
        this.sensorManager = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        this.root = buildView();
    }

    public View getView() {
        return root;
    }

    public void setSensorsActive(boolean active) {
        this.tabActive = active;
        syncSensorRegistration();
    }

    private void syncSensorRegistration() {
        if (sensorManager == null) return;
        boolean shouldListen = tabActive && activeSubTab == 2;
        if (shouldListen && !sensorsRegistered) {
            try {
                registerSensor(Sensor.TYPE_ACCELEROMETER);
                registerSensor(Sensor.TYPE_MAGNETIC_FIELD);
                registerSensor(Sensor.TYPE_PRESSURE);
                registerSensor(Sensor.TYPE_LIGHT);
                sensorsRegistered = true;
            } catch (Throwable t) {
                DiagLog.warn("Sensor", "注册传感器监听异常", t);
            }
        } else if (!shouldListen && sensorsRegistered) {
            try {
                sensorManager.unregisterListener(this);
            } catch (Throwable ignored) {}
            sensorsRegistered = false;
        }
    }

    private void registerSensor(int type) {
        Sensor s = sensorManager.getDefaultSensor(type);
        if (s != null) {
            sensorManager.registerListener(this, s, SensorManager.SENSOR_DELAY_UI);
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
        String[] labels = {"设备", "网络", "传感器", "日志"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = UiKit.chipButton(ctx, labels[i], i == 0);
            b.setOnClickListener(v -> selectSubTab(idx));
            subTabBtns.add(b);
            bar.addView(b);
        }
        hsv.addView(bar);
        container.addView(hsv);

        subTabPanels.add(buildHardwarePanel());
        subTabPanels.add(buildRfAndNicPanel());
        subTabPanels.add(buildSensorPanel());
        subTabPanels.add(buildDiagLogPanel());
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
        syncSensorRegistration();
        renderCurrentSubTab();
    }

    private View buildHardwarePanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout sysCard = createKvCard("系统与基带");
        sysKv = helperOf(sysCard);
        LinearLayout cpuCard = createKvCard("处理器");
        cpuKv = helperOf(cpuCard);
        LinearLayout memCard = createKvCard("内存与屏幕");
        memKv = helperOf(memCard);
        LinearLayout batCard = createKvCard("电池");
        batKv = helperOf(batCard);

        ll.addView(sysCard);
        ll.addView(cpuCard);
        ll.addView(memCard);
        ll.addView(batCard);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "dev_hw", ll);
        order.register("sys", "系统与基带", sysCard);
        order.register("cpu", "处理器", cpuCard);
        order.register("mem", "内存与屏幕", memCard);
        order.register("bat", "电池", batCard);
        order.applySavedOrder();
        return ll;
    }

    private View buildRfAndNicPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout rfCard = createKvCard("射频能力");
        rfKv = helperOf(rfCard);
        ll.addView(rfCard);

        LinearLayout nicCard = UiKit.card(ctx);
        nicCard.addView(UiKit.cardTitle(ctx, "网络接口"));
        ifListContainer = new LinearLayout(ctx);
        ifListContainer.setOrientation(LinearLayout.VERTICAL);
        nicCard.addView(ifListContainer);
        ll.addView(nicCard);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "dev_net", ll);
        order.register("rf", "射频能力", rfCard);
        order.register("nic", "网络接口", nicCard);
        order.applySavedOrder();
        return ll;
    }

    private View buildSensorPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout liveCard = createKvCard("实时传感器");
        liveSensorKv = helperOf(liveCard);
        liveSensorKv.set("磁北方位", "--", UiKit.ACCENT_CYAN);
        liveSensorKv.set("磁场强度", "--", 0);
        liveSensorKv.set("加速度 X", "--", 0);
        liveSensorKv.set("加速度 Y", "--", 0);
        liveSensorKv.set("加速度 Z", "--", 0);
        liveSensorKv.set("大气压", "--", 0);
        liveSensorKv.set("环境光照", "--", 0);
        ll.addView(liveCard);

        LinearLayout invCard = UiKit.card(ctx);
        invCard.addView(UiKit.cardTitle(ctx, "传感器清单"));
        sensorInvContainer = new LinearLayout(ctx);
        sensorInvContainer.setOrientation(LinearLayout.VERTICAL);
        invCard.addView(sensorInvContainer);
        ll.addView(invCard);

        UiKit.CardOrderHelper order = new UiKit.CardOrderHelper(ctx, "dev_sensor", ll);
        order.register("live", "实时传感器", liveCard);
        order.register("inv", "传感器清单", invCard);
        order.applySavedOrder();
        return ll;
    }

    private View buildDiagLogPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = UiKit.card(ctx);
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UiKit.cardTitle(ctx, "运行日志");
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button copyBtn = UiKit.chipButton(ctx, "复制", false);
        copyBtn.setOnClickListener(v -> UiKit.showDetailDialog(ctx, "运行日志", DiagLog.dumpText()));
        Button clearBtn = UiKit.chipButton(ctx, "清空", false);
        clearBtn.setOnClickListener(v -> {
            DiagLog.clear();
            renderDiagLog();
        });
        hdr.addView(title);
        hdr.addView(copyBtn);
        hdr.addView(clearBtn);
        card.addView(hdr);

        diagLogTv = new TextView(ctx);
        diagLogTv.setTextColor(UiKit.TEXT_SUB);
        diagLogTv.setTextSize(11f);
        diagLogTv.setTypeface(Typeface.MONOSPACE);
        diagLogTv.setLineSpacing(UiKit.dp(ctx, 2), 1.0f);
        diagLogTv.setTextIsSelectable(true);
        card.addView(diagLogTv);
        ll.addView(card);
        return ll;
    }

    private LinearLayout createKvCard(String title) {
        LinearLayout card = UiKit.card(ctx);
        card.addView(UiKit.cardTitle(ctx, title));
        LinearLayout tbl = new LinearLayout(ctx);
        tbl.setOrientation(LinearLayout.VERTICAL);
        card.addView(tbl);
        card.setTag(new UiKit.KvTableHelper(ctx, tbl));
        return card;
    }

    private UiKit.KvTableHelper helperOf(LinearLayout card) {
        return (UiKit.KvTableHelper) card.getTag();
    }

    public void onDataUpdated(Models.DeviceSnapshot snap, boolean isVisible) {
        this.latestSnap = snap != null ? snap : new Models.DeviceSnapshot();
        if (isVisible) {
            renderCurrentSubTab();
        }
    }

    public void renderCurrentSubTab() {
        switch (activeSubTab) {
            case 0:
                sysKv.setAll(latestSnap.system);
                cpuKv.setAll(latestSnap.cpu);
                memKv.setAll(latestSnap.memoryDisplay);
                batKv.setAll(latestSnap.battery);
                break;
            case 1:
                rfKv.setAll(latestSnap.rfCaps);
                renderStringList(ifListContainer, latestSnap.interfaces, "无活跃网络接口");
                break;
            case 2:
                renderStringList(sensorInvContainer, latestSnap.sensors, "未枚举到传感器");
                break;
            case 3:
                renderDiagLog();
                break;
        }
    }

    private void renderStringList(LinearLayout container, List<String> items, String emptyMsg) {
        container.removeAllViews();
        if (items == null || items.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText(emptyMsg);
            tv.setTextColor(UiKit.TEXT_SUB);
            tv.setTextSize(12f);
            container.addView(tv);
            return;
        }
        int ph = UiKit.dp(ctx, 6);
        int pv = UiKit.dp(ctx, 5);
        for (int i = 0; i < items.size(); i++) {
            TextView tv = new TextView(ctx);
            tv.setText(items.get(i));
            tv.setTextColor(UiKit.TEXT_PRIMARY);
            tv.setTextSize(11f);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setLineSpacing(UiKit.dp(ctx, 2), 1.0f);
            tv.setPadding(ph, pv, ph, pv);
            tv.setBackgroundColor((i % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
            container.addView(tv);
        }
    }

    private void renderDiagLog() {
        if (diagLogTv != null) {
            diagLogTv.setText(DiagLog.dumpText());
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null) return;
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_ACCELEROMETER) {
            System.arraycopy(event.values, 0, lastAccel, 0, 3);
            hasAccel = true;
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(event.values, 0, lastMag, 0, 3);
            hasMag = true;
        }

        long now = System.currentTimeMillis();
        if (now - lastSensorUiMs < 350L) return;
        lastSensorUiMs = now;

        if (activeSubTab != 2) return;

        if (hasAccel) {
            liveSensorKv.set("加速度 X", String.format(Locale.US, "%+7.2fm/s²", lastAccel[0]), 0);
            liveSensorKv.set("加速度 Y", String.format(Locale.US, "%+7.2fm/s²", lastAccel[1]), 0);
            liveSensorKv.set("加速度 Z", String.format(Locale.US, "%+7.2fm/s²", lastAccel[2]), 0);
        }
        if (hasMag) {
            double magTotal = Math.sqrt(lastMag[0] * lastMag[0] + lastMag[1] * lastMag[1] + lastMag[2] * lastMag[2]);
            liveSensorKv.set("磁场强度", String.format(Locale.US, "%6.1fµT", magTotal), 0);
        }
        if (hasAccel && hasMag) {
            float[] R = new float[9];
            float[] I = new float[9];
            if (SensorManager.getRotationMatrix(R, I, lastAccel, lastMag)) {
                float[] orient = new float[3];
                SensorManager.getOrientation(R, orient);
                float deg = (float) ((Math.toDegrees(orient[0]) + 360.0) % 360.0);
                liveSensorKv.set("磁北方位", String.format(Locale.US, "%5.1f° (%s)",
                        deg, RFMath.bearingToCardinal(deg)), UiKit.ACCENT_CYAN);
            }
        }
        if (type == Sensor.TYPE_PRESSURE && event.values.length > 0) {
            liveSensorKv.set("大气压", String.format(Locale.US, "%.2fhPa", event.values[0]), 0);
        } else if (type == Sensor.TYPE_LIGHT && event.values.length > 0) {
            liveSensorKv.set("环境光照", String.format(Locale.US, "%.1flux", event.values[0]), 0);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
