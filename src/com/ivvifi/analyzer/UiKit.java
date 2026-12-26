package com.ivvifi.analyzer;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight programmatic UI helpers for iVViFi's dark instrumentation aesthetic.
 * Includes in-place View reuse helpers (KvTableHelper, KpiTileHolder) to avoid removeAllViews().
 */
public final class UiKit {

    private UiKit() {}

    public static final int BG_DARK      = Color.parseColor("#0F172A");
    public static final int BG_SURFACE   = Color.parseColor("#1E293B");
    public static final int BG_ELEVATED  = Color.parseColor("#0B1120");
    public static final int BORDER_COLOR = Color.parseColor("#334155");
    public static final int TEXT_PRIMARY = Color.parseColor("#F1F5F9");
    public static final int TEXT_SUB     = Color.parseColor("#94A3B8");
    public static final int ACCENT_CYAN  = Color.parseColor("#06B6D4");
    public static final int ACCENT_GREEN = Color.parseColor("#10B981");

    public static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable roundedBg(Context ctx, int fillColor, int strokeColor, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeColor != 0) {
            gd.setStroke(dp(ctx, 1), strokeColor);
        }
        return gd;
    }

    public static LinearLayout card(Context ctx) {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setBackground(roundedBg(ctx, BG_SURFACE, BORDER_COLOR, 10));
        int p = dp(ctx, 12);
        ll.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 10);
        ll.setLayoutParams(lp);
        return ll;
    }

    public static TextView cardTitle(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(ACCENT_CYAN);
        tv.setTextSize(13f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    public static LinearLayout kvRow(Context ctx, String key, String value, int valueColor) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(ctx, 3), 0, dp(ctx, 3));

        TextView k = new TextView(ctx);
        k.setText(key);
        k.setTextColor(TEXT_SUB);
        k.setTextSize(12f);
        k.setLineSpacing(dp(ctx, 2), 1.0f);
        k.setPadding(0, 0, dp(ctx, 8), 0);
        k.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f));

        TextView v = new TextView(ctx);
        v.setText(value != null ? value : "--");
        v.setTextColor(valueColor != 0 ? valueColor : TEXT_PRIMARY);
        v.setTextSize(12f);
        v.setTypeface(Typeface.MONOSPACE);
        v.setLineSpacing(dp(ctx, 2), 1.0f);
        v.setGravity(Gravity.END);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.48f));

        row.addView(k);
        row.addView(v);
        return row;
    }

    public static LinearLayout kpiTile(Context ctx, String label, String value, int valueColor) {
        return new KpiTileHolder(ctx, label, value, valueColor).root;
    }

    /**
     * Reusable KPI tile that supports in-place setText/setTextColor without rebuilding views.
     */
    public static final class KpiTileHolder {
        public final LinearLayout root;
        public final TextView labelView;
        public final TextView valueView;

        public KpiTileHolder(Context ctx, String label, String initialValue, int initialColor) {
            root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setGravity(Gravity.CENTER);
            root.setBackground(roundedBg(ctx, BG_ELEVATED, BORDER_COLOR, 8));
            int p = dp(ctx, 8);
            root.setPadding(p, p, p, p);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = dp(ctx, 3);
            lp.rightMargin = dp(ctx, 3);
            root.setLayoutParams(lp);

            labelView = new TextView(ctx);
            labelView.setText(label);
            labelView.setTextColor(TEXT_SUB);
            labelView.setTextSize(10f);
            labelView.setGravity(Gravity.CENTER);

            valueView = new TextView(ctx);
            valueView.setText(initialValue != null ? initialValue : "--");
            valueView.setTextColor(initialColor != 0 ? initialColor : TEXT_PRIMARY);
            valueView.setTextSize(14.5f);
            valueView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            valueView.setGravity(Gravity.CENTER);
            valueView.setSingleLine(true);
            valueView.setEllipsize(TextUtils.TruncateAt.END);

            root.addView(labelView);
            root.addView(valueView);
        }

        public void update(String value, int color) {
            String safe = value != null ? value : "--";
            if (!safe.contentEquals(valueView.getText())) {
                valueView.setText(safe);
            }
            int targetColor = color != 0 ? color : TEXT_PRIMARY;
            if (valueView.getCurrentTextColor() != targetColor) {
                valueView.setTextColor(targetColor);
            }
        }
    }

    /**
     * In-place reusable key-value table helper backed by Map<Key, TextView>.
     * Eliminates removeAllViews() flicker and GC churn on 2-second telemetry ticks.
     */
    public static final class KvTableHelper {
        private final Context ctx;
        private final LinearLayout container;
        private final Map<String, TextView> valueViews = new LinkedHashMap<>();
        private final Map<String, View> rowViews = new LinkedHashMap<>();

        public KvTableHelper(Context ctx, LinearLayout container) {
            this.ctx = ctx;
            this.container = container;
        }

        public void set(String key, String value, int valueColor) {
            String safe = value != null ? value : "--";
            int color = valueColor != 0 ? valueColor : TEXT_PRIMARY;
            TextView tv = valueViews.get(key);
            if (tv == null) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(ctx, 3), 0, dp(ctx, 3));

                TextView k = new TextView(ctx);
                k.setText(key);
                k.setTextColor(TEXT_SUB);
                k.setTextSize(12f);
                k.setLineSpacing(dp(ctx, 2), 1.0f);
                k.setPadding(0, 0, dp(ctx, 8), 0);
                k.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.92f));

                tv = new TextView(ctx);
                tv.setText(safe);
                tv.setTextColor(color);
                tv.setTextSize(12f);
                tv.setTypeface(Typeface.MONOSPACE);
                tv.setLineSpacing(dp(ctx, 2), 1.0f);
                tv.setGravity(Gravity.END);
                tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.48f));

                row.addView(k);
                row.addView(tv);
                container.addView(row);
                valueViews.put(key, tv);
                rowViews.put(key, row);
            } else {
                View row = rowViews.get(key);
                if (row != null && row.getVisibility() != View.VISIBLE) {
                    row.setVisibility(View.VISIBLE);
                }
                if (!safe.contentEquals(tv.getText())) {
                    tv.setText(safe);
                }
                if (tv.getCurrentTextColor() != color) {
                    tv.setTextColor(color);
                }
            }
        }

        public void setAll(Map<String, String> entries) {
            for (Map.Entry<String, View> r : rowViews.entrySet()) {
                if (entries == null || !entries.containsKey(r.getKey())) {
                    r.getValue().setVisibility(View.GONE);
                }
            }
            if (entries != null) {
                for (Map.Entry<String, String> e : entries.entrySet()) {
                    set(e.getKey(), e.getValue(), 0);
                }
            }
        }

        public void hideUnused(String... activeKeys) {
            for (Map.Entry<String, View> r : rowViews.entrySet()) {
                boolean keep = false;
                for (String k : activeKeys) {
                    if (k.equals(r.getKey())) {
                        keep = true;
                        break;
                    }
                }
                r.getValue().setVisibility(keep ? View.VISIBLE : View.GONE);
            }
            int targetIdx = 0;
            for (String k : activeKeys) {
                View v = rowViews.get(k);
                if (v == null) continue;
                int curIdx = container.indexOfChild(v);
                if (curIdx >= 0 && curIdx != targetIdx) {
                    container.removeViewAt(curIdx);
                    container.addView(v, Math.min(targetIdx, container.getChildCount()));
                }
                targetIdx++;
            }
        }
    }

    public static void showDetailDialog(Context ctx, String title, String content) {
        if (ctx == null) return;
        ScrollView sv = new ScrollView(ctx);
        TextView tv = new TextView(ctx);
        tv.setText(content != null ? content : "");
        tv.setTextColor(TEXT_PRIMARY);
        tv.setBackgroundColor(BG_DARK);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        int p = dp(ctx, 14);
        tv.setPadding(p, p, p, p);
        sv.addView(tv);

        new AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("复制", (d, w) -> {
                    try {
                        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText(title, content));
                            Toast.makeText(ctx, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
                        }
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    public static Button chipButton(Context ctx, String text, boolean active) {
        Button btn = new Button(ctx);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(11.5f);
        btn.setTextColor(active ? BG_DARK : TEXT_PRIMARY);
        btn.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        btn.setBackground(roundedBg(ctx, active ? ACCENT_CYAN : BG_ELEVATED, BORDER_COLOR, 6));
        btn.setMinHeight(0);
        btn.setMinimumHeight(0);
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(ctx, 6);
        btn.setLayoutParams(lp);
        return btn;
    }

    public static EditText darkInput(Context ctx, String hint, int inputType) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextColor(TEXT_PRIMARY);
        et.setTextSize(13f);
        et.setTypeface(Typeface.MONOSPACE);
        et.setInputType(inputType);
        et.setBackground(roundedBg(ctx, BG_ELEVATED, BORDER_COLOR, 6));
        int p = dp(ctx, 9);
        et.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 8);
        et.setLayoutParams(lp);
        return et;
    }

    public static View divider(Context ctx) {
        View v = new View(ctx);
        v.setBackgroundColor(BORDER_COLOR);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1));
        lp.topMargin = dp(ctx, 4);
        lp.bottomMargin = dp(ctx, 4);
        v.setLayoutParams(lp);
        return v;
    }

    public static View buildCrashFallbackView(final Context ctx, Throwable t) {
        ScrollView sv = new ScrollView(ctx);
        sv.setBackgroundColor(BG_DARK);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(ctx, 16);
        box.setPadding(p, dp(ctx, 36), p, p);
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        final String trace = "iVViFi 启动保护已捕获异常:\n\n" + sw.toString();
        Button copyBtn = chipButton(ctx, "复制错误堆栈", true);
        copyBtn.setOnClickListener(v -> {
            try {
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("iVViFiCrash", trace));
                    Toast.makeText(ctx, "已复制错误日志", Toast.LENGTH_SHORT).show();
                }
            } catch (Throwable ignored) {}
        });
        TextView tv = new TextView(ctx);
        tv.setText(trace);
        tv.setTextColor(0xFFF87171);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setPadding(0, dp(ctx, 10), 0, 0);
        box.addView(copyBtn);
        box.addView(tv);
        sv.addView(box);
        return sv;
    }

    public static boolean isHorizontalInteractiveAt(View view, int rawX, int rawY) {
        if (view == null || view.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        if (rawX < loc[0] || rawX > loc[0] + view.getWidth() || rawY < loc[1] || rawY > loc[1] + view.getHeight()) {
            return false;
        }
        if (view instanceof WifiHeatmapView || view instanceof TrackMapView || view instanceof HorizontalScrollView) {
            return true;
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = vg.getChildCount() - 1; i >= 0; i--) {
                if (isHorizontalInteractiveAt(vg.getChildAt(i), rawX, rawY)) return true;
            }
        }
        return false;
    }

    public static boolean isPointInside(View view, int rawX, int rawY) {
        if (view == null || view.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return rawX >= loc[0] && rawX <= loc[0] + view.getWidth()
                && rawY >= loc[1] && rawY <= loc[1] + view.getHeight();
    }

    public static void animatePageSwitch(final View outView, final View inView, int dir, int hostWidth) {
        float dist = hostWidth > 0 ? Math.min(hostWidth * 0.28f, dp(inView.getContext(), 96)) : dp(inView.getContext(), 72);
        android.view.animation.DecelerateInterpolator interp = new android.view.animation.DecelerateInterpolator();
        if (outView != null && outView != inView) {
            outView.setTag(Boolean.FALSE);
            outView.animate().cancel();
            outView.animate()
                    .translationX(-dir * dist)
                    .alpha(0f)
                    .setDuration(160L)
                    .setInterpolator(interp)
                    .withEndAction(() -> {
                        if (Boolean.FALSE.equals(outView.getTag())) {
                            outView.setVisibility(View.GONE);
                            outView.setTranslationX(0f);
                            outView.setAlpha(1f);
                        }
                    })
                    .start();
        }
        inView.setTag(Boolean.TRUE);
        inView.animate().cancel();
        inView.setVisibility(View.VISIBLE);
        inView.setTranslationX(dir * dist);
        inView.setAlpha(0f);
        inView.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(190L)
                .setInterpolator(interp)
                .start();
    }

    public static final class TabSwipeHelper {
        public interface Callback {
            int getActiveTab();
            int getTabCount();
            View getActivePageView();
            void onSwitchTab(int nextTab);
            void onCancelChildTouch(android.view.MotionEvent cancelEvent);
        }
        private boolean eligible = false, locked = false;
        private float startX, startY;
        private long downMs;

        public boolean onTouch(Context ctx, View host, android.view.MotionEvent ev, Callback cb) {
            if (host == null || ev == null || cb == null) return false;
            int act = ev.getActionMasked();
            int slop = android.view.ViewConfiguration.get(ctx).getScaledTouchSlop();
            if (act == android.view.MotionEvent.ACTION_DOWN) {
                startX = ev.getRawX(); startY = ev.getRawY(); downMs = ev.getEventTime(); locked = false;
                eligible = isPointInside(host, (int) startX, (int) startY)
                        && !isHorizontalInteractiveAt(host, (int) startX, (int) startY);
            } else if (act == android.view.MotionEvent.ACTION_POINTER_DOWN) {
                if (locked) cb.getActivePageView().animate().translationX(0f).setDuration(120L).start();
                eligible = false; locked = false;
            } else if (act == android.view.MotionEvent.ACTION_MOVE && eligible) {
                float dx = ev.getRawX() - startX, dy = ev.getRawY() - startY;
                if (!locked) {
                    if (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx)) {
                        eligible = false;
                    } else if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                        locked = true;
                        android.view.MotionEvent c = android.view.MotionEvent.obtain(ev);
                        c.setAction(android.view.MotionEvent.ACTION_CANCEL);
                        cb.onCancelChildTouch(c);
                        c.recycle();
                    }
                }
                if (locked) {
                    int tab = cb.getActiveTab();
                    boolean edge = (dx > 0 && tab == 0) || (dx < 0 && tab == cb.getTabCount() - 1);
                    cb.getActivePageView().setTranslationX(dx * (edge ? 0.12f : 0.28f));
                    return true;
                }
            } else if ((act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) && eligible) {
                boolean wasLocked = locked; eligible = false; locked = false;
                float dx = ev.getRawX() - startX;
                long dt = Math.max(1L, ev.getEventTime() - downMs);
                boolean trig = act == android.view.MotionEvent.ACTION_UP && wasLocked
                        && (Math.abs(dx) >= dp(ctx, 56) || (Math.abs(dx) >= dp(ctx, 28) && dt < 220L));
                int next = dx < 0 ? cb.getActiveTab() + 1 : cb.getActiveTab() - 1;
                if (trig && next >= 0 && next < cb.getTabCount()) {
                    cb.onSwitchTab(next);
                    return true;
                }
                if (wasLocked) {
                    cb.getActivePageView().animate().translationX(0f).setDuration(140L).start();
                    return true;
                }
            }
            return false;
        }
    }

    public static final class CardOrderHelper {
        private static final String PREFS = "ivvifi_card_order";
        private final Context ctx;
        private final String pageKey;
        private final LinearLayout container;
        private final java.util.List<String> defaultIds = new java.util.ArrayList<>();
        private final java.util.List<String> currentIds = new java.util.ArrayList<>();
        private final java.util.Map<String, View> viewMap = new java.util.LinkedHashMap<>();
        private final java.util.Map<String, String> titleMap = new java.util.LinkedHashMap<>();
        private Runnable onOrderChanged;

        public CardOrderHelper(Context ctx, String pageKey, LinearLayout container) {
            this.ctx = ctx;
            this.pageKey = pageKey;
            this.container = container;
        }

        public void register(final String id, final String title, View cardView) {
            defaultIds.add(id);
            currentIds.add(id);
            viewMap.put(id, cardView);
            titleMap.put(id, title);
            cardView.setLongClickable(true);
            cardView.setOnLongClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                showMoveDialog(id, title);
                return true;
            });
        }

        public void setOnOrderChanged(Runnable onOrderChanged) {
            this.onOrderChanged = onOrderChanged;
        }

        public void applySavedOrder() {
            if (defaultIds.size() < 2) return;
            String saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(pageKey, "");
            if (saved != null && !saved.isEmpty()) {
                java.util.List<String> parsed = new java.util.ArrayList<>();
                for (String part : saved.split(",")) {
                    if (viewMap.containsKey(part) && !parsed.contains(part)) parsed.add(part);
                }
                for (String id : defaultIds) {
                    if (!parsed.contains(id)) parsed.add(id);
                }
                currentIds.clear();
                currentIds.addAll(parsed);
            }
            applyLayout();
        }

        private void applyLayout() {
            for (String id : currentIds) {
                View v = viewMap.get(id);
                if (v != null && v.getParent() == container) container.removeView(v);
            }
            for (String id : currentIds) {
                View v = viewMap.get(id);
                if (v != null) container.addView(v);
            }
        }

        private void saveOrder() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < currentIds.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(currentIds.get(i));
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(pageKey, sb.toString()).apply();
        }

        private void showMoveDialog(final String id, String title) {
            final int idx = currentIds.indexOf(id);
            if (idx < 0 || currentIds.size() < 2) return;
            final java.util.List<String> opts = new java.util.ArrayList<>();
            if (idx > 0) opts.add("上移一位");
            if (idx < currentIds.size() - 1) opts.add("下移一位");
            if (idx > 0) opts.add("置顶");
            if (idx < currentIds.size() - 1) opts.add("置底");
            opts.add("恢复默认顺序");
            new android.app.AlertDialog.Builder(ctx)
                    .setTitle("调整位置 · " + title)
                    .setItems(opts.toArray(new String[0]), (d, which) -> {
                        String act = opts.get(which);
                        if ("上移一位".equals(act) && idx > 0) {
                            java.util.Collections.swap(currentIds, idx, idx - 1);
                        } else if ("下移一位".equals(act) && idx < currentIds.size() - 1) {
                            java.util.Collections.swap(currentIds, idx, idx + 1);
                        } else if ("置顶".equals(act)) {
                            currentIds.remove(idx);
                            currentIds.add(0, id);
                        } else if ("置底".equals(act)) {
                            currentIds.remove(idx);
                            currentIds.add(id);
                        } else if ("恢复默认顺序".equals(act)) {
                            currentIds.clear();
                            currentIds.addAll(defaultIds);
                        }
                        applyLayout();
                        saveOrder();
                        if (onOrderChanged != null) {
                            container.post(onOrderChanged);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        }
    }

    /**
     * Viewport-windowed virtual list helper for fixed-height lists nested inside a ScrollView.
     */
    public static final class VirtualListHelper<T, H> {
        public static final int DEFAULT_OVERSCAN = 4;

        public interface Adapter<T, H> {
            H createHolder(ViewGroup parent);
            View getRootView(H holder);
            void bindHolder(H holder, T item, int position);
            void unbindHolder(H holder);
        }

        private final Context ctx;
        private final LinearLayout container;
        private int rowHeightPx;
        private boolean wrapRowHeight = false;
        private final int overscan;
        private final Adapter<T, H> adapter;
        private final View topSpacer;
        private final View bottomSpacer;
        private final java.util.List<H> pool = new java.util.ArrayList<>();

        private ScrollView scrollView;
        private java.util.List<T> items = java.util.Collections.emptyList();
        private int lastStart = -1;
        private int lastEnd = -1;
        private int lastCount = -1;
        private int topSpacerH = -1;
        private int bottomSpacerH = -1;

        public VirtualListHelper(Context ctx, LinearLayout container, int rowHeightPx, Adapter<T, H> adapter) {
            this(ctx, container, rowHeightPx, DEFAULT_OVERSCAN, adapter);
        }

        public VirtualListHelper(Context ctx, LinearLayout container, int rowHeightPx, int overscan, Adapter<T, H> adapter) {
            this.ctx = ctx;
            this.container = container;
            this.rowHeightPx = Math.max(1, rowHeightPx);
            this.overscan = Math.max(0, overscan);
            this.adapter = adapter;

            this.topSpacer = new View(ctx);
            this.topSpacer.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
            this.bottomSpacer = new View(ctx);
            this.bottomSpacer.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
            this.container.addView(this.topSpacer);
            this.container.addView(this.bottomSpacer);
        }

        public void attachScrollView(ScrollView sv) {
            this.scrollView = sv;
            if (sv != null) {
                sv.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> updateWindow(false));
                syncViewportAsync();
            }
        }

        public void setItems(java.util.List<T> next) {
            this.items = (next != null) ? next : java.util.Collections.emptyList();
            updateWindow(true);
        }

        public void syncViewport() {
            updateWindow(false);
        }

        public void syncViewportAsync() {
            container.post(() -> updateWindow(false));
        }

        public void reconfigure(int nextRowHeightPx, boolean wrapHeight) {
            this.rowHeightPx = Math.max(1, nextRowHeightPx);
            this.wrapRowHeight = wrapHeight;
            for (int i = 0; i < pool.size(); i++) {
                H h = pool.get(i);
                adapter.unbindHolder(h);
                View rv = adapter.getRootView(h);
                container.removeView(rv);
            }
            pool.clear();
            lastStart = -1;
            lastEnd = -1;
            lastCount = -1;
            setSpacerHeight(topSpacer, true, 0);
            setSpacerHeight(bottomSpacer, false, 0);
            updateWindow(true);
        }

        public static int[] computeWindow(
                int itemCount, int rowHeightPx, int scrollY, int viewportH, int containerTop, int overscan) {
            if (itemCount <= 0 || rowHeightPx <= 0) {
                return new int[]{0, 0};
            }
            int effViewport = Math.max(rowHeightPx, viewportH);
            int visTop = scrollY - containerTop;
            int visBottom = visTop + effViewport;
            int firstVisible = (int) Math.floor((double) visTop / rowHeightPx);
            int lastVisible = (int) Math.ceil((double) visBottom / rowHeightPx);
            if (firstVisible < 0) firstVisible = 0;
            else if (firstVisible > itemCount) firstVisible = itemCount;
            if (lastVisible < 0) lastVisible = 0;
            else if (lastVisible > itemCount) lastVisible = itemCount;
            int start = Math.max(0, firstVisible - overscan);
            int end = Math.min(itemCount, Math.max(start, lastVisible + overscan));
            return new int[]{start, end};
        }

        private int computeContainerTopInScroll() {
            if (scrollView == null) return 0;
            int top = 0;
            View v = container;
            while (v != null && v != scrollView) {
                top += v.getTop();
                android.view.ViewParent parent = v.getParent();
                v = (parent instanceof View) ? (View) parent : null;
            }
            return (v == scrollView) ? top : 0;
        }

        private void setSpacerHeight(View spacer, boolean isTop, int h) {
            int cur = isTop ? topSpacerH : bottomSpacerH;
            if (cur == h) return;
            if (isTop) topSpacerH = h;
            else bottomSpacerH = h;
            ViewGroup.LayoutParams lp = spacer.getLayoutParams();
            if (lp == null) {
                lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h);
            } else {
                lp.height = h;
            }
            spacer.setLayoutParams(lp);
        }

        private void updateWindow(boolean forceRebind) {
            int n = items.size();
            if (n == 0) {
                if (!forceRebind && lastCount == 0 && lastStart == 0 && lastEnd == 0) return;
                setSpacerHeight(topSpacer, true, 0);
                setSpacerHeight(bottomSpacer, false, 0);
                for (int i = 0; i < pool.size(); i++) {
                    H h = pool.get(i);
                    adapter.unbindHolder(h);
                    View rv = adapter.getRootView(h);
                    if (rv.getVisibility() != View.GONE) rv.setVisibility(View.GONE);
                }
                lastStart = 0;
                lastEnd = 0;
                lastCount = 0;
                return;
            }

            int scrollY = scrollView != null ? scrollView.getScrollY() : 0;
            int viewportH = (scrollView != null && scrollView.getHeight() > 0)
                    ? scrollView.getHeight()
                    : ctx.getResources().getDisplayMetrics().heightPixels;
            int containerTop = computeContainerTopInScroll();
            int[] win = computeWindow(n, rowHeightPx, scrollY, viewportH, containerTop, overscan);
            int start = win[0];
            int end = win[1];

            if (!forceRebind && start == lastStart && end == lastEnd && n == lastCount) {
                return;
            }

            setSpacerHeight(topSpacer, true, start * rowHeightPx);
            setSpacerHeight(bottomSpacer, false, Math.max(0, (n - end) * rowHeightPx));

            int needed = end - start;
            while (pool.size() < needed) {
                H h = adapter.createHolder(container);
                View rv = adapter.getRootView(h);
                rv.setMinimumHeight(wrapRowHeight ? 0 : rowHeightPx);
                rv.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        wrapRowHeight ? ViewGroup.LayoutParams.WRAP_CONTENT : rowHeightPx));
                pool.add(h);
                container.addView(rv, Math.max(1, container.getChildCount() - 1));
            }
            for (int i = 0; i < needed; i++) {
                H h = pool.get(i);
                View rv = adapter.getRootView(h);
                if (rv.getVisibility() != View.VISIBLE) rv.setVisibility(View.VISIBLE);
                adapter.bindHolder(h, items.get(start + i), start + i);
            }
            for (int i = needed; i < pool.size(); i++) {
                H h = pool.get(i);
                adapter.unbindHolder(h);
                View rv = adapter.getRootView(h);
                if (rv.getVisibility() != View.GONE) rv.setVisibility(View.GONE);
            }

            lastStart = start;
            lastEnd = end;
            lastCount = n;
        }
    }
}
