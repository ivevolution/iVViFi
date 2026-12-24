package com.ivvifi.analyzer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * IEEE 802.11 Information Element (IE) decoder and PHY rate estimator.
 * Pure Java without Android framework dependencies.
 */
public final class WifiIeParser {

    private WifiIeParser() {}

    public static final class ParseState {
        public boolean has11d, has11e, has11h, has11i, has11u, has11w;
        public boolean hasHt, hasVht, hasHe, hasEht;
        public boolean hasMesh;
        public boolean htSgi20, htSgi40, vhtSgi80, vhtSgi160;
        public int htNss = 0;
        public int vhtNss = 0, vhtMaxMcs = -1;
        public int heNss = 0, heMaxMcs = -1;
        public int ehtNss = 0, ehtMaxMcs = -1;
        public int secChOffset = -1; // 0=none, 1=+1 (SCA), 3=-1 (SCB)
        public int countryMaxPower = Integer.MIN_VALUE;
        public int powerConstraintDb = Integer.MIN_VALUE;
        public int tpcTxPower = Integer.MIN_VALUE;
        public int tpeMaxPower = Integer.MIN_VALUE;
        public int capMaxPower = Integer.MIN_VALUE;
        public boolean hasRsn = false;
        public boolean hasMc = false;
        public final List<String> basicRates = new ArrayList<>();
        public final List<String> suppRates = new ArrayList<>();
        public final List<String> extSuppRates = new ArrayList<>();
        public final Set<String> groupCiphers = new LinkedHashSet<>();
        public final Set<String> pairwiseCiphers = new LinkedHashSet<>();
        public final Set<String> akmSuites = new LinkedHashSet<>();

        public void reset() {
            has11d = false; has11e = false; has11h = false; has11i = false; has11u = false; has11w = false;
            hasHt = false; hasVht = false; hasHe = false; hasEht = false;
            hasMesh = false;
            htSgi20 = false; htSgi40 = false; vhtSgi80 = false; vhtSgi160 = false;
            htNss = 0;
            vhtNss = 0; vhtMaxMcs = -1;
            heNss = 0; heMaxMcs = -1;
            ehtNss = 0; ehtMaxMcs = -1;
            secChOffset = -1;
            countryMaxPower = Integer.MIN_VALUE;
            powerConstraintDb = Integer.MIN_VALUE;
            tpcTxPower = Integer.MIN_VALUE;
            tpeMaxPower = Integer.MIN_VALUE;
            capMaxPower = Integer.MIN_VALUE;
            hasRsn = false;
            hasMc = false;
            basicRates.clear();
            suppRates.clear();
            extSuppRates.clear();
            groupCiphers.clear();
            pairwiseCiphers.clear();
            akmSuites.clear();
        }
    }

    public static String ieName(int id, int idExt) {
        switch (id) {
            case 0: return "SSID";
            case 1: return "Supported Rates";
            case 3: return "DS Parameter";
            case 5: return "TIM";
            case 7: return "Country (11d)";
            case 11: return "QBSS Load";
            case 32: return "Power Constraint";
            case 33: return "Power Capability";
            case 35: return "TPC Report";
            case 37: return "Channel Switch";
            case 42: return "ERP";
            case 45: return "HT Capabilities";
            case 48: return "RSN (Security)";
            case 50: return "Extended Rates";
            case 54: return "Mobility Domain (11r)";
            case 61: return "HT Operation";
            case 70: return "RM Enabled (11k)";
            case 71: return "Multiple BSSID";
            case 133: return "Cisco CCX";
            case 201: return "Reduced Neighbor Report";
            case 244: return "RSN Extension (RSNXE)";
            case 107: return "Interworking (11u)";
            case 114: return "Mesh ID";
            case 127: return "Extended Capabilities (11v)";
            case 191: return "VHT Capabilities";
            case 192: return "VHT Operation";
            case 195: return "Transmit Power Envelope";
            case 221: return "Vendor Specific";
            case 255:
                switch (idExt) {
                    case 35: return "HE Capabilities";
                    case 36: return "HE Operation";
                    case 38: return "MU EDCA";
                    case 39: return "Spatial Reuse";
                    case 106: return "EHT Operation";
                    case 107: return "Multi-Link (MLO)";
                    case 108: return "EHT Capabilities";
                    default: return "Extension #" + idExt;
                }
            default: return "IE #" + id;
        }
    }

    public static String computeChannelRange(int priCh, int centerCh, int widthMHz, String band) {
        if (priCh <= 0) return "--";
        if (widthMHz <= 20) return String.valueOf(priCh);
        if ("2.4G".equals(band)) {
            int start = Math.max(1, (centerCh > 0 ? centerCh : priCh) - 2);
            int end = Math.min(14, (centerCh > 0 ? centerCh : priCh) + 2);
            return start == end ? String.valueOf(start) : (start + "-" + end);
        }
        int halfSpan = (widthMHz / 20) * 2 - 2; // 40M->2, 80M->6, 160M->14, 320M->30
        int ctr = centerCh > 0 ? centerCh : priCh;
        int start = Math.max(1, ctr - halfSpan);
        int end = ctr + halfSpan;
        return start == end ? String.valueOf(start) : (start + "-" + end);
    }

