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

    public static boolean isSupportedIe(int id, int idExt) {
        switch (id) {
            case 1: case 7: case 11: case 32: case 33: case 35: case 37:
            case 45: case 48: case 50: case 54: case 61: case 70:
            case 107: case 114: case 127: case 191: case 195: case 221:
                return true;
            case 255:
                return idExt == 35 || idExt == 108;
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
            case 221: // Vendor Specific
                parseVendorIe(b, len, ap, st);
                break;
            case 255: // Element ID Extension
                if (idExt == 35) { // HE Capabilities (802.11ax)
                    st.hasHe = true;
                    parseHeCaps(b, len, st);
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
            return Math.round(mbps) + "Mbps";
        }
        return String.format(Locale.US, "%.1fMbps", mbps);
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
}
