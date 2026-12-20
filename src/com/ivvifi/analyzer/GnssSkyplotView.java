package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.location.GnssStatus;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Polar Skyplot Canvas view showing GNSS satellites by Azimuth & Elevation,
 * color-coded by constellation (GPS, BeiDou, GLONASS, Galileo, QZSS, NavIC).
 */
public class GnssSkyplotView extends View {

    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint satFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint satStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint satTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private List<Models.GnssSatInfo> satellites = new ArrayList<>();

    public GnssSkyplotView(Context context) {
        super(context);
        float d = getResources().getDisplayMetrics().density;

        ringPaint.setColor(Color.parseColor("#334155"));
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(1.2f * d);

        labelPaint.setColor(Color.parseColor("#94A3B8"));
        labelPaint.setTextSize(10.5f * d);
        labelPaint.setTypeface(Typeface.MONOSPACE);
        labelPaint.setTextAlign(Paint.Align.CENTER);

        satFillPaint.setStyle(Paint.Style.FILL);
        satStrokePaint.setStyle(Paint.Style.STROKE);
        satStrokePaint.setStrokeWidth(1.8f * d);

        satTextPaint.setColor(Color.WHITE);
        satTextPaint.setTextSize(8.5f * d);
        satTextPaint.setTypeface(Typeface.MONOSPACE);
        satTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setSatellites(List<Models.GnssSatInfo> sats) {
        this.satellites = sats != null ? new ArrayList<>(sats) : new ArrayList<>();
        invalidate();
    }

    public static int constellationColor(int type) {
        switch (type) {
            case GnssStatus.CONSTELLATION_GPS:     return Color.parseColor("#3B82F6"); // Blue
            case GnssStatus.CONSTELLATION_BEIDOU:  return Color.parseColor("#EF4444"); // Red
            case GnssStatus.CONSTELLATION_GLONASS: return Color.parseColor("#10B981"); // Green
            case GnssStatus.CONSTELLATION_GALILEO: return Color.parseColor("#A855F7"); // Purple
            case GnssStatus.CONSTELLATION_QZSS:    return Color.parseColor("#F59E0B"); // Amber
            case 7:                                return Color.parseColor("#06B6D4"); // IRNSS / NavIC (API 29+)
            default:                               return Color.parseColor("#94A3B8"); // Slate
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        canvas.drawColor(Color.parseColor("#0B1120"));

        float cx = w / 2f;
        float cy = h / 2f;
        float radius = Math.min(w, h) / 2f - 20f * d;

        // Concentric elevation rings: 0°, 30°, 60°
        canvas.drawCircle(cx, cy, radius, ringPaint);
        canvas.drawCircle(cx, cy, radius * (2f / 3f), ringPaint);
        canvas.drawCircle(cx, cy, radius * (1f / 3f), ringPaint);

        // Crosshairs
        canvas.drawLine(cx - radius, cy, cx + radius, cy, ringPaint);
        canvas.drawLine(cx, cy - radius, cx, cy + radius, ringPaint);

        // Cardinal labels
        canvas.drawText("N", cx, cy - radius - 5f * d, labelPaint);
        canvas.drawText("S", cx, cy + radius + 13f * d, labelPaint);
        canvas.drawText("E", cx + radius + 10f * d, cy + 4f * d, labelPaint);
        canvas.drawText("W", cx - radius - 10f * d, cy + 4f * d, labelPaint);

        for (Models.GnssSatInfo s : satellites) {
            float elev = Math.max(0f, Math.min(90f, s.elevationDeg));
            double azRad = Math.toRadians(s.azimuthDeg);
            float r = radius * (1f - elev / 90f);
            float sx = cx + (float) (r * Math.sin(azRad));
            float sy = cy - (float) (r * Math.cos(azRad));

            int col = constellationColor(s.constellationType);
            float dotR = s.usedInFix ? 9f * d : 6.5f * d;
            if (s.usedInFix) {
                satFillPaint.setColor(col);
                canvas.drawCircle(sx, sy, dotR, satFillPaint);
                satStrokePaint.setColor(Color.WHITE);
                canvas.drawCircle(sx, sy, dotR, satStrokePaint);
            } else {
                satFillPaint.setColor(0x55000000 | (col & 0x00FFFFFF));
                canvas.drawCircle(sx, sy, dotR, satFillPaint);
                satStrokePaint.setColor(col);
                canvas.drawCircle(sx, sy, dotR, satStrokePaint);
            }
            canvas.drawText(String.valueOf(s.svid), sx, sy + 3f * d, satTextPaint);
        }
    }
}
