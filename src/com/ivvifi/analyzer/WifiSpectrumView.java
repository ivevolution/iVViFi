package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Interactive Wi-Fi channel spectrum view supporting All-Bands (2.4G+5G+6G) or single-band
 * (2.4G / 5G with sub-bands / 6G) modes, with tap-to-inspect AP overlay.
 */
public class WifiSpectrumView extends View {

    public static final String BAND_ALL = "全部";
    public static final int SUB5_ALL = 0;
    public static final int SUB5_UNII12 = 1; // CH 36-64
    public static final int SUB5_DFS = 2;    // CH 100-144
    public static final int SUB5_UNII3 = 3;  // CH 149-165

    private static final int[] PALETTE = {
        0xFF06B6D4, 0xFF10B981, 0xFFF59E0B, 0xFFA855F7,
        0xFFEC4899, 0xFF3B82F6, 0xFF84CC16, 0xFFF97316
    };

    private static final int[] TICKS_ALL_24   = {1, 6, 11};
    private static final int[] TICKS_ALL_5    = {36, 64, 100, 149};
    private static final int[] TICKS_ALL_6    = {5, 101, 213};
    private static final int[] TICKS_24       = {1, 3, 6, 9, 11, 13};
    private static final int[] TICKS_5_SPLIT  = {36, 48, 64, 100, 132, 149, 165};
    private static final int[] TICKS_5_FULL   = {36, 48, 64, 100, 116, 132, 149, 165};
    private static final int[] TICKS_5_UNII12 = {36, 40, 44, 48, 52, 56, 60, 64};
    private static final int[] TICKS_5_DFS    = {100, 108, 116, 124, 132, 140, 144};
    private static final int[] TICKS_5_UNII3  = {149, 153, 157, 161, 165};
    private static final int[] TICKS_6        = {5, 37, 69, 101, 133, 165, 197, 229};

    private List<Models.WifiApInfo> aps = new ArrayList<>();
    private String selectedBand = BAND_ALL;
    private int subBand5G = SUB5_ALL;
    private String selectedBssid = null;

    private final List<LobeHit> lobeHits = new ArrayList<>();
    private final Models.WifiApInfo[] selectedOutBuf = new Models.WifiApInfo[1];

    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bannerBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path lobePath = new Path();

    private static final class LobeHit {
        final Models.WifiApInfo ap;
        final float cx, topY, halfW, botY;
        LobeHit(Models.WifiApInfo ap, float cx, float topY, float halfW, float botY) {
            this.ap = ap;
            this.cx = cx;
            this.topY = topY;
            this.halfW = halfW;
            this.botY = botY;
        }
    }

