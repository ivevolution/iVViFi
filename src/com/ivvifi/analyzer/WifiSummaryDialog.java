package com.ivvifi.analyzer;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * On-demand RF environment summary, quantitative channel interference advisor,
 * and live event/roaming timeline dialogs.
 */
public final class WifiSummaryDialog {

    public static final int MODE_CHANNEL = 0;
    public static final int MODE_AFFECTED = 1;
    public static final int MODE_ADVISOR = 2;
    public static final int MODE_SEC_AUDIT = 3;
    public static final int MODE_VENDOR = 4;
    public static final int MODE_MODEL = 5;
    public static final int MODE_GEN = 6;
    public static final int MODE_SECURITY = 7;

    private WifiSummaryDialog() {}

    public static final class Bucket {
        public final String label;
        public int count;
        public int maxRssi = -120;
        public long rssiSum;

        public Bucket(String label) {
            this.label = label;
        }

        public int avgRssi() {
            return count > 0 ? (int) Math.round((double) rssiSum / count) : -100;
        }
    }

    public static List<Bucket> aggregate(List<Models.WifiApInfo> aps, int mode) {
        Map<String, Bucket> map = new LinkedHashMap<>();
        if (aps != null) {
            for (Models.WifiApInfo ap : aps) {
                if (ap == null) continue;
                if (mode == MODE_AFFECTED) {
                    int[] occ = WifiIeParser.expandOccupiedChannels(ap);
                    if (occ.length == 0 && ap.channel > 0) occ = new int[] { ap.channel };
                    for (int ch : occ) {
                        String key = (ap.band != null ? ap.band : "") + " CH" + ch;
                        addToBucket(map, key, ap.rssiDbm);
                    }
                    continue;
                }
                addToBucket(map, bucketKey(ap, mode), ap.rssiDbm);
            }
        }
        List<Bucket> list = new ArrayList<>(map.values());
        Collections.sort(list, (a, b) -> {
            int c = Integer.compare(b.count, a.count);
            if (c != 0) return c;
            return Integer.compare(b.maxRssi, a.maxRssi);
        });
        return list;
    }

    private static void addToBucket(Map<String, Bucket> map, String key, int rssi) {
        Bucket b = map.get(key);
        if (b == null) {
            b = new Bucket(key);
            map.put(key, b);
        }
        b.count++;
        b.rssiSum += rssi;
        if (rssi > b.maxRssi) b.maxRssi = rssi;
    }

    private static String bucketKey(Models.WifiApInfo ap, int mode) {
        switch (mode) {
            case MODE_CHANNEL:
                return (ap.band != null ? ap.band : "") + " CH" + ap.channel;
            case MODE_SEC_AUDIT: {
                String sec = ap.security != null ? ap.security : "Open";
                if (sec.contains("WPA3") || sec.contains("OWE")) return "现代强加密 (WPA3/OWE)";
                if (sec.contains("WPA2")) return "标准加密 (WPA2)";
                if (sec.contains("WEP") || sec.contains("WPA")) return "过时风险 (WPA/WEP)";
                return "开放无加密 (Open)";
            }
            case MODE_VENDOR:
                return (ap.vendor != null && !ap.vendor.isEmpty()) ? ap.vendor : "未知厂商";
            case MODE_MODEL:
                return (ap.apModel != null && !ap.apModel.isEmpty()) ? ap.apModel : "未广播型号";
            case MODE_GEN:
                return (ap.wifiGeneration != null && !ap.wifiGeneration.isEmpty())
                        ? ap.wifiGeneration : (ap.standard != null && !ap.standard.isEmpty() ? ap.standard : "未知");
            case MODE_SECURITY:
                return (ap.security != null && !ap.security.isEmpty()) ? ap.security : "Open";
            default:
                return "--";
        }
    }

