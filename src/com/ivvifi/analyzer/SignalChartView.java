package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Real-time scrolling RF signal trend chart (newest on right, scrolls left)
 * with tap-to-zoom time window (30s / 60s / 90s / 120s).
 */
public class SignalChartView extends View {

    private static final int[] WINDOW_SECS = {30, 60, 90, 120};
    private static final long MAX_HISTORY_MS = 130_000L;
    private static final int[] SERIES_COLORS = {
        0xFF06B6D4, 0xFF10B981, 0xFFF59E0B, 0xFFA855F7, 0xFFEF4444, 0xFF3B82F6
    };

    private float minDbm = -110f;
    private float maxDbm = -30f;
    private String unitLabel = "dBm";
    private int maxSeries = 3;
    private boolean singleSeriesMode = false;
    private int windowIdx = 0; // default 30s
    private long latestSampleMs = 0L;

    private final Map<String, List<Float>> seriesMap = new LinkedHashMap<>();
    private final Map<String, List<Long>> timeMap = new LinkedHashMap<>();
    private final Map<String, Integer> colorMap = new LinkedHashMap<>();
    private int nextColorIdx = 0;

    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axisTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();

    public SignalChartView(Context ctx) {
        super(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;
        bgPaint.setColor(0xFF0B1120);
        gridPaint.setColor(0xFF1E293B);
        gridPaint.setStrokeWidth(1f * d);
        gridPaint.setPathEffect(new DashPathEffect(new float[]{4 * d, 4 * d}, 0));

        textPaint.setColor(0xFF94A3B8);
        textPaint.setTextSize(9.5f * d);

        axisTextPaint.setColor(0xFF64748B);
        axisTextPaint.setTextSize(8.5f * d);

        badgeBgPaint.setColor(0xFF1E293B);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2.2f * d);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        dotPaint.setStyle(Paint.Style.FILL);

        setClickable(true);
        setOnClickListener(v -> {
            windowIdx = (windowIdx + 1) % WINDOW_SECS.length;
            invalidate();
        });
    }

    public int getWindowSeconds() {
        return WINDOW_SECS[windowIdx];
    }

    public void setRange(float min, float max, String unit) {
        this.minDbm = min;
        this.maxDbm = max;
        this.unitLabel = unit;
        invalidate();
    }

    public void setSingleSeriesMode(boolean single) {
        this.singleSeriesMode = single;
        this.maxSeries = single ? 1 : 3;
    }

    public void setMaxSeries(int max) {
        this.maxSeries = Math.max(1, Math.min(6, max));
    }

    public void addSample(String seriesName, float value) {
        addSample(seriesName, value, System.currentTimeMillis());
    }

    public void addSample(String seriesName, float value, long timeMs) {
        if (seriesName == null || seriesName.isEmpty()) seriesName = "Signal";
        if (timeMs > latestSampleMs) latestSampleMs = timeMs;
        if (singleSeriesMode && !seriesMap.containsKey(seriesName)) {
            seriesMap.clear();
            timeMap.clear();
            colorMap.clear();
        }
        List<Float> list = seriesMap.get(seriesName);
        List<Long> tList = timeMap.get(seriesName);
        if (list == null) {
            while (seriesMap.size() >= maxSeries) {
                Iterator<String> it = seriesMap.keySet().iterator();
                if (it.hasNext()) {
                    String oldest = it.next();
                    it.remove();
                    timeMap.remove(oldest);
                    colorMap.remove(oldest);
                } else {
                    break;
                }
            }
            list = new ArrayList<>();
            tList = new ArrayList<>();
            seriesMap.put(seriesName, list);
            timeMap.put(seriesName, tList);
            colorMap.put(seriesName, SERIES_COLORS[nextColorIdx % SERIES_COLORS.length]);
            nextColorIdx++;
        } else if (tList == null) {
            tList = new ArrayList<>();
            timeMap.put(seriesName, tList);
        }
        list.add(value);
        tList.add(timeMs);
        long cutoff = timeMs - MAX_HISTORY_MS;
        while (tList.size() > 2 && tList.get(0) < cutoff) {
            tList.remove(0);
            list.remove(0);
        }
        invalidate();
    }

    public void retainSeries(Set<String> keepNames) {
        if (keepNames == null) return;
        Iterator<String> it = seriesMap.keySet().iterator();
        boolean changed = false;
        while (it.hasNext()) {
            String k = it.next();
            if (!keepNames.contains(k)) {
                it.remove();
                timeMap.remove(k);
                colorMap.remove(k);
                changed = true;
            }
        }
        if (changed) invalidate();
    }

