package com.ivvifi.analyzer;

import android.content.Context;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Scientific RF, 3GPP (TS 36.101 / TS 38.104), IEEE 802.11, IPv4 CIDR, OUI,
 * and Geodesic (WGS-84 / GCJ-02 / BD-09 / Haversine) math utilities.
 */
public final class RFMath {

    private RFMath() {}

    public static final int COLOR_EXCELLENT = 0xFF10B981;
    public static final int COLOR_GOOD      = 0xFF06B6D4;
    public static final int COLOR_FAIR      = 0xFFF59E0B;
    public static final int COLOR_POOR      = 0xFFEF4444;
    public static final int COLOR_MUTED     = 0xFF64748B;

    // IEEE 802.11

    public static int wifiFreqToChannel(int freqMHz) {
        if (freqMHz == 2484) return 14;
        if (freqMHz >= 2412 && freqMHz <= 2472) return (freqMHz - 2407) / 5;
        if (freqMHz >= 5160 && freqMHz <= 5885) return (freqMHz - 5000) / 5;
        if (freqMHz == 5935) return 2;
        if (freqMHz >= 5955 && freqMHz <= 7115) return (freqMHz - 5950) / 5;
        return 0;
    }

    public static int wifiChannelToFreq(int channel, String band) {
        if ("2.4G".equals(band)) {
            if (channel == 14) return 2484;
            if (channel >= 1 && channel <= 13) return 2407 + channel * 5;
        } else if ("5G".equals(band)) {
            if (channel >= 32 && channel <= 177) return 5000 + channel * 5;
        } else if ("6G".equals(band)) {
            if (channel == 2) return 5935;
            if (channel >= 1 && channel <= 233) return 5950 + channel * 5;
        }
        return 0;
    }

    public static String wifiBandLabel(int freqMHz) {
        if (freqMHz >= 2400 && freqMHz < 2500) return "2.4G";
        if (freqMHz >= 5000 && freqMHz < 5925) return "5G";
        if (freqMHz >= 5925 && freqMHz <= 7125) return "6G";
        return "未知";
    }

    public static boolean is6GhzPsc(int channel) {
        return channel >= 5 && channel <= 229 && ((channel - 5) % 16 == 0);
    }

    public static boolean is5GHzDfsChannel(int channel) {
        return (channel >= 52 && channel <= 64) || (channel >= 100 && channel <= 144);
    }

    public static int wifiSignalQualityPercent(int rssiDbm) {
        if (rssiDbm <= -100) return 0;
        if (rssiDbm >= -50) return 100;
        return 2 * (rssiDbm + 100);
    }

    public static int wifiRssiColor(int rssiDbm) {
        if (rssiDbm >= -55) return COLOR_EXCELLENT;
        if (rssiDbm >= -67) return COLOR_GOOD;
        if (rssiDbm >= -78) return COLOR_FAIR;
        return COLOR_POOR;
    }

    public static String wifiRssiGrade(int rssiDbm) {
        if (rssiDbm >= -55) return "极佳";
        if (rssiDbm >= -67) return "良好";
        if (rssiDbm >= -78) return "一般";
        return "较弱";
    }

    // Wi-Fi channel rating

    public static class ChannelRating {
        public final int channel;
        public final int freqMHz;
        public final int coChannelAps;
        public final int adjChannelAps;
        public final double noiseDbm;
        public final int stars; // 1..5
        public final boolean recommended;
        public final boolean dfs;

        public ChannelRating(int ch, int freq, int co, int adj, double noiseDbm,
                             int stars, boolean rec, boolean dfs) {
            this.channel = ch;
            this.freqMHz = freq;
            this.coChannelAps = co;
            this.adjChannelAps = adj;
            this.noiseDbm = noiseDbm;
            this.stars = stars;
            this.recommended = rec;
            this.dfs = dfs;
        }
    }