    public static void show(final Context ctx, final List<Models.WifiApInfo> aps, final Runnable onResetStats) {
        final List<Models.WifiApInfo> snapshot = aps != null ? new ArrayList<>(aps) : Collections.emptyList();
        int activeCnt = 0, staleCnt = 0, conflictCnt = 0;
        for (Models.WifiApInfo ap : snapshot) {
            if (ap.stale) staleCnt++; else activeCnt++;
            if (ap.bssColorConflict) conflictCnt++;
        }

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_DARK);
        int p = UiKit.dp(ctx, 12);
        root.setPadding(p, UiKit.dp(ctx, 8), p, UiKit.dp(ctx, 6));

        TextView statTv = new TextView(ctx);
        int scans = ApLiveStore.getSessionScanCount();
        String statLine = String.format(Locale.US, "活跃 %d · 宽限 %d · 扫描 %d 轮", activeCnt, staleCnt, scans);
        if (conflictCnt > 0) statLine += " · 着色冲突 " + conflictCnt;
        statTv.setText(statLine);
        statTv.setTextColor(UiKit.TEXT_SUB);
        statTv.setTextSize(10.5f);
        statTv.setTypeface(Typeface.MONOSPACE);
        statTv.setPadding(0, 0, 0, UiKit.dp(ctx, 8));
        root.addView(statTv);

        HorizontalScrollView tabHsv = new HorizontalScrollView(ctx);
        tabHsv.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(ctx);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(0, 0, 0, UiKit.dp(ctx, 8));
        tabHsv.addView(tabRow);
        root.addView(tabHsv);

