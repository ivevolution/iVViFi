package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Offline RF drive-test track map rendered with cos(avgLat) aspect-ratio correction,
 * centered 1:1 physical projection, dynamic scale bar, and Start/End markers.
 */
public class TrackMapView extends View {

    private List<Models.TrackPoint> points = new ArrayList<>();
    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TrackMapView(Context ctx) {
        super(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;
        bgPaint.setColor(0xFF0B1120);
        gridPaint.setColor(0xFF1E293B);
        gridPaint.setStrokeWidth(1f * d);
        linePaint.setStrokeWidth(2.6f * d);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        dotPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(1.5f * d);
        strokePaint.setColor(0xFFF1F5F9);
        textPaint.setColor(0xFF94A3B8);
        textPaint.setTextSize(10f * d);
    }

    public void setPoints(List<Models.TrackPoint> pts) {
        this.points = pts != null ? new ArrayList<>(pts) : new ArrayList<>();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d = getResources().getDisplayMetrics().density;

        canvas.drawRoundRect(0, 0, w, h, 8 * d, 8 * d, bgPaint);

        for (int i = 1; i < 4; i++) {
            canvas.drawLine(w * i / 4f, 0, w * i / 4f, h, gridPaint);
            canvas.drawLine(0, h * i / 4f, w, h * i / 4f, gridPaint);
        }

        if (points.isEmpty()) {
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(0xFF94A3B8);
            canvas.drawText("开启“轨迹记录”后将实时绘制 1:1 比例信号着色路径", w / 2f, h / 2f, textPaint);
            return;
        }

        // Convert lat/lon to local tangent plane meters using cos(avgLatRad)
        double sumLat = 0;
        for (Models.TrackPoint p : points) sumLat += p.lat;
        double avgLat = sumLat / points.size();
        double cosLat = Math.max(0.01, Math.cos(Math.toRadians(avgLat)));
        double metersPerDegLat = 111320.0;
        double metersPerDegLon = 111320.0 * cosLat;

        double refLat = points.get(0).lat;
        double refLon = points.get(0).lon;

        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
        double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        double[] xs = new double[points.size()];
        double[] ys = new double[points.size()];

        for (int i = 0; i < points.size(); i++) {
            Models.TrackPoint p = points.get(i);
            xs[i] = (p.lon - refLon) * metersPerDegLon;
            ys[i] = (p.lat - refLat) * metersPerDegLat;
            if (xs[i] < minX) minX = xs[i];
            if (xs[i] > maxX) maxX = xs[i];
            if (ys[i] < minY) minY = ys[i];
            if (ys[i] > maxY) maxY = ys[i];
        }

        double spanX = Math.max(20.0, maxX - minX);
        double spanY = Math.max(20.0, maxY - minY);
        float pad = 26 * d;
        float padB = 30 * d;
        float availW = Math.max(10f, w - 2 * pad);
        float availH = Math.max(10f, h - pad - padB);

        // Uniform physical scale (px per meter) to maintain 1:1 aspect ratio
        double pxPerMeter = Math.min(availW / spanX, availH / spanY);
        double midX = (minX + maxX) / 2.0;
        double midY = (minY + maxY) / 2.0;
        float centerPx = w / 2f;
        float centerPy = pad + availH / 2f;

        float prevPx = 0, prevPy = 0;
        double totalDistM = 0;
        for (int i = 0; i < points.size(); i++) {
            Models.TrackPoint p = points.get(i);
            float px = (float) (centerPx + (xs[i] - midX) * pxPerMeter);
            float py = (float) (centerPy - (ys[i] - midY) * pxPerMeter);

            int col = (p.cellRsrp != Integer.MAX_VALUE)
                    ? RFMath.rsrpColor(p.cellRsrp)
                    : RFMath.wifiRssiColor(p.wifiRssi);
            if (i > 0) {
                linePaint.setColor(col);
                canvas.drawLine(prevPx, prevPy, px, py, linePaint);
                Models.TrackPoint prev = points.get(i - 1);
                totalDistM += RFMath.haversineMeters(prev.lat, prev.lon, p.lat, p.lon);
            }
            dotPaint.setColor(col);
            canvas.drawCircle(px, py, (i == points.size() - 1 ? 5f : 2.8f) * d, dotPaint);
            prevPx = px;
            prevPy = py;
        }

        // Start (S) and End (E) markers
        float startX = (float) (centerPx + (xs[0] - midX) * pxPerMeter);
        float startY = (float) (centerPy - (ys[0] - midY) * pxPerMeter);
        dotPaint.setColor(0xFF10B981);
        canvas.drawCircle(startX, startY, 6f * d, dotPaint);
        canvas.drawCircle(startX, startY, 6f * d, strokePaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(0xFF0F172A);
        canvas.drawText("S", startX, startY + 3.5f * d, textPaint);

        if (points.size() > 1) {
            float endX = (float) (centerPx + (xs[points.size() - 1] - midX) * pxPerMeter);
            float endY = (float) (centerPy - (ys[points.size() - 1] - midY) * pxPerMeter);
            dotPaint.setColor(0xFFEF4444);
            canvas.drawCircle(endX, endY, 6f * d, dotPaint);
            canvas.drawCircle(endX, endY, 6f * d, strokePaint);
            textPaint.setColor(0xFFF1F5F9);
            canvas.drawText("E", endX, endY + 3.5f * d, textPaint);
        }

        // Dynamic scale bar at bottom-right
        drawScaleBar(canvas, w, h, d, pxPerMeter);

        // Top-left summary
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(0xFFE2E8F0);
        String distStr = totalDistM >= 1000
                ? String.format(Locale.US, "%.2f km", totalDistM / 1000.0)
                : String.format(Locale.US, "%.0f m", totalDistM);
        canvas.drawText("点数: " + points.size() + " | 累计里程: " + distStr + " (1:1投影)", 10 * d, 15 * d, textPaint);
    }

    private void drawScaleBar(Canvas canvas, float w, float h, float d, double pxPerMeter) {
        if (pxPerMeter <= 0) return;
        double[] niceSteps = {5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000};
        double targetPx = 72 * d;
        double chosenM = niceSteps[0];
        for (double s : niceSteps) {
            chosenM = s;
            if (s * pxPerMeter >= targetPx * 0.65) break;
        }
        float barPx = (float) Math.min(w * 0.38, Math.max(24 * d, chosenM * pxPerMeter));
        float x2 = w - 12 * d;
        float x1 = x2 - barPx;
        float y = h - 10 * d;

        strokePaint.setColor(0xFF94A3B8);
        canvas.drawLine(x1, y, x2, y, strokePaint);
        canvas.drawLine(x1, y - 4 * d, x1, y, strokePaint);
        canvas.drawLine(x2, y - 4 * d, x2, y, strokePaint);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(0xFFCBD5E1);
        String lbl = chosenM >= 1000
                ? String.format(Locale.US, "%.0fkm", chosenM / 1000.0)
                : String.format(Locale.US, "%.0fm", chosenM);
        canvas.drawText(lbl, (x1 + x2) / 2f, y - 4 * d, textPaint);
    }
}