    public static String formatHex(byte[] data, int maxBytes) {
        if (data == null || data.length == 0) return "";
        int n = Math.min(data.length, maxBytes);
        StringBuilder sb = new StringBuilder(n * 3);
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(' ');
            int v = data[i] & 0xFF;
            sb.append(Character.forDigit((v >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(v & 0xF, 16));
        }
        if (data.length > n) sb.append(" ...");
        return sb.toString().toUpperCase(Locale.US);
    }

    public static boolean isSupportedIe(int id, int idExt) {
        switch (id) {
            case 1: case 7: case 11: case 32: case 33: case 35: case 37:
            case 42: case 45: case 48: case 50: case 54: case 61: case 70:
            case 71: case 107: case 114: case 127: case 133: case 191:
            case 195: case 201: case 221: case 244:
                return true;
            case 255:
                return idExt == 35 || idExt == 36 || idExt == 39 || idExt == 106 || idExt == 108;
            default:
                return false;
        }
    }

    public static void parseIe(int id, int idExt, byte[] b, Models.WifiApInfo ap, ParseState st) {
        if (b == null || b.length == 0) return;
        parseIe(id, idExt, b, b.length, ap, st);
    }

    public static void parseIe(int id, int idExt, byte[] b, int len, Models.WifiApInfo ap, ParseState st) {
        if (b == null || len <= 0) return;
        if (len > b.length) len = b.length;
        switch (id) {
            case 1: // Supported Rates
                parseRates(b, len, st.suppRates, st.basicRates);
                break;
            case 50: // Extended Supported Rates
                parseRates(b, len, st.extSuppRates, st.basicRates);
                break;
            case 7: // Country
                st.has11d = true;
                parseCountry(b, len, ap, st);
                break;
            case 11: // QBSS Load
                st.has11e = true;
                if (len >= 3) {
                    int b0 = b[0] & 0xFF;
                    int b1 = b[1] & 0xFF;
                    int utilRaw = b[2] & 0xFF;
                    ap.stationCount = (b1 << 8) | b0;
                    ap.channelUtilPct = (int) Math.round(utilRaw * 100.0 / 255.0);
                }
                break;
            case 32: // Power Constraint
                st.has11h = true;
                st.powerConstraintDb = b[0] & 0xFF;
                break;
            case 33: // Power Capability
                if (len >= 2) {
                    st.capMaxPower = b[1]; // signed dBm
                }
                break;
            case 35: // TPC Report
                st.has11h = true;
                st.tpcTxPower = b[0]; // signed dBm
                break;
            case 37: // Channel Switch Announcement
                st.has11h = true;
                break;
            case 42: // ERP Information
                if ((b[0] & 0x02) != 0) ap.erpProtection = true;
                break;
            case 45: // HT Capabilities (802.11n)
                st.hasHt = true;
                parseHtCaps(b, len, st);
                break;
            case 48: // RSN (802.11i)
                st.has11i = true;
                st.hasRsn = true;
                parseRsn(b, len, ap, st);
                break;
            case 54: // Mobility Domain (802.11r)
                if (len >= 2) ap.has11r = true;
                break;
            case 61: // HT Operation
                st.hasHt = true;
                if (len >= 2) {
                    st.secChOffset = b[1] & 0x03;
                }
                break;
            case 70: // RM Enabled Capabilities (802.11k)
                ap.has11k = true;
                break;
            case 71: // Multiple BSSID
                ap.hasMultiBssid = true;
                break;
            case 107: // Interworking (802.11u)
                st.has11u = true;
                break;
            case 114: // Mesh ID
                st.hasMesh = true;
                break;
            case 127: // Extended Capabilities
                if (len >= 3 && ((b[2] & 0x08) != 0)) {
                    ap.has11v = true;
                }
                break;
            case 133: // Cisco CCX AP Name
                if (len >= 26) {
                    String ccxName = cleanAscii(b, 10, 16);
                    if (!ccxName.isEmpty() && ap.apName.isEmpty()) ap.apName = ccxName;
                    if (ap.stationCount < 0 && len >= 27) ap.stationCount = b[26] & 0xFF;
                }
                break;
            case 191: // VHT Capabilities (802.11ac)
                st.hasVht = true;
                parseVhtCaps(b, len, st);
                break;
            case 195: // Transmit Power Envelope
                if (len >= 2) {
                    // Byte 1: Local Max Tx Power for 20MHz in 0.5 dBm 2's complement
                    st.tpeMaxPower = (int) Math.round(b[1] / 2.0);
                }
                break;
            case 201: // Reduced Neighbor Report
                ap.hasRnr6g = true;
                break;
            case 221: // Vendor Specific
                parseVendorIe(b, len, ap, st);
                break;
            case 244: // RSN Extension (RSNXE)
                parseRsnx(b, len, ap);
                break;
            case 255: // Element ID Extension
                if (idExt == 35) { // HE Capabilities (802.11ax)
                    st.hasHe = true;
                    parseHeCaps(b, len, st);
                } else if (idExt == 36) { // HE Operation (802.11ax)
                    st.hasHe = true;
                    if (len >= 4) {
                        int bc = b[3] & 0xFF;
                        ap.bssColor = bc & 0x3F;
                        ap.bssColorDisabled = (bc & 0x80) != 0;
                    }
                } else if (idExt == 39) { // Spatial Reuse Parameter Set (802.11ax)
                    st.hasHe = true;
                    parseSpatialReuse(b, len, ap);
                } else if (idExt == 106) { // EHT Operation (802.11be)
                    st.hasEht = true;
                    parseEhtOp(b, len, ap);
                } else if (idExt == 108) { // EHT Capabilities (802.11be)
                    st.hasEht = true;
                    parseEhtCaps(b, len, st);
                }
                break;
            default:
                break;
        }
    }

    private static void parseRates(byte[] b, int len, List<String> dest, List<String> basic) {
        for (int i = 0; i < len; i++) {
            byte raw = b[i];
            int val = raw & 0x7F;
            boolean isBasic = (raw & 0x80) != 0;
            // Skip BSS membership selectors (121..127) and 0
            if (val == 0 || val >= 121) continue;
            String rateStr = (val % 2 == 0) ? String.valueOf(val / 2) : String.format(Locale.US, "%.1f", val / 2.0);
            if (!dest.contains(rateStr)) dest.add(rateStr);
            if (isBasic && !basic.contains(rateStr)) basic.add(rateStr);
        }
    }

    private static void parseCountry(byte[] b, int len, Models.WifiApInfo ap, ParseState st) {
        if (len >= 2) {
            char c0 = (char) (b[0] & 0xFF);
            char c1 = (char) (b[1] & 0xFF);
            if (c0 >= 'A' && c0 <= 'Z' && c1 >= 'A' && c1 <= 'Z') {
                ap.countryCode = "" + c0 + c1;
            }
        }
        int firstValidPower = Integer.MIN_VALUE;
        for (int i = 3; i + 2 < len; i += 3) {
            int firstCh = b[i] & 0xFF;
            int numCh = b[i + 1] & 0xFF;
            int maxPwr = b[i + 2]; // signed dBm
            if (firstCh >= 201) continue; // Operating extension triplet
            if (firstValidPower == Integer.MIN_VALUE) firstValidPower = maxPwr;
            int step = (ap.channel > 14) ? 4 : 1;
            int lastCh = firstCh + Math.max(0, numCh - 1) * step;
            if (ap.channel >= firstCh && ap.channel <= lastCh) {
                st.countryMaxPower = maxPwr;
                return;
            }
        }
        if (st.countryMaxPower == Integer.MIN_VALUE && firstValidPower != Integer.MIN_VALUE) {
            st.countryMaxPower = firstValidPower;
        }
    }

    private static void parseHtCaps(byte[] b, int len, ParseState st) {
        if (len < 7) return;
        int capInfo = (b[0] & 0xFF) | ((b[1] & 0xFF) << 8);
        st.htSgi20 = (capInfo & 0x0020) != 0;
        st.htSgi40 = (capInfo & 0x0040) != 0;
        int nss = 0;
        if ((b[3] & 0xFF) != 0) nss = 1;
        if ((b[4] & 0xFF) != 0) nss = 2;
        if ((b[5] & 0xFF) != 0) nss = 3;
        if ((b[6] & 0xFF) != 0) nss = 4;
        if (nss > st.htNss) st.htNss = nss;
    }

    private static void parseVhtCaps(byte[] b, int len, ParseState st) {
        if (len < 6) return;
        int capInfo = (b[0] & 0xFF) | ((b[1] & 0xFF) << 8)
                | ((b[2] & 0xFF) << 16) | ((b[3] & 0xFF) << 24);
        st.vhtSgi80 = (capInfo & 0x0020) != 0;
        st.vhtSgi160 = (capInfo & 0x0040) != 0;
        int rxMap = (b[4] & 0xFF) | ((b[5] & 0xFF) << 8);
        int nss = 0;
        int maxMcs = -1;
        for (int ss = 1; ss <= 8; ss++) {
            int code = (rxMap >> ((ss - 1) * 2)) & 0x03;
            if (code != 3) {
                nss = ss;
                int m = (code == 0) ? 7 : ((code == 1) ? 8 : 9);
                if (m > maxMcs) maxMcs = m;
            }
        }
        st.vhtNss = nss;
        st.vhtMaxMcs = maxMcs;
    }

    private static void parseHeCaps(byte[] b, int len, ParseState st) {
        // HE MAC Cap (6 bytes) + HE PHY Cap (11 bytes) = 17 bytes, then Rx HE-MCS Map <=80MHz (2 bytes)
        if (len < 19) return;
        int rxMap = (b[17] & 0xFF) | ((b[18] & 0xFF) << 8);
        int nss = 0;
        int maxMcs = -1;
        for (int ss = 1; ss <= 8; ss++) {
            int code = (rxMap >> ((ss - 1) * 2)) & 0x03;
            if (code != 3) {
                nss = ss;
                int m = (code == 0) ? 7 : ((code == 1) ? 9 : 11);
                if (m > maxMcs) maxMcs = m;
            }
        }
        st.heNss = nss;
        st.heMaxMcs = maxMcs;
    }

    private static void parseEhtCaps(byte[] b, int len, ParseState st) {
        // EHT MAC Cap (2 bytes) + EHT PHY Cap (9 bytes) = 11 bytes, then EHT-MCS Map (at least 3 bytes)
        if (len < 14) return;
        int nss = 0;
        int maxMcs = -1;
        // 3 bytes for <=80MHz (or 20MHz-only): byte 11=MCS0-9, byte 12=MCS10-11, byte 13=MCS12-13 (low nibble = Rx max NSS)
        int[] mcsForByte = {9, 11, 13};
        for (int i = 0; i < 3 && (11 + i) < len; i++) {
            int rxNss = b[11 + i] & 0x0F;
            if (rxNss > 0 && rxNss <= 8) {
                if (rxNss > nss) nss = rxNss;
                if (mcsForByte[i] > maxMcs) maxMcs = mcsForByte[i];
            }
        }
        if (nss > 0) {
            st.ehtNss = nss;
            st.ehtMaxMcs = maxMcs;
        }
    }

    private static void parseRsn(byte[] b, int len, Models.WifiApInfo ap, ParseState st) {
        if (len < 6) return;
        int pos = 2; // skip version u16
        // Group cipher (4 bytes)
        String gc = decodeCipherSuite(b, pos);
        if (!gc.isEmpty()) st.groupCiphers.add(gc);
        pos += 4;
        if (pos + 2 > len) return;

        // Pairwise cipher suites
        int pwCount = (b[pos] & 0xFF) | ((b[pos + 1] & 0xFF) << 8);
        pos += 2;
        for (int i = 0; i < pwCount && pos + 4 <= len; i++, pos += 4) {
            String pc = decodeCipherSuite(b, pos);
            if (!pc.isEmpty()) st.pairwiseCiphers.add(pc);
        }
        if (pos + 2 > len) return;

        // AKM suites
        int akmCount = (b[pos] & 0xFF) | ((b[pos + 1] & 0xFF) << 8);
        pos += 2;
        for (int i = 0; i < akmCount && pos + 4 <= len; i++, pos += 4) {
            String akm = decodeAkmSuite(b, pos);
            if (!akm.isEmpty()) st.akmSuites.add(akm);
        }
        if (pos + 2 <= len) {
            int rsnCaps = (b[pos] & 0xFF) | ((b[pos + 1] & 0xFF) << 8);
            boolean mfpr = (rsnCaps & 0x0040) != 0;
            boolean mfpc = (rsnCaps & 0x0080) != 0;
            if (mfpr) {
                st.has11w = true;
                ap.pmfStatus = "强制";
            } else if (mfpc) {
                st.has11w = true;
                ap.pmfStatus = "可选";
            } else {
                ap.pmfStatus = "关闭";
            }
        }
    }

    private static void parseVendorIe(byte[] b, int len, Models.WifiApInfo ap, ParseState st) {
        if (len < 4) return;
        int o0 = b[0] & 0xFF, o1 = b[1] & 0xFF, o2 = b[2] & 0xFF, type = b[3] & 0xFF;

        // Microsoft OUI 00:50:F2
        if (o0 == 0x00 && o1 == 0x50 && o2 == 0xF2) {
            if (type == 0x01 && !st.hasRsn && len >= 10) {
                // WPA1 IE: 4-byte OUI+type, 2-byte version, 4-byte multicast cipher, ...
                int pos = 6;
                String gc = decodeCipherSuite(b, pos);
                if (!gc.isEmpty()) st.groupCiphers.add(gc);
                pos += 4;
                if (pos + 2 <= len) {
                    int pwCount = (b[pos] & 0xFF) | ((b[pos + 1] & 0xFF) << 8);
                    pos += 2;
                    for (int i = 0; i < pwCount && pos + 4 <= len; i++, pos += 4) {
                        String pc = decodeCipherSuite(b, pos);
                        if (!pc.isEmpty()) st.pairwiseCiphers.add(pc);
                    }
                }
                if (pos + 2 <= len) {
                    int akmCount = (b[pos] & 0xFF) | ((b[pos + 1] & 0xFF) << 8);
                    pos += 2;
                    for (int i = 0; i < akmCount && pos + 4 <= len; i++, pos += 4) {
                        String akm = decodeAkmSuite(b, pos);
                        if (!akm.isEmpty()) st.akmSuites.add(akm);
                    }
                }
            } else if (type == 0x02) {
                st.has11e = true; // WMM / WME
            } else if (type == 0x04) {
                parseWpsTlvs(b, 4, len, ap);
            }
            return;
        }

        // Cisco CCX AP Name IE: 00:40:96 type 0x01
        if (o0 == 0x00 && o1 == 0x40 && o2 == 0x96 && type == 0x01 && len >= 26) {
            String name = cleanAscii(b, 10, 16);
            if (!name.isEmpty() && ap.apName.isEmpty()) ap.apName = name;
            if (ap.stationCount < 0 && len >= 27) {
                ap.stationCount = b[26] & 0xFF;
            }
            return;
        }

        // Aruba AP Name IE: 00:0B:86 type 0x01 subtype 0x03
        if (o0 == 0x00 && o1 == 0x0B && o2 == 0x86 && type == 0x01 && len >= 7) {
            if ((b[4] & 0xFF) == 0x03) {
                String name = cleanAscii(b, 6, len - 6);
                if (!name.isEmpty() && ap.apName.isEmpty()) ap.apName = name;
            }
            return;
        }

        // Ruckus AP Name IE: 00:13:92 type 0x03
        if (o0 == 0x00 && o1 == 0x13 && o2 == 0x92 && type == 0x03 && len >= 5) {
            String name = cleanAscii(b, 4, len - 4);
            if (!name.isEmpty() && ap.apName.isEmpty()) ap.apName = name;
        }
    }

    private static void parseWpsTlvs(byte[] b, int offset, int len, Models.WifiApInfo ap) {
        String manufacturer = "";
        String modelName = "";
        String modelNumber = "";
        int pos = offset;
        while (pos + 4 <= len) {
            int tlvType = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
            int tlvLen = ((b[pos + 2] & 0xFF) << 8) | (b[pos + 3] & 0xFF);
            pos += 4;
            if (tlvLen < 0 || pos + tlvLen > len) break;
            if (tlvType == 0x1011) { // Device Name
                String s = cleanAscii(b, pos, tlvLen);
                if (!s.isEmpty() && ap.apName.isEmpty()) ap.apName = s;
            } else if (tlvType == 0x1021) { // Manufacturer
                manufacturer = cleanAscii(b, pos, tlvLen);
            } else if (tlvType == 0x1023) { // Model Name
                modelName = cleanAscii(b, pos, tlvLen);
            } else if (tlvType == 0x1024) { // Model Number
                modelNumber = cleanAscii(b, pos, tlvLen);
            } else if (tlvType == 0x1057 && tlvLen >= 1) { // AP Setup Locked
                ap.wpsLocked = (b[pos] & 0xFF) != 0;
            }
            pos += tlvLen;
        }
        if (ap.apModel.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            if (!modelName.isEmpty()) sb.append(modelName);
            if (!modelNumber.isEmpty() && !modelNumber.equalsIgnoreCase(modelName)) {
                if (sb.length() > 0) sb.append(" ");
                sb.append(modelNumber);
            }
            if (sb.length() == 0 && !manufacturer.isEmpty()) {
                sb.append(manufacturer);
            }
            ap.apModel = sb.toString();
        }
    }

    private static String decodeCipherSuite(byte[] b, int pos) {
        int o0 = b[pos] & 0xFF, o1 = b[pos + 1] & 0xFF, o2 = b[pos + 2] & 0xFF, t = b[pos + 3] & 0xFF;
        boolean std = (o0 == 0x00 && o1 == 0x0F && o2 == 0xAC) || (o0 == 0x00 && o1 == 0x50 && o2 == 0xF2);
        if (!std) return String.format(Locale.US, "%02X%02X%02X:%d", o0, o1, o2, t);
        switch (t) {
            case 1: return "WEP-40";
            case 2: return "TKIP";
            case 4: return "CCMP-128";
            case 5: return "WEP-104";
            case 6: return "BIP-CMAC-128";
            case 8: return "GCMP-128";
            case 9: return "GCMP-256";
            case 10: return "CCMP-256";
            default: return "Cipher-" + t;
        }
    }

    private static String decodeAkmSuite(byte[] b, int pos) {
        int o0 = b[pos] & 0xFF, o1 = b[pos + 1] & 0xFF, o2 = b[pos + 2] & 0xFF, t = b[pos + 3] & 0xFF;
        boolean std = (o0 == 0x00 && o1 == 0x0F && o2 == 0xAC) || (o0 == 0x00 && o1 == 0x50 && o2 == 0xF2);
        if (!std) return String.format(Locale.US, "%02X%02X%02X:%d", o0, o1, o2, t);
        switch (t) {
            case 1: return "802.1X";
            case 2: return "PSK";
            case 3: return "FT-802.1X";
            case 4: return "FT-PSK";
            case 5: return "802.1X-SHA256";
            case 6: return "PSK-SHA256";
            case 8: return "SAE";
            case 9: return "FT-SAE";
            case 11: return "SuiteB";
            case 12: return "SuiteB-192";
            case 18: return "OWE";
            case 24: return "SAE-EXT";
            default: return "AKM-" + t;
        }
    }

    private static String cleanAscii(byte[] b, int offset, int len) {
        if (len <= 0 || offset < 0 || offset + len > b.length) return "";
        int end = offset + len;
        while (end > offset && (b[end - 1] == 0 || b[end - 1] == ' ')) end--;
        if (end <= offset) return "";
        String s = new String(b, offset, end - offset, StandardCharsets.UTF_8).trim();
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x20 && c != 0x7F) out.append(c);
        }
        return out.toString().trim();
    }

    /**
     * Populate derived radio, rate, amendment, cipher, and power fields after all IEs are parsed.
     */
    public static void finalizeAp(Models.WifiApInfo ap, ParseState st) {
        // Signal quality (%)
        ap.signalPct = RFMath.wifiSignalQualityPercent(ap.rssiDbm);

        // Center channel & Secondary channel
        int cf = ap.centerFreqMHz > 0 ? ap.centerFreqMHz : ap.frequencyMHz;
        ap.centerChannel = RFMath.wifiFreqToChannel(cf);
        if (st.secChOffset == 1) {
            ap.secondaryChannel = ap.channel > 0 ? ((ap.channel + 4) + " (+1)") : "+1";
        } else if (st.secChOffset == 3) {
            ap.secondaryChannel = ap.channel > 4 ? ((ap.channel - 4) + " (-1)") : "-1";
        } else if (st.secChOffset == 0) {
            ap.secondaryChannel = "无";
        } else if (ap.channelWidthMHz == 40 && cf != ap.frequencyMHz) {
            if (cf > ap.frequencyMHz) {
                ap.secondaryChannel = ap.channel > 0 ? ((ap.channel + 4) + " (+1)") : "+1";
            } else {
                ap.secondaryChannel = ap.channel > 4 ? ((ap.channel - 4) + " (-1)") : "-1";
            }
        } else {
            ap.secondaryChannel = ap.channelWidthMHz <= 20 ? "无" : "--";
        }

        // BSS Type
        String caps = ap.capabilities != null ? ap.capabilities : "";
        if (st.hasMesh) {
            ap.bssType = "Mesh";
        } else if (caps.contains("[IBSS]")) {
            ap.bssType = "IBSS";
        } else if (caps.contains("[ESS]")) {
            ap.bssType = "ESS";
        } else {
            ap.bssType = "--";
        }

        // Supported / Extended / Basic Rate Sets
        ap.supportedRates = joinList(st.suppRates);
        ap.extSupportedRates = joinList(st.extSuppRates);
        ap.basicRateSet = joinList(st.basicRates);

        // Wi-Fi Generation & 802.11 Type
        boolean is24 = "2.4G".equals(ap.band);
        boolean is6 = "6G".equals(ap.band);
        boolean isEht = st.hasEht || (ap.standard != null && (ap.standard.contains("11be") || ap.standard.contains("Wi-Fi 7")));
        boolean isHe = st.hasHe || (ap.standard != null && (ap.standard.contains("11ax") || ap.standard.contains("Wi-Fi 6")));
        boolean isVht = st.hasVht || (ap.standard != null && (ap.standard.contains("11ac") || ap.standard.contains("Wi-Fi 5")));
        boolean isHt = st.hasHt || (ap.standard != null && (ap.standard.contains("11n") || ap.standard.contains("Wi-Fi 4")));

        if (isEht) {
            ap.wifiGeneration = "Wi-Fi 7";
        } else if (isHe) {
            ap.wifiGeneration = is6 ? "Wi-Fi 6E" : "Wi-Fi 6";
        } else if (isVht) {
            ap.wifiGeneration = "Wi-Fi 5";
        } else if (isHt) {
            ap.wifiGeneration = "Wi-Fi 4";
        } else {
            ap.wifiGeneration = "Legacy";
        }

        List<String> types = new ArrayList<>();
        if (is24) {
            types.add("b");
            types.add("g");
        } else if (!is6) {
            types.add("a");
        }
        if (isHt && !is6) types.add("n");
        if (isVht && !is24 && !is6) types.add("ac");
        if (isHe) types.add("ax");
        if (isEht) types.add("be");
        ap.type80211 = types.isEmpty() ? "802.11" : ("802.11" + joinSlash(types));

        // Amendments
        List<String> am = new ArrayList<>();
        if (st.has11d) am.add("d");
        if (st.has11e) am.add("e");
        if (st.has11h) am.add("h");
        if (st.has11i) am.add("i");
        if (ap.has11k) am.add("k");
        if (ap.has11r) am.add("r");
        if (st.has11u) am.add("u");
        if (ap.has11v) am.add("v");
        if (st.has11w) am.add("w");
        if (st.hasMc) am.add("mc");
        ap.amendments = joinList(am);

        // Guard Interval, Spatial Streams, Min/Max MCS Rate
        int bw = ap.channelWidthMHz > 0 ? ap.channelWidthMHz : 20;
        if (isEht) {
            ap.guardInterval = "0.8µs";
            int nss = st.ehtNss > 0 ? st.ehtNss : (st.heNss > 0 ? st.heNss : 0);
            int maxMcs = st.ehtMaxMcs >= 0 ? st.ehtMaxMcs : 13;
            ap.spatialStreams = nss;
            if (nss > 0) {
                ap.minMcsRateMbps = calcOfdmRate(ehtNsd(bw), 0, 1, 13.6);
                ap.maxMcsRateMbps = calcOfdmRate(ehtNsd(bw), maxMcs, nss, 13.6);
            }
        } else if (isHe) {
            ap.guardInterval = "0.8µs";
            int nss = st.heNss > 0 ? st.heNss : (st.vhtNss > 0 ? st.vhtNss : st.htNss);
            int maxMcs = st.heMaxMcs >= 0 ? st.heMaxMcs : 11;
            ap.spatialStreams = nss;
            if (nss > 0) {
                ap.minMcsRateMbps = calcOfdmRate(heNsd(bw), 0, 1, 13.6);
                ap.maxMcsRateMbps = calcOfdmRate(heNsd(bw), maxMcs, nss, 13.6);
            }
        } else if (isVht) {
            boolean sgi = (bw >= 160) ? st.vhtSgi160 : (bw >= 80 ? st.vhtSgi80 : (bw >= 40 ? st.htSgi40 : st.htSgi20));
            ap.guardInterval = sgi ? "400ns" : "800ns";
            int nss = st.vhtNss > 0 ? st.vhtNss : st.htNss;
            int maxMcs = st.vhtMaxMcs >= 0 ? st.vhtMaxMcs : 9;
            if (bw == 20 && maxMcs == 9 && (nss % 3 != 0)) maxMcs = 8; // 802.11ac 20MHz valid MCS rule
            ap.spatialStreams = nss;
            if (nss > 0) {
                double sym = sgi ? 3.6 : 4.0;
                ap.minMcsRateMbps = calcOfdmRate(vhtNsd(bw), 0, 1, sym);
                ap.maxMcsRateMbps = calcOfdmRate(vhtNsd(bw), maxMcs, nss, sym);
            }
        } else if (isHt) {
            boolean sgi = (bw >= 40) ? st.htSgi40 : st.htSgi20;
            ap.guardInterval = sgi ? "400ns" : "800ns";
            int nss = st.htNss;
            ap.spatialStreams = nss;
            if (nss > 0) {
                double sym = sgi ? 3.6 : 4.0;
                ap.minMcsRateMbps = calcOfdmRate(htNsd(bw), 0, 1, sym);
                ap.maxMcsRateMbps = calcOfdmRate(htNsd(bw), 7, nss, sym);
            }
        } else {
            ap.guardInterval = "800ns";
        }

        // Security Cipher / AKM (with capabilities fallback for Android < 11)
        if (!st.groupCiphers.isEmpty()) {
            ap.groupCipher = joinList(new ArrayList<>(st.groupCiphers));
        } else if (caps.contains("CCMP")) {
            ap.groupCipher = "CCMP-128";
        } else if (caps.contains("TKIP")) {
            ap.groupCipher = "TKIP";
        }

        if (!st.pairwiseCiphers.isEmpty()) {
            ap.pairwiseCipher = joinList(new ArrayList<>(st.pairwiseCiphers));
        } else if (caps.contains("CCMP") && caps.contains("TKIP")) {
            ap.pairwiseCipher = "TKIP, CCMP-128";
        } else if (caps.contains("CCMP")) {
            ap.pairwiseCipher = "CCMP-128";
        } else if (caps.contains("TKIP")) {
            ap.pairwiseCipher = "TKIP";
        }

        if (!st.akmSuites.isEmpty()) {
            ap.akmSuite = joinList(new ArrayList<>(st.akmSuites));
        } else {
            List<String> fb = new ArrayList<>();
            if (caps.contains("SAE")) fb.add("SAE");
            if (caps.contains("PSK")) fb.add("PSK");
            if (caps.contains("EAP")) fb.add("802.1X");
            if (caps.contains("OWE")) fb.add("OWE");
            ap.akmSuite = joinList(fb);
        }

        // Max Transmit Power
        if (st.tpeMaxPower != Integer.MIN_VALUE) {
            ap.maxPowerDbm = st.tpeMaxPower;
        } else if (st.tpcTxPower != Integer.MIN_VALUE) {
            ap.maxPowerDbm = st.tpcTxPower;
        } else if (st.capMaxPower != Integer.MIN_VALUE) {
            ap.maxPowerDbm = st.capMaxPower;
        } else if (st.countryMaxPower != Integer.MIN_VALUE) {
            int p = st.countryMaxPower;
            if (st.powerConstraintDb != Integer.MIN_VALUE && st.powerConstraintDb > 0 && st.powerConstraintDb < p) {
                p -= st.powerConstraintDb;
            }
            ap.maxPowerDbm = p;
        }
    }

    private static int htNsd(int bw) {
        return bw >= 40 ? 108 : 52;
    }

    private static int vhtNsd(int bw) {
        if (bw >= 160) return 468;
        if (bw >= 80) return 234;
        if (bw >= 40) return 108;
        return 52;
    }

    private static int heNsd(int bw) {
        if (bw >= 160) return 1960;
        if (bw >= 80) return 980;
        if (bw >= 40) return 468;
        return 234;
    }

    private static int ehtNsd(int bw) {
        if (bw >= 320) return 3920;
        return heNsd(bw);
    }

    private static double bitsPerSubcarrier(int mcs) {
        switch (mcs) {
            case 0: return 0.5;          // BPSK 1/2
            case 1: return 1.0;          // QPSK 1/2
            case 2: return 1.5;          // QPSK 3/4
            case 3: return 2.0;          // 16-QAM 1/2
            case 4: return 3.0;          // 16-QAM 3/4
            case 5: return 4.0;          // 64-QAM 2/3
            case 6: return 4.5;          // 64-QAM 3/4
            case 7: return 5.0;          // 64-QAM 5/6
            case 8: return 6.0;          // 256-QAM 3/4
            case 9: return 20.0 / 3.0;   // 256-QAM 5/6
            case 10: return 7.5;         // 1024-QAM 3/4
            case 11: return 25.0 / 3.0;  // 1024-QAM 5/6
            case 12: return 9.0;         // 4096-QAM 3/4
            case 13: return 10.0;        // 4096-QAM 5/6
            default: return 0.5;
        }
    }

    private static double calcOfdmRate(int nsd, int mcs, int nss, double symDurationUs) {
        double raw = (nsd * bitsPerSubcarrier(mcs) * nss) / symDurationUs;
        return Math.round(raw * 10.0) / 10.0;
    }

    public static String formatRateMbps(double mbps) {
        if (mbps <= 0) return "--";
        if (Math.abs(mbps - Math.round(mbps)) < 0.05) {
            return Math.round(mbps) + " Mbps";
        }
        return String.format(Locale.US, "%.1f Mbps", mbps);
    }

    private static String joinList(List<String> items) {
        if (items == null || items.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static String joinSlash(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append("/");
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static void parseRsnx(byte[] b, int len, Models.WifiApInfo ap) {
        if (len < 1) return;
        int f0 = b[0] & 0xFF;
        boolean h2e = (f0 & 0x20) != 0 || (f0 & 0x10) != 0;
        // IEEE 802.11-2020 9.4.2.241: bit 4 = Protected TWT, bit 5 = SAE H2E, bit 6 = SAE-PK
        boolean saeH2e = (f0 & 0x20) != 0;
        boolean saePk = (f0 & 0x40) != 0;
        StringBuilder sb = new StringBuilder();
        if (saeH2e) sb.append("H2E");
        if (saePk) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("SAE-PK");
        }
        if (sb.length() == 0 && h2e) sb.append("TWT");
        ap.rsnxFlags = sb.toString();
    }

    /**
     * Objective 802.11 configuration and RF diagnostic badges derived strictly from decoded fields.
     */
    public static String computeDiagBadges(Models.WifiApInfo ap) {
        if (ap == null) return "";
        StringBuilder sb = new StringBuilder();
        if ("2.4G".equals(ap.band)) {
            if (ap.channel >= 1 && ap.channel <= 13 && ap.channel != 1 && ap.channel != 6 && ap.channel != 11) {
                appendBadge(sb, "非1/6/11");
            }
            if (ap.channelWidthMHz >= 40) {
                appendBadge(sb, "2.4G宽频");
            }
            if (ap.erpProtection) {
                appendBadge(sb, "11b保护");
            }
        } else if ("6G".equals(ap.band)) {
            if (ap.channel > 0 && !RFMath.is6GhzPsc(ap.channel)) {
                appendBadge(sb, "非PSC");
            }
        }
        String sec = ap.security != null ? ap.security : "";
        if (sec.contains("WEP") || (sec.equals("WPA") || sec.startsWith("WPA/"))) {
            appendBadge(sb, "过时加密");
        }
        if (ap.extraFlags != null && ap.extraFlags.contains("WPS") && !ap.wpsLocked) {
            appendBadge(sb, "WPS未锁");
        }
        if (ap.bssColorConflict) {
            appendBadge(sb, "着色冲突");
        }
        if (ap.puncturedBitmap != 0) {
            appendBadge(sb, "子信道打孔");
        }
        return sb.toString();
    }

    private static void appendBadge(StringBuilder sb, String tag) {
        if (sb.length() > 0) sb.append(" · ");
        sb.append(tag);
    }

    public static List<String> buildDiagDetails(Models.WifiApInfo ap) {
        List<String> items = new ArrayList<>();
        if (ap == null) return items;
        if ("2.4G".equals(ap.band)) {
            if (ap.channel >= 1 && ap.channel <= 13 && ap.channel != 1 && ap.channel != 6 && ap.channel != 11) {
                items.add("2.4 GHz 信道 " + ap.channel + " 与邻信道重叠，建议改用 1 / 6 / 11 信道。");
            }
            if (ap.channelWidthMHz >= 40) {
                items.add("2.4 GHz 启用了 " + ap.channelWidthMHz + " MHz 宽频，多 AP 环境下易互扰，建议改为 20 MHz。");
            }
            if (ap.erpProtection) {
                items.add("2.4 GHz 处于 802.11b 兼容保护模式，会明显拉低实际速率。");
            }
        } else if ("6G".equals(ap.band)) {
            if (ap.channel > 0 && !RFMath.is6GhzPsc(ap.channel)) {
                items.add("6 GHz 信道 " + ap.channel + " 非 PSC 优先扫描信道，终端发现与接入可能偏慢。");
            }
        }
        String sec = ap.security != null ? ap.security : "";
        if (sec.contains("WEP") || sec.equals("WPA") || sec.startsWith("WPA/")) {
            items.add("使用过时的 " + sec + " 加密，安全性较弱，建议升级为 WPA2-AES 或 WPA3。");
        }
        if (ap.extraFlags != null && ap.extraFlags.contains("WPS") && !ap.wpsLocked) {
            items.add("WPS 已开启且未锁定，存在 PIN 码暴力破解风险，建议关闭。");
        }
        if (ap.bssColorConflict) {
            items.add("与同信道邻近 AP 的 BSS 着色（" + ap.bssColor + "）冲突，会降低 Wi-Fi 6/7 抗干扰效果。");
        }
        if (ap.puncturedBitmap != 0) {
            items.add("已启用 Wi-Fi 7 子信道打孔（" + formatPuncturedBitmap(ap.puncturedBitmap) + "），正在避开局部干扰子信道。");
        }
        return items;
    }

    /**
     * Expand all 20 MHz channel numbers overlapped by an AP's operating bandwidth.
     */
    public static int[] expandOccupiedChannels(Models.WifiApInfo ap) {
        if (ap == null || ap.channel <= 0) return new int[0];
        if (ap.channelWidthMHz <= 20) return new int[] { ap.channel };
        int ctr = ap.centerChannel > 0 ? ap.centerChannel : ap.channel;
        if ("2.4G".equals(ap.band)) {
            int start = Math.max(1, ctr - 2);
            int end = Math.min(13, ctr + 2);
            int[] out = new int[end - start + 1];
            for (int i = 0; i < out.length; i++) out[i] = start + i;
            return out;
        }
        int slots = Math.max(1, ap.channelWidthMHz / 20);
        int halfSpan = slots * 2 - 2;
        int start = Math.max(1, ctr - halfSpan);
        int[] out = new int[slots];
        for (int i = 0; i < slots; i++) out[i] = start + i * 4;
        return out;
    }

    public static final class ChannelScore {
        public final int channel;
        public final String band;
        public final int score; // 0..100, higher is cleaner
        public final int cciCount;
        public final int obssSecCount;
        public final int aciCount;
        public final int avgUtilPct;
        public final boolean isDfs;
        public final boolean isPsc;

        public ChannelScore(int channel, String band, int score, int cciCount, int obssSecCount, int aciCount,
                            int avgUtilPct, boolean isDfs, boolean isPsc) {
            this.channel = channel;
            this.band = band;
            this.score = score;
            this.cciCount = cciCount;
            this.obssSecCount = obssSecCount;
            this.aciCount = aciCount;
            this.avgUtilPct = avgUtilPct;
            this.isDfs = isDfs;
            this.isPsc = isPsc;
        }
    }

    /**
     * Quantitative CCI + ACI + QBSS channel interference scoring for a target band.
     */
    public static List<ChannelScore> scoreChannels(List<Models.WifiApInfo> aps, String band) {
        int[] candidates;
        if ("2.4G".equals(band)) {
            candidates = new int[] { 1, 6, 11, 2, 3, 4, 5, 7, 8, 9, 10, 12, 13 };
        } else if ("6G".equals(band)) {
            candidates = new int[] { 5, 21, 37, 53, 69, 85, 101, 117, 133, 149, 165, 181, 197, 213, 229 };
        } else {
            candidates = new int[] { 36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112,
                    116, 120, 124, 128, 132, 136, 140, 144, 149, 153, 157, 161, 165 };
        }
        List<ChannelScore> out = new ArrayList<>(candidates.length);
        for (int ch : candidates) {
            double penalty = 0.0;
            int cci = 0;
            int obssSec = 0;
            int aci = 0;
            int utilSum = 0;
            int utilCnt = 0;
            if (aps != null) {
                for (Models.WifiApInfo ap : aps) {
                    if (ap.stale || !band.equals(ap.band) || ap.channel <= 0) continue;
                    double sigW = Math.max(0.05, Math.min(1.0, (ap.rssiDbm + 95.0) / 60.0));
                    int[] occ = expandOccupiedChannels(ap);
                    boolean coChannel = false;
                    for (int oc : occ) {
                        if (oc == ch) {
                            coChannel = true;
                            break;
                        }
                    }
                    if (coChannel) {
                        if (ap.channel == ch) {
                            cci++;
                            penalty += 18.0 * sigW;
                        } else {
                            obssSec++;
                            penalty += 14.0 * sigW;
                        }
                        if (ap.channelUtilPct >= 0) {
                            utilSum += ap.channelUtilPct;
                            utilCnt++;
                        }
                    } else if ("2.4G".equals(band)) {
                        int minDist = 99;
                        for (int oc : occ) {
                            int d = Math.abs(oc - ch);
                            if (d < minDist) minDist = d;
                        }
                        if (minDist >= 1 && minDist <= 4) {
                            aci++;
                            double overlap = (5.0 - minDist) / 5.0;
                            // ACI is more disruptive than CCI in 2.4 GHz due to non-decodable energy
                            penalty += 22.0 * overlap * sigW;
                        }
                    }
                }
            }
            int avgUtil = utilCnt > 0 ? Math.round((float) utilSum / utilCnt) : -1;
            if (avgUtil > 0) penalty += avgUtil * 0.35;
            if ("2.4G".equals(band) && ch != 1 && ch != 6 && ch != 11) {
                penalty += 8.0; // Non-orthogonal 2.4 GHz center penalty
            }
            boolean dfs = "5G".equals(band) && RFMath.is5GHzDfsChannel(ch);
            boolean psc = "6G".equals(band) && RFMath.is6GhzPsc(ch);
            int score = Math.max(0, Math.min(100, (int) Math.round(100.0 - penalty)));
            out.add(new ChannelScore(ch, band, score, cci, obssSec, aci, avgUtil, dfs, psc));
        }
        java.util.Collections.sort(out, (a, b) -> {
            int c = Integer.compare(b.score, a.score);
            if (c != 0) return c;
            c = Integer.compare(a.cciCount + a.aciCount, b.cciCount + b.aciCount);
            if (c != 0) return c;
            return Integer.compare(a.channel, b.channel);
        });
        return out;
    }

    /**
     * Format a clean, ticket-ready multi-line diagnostic report for one AP.
     */
    public static String formatApTextReport(Models.WifiApInfo ap) {
        if (ap == null) return "";
        StringBuilder sb = new StringBuilder(512);
        String ssid = (ap.ssid == null || ap.ssid.isEmpty()) ? "<隐藏 SSID>" : ap.ssid;
        sb.append("SSID: ").append(ssid).append('\n');
        sb.append("BSSID: ").append(ap.bssid);
        if (ap.vendor != null && !ap.vendor.isEmpty()) sb.append(" (").append(ap.vendor).append(')');
        sb.append('\n');
        if (ap.apName != null && !ap.apName.isEmpty()) sb.append("AP 名称: ").append(ap.apName).append('\n');
        if (ap.apModel != null && !ap.apModel.isEmpty()) sb.append("设备型号: ").append(ap.apModel).append('\n');
        sb.append("信号: ").append(ap.rssiDbm).append(" dBm (")
                .append(ap.signalPct).append("%, Min/Avg/Max ")
                .append(ap.minRssiDbm).append('/').append(ap.avgRssiDbm).append('/').append(ap.maxRssiDbm).append(")\n");
        sb.append("频段/信道: ").append(ap.band).append(" CH ").append(ap.channel);
        if (ap.channelRange != null && !ap.channelRange.isEmpty()) sb.append(" [").append(ap.channelRange).append(']');
        sb.append(" · ").append(ap.channelWidthMHz).append(" MHz (").append(ap.frequencyMHz).append(" MHz)\n");
        sb.append("协议/世代: ").append(ap.wifiGeneration).append(" / ").append(ap.standard);
        if (ap.spatialStreams > 0) sb.append(" · ").append(ap.spatialStreams).append("x").append(ap.spatialStreams);
        if (ap.maxMcsRateMbps > 0) sb.append(" · Max ").append(formatRateMbps(ap.maxMcsRateMbps));
        sb.append('\n');
        sb.append("安全: ").append(ap.security);
        if (ap.pmfStatus != null && !ap.pmfStatus.isEmpty()) sb.append(" · PMF ").append(ap.pmfStatus);
        if (ap.rsnxFlags != null && !ap.rsnxFlags.isEmpty()) sb.append(" · RSNXE ").append(ap.rsnxFlags);
        sb.append('\n');
        if (ap.bssColor > 0) {
            sb.append("BSS 着色: ").append(ap.bssColor);
            if (ap.bssColorDisabled) sb.append(" (禁用)");
            else if (ap.bssColorConflict) sb.append(" (同频冲突)");
            sb.append('\n');
        }
        if (ap.stationCount >= 0 || ap.channelUtilPct >= 0) {
            sb.append("QBSS 负载: ");
            if (ap.stationCount >= 0) sb.append(ap.stationCount).append(" STA ");
            if (ap.channelUtilPct >= 0) sb.append("信道占用 ").append(ap.channelUtilPct).append('%');
            sb.append('\n');
        }
        if (ap.has11k || ap.has11v || ap.has11r) {
            sb.append("漫游协议: ");
            if (ap.has11k) sb.append("11k ");
            if (ap.has11v) sb.append("11v ");
            if (ap.has11r) sb.append("11r");
            sb.append('\n');
        }
        if (ap.mldMac != null && !ap.mldMac.isEmpty()) {
            sb.append("Wi-Fi 7 MLD: ").append(ap.mldMac).append(" (Link ").append(ap.mloLinkId).append(")\n");
        }
        if (ap.puncturedBitmap != 0) {
            sb.append("Wi-Fi 7 打孔: ").append(formatPuncturedBitmap(ap.puncturedBitmap)).append('\n');
        }
        if (ap.spatialReuseInfo != null && !ap.spatialReuseInfo.isEmpty()) {
            sb.append("空间复用: ").append(ap.spatialReuseInfo).append('\n');
        }
        List<String> diags = buildDiagDetails(ap);
        if (!diags.isEmpty()) {
            sb.append("诊断提示:\n");
            for (String d : diags) sb.append("  - ").append(d).append('\n');
        }
        if (ap.ieCount > 0) {
            sb.append("IE 信息: ").append(ap.ieCount).append(" 项 / ").append(ap.ieTotalBytes).append(" B\n");
        }
        sb.append("检出率: ").append(ap.detectPct).append("% (").append(ap.detectCount).append(" 次)");
        if (ap.annotation != null && !ap.annotation.isEmpty()) {
            sb.append("\n备注: ").append(ap.annotation);
        }
        return sb.toString();
    }

    public static byte[] exportTableCsv(List<Models.WifiApInfo> aps) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append('\uFEFF');
        sb.append("SSID,BSSID,Vendor,APName,Model,Band,Channel,ChannelRange,WidthMHz,FreqMHz,RSSI_dBm,MinRSSI,AvgRSSI,MaxRSSI,DetectPct,Generation,Security,PMF,RSNXE,BSSColor,ColorConflict,Stations,UtilPct,11k,11v,11r,Country,IECount,IEBytes,DiagBadges,Annotation\n");
        if (aps != null) {
            for (Models.WifiApInfo ap : aps) {
                csvCell(sb, ap.ssid); sb.append(',');
                csvCell(sb, ap.bssid); sb.append(',');
                csvCell(sb, ap.vendor); sb.append(',');
                csvCell(sb, ap.apName); sb.append(',');
                csvCell(sb, ap.apModel); sb.append(',');
                csvCell(sb, ap.band); sb.append(',');
                sb.append(ap.channel).append(',');
                csvCell(sb, ap.channelRange); sb.append(',');
                sb.append(ap.channelWidthMHz).append(',');
                sb.append(ap.frequencyMHz).append(',');
                sb.append(ap.rssiDbm).append(',');
                sb.append(ap.minRssiDbm).append(',');
                sb.append(ap.avgRssiDbm).append(',');
                sb.append(ap.maxRssiDbm).append(',');
                sb.append(ap.detectPct).append(',');
                csvCell(sb, ap.wifiGeneration); sb.append(',');
                csvCell(sb, ap.security); sb.append(',');
                csvCell(sb, ap.pmfStatus); sb.append(',');
                csvCell(sb, ap.rsnxFlags); sb.append(',');
                sb.append(ap.bssColor).append(',');
                sb.append(ap.bssColorConflict ? "YES" : "NO").append(',');
                sb.append(ap.stationCount >= 0 ? ap.stationCount : "").append(',');
                sb.append(ap.channelUtilPct >= 0 ? ap.channelUtilPct : "").append(',');
                sb.append(ap.has11k ? "1" : "0").append(',');
                sb.append(ap.has11v ? "1" : "0").append(',');
                sb.append(ap.has11r ? "1" : "0").append(',');
                csvCell(sb, ap.countryCode); sb.append(',');
                sb.append(ap.ieCount).append(',');
                sb.append(ap.ieTotalBytes).append(',');
                csvCell(sb, ap.diagBadges); sb.append(',');
                csvCell(sb, ap.annotation); sb.append('\n');
            }
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void csvCell(StringBuilder sb, String v) {
        if (v == null || v.isEmpty()) return;
        boolean quote = v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0;
        if (!quote) {
            sb.append(v);
            return;
        }
        sb.append('"');
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '"') sb.append("\"\"");
            else sb.append(c);
        }
        sb.append('"');
    }

    public static byte[] exportTableHtml(List<Models.WifiApInfo> aps) {
        StringBuilder sb = new StringBuilder(8192);
        int count = aps != null ? aps.size() : 0;
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
          .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
          .append("<title>iVViFi Wi-Fi 诊断报告</title><style>")
          .append("body{font-family:-apple-system,sans-serif;background:#0d1117;color:#e6edf3;margin:16px;font-size:13px}")
          .append("h2{margin:0 0 8px;font-size:18px}p{color:#8b949e;margin:0 0 12px}")
          .append("table{border-collapse:collapse;width:100%;font-size:12px}")
          .append("th,td{border:1px solid #30363d;padding:5px 7px;text-align:left;white-space:nowrap}")
          .append("th{background:#161b22;color:#58a6ff;position:sticky;top:0}")
          .append("tr:nth-child(even){background:#131820}.warn{color:#f85149}.ok{color:#3fb950}")
          .append("</style></head><body><h2>iVViFi Wi-Fi 射频报告</h2><p>共 ").append(count).append(" 个 AP</p>")
          .append("<div style=\"overflow-x:auto\"><table><thead><tr>")
          .append("<th>SSID</th><th>BSSID</th><th>厂商</th><th>频段</th><th>信道</th><th>带宽</th>")
          .append("<th>RSSI</th><th>检出率</th><th>世代</th><th>安全</th><th>BSS着色</th><th>负载</th><th>诊断提示</th><th>备注</th>")
          .append("</tr></thead><tbody>");
        if (aps != null) {
            for (Models.WifiApInfo ap : aps) {
                sb.append("<tr><td>").append(escHtml(ap.ssid == null || ap.ssid.isEmpty() ? "<隐藏>" : ap.ssid))
                  .append("</td><td>").append(escHtml(ap.bssid))
                  .append("</td><td>").append(escHtml(ap.vendor))
                  .append("</td><td>").append(escHtml(ap.band))
                  .append("</td><td>").append(ap.channel)
                  .append(ap.channelRange != null && !ap.channelRange.isEmpty() ? " [" + escHtml(ap.channelRange) + "]" : "")
                  .append("</td><td>").append(ap.channelWidthMHz).append("M")
                  .append("</td><td class=\"").append(ap.rssiDbm >= -67 ? "ok" : (ap.rssiDbm <= -82 ? "warn" : "")).append("\">")
                  .append(ap.rssiDbm).append(" dBm")
                  .append("</td><td>").append(ap.detectPct).append('%')
                  .append("</td><td>").append(escHtml(ap.wifiGeneration))
                  .append("</td><td>").append(escHtml(ap.security))
                  .append("</td><td class=\"").append(ap.bssColorConflict ? "warn" : "").append("\">")
                  .append(ap.bssColor > 0 ? ap.bssColor + (ap.bssColorConflict ? " !" : "") : "--")
                  .append("</td><td>").append(ap.channelUtilPct >= 0 ? ap.channelUtilPct + "%" : "--")
                  .append("</td><td class=\"warn\">").append(escHtml(ap.diagBadges))
                  .append("</td><td>").append(escHtml(ap.annotation))
                  .append("</td></tr>");
            }
        }
        sb.append("</tbody></table></div></body></html>");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String escHtml(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static void parseEhtOp(byte[] b, int len, Models.WifiApInfo ap) {
        if (len < 1) return;
        int params = b[0] & 0xFF;
        boolean opInfoPresent = (params & 0x01) != 0;
        boolean disabledBitmapPresent = (params & 0x02) != 0;
        if (opInfoPresent && disabledBitmapPresent && len >= 10) {
            ap.puncturedBitmap = (b[8] & 0xFF) | ((b[9] & 0xFF) << 8);
        }
    }

    private static void parseSpatialReuse(byte[] b, int len, Models.WifiApInfo ap) {
        if (len < 1) return;
        int ctrl = b[0] & 0xFF;
        boolean nonSrgDisallowed = (ctrl & 0x02) != 0;
        boolean nonSrgOffsetPresent = (ctrl & 0x04) != 0;
        boolean srgPresent = (ctrl & 0x08) != 0;
        if (nonSrgDisallowed && !srgPresent) {
            ap.spatialReuseInfo = "OBSS-PD禁用";
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (nonSrgOffsetPresent && len >= 2) {
            int maxDbm = -82 + (b[1] & 0xFF);
            sb.append("OBSS-PD ≤ ").append(maxDbm).append(" dBm");
        }
        if (srgPresent) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("SRG");
        }
        if (sb.length() == 0) sb.append("已启用");
        ap.spatialReuseInfo = sb.toString();
    }

    public static String formatPuncturedBitmap(int bitmap) {
        if (bitmap == 0) return "无";
        int bits = Integer.bitCount(bitmap & 0xFFFF);
        return String.format(Locale.US, "0x%04X (%d子信道)", bitmap & 0xFFFF, bits);
    }

    public static final class RoamMarginInfo {
        public final int peerCount;
        public final String bestPeerBssid;
        public final String bestPeerBand;
        public final int bestPeerChannel;
        public final int bestPeerRssi;
        public final int deltaDb;
        public final boolean stickyWarning;
        public final String summary;

        public RoamMarginInfo(int peerCount, String bestPeerBssid, String bestPeerBand,
                              int bestPeerChannel, int bestPeerRssi, int deltaDb,
                              boolean stickyWarning, String summary) {
            this.peerCount = peerCount;
            this.bestPeerBssid = bestPeerBssid;
            this.bestPeerBand = bestPeerBand;
            this.bestPeerChannel = bestPeerChannel;
            this.bestPeerRssi = bestPeerRssi;
            this.deltaDb = deltaDb;
            this.stickyWarning = stickyWarning;
            this.summary = summary;
        }
    }

    /**
     * Evaluate same-SSID roaming margin and sticky-client risk against active peer APs.
     */
    public static RoamMarginInfo computeRoamMargin(Models.WifiConnectionInfo conn, List<Models.WifiApInfo> aps) {
        if (conn == null || !conn.connected || conn.ssid == null || conn.ssid.isEmpty() || aps == null) {
            return new RoamMarginInfo(0, "", "", 0, -100, 0, false, "--");
        }
        int peers = 0;
        Models.WifiApInfo best = null;
        for (Models.WifiApInfo ap : aps) {
            if (ap == null || ap.stale) continue;
            if (!conn.ssid.equals(ap.ssid)) continue;
            if (conn.bssid != null && conn.bssid.equalsIgnoreCase(ap.bssid)) continue;
            peers++;
            if (best == null || ap.rssiDbm > best.rssiDbm) best = ap;
        }
        if (best == null) {
            return new RoamMarginInfo(0, "", "", 0, -100, 0, false, "无同 SSID 备选");
        }
        int delta = best.rssiDbm - conn.rssiDbm;
        boolean sticky = (conn.rssiDbm <= -70 && delta >= 8);
        String sign = delta >= 0 ? ("+" + delta) : String.valueOf(delta);
        String summary = String.format(Locale.US, "备选 %s CH%d · %d dBm\n差值 %s dB · 共 %d 台%s",
                best.band, best.channel, best.rssiDbm, sign, peers, sticky ? " · 建议漫游" : "");
        return new RoamMarginInfo(peers, best.bssid, best.band, best.channel, best.rssiDbm, delta, sticky, summary);
    }
}
