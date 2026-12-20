package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Multi-series real-time RF signal trend chart (RSSI / RSRP / SINR)
 * with sparse X-axis timestamps and multi-AP tracking support.
 */
public class SignalChartView extends View {

    private static final int MAX_POINTS = 60;
    private static final int[] SERIES_COLORS = {
        0xFF06B6D4, 0xFF10B981, 0xFFF59E0B, 0xFFA855F7, 0xFFEF4444, 0xFF3B82F6
    };

    private float minDbm = -110f;
    private float maxDbm = -30f;
    private String unitLabel = "dBm";
    private int maxSeries = 3;
    private boolean singleSeriesMode = false;

    private final Map<String, List<Float>> seriesMap = new LinkedHashMap<>();
    private final Map<String, List<Long>> timeMap = new LinkedHashMap<>();
    private final Map<String, Integer> colorMap = new LinkedHashMap<>();
    private int nextColorIdx = 0;

    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axisTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2.2f * d);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        dotPaint.setStyle(Paint.Style.FILL);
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
        if (list.size() > MAX_POINTS) list.remove(0);
        if (tList.size() > MAX_POINTS) tList.remove(0);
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

        // Draw wrapped legend at top (supports up to 2 rows for multi-AP tracking)
        canvas.drawRoundRect(0, 0, w, h, 8 * d, 8 * d, bgPaint);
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
            if (lx > padL && lx + itemW > w - padR) {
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

        // Pick longest timestamp list for sparse X-axis time labels
        List<Long> refTimes = null;
        for (List<Long> tl : timeMap.values()) {
            if (refTimes == null || tl.size() > refTimes.size()) refTimes = tl;
        }
        if (refTimes != null && !refTimes.isEmpty()) {
            int n = refTimes.size();
            int[] idxs;
            if (n == 1) {
                idxs = new int[]{0};
            } else if (n < 12) {
                idxs = new int[]{0, n - 1};
            } else if (n < 28) {
                idxs = new int[]{0, n / 2, n - 1};
            } else {
                idxs = new int[]{0, n / 3, (2 * n) / 3, n - 1};
            }
            float prevRight = -1000f;
            float labelY = h - 5 * d;
            for (int k = 0; k < idxs.length; k++) {
                int idx = idxs[k];
                float x = padL + (idx / (float) (MAX_POINTS - 1)) * plotW;
                String ts = timeFmt.format(new Date(refTimes.get(idx)));
                float tw = axisTextPaint.measureText(ts);
                float drawX;
                if (idx == 0) {
                    axisTextPaint.setTextAlign(Paint.Align.LEFT);
                    drawX = x;
                } else if (x + tw * 0.5f > w - padR) {
                    axisTextPaint.setTextAlign(Paint.Align.RIGHT);
                    drawX = w - padR;
                } else {
                    axisTextPaint.setTextAlign(Paint.Align.CENTER);
                    drawX = x;
                }
                float leftEdge = (axisTextPaint.getTextAlign() == Paint.Align.LEFT) ? drawX
                        : (axisTextPaint.getTextAlign() == Paint.Align.RIGHT ? drawX - tw : drawX - tw * 0.5f);
                if (leftEdge > prevRight + 10 * d) {
                    canvas.drawText(ts, drawX, labelY, axisTextPaint);
                    prevRight = leftEdge + tw;
                }
            }
        }

        // Draw series lines
        for (Map.Entry<String, List<Float>> e : seriesMap.entrySet()) {
            List<Float> pts = e.getValue();
            if (pts.isEmpty()) continue;
            int col = colorMap.containsKey(e.getKey()) ? colorMap.get(e.getKey()) : Color.CYAN;
            if (pts.size() >= 2) {
                linePaint.setColor(col);
                linePath.reset();
                for (int i = 0; i < pts.size(); i++) {
                    float x = padL + (i / (float) (MAX_POINTS - 1)) * plotW;
                    float clamped = Math.max(minDbm, Math.min(maxDbm, pts.get(i)));
                    float y = padT + (1f - (clamped - minDbm) / (maxDbm - minDbm)) * plotH;
                    if (i == 0) linePath.moveTo(x, y);
                    else linePath.lineTo(x, y);
                }
                canvas.drawPath(linePath, linePaint);
            }
            float lastX = padL + ((pts.size() - 1) / (float) (MAX_POINTS - 1)) * plotW;
            float lastClamped = Math.max(minDbm, Math.min(maxDbm, pts.get(pts.size() - 1)));
            float lastY = padT + (1f - (lastClamped - minDbm) / (maxDbm - minDbm)) * plotH;
            dotPaint.setColor(col);
            canvas.drawCircle(lastX, lastY, 3.5f * d, dotPaint);
        }
    }
}
