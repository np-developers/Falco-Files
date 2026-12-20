package com.fm.files;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Plays music in the background (foreground service with a media notification, lock screen / Bluetooth / headset controls).
 * It keeps playing when the player page is closed or the app goes to the background, and stops only when the app is
 * removed from the recent apps (onTaskRemoved) or from the Close button of the notification.
 */
public class MusicService extends Service {
    static final String ACT_PLAY = "com.fm.files.MUSIC_PLAY", ACT_TOGGLE = "com.fm.files.MUSIC_TOGGLE",
            ACT_NEXT = "com.fm.files.MUSIC_NEXT", ACT_PREV = "com.fm.files.MUSIC_PREV", ACT_STOP = "com.fm.files.MUSIC_STOP";
    private static final String CH = "fm_music";
    private static final int ID = 7412;

    /** the queue is handed over here by the player page right before it starts the service (a long list does not fit in an Intent) */
    private static volatile List<File> pendingQueue;
    private static volatile int pendingIndex;

    /** starts (or re-targets) the service: plays list[index] and keeps going through the rest of the list */
    static void start(Context c, List<File> list, int index) {
        pendingQueue = new ArrayList<>(list);
        pendingIndex = index;
        try {
            c.startForegroundService(new Intent(c, MusicService.class).setAction(ACT_PLAY));
        } catch (Exception e) { Utils.log(e); }
    }

    /** the player page listens to the service through this (always called on the main thread) */
    interface Listener { void onChanged(); void onStopped(); }

    class LocalBinder extends Binder { MusicService get() { return MusicService.this; } }
    private final IBinder binder = new LocalBinder();
    private Listener listener;
    void setListener(Listener l) { listener = l; }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();

    // ---- queue ----
    private final List<File> queue = new ArrayList<>();
    private final List<Integer> order = new ArrayList<>();   // play order: 0..n-1, or shuffled (the current track first)
    private int idx = -1, op = 0;                            // idx: track in queue, op: its place in order
    private boolean shuffle;
    private int repeat;                                      // 0 off, 1 all, 2 one

    // ---- current track ----
    private MediaPlayer mp;
    private boolean prepared, wantPlay, resumeAfterFocus, stopped, fg;
    private int token, errors;
    private File cur;
    private String title = "", artist = "", album = "";
    private Bitmap art;
    private MediaSession session;
    private AudioFocusRequest focusReq;
    private float vol = 1f;

    @Override public void onCreate() {
        super.onCreate();
        shuffle = Utils.prefs(this).getBoolean("music_shuffle", false);
        repeat = Utils.prefs(this).getInt("music_repeat", 0);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CH, "Music player", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);