    public static List<ChannelRating> evaluateChannels(List<Models.WifiApInfo> aps, String band) {
        int[] channels;
        if ("2.4G".equals(band)) {
            channels = new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13};
        } else if ("5G".equals(band)) {
            // Full UNII-1, UNII-2A (DFS), UNII-2C/2e (DFS 100-144), UNII-3
            channels = new int[]{
                36, 40, 44, 48,
                52, 56, 60, 64,
                100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144,
                149, 153, 157, 161, 165
            };
        } else {
            // Full 6GHz IEEE 802.11ax/be PSC (Preferred Scanning Channels)
            channels = new int[]{
                5, 21, 37, 53, 69, 85, 101, 117, 133, 149, 165, 181, 197, 213, 229
            };
        }

        double[] powers = new double[channels.length];
        int[] coArr = new int[channels.length];
        int[] adjArr = new int[channels.length];
        int bestIdx = 0;
        double minP = Double.MAX_VALUE;

        for (int i = 0; i < channels.length; i++) {
            int ch = channels[i];
            int candF = wifiChannelToFreq(ch, band);
            double pMw = 0.0;
            int co = 0, adj = 0;
            if (aps != null) {
                for (Models.WifiApInfo ap : aps) {
                    if (!band.equals(ap.band)) continue;
                    int apF = ap.centerFreqMHz > 0 ? ap.centerFreqMHz : ap.frequencyMHz;
                    double halfBw = Math.max(10.0, ap.channelWidthMHz / 2.0);
                    double dist = Math.abs(candF - apF);
                    double span = halfBw + 10.0;
                    if (dist < span) {
                        double w = 1.0 - (dist / span);
                        pMw += Math.pow(10.0, ap.rssiDbm / 10.0) * w;
                        if (dist <= 2.5) co++;
                        else adj++;
                    }
                }
            }
            powers[i] = pMw;
            coArr[i] = co;
            adjArr[i] = adj;

            boolean preferredCandidate;
            if ("2.4G".equals(band)) {
                preferredCandidate = (ch == 1 || ch == 6 || ch == 11);
            } else if ("5G".equals(band)) {
                preferredCandidate = !is5GHzDfsChannel(ch);
            } else {
                preferredCandidate = true;
            }
            if (preferredCandidate && pMw < minP) {
                minP = pMw;
                bestIdx = i;
            }
        }

