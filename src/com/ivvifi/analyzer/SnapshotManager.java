package com.ivvifi.analyzer;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Manages offline RF snapshots, drive-test tracks, and CSV/JSON/KML/GPX exports.
 */
public class SnapshotManager {

    private final List<Models.SnapshotRecord> records = new ArrayList<>();
    private final List<Models.TrackPoint> trackPoints = new ArrayList<>();
    private final SimpleDateFormat isoFmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
    private final SimpleDateFormat fileFmt = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);

    public synchronized void addSnapshot(Models.WifiConnectionInfo wifiConn,
                                         List<Models.WifiApInfo> wifiAps,
                                         Models.CellularSummary cellular,
                                         Models.GnssFixInfo gnss) {
        Models.SnapshotRecord rec = new Models.SnapshotRecord();
        rec.timestampMs = System.currentTimeMillis();
        rec.timestampIso = isoFmt.format(new Date(rec.timestampMs));
        rec.wifiConn = wifiConn;
        rec.wifiAps = wifiAps != null ? new ArrayList<>(wifiAps) : new ArrayList<>();
        rec.cellular = cellular;
        // Deep copy GNSS fix + satellites so later fixes never overwrite historical snapshots
        rec.gnss = gnss != null ? gnss.copy() : null;
        records.add(rec);
    }

    public synchronized int getSnapshotCount() {
        return records.size();
    }

    public synchronized void clearSnapshots() {
        records.clear();
    }

    public synchronized void addTrackPoint(Models.TrackPoint tp) {
        if (tp != null) trackPoints.add(tp);
    }

    public synchronized List<Models.TrackPoint> getTrackPoints() {
        return new ArrayList<>(trackPoints);
    }

    public synchronized int getTrackPointCount() {
        return trackPoints.size();
    }

    public synchronized void clearTrack() {
        trackPoints.clear();
    }

    public synchronized String buildCsvSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("timestamp,wifi_ssid,wifi_bssid,wifi_rssi_dbm,wifi_ch,wifi_bw_mhz,wifi_util_pct,wifi_ap_count,")
          .append("cell_rat,cell_override,cell_band,cell_arfcn,cell_pci,cell_id,cell_rsrp_dbm,cell_sinr_db,nr_scg_band,nr_scg_rsrp,")
          .append("lat,lon,alt_m,acc_m,sat_used,sat_visible\n");
        for (Models.SnapshotRecord r : records) {
            sb.append(csvEsc(r.timestampIso)).append(',');
            if (r.wifiConn != null && r.wifiConn.connected) {
                sb.append(csvEsc(r.wifiConn.ssid)).append(',')
                  .append(csvEsc(r.wifiConn.bssid)).append(',')
                  .append(r.wifiConn.rssiDbm).append(',')
                  .append(r.wifiConn.channel).append(',')
                  .append(r.wifiConn.channelWidthMHz).append(',')
                  .append(r.wifiConn.channelUtilPct >= 0 ? r.wifiConn.channelUtilPct : "").append(',');
            } else {
                sb.append(",,,,,,,");
            }
            sb.append(r.wifiAps.size()).append(',');
            if (r.cellular != null && r.cellular.servingCell != null) {
                Models.CellData c = r.cellular.servingCell;
                sb.append(csvEsc(c.rat)).append(',')
                  .append(csvEsc(r.cellular.overrideNetTypeStr)).append(',')
                  .append(csvEsc(c.band)).append(',')
                  .append(c.arfcn).append(',')
                  .append(c.pci).append(',')
                  .append(c.cellId).append(',')
                  .append(validInt(c.rsrp)).append(',')
                  .append(validInt(c.sinr)).append(',');
                if (r.cellular.nrScgCell != null) {
                    sb.append(csvEsc(r.cellular.nrScgCell.band)).append(',')
                      .append(validInt(r.cellular.nrScgCell.rsrp)).append(',');
                } else {
                    sb.append(",,");
                }
            } else {
                sb.append(",,,,,,,,,,");
            }
            if (r.gnss != null && r.gnss.hasFix) {
                sb.append(String.format(Locale.US, "%.6f,%.6f,%.1f,%.1f,%d,%d",
                        r.gnss.latitude, r.gnss.longitude, r.gnss.altitudeM,
                        r.gnss.accuracyM, r.gnss.satUsed, r.gnss.satVisible));
            } else {
                sb.append(",,,,,");
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public synchronized String buildJsonReport(Context ctx) {
        String ver = getAppVersion(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"app\": \"iVViFi\",\n  \"version\": \"").append(jsonEsc(ver))
          .append("\",\n  \"snapshotCount\": ").append(records.size())
          .append(",\n  \"trackPointCount\": ").append(trackPoints.size())
          .append(",\n  \"snapshots\": [\n");
        for (int i = 0; i < records.size(); i++) {
            Models.SnapshotRecord r = records.get(i);
            sb.append("    {\"timestamp\": \"").append(jsonEsc(r.timestampIso)).append("\"");
            if (r.wifiConn != null) {
                sb.append(", \"wifi\": {\"connected\": ").append(r.wifiConn.connected)
                  .append(", \"ssid\": \"").append(jsonEsc(r.wifiConn.ssid))
                  .append("\", \"bssid\": \"").append(jsonEsc(r.wifiConn.bssid))
                  .append("\", \"rssi\": ").append(r.wifiConn.rssiDbm)
                  .append(", \"channel\": ").append(r.wifiConn.channel)
                  .append(", \"channelUtilPct\": ").append(r.wifiConn.channelUtilPct)
                  .append(", \"stationCount\": ").append(r.wifiConn.stationCount)
                  .append(", \"apCount\": ").append(r.wifiAps.size()).append("}");
            }
            if (r.cellular != null && r.cellular.servingCell != null) {
                Models.CellData c = r.cellular.servingCell;
                sb.append(", \"cellular\": {\"rat\": \"").append(jsonEsc(c.rat))
                  .append("\", \"overrideType\": \"").append(jsonEsc(r.cellular.overrideNetTypeStr))
                  .append("\", \"band\": \"").append(jsonEsc(c.band))
                  .append("\", \"arfcn\": ").append(c.arfcn)
                  .append(", \"pci\": ").append(c.pci)
                  .append(", \"cellId\": ").append(c.cellId)
                  .append(", \"rsrp\": ").append(c.rsrp == Integer.MAX_VALUE ? "null" : c.rsrp)
                  .append(", \"sinr\": ").append(c.sinr == Integer.MAX_VALUE ? "null" : c.sinr);
                if (r.cellular.nrScgCell != null) {
                    Models.CellData n = r.cellular.nrScgCell;
                    sb.append(", \"nrScg\": {\"band\": \"").append(jsonEsc(n.band))
                      .append("\", \"pci\": ").append(n.pci)
                      .append(", \"rsrp\": ").append(n.rsrp == Integer.MAX_VALUE ? "null" : n.rsrp).append("}");
                }
                sb.append(", \"neighbors\": ").append(r.cellular.neighborCells.size()).append("}");
            }
            if (r.gnss != null && r.gnss.hasFix) {
                sb.append(String.format(Locale.US,
                        ", \"gnss\": {\"lat\": %.6f, \"lon\": %.6f, \"alt\": %.1f, \"acc\": %.1f, \"satUsed\": %d, \"pdop\": \"%s\"}",
                        r.gnss.latitude, r.gnss.longitude, r.gnss.altitudeM, r.gnss.accuracyM,
                        r.gnss.satUsed, jsonEsc(r.gnss.pdop)));
            }
            sb.append("}").append(i < records.size() - 1 ? ",\n" : "\n");
        }
        sb.append("  ]\n}\n");
        return sb.toString();
    }

    public synchronized String buildKmlTrack() {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
          .append("<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n")
          .append("  <name>iVViFi Drive-Test Track</name>\n")
          .append("  <Placemark><name>RF Route</name><LineString><altitudeMode>clampToGround</altitudeMode><coordinates>\n");
        for (Models.TrackPoint p : trackPoints) {
            sb.append(String.format(Locale.US, "    %.6f,%.6f,%.1f\n", p.lon, p.lat, p.altM));
        }
        sb.append("  </coordinates></LineString></Placemark>\n");
        for (int i = 0; i < trackPoints.size(); i++) {
            Models.TrackPoint p = trackPoints.get(i);
            String desc = "RAT:" + safe(p.cellRat)
                    + " RSRP:" + (p.cellRsrp == Integer.MAX_VALUE ? "--" : p.cellRsrp + "dBm")
                    + " PCI:" + p.cellPci
                    + " WiFi:" + safe(p.wifiSsid) + " (" + p.wifiRssi + "dBm)";
            sb.append("  <Placemark><name>P").append(i + 1).append("</name>")
              .append("<description>").append(xmlEsc(desc)).append("</description>")
              .append("<Point><coordinates>")
              .append(String.format(Locale.US, "%.6f,%.6f,%.1f", p.lon, p.lat, p.altM))
              .append("</coordinates></Point></Placemark>\n");
        }
        sb.append("</Document>\n</kml>\n");
        return sb.toString();
    }

    public synchronized String buildGpxTrack() {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
          .append("<gpx version=\"1.1\" creator=\"iVViFi\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
          .append("  <trk><name>iVViFi Track</name><trkseg>\n");
        for (Models.TrackPoint p : trackPoints) {
            String desc = "RAT=" + safe(p.cellRat)
                    + " RSRP=" + (p.cellRsrp == Integer.MAX_VALUE ? "--" : p.cellRsrp)
                    + " WiFi=" + safe(p.wifiSsid) + "(" + p.wifiRssi + ")";
            sb.append(String.format(Locale.US, "    <trkpt lat=\"%.6f\" lon=\"%.6f\"><ele>%.1f</ele><desc>%s</desc></trkpt>\n",
                    p.lat, p.lon, p.altM, xmlEsc(desc)));
        }
        sb.append("  </trkseg></trk>\n</gpx>\n");
        return sb.toString();
    }

    public Models.ExportResult exportText(Context ctx, String prefix, String ext, String mime, String content) {
        return exportBytes(ctx, prefix, ext, mime, content.getBytes(StandardCharsets.UTF_8));
    }

    public static Models.ExportResult exportBytes(Context ctx, String prefix, String ext, String mime, byte[] bytes) {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String fileName = prefix + "_" + ts + "." + ext;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                Models.ExportResult msRes = Api29MediaStoreHelper.saveToDownloads(ctx, fileName, mime, bytes);
                if (msRes != null) return msRes;
            }
            File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
            if (dir == null) dir = ctx.getFilesDir();
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(bytes);
            }
            return new Models.ExportResult(true, out.getAbsolutePath(), null, mime);
        } catch (Throwable t) {
            DiagLog.warn("Export", "导出文件失败: " + fileName, t);
            return new Models.ExportResult(false, "导出失败: " + t.getMessage(), null, mime);
        }
    }

    public static String getAppVersion(Context ctx) {
        if (ctx == null) return "0.1.6";
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (pi != null && pi.versionName != null && !pi.versionName.isEmpty()) {
                return pi.versionName;
            }
        } catch (Throwable ignored) {}
        return "0.1.6";
    }

    public static String xmlEsc(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': out.append("&amp;"); break;
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '"': out.append("&quot;"); break;
                case '\'': out.append("&apos;"); break;
                default: out.append(c); break;
            }
        }
        return out.toString();
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }

    private String validInt(int v) {
        return v == Integer.MAX_VALUE ? "" : String.valueOf(v);
    }

    private String csvEsc(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private String jsonEsc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
    }

    /** Isolated API 29+ MediaStore.Downloads helper. */
    private static final class Api29MediaStoreHelper {
        static Models.ExportResult saveToDownloads(Context ctx, String fileName, String mime, byte[] bytes) throws Exception {
            if (Build.VERSION.SDK_INT < 29) return null;
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/iVViFi");
            ContentResolver cr = ctx.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os != null) os.write(bytes);
            }
            return new Models.ExportResult(true, "Download/iVViFi/" + fileName, uri, mime);
        }
    }
}
