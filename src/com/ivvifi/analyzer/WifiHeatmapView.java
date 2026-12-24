package com.ivvifi.analyzer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Interactive indoor Wi-Fi survey heatmap with pinch/pan floorplan support,
 * off-UI-thread IDW interpolation, and local sample/floorplan persistence.
 */
public class WifiHeatmapView extends View {

    public interface OnSampleTapListener {
        void onTap(float normX, float normY);
    }

    private static final String PERSIST_FILE = "heatmap_samples.json";
    private static final String FLOORPLAN_FILE = "heatmap_floorplan.jpg";
    private static final int GRID_W = 56;
    private static final int GRID_H = 42;

    private final List<Models.HeatmapSample> samples = new ArrayList<>();
    private Bitmap floorplanBitmap;
    private volatile Bitmap cachedIdwBitmap;
    private String targetBssid = "CONNECTED";
    private String targetLabel = "当前连接 AP";

    private final Matrix viewMatrix = new Matrix();
    private final Matrix inverseMatrix = new Matrix();
    private final RectF contentRect = new RectF();
    private float currentScale = 1.0f;

    private final ScaleGestureDetector scaleDetector;
    private float downX, downY, lastX, lastY;
    private long downTimeMs;
    private boolean isDragging = false;
    private boolean didScale = false;
    private float touchSlopPx;

