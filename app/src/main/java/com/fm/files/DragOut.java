package com.fm.files;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.DragEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import androidx.core.content.res.ResourcesCompat;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.color.MaterialColors;
import java.io.File;
import java.util.List;

/**
 * Drag mode: first long press selects, the second long press lifts the selected files off the list.
 * They follow the finger as one raised card (a stack + count when several) and can be dropped into another app that
 * is open next to this one (split screen / floating window): the standard system drag and drop, files go as content URIs.
 */
final class DragOut {
    private DragOut() { }

    static final Object TOKEN = new Object();
    private static float lastX, lastY;   // screen position of the last touch (the finger that is about to lift the files)

    /** called from every screen's dispatchTouchEvent */
    static void track(MotionEvent e) { lastX = e.getRawX(); lastY = e.getRawY(); }

    static boolean start(final Activity a, final FileAdapter ad, RecyclerView rv, FileItem lead, List<File> picked) {
        if (a == null || ad == null || picked == null || picked.isEmpty()) return false;
        if (SafeCrypt.anySafe(picked)) { Toast.makeText(a, "Files in the Safe folder can't be dragged out (use Restore or Share)", Toast.LENGTH_SHORT).show(); return false; }
        List<File> send = Utils.shareList(picked);
        if (send.isEmpty()) { Toast.makeText(a, "Nothing to drag (empty folder)", Toast.LENGTH_SHORT).show(); return false; }
        ContentResolver cr = a.getContentResolver();
        ClipData cd = null;
        try {
            for (File f : send) {
                Uri u = FileProvider.getUriForFile(a, a.getPackageName() + ".provider", f);
                if (cd == null) cd = ClipData.newUri(cr, "files", u); else cd.addItem(cr, new ClipData.Item(u));
            }
        } catch (Exception e) { Toast.makeText(a, "Can't drag these files", Toast.LENGTH_SHORT).show(); return false; }
        if (cd == null) return false;

        // the row that was pressed (fallback: the list itself)
        View row = null;
        if (rv != null) {
            int pos = ad.items.indexOf(lead);
            RecyclerView.ViewHolder vh = pos >= 0 ? rv.findViewHolderForAdapterPosition(pos) : null;
            row = vh != null ? vh.itemView : rv;
        }
        if (row == null) return false;
        Bitmap snap = row == rv ? null : snapshot(row);   // (the whole list is never used as the picture)

        // the lifted rows stay behind faded; everything is put back when the drag ends (dropped or not)
        final View root = a.findViewById(android.R.id.content);
        root.setOnDragListener((v, e) -> {
            if (e.getLocalState() != TOKEN) return false;
            if (e.getAction() == DragEvent.ACTION_DRAG_ENDED) { ad.setDragDim(false); root.setOnDragListener(null); }
            return e.getAction() == DragEvent.ACTION_DRAG_STARTED;
        });
        ad.setDragDim(true);
        boolean ok;
        try {
            ok = row.startDragAndDrop(cd, new Shadow(a, snap, picked.size()), TOKEN, View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_GLOBAL_URI_READ);
        } catch (Exception e) { ok = false; }
        if (ok) Utils.haptic(row, android.view.HapticFeedbackConstants.LONG_PRESS);
        else { ad.setDragDim(false); root.setOnDragListener(null); Toast.makeText(a, "Can't drag right now", Toast.LENGTH_SHORT).show(); }
        return ok;
    }

    private static Bitmap snapshot(View v) {
        if (v.getWidth() <= 0 || v.getHeight() <= 0) return null;
        try {
            Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
            v.draw(new Canvas(b));
            return b;
        } catch (Throwable t) { return null; }
    }

    /** a raised card with the row's picture, slightly bigger than the row (like a lifted tile); more files = stack + count badge */
    private static final class Shadow extends View.DragShadowBuilder {
        private static final float LIFT = 1.06f;
        /**
         * Where the finger is on the card, as a part of its width / height. The card always sits in the same exact place against the finger, whatever row,
         * tile or place on the screen the drag started from (it no longer depends on where inside the row the finger was):
         * (0.5, 1) = card directly above the finger (now), (0.5, 0.5) = finger in the middle of the card, (0.5, 0) = card directly below the finger,
         * (0, 0.5) = directly to the right of the finger, (1, 0.5) = directly to the left.
         */
        private static final float ANCHOR_X = 0.5f, ANCHOR_Y = 1f;   // the card sits directly above the finger, centred on it
        private static final float FINGER_GAP_DP = 16f;           // the clear space between the card's lower edge and the finger
        private final Bitmap snap;
        private final int count, w, h, pad, layers;
        private final float d, tx, ty;
        private final int raised, primary, onPrimary;
        private final Typeface bold;

        Shadow(Activity a, Bitmap snap, int count) {
            super();
            d = a.getResources().getDisplayMetrics().density;
            this.snap = snap; this.count = count;
            int bw = snap != null ? snap.getWidth() : (int) (260 * d), bh = snap != null ? snap.getHeight() : (int) (64 * d);
            w = Math.round(bw * LIFT); h = Math.round(bh * LIFT);
            pad = (int) (16 * d);
            layers = Math.min(count, 3) - 1;
            tx = pad + w * ANCHOR_X; ty = pad + h * ANCHOR_Y + (ANCHOR_Y >= 1f ? layers * 7 * d + FINGER_GAP_DP * d : 0f);
            raised = Utils.raisedColor(a); primary = Utils.primary(a);
            onPrimary = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnPrimary, 0xFFFFFFFF);
            Typeface t = ResourcesCompat.getFont(a, R.font.rubik_bold);
            bold = t != null ? t : Typeface.DEFAULT_BOLD;
        }

        @Override public void onProvideShadowMetrics(Point size, Point touch) {
            size.set(w + 2 * pad, Math.max(h + 2 * pad + (int) (layers * 7 * d), (int) Math.ceil(ty + pad)));
            touch.set((int) tx, (int) ty);
        }

        @Override public void onDrawShadow(Canvas c) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            float r = 18 * d;
            // the stack behind the card
            for (int k = layers; k >= 1; k--) {
                RectF s = new RectF(pad + 8 * d * k, pad + 7 * d * k, pad + w - 8 * d * k, pad + h + 7 * d * k);
                p.setStyle(Paint.Style.FILL); p.setColor(raised); p.setShadowLayer(6 * d, 0, 2 * d, 0x40000000);
                c.drawRoundRect(s, r, r, p);
            }
            RectF card = new RectF(pad, pad, pad + w, pad + h);
            p.setStyle(Paint.Style.FILL); p.setColor(raised); p.setShadowLayer(12 * d, 0, 4 * d, 0x66000000);
            c.drawRoundRect(card, r, r, p);
            p.clearShadowLayer();
            if (snap != null) {
                Path clip = new Path();
                clip.addRoundRect(card, r, r, Path.Direction.CW);
                c.save(); c.clipPath(clip);
                c.drawBitmap(snap, null, card, new Paint(Paint.FILTER_BITMAP_FLAG));
                c.restore();
            }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * d); p.setColor(primary);
            c.drawRoundRect(card, r, r, p);
            if (count > 1) {   // how many files travel together
                float br = 13 * d, cx = card.right - 8 * d, cy = card.top + 8 * d;
                p.setStyle(Paint.Style.FILL); p.setColor(primary);
                c.drawCircle(cx, cy, br, p);
                p.setColor(onPrimary); p.setTypeface(bold); p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize((count > 99 ? 10 : 13) * d);
                c.drawText(count > 99 ? "99+" : String.valueOf(count), cx, cy + p.getTextSize() * 0.35f, p);
            }
        }
    }
}
