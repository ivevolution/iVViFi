package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Bar chart showing satellite C/N0 (dB-Hz) signal strength for tracked GNSS satellites.
 */
public class GnssSnrBarView extends View {

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<Models.GnssSatInfo> satellites = new ArrayList<>();

    public GnssSnrBarView(Context context) {
        super(context);
        float d = getResources().getDisplayMetrics().density;
        gridPaint.setColor(Color.parseColor("#334155"));
        gridPaint.setStrokeWidth(1f * d);
        textPaint.setColor(Color.parseColor("#CBD5E1"));
        textPaint.setTextSize(8.5f * d);
        textPaint.setTypeface(Typeface.MONOSPACE);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setSatellites(List<Models.GnssSatInfo> sats) {
        this.satellites = sats != null ? new ArrayList<>(sats) : new ArrayList<>();
        Collections.sort(this.satellites, new Comparator<Models.GnssSatInfo>() {
            @Override
            public int compare(Models.GnssSatInfo a, Models.GnssSatInfo b) {
                return Float.compare(b.cn0DbHz, a.cn0DbHz);
            }
        });
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        canvas.drawColor(Color.parseColor("#0B1120"));

        float padL = 10f * d;
        float padR = 10f * d;
        float padT = 16f * d;
        float padB = 20f * d;
        float chartW = w - padL - padR;
        float chartH = h - padT - padB;

        // Baseline
        canvas.drawLine(padL, padT + chartH, w - padR, padT + chartH, gridPaint);

        if (satellites.isEmpty()) {
            canvas.drawText("等待卫星信号 (C/N0 dB-Hz)...", w / 2f, h / 2f, textPaint);
            return;
        }

        int count = Math.min(satellites.size(), 16);
        float slotW = chartW / count;
        float barW = Math.max(4f * d, slotW * 0.65f);

        for (int i = 0; i < count; i++) {
            Models.GnssSatInfo sat = satellites.get(i);
            float cn0 = Math.max(0f, Math.min(55f, sat.cn0DbHz));
            float barH = chartH * (cn0 / 55f);
            float cx = padL + slotW * (i + 0.5f);
            float left = cx - barW / 2f;
            float top = padT + chartH - barH;

            int col = GnssSkyplotView.constellationColor(sat.constellationType);
            barPaint.setColor(sat.usedInFix ? col : Color.argb(120, Color.red(col), Color.green(col), Color.blue(col)));
            canvas.drawRect(left, top, left + barW, padT + chartH, barPaint);

            canvas.drawText(String.valueOf(Math.round(sat.cn0DbHz)), cx, top - 3f * d, textPaint);
            canvas.drawText(String.valueOf(sat.svid), cx, h - 6f * d, textPaint);
        }
    }
}