    public WifiSpectrumView(Context ctx) {
        super(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;
        bgPaint.setColor(0xFF0B1120);
        gridPaint.setColor(0xFF1E293B);
        gridPaint.setStrokeWidth(1f * d);
        gridPaint.setPathEffect(new DashPathEffect(new float[]{4 * d, 4 * d}, 0));

        sepPaint.setColor(0xFF334155);
        sepPaint.setStrokeWidth(1.2f * d);

        textPaint.setColor(0xFF94A3B8);
        textPaint.setTextSize(9f * d);

        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(1.8f * d);

        bannerBgPaint.setColor(0xEE1E293B);
    }

    public void setBand(String band) {
        if (band != null && !band.equals(this.selectedBand)) {
            this.selectedBand = band;
            this.selectedBssid = null;
            invalidate();
        }
    }

    public String getBand() {
        return selectedBand;
    }

    public void setSubBand5G(int subBand) {
        if (this.subBand5G != subBand) {
            this.subBand5G = subBand;
            this.selectedBssid = null;
            invalidate();
        }
    }

    public int getSubBand5G() {
        return subBand5G;
    }

    public void setAps(List<Models.WifiApInfo> list) {
        this.aps = list != null ? new ArrayList<>(list) : new ArrayList<>();
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            float tx = event.getX();
            float ty = event.getY();
            Models.WifiApInfo best = null;
            float bestDist = Float.MAX_VALUE;
            for (LobeHit hit : lobeHits) {
                if (tx >= hit.cx - hit.halfW && tx <= hit.cx + hit.halfW
                        && ty >= hit.topY - 24 && ty <= hit.botY) {
                    float dist = Math.abs(tx - hit.cx) + Math.abs(ty - hit.topY) * 0.5f;
                    if (dist < bestDist) {
                        bestDist = dist;
                        best = hit.ap;
                    }
                }
            }
            if (best != null) {
                selectedBssid = best.bssid.equalsIgnoreCase(selectedBssid) ? null : best.bssid;
                invalidate();
                return true;
            } else if (selectedBssid != null) {
                selectedBssid = null;
                invalidate();
                return true;
            }
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        float padL = 32 * d, padR = 10 * d, padT = 24 * d, padB = 24 * d;
        float plotW = w - padL - padR;
        float plotH = h - padT - padB;
        if (plotW <= 0 || plotH <= 0) return;

        canvas.drawRoundRect(0, 0, w, h, 8 * d, 8 * d, bgPaint);

        // Y-axis grid (-30 to -100 dBm)
        float minDbm = -100f, maxDbm = -30f;
        for (int dbm = -30; dbm >= -100; dbm -= 10) {
            float y = padT + ((maxDbm - dbm) / (maxDbm - minDbm)) * plotH;
            canvas.drawLine(padL, y, w - padR, y, gridPaint);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            textPaint.setColor(0xFF94A3B8);
            canvas.drawText(String.valueOf(dbm), padL - 4 * d, y + 3 * d, textPaint);
        }

        lobeHits.clear();
        selectedOutBuf[0] = null;
        int drawn = 0;

        if (BAND_ALL.equals(selectedBand)) {
            float w24 = plotW * 0.34f;
            float w5 = plotW * 0.44f;
            float w6 = plotW - w24 - w5;

            float x24 = padL;
            float x5 = x24 + w24;
            float x6 = x5 + w5;

            canvas.drawLine(x5, padT, x5, padT + plotH, sepPaint);
            canvas.drawLine(x6, padT, x6, padT + plotH, sepPaint);

            drawn += drawBandSection(canvas, "2.4G", 2400f, 2495f, TICKS_ALL_24,
                    x24, w24, padT, plotH, minDbm, maxDbm, d, selectedOutBuf, true);
            drawn += drawBandSection(canvas, "5G", 5150f, 5865f, TICKS_ALL_5,
                    x5, w5, padT, plotH, minDbm, maxDbm, d, selectedOutBuf, true);
            drawn += drawBandSection(canvas, "6G", 5935f, 7125f, TICKS_ALL_6,
                    x6, w6, padT, plotH, minDbm, maxDbm, d, selectedOutBuf, true);
        } else {
            float minF, maxF;
            int[] ticks;
            if ("2.4G".equals(selectedBand)) {
                minF = 2400f; maxF = 2495f;
                ticks = TICKS_24;
            } else if ("5G".equals(selectedBand) && subBand5G == SUB5_ALL) {
                boolean has6g = false;
                for (int i = 0; i < aps.size(); i++) {
                    if ("6G".equals(aps.get(i).band)) { has6g = true; break; }
                }
                if (has6g) {
                    float w5 = plotW * 0.68f, w6 = plotW - w5;
                    canvas.drawLine(padL + w5, padT, padL + w5, padT + plotH, sepPaint);
                    drawn += drawBandSection(canvas, "5G", 5150f, 5865f, TICKS_5_SPLIT,
                            padL, w5, padT, plotH, minDbm, maxDbm, d, selectedOutBuf, true);
                    drawn += drawBandSection(canvas, "6G", 5935f, 7125f, TICKS_ALL_6,
                            padL + w5, w6, padT, plotH, minDbm, maxDbm, d, selectedOutBuf, true);
                    minF = 0f; maxF = 0f; ticks = null;
                } else {
                    minF = 5150f; maxF = 5865f;
                    ticks = TICKS_5_FULL;
                }
            } else if ("5G".equals(selectedBand)) {
                if (subBand5G == SUB5_UNII12) {
                    minF = 5150f; maxF = 5350f;
                    ticks = TICKS_5_UNII12;
                } else if (subBand5G == SUB5_DFS) {
                    minF = 5470f; maxF = 5745f;
                    ticks = TICKS_5_DFS;
                } else {
                    minF = 5725f; maxF = 5865f;
                    ticks = TICKS_5_UNII3;
                }
            } else {
                minF = 5935f; maxF = 7125f;
                ticks = TICKS_6;
            }
            if (ticks != null) {
                drawn = drawBandSection(canvas, selectedBand, minF, maxF, ticks,
                        padL, plotW, padT, plotH, minDbm, maxDbm, d, selectedOutBuf, false);
            }
        }

        if (drawn == 0) {
            textPaint.setColor(0xFF64748B);
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("无热点", padL + plotW / 2f, padT + plotH / 2f, textPaint);
        }

        Models.WifiApInfo selectedAp = selectedOutBuf[0];
        if (selectedAp != null) {
            canvas.drawRoundRect(padL, 2 * d, w - padR, 21 * d, 4 * d, 4 * d, bannerBgPaint);
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setColor(0xFFF1F5F9);
            String utilStr = selectedAp.channelUtilPct >= 0
                    ? String.format(Locale.US, " · 负载%d%%", selectedAp.channelUtilPct) : "";
            String info = String.format(Locale.US, "%s  CH%d/%dM  %ddBm%s",
                    selectedAp.ssid, selectedAp.channel, selectedAp.channelWidthMHz, selectedAp.rssiDbm, utilStr);
            canvas.drawText(info, padL + 6 * d, 14.5f * d, textPaint);
        }
    }

    private int drawBandSection(Canvas canvas, String band, float minF, float maxF, int[] ticks,
                                float secLeft, float secW, float padT, float plotH,
                                float minDbm, float maxDbm, float d,
                                Models.WifiApInfo[] selectedOut, boolean showBandHeader) {
        float secRight = secLeft + secW;
        if (showBandHeader) {
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(0xFF64748B);
            canvas.drawText(band, secLeft + secW / 2f, padT - 6 * d, textPaint);
        }

        textPaint.setTextAlign(Paint.Align.CENTER);
        for (int ch : ticks) {
            int f = RFMath.wifiChannelToFreq(ch, band);
            if (f < minF || f > maxF) continue;
            float x = secLeft + ((f - minF) / (maxF - minF)) * secW;
            canvas.drawLine(x, padT, x, padT + plotH, gridPaint);
            textPaint.setColor(0xFF94A3B8);
            canvas.drawText(String.valueOf(ch), x, padT + plotH + 14 * d, textPaint);
        }

        int drawn = 0;
        for (int i = 0; i < aps.size(); i++) {
            Models.WifiApInfo ap = aps.get(i);
            if (!band.equals(ap.band)) continue;
            float centerF = ap.centerFreqMHz > 0 ? ap.centerFreqMHz : ap.frequencyMHz;
            float bw = Math.max(20f, ap.channelWidthMHz);
            if (centerF + bw / 2f < minF || centerF - bw / 2f > maxF) continue;

            float xLeft = secLeft + ((centerF - bw / 2f - minF) / (maxF - minF)) * secW;
            float xRight = secLeft + ((centerF + bw / 2f - minF) / (maxF - minF)) * secW;
            float cLeft = Math.max(secLeft, xLeft);
            float cRight = Math.min(secRight, xRight);
            if (cRight - cLeft < 2 * d) {
                float mid = (cLeft + cRight) / 2f;
                cLeft = Math.max(secLeft, mid - 2 * d);
                cRight = Math.min(secRight, mid + 2 * d);
            }
            float xCenter = (cLeft + cRight) / 2f;
            float clampedRssi = Math.max(minDbm, Math.min(maxDbm, ap.rssiDbm));
            float yTop = padT + ((maxDbm - clampedRssi) / (maxDbm - minDbm)) * plotH;
            float yBot = padT + plotH;

            boolean isSelected = selectedBssid != null && selectedBssid.equalsIgnoreCase(ap.bssid);
            if (isSelected) selectedOut[0] = ap;

            int baseColor = ap.isConnected ? 0xFF10B981 : PALETTE[i % PALETTE.length];
            int fillAlpha = isSelected ? 0x77 : (ap.isConnected ? 0x55 : 0x2E);
            fillPaint.setColor((baseColor & 0x00FFFFFF) | (fillAlpha << 24));
            strokePaint.setColor(isSelected ? 0xFFFFFFFF : baseColor);
            strokePaint.setStrokeWidth((isSelected ? 2.8f : (ap.isConnected ? 2.3f : 1.5f)) * d);

            float shoulder = Math.min((cRight - cLeft) * 0.22f, 12 * d);
            lobePath.reset();
            lobePath.moveTo(cLeft, yBot);
            lobePath.lineTo(cLeft + shoulder, yTop);
            lobePath.lineTo(cRight - shoulder, yTop);
            lobePath.lineTo(cRight, yBot);
            lobePath.close();

            canvas.drawPath(lobePath, fillPaint);
            canvas.drawPath(lobePath, strokePaint);

            lobeHits.add(new LobeHit(ap, xCenter, yTop, Math.max(12 * d, (cRight - cLeft) / 2f), yBot));

            int maxLabels = showBandHeader ? 5 : 12;
            if (drawn < maxLabels || ap.isConnected || isSelected) {
                int maxLen = showBandHeader ? 8 : 11;
                String lbl = ap.ssid.length() > maxLen ? ap.ssid.substring(0, maxLen - 1) + "…" : ap.ssid;
                textPaint.setColor(isSelected ? 0xFFFFFFFF : baseColor);
                textPaint.setTextAlign(Paint.Align.CENTER);
                float margin = Math.min(20 * d, secW * 0.25f);
                float tx = Math.max(secLeft + margin, Math.min(secRight - margin, xCenter));
                canvas.drawText(lbl, tx, Math.max(padT + 10 * d, yTop - 3 * d), textPaint);
            }
            drawn++;
        }
        return drawn;
    }
}