        ScrollView sv = new ScrollView(ctx);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 330)));
        final LinearLayout listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        root.addView(sv);

        final String[] tabTitles = {"信道", "影响信道", "信道评分", "安全审计", "厂商", "型号", "世代", "加密"};
        final Button[] tabBtns = new Button[tabTitles.length];
        final int[] activeMode = {MODE_CHANNEL};
        final String[] advisorBand = {"2.4G"};

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            for (int i = 0; i < tabBtns.length; i++) {
                boolean act = (i == activeMode[0]);
                tabBtns[i].setTextColor(act ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
                tabBtns[i].setTypeface(act ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                tabBtns[i].setBackground(UiKit.roundedBg(ctx,
                        act ? UiKit.ACCENT_CYAN : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
            }
            listBox.removeAllViews();
            if (activeMode[0] == MODE_ADVISOR) {
                renderChannelAdvisor(ctx, listBox, snapshot, advisorBand, renderRef[0]);
                return;
            }
            List<Bucket> buckets = aggregate(snapshot, activeMode[0]);
            int total = snapshot.size();
            if (buckets.isEmpty()) {
                TextView empty = new TextView(ctx);
                empty.setText("暂无热点数据");
                empty.setTextColor(UiKit.TEXT_SUB);
                empty.setTextSize(12f);
                empty.setPadding(0, UiKit.dp(ctx, 12), 0, 0);
                listBox.addView(empty);
                return;
            }
            int maxCnt = buckets.get(0).count;
            for (int i = 0; i < buckets.size(); i++) {
                Bucket b = buckets.get(i);
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setBackgroundColor((i % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
                int rp = UiKit.dp(ctx, 7);
                row.setPadding(rp, UiKit.dp(ctx, 5), rp, UiKit.dp(ctx, 5));

                LinearLayout top = new LinearLayout(ctx);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                TextView lbl = new TextView(ctx);
                lbl.setText(b.label);
                lbl.setTextColor(UiKit.TEXT_PRIMARY);
                lbl.setTextSize(11.5f);
                lbl.setTypeface(Typeface.DEFAULT_BOLD);
                lbl.setSingleLine(true);
                lbl.setEllipsize(TextUtils.TruncateAt.END);
                lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                int pct = total > 0 ? (int) Math.round(b.count * 100.0 / total) : 0;
                TextView val = new TextView(ctx);
                String valText = (activeMode[0] == MODE_AFFECTED)
                        ? String.format(Locale.US, "覆盖 %d AP · 均%d / 强%d", b.count, b.avgRssi(), b.maxRssi)
                        : String.format(Locale.US, "%d (%d%%) · 均%d / 强%d", b.count, pct, b.avgRssi(), b.maxRssi);
                val.setText(valText);
                val.setTextColor(RFMath.wifiRssiColor(b.maxRssi));
                val.setTextSize(10f);
                val.setTypeface(Typeface.MONOSPACE);
                top.addView(lbl);
                top.addView(val);
                row.addView(top);

                LinearLayout barBg = new LinearLayout(ctx);
                barBg.setOrientation(LinearLayout.HORIZONTAL);
                barBg.setBackgroundColor(UiKit.BG_DARK);
                LinearLayout.LayoutParams bglp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 4));
                bglp.topMargin = UiKit.dp(ctx, 4);
                barBg.setLayoutParams(bglp);
                View fill = new View(ctx);
                fill.setBackgroundColor(activeMode[0] == MODE_SEC_AUDIT && b.label.contains("风险")
                        ? 0xFFEF4444 : UiKit.ACCENT_CYAN);
                float ratio = maxCnt > 0 ? Math.max(0.03f, (float) b.count / maxCnt) : 0f;
                fill.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, ratio));
                View rest = new View(ctx);
                rest.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, Math.max(0f, 1f - ratio)));
                barBg.addView(fill);
                barBg.addView(rest);
                row.addView(barBg);

                listBox.addView(row);
            }
        };

        for (int i = 0; i < tabTitles.length; i++) {
            final int m = i;
            Button b = UiKit.chipButton(ctx, tabTitles[i], i == 0);
            b.setOnClickListener(v -> {
                activeMode[0] = m;
                renderRef[0].run();
                sv.scrollTo(0, 0);
            });
            tabBtns[i] = b;
            tabRow.addView(b);
        }
        renderRef[0].run();

        AlertDialog.Builder dlg = new AlertDialog.Builder(ctx)
                .setTitle("环境汇总")
                .setView(root)
                .setPositiveButton("关闭", null);
        if (onResetStats != null) {
            dlg.setNeutralButton("重置统计", (d, w) -> {
                ApLiveStore.requestSessionReset();
                Toast.makeText(ctx, "已重置会话统计", Toast.LENGTH_SHORT).show();
                onResetStats.run();
            });
        }
        dlg.show();
    }

    private static void renderChannelAdvisor(Context ctx, LinearLayout listBox,
            List<Models.WifiApInfo> snapshot, String[] advisorBand, Runnable refresh) {
        LinearLayout bandRow = new LinearLayout(ctx);
        bandRow.setOrientation(LinearLayout.HORIZONTAL);
        bandRow.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        String[] bands = {"2.4G", "5G", "6G"};
        for (String bd : bands) {
            Button bb = UiKit.chipButton(ctx, bd, bd.equals(advisorBand[0]));
            bb.setOnClickListener(v -> {
                advisorBand[0] = bd;
                refresh.run();
            });
            bandRow.addView(bb);
        }
        listBox.addView(bandRow);

        List<WifiIeParser.ChannelScore> scores = WifiIeParser.scoreChannels(snapshot, advisorBand[0]);
        TextView note = new TextView(ctx);
        note.setText("按同频(CCI) + 邻频重叠(ACI) + QBSS 占用综合评分（100 分为最优）");
        note.setTextColor(UiKit.TEXT_SUB);
        note.setTextSize(10f);
        note.setPadding(0, 0, 0, UiKit.dp(ctx, 6));
        listBox.addView(note);

        int limit = Math.min(scores.size(), 15);
        for (int i = 0; i < limit; i++) {
            WifiIeParser.ChannelScore cs = scores.get(i);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundColor((i % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
            int rp = UiKit.dp(ctx, 7);
            row.setPadding(rp, UiKit.dp(ctx, 5), rp, UiKit.dp(ctx, 5));

            LinearLayout top = new LinearLayout(ctx);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            String tag = "CH " + cs.channel;
            if (cs.isDfs) tag += " [DFS]";
            if (cs.isPsc) tag += " [PSC]";
            if (i < 3 && cs.score >= 70) tag = "★ " + tag;
            TextView lbl = new TextView(ctx);
            lbl.setText(tag);
            lbl.setTextColor(i < 3 && cs.score >= 70 ? UiKit.ACCENT_GREEN : UiKit.TEXT_PRIMARY);
            lbl.setTextSize(11.5f);
            lbl.setTypeface(Typeface.DEFAULT_BOLD);
            lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            String obss = cs.obssSecCount > 0 ? (" 副叠" + cs.obssSecCount) : "";
            String meta = String.format(Locale.US, "%d分 · 同频%d%s 邻频%d%s",
                    cs.score, cs.cciCount, obss, cs.aciCount,
                    cs.avgUtilPct >= 0 ? (" · 占" + cs.avgUtilPct + "%") : "");
            TextView val = new TextView(ctx);
            val.setText(meta);
            int scColor = cs.score >= 80 ? UiKit.ACCENT_GREEN : (cs.score >= 55 ? 0xFFF59E0B : 0xFFEF4444);
            val.setTextColor(scColor);
            val.setTextSize(10f);
            val.setTypeface(Typeface.MONOSPACE);
            top.addView(lbl);
            top.addView(val);
            row.addView(top);

            LinearLayout barBg = new LinearLayout(ctx);
            barBg.setOrientation(LinearLayout.HORIZONTAL);
            barBg.setBackgroundColor(UiKit.BG_DARK);
            LinearLayout.LayoutParams bglp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 4));
            bglp.topMargin = UiKit.dp(ctx, 4);
            barBg.setLayoutParams(bglp);
            View fill = new View(ctx);
            fill.setBackgroundColor(scColor);
            float ratio = Math.max(0.03f, cs.score / 100f);
            fill.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, ratio));
            View rest = new View(ctx);
            rest.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, Math.max(0f, 1f - ratio)));
            barBg.addView(fill);
            barBg.addView(rest);
            row.addView(barBg);

            listBox.addView(row);
        }
    }

    public static void showEventTimeline(final Context ctx) {
        final List<Models.WifiEnvEvent> allEvents = ApLiveStore.getEnvEvents();
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_DARK);
        int p = UiKit.dp(ctx, 12);
        root.setPadding(p, UiKit.dp(ctx, 8), p, UiKit.dp(ctx, 6));

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout filterRow = new LinearLayout(ctx);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setPadding(0, 0, 0, UiKit.dp(ctx, 8));
        hsv.addView(filterRow);
        root.addView(hsv);

        ScrollView sv = new ScrollView(ctx);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 330)));
        final LinearLayout listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        root.addView(sv);

        final String[] filters = {"全部", "新发现", "消失", "变更", "漫游"};
        final Button[] btns = new Button[filters.length];
        final int[] activeF = {0};
        final SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.US);

        Runnable render = () -> {
            for (int i = 0; i < btns.length; i++) {
                boolean act = (i == activeF[0]);
                btns[i].setTextColor(act ? UiKit.BG_DARK : UiKit.TEXT_PRIMARY);
                btns[i].setBackground(UiKit.roundedBg(ctx,
                        act ? UiKit.ACCENT_CYAN : UiKit.BG_ELEVATED, UiKit.BORDER_COLOR, 6));
            }
            listBox.removeAllViews();
            int shown = 0;
            for (Models.WifiEnvEvent ev : allEvents) {
                if (activeF[0] == 1 && !"新发现".equals(ev.type)) continue;
                if (activeF[0] == 2 && !"消失".equals(ev.type)) continue;
                if (activeF[0] == 3 && !ev.type.contains("变更")) continue;
                if (activeF[0] == 4 && !"漫游".equals(ev.type)) continue;
                shown++;
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setBackgroundColor((shown % 2 == 0) ? 0xFF162033 : 0xFF1B273C);
                row.setPadding(UiKit.dp(ctx, 7), UiKit.dp(ctx, 5), UiKit.dp(ctx, 7), UiKit.dp(ctx, 5));

                LinearLayout top = new LinearLayout(ctx);
                top.setOrientation(LinearLayout.HORIZONTAL);
                TextView tType = new TextView(ctx);
                tType.setText("[" + ev.type + "] ");
                tType.setTextColor(eventColor(ev.type));
                tType.setTextSize(11f);
                tType.setTypeface(Typeface.DEFAULT_BOLD);

                TextView tSsid = new TextView(ctx);
                tSsid.setText((ev.ssid.isEmpty() ? "<隐藏>" : ev.ssid) + " (" + ev.bssid + ")");
                tSsid.setTextColor(UiKit.TEXT_PRIMARY);
                tSsid.setTextSize(11f);
                tSsid.setSingleLine(true);
                tSsid.setEllipsize(TextUtils.TruncateAt.END);
                tSsid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView tTime = new TextView(ctx);
                tTime.setText(sdf.format(new Date(ev.wallMs)));
                tTime.setTextColor(UiKit.TEXT_SUB);
                tTime.setTextSize(10f);
                tTime.setTypeface(Typeface.MONOSPACE);

                top.addView(tType);
                top.addView(tSsid);
                top.addView(tTime);
                row.addView(top);

                if (!ev.detail.isEmpty()) {
                    TextView tDet = new TextView(ctx);
                    tDet.setText(ev.detail);
                    tDet.setTextColor(UiKit.TEXT_SUB);
                    tDet.setTextSize(10.5f);
                    row.addView(tDet);
                }
                listBox.addView(row);
            }
            if (shown == 0) {
                TextView empty = new TextView(ctx);
                empty.setText("暂无事件记录（首轮基线扫描后自动追踪新发现、消失、信道/加密变更及漫游）");
                empty.setTextColor(UiKit.TEXT_SUB);
                empty.setTextSize(11.5f);
                empty.setPadding(0, UiKit.dp(ctx, 14), 0, UiKit.dp(ctx, 14));
                listBox.addView(empty);
            }
        };

        for (int i = 0; i < filters.length; i++) {
            final int idx = i;
            Button b = UiKit.chipButton(ctx, filters[i], i == 0);
            b.setOnClickListener(v -> {
                activeF[0] = idx;
                render.run();
            });
            btns[i] = b;
            filterRow.addView(b);
        }
        render.run();

        new AlertDialog.Builder(ctx)
                .setTitle("射频事件流 (" + allEvents.size() + ")")
                .setView(root)
                .setPositiveButton("关闭", null)
                .setNeutralButton("复制日志", (d, w) -> {
                    StringBuilder sb = new StringBuilder();
                    for (Models.WifiEnvEvent ev : allEvents) {
                        sb.append(sdf.format(new Date(ev.wallMs))).append(" [").append(ev.type).append("] ")
                          .append(ev.ssid).append(" (").append(ev.bssid).append(") ").append(ev.detail).append('\n');
                    }
                    ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("iVViFi_Events", sb.toString()));
                        Toast.makeText(ctx, "已复制事件日志", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("清空", (d, w) -> {
                    ApLiveStore.clearEnvEvents();
                    Toast.makeText(ctx, "已清空事件流", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private static int eventColor(String type) {
        if ("新发现".equals(type)) return UiKit.ACCENT_GREEN;
        if ("消失".equals(type)) return 0xFFEF4444;
        if ("漫游".equals(type)) return UiKit.ACCENT_CYAN;
        return 0xFFF59E0B;
    }
}
