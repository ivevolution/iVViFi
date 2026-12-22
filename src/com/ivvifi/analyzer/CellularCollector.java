package com.ivvifi.analyzer;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.os.Looper;
import android.telephony.CellIdentityCdma;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoCdma;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.CellSignalStrengthGsm;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.CellSignalStrengthWcdma;
import android.telephony.PhoneStateListener;
import android.telephony.ServiceState;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

/**
 * Collects 5G NR / 4G LTE / 3G / 2G cellular engineering parameters.
 * All API 28+/29+/30+/31+ calls are isolated into static helper classes,
 * and every system callback is guarded against null / OEM exceptions.
 */
public class CellularCollector {

    private final Context ctx;
    private final TelephonyManager defaultTm;
    private int selectedSubId = SubscriptionManager.INVALID_SUBSCRIPTION_ID;

    private volatile String latestOverrideNetType = "";
    private volatile List<CellInfo> freshCellInfos = null;
    private volatile long freshCellInfoTimeMs = 0L;

    private Object activeDisplayListener = null;
    private TelephonyManager listenerTm = null;

    public CellularCollector(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.defaultTm = (TelephonyManager) this.ctx.getSystemService(Context.TELEPHONY_SERVICE);
    }

    public void setSelectedSubId(int subId, Executor executor) {
        if (this.selectedSubId != subId) {
            this.selectedSubId = subId;
            this.freshCellInfos = null;
            this.latestOverrideNetType = "";
            unregisterListeners();
            if (executor != null) {
                registerListeners(executor);
            }
        }
    }

    public int getSelectedSubId() {
        return selectedSubId;
    }

    @SuppressLint("MissingPermission")
    public void registerListeners(Executor executor) {
        unregisterListeners();
        TelephonyManager tm = getActiveTm();
        if (tm == null) return;
        listenerTm = tm;
        try {
            if (Build.VERSION.SDK_INT >= 31 && executor != null) {
                activeDisplayListener = Api31DisplayHelper.register(tm, executor, new OverrideSink() {
                    @Override
                    public void onOverride(String label) {
                        latestOverrideNetType = label;
                    }
                });
            } else if (Build.VERSION.SDK_INT == 30 && Looper.myLooper() != null) {
                activeDisplayListener = Api30DisplayHelper.register(tm, new OverrideSink() {
                    @Override
                    public void onOverride(String label) {
                        latestOverrideNetType = label;
                    }
                });
            }
        } catch (SecurityException se) {
            DiagLog.log("Cellular", "注册 TelephonyDisplayInfo 缺少电话权限");
        } catch (Throwable t) {
            DiagLog.warn("Cellular", "注册 DisplayInfo 监听失败", t);
        }
    }

