package com.fm.files;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/** keeps the FTP server alive in the background (foreground service with a Stop button). Started / stopped from Settings. */
public class FtpService extends Service implements FtpServer.Listener {
    private static final String CH = "fm_ftp", ACT_STOP = "com.fm.files.STOP_FTP", ACT_RESTART = "com.fm.files.RESTART_FTP";
    private static final int ID = 7412;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private final Handler h = new Handler(Looper.getMainLooper());

    static void start(Context c) {
        Intent i = new Intent(c, FtpService.class);
        try { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i); }
        catch (RuntimeException e) { Utils.log(e); }   // Android 12+: not allowed from the background - no crash
    }

    /** applies new settings (port, folder, login) to a running server */
    static void restart(Context c) {
        Intent i = new Intent(c, FtpService.class).setAction(ACT_RESTART);
        try { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i); }
        catch (RuntimeException e) { Utils.log(e); }
    }

    static void stop(Context c) {
        FtpServer.stop();
        c.stopService(new Intent(c, FtpService.class));
    }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        String act = i == null ? null : i.getAction();
        if (ACT_STOP.equals(act)) { FtpServer.stop(); stopSelf(); return START_NOT_STICKY; }
        if (!goForeground()) { stopSelf(); return START_NOT_STICKY; }
        if (ACT_RESTART.equals(act)) FtpServer.stop();
        if (!FtpServer.start(this)) { stopSelf(); return START_NOT_STICKY; }
        FtpServer.addListener(this);
        lock();
        update();
        return START_NOT_STICKY;
    }

    private boolean goForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CH, "FTP server", NotificationManager.IMPORTANCE_LOW));
        try {
            Notification n = build();
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(ID, n);
            return true;
        } catch (RuntimeException e) { Utils.log(e); return false; }   // not allowed right now: stop cleanly instead of crashing
    }

    private Notification build() {
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, FtpService.class).setAction(ACT_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, ProfileActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String url = FtpServer.url(this);
        int n = FtpServer.clients();
        return new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_open)
                .setContentTitle("FTP server running")
                .setContentText((url == null ? "No Wi-Fi connection" : url) + (n > 0 ? "  •  " + n + (n == 1 ? " client" : " clients") : ""))
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_open), "Stop", stop).build())
                .build();
    }

    private void update() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        try { nm.notify(ID, build()); } catch (RuntimeException e) { Utils.log(e); }
    }

    @Override public void onFtpChanged() {
        if (!FtpServer.isRunning()) { stopSelf(); return; }
        update();
    }

    @SuppressWarnings("deprecation")
    private void lock() {
        try {
            if (wake == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fm:ftp");
                wake.setReferenceCounted(false);
            }
            if (!wake.isHeld()) wake.acquire();
            if (wifi == null) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                wifi = wm.createWifiLock(Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "fm:ftp");
                wifi.setReferenceCounted(false);
            }
            if (!wifi.isHeld()) wifi.acquire();
        } catch (RuntimeException e) { Utils.log(e); }
    }

    @Override public void onDestroy() {
        FtpServer.removeListener(this);
        h.removeCallbacksAndMessages(null);
        FtpServer.stop();
        try { if (wake != null && wake.isHeld()) wake.release(); } catch (RuntimeException ignored) { }
        try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (RuntimeException ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
