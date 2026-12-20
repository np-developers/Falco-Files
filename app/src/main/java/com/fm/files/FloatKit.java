package com.fm.files;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.LocusId;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.app.Person;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.provider.Settings;
import android.view.WindowManager;
import android.widget.Toast;

/**
 * Floating window = Android's own BUBBLE (official API: Notification.BubbleMetadata). The system draws the bubble and its window; the app
 * only asks for it. Nothing is faked: no see-through theme, no dark layer, no title bar or window drawn by the app.
 *  - open(): long press on the eagle in Home posts the bubble (auto-expanded) and sends the full-screen app back, so the app that was open before
 *    shows again with the bubble floating above it. Tap outside the bubble = it folds into its small round icon and the other app is usable.
 *    Tap the icon = it opens again exactly where it was.
 *  - the bubble's window is the same Home screen (BubbleMainActivity); every screen opened from it stays inside the bubble.
 *  - shrink(): if the system gives the screens a window smaller than the display in both directions, the UI is scaled down by the same ratio
 *    (density), so the layout is the full-screen layout, only smaller (used by Utils.noSplitLand).
 * The bubble's size is chosen by the system (nearly full width, the height asked for below), the app cannot move or resize it.
 */
final class FloatKit {
    private FloatKit() { }

    private static final String CH = "float_bubble4", SHORTCUT = "falco_files_bubble";
    private static final int NOTIF_ID = 4711, PERM_REQ = 79;
    private static final float MIN_SCALE = 0.35f;   // smallest scale of a shrunk window (stays readable)
    private static final int HEIGHT_DP = 640;       // height asked for the bubble (the system keeps it on the screen)

    /** the window is smaller than the display in BOTH directions (split screen always spans a whole side, so it does not count) */
    static boolean isSmall(Context c) {
        try {
            if (Build.VERSION.SDK_INT < 30) return false;
            WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return false;
            Rect cur = wm.getCurrentWindowMetrics().getBounds(), max = wm.getMaximumWindowMetrics().getBounds();
            return cur.width() < max.width() * 0.9f && cur.height() < max.height() * 0.9f;
        } catch (Throwable t) { Utils.log(t); return false; }
    }

    /** the bubble's round icon: the Falco eagle (same as the app heading and the tour) on the theme surface, inside the adaptive safe zone */
    private static Bitmap appIcon(Context c) {
        int px = Math.round(c.getResources().getDisplayMetrics().density * 108);
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        cv.drawColor(Utils.surface(c));                // the system cuts it to a circle (c must be a themed screen: the eagle colours come from the theme, an app context draws it blank)
        Drawable d = androidx.core.content.ContextCompat.getDrawable(c, R.drawable.ic_storage_art);
        if (d != null) {
            d = d.mutate();
            int e = Math.round(px * 0.62f), o = (px - e) / 2;   // inside the 66/108 safe zone
            d.setBounds(o, o, o + e, o + e);
            d.draw(cv);
        }
        return b;
    }

