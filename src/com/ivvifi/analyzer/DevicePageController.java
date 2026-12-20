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
 * Page controller for Tab 3: Device Hardware, RF Capabilities, Live Sensors,
 * Network Interfaces, and In-Memory Diagnostic Log (DiagLog).
 */
public class DevicePageController implements SensorEventListener {

    private final Context ctx;
    private final LinearLayout root;
    private final SensorManager sensorManager;

    private int activeSubTab = 0;
    private final List<Button> subTabBtns = new ArrayList<>();
    private final List<View> subTabPanels = new ArrayList<>();

    // Reusable in-place KvTableHelpers
    private UiKit.KvTableHelper sysKv, cpuKv, memKv, batKv, rfKv, liveSensorKv;
    private LinearLayout ifListContainer, sensorInvContainer;
    private TextView diagLogTv;

    private Models.DeviceSnapshot latestSnap = new Models.DeviceSnapshot();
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
        if (sensorManager == null) return;
        if (active && !sensorsRegistered) {
            try {
                registerSensor(Sensor.TYPE_ACCELEROMETER);
                registerSensor(Sensor.TYPE_MAGNETIC_FIELD);
                registerSensor(Sensor.TYPE_PRESSURE);
                registerSensor(Sensor.TYPE_LIGHT);
                sensorsRegistered = true;
            } catch (Throwable t) {
                DiagLog.warn("Sensor", "注册传感器监听异常", t);
            }
        } else if (!active && sensorsRegistered) {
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

        View p0 = buildHardwarePanel();
        View p1 = buildRfAndNicPanel();
        View p2 = buildSensorPanel();
        View p3 = buildDiagLogPanel();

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

    private View buildHardwarePanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        sysKv = addKvCard(ll, "系统与基带信息");
        cpuKv = addKvCard(ll, "处理器与各核频率");
        memKv = addKvCard(ll, "内存、存储与屏幕");
        batKv = addKvCard(ll, "电池与供电状态");
        return ll;
    }

    private View buildRfAndNicPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        rfKv = addKvCard(ll, "无线射频硬件能力");

        LinearLayout nicCard = UiKit.card(ctx);
        nicCard.addView(UiKit.cardTitle(ctx, "网络接口"));
        ifListContainer = new LinearLayout(ctx);
        ifListContainer.setOrientation(LinearLayout.VERTICAL);
        nicCard.addView(ifListContainer);
        ll.addView(nicCard);
        return ll;
    }

    private View buildSensorPanel() {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);

        liveSensorKv = addKvCard(ll, "实时传感器读数 (指南针 / 磁场 / 气压 / 光照)");
        liveSensorKv.set("磁北方位角", "--", UiKit.ACCENT_CYAN);
        liveSensorKv.set("磁场强度 (µT)", "--", 0);
        liveSensorKv.set("加速度 (m/s²)", "--", 0);
        liveSensorKv.set("大气压 (hPa)", "--", 0);
        liveSensorKv.set("环境光照 (lux)", "--", 0);

        LinearLayout invCard = UiKit.card(ctx);
        invCard.addView(UiKit.cardTitle(ctx, "传感器清单"));
        sensorInvContainer = new LinearLayout(ctx);
        sensorInvContainer.setOrientation(LinearLayout.VERTICAL);
        invCard.addView(sensorInvContainer);
        ll.addView(invCard);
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
        copyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                UiKit.showDetailDialog(ctx, "诊断日志详情", DiagLog.dumpText());
            }
        });
        Button clearBtn = UiKit.chipButton(ctx, "清空", false);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                DiagLog.clear();
                renderDiagLog();
            }
        });
        hdr.addView(title);
        hdr.addView(copyBtn);
        hdr.addView(clearBtn);
        card.addView(hdr);

        diagLogTv = new TextView(ctx);
        diagLogTv.setTextColor(UiKit.TEXT_SUB);
        diagLogTv.setTextSize(11f);
        diagLogTv.setTypeface(Typeface.MONOSPACE);
        diagLogTv.setTextIsSelectable(true);
        card.addView(diagLogTv);
        ll.addView(card);
        return ll;
    }

    private UiKit.KvTableHelper addKvCard(LinearLayout parent, String title) {
        LinearLayout card = UiKit.card(ctx);
        card.addView(UiKit.cardTitle(ctx, title));
        LinearLayout tbl = new LinearLayout(ctx);
        tbl.setOrientation(LinearLayout.VERTICAL);
        card.addView(tbl);
        parent.addView(card);
        return new UiKit.KvTableHelper(ctx, tbl);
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
        for (String s : items) {
            TextView tv = new TextView(ctx);
            tv.setText("• " + s);
            tv.setTextColor(UiKit.TEXT_PRIMARY);
            tv.setTextSize(11.5f);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setPadding(0, UiKit.dp(ctx, 2), 0, UiKit.dp(ctx, 2));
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
            liveSensorKv.set("加速度 (m/s²)",
                    String.format(Locale.US, "X:%.2f Y:%.2f Z:%.2f", lastAccel[0], lastAccel[1], lastAccel[2]), 0);
        }
        if (hasMag) {
            double magTotal = Math.sqrt(lastMag[0] * lastMag[0] + lastMag[1] * lastMag[1] + lastMag[2] * lastMag[2]);
            liveSensorKv.set("磁场强度 (µT)", String.format(Locale.US, "%.1f µT", magTotal), 0);
        }
        if (hasAccel && hasMag) {
            float[] R = new float[9];
            float[] I = new float[9];
            if (SensorManager.getRotationMatrix(R, I, lastAccel, lastMag)) {
                float[] orient = new float[3];
                SensorManager.getOrientation(R, orient);
                float deg = (float) ((Math.toDegrees(orient[0]) + 360.0) % 360.0);
                liveSensorKv.set("磁北方位角", String.format(Locale.US, "%.1f° (%s)",
                        deg, RFMath.bearingToCardinal(deg)), UiKit.ACCENT_CYAN);
            }
        }
        if (type == Sensor.TYPE_PRESSURE && event.values.length > 0) {
            liveSensorKv.set("大气压 (hPa)", String.format(Locale.US, "%.2f hPa", event.values[0]), 0);
        } else if (type == Sensor.TYPE_LIGHT && event.values.length > 0) {
            liveSensorKv.set("环境光照 (lux)", String.format(Locale.US, "%.1f lux", event.values[0]), 0);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
