package com.fm.files;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** keeps the local web server alive while Chrome shows the page; stops after 30 minutes without a request, or from the notification */
public class WebServerService extends Service {
    private static final String CH = "fm_web", ACT_STOP = "com.fm.files.STOP_WEB";
    private static final int ID = 7411;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (!LocalWeb.isRunning() || LocalWeb.idle()) { stopSelf(); return; }
            h.postDelayed(this, 60_000);
        }
    };

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        if (i != null && ACT_STOP.equals(i.getAction())) { LocalWeb.stop(); stopSelf(); return START_NOT_STICKY; }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CH, "Local web server", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, WebServerService.class).setAction(ACT_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_open)
                .setContentTitle("Local server running")
                .setContentText("localhost:" + LocalWeb.port() + " - HTML pages open in Chrome")
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_open), "Stop", stop).build())
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(ID, n);
        } catch (RuntimeException e) { Utils.log(e); stopSelf(); return START_NOT_STICKY; }   // not allowed right now: stop cleanly instead of crashing
        h.removeCallbacks(watch);
        h.postDelayed(watch, 60_000);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        LocalWeb.stop();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
