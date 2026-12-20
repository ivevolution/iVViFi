package com.ivvifi.analyzer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Foreground service for background drive-test track recording and continuous
 * cellular handoff / Wi-Fi roaming monitoring.
 * Compliant with Android 14+ (API 34+) explicit FOREGROUND_SERVICE_TYPE_LOCATION.
 */
public class TrackingForegroundService extends Service {

    public static final String ACTION_START = "com.ivvifi.analyzer.ACTION_START_TRACKING";
    public static final String ACTION_UPDATE = "com.ivvifi.analyzer.ACTION_UPDATE_TRACKING";
    public static final String ACTION_STOP = "com.ivvifi.analyzer.ACTION_STOP_TRACKING";
    public static final String EXTRA_STATUS = "status_text";

    private static final String CHANNEL_ID = "ivvifi_tracking_channel";
    private static final int NOTIFICATION_ID = 2201;

    private static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    public static void startOrUpdate(Context ctx, String statusText) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(ctx, TrackingForegroundService.class);
            i.setAction(running ? ACTION_UPDATE : ACTION_START);
            i.putExtra(EXTRA_STATUS, statusText);
            if (!running && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            DiagLog.warn("FgService", "启动/更新前台服务失败", t);
        }
    }

    public static void stop(Context ctx) {
        if (ctx == null || !running) return;
        try {
            Intent i = new Intent(ctx, TrackingForegroundService.class);
            i.setAction(ACTION_STOP);
            ctx.startService(i);
        } catch (Throwable t) {
            DiagLog.warn("FgService", "停止前台服务失败", t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            running = false;
            try {
                stopForeground(true);
            } catch (Throwable ignored) {}
            stopSelf();
            return START_NOT_STICKY;
        }

        String status = intent != null ? intent.getStringExtra(EXTRA_STATUS) : null;
        if (status == null || status.isEmpty()) {
            status = "后台离线射频监测与轨迹记录运行中";
        }

        Notification notif = buildNotification(status);
        try {
            if (!running) {
                if (Build.VERSION.SDK_INT >= 34) {
                    Api34ServiceHelper.startForegroundLocation(this, NOTIFICATION_ID, notif);
                } else {
                    startForeground(NOTIFICATION_ID, notif);
                }
                running = true;
            } else {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(NOTIFICATION_ID, notif);
            }
        } catch (Throwable t) {
            DiagLog.warn("FgService", "startForeground 异常", t);
            running = false;
            stopSelf();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "iVViFi 后台监测", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("保持锁屏或切后台时 GNSS 轨迹记录、基站切换与 Wi-Fi 漫游持续采集");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String statusText) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        return b.setContentTitle("iVViFi 运行中")
                .setContentText(statusText)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    /** Isolated API 34+ helper to prevent ART verification failures on API 26..33. */
    private static final class Api34ServiceHelper {
        static void startForegroundLocation(Service s, int id, Notification n) {
            if (Build.VERSION.SDK_INT >= 34) {
                s.startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            }
        }
    }
}
