package com.fm.files;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.view.View;
import android.widget.RemoteViews;

/**
 * 1x1 home-screen widget of a file / folder ("Add as widget" in the shortcut screen). A widget is drawn by the app itself,
 * so the launcher puts no shadow or white box behind it. The icon is the same picture the shortcut would have.
 */
public class FmWidget extends AppWidgetProvider {

    /** updates run off the main thread (a video frame or a big picture can take a while) */
    @Override public void onReceive(final Context c, final Intent i) {
        final PendingResult pr = goAsync();
        Utils.IO.execute(() -> {
            try { super.onReceive(c, i); }
            catch (Throwable t) { Utils.log(t); }
            finally { pr.finish(); }
        });
    }

    @Override public void onUpdate(Context c, AppWidgetManager am, int[] ids) {
        for (int id : ids) update(c, am, id);
    }

    @Override public void onDeleted(Context c, int[] ids) {
        for (int id : ids) ShortcutStore.unbindWidget(c, id);
    }

    static void updateAll(Context c) {
        AppWidgetManager am = AppWidgetManager.getInstance(c);
        int[] ids = am.getAppWidgetIds(new ComponentName(c, FmWidget.class));
        for (int id : ids) update(c, am, id);
    }

    private static void update(Context c, AppWidgetManager am, int id) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.fm_widget);
        String cid = ShortcutStore.bindWidget(c, id);
        ShortcutStore.Cfg cfg = cid == null ? null : ShortcutStore.find(c, cid);
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        if (cfg == null) {   // a widget without settings (added from the widget list): just opens the app
            rv.setImageViewResource(R.id.fmw_img, R.mipmap.ic_launcher);
            rv.setTextViewText(R.id.fmw_name, c.getString(R.string.app_name));
            rv.setViewVisibility(R.id.fmw_name, View.VISIBLE);
            Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            rv.setOnClickPendingIntent(R.id.fmw_root, PendingIntent.getActivity(c, id, open, flags));
        } else {
            try {
                Bitmap full = ShortcutStore.render(c, cfg, ShortcutStore.loadContent(c, cfg));
                int inset = Math.round(full.getWidth() * 18f / 108f);   // the middle 72 of 108 dp, same as the shortcut
                rv.setImageViewBitmap(R.id.fmw_img, Bitmap.createBitmap(full, inset, inset, full.getWidth() - 2 * inset, full.getHeight() - 2 * inset));
            } catch (Throwable t) { Utils.log(t); }
            rv.setTextViewText(R.id.fmw_name, cfg.label());
            rv.setViewVisibility(R.id.fmw_name, cfg.showName ? View.VISIBLE : View.GONE);
            Intent open = new Intent(ShortcutStore.ACT_OPEN).setClass(c.getApplicationContext(), ShortcutOpenActivity.class)
                    .putExtra("path", cfg.path).putExtra("dir", cfg.dir)
                    .setData(Uri.parse("fmwidget://" + id)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            rv.setOnClickPendingIntent(R.id.fmw_root, PendingIntent.getActivity(c, id, open, flags));
        }
        am.updateAppWidget(id, rv);
    }
}
