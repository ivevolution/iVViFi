package com.ivvifi.analyzer;

import android.net.Uri;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Complete data models for iVViFi.
 */
public final class Models {

    private Models() {}

    public static class WifiApInfo {
        public String ssid = "";
        public String bssid = "";
        public String vendor = "";
        public int rssiDbm = -100;
        public int frequencyMHz = 0;
        public int centerFreqMHz = 0;
        public int channel = 0;
        public int channelWidthMHz = 20;
        public String band = "2.4G";
        public String standard = "802.11";
        public String security = "Open";
        public String extraFlags = "";
        public String capabilities = "";
        public boolean isConnected = false;
        // IEEE 802.11 IE 11 (QBSS Load) & IE 70/127 (802.11k/v)
        public int stationCount = -1;       // -1 if unavailable
        public int channelUtilPct = -1;     // 0..100, -1 if unavailable
        public boolean has11k = false;
        public boolean has11v = false;
        public boolean has11r = false;

        // Extended 802.11 IE & diagnostic metadata
        public String apName = "";
        public String apModel = "";
        public String annotation = "";
        public int signalPct = 0;
        public int centerChannel = 0;
        public String secondaryChannel = "--";
        public String guardInterval = "--";
        public int spatialStreams = 0;
        public double minMcsRateMbps = 0;
        public double maxMcsRateMbps = 0;
        public String supportedRates = "";
        public String extSupportedRates = "";
        public String basicRateSet = "";
        public String type80211 = "";
        public String amendments = "";
        public String wifiGeneration = "";
        public String countryCode = "";
        public String bssType = "";
        public String groupCipher = "";
        public String pairwiseCipher = "";
        public String akmSuite = "";
        public String pmfStatus = "";
        public int maxPowerDbm = Integer.MIN_VALUE;

        // Session lifecycle, RSSI stability, and physical AP grouping
        public long firstSeenMs = 0L;
        public long lastSeenMs = 0L;
        public int detectCount = 1;
        public int minRssiDbm = -100;
        public int maxRssiDbm = -100;
        public int avgRssiDbm = -100;
        public boolean stale = false;
        public int macGroupId = 0;
        public int detectPct = 0;
        public int sessionScans = 0;
        public String channelRange = "";
        public String mldMac = "";
        public int mloLinkId = -1;
        public int mloAffiliatedCount = 0;
        public boolean has80211mc = false;
        public List<RawIeEntry> rawIes = null;
        public int bssColor = 0;
        public boolean bssColorDisabled = false;
        public boolean bssColorConflict = false;
        public String rsnxFlags = "";
        public boolean wpsLocked = false;
        public boolean erpProtection = false;
        public boolean hasRnr6g = false;
        public boolean hasMultiBssid = false;
        public int ieCount = 0;
        public int ieTotalBytes = 0;
        public String diagBadges = "";
        public int puncturedBitmap = 0;
        public String spatialReuseInfo = "";
    }

    public static final class WifiEnvEvent {
        public final long wallMs;
        public final String type;
        public final String bssid;
        public final String ssid;
        public final String detail;

        public WifiEnvEvent(long wallMs, String type, String bssid, String ssid, String detail) {
            this.wallMs = wallMs;
            this.type = type;
            this.bssid = bssid;
            this.ssid = ssid;
            this.detail = detail;
        }
    }

    public static final class RawIeEntry {
        public final int id;
        public final int idExt;
        public final byte[] payload;

        public RawIeEntry(int id, int idExt, byte[] payload) {
            this.id = id;
            this.idExt = idExt;
            this.payload = payload;
        }
    }

    public static class WifiConnectionInfo {
        public boolean connected = false;
        public String ssid = "未连接";
        public String bssid = "--";
        public String vendor = "";
        public int rssiDbm = -100;
        public int frequencyMHz = 0;
        public int channel = 0;
        public int channelWidthMHz = 20;
        public String band = "--";
        public String standard = "--";
        public int linkSpeedMbps = 0;
        public int txLinkSpeedMbps = 0;
        public int rxLinkSpeedMbps = 0;
        public String ipv4 = "--";
        public String ipv6 = "--";
        public String gateway = "--";
        public String dns = "--";
        public String security = "--";
        public int stationCount = -1;
        public int channelUtilPct = -1;
        public int maxSupportedTxMbps = 0;
        public int maxSupportedRxMbps = 0;
        public String mldMac = "";
        public int mloLinkId = -1;
    }

    public static class WifiRoamEvent {
        public String timeStr;
        public String type;
        public String detail;
        public int rssiBefore;
        public int rssiAfter;
    }

    public static class HeatmapSample {
        public float normX;
        public float normY;
        public int rssiDbm;
        public String ssid = "";
        public String bssid = "";
        public int channel = 0;
        public Map<String, Integer> allApRssi = new LinkedHashMap<>();

        public int rssiForTarget(String targetBssid) {
            if (targetBssid == null || targetBssid.isEmpty() || "CONNECTED".equals(targetBssid)) {
                return rssiDbm;
            }
            Integer v = allApRssi.get(targetBssid.toUpperCase());
            return v != null ? v : -100;
        }
    }