    private OnSampleTapListener tapListener;
    private final ExecutorService idwExecutor = Executors.newSingleThreadExecutor();
    private final AtomicInteger idwGeneration = new AtomicInteger(0);
    private int sampleVersion = 0;
    private int cachedVersion = -1;
    private String cachedTarget = "";
    private final float[] matrixVals = new float[9];
    private final float[] touchPt = new float[2];

    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public WifiHeatmapView(Context ctx) {
        super(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;
        touchSlopPx = 10f * d;

        bgPaint.setColor(0xFF0B1120);
        gridPaint.setColor(0xFF1E293B);
        gridPaint.setStrokeWidth(1f * d);
        dotPaint.setStyle(Paint.Style.FILL);
        dotStroke.setStyle(Paint.Style.STROKE);
        dotStroke.setColor(Color.WHITE);
        dotStroke.setStrokeWidth(1.5f * d);
        textPaint.setColor(0xFFF1F5F9);
        textPaint.setTextSize(10f * d);

        scaleDetector = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                didScale = true;
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                float next = currentScale * factor;
                if (next < 1.0f) {
                    factor = 1.0f / currentScale;
                    currentScale = 1.0f;
                } else if (next > 5.0f) {
                    factor = 5.0f / currentScale;
                    currentScale = 5.0f;
                } else {
                    currentScale = next;
                }
                viewMatrix.postScale(factor, factor, detector.getFocusX(), detector.getFocusY());
                clampMatrix();
                invalidate();
                return true;
            }
        });

        loadPersistedSamplesAsync();
    }

    public void setOnSampleTapListener(OnSampleTapListener l) {
        this.tapListener = l;
    }

    public void setFloorplanBitmap(Bitmap bmp) {
        setFloorplanBitmap(bmp, false);
    }

    public void setFloorplanBitmap(Bitmap bmp, boolean persist) {
        Bitmap old = this.floorplanBitmap;
        this.floorplanBitmap = bmp;
        resetZoom();
        computeContentRect(getWidth(), getHeight());
        invalidate();
        if (old != null && old != bmp && !old.isRecycled()) {
            old.recycle();
        }
        if (persist && bmp != null && !bmp.isRecycled()) {
            persistFloorplanAsync(bmp);
        }
    }

    public void clearFloorplan() {
        Bitmap old = this.floorplanBitmap;
        this.floorplanBitmap = null;
        resetZoom();
        computeContentRect(getWidth(), getHeight());
        invalidate();
        if (old != null && !old.isRecycled()) {
            old.recycle();
        }
        idwExecutor.execute(() -> {
            try {
                File f = new File(getContext().getFilesDir(), FLOORPLAN_FILE);
                if (f.exists()) f.delete();
            } catch (Throwable t) {
                DiagLog.warn("Heatmap", "删除底图缓存失败", t);
            }
        });
    }

    private void persistFloorplanAsync(final Bitmap srcBmp) {
        final Bitmap copy;
        try {
            copy = srcBmp.copy(Bitmap.Config.RGB_565, false);
        } catch (Throwable t) {
            DiagLog.warn("Heatmap", "复制底图以持久化失败", t);
            return;
        }
        if (copy == null) return;
        idwExecutor.execute(() -> {
            try {
                File f = new File(getContext().getFilesDir(), FLOORPLAN_FILE);
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    copy.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                }
            } catch (Throwable t) {
                DiagLog.warn("Heatmap", "保存底图缓存失败", t);
            } finally {
                if (!copy.isRecycled()) copy.recycle();
            }
        });
    }

    public void resetZoom() {
        currentScale = 1.0f;
        viewMatrix.reset();
        invalidate();
    }

    public void setTargetAp(String bssid, String label) {
        this.targetBssid = (bssid == null || bssid.isEmpty()) ? "CONNECTED" : bssid.toUpperCase(Locale.US);
        this.targetLabel = (label == null || label.isEmpty()) ? "当前连接 AP" : label;
        rebuildIdwAsync();
    }

    public String getTargetBssid() {
        return targetBssid;
    }

    public void addSample(Models.HeatmapSample s) {
        if (s == null) return;
        synchronized (samples) {
            samples.add(s);
            sampleVersion++;
        }
        rebuildIdwAsync();
        persistSamplesAsync();
    }

    public void undoLastSample() {
        synchronized (samples) {
            if (!samples.isEmpty()) { samples.remove(samples.size() - 1); sampleVersion++; }
        }
        rebuildIdwAsync();
        persistSamplesAsync();
    }

    public void clearSamples() {
        synchronized (samples) {
            samples.clear();
            sampleVersion++;
        }
        idwGeneration.incrementAndGet();
        Bitmap old = this.cachedIdwBitmap;
        this.cachedIdwBitmap = null;
        cachedVersion = -1;
        cachedTarget = "";
        if (old != null && !old.isRecycled()) old.recycle();
        invalidate();
        persistSamplesAsync();
    }

    public int getSampleCount() {
        synchronized (samples) {
            return samples.size();
        }
    }

    /** Returns map of BSSID -> display label seen across all samples. */
    public Map<String, String> getAvailableTargetAps() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("CONNECTED", "当前连接 AP");
        synchronized (samples) {
            for (Models.HeatmapSample s : samples) {
                if (s.bssid != null && !s.bssid.isEmpty()) {
                    map.put(s.bssid.toUpperCase(Locale.US), s.ssid + " (" + s.bssid + ")");
                }
                for (String b : s.allApRssi.keySet()) {
                    if (!map.containsKey(b)) {
                        map.put(b, b);
                    }
                }
            }
        }
        return map;
    }

    public void shutdown() {
        idwExecutor.shutdownNow();
        Bitmap fp = this.floorplanBitmap;
        this.floorplanBitmap = null;
        if (fp != null && !fp.isRecycled()) fp.recycle();
        Bitmap idw = this.cachedIdwBitmap;
        this.cachedIdwBitmap = null;
        if (idw != null && !idw.isRecycled()) idw.recycle();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeContentRect(w, h);
    }

    private void computeContentRect(int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (floorplanBitmap != null && !floorplanBitmap.isRecycled()) {
            float bw = floorplanBitmap.getWidth();
            float bh = floorplanBitmap.getHeight();
            float scale = Math.min(w / bw, h / bh);
            float dw = bw * scale;
            float dh = bh * scale;
            float left = (w - dw) / 2f;
            float top = (h - dh) / 2f;
            contentRect.set(left, top, left + dw, top + dh);
        } else {
            contentRect.set(0, 0, w, h);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // Prevent parent ScrollView from stealing pan/pinch gestures
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        scaleDetector.onTouchEvent(event);

        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = event.getX();
                downY = lastY = event.getY();
                downTimeMs = System.currentTimeMillis();
                isDragging = false;
                didScale = false;
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!scaleDetector.isInProgress() && event.getPointerCount() == 1) {
                    float dx = event.getX() - lastX;
                    float dy = event.getY() - lastY;
                    if (!isDragging && Math.hypot(event.getX() - downX, event.getY() - downY) > touchSlopPx) {
                        isDragging = true;
                    }
                    if (isDragging && currentScale > 1.01f) {
                        viewMatrix.postTranslate(dx, dy);
                        clampMatrix();
                        invalidate();
                    }
                    lastX = event.getX();
                    lastY = event.getY();
                }
                return true;

            case MotionEvent.ACTION_UP:
                long dt = System.currentTimeMillis() - downTimeMs;
                if (!isDragging && !didScale && dt < 280 && tapListener != null && contentRect.width() > 0) {
                    if (viewMatrix.invert(inverseMatrix)) {
                        touchPt[0] = event.getX(); touchPt[1] = event.getY();
                        float[] pt = touchPt;
                        inverseMatrix.mapPoints(pt);
                        if (contentRect.contains(pt[0], pt[1])) {
                            float nx = (pt[0] - contentRect.left) / contentRect.width();
                            float ny = (pt[1] - contentRect.top) / contentRect.height();
                            nx = Math.max(0f, Math.min(1f, nx));
                            ny = Math.max(0f, Math.min(1f, ny));
                            tapListener.onTap(nx, ny);
                        }
                    }
                }
                return true;
        }
        return true;
    }

    private void clampMatrix() {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float[] vals = matrixVals;
        viewMatrix.getValues(vals);
        float scale = vals[Matrix.MSCALE_X];
        float tx = vals[Matrix.MTRANS_X];
        float ty = vals[Matrix.MTRANS_Y];
        float minTx = w - w * scale;
        float minTy = h - h * scale;
        float clampedTx = Math.max(minTx, Math.min(0f, tx));
        float clampedTy = Math.max(minTy, Math.min(0f, ty));
        if (clampedTx != tx || clampedTy != ty) {
            viewMatrix.postTranslate(clampedTx - tx, clampedTy - ty);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        Bitmap old = this.cachedIdwBitmap;
        this.cachedIdwBitmap = null;
        cachedVersion = -1;
        if (old != null && !old.isRecycled()) old.recycle();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (cachedIdwBitmap == null && getSampleCount() > 0) {
            rebuildIdwAsync();
        }
    }

    private void rebuildIdwAsync() {
        final List<Models.HeatmapSample> snapshot;
        final int ver;
        synchronized (samples) {
            snapshot = new ArrayList<>(samples);
            ver = sampleVersion;
        }
        final String target = this.targetBssid;
        if (cachedIdwBitmap != null && !cachedIdwBitmap.isRecycled()
                && cachedVersion == ver && target.equals(cachedTarget)) {
            return;
        }
        final int gen = idwGeneration.incrementAndGet();

        if (snapshot.isEmpty()) {
            post(() -> {
                if (gen != idwGeneration.get()) return;
                Bitmap old = this.cachedIdwBitmap;
                this.cachedIdwBitmap = null;
                cachedVersion = -1;
                if (old != null && !old.isRecycled()) old.recycle();
                invalidate();
            });
            return;
        }

        try {
            idwExecutor.execute(() -> {
                if (gen != idwGeneration.get()) return;
                final Bitmap bmp = computeIdwBitmap(snapshot, target);
                post(() -> {
                    if (gen == idwGeneration.get()) {
                        Bitmap old = this.cachedIdwBitmap;
                        this.cachedIdwBitmap = bmp;
                        cachedVersion = ver;
                        cachedTarget = target;
                        invalidate();
                        if (old != null && old != bmp && !old.isRecycled()) old.recycle();
                    } else if (bmp != null && !bmp.isRecycled()) {
                        bmp.recycle();
                    }
                });
            });
        } catch (Throwable ignored) {}
    }

    private Bitmap computeIdwBitmap(List<Models.HeatmapSample> pts, String target) {
        int[] pixels = new int[GRID_W * GRID_H];
        for (int gy = 0; gy < GRID_H; gy++) {
            float ny = (gy + 0.5f) / GRID_H;
            for (int gx = 0; gx < GRID_W; gx++) {
                float nx = (gx + 0.5f) / GRID_W;
                double num = 0.0, den = 0.0;
                double minDistSq = Double.MAX_VALUE;
                for (Models.HeatmapSample s : pts) {
                    int rssi = s.rssiForTarget(target);
                    if (rssi <= -99) continue;
                    double dx = nx - s.normX;
                    double dy = ny - s.normY;
                    double d2 = dx * dx + dy * dy;
                    if (d2 < minDistSq) minDistSq = d2;
                    double w = 1.0 / (d2 + 0.0012);
                    num += w * rssi;
                    den += w;
                }
                if (den <= 0.0 || minDistSq > 0.25) {
                    pixels[gy * GRID_W + gx] = Color.TRANSPARENT;
                } else {
                    float estRssi = (float) (num / den);
                    float alphaScale = (float) Math.max(0.25, Math.min(1.0, 1.0 - Math.sqrt(minDistSq) * 1.4));
                    pixels[gy * GRID_W + gx] = rssiToHeatmapColor(estRssi, Math.round(165 * alphaScale));
                }
            }
        }
        return Bitmap.createBitmap(pixels, GRID_W, GRID_H, Bitmap.Config.ARGB_8888);
    }

    private int rssiToHeatmapColor(float rssi, int alpha) {
        float t = Math.max(0f, Math.min(1f, (rssi + 90f) / 50f)); // -90 -> 0, -40 -> 1
        int r, g, b;
        if (t < 0.33f) {
            float k = t / 0.33f;
            r = Math.round(239 * (1 - k) + 245 * k);
            g = Math.round(68 * (1 - k) + 158 * k);
            b = Math.round(68 * (1 - k) + 11 * k);
        } else if (t < 0.66f) {
            float k = (t - 0.33f) / 0.33f;
            r = Math.round(245 * (1 - k) + 16 * k);
            g = Math.round(158 * (1 - k) + 185 * k);
            b = Math.round(11 * (1 - k) + 129 * k);
        } else {
            float k = (t - 0.66f) / 0.34f;
            r = Math.round(16 * (1 - k) + 6 * k);
            g = Math.round(185 * (1 - k) + 182 * k);
            b = Math.round(129 * (1 - k) + 212 * k);
        }
        return Color.argb(alpha, r, g, b);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d = getResources().getDisplayMetrics().density;

        if (contentRect.isEmpty()) computeContentRect((int) w, (int) h);

        canvas.drawRoundRect(0, 0, w, h, 8 * d, 8 * d, bgPaint);

        canvas.save();
        canvas.concat(viewMatrix);

        if (floorplanBitmap != null && !floorplanBitmap.isRecycled()) {
            canvas.drawBitmap(floorplanBitmap, null, contentRect, bmpPaint);
        } else {
            for (int i = 1; i < 8; i++) {
                float gx = contentRect.left + contentRect.width() * i / 8f;
                canvas.drawLine(gx, contentRect.top, gx, contentRect.bottom, gridPaint);
            }
            for (int i = 1; i < 6; i++) {
                float gy = contentRect.top + contentRect.height() * i / 6f;
                canvas.drawLine(contentRect.left, gy, contentRect.right, gy, gridPaint);
            }
        }

        Bitmap idw = cachedIdwBitmap;
        if (idw != null && !idw.isRecycled()) {
            canvas.drawBitmap(idw, null, contentRect, bmpPaint);
        }

        synchronized (samples) {
            for (Models.HeatmapSample s : samples) {
                float cx = contentRect.left + s.normX * contentRect.width();
                float cy = contentRect.top + s.normY * contentRect.height();
                int rssi = s.rssiForTarget(targetBssid);
                dotPaint.setColor(rssi > -99 ? RFMath.wifiRssiColor(rssi) : 0xFF64748B);
                float r = 5.5f * d / Math.max(1f, (float) Math.sqrt(currentScale));
                canvas.drawCircle(cx, cy, r, dotPaint);
                canvas.drawCircle(cx, cy, r, dotStroke);
                textPaint.setTextAlign(Paint.Align.CENTER);
                textPaint.setTextSize(9f * d / Math.max(1f, (float) Math.sqrt(currentScale)));
                canvas.drawText(rssi > -99 ? String.valueOf(rssi) : "--", cx, cy - r - 2 * d, textPaint);
            }
        }

        canvas.restore();

        // Top-left overlay info (screen space)
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(10f * d);
        textPaint.setColor(0xFFE2E8F0);
        int cnt = getSampleCount();
        String hdr = cnt == 0
                ? "轻触打点 · 双指缩放"
                : String.format(Locale.US, "%s · %d点 · %.1fx", targetLabel, cnt, currentScale);
        canvas.drawText(hdr, 10 * d, 16 * d, textPaint);
    }

    // Local persistence

    private void persistSamplesAsync() {
        final List<Models.HeatmapSample> snapshot;
        synchronized (samples) {
            snapshot = new ArrayList<>(samples);
        }
        idwExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONArray arr = new JSONArray();
                    for (Models.HeatmapSample s : snapshot) {
                        JSONObject o = new JSONObject();
                        o.put("x", s.normX);
                        o.put("y", s.normY);
                        o.put("rssi", s.rssiDbm);
                        o.put("ssid", s.ssid);
                        o.put("bssid", s.bssid);
                        o.put("ch", s.channel);
                        JSONObject all = new JSONObject();
                        for (Map.Entry<String, Integer> e : s.allApRssi.entrySet()) {
                            all.put(e.getKey(), e.getValue());
                        }
                        o.put("allApRssi", all);
                        arr.put(o);
                    }
                    File f = new File(getContext().getFilesDir(), PERSIST_FILE);
                    try (FileOutputStream fos = new FileOutputStream(f)) {
                        fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                    }
                } catch (Throwable t) {
                    DiagLog.warn("Heatmap", "保存勘测采样点失败", t);
                }
            }
        });
    }

    private void loadPersistedSamplesAsync() {
        idwExecutor.execute(new Runnable() {
            @Override
            public void run() {
                // 1. Restore persisted floorplan if present
                try {
                    File fpFile = new File(getContext().getFilesDir(), FLOORPLAN_FILE);
                    if (fpFile.exists() && fpFile.length() > 0) {
                        BitmapFactory.Options bo = new BitmapFactory.Options();
                        bo.inJustDecodeBounds = true;
                        BitmapFactory.decodeFile(fpFile.getAbsolutePath(), bo);
                        int sample = 1;
                        while ((bo.outWidth / sample) > 2048 || (bo.outHeight / sample) > 2048) sample *= 2;
                        BitmapFactory.Options dec = new BitmapFactory.Options();
                        dec.inSampleSize = sample;
                        dec.inPreferredConfig = Bitmap.Config.RGB_565;
                        final Bitmap restored = BitmapFactory.decodeFile(fpFile.getAbsolutePath(), dec);
                        if (restored != null) {
                            post(() -> {
                                setFloorplanBitmap(restored, false);
                                rebuildIdwAsync();
                            });
                        }
                    }
                } catch (Throwable t) {
                    DiagLog.warn("Heatmap", "恢复底图缓存失败", t);
                }
                // 2. Restore persisted samples
                File f = new File(getContext().getFilesDir(), PERSIST_FILE);
                if (!f.exists()) return;
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    JSONArray arr = new JSONArray(sb.toString());
                    List<Models.HeatmapSample> loaded = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        Models.HeatmapSample s = new Models.HeatmapSample();
                        s.normX = (float) o.optDouble("x", 0.5);
                        s.normY = (float) o.optDouble("y", 0.5);
                        s.rssiDbm = o.optInt("rssi", -75);
                        s.ssid = o.optString("ssid", "");
                        s.bssid = o.optString("bssid", "");
                        s.channel = o.optInt("ch", 0);
                        JSONObject all = o.optJSONObject("allApRssi");
                        if (all != null) {
                            Iterator<String> keys = all.keys();
                            while (keys.hasNext()) {
                                String k = keys.next();
                                s.allApRssi.put(k, all.optInt(k, -100));
                            }
                        }
                        loaded.add(s);
                    }
                    if (!loaded.isEmpty()) {
                        synchronized (samples) {
                            samples.clear();
                            samples.addAll(loaded);
                            sampleVersion++;
                        }
                        rebuildIdwAsync();
                    }
                } catch (Throwable t) {
                    DiagLog.warn("Heatmap", "恢复历史勘测采样点失败", t);
                }
            }
        });
    }
}
