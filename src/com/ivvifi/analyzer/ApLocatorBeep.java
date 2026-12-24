package com.ivvifi.analyzer;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/**
 * Pure native PCM acoustic Geiger-counter locator for hunting a target BSSID.
 * Maps RSSI (-95..-30 dBm) to pulse cadence (900..120 ms) and pitch (440..1320 Hz).
 */
public final class ApLocatorBeep {

    private static final int SAMPLE_RATE = 22050;
    private static final int TONE_MS = 45;
    private static final int TONE_SAMPLES = (SAMPLE_RATE * TONE_MS) / 1000;

    private static volatile boolean running = false;
    private static volatile String targetBssid = "";
    private static volatile String targetSsid = "";
    private static volatile int currentRssi = -90;
    private static volatile Thread worker;

    private ApLocatorBeep() {}

    public static synchronized void start(String bssid, String ssid, int rssiDbm) {
        stop();
        if (bssid == null || bssid.isEmpty()) return;
        targetBssid = bssid.toUpperCase();
        targetSsid = ssid != null ? ssid : "";
        currentRssi = clampRssi(rssiDbm);
        running = true;
        worker = new Thread(ApLocatorBeep::loop, "iVViFi-Locator");
        worker.setDaemon(true);
        worker.start();
    }

    public static void updateFromList(java.util.List<Models.WifiApInfo> aps) {
        if (!running || aps == null || targetBssid.isEmpty()) return;
        for (Models.WifiApInfo ap : aps) {
            if (ap != null && targetBssid.equalsIgnoreCase(ap.bssid)) {
                currentRssi = ap.stale ? -98 : clampRssi(ap.rssiDbm);
                return;
            }
        }
        currentRssi = -98;
    }

    public static void updateRssi(String bssid, int rssiDbm) {
        if (!running || bssid == null || !targetBssid.equalsIgnoreCase(bssid)) return;
        currentRssi = clampRssi(rssiDbm);
    }

    public static synchronized void stop() {
        running = false;
        targetBssid = "";
        targetSsid = "";
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
    }

    public static boolean isActive() {
        return running;
    }

    public static boolean isTargeting(String bssid) {
        return running && bssid != null && targetBssid.equalsIgnoreCase(bssid);
    }

    public static String getTargetBssid() {
        return targetBssid;
    }

    public static String getTargetLabel() {
        if (!running) return "";
        String name = targetSsid.isEmpty() ? targetBssid : targetSsid;
        return name + " (" + currentRssi + " dBm)";
    }

    private static int clampRssi(int rssi) {
        return Math.max(-98, Math.min(-25, rssi));
    }

    private static void loop() {
        final Thread self = Thread.currentThread();
        AudioTrack track = null;
        short[] pcm = new short[TONE_SAMPLES];
        try {
            int minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufBytes = Math.max(minBuf, TONE_SAMPLES * 2 * 2);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track.play();
            while (running && worker == self && !self.isInterrupted()) {
                int rssi = currentRssi;
                // Normalize -95..-30 dBm -> 0.0..1.0
                double norm = Math.max(0.0, Math.min(1.0, (rssi + 95.0) / 65.0));
                double freqHz = 440.0 + norm * 880.0;
                long intervalMs = Math.round(900.0 - norm * 780.0);
                if (rssi <= -96) {
                    freqHz = 300.0;
                    intervalMs = 1100L;
                }
                fillSineBurst(pcm, freqHz);
                track.write(pcm, 0, pcm.length);
                Thread.sleep(intervalMs);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable ignored) {
        } finally {
            if (track != null) {
                try { track.stop(); } catch (Throwable ignored) {}
                try { track.release(); } catch (Throwable ignored) {}
            }
            synchronized (ApLocatorBeep.class) {
                if (worker == self) {
                    running = false;
                    worker = null;
                }
            }
        }
    }

    private static void fillSineBurst(short[] pcm, double freqHz) {
        int fade = Math.min(110, pcm.length / 4); // ~5 ms envelope
        double step = 2.0 * Math.PI * freqHz / SAMPLE_RATE;
        for (int i = 0; i < pcm.length; i++) {
            double env = 1.0;
            if (i < fade) env = (double) i / fade;
            else if (i > pcm.length - fade) env = (double) (pcm.length - i) / fade;
            pcm[i] = (short) Math.round(Math.sin(i * step) * env * 14000.0);
        }
    }
}