        List<ChannelRating> out = new ArrayList<>(channels.length);
        for (int i = 0; i < channels.length; i++) {
            double dbm = powers[i] > 1e-12 ? (10.0 * Math.log10(powers[i])) : -110.0;
            int stars;
            if (dbm <= -95) stars = 5;
            else if (dbm <= -82) stars = 4;
            else if (dbm <= -70) stars = 3;
            else if (dbm <= -58) stars = 2;
            else stars = 1;
            boolean dfs = "5G".equals(band) && is5GHzDfsChannel(channels[i]);
            out.add(new ChannelRating(channels[i], wifiChannelToFreq(channels[i], band),
                    coArr[i], adjArr[i], dbm, stars, i == bestIdx, dfs));
        }
        return out;
    }

    // Offline OUI lookup

    private static final class OuiTable {
        final byte[] strPool;
        final int[] vendorOffsets;
        final int[] keys;
        final char[] idxs;

        OuiTable(byte[] strPool, int[] vendorOffsets, int[] keys, char[] idxs) {
            this.strPool = strPool;
            this.vendorOffsets = vendorOffsets;
            this.keys = keys;
            this.idxs = idxs;
        }
    }

    private static final Object OUI_LOCK = new Object();
    private static volatile boolean ouiAssetsLoaded = false;
    private static volatile OuiTable ouiTable = null;

    private static int readVarint(byte[] data, int[] pos) {
        int res = 0, shift = 0;
        while (pos[0] < data.length) {
            int b = data[pos[0]++] & 0xFF;
            res |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        return res;
    }

    public static void initOuiAssets(Context ctx) {
        if (ouiAssetsLoaded || ctx == null) return;
        synchronized (OUI_LOCK) {
            if (ouiAssetsLoaded) return;
            try (InputStream is = ctx.getAssets().open("oui.bin")) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(450000);
                byte[] tmp = new byte[8192];
                int n;
                while ((n = is.read(tmp)) != -1) baos.write(tmp, 0, n);
                byte[] data = baos.toByteArray();
                int[] pos = new int[]{0};
                int vCount = readVarint(data, pos);
                int poolStart = pos[0];
                int[] vendorOffsets = new int[vCount];
                for (int i = 0; i < vCount; i++) {
                    vendorOffsets[i] = pos[0] - poolStart;
                    while (pos[0] < data.length && data[pos[0]] != 0) pos[0]++;
                    if (pos[0] < data.length) pos[0]++;
                }
                int poolEnd = pos[0];
                byte[] strPool = Arrays.copyOfRange(data, poolStart, poolEnd);
                int eCount = readVarint(data, pos);
                int[] keys = new int[eCount];
                char[] idxs = new char[eCount];
                int prev = 0;
                for (int i = 0; i < eCount; i++) {
                    prev += readVarint(data, pos);
                    keys[i] = prev;
                }
                for (int i = 0; i < eCount; i++) {
                    idxs[i] = (char) readVarint(data, pos);
                }
                ouiTable = new OuiTable(strPool, vendorOffsets, keys, idxs);
                ouiAssetsLoaded = true;
                DiagLog.log("OUI", "已加载二进制 OUI 厂商库: " + eCount + " 条");
            } catch (Throwable t) {
                DiagLog.warn("OUI", "assets/oui.bin 加载失败", t);
                ouiAssetsLoaded = true;
            }
        }
    }

    public static int getOuiCount() {
        OuiTable t = ouiTable;
        return t != null ? t.keys.length : 0;
    }

    public static String lookupOuiVendor(String bssid) {
        if (bssid == null || bssid.length() < 8) return "";
        int val = 0, nibbles = 0;
        for (int i = 0; i < bssid.length() && nibbles < 6; i++) {
            char c = bssid.charAt(i);
            int d = (c >= '0' && c <= '9') ? (c - '0')
                    : (c >= 'A' && c <= 'F') ? (c - 'A' + 10)
                    : (c >= 'a' && c <= 'f') ? (c - 'a' + 10) : -1;
            if (d >= 0) { val = (val << 4) | d; nibbles++; }
        }
        if (nibbles < 6) return "";
        OuiTable t = ouiTable;
        if (t != null) {
            int hit = Arrays.binarySearch(t.keys, val);
            if (hit >= 0) {
                int vi = t.idxs[hit];
                if (vi < t.vendorOffsets.length) {
                    int start = t.vendorOffsets[vi];
                    int end = start;
                    byte[] pool = t.strPool;
                    while (end < pool.length && pool[end] != 0) end++;
                    return new String(pool, start, end - start, StandardCharsets.UTF_8);
                }
            }
        }
        int firstByte = (val >> 16) & 0xFF;
        if ((firstByte & 0x02) != 0 && (firstByte & 0x01) == 0) {
            return "随机/本地 MAC";
        }
        return "";
    }

    public static boolean isLocallyAdministeredMac(String bssid) {
        if (bssid == null || bssid.length() < 2) return false;
        int val = 0, nibbles = 0;
        for (int i = 0; i < bssid.length() && nibbles < 2; i++) {
            char c = bssid.charAt(i);
            int d = (c >= '0' && c <= '9') ? (c - '0')
                    : (c >= 'A' && c <= 'F') ? (c - 'A' + 10)
                    : (c >= 'a' && c <= 'f') ? (c - 'a' + 10) : -1;
            if (d >= 0) { val = (val << 4) | d; nibbles++; }
        }
        return nibbles == 2 && (val & 0x02) != 0 && (val & 0x01) == 0;
    }

    // 3GPP LTE EARFCN

    public static class BandFreq {
        public final String band;
        public final double dlFreqMHz;
        public final double ulFreqMHz;
        public final String duplex;

        public BandFreq(String band, double dl, double ul, String duplex) {
            this.band = band;
            this.dlFreqMHz = dl;
            this.ulFreqMHz = ul;
            this.duplex = duplex;
        }
    }

    // {band, fDlLow, nOffsDl, nMin, nMax, isTdd, fUlLow}
    private static final double[][] LTE_BANDS = {
        {1,  2110.0, 0,     0,     599,   0, 1920.0},
        {2,  1930.0, 600,   600,   1199,  0, 1850.0},
        {3,  1805.0, 1200,  1200,  1949,  0, 1710.0},
        {4,  2110.0, 1950,  1950,  2399,  0, 1710.0},
        {5,  869.0,  2400,  2400,  2649,  0, 824.0},
        {7,  2620.0, 2750,  2750,  3449,  0, 2500.0},
        {8,  925.0,  3450,  3450,  3799,  0, 880.0},
        {12, 729.0,  5010,  5010,  5179,  0, 699.0},
        {13, 746.0,  5180,  5180,  5279,  0, 777.0},
        {17, 734.0,  5730,  5730,  5849,  0, 704.0},
        {18, 860.0,  5850,  5850,  5999,  0, 815.0},
        {19, 875.0,  6000,  6000,  6149,  0, 830.0},
        {20, 791.0,  6150,  6150,  6449,  0, 832.0},
        {25, 1930.0, 8040,  8040,  8689,  0, 1850.0},
        {26, 859.0,  8690,  8690,  9039,  0, 814.0},
        {28, 758.0,  9210,  9210,  9659,  0, 703.0},
        {34, 2010.0, 36200, 36200, 36349, 1, 2010.0},
        {38, 2570.0, 37750, 37750, 38249, 1, 2570.0},
        {39, 1880.0, 38250, 38250, 38649, 1, 1880.0},
        {40, 2300.0, 38650, 38650, 39649, 1, 2300.0},
        {41, 2496.0, 39650, 39650, 41589, 1, 2496.0},
        {42, 3400.0, 41590, 41590, 43589, 1, 3400.0},
        {43, 3600.0, 43590, 43590, 45589, 1, 3600.0},
        {48, 3550.0, 55240, 55240, 56739, 1, 3550.0},
        {66, 2110.0, 66436, 66436, 67335, 0, 1710.0},
        {71, 617.0,  68586, 68586, 68935, 0, 663.0}
    };

    public static BandFreq lteEarfcnToBandFreq(int earfcn) {
        if (earfcn < 0) return new BandFreq("未知", 0, 0, "");
        for (double[] b : LTE_BANDS) {
            if (earfcn >= b[3] && earfcn <= b[4]) {
                double offset = 0.1 * (earfcn - b[2]);
                double dl = b[1] + offset;
                double ul = b[6] + offset;
                return new BandFreq("B" + (int) b[0], dl, ul, b[5] == 1 ? "TDD" : "FDD");
            }
        }
        return new BandFreq("未知", 0, 0, "");
    }

    // 3GPP 5G NR-ARFCN

    public static double nrArfcnToFreqMHz(int nrarfcn) {
        if (nrarfcn < 0) return 0;
        if (nrarfcn <= 599999) return nrarfcn * 0.005;
        if (nrarfcn <= 2016666) return 3000.0 + (nrarfcn - 600000) * 0.015;
        if (nrarfcn <= 3279165) return 24250.08 + (nrarfcn - 2016667) * 0.060;
        return 0;
    }

    public static BandFreq nrBandNumberToBandFreq(int bandNum, double dlFreqMHz) {
        switch (bandNum) {
            case 1:  return new BandFreq("n1", dlFreqMHz, dlFreqMHz > 0 ? dlFreqMHz - 190 : 0, "FDD");
            case 3:  return new BandFreq("n3", dlFreqMHz, dlFreqMHz > 0 ? dlFreqMHz - 95 : 0, "FDD");
            case 5:  return new BandFreq("n5", dlFreqMHz, dlFreqMHz > 0 ? dlFreqMHz - 45 : 0, "FDD");
            case 7:  return new BandFreq("n7", dlFreqMHz, dlFreqMHz > 0 ? dlFreqMHz - 120 : 0, "FDD");
            case 8:  return new BandFreq("n8", dlFreqMHz, dlFreqMHz > 0 ? dlFreqMHz - 45 : 0, "FDD");
            case 20: return new BandFreq("n20", dlFreqMHz, dlFreqMHz > 0 ? dlFreqMHz + 41 : 0, "FDD");
            case 28: return new BandFreq("n28", dlFreqMHz, dlFreqMHz > 0 ? dlFreqMHz - 55 : 0, "FDD");
            case 38: return new BandFreq("n38", dlFreqMHz, dlFreqMHz, "TDD");
            case 40: return new BandFreq("n40", dlFreqMHz, dlFreqMHz, "TDD");
            case 41: return new BandFreq("n41", dlFreqMHz, dlFreqMHz, "TDD");
            case 66: return new BandFreq("n66", dlFreqMHz, dlFreqMHz > 0 ? dlFreqMHz - 400 : 0, "FDD");
            case 71: return new BandFreq("n71", dlFreqMHz, dlFreqMHz > 0 ? dlFreqMHz + 46 : 0, "FDD");
            case 77: return new BandFreq("n77", dlFreqMHz, dlFreqMHz, "TDD");
            case 78: return new BandFreq("n78", dlFreqMHz, dlFreqMHz, "TDD");
            case 79: return new BandFreq("n79", dlFreqMHz, dlFreqMHz, "TDD");
            case 257: return new BandFreq("n257", dlFreqMHz, dlFreqMHz, "TDD");
            case 258: return new BandFreq("n258", dlFreqMHz, dlFreqMHz, "TDD");
            case 260: return new BandFreq("n260", dlFreqMHz, dlFreqMHz, "TDD");
            case 261: return new BandFreq("n261", dlFreqMHz, dlFreqMHz, "TDD");
            default: return new BandFreq("n" + bandNum, dlFreqMHz, dlFreqMHz, "");
        }
    }

    public static BandFreq nrArfcnToBandFreq(int nrarfcn) {
        return nrArfcnToBandFreq(nrarfcn, "");
    }

    /**
     * PLMN-aware 5G NR band disambiguation for overlapping bands (n78/n77, n28/n20, n1/n66).
     */
    public static BandFreq nrArfcnToBandFreq(int nrarfcn, String plmn) {
        double f = nrArfcnToFreqMHz(nrarfcn);
        if (f <= 0) return new BandFreq("未知", 0, 0, "");
        boolean isChina = plmn != null && plmn.startsWith("460");
        boolean isNorthAmerica = plmn != null && (plmn.startsWith("310") || plmn.startsWith("311") || plmn.startsWith("302"));
        boolean isEurope = plmn != null && plmn.length() >= 3 && (plmn.startsWith("2"));

        if (f >= 617 && f <= 652)     return new BandFreq("n71", f, f + 46, "FDD");
        if (f >= 758 && f <= 803) {
            if (!isChina && isEurope && f >= 791) return new BandFreq("n20", f, f + 41, "FDD");
            return new BandFreq("n28", f, f - 55, "FDD");
        }
        if (f > 803 && f <= 821)      return new BandFreq("n20", f, f + 41, "FDD");
        if (f >= 869 && f <= 894)     return new BandFreq("n5",  f, f - 45, "FDD");
        if (f >= 925 && f <= 960)     return new BandFreq("n8",  f, f - 45, "FDD");
        if (f >= 1805 && f <= 1880)   return new BandFreq("n3",  f, f - 95, "FDD");
        if (f >= 2110 && f <= 2170) {
            if (isNorthAmerica) return new BandFreq("n66", f, f - 400, "FDD");
            return new BandFreq("n1", f, f - 190, "FDD");
        }
        if (f > 2170 && f <= 2200)    return new BandFreq("n66", f, f - 400, "FDD");
        if (f >= 2300 && f <= 2400)   return new BandFreq("n40", f, f, "TDD");
        if (f >= 2496 && f <= 2690)   return new BandFreq("n41", f, f, "TDD");
        if (f >= 3300 && f <= 3800) {
            if (isNorthAmerica && f >= 3700) return new BandFreq("n77", f, f, "TDD");
            return new BandFreq("n78", f, f, "TDD");
        }
        if (f > 3800 && f <= 4200)    return new BandFreq("n77", f, f, "TDD");
        if (f >= 4400 && f <= 5000)   return new BandFreq("n79", f, f, "TDD");
        if (f >= 24250 && f <= 27500) return new BandFreq("n258", f, f, "TDD");
        if (f >= 26500 && f <= 29500) return new BandFreq("n257", f, f, "TDD");
        if (f >= 37000 && f <= 40000) return new BandFreq("n260", f, f, "TDD");
        return new BandFreq("NR", f, f, "");
    }

    /**
     * Format 36-bit 5G NCI with hexadecimal and common gNB ID / Cell ID split reference
     * (24-bit gNB + 12-bit Cell, and 22-bit gNB + 14-bit Cell).
     */
    public static String formatNrNciSplit(long nci) {
        if (nci < 0) return "--";
        long gnb24 = (nci >> 12) & 0xFFFFFFL;
        long cell12 = nci & 0xFFFL;
        long gnb22 = (nci >> 14) & 0x3FFFFFL;
        long cell14 = nci & 0x3FFFL;
        return String.format(Locale.US, "%d (0x%09X)\ngNB24:%d/C:%d | gNB22:%d/C:%d",
                nci, nci, gnb24, cell12, gnb22, cell14);
    }

    /**
     * RAT-specific Timing Advance (TA) distance estimation.
     * LTE: TA * 78.12m, GSM: TA * 554m, 5G NR: TA * 39.06m (30kHz SCS reference).
     */
    public static String formatTaDistance(String rat, int ta) {
        if (ta == Integer.MAX_VALUE || ta < 0) return "--";
        if ("4G LTE".equals(rat)) {
            return String.format(Locale.US, "%d (约%.0fm)", ta, ta * 78.12);
        } else if ("2G GSM".equals(rat)) {
            return String.format(Locale.US, "%d (约%.0fm)", ta, ta * 554.0);
        } else if ("5G NR".equals(rat)) {
            return String.format(Locale.US, "%d (约%.0fm, 30kHz SCS)", ta, ta * 39.06);
        }
        return String.valueOf(ta);
    }

    public static int rsrpColor(int rsrpDbm) {
        if (rsrpDbm == Integer.MAX_VALUE || rsrpDbm < -150 || rsrpDbm > -30) return COLOR_MUTED;
        if (rsrpDbm >= -85) return COLOR_EXCELLENT;
        if (rsrpDbm >= -100) return COLOR_GOOD;
        if (rsrpDbm >= -110) return COLOR_FAIR;
        return COLOR_POOR;
    }

    public static int sinrColor(int sinrDb) {
        if (sinrDb == Integer.MAX_VALUE || sinrDb < -30 || sinrDb > 50) return COLOR_MUTED;
        if (sinrDb >= 20) return COLOR_EXCELLENT;
        if (sinrDb >= 13) return COLOR_GOOD;
        if (sinrDb >= 0) return COLOR_FAIR;
        return COLOR_POOR;
    }

    // RF formulas

    public static double fsplDb(double distanceMeters, double freqMHz) {
        if (distanceMeters <= 0 || freqMHz <= 0) return 0;
        return 20.0 * Math.log10(distanceMeters) + 20.0 * Math.log10(freqMHz) - 27.55;
    }

    public static double fresnelRadiusM(double distanceMeters, double freqMHz) {
        if (distanceMeters <= 0 || freqMHz <= 0) return 0;
        double dKm = distanceMeters / 1000.0;
        double fGhz = freqMHz / 1000.0;
        return 17.32 * Math.sqrt(dKm / (4.0 * fGhz));
    }

    public static double dbmToMw(double dbm) {
        return Math.pow(10.0, dbm / 10.0);
    }

    public static double mwToDbm(double mw) {
        return mw <= 0 ? -200.0 : 10.0 * Math.log10(mw);
    }

    public static double dbmToVrms50(double dbm) {
        double watts = dbmToMw(dbm) / 1000.0;
        return Math.sqrt(watts * 50.0);
    }

    public static double wavelengthCm(double freqMHz) {
        return freqMHz <= 0 ? 0 : 29979.2458 / freqMHz;
    }

    // IPv4 / CIDR subnet calculator

    public static String calculateIpv4Subnet(String cidrInput) {
        try {
            String[] parts = cidrInput.trim().split("/");
            if (parts.length != 2) return "格式错误，请输入如 192.168.1.10/24";
            String[] octs = parts[0].split("\\.");
            if (octs.length != 4) return "IPv4 地址格式无效";
            long ip = 0;
            for (int i = 0; i < 4; i++) {
                int v = Integer.parseInt(octs[i]);
                if (v < 0 || v > 255) return "IPv4 八位组超出 0~255";
                ip = (ip << 8) | v;
            }
            int prefix = Integer.parseInt(parts[1]);
            if (prefix < 0 || prefix > 32) return "前缀长度需在 0~32 之间";

            long mask = prefix == 0 ? 0 : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
            long wildcard = (~mask) & 0xFFFFFFFFL;
            long network = ip & mask;
            long broadcast = network | wildcard;
            long totalAddrs = 1L << (32 - prefix);
            long usable = prefix >= 31 ? (prefix == 32 ? 1 : 2) : (totalAddrs - 2);
            long firstHost = prefix >= 31 ? network : network + 1;
            long lastHost = prefix >= 31 ? broadcast : broadcast - 1;

            return String.format(Locale.US,
                    "网络地址: %s/%d\n" +
                    "子网掩码: %s\n" +
                    "反掩码  : %s\n" +
                    "广播地址: %s\n" +
                    "可用范围: %s ~ %s\n" +
                    "可用主机: %d (总计 %d)",
                    longToIp(network), prefix,
                    longToIp(mask),
                    longToIp(wildcard),
                    longToIp(broadcast),
                    longToIp(firstHost), longToIp(lastHost),
                    usable, totalAddrs);
        } catch (Throwable t) {
            return "解析失败: " + t.getMessage();
        }
    }

    private static String longToIp(long ip) {
        return ((ip >> 24) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "."
                + ((ip >> 8) & 0xFF) + "." + (ip & 0xFF);
    }

    // Geodesic and coordinate transforms

    private static final double EARTH_A = 6378245.0;
    private static final double EARTH_EE = 0.00669342162296594323;

    public static double[] wgs84ToGcj02(double lat, double lon) {
        if (outOfChina(lat, lon)) return new double[]{lat, lon};
        double dLat = transformLat(lon - 105.0, lat - 35.0);
        double dLon = transformLon(lon - 105.0, lat - 35.0);
        double radLat = lat / 180.0 * Math.PI;
        double magic = Math.sin(radLat);
        magic = 1 - EARTH_EE * magic * magic;
        double sqrtMagic = Math.sqrt(magic);
        dLat = (dLat * 180.0) / ((EARTH_A * (1 - EARTH_EE)) / (magic * sqrtMagic) * Math.PI);
        dLon = (dLon * 180.0) / (EARTH_A / sqrtMagic * Math.cos(radLat) * Math.PI);
        return new double[]{lat + dLat, lon + dLon};
    }

    public static double[] gcj02ToWgs84(double lat, double lon) {
        if (outOfChina(lat, lon)) return new double[]{lat, lon};
        double[] g = wgs84ToGcj02(lat, lon);
        return new double[]{lat * 2 - g[0], lon * 2 - g[1]};
    }

    public static double[] gcj02ToBd09(double lat, double lon) {
        double z = Math.sqrt(lon * lon + lat * lat) + 0.00002 * Math.sin(lat * Math.PI * 3000.0 / 180.0);
        double theta = Math.atan2(lat, lon) + 0.000003 * Math.cos(lon * Math.PI * 3000.0 / 180.0);
        return new double[]{z * Math.sin(theta) + 0.006, z * Math.cos(theta) + 0.0065};
    }

    private static boolean outOfChina(double lat, double lon) {
        return lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271;
    }

    private static double transformLat(double x, double y) {
        double ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(y * Math.PI) + 40.0 * Math.sin(y / 3.0 * Math.PI)) * 2.0 / 3.0;
        ret += (160.0 * Math.sin(y / 12.0 * Math.PI) + 320 * Math.sin(y * Math.PI / 30.0)) * 2.0 / 3.0;
        return ret;
    }

    private static double transformLon(double x, double y) {
        double ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(x * Math.PI) + 40.0 * Math.sin(x / 3.0 * Math.PI)) * 2.0 / 3.0;
        ret += (150.0 * Math.sin(x / 12.0 * Math.PI) + 300.0 * Math.sin(x / 30.0 * Math.PI)) * 2.0 / 3.0;
        return ret;
    }

    public static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double R = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * R * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    public static double initialBearingDeg(double lat1, double lon1, double lat2, double lon2) {
        double phi1 = Math.toRadians(lat1), phi2 = Math.toRadians(lat2);
        double dLon = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dLon) * Math.cos(phi2);
        double x = Math.cos(phi1) * Math.sin(phi2) - Math.sin(phi1) * Math.cos(phi2) * Math.cos(dLon);
        return (Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0;
    }

    public static String formatDms(double coord, boolean isLat) {
        char hemi = isLat ? (coord >= 0 ? 'N' : 'S') : (coord >= 0 ? 'E' : 'W');
        double abs = Math.abs(coord);
        int deg = (int) abs;
        double minFull = (abs - deg) * 60.0;
        int min = (int) minFull;
        double sec = (minFull - min) * 60.0;
        return String.format(Locale.US, "%d°%02d'%05.2f\"%c", deg, min, sec, hemi);
    }

    public static String bearingToCardinal(float bearing) {
        String[] dirs = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        int idx = Math.round(((bearing % 360) + 360) % 360 / 45.0f) % 8;
        return dirs[idx];
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + "B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.1fKB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.1fMB", mb);
        return String.format(Locale.US, "%.2fGB", mb / 1024.0);
    }

    public static String gnssCarrierBandLabel(float freqMHz) {
        if (freqMHz <= 0) return "--";
        if (Math.abs(freqMHz - 1575.42f) < 5f) return "L1/E1/B1C";
        if (Math.abs(freqMHz - 1176.45f) < 5f) return "L5/E5a/B2a";
        if (Math.abs(freqMHz - 1561.098f) < 5f) return "B1I";
        if (Math.abs(freqMHz - 1207.14f) < 5f) return "B2b/E5b";
        if (Math.abs(freqMHz - 1227.60f) < 5f) return "L2";
        if (freqMHz >= 1595f && freqMHz <= 1612f) return "G1";
        if (freqMHz >= 1240f && freqMHz <= 1255f) return "G2";
        return String.format(Locale.US, "%.0fM", freqMHz);
    }

    public static double estimateDistanceMeters(int rssiDbm, int freqMHz) {
        if (freqMHz <= 0 || rssiDbm >= 0) return 0.0;
        double exp = (27.55 - (20.0 * Math.log10(freqMHz)) + Math.abs(rssiDbm)) / 20.0;
        return Math.pow(10.0, exp);
    }
}
