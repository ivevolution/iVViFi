package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Horizontal RSRP bar chart for Serving + 5G SCG + Top Neighbor Cells.
 * Sorted by RSRP descending with intra/inter-frequency labels.
 */
public class CellBarView extends View {

    private Models.CellData serving;
    private Models.CellData nrScg;
    private List<Models.CellData> neighbors = new ArrayList<>();

    private final List<Models.CellData> drawRows = new ArrayList<>();
    private final List<String> drawTags = new ArrayList<>();

    private final Paint bgPaint = new Paint();
    private final Paint barBgPaint = new Paint();
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public CellBarView(Context ctx) {
        super(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;
        bgPaint.setColor(0xFF0B1120);
        barBgPaint.setColor(0xFF1E293B);
        textPaint.setTextSize(10.5f * d);
    }

    public void update(Models.CellData serving, Models.CellData nrScg, List<Models.CellData> neighbors) {
        this.serving = serving;
        this.nrScg = nrScg;
        this.neighbors = neighbors != null ? new ArrayList<>(neighbors) : new ArrayList<>();
        Collections.sort(this.neighbors, new Comparator<Models.CellData>() {
            @Override
            public int compare(Models.CellData a, Models.CellData b) {
                int ra = (a.rsrp == Integer.MAX_VALUE || a.rsrp < -160 || a.rsrp > -20) ? -999 : a.rsrp;
                int rb = (b.rsrp == Integer.MAX_VALUE || b.rsrp < -160 || b.rsrp > -20) ? -999 : b.rsrp;
                return Integer.compare(rb, ra);
            }
        });
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d = getResources().getDisplayMetrics().density;
        canvas.drawRoundRect(0, 0, w, h, 8 * d, 8 * d, bgPaint);

        drawRows.clear();
        drawTags.clear();
        int servingArfcn = (serving != null) ? serving.arfcn : -1;

        if (serving != null) {
            drawRows.add(serving);
            drawTags.add("[主] ");
        }
        if (nrScg != null) {
            drawRows.add(nrScg);
            drawTags.add("[5G] ");
        }
        for (int i = 0; i < Math.min(6, neighbors.size()); i++) {
            Models.CellData n = neighbors.get(i);
            drawRows.add(n);
            if (servingArfcn > 0 && n.arfcn > 0) {
                drawTags.add(n.arfcn == servingArfcn ? "[同] " : "[异] ");
            } else {
                drawTags.add("[邻] ");
            }
        }

        if (drawRows.isEmpty()) {
            textPaint.setColor(0xFF94A3B8);
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("暂无主/邻小区 RSRP 柱状对比数据", w / 2f, h / 2f, textPaint);
            return;
        }

        float pad = 10 * d;
        float labelW = 114 * d;
        float valW = 54 * d;
        float barAreaW = Math.max(40 * d, w - pad * 2 - labelW - valW);
        float rowH = Math.min(26 * d, (h - pad * 2) / drawRows.size());

        for (int i = 0; i < drawRows.size(); i++) {
            Models.CellData c = drawRows.get(i);
            String tag = drawTags.get(i);
            float yTop = pad + i * rowH;
            float barTop = yTop + 4 * d;
            float barBot = yTop + rowH - 5 * d;

            boolean isPrimary = "[主] ".equals(tag) || "[5G] ".equals(tag);
            String lbl = tag + c.band + " PCI:" + (c.pci >= 0 ? c.pci : "--");
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setColor("[5G] ".equals(tag) ? 0xFFA855F7 : (isPrimary ? 0xFF06B6D4 : 0xFFCBD5E1));
            canvas.drawText(lbl, pad, yTop + rowH * 0.65f, textPaint);

            float bx = pad + labelW;
            canvas.drawRoundRect(bx, barTop, bx + barAreaW, barBot, 4 * d, 4 * d, barBgPaint);

            int rsrp = c.rsrp;
            boolean valid = rsrp != Integer.MAX_VALUE && rsrp >= -145 && rsrp <= -40;
            float frac = valid ? Math.max(0.05f, Math.min(1f, (rsrp + 140f) / 85f)) : 0.05f;
            barPaint.setColor(valid ? RFMath.rsrpColor(rsrp) : 0xFF475569);
            canvas.drawRoundRect(bx, barTop, bx + barAreaW * frac, barBot, 4 * d, 4 * d, barPaint);

            textPaint.setTextAlign(Paint.Align.RIGHT);
            textPaint.setColor(valid ? RFMath.rsrpColor(rsrp) : 0xFF94A3B8);
            canvas.drawText(valid ? (rsrp + "dBm") : "--", w - pad, yTop + rowH * 0.65f, textPaint);
        }
    }
}