        session = new MediaSession(this, "FalcoMusic");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { next(); }
            @Override public void onSkipToPrevious() { prev(); }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }
            @Override public void onStop() { shutdown(); }
        });
        session.setActive(true);
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    }

    @Override public IBinder onBind(Intent i) { return binder; }

    @Override public int onStartCommand(Intent in, int flags, int startId) {
        String a = in == null ? null : in.getAction();
        if (ACT_STOP.equals(a)) { shutdown(); return START_NOT_STICKY; }
        if (stopped) { stopped = false; session.setActive(true); }
        ensureForeground();
        if (ACT_PLAY.equals(a)) {
            List<File> q = pendingQueue; int i = pendingIndex; pendingQueue = null;
            if (q != null && !q.isEmpty()) load(q, i);
            else if (cur == null) shutdown();
        } else if (ACT_TOGGLE.equals(a)) toggle();
        else if (ACT_NEXT.equals(a)) next();
        else if (ACT_PREV.equals(a)) prev();
        return START_NOT_STICKY;
    }

    /** the app was swiped away from the recent apps: only now the music stops */
    @Override public void onTaskRemoved(Intent rootIntent) {
        shutdown();
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        releasePlayer();
        abandonFocus();
        try { unregisterReceiver(noisy); } catch (Exception ignored) { }
        try { session.release(); } catch (Exception ignored) { }
        ex.shutdownNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------------- public state (read by the player page) ----------------
    File current() { return cur; }
    String title() { return title; }
    String artist() { return artist; }
    String album() { return album; }
    Bitmap art() { return art; }
    List<File> queue() { return queue; }
    int index() { return idx; }
    boolean shuffle() { return shuffle; }
    int repeat() { return repeat; }

    /** playing, or about to play (the file is still being opened) */
    boolean playing() {
        try { return mp != null && (prepared ? mp.isPlaying() : wantPlay); } catch (Exception e) { return false; }
    }
    int position() {
        try { return mp != null && prepared ? mp.getCurrentPosition() : 0; } catch (Exception e) { return 0; }
    }
    int duration() {
        try { return mp != null && prepared ? Math.max(0, mp.getDuration()) : 0; } catch (Exception e) { return 0; }
    }

    // ---------------- queue / controls ----------------
    private void load(List<File> list, int start) {
        int s = Math.max(0, Math.min(start, list.size() - 1));
        boolean same = cur != null && prepared && list.get(s).equals(cur);
        queue.clear(); queue.addAll(list);
        idx = s;
        rebuildOrder(true);
        if (same) { if (!playing()) play(); changed(); return; }
        startTrack();
    }

    void playAt(int i) {
        if (i < 0 || i >= queue.size()) return;
        idx = i;
        op = Math.max(0, order.indexOf(i));
        startTrack();
    }

    private void rebuildOrder(boolean curFirst) {
        order.clear();
        for (int i = 0; i < queue.size(); i++) order.add(i);
        if (shuffle) {
            Collections.shuffle(order);
            if (curFirst && idx >= 0 && idx < queue.size()) { order.remove(Integer.valueOf(idx)); order.add(0, idx); }
        }
        op = Math.max(0, order.indexOf(idx));
    }

    void toggleShuffle() {
        shuffle = !shuffle;
        Utils.prefs(this).edit().putBoolean("music_shuffle", shuffle).apply();
        rebuildOrder(true);
        changed();
    }

    void cycleRepeat() {
        repeat = (repeat + 1) % 3;
        Utils.prefs(this).edit().putInt("music_repeat", repeat).apply();
        changed();
    }

    void toggle() { if (playing()) pause(); else play(); }

    void play() {
        wantPlay = true;
        if (mp == null) { if (idx >= 0) startTrack(); return; }
        if (!prepared) { changed(); return; }
        if (!requestFocus()) return;
        try { mp.start(); } catch (Exception e) { Utils.log(e); }
        changed();
    }

    void pause() {
        wantPlay = false;
        resumeAfterFocus = false;
        try { if (mp != null && prepared && mp.isPlaying()) mp.pause(); } catch (Exception e) { Utils.log(e); }
        changed();
    }

    void next() {
        if (queue.isEmpty()) return;
        if (op + 1 >= order.size()) { if (shuffle) rebuildOrder(false); op = 0; } else op++;
        idx = order.get(op);
        startTrack();
    }

    void prev() {
        if (queue.isEmpty()) return;
        if (position() > 3000 || op - 1 < 0) { seekTo(0); return; }
        op--;
        idx = order.get(op);
        startTrack();
    }

    void seekTo(int ms) {
        try { if (mp != null && prepared) mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST); } catch (Exception e) { Utils.log(e); }
        updateSession();
    }

    // ---------------- one track ----------------
    private void startTrack() {
        if (idx < 0 || idx >= queue.size()) return;
        File f = queue.get(idx);
        releasePlayer();
        cur = f;
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        title = dot > 0 ? n.substring(0, dot) : n;
        artist = ""; album = ""; art = null;
        prepared = false; wantPlay = true; vol = 1f;
        final int my = ++token;
        MediaPlayer m = new MediaPlayer();
        mp = m;
        try {
            m.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            m.setAudioAttributes(attrs());
            m.setDataSource(f.getPath());
            m.setOnPreparedListener(p -> {
                if (p != mp || my != token) return;
                prepared = true; errors = 0;
                if (wantPlay && requestFocus()) { try { p.start(); } catch (Exception e) { Utils.log(e); } }
                else wantPlay = false;
                updateMeta();
                changed();
            });
            m.setOnCompletionListener(p -> { if (p == mp && my == token) onDone(); });
            m.setOnErrorListener((p, what, extra) -> { if (p == mp && my == token) onError(); return true; });
            m.prepareAsync();
        } catch (Exception e) {
            Utils.log(e);
            onError();
            return;
        }
        readMeta(f, my);
        updateMeta();
        changed();
    }

    private void onDone() {
        if (repeat == 2) { try { mp.seekTo(0); mp.start(); } catch (Exception e) { Utils.log(e); } changed(); return; }
        if (op + 1 < order.size()) { op++; idx = order.get(op); startTrack(); return; }
        if (repeat == 1) { if (shuffle) rebuildOrder(false); op = 0; idx = order.get(0); startTrack(); return; }
        // end of the list: stay on the last song, paused at the start
        wantPlay = false;
        try { mp.seekTo(0); } catch (Exception e) { Utils.log(e); }
        changed();
    }

    private void onError() {
        errors++;
        if (errors >= queue.size()) {
            Toast.makeText(this, "Can't play this file", Toast.LENGTH_SHORT).show();
            wantPlay = false;
            releasePlayer();
            changed();
            return;
        }
        Toast.makeText(this, "Can't play " + (cur == null ? "this file" : cur.getName()), Toast.LENGTH_SHORT).show();
        main.post(this::next);
    }

    private void releasePlayer() {
        MediaPlayer m = mp;
        mp = null; prepared = false;
        if (m != null) {
            try { m.setOnPreparedListener(null); m.setOnCompletionListener(null); m.setOnErrorListener(null); } catch (Exception ignored) { }
            try { m.release(); } catch (Exception ignored) { }
        }
    }

    /** title / artist / album / cover of the file, read off the main thread */
    private void readMeta(final File f, final int my) {
        ex.execute(() -> {
            String t = null, ar = null, al = null; Bitmap bm = null;
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(f.getPath());
                t = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                ar = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                if (ar == null) ar = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
                al = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
                byte[] d = r.getEmbeddedPicture();
                if (d != null) bm = decode(d, 1024);
            } catch (Exception e) { Utils.log(e); }
            try { r.release(); } catch (Exception ignored) { }
            final String ft = t, far = ar, fal = al; final Bitmap fb = bm;
            main.post(() -> {
                if (my != token) return;
                if (ft != null && !ft.trim().isEmpty()) title = ft.trim();
                if (far != null) artist = far.trim();
                if (fal != null) album = fal.trim();
                art = fb;
                updateMeta();
                changed();
            });
        });
    }

    private static Bitmap decode(byte[] d, int max) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(d, 0, d.length, o);
        int s = 1;
        while (o.outWidth / (s * 2) >= max && o.outHeight / (s * 2) >= max) s *= 2;
        o = new BitmapFactory.Options(); o.inSampleSize = s;
        return BitmapFactory.decodeByteArray(d, 0, d.length, o);
    }

    // ---------------- audio focus / headphones ----------------
    private static AudioAttributes attrs() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (playing()) {
                    try { mp.pause(); } catch (Exception e) { Utils.log(e); }
                    resumeAfterFocus = true;
                    changed();
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                setVol(0.2f);
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                setVol(1f);
                if (resumeAfterFocus) {
                    resumeAfterFocus = false;
                    try { if (mp != null && prepared) mp.start(); } catch (Exception e) { Utils.log(e); }
                    changed();
                }
                break;
            default: break;
        }
    };

    private void setVol(float v) {
        vol = v;
        try { if (mp != null) mp.setVolume(v, v); } catch (Exception ignored) { }
    }

    private boolean requestFocus() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (focusReq == null) focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs()).setOnAudioFocusChangeListener(focusListener, main).build();
        boolean ok = am.requestAudioFocus(focusReq) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (ok) setVol(1f);
        return ok;
    }

    private void abandonFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (focusReq != null) am.abandonAudioFocusRequest(focusReq);
        } catch (Exception ignored) { }
    }

    /** headphones unplugged / Bluetooth disconnected: pause */
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) pause();
        }
    };

    // ---------------- stop ----------------
    private void shutdown() {
        stopped = true;
        wantPlay = false;
        releasePlayer();
        abandonFocus();
        try { session.setActive(false); } catch (Exception ignored) { }
        stopForeground(STOP_FOREGROUND_REMOVE);
        fg = false;
        cur = null; queue.clear(); order.clear(); idx = -1;
        Listener l = listener;
        if (l != null) l.onStopped();
        stopSelf();
    }

    // ---------------- session + notification ----------------
    private void changed() {
        if (stopped) return;
        updateSession();
        if (fg) ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(ID, buildNotification());
        Listener l = listener;
        if (l != null) l.onChanged();
    }

    private void updateSession() {
        if (session == null) return;
        boolean pl = playing();
        int st = cur == null ? PlaybackState.STATE_NONE : (!prepared && wantPlay) ? PlaybackState.STATE_BUFFERING
                : pl ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP;
        session.setPlaybackState(new PlaybackState.Builder().setActions(actions).setState(st, position(), pl ? 1f : 0f).build());
    }

    private void updateMeta() {
        if (session == null) return;
        MediaMetadata.Builder b = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration());
        if (art != null) b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(b.build());
    }

    private void ensureForeground() {
        Notification n = buildNotification();
        try {   // Android 12+: starting a foreground service from the background can throw - the music then plays on without crashing the app
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(ID, n);
            fg = true;
        } catch (RuntimeException e) { Utils.log(e); }
    }

    private Notification.Action action(int icon, String label, String act, int req) {
        PendingIntent pi = PendingIntent.getService(this, req, new Intent(this, MusicService.class).setAction(act),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build();
    }

    private Notification buildNotification() {
        boolean pl = playing();
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MusicActivity.class).setAction(MusicActivity.ACT_OPEN)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String sub = artist.isEmpty() ? album : album.isEmpty() ? artist : artist + " \u2022 " + album;
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_notif_music)
                .setContentTitle(title.isEmpty() ? "Music" : title)
                .setContentText(sub)
                .setLargeIcon(art)
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(action(R.drawable.ic_skip_previous, "Previous", ACT_PREV, 1))
                .addAction(action(pl ? R.drawable.ic_pause : R.drawable.ic_play_solid, pl ? "Pause" : "Play", ACT_TOGGLE, 2))
                .addAction(action(R.drawable.ic_skip_next, "Next", ACT_NEXT, 3))
                .addAction(action(R.drawable.ic_notif_close, "Close", ACT_STOP, 4))
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        return b.build();
    }
}
