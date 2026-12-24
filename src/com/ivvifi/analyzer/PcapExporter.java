package com.ivvifi.analyzer;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Synthesizes standard Libpcap (IEEE 802.11 Radiotap, link-type 127) files
 * containing 802.11 Beacon frames reconstructed from scanned AP metadata and raw IEs.
 */
public final class PcapExporter {

    private static final int PCAP_MAGIC = 0xa1b2c3d4;
    private static final int LINKTYPE_IEEE802_11_RADIOTAP = 127;

    private PcapExporter() {}

    public static byte[] buildBeaconPcap(List<Models.WifiApInfo> aps) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
        // Global Libpcap Header (24 bytes, little-endian)
        writeIntLE(out, PCAP_MAGIC);
        writeShortLE(out, 2);      // version_major
        writeShortLE(out, 4);      // version_minor
        writeIntLE(out, 0);        // thiszone
        writeIntLE(out, 0);        // sigfigs
        writeIntLE(out, 65535);    // snaplen
        writeIntLE(out, LINKTYPE_IEEE802_11_RADIOTAP);

        if (aps != null) {
            long fallbackMs = System.currentTimeMillis();
            for (Models.WifiApInfo ap : aps) {
                if (ap == null) continue;
                byte[] pkt = buildSingleBeaconPacket(ap);
                long tsMs = ap.lastSeenMs > 0L ? ap.lastSeenMs : fallbackMs;
                int tsSec = (int) (tsMs / 1000L);
                int tsUsec = (int) ((tsMs % 1000L) * 1000L);
                // Packet record header (16 bytes)
                writeIntLE(out, tsSec);
                writeIntLE(out, tsUsec);
                writeIntLE(out, pkt.length);
                writeIntLE(out, pkt.length);
                out.write(pkt, 0, pkt.length);
            }
        }
        return out.toByteArray();
    }

    private static byte[] buildSingleBeaconPacket(Models.WifiApInfo ap) {
        ByteArrayOutputStream pkt = new ByteArrayOutputStream(256);

        // 1. Radiotap Header (13 bytes: 8B base + 4B Channel + 1B dBm Signal)
        // Present flags: bit 3 (Channel = 0x0008) | bit 5 (dBm Antenna Signal = 0x0020) = 0x00000028
        pkt.write(0); // version
        pkt.write(0); // pad
        writeShortLE(pkt, 13); // header length
        writeIntLE(pkt, 0x00000028); // present flags
        int freq = ap.frequencyMHz > 0 ? ap.frequencyMHz : 2412;
        int chanFlags = freq >= 5000 ? 0x0140 : 0x00A0; // 5/6GHz OFDM or 2.4GHz CCK+OFDM
        writeShortLE(pkt, freq);
        writeShortLE(pkt, chanFlags);
        pkt.write((byte) Math.max(-127, Math.min(0, ap.rssiDbm)));

        // 2. IEEE 802.11 Beacon MAC Header (24 bytes)
        pkt.write(0x80); // Frame Control: Management / Beacon
        pkt.write(0x00);
        writeShortLE(pkt, 0); // Duration
        // DA: Broadcast FF:FF:FF:FF:FF:FF
        for (int i = 0; i < 6; i++) pkt.write(0xFF);
        byte[] bssid = parseMacBytes(ap.bssid);
        pkt.write(bssid, 0, 6); // SA
        pkt.write(bssid, 0, 6); // BSSID
        writeShortLE(pkt, 0);   // Sequence Control

        // 3. Beacon Fixed Parameters (12 bytes)
        long tsfUs = (ap.lastSeenMs > 0L ? ap.lastSeenMs : System.currentTimeMillis()) * 1000L;
        writeLongLE(pkt, tsfUs);
        writeShortLE(pkt, 100); // Beacon Interval (100 TU)
        int capInfo = 0x0001;   // ESS
        if (ap.security != null && !"Open".equalsIgnoreCase(ap.security)) {
            capInfo |= 0x0010;  // Privacy
        }
        writeShortLE(pkt, capInfo);

        // 4. Tagged Parameters (Information Elements)
        boolean hasSsidIe = false;
        if (ap.rawIes != null && !ap.rawIes.isEmpty()) {
            for (Models.RawIeEntry ie : ap.rawIes) {
                if (ie.id == 0) {
                    hasSsidIe = true;
                    break;
                }
            }
        }
        if (!hasSsidIe) {
            byte[] ssidBytes = (ap.ssid == null || "<隐藏网络>".equals(ap.ssid))
                    ? new byte[0] : ap.ssid.getBytes(StandardCharsets.UTF_8);
            int len = Math.min(32, ssidBytes.length);
            pkt.write(0);
            pkt.write(len);
            pkt.write(ssidBytes, 0, len);
        }

        if (ap.rawIes != null && !ap.rawIes.isEmpty()) {
            for (Models.RawIeEntry ie : ap.rawIes) {
                byte[] payload = ie.payload != null ? ie.payload : new byte[0];
                if (ie.id == 255) {
                    int totalLen = Math.min(255, 1 + payload.length);
                    pkt.write(255);
                    pkt.write(totalLen);
                    pkt.write(ie.idExt & 0xFF);
                    if (totalLen > 1) pkt.write(payload, 0, totalLen - 1);
                } else {
                    int len = Math.min(255, payload.length);
                    pkt.write(ie.id & 0xFF);
                    pkt.write(len);
                    if (len > 0) pkt.write(payload, 0, len);
                }
            }
        } else if (ap.channel > 0 && ap.channel <= 255) {
            // Minimal DS Parameter Set IE when raw IEs are unavailable (Android < 11)
            pkt.write(3);
            pkt.write(1);
            pkt.write(ap.channel & 0xFF);
        }

        return pkt.toByteArray();
    }

    private static byte[] parseMacBytes(String mac) {
        byte[] out = new byte[6];
        if (mac == null) return out;
        String[] parts = mac.split("[:\\-]");
        if (parts.length != 6) return out;
        for (int i = 0; i < 6; i++) {
            try {
                out[i] = (byte) Integer.parseInt(parts[i], 16);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static void writeShortLE(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
    }

    private static void writeIntLE(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 24) & 0xFF);
    }

    private static void writeLongLE(ByteArrayOutputStream out, long v) {
        for (int i = 0; i < 8; i++) {
            out.write((int) ((v >>> (i * 8)) & 0xFFL));
        }
    }
}