    public static class CellData {
        public boolean registered = false;
        public String rat = "UNKNOWN";
        public String operator = "--";
        public String plmn = "--";
        public String band = "--";
        public double dlFreqMHz = 0;
        public double ulFreqMHz = 0;
        public String duplex = "";
        public int arfcn = -1;
        public int pci = -1;
        public long cellId = -1;
        public int enbId = -1;
        public int sectorId = -1;
        public int tac = -1;
        public int bandwidthKhz = -1;
        public int rsrp = Integer.MAX_VALUE;
        public int rsrq = Integer.MAX_VALUE;
        public int sinr = Integer.MAX_VALUE;
        public int csiRsrp = Integer.MAX_VALUE;
        public int csiSinr = Integer.MAX_VALUE;
        public int cqi = Integer.MAX_VALUE;
        public int rssi = Integer.MAX_VALUE;
        public int timingAdvance = Integer.MAX_VALUE;
        public int asu = -1;
        public int level = 0;
    }

    public static class CellEvent {
        public String timeStr;
        public String type;
        public String detail;
        public String gpsCoords;
    }

    public static class CellularSummary {
        public String operatorName = "--";
        public String simOperator = "--";
        public String simCountry = "--";
        public String simPlmn = "";
        public String networkTypeStr = "--";
        public String overrideNetTypeStr = ""; // 5G NSA / 5G SA / 5G+ mmWave / LTE-CA
        public String dataStateStr = "--";
        public String caBandwidths = "";
        public boolean isRoaming = false;
        public int activeSimCount = 0;
        public CellData servingCell = null;
        public CellData nrScgCell = null; // 5G NSA EN-DC SCG secondary serving cell
        public List<CellData> neighborCells = new ArrayList<>();
        public String statusNote = "";
        public long dataTimestampMs = 0L;
    }

    public static class GnssSatInfo {
        public int svid;
        public int constellationType;
        public String constellationName;
        public float cn0DbHz;
        public float elevationDeg;
        public float azimuthDeg;
        public boolean usedInFix;
        public boolean hasEphemeris;
        public boolean hasAlmanac;
        public float carrierFreqMHz;

        public GnssSatInfo copy() {
            GnssSatInfo c = new GnssSatInfo();
            c.svid = this.svid;
            c.constellationType = this.constellationType;
            c.constellationName = this.constellationName;
            c.cn0DbHz = this.cn0DbHz;
            c.elevationDeg = this.elevationDeg;
            c.azimuthDeg = this.azimuthDeg;
            c.usedInFix = this.usedInFix;
            c.hasEphemeris = this.hasEphemeris;
            c.hasAlmanac = this.hasAlmanac;
            c.carrierFreqMHz = this.carrierFreqMHz;
            return c;
        }
    }

    public static class GnssFixInfo {
        public boolean hasFix = false;
        public double latitude = 0;
        public double longitude = 0;
        public double altitudeM = 0;
        public float accuracyM = 0;
        public float verticalAccuracyM = 0;
        public float speedMps = 0;
        public float bearingDeg = 0;
        public long timeMs = 0;
        public String provider = "--";
        public String pdop = "--";
        public String hdop = "--";
        public String vdop = "--";
        public int ttffMs = -1;
        public int satVisible = 0;
        public int satUsed = 0;
        public List<GnssSatInfo> satellites = new ArrayList<>();

        public GnssFixInfo copy() {
            GnssFixInfo c = new GnssFixInfo();
            c.hasFix = this.hasFix;
            c.latitude = this.latitude;
            c.longitude = this.longitude;
            c.altitudeM = this.altitudeM;
            c.accuracyM = this.accuracyM;
            c.verticalAccuracyM = this.verticalAccuracyM;
            c.speedMps = this.speedMps;
            c.bearingDeg = this.bearingDeg;
            c.timeMs = this.timeMs;
            c.provider = this.provider;
            c.pdop = this.pdop;
            c.hdop = this.hdop;
            c.vdop = this.vdop;
            c.ttffMs = this.ttffMs;
            c.satVisible = this.satVisible;
            c.satUsed = this.satUsed;
            c.satellites = new ArrayList<>(this.satellites.size());
            for (GnssSatInfo s : this.satellites) {
                c.satellites.add(s.copy());
            }
            return c;
        }
    }

    public static class TrackPoint {
        public long timeMs;
        public double lat;
        public double lon;
        public double altM;
        public float accM;
        public int cellRsrp = Integer.MAX_VALUE;
        public String cellRat = "";
        public int cellPci = -1;
        public int wifiRssi = -127;
        public String wifiSsid = "";
    }

    public static class SnapshotRecord {
        public long timestampMs;
        public String timestampIso;
        public WifiConnectionInfo wifiConn;
        public List<WifiApInfo> wifiAps = new ArrayList<>();
        public CellularSummary cellular;
        public GnssFixInfo gnss;
    }

    public static class DeviceSnapshot {
        public Map<String, String> system = new LinkedHashMap<>();
        public Map<String, String> cpu = new LinkedHashMap<>();
        public Map<String, String> memoryDisplay = new LinkedHashMap<>();
        public Map<String, String> battery = new LinkedHashMap<>();
        public Map<String, String> rfCaps = new LinkedHashMap<>();
        public List<String> interfaces = new ArrayList<>();
        public List<String> sensors = new ArrayList<>();
    }

    public static class ExportResult {
        public final boolean success;
        public final String displayPath;
        public final Uri shareUri;
        public final String mimeType;

        public ExportResult(boolean success, String displayPath, Uri shareUri, String mimeType) {
            this.success = success;
            this.displayPath = displayPath;
            this.shareUri = shareUri;
            this.mimeType = mimeType;
        }
    }
}