    public void unregisterListeners() {
        if (listenerTm == null || activeDisplayListener == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                Api31DisplayHelper.unregister(listenerTm, activeDisplayListener);
            } else if (Build.VERSION.SDK_INT == 30) {
                Api30DisplayHelper.unregister(listenerTm, activeDisplayListener);
            }
        } catch (Throwable ignored) {}
        activeDisplayListener = null;
        listenerTm = null;
    }

    @SuppressLint("MissingPermission")
    public void requestFreshCells(Executor executor) {
        if (Build.VERSION.SDK_INT < 29 || executor == null) return;
        TelephonyManager tm = getActiveTm();
        if (tm == null) return;
        try {
            Api29CellRefreshHelper.request(tm, executor, new CellRefreshSink() {
                @Override
                public void onCellInfo(List<CellInfo> list) {
                    if (list != null && !list.isEmpty()) {
                        freshCellInfos = list;
                        freshCellInfoTimeMs = System.currentTimeMillis();
                    }
                }
            });
        } catch (SecurityException ignored) {
        } catch (Throwable t) {
            DiagLog.warn("Cellular", "requestCellInfoUpdate 异常", t);
        }
    }

    @SuppressLint("MissingPermission")
    public List<SimSlotInfo> getActiveSims() {
        List<SimSlotInfo> out = new ArrayList<>();
        try {
            SubscriptionManager sm = (SubscriptionManager) ctx.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            if (sm != null) {
                List<SubscriptionInfo> list = sm.getActiveSubscriptionInfoList();
                if (list != null) {
                    for (SubscriptionInfo si : list) {
                        if (si == null) continue;
                        String carrier = si.getCarrierName() != null ? si.getCarrierName().toString() : "SIM";
                        out.add(new SimSlotInfo(si.getSubscriptionId(), si.getSimSlotIndex() + 1, carrier));
                    }
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static class SimSlotInfo {
        public final int subId;
        public final int slotNumber;
        public final String carrier;

        public SimSlotInfo(int subId, int slotNumber, String carrier) {
            this.subId = subId;
            this.slotNumber = slotNumber;
            this.carrier = carrier;
        }
    }

    private TelephonyManager getActiveTm() {
        if (defaultTm == null) return null;
        if (selectedSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            try {
                TelephonyManager subTm = defaultTm.createForSubscriptionId(selectedSubId);
                if (subTm != null) return subTm;
            } catch (Throwable ignored) {}
        }
        return defaultTm;
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    public Models.CellularSummary collect(Executor refreshExecutor) {
        Models.CellularSummary sum = new Models.CellularSummary();
        TelephonyManager tm = getActiveTm();
        if (tm == null) {
            sum.statusNote = "设备不支持蜂窝调制解调器";
            return sum;
        }

        try {
            sum.activeSimCount = getActiveSims().size();
            sum.operatorName = safeStr(tm.getNetworkOperatorName());
            sum.simOperator = safeStr(tm.getSimOperatorName());
            sum.simCountry = safeStr(tm.getSimCountryIso()).toUpperCase(Locale.US);
            String simOp = tm.getSimOperator();
            sum.simPlmn = (simOp != null && simOp.length() >= 5) ? simOp : "";
            sum.isRoaming = tm.isNetworkRoaming();
            sum.dataStateStr = mapDataState(tm.getDataState());
            sum.overrideNetTypeStr = latestOverrideNetType != null ? latestOverrideNetType : "";

            int netType = TelephonyManager.NETWORK_TYPE_UNKNOWN;
            try {
                netType = Build.VERSION.SDK_INT >= 30 ? Api30TelHelper.getDataNetworkType(tm) : tm.getNetworkType();
            } catch (Throwable ignored) {}
            sum.networkTypeStr = mapNetworkType(netType);

            try {
                ServiceState ss = tm.getServiceState();
                if (ss != null && Build.VERSION.SDK_INT >= 28) {
                    int[] bws = Api28TelHelper.getCellBandwidths(ss);
                    if (bws != null && bws.length > 0) {
                        StringBuilder sb = new StringBuilder();
                        int total = 0;
                        for (int i = 0; i < bws.length; i++) {
                            if (i > 0) sb.append(" + ");
                            sb.append(String.format(Locale.US, "%.1fM", bws[i] / 1000.0));
                            total += bws[i];
                        }
                        if (bws.length > 1) {
                            sb.append(String.format(Locale.US, " (CA总 %.1fM)", total / 1000.0));
                        }
                        sum.caBandwidths = sb.toString();
                    }
                }
            } catch (Throwable ignored) {}

            if (refreshExecutor != null) {
                requestFreshCells(refreshExecutor);
            }

            List<CellInfo> cells = null;
            if (freshCellInfos != null && (System.currentTimeMillis() - freshCellInfoTimeMs) < 10000L) {
                cells = freshCellInfos;
            }
            if (cells == null || cells.isEmpty()) {
                cells = tm.getAllCellInfo();
            }
            if (cells == null || cells.isEmpty()) {
                sum.statusNote = "未获取到小区列表（请确认已授予位置与电话权限并插入 SIM 卡）";
                return sum;
            }

            long maxCellTsMs = 0L;
            List<Models.CellData> allParsed = new ArrayList<>();
            for (CellInfo ci : cells) {
                if (ci == null) continue;
                long tsMs = extractCellTimestampMs(ci);
                if (tsMs > maxCellTsMs) maxCellTsMs = tsMs;
                Models.CellData cd = parseCellInfo(ci, sum.operatorName, sum.simPlmn);
                if (cd != null) allParsed.add(cd);
            }
            if (maxCellTsMs > 0L) {
                long ageMs = Math.max(0L, SystemClock.elapsedRealtime() - maxCellTsMs);
                sum.dataTimestampMs = System.currentTimeMillis() - ageMs;
            }

            String normSimPlmn = normalizePlmn(sum.simPlmn);
            boolean hasPlmnMatch = false;
            if (!normSimPlmn.isEmpty()) {
                for (Models.CellData cd : allParsed) {
                    if (cd.registered && normSimPlmn.equals(normalizePlmn(cd.plmn))) {
                        hasPlmnMatch = true;
                        break;
                    }
                }
            }

            List<Models.CellData> filtered = new ArrayList<>();
            for (Models.CellData cd : allParsed) {
                if (hasPlmnMatch) {
                    String cp = normalizePlmn(cd.plmn);
                    if (!cp.isEmpty() && !normSimPlmn.equals(cp)) {
                        continue;
                    }
                }
                filtered.add(cd);
            }

            List<Models.CellData> registeredNonNr = new ArrayList<>();
            List<Models.CellData> registeredNr = new ArrayList<>();
            List<Models.CellData> unregistered = new ArrayList<>();

            for (Models.CellData cd : filtered) {
                if (cd.registered) {
                    if ("5G NR".equals(cd.rat)) registeredNr.add(cd);
                    else registeredNonNr.add(cd);
                } else {
                    unregistered.add(cd);
                }
            }

            if (!registeredNonNr.isEmpty() && !registeredNr.isEmpty()) {
                sum.servingCell = registeredNonNr.get(0);
                sum.nrScgCell = registeredNr.get(0);
                if (sum.overrideNetTypeStr.isEmpty()) {
                    sum.overrideNetTypeStr = "5G NSA (EN-DC)";
                }
                for (int i = 1; i < registeredNonNr.size(); i++) unregistered.add(registeredNonNr.get(i));
                for (int i = 1; i < registeredNr.size(); i++) unregistered.add(registeredNr.get(i));
            } else if (!registeredNr.isEmpty()) {
                sum.servingCell = registeredNr.get(0);
                if (sum.overrideNetTypeStr.isEmpty()) {
                    sum.overrideNetTypeStr = "5G SA";
                }
                for (int i = 1; i < registeredNr.size(); i++) unregistered.add(registeredNr.get(i));
            } else if (!registeredNonNr.isEmpty()) {
                sum.servingCell = registeredNonNr.get(0);
                for (int i = 1; i < registeredNonNr.size(); i++) unregistered.add(registeredNonNr.get(i));
            }

            Collections.sort(unregistered, new Comparator<Models.CellData>() {
                @Override
                public int compare(Models.CellData a, Models.CellData b) {
                    int ra = validRsrpForSort(a.rsrp);
                    int rb = validRsrpForSort(b.rsrp);
                    return Integer.compare(rb, ra);
                }
            });
            sum.neighborCells = unregistered;
        } catch (SecurityException se) {
            sum.statusNote = "缺少位置或电话状态权限，无法读取基站参数";
            DiagLog.log("Cellular", "采集小区缺少权限");
        } catch (Throwable t) {
            sum.statusNote = "基站信息读取异常: " + t.getMessage();
            DiagLog.warn("Cellular", "采集小区异常", t);
        }
        return sum;
    }

    private int validRsrpForSort(int rsrp) {
        return (rsrp == Integer.MAX_VALUE || rsrp < -160 || rsrp > -20) ? -999 : rsrp;
    }

    private String normalizePlmn(String plmn) {
        if (plmn == null) return "";
        String cleaned = plmn.replace("-", "").replace(" ", "").trim();
        if (cleaned.length() < 5 || cleaned.contains("null") || cleaned.contains("--")) return "";
        return cleaned;
    }

    private Models.CellData parseCellInfo(CellInfo ci, String fallbackOp, String simPlmn) {
        if (ci instanceof CellInfoLte) {
            return parseLte((CellInfoLte) ci, fallbackOp);
        } else if (Build.VERSION.SDK_INT >= 29 && NrHelper.isNr(ci)) {
            return NrHelper.parseNr(ci, fallbackOp, simPlmn);
        } else if (ci instanceof CellInfoWcdma) {
            return parseWcdma((CellInfoWcdma) ci, fallbackOp);
        } else if (ci instanceof CellInfoGsm) {
            return parseGsm((CellInfoGsm) ci, fallbackOp);
        } else if (ci instanceof CellInfoCdma) {
            return parseCdma((CellInfoCdma) ci, fallbackOp);
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private Models.CellData parseLte(CellInfoLte ci, String fallbackOp) {
        Models.CellData d = new Models.CellData();
        d.registered = ci.isRegistered();
        d.rat = "4G LTE";
        CellIdentityLte id = ci.getCellIdentity();
        CellSignalStrengthLte ss = ci.getCellSignalStrength();

        d.operator = fallbackOp;
        String mcc = Build.VERSION.SDK_INT >= 28 ? Api28TelHelper.getLteMcc(id)
                : (id.getMcc() != Integer.MAX_VALUE ? String.valueOf(id.getMcc()) : "");
        String mnc = Build.VERSION.SDK_INT >= 28 ? Api28TelHelper.getLteMnc(id)
                : (id.getMnc() != Integer.MAX_VALUE ? String.valueOf(id.getMnc()) : "");
        if (mcc != null && !mcc.isEmpty()) d.plmn = mcc + "-" + (mnc != null ? mnc : "");

        int earfcn = id.getEarfcn();
        if (earfcn != Integer.MAX_VALUE && earfcn >= 0) {
            d.arfcn = earfcn;
            RFMath.BandFreq bf = RFMath.lteEarfcnToBandFreq(earfcn);
            d.band = bf.band;
            d.dlFreqMHz = bf.dlFreqMHz;
            d.ulFreqMHz = bf.ulFreqMHz;
            d.duplex = bf.duplex;
        }
        if (id.getPci() != Integer.MAX_VALUE) d.pci = id.getPci();
        if (id.getTac() != Integer.MAX_VALUE) d.tac = id.getTac();
        int cid = id.getCi();
        if (cid != Integer.MAX_VALUE && cid >= 0) {
            d.cellId = cid;
            d.enbId = cid >> 8;
            d.sectorId = cid & 0xFF;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            int bw = Api28TelHelper.getLteBandwidth(id);
            if (bw != Integer.MAX_VALUE) d.bandwidthKhz = bw;
        }

        d.rsrp = ss.getRsrp();
        d.rsrq = ss.getRsrq();
        d.sinr = ss.getRssnr();
        d.cqi = ss.getCqi();
        if (Build.VERSION.SDK_INT >= 29) d.rssi = Api29TelHelper.getLteRssi(ss);
        d.timingAdvance = ss.getTimingAdvance();
        d.asu = ss.getAsuLevel();
        d.level = ss.getLevel();
        return d;
    }

    private Models.CellData parseWcdma(CellInfoWcdma ci, String fallbackOp) {
        Models.CellData d = new Models.CellData();
        d.registered = ci.isRegistered();
        d.rat = "3G WCDMA";
        d.operator = fallbackOp;
        CellIdentityWcdma id = ci.getCellIdentity();
        CellSignalStrengthWcdma ss = ci.getCellSignalStrength();
        if (id.getUarfcn() != Integer.MAX_VALUE) d.arfcn = id.getUarfcn();
        if (id.getPsc() != Integer.MAX_VALUE) d.pci = id.getPsc();
        if (id.getLac() != Integer.MAX_VALUE) d.tac = id.getLac();
        if (id.getCid() != Integer.MAX_VALUE) d.cellId = id.getCid();
        d.rsrp = ss.getDbm();
        d.asu = ss.getAsuLevel();
        d.level = ss.getLevel();
        return d;
    }

    private Models.CellData parseGsm(CellInfoGsm ci, String fallbackOp) {
        Models.CellData d = new Models.CellData();
        d.registered = ci.isRegistered();
        d.rat = "2G GSM";
        d.operator = fallbackOp;
        CellIdentityGsm id = ci.getCellIdentity();
        CellSignalStrengthGsm ss = ci.getCellSignalStrength();
        if (id.getArfcn() != Integer.MAX_VALUE) d.arfcn = id.getArfcn();
        if (id.getBsic() != Integer.MAX_VALUE) d.pci = id.getBsic();
        if (id.getLac() != Integer.MAX_VALUE) d.tac = id.getLac();
        if (id.getCid() != Integer.MAX_VALUE) d.cellId = id.getCid();
        d.rsrp = ss.getDbm();
        d.timingAdvance = ss.getTimingAdvance();
        d.asu = ss.getAsuLevel();
        d.level = ss.getLevel();
        return d;
    }

    private Models.CellData parseCdma(CellInfoCdma ci, String fallbackOp) {
        Models.CellData d = new Models.CellData();
        d.registered = ci.isRegistered();
        d.rat = "CDMA";
        d.operator = fallbackOp;
        CellIdentityCdma id = ci.getCellIdentity();
        if (id.getBasestationId() != Integer.MAX_VALUE) d.cellId = id.getBasestationId();
        if (id.getNetworkId() != Integer.MAX_VALUE) d.tac = id.getNetworkId();
        d.rsrp = ci.getCellSignalStrength().getDbm();
        d.level = ci.getCellSignalStrength().getLevel();
        return d;
    }

    // API 28-31 helpers

    private interface OverrideSink {
        void onOverride(String label);
    }

    private interface CellRefreshSink {
        void onCellInfo(List<CellInfo> list);
    }

    private static final class Api28TelHelper {
        static int[] getCellBandwidths(ServiceState ss) {
            if (Build.VERSION.SDK_INT < 28 || ss == null) return null;
            try { return ss.getCellBandwidths(); } catch (Throwable t) { return null; }
        }
        static String getLteMcc(CellIdentityLte id) {
            if (Build.VERSION.SDK_INT < 28 || id == null) return "";
            try { return id.getMccString(); } catch (Throwable t) { return ""; }
        }
        static String getLteMnc(CellIdentityLte id) {
            if (Build.VERSION.SDK_INT < 28 || id == null) return "";
            try { return id.getMncString(); } catch (Throwable t) { return ""; }
        }
        static int getLteBandwidth(CellIdentityLte id) {
            if (Build.VERSION.SDK_INT < 28 || id == null) return Integer.MAX_VALUE;
            try { return id.getBandwidth(); } catch (Throwable t) { return Integer.MAX_VALUE; }
        }
    }

    private static final class Api29TelHelper {
        static int getLteRssi(CellSignalStrengthLte ss) {
            if (Build.VERSION.SDK_INT < 29 || ss == null) return Integer.MAX_VALUE;
            try { return ss.getRssi(); } catch (Throwable t) { return Integer.MAX_VALUE; }
        }
    }

    private static final class Api30TelHelper {
        @SuppressLint("MissingPermission")
        static int getDataNetworkType(TelephonyManager tm) {
            if (Build.VERSION.SDK_INT < 30 || tm == null) return TelephonyManager.NETWORK_TYPE_UNKNOWN;
            try { return tm.getDataNetworkType(); } catch (Throwable t) { return TelephonyManager.NETWORK_TYPE_UNKNOWN; }
        }
    }

    private static String mapDisplayOverride(int overrideType, int baseNetType) {
        if (Build.VERSION.SDK_INT < 30) return "";
        switch (overrideType) {
            case 3: // OVERRIDE_NETWORK_TYPE_NR_NSA
                return "5G NSA";
            case 5: // OVERRIDE_NETWORK_TYPE_NR_ADVANCED
                return "5G+ (mmWave/NR-CA)";
            case 1: // OVERRIDE_NETWORK_TYPE_LTE_CA
                return "LTE-CA (4G+)";
            case 2: // OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO
                return "LTE-A Pro (4G+)";
            default:
                if (baseNetType == 20) return "5G SA"; // NETWORK_TYPE_NR
                return "";
        }
    }

    private static final class Api31DisplayHelper {
        static Object register(TelephonyManager tm, Executor executor, final OverrideSink sink) {
            if (Build.VERSION.SDK_INT < 31) return null;
            class Cb extends TelephonyCallback implements TelephonyCallback.DisplayInfoListener {
                @Override
                public void onDisplayInfoChanged(TelephonyDisplayInfo info) {
                    try {
                        if (info == null) return;
                        sink.onOverride(mapDisplayOverride(info.getOverrideNetworkType(), info.getNetworkType()));
                    } catch (Throwable t) {
                        DiagLog.warn("Cellular", "DisplayInfoListener 回调异常", t);
                    }
                }
            }
            Cb cb = new Cb();
            tm.registerTelephonyCallback(executor, cb);
            return cb;
        }

        static void unregister(TelephonyManager tm, Object cb) {
            if (Build.VERSION.SDK_INT >= 31 && cb instanceof TelephonyCallback) {
                tm.unregisterTelephonyCallback((TelephonyCallback) cb);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static final class Api30DisplayHelper {
        static Object register(TelephonyManager tm, final OverrideSink sink) {
            if (Build.VERSION.SDK_INT < 30) return null;
            PhoneStateListener psl = new PhoneStateListener() {
                @Override
                public void onDisplayInfoChanged(TelephonyDisplayInfo info) {
                    try {
                        if (info == null) return;
                        sink.onOverride(mapDisplayOverride(info.getOverrideNetworkType(), info.getNetworkType()));
                    } catch (Throwable t) {
                        DiagLog.warn("Cellular", "PhoneStateListener 回调异常", t);
                    }
                }
            };
            tm.listen(psl, PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED);
            return psl;
        }

        static void unregister(TelephonyManager tm, Object psl) {
            if (psl instanceof PhoneStateListener) {
                tm.listen((PhoneStateListener) psl, PhoneStateListener.LISTEN_NONE);
            }
        }
    }

    private static final class Api29CellRefreshHelper {
        @SuppressLint("MissingPermission")
        static void request(TelephonyManager tm, Executor executor, final CellRefreshSink sink) {
            if (Build.VERSION.SDK_INT < 29) return;
            tm.requestCellInfoUpdate(executor, new TelephonyManager.CellInfoCallback() {
                @Override
                public void onCellInfo(List<CellInfo> cellInfo) {
                    try {
                        sink.onCellInfo(cellInfo);
                    } catch (Throwable t) {
                        DiagLog.warn("Cellular", "CellInfoCallback 异常", t);
                    }
                }
            });
        }
    }

    private static final class NrHelper {
        static boolean isNr(CellInfo ci) {
            return Build.VERSION.SDK_INT >= 29 && (ci instanceof CellInfoNr);
        }

        static Models.CellData parseNr(CellInfo ci, String fallbackOp, String simPlmn) {
            if (Build.VERSION.SDK_INT < 29 || !(ci instanceof CellInfoNr)) return null;
            CellInfoNr nr = (CellInfoNr) ci;
            Models.CellData d = new Models.CellData();
            d.registered = nr.isRegistered();
            d.rat = "5G NR";
            d.operator = fallbackOp;
            CellIdentityNr id = (CellIdentityNr) nr.getCellIdentity();
            CellSignalStrengthNr ss = (CellSignalStrengthNr) nr.getCellSignalStrength();

            String mcc = id.getMccString();
            String mnc = id.getMncString();
            String plmnForBand = simPlmn;
            if (mcc != null && !mcc.isEmpty()) {
                d.plmn = mcc + "-" + (mnc != null ? mnc : "");
                plmnForBand = mcc + (mnc != null ? mnc : "");
            }

            int nrarfcn = id.getNrarfcn();
            double dlFreq = 0;
            if (nrarfcn != Integer.MAX_VALUE && nrarfcn >= 0) {
                d.arfcn = nrarfcn;
                dlFreq = RFMath.nrArfcnToFreqMHz(nrarfcn);
            }

            RFMath.BandFreq bf = null;
            if (Build.VERSION.SDK_INT >= 30) {
                int[] bands = Api30NrBandHelper.getBands(id);
                if (bands != null && bands.length > 0 && bands[0] > 0) {
                    bf = RFMath.nrBandNumberToBandFreq(bands[0], dlFreq);
                }
            }
            if (bf == null && d.arfcn >= 0) {
                bf = RFMath.nrArfcnToBandFreq(d.arfcn, plmnForBand);
            }
            if (bf != null) {
                d.band = bf.band;
                d.dlFreqMHz = bf.dlFreqMHz;
                d.ulFreqMHz = bf.ulFreqMHz;
                d.duplex = bf.duplex;
            }

            if (id.getPci() != Integer.MAX_VALUE) d.pci = id.getPci();
            if (id.getTac() != Integer.MAX_VALUE) d.tac = id.getTac();
            long nci = id.getNci();
            if (nci != Long.MAX_VALUE && nci >= 0) d.cellId = nci;

            d.rsrp = ss.getSsRsrp();
            d.rsrq = ss.getSsRsrq();
            d.sinr = ss.getSsSinr();
            d.csiRsrp = ss.getCsiRsrp();
            d.csiSinr = ss.getCsiSinr();
            d.asu = ss.getAsuLevel();
            d.level = ss.getLevel();
            return d;
        }
    }

    @SuppressWarnings("deprecation")
    private static long extractCellTimestampMs(CellInfo ci) {
        if (ci == null) return 0L;
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                return Api30CellTimeHelper.getTimestampMillis(ci);
            }
            long ns = ci.getTimeStamp();
            return ns > 0L ? (ns / 1_000_000L) : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static final class Api30CellTimeHelper {
        static long getTimestampMillis(CellInfo ci) {
            if (Build.VERSION.SDK_INT < 30 || ci == null) return 0L;
            try {
                return ci.getTimestampMillis();
            } catch (Throwable t) {
                return 0L;
            }
        }
    }

    private static final class Api30NrBandHelper {
        static int[] getBands(CellIdentityNr id) {
            if (Build.VERSION.SDK_INT < 30 || id == null) return null;
            try {
                return id.getBands();
            } catch (Throwable t) {
                return null;
            }
        }
    }

    private String safeStr(String s) {
        return (s == null || s.trim().isEmpty()) ? "--" : s.trim();
    }

    private String mapDataState(int state) {
        switch (state) {
            case TelephonyManager.DATA_CONNECTED: return "已连接";
            case TelephonyManager.DATA_CONNECTING: return "连接中";
            case TelephonyManager.DATA_SUSPENDED: return "已挂起";
            default: return "未连接";
        }
    }

    private String mapNetworkType(int type) {
        switch (type) {
            case 20: return "5G NR";
            case TelephonyManager.NETWORK_TYPE_LTE: return "4G LTE";
            case TelephonyManager.NETWORK_TYPE_HSPAP: return "3G HSPA+";
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA: return "3G HSPA";
            case TelephonyManager.NETWORK_TYPE_UMTS: return "3G WCDMA";
            case TelephonyManager.NETWORK_TYPE_EDGE: return "2G EDGE";
            case TelephonyManager.NETWORK_TYPE_GPRS: return "2G GPRS";
            case TelephonyManager.NETWORK_TYPE_GSM: return "2G GSM";
            case TelephonyManager.NETWORK_TYPE_CDMA:
            case TelephonyManager.NETWORK_TYPE_1xRTT: return "2G CDMA";
            case TelephonyManager.NETWORK_TYPE_EVDO_0:
            case TelephonyManager.NETWORK_TYPE_EVDO_A:
            case TelephonyManager.NETWORK_TYPE_EVDO_B: return "3G EVDO";
            default: return "未知(" + type + ")";
        }
    }
}