    /** removes the bubble's notification (the bubble was closed) */
    static void dropNotification(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Throwable t) { Utils.log(t); }
    }

    private static void say(Context c, String s) { Toast.makeText(c.getApplicationContext(), s, Toast.LENGTH_LONG).show(); }

    /** opens the first settings page this phone really has (some makers do not ship the exact bubble page): the most specific first */
    private static void openFirst(Activity a, Intent... pages) {
        for (Intent i : pages) {
            if (i == null) continue;
            try { a.startActivity(i); return; }
            catch (Throwable t) { Utils.log(t); }
        }
        say(a, "Open Settings > Apps > Falco Files > Notifications and turn Bubbles on.");
    }

    /** long press on the eagle: the app goes into the bubble */
    static void open(final Activity a) {
        try {
            if (a instanceof BubbleMainActivity) return;
            if (Build.VERSION.SDK_INT < 30) { say(a, "Floating window (bubble) needs Android 11 or newer."); return; }
            if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, PERM_REQ);   // a bubble is a notification: it needs this
                say(a, "Allow notifications, then long press the eagle again.");
                return;
            }
            final Context app = a.getApplicationContext();
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            nm.deleteNotificationChannel("float_bubble"); nm.deleteNotificationChannel("float_bubble2"); nm.deleteNotificationChannel("float_bubble3");   // old channels (a fresh one starts with Bubbles allowed)
               // v313 channel (low importance): a bubble needs a normal one
            NotificationChannel ch = nm.getNotificationChannel(CH);
            if (ch == null) {   // made first, so the system's bubble settings page already lists it
                ch = new NotificationChannel(CH, "Floating window", NotificationManager.IMPORTANCE_DEFAULT);   // normal (a bubble needs it) but silent: no sound, no pop-up banner, no badge, nothing on the lock screen
                ch.setAllowBubbles(true);
                ch.setSound(null, null);
                ch.enableVibration(false);
                ch.setShowBadge(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
                nm.createNotificationChannel(ch);
                ch = nm.getNotificationChannel(CH);
            }
            final String pkg = app.getPackageName();
            if (!nm.areBubblesAllowed()) {   // the app-wide switch (Settings > Notifications > Bubbles) is off
                say(a, "Turn Bubbles on for this app, then long press the eagle again.");
                openFirst(a,
                        Build.VERSION.SDK_INT >= 31 ? new Intent(Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg) : null,
                        new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg),
                        new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
                return;
            }
            // (no per-channel check: canBubble() is false for a channel the person never touched, even when the app-wide Bubbles switch is on,
            //  which sent the person to Settings on every long press. The system decides; the app-wide switch above is the only gate.)

            // Android 11+ only turns a notification into a bubble when it is a conversation: a person, a long-lived shortcut with the same id, MessagingStyle
            Icon icon = Icon.createWithAdaptiveBitmap(appIcon(a));
            Person me = new Person.Builder().setName("Me").build();
            Person falco = new Person.Builder().setName("Falco Files").setKey(SHORTCUT).setIcon(icon).build();
            Intent bi = new Intent(app, BubbleMainActivity.class).setAction(Intent.ACTION_MAIN);
            ShortcutInfo sc = new ShortcutInfo.Builder(app, SHORTCUT)
                    .setLongLived(true).setShortLabel("Falco Files").setIcon(icon).setPerson(falco).setIntent(bi).build();
            ShortcutManager sm = (ShortcutManager) app.getSystemService(Context.SHORTCUT_SERVICE);
            if (sm != null) sm.pushDynamicShortcut(sc);

            PendingIntent pi = PendingIntent.getActivity(app, 0, bi, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);   // a bubble's intent must be mutable
            Notification.BubbleMetadata bm = new Notification.BubbleMetadata.Builder(pi, icon)
                    .setDesiredHeight(HEIGHT_DP)
                    .setAutoExpandBubble(true)          // opens at once (the app is in front right now)
                    .setSuppressNotification(true)      // only the bubble, no notification in the shade
                    .setDeleteIntent(PendingIntent.getBroadcast(app, 1, new Intent(app, FloatDismissReceiver.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))   // bubble closed: its notification goes too
                    .build();
            Notification n = new Notification.Builder(app, CH)
                    .setSmallIcon(R.drawable.ic_open)
                    .setContentIntent(pi)
                    .setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_SECRET)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setShortcutId(SHORTCUT)
                    .setLocusId(new LocusId(SHORTCUT))
                    .addPerson(falco)
                    .setStyle(new Notification.MessagingStyle(me).addMessage("Floating window", System.currentTimeMillis(), falco))
                    .setBubbleMetadata(bm)
                    .build();
            nm.cancel(NOTIF_ID);   // a fresh notification: the bubble opens again even if an old one is still around
            nm.notify(NOTIF_ID, n);
            // the full-screen app goes back, the app that was open before shows with the bubble above it
            a.getWindow().getDecorView().postDelayed(() -> {
                try { if (!a.isFinishing() && !a.isDestroyed()) a.moveTaskToBack(true); } catch (Throwable t) { Utils.log(t); }
            }, 350);
        } catch (Throwable t) { Utils.log(t); }
    }

    /**
     * The screen's configuration while its window is small: the density is lowered by the ratio window / display, so the same dp width as
     * full screen fits into the small window. Same layout, everything just looks smaller.
     */
    static void shrink(Configuration o, Configuration base, Rect cur, Rect max) {
        float s = Math.min(cur.width(), cur.height()) / (float) Math.min(max.width(), max.height());
        s = Math.max(MIN_SCALE, Math.min(1f, s));
        int dpi = Math.max(60, Math.round(base.densityDpi * s));
        o.densityDpi = dpi;
        o.screenWidthDp = Math.round(cur.width() * 160f / dpi);
        o.screenHeightDp = Math.round(cur.height() * 160f / dpi);
        o.smallestScreenWidthDp = Math.min(o.screenWidthDp, o.screenHeightDp);
    }
}