    public void clear() {
        seriesMap.clear();
        timeMap.clear();
        colorMap.clear();
        latestSampleMs = 0L;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        float padL = 36 * d, padR = 12 * d, padB = 20 * d;

        canvas.drawRoundRect(0, 0, w, h, 8 * d, 8 * d, bgPaint);

        // Top-right window scale badge (tap chart to cycle 30s/60s/90s/120s)
        int winSec = WINDOW_SECS[windowIdx];
        String winLabel = winSec + "s";
        float bw = axisTextPaint.measureText(winLabel) + 10 * d;
        float bx = w - padR - bw;
        canvas.drawRoundRect(bx, 4 * d, w - padR, 17 * d, 4 * d, 4 * d, badgeBgPaint);
        axisTextPaint.setTextAlign(Paint.Align.CENTER);
        axisTextPaint.setColor(0xFF38BDF8);
        canvas.drawText(winLabel, bx + bw * 0.5f, 13.5f * d, axisTextPaint);

        // Wrapped legend (up to 2 rows, leaves room for window badge on row 1)
        float lx = padL;
        float ly = 13 * d;
        int legendRows = 1;
        textPaint.setTextAlign(Paint.Align.LEFT);
        for (Map.Entry<String, List<Float>> e : seriesMap.entrySet()) {
            String name = e.getKey();
            List<Float> pts = e.getValue();
            int col = colorMap.containsKey(name) ? colorMap.get(name) : Color.CYAN;
            String lastVal = pts.isEmpty() ? "--" : String.valueOf(Math.round(pts.get(pts.size() - 1)));
            String shortName = name.length() > 11 ? name.substring(0, 10) + "…" : name;
            String label = shortName + " " + lastVal + unitLabel;
            float itemW = textPaint.measureText(label) + 16 * d;
            float rowLimit = (legendRows == 1) ? (bx - 4 * d) : (w - padR);
            if (lx > padL && lx + itemW > rowLimit) {
                if (legendRows >= 2) break;
                legendRows++;
                lx = padL;
                ly += 14 * d;
            }
            dotPaint.setColor(col);
            canvas.drawCircle(lx + 3 * d, ly - 3 * d, 3.2f * d, dotPaint);
            textPaint.setColor(col);
            canvas.drawText(label, lx + 9 * d, ly, textPaint);
            lx += itemW;
        }

        float padT = (legendRows > 1 ? 35 : 22) * d;
        float plotW = w - padL - padR;
        float plotH = h - padT - padB;
        if (plotW <= 0 || plotH <= 0) return;

        // Horizontal Y grid & labels
        int steps = 4;
        for (int i = 0; i <= steps; i++) {
            float frac = i / (float) steps;
            float y = padT + frac * plotH;
            float val = maxDbm - frac * (maxDbm - minDbm);
            canvas.drawLine(padL, y, w - padR, y, gridPaint);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            textPaint.setColor(0xFF94A3B8);
            canvas.drawText(String.valueOf(Math.round(val)), padL - 4 * d, y + 3 * d, textPaint);
        }

        // X-axis relative time labels (xx秒前 ... 现在)
        float labelY = h - 5 * d;
        axisTextPaint.setColor(0xFF64748B);
        axisTextPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(winSec + "秒前", padL, labelY, axisTextPaint);
        axisTextPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText((winSec / 2) + "秒前", padL + plotW * 0.5f, labelY, axisTextPaint);
        axisTextPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("现在", w - padR, labelY, axisTextPaint);

        // Draw series anchored to right edge (nowMs), scrolling left as time advances
        long nowMs = latestSampleMs > 0L ? latestSampleMs : System.currentTimeMillis();
        long winMs = winSec * 1000L;
        long startMs = nowMs - winMs;

        for (Map.Entry<String, List<Float>> e : seriesMap.entrySet()) {
            List<Float> pts = e.getValue();
            List<Long> tList = timeMap.get(e.getKey());
            if (pts.isEmpty() || tList == null || tList.size() != pts.size()) continue;
            int col = colorMap.containsKey(e.getKey()) ? colorMap.get(e.getKey()) : Color.CYAN;
            linePaint.setColor(col);
            linePath.reset();
            boolean started = false;
            float lastX = -1f, lastY = -1f;
            for (int i = 0; i < pts.size(); i++) {
                long ts = tList.get(i);
                if (ts < startMs) continue;
                float frac = (ts - startMs) / (float) winMs;
                float x = padL + Math.max(0f, Math.min(1f, frac)) * plotW;
                float clamped = Math.max(minDbm, Math.min(maxDbm, pts.get(i)));
                float y = padT + (1f - (clamped - minDbm) / (maxDbm - minDbm)) * plotH;
                if (!started) {
                    linePath.moveTo(x, y);
                    started = true;
                } else {
                    linePath.lineTo(x, y);
                }
                lastX = x;
                lastY = y;
            }
            if (started) {
                canvas.drawPath(linePath, linePaint);
                dotPaint.setColor(col);
                canvas.drawCircle(lastX, lastY, 3.5f * d, dotPaint);
            }
        }
    }
}
