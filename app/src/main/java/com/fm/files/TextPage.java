package com.fm.files;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.MediaScannerConnection;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.inputmethod.InputMethodManager;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import androidx.appcompat.widget.AppCompatEditText;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * text viewer: chunked list (smooth even for big files), pinch to zoom, copy all, edit mode (.txt only).
 * Edit mode is a virtualised block editor: the document is a list of small blocks (~40 lines each) and only the blocks on screen
 * have a real EditText, so typing and scrolling cost the same for a 10 KB file and a 10 MB file.
 */
final class TextPage extends FileViewerActivity.Page {
    private static final int MAX = 1536 * 1024;   // first 1.5 MB are shown in the viewer
    private static final int LINES_PER_CHUNK = 60, CHARS_PER_CHUNK = 6000, LONG_LINE = 3000;

    private final FileViewerActivity act;
    private final File file;
    private final String ext;
    private final boolean night;

    private RecyclerView rv, erv;
    private View prog, bar;
    private TextView empty, note;
    private MaterialButton fmtBtn;
    private ChunkAdapter ad;
    private EditAdapter eAd;

    private String text = "";
    private String shown = "";
    private boolean truncated, formatted, json;
    private int totalLines;
    private String charset = "UTF-8";
    private List<String> chunks = new ArrayList<>();
    private CharSequence[] cache = new CharSequence[0];
    private float sp;
    private int textColor;

    // pinch to zoom
    private static final float SP_MIN = 8f, SP_MAX = 40f;
    private ScaleGestureDetector pinch;

    // ---------------- edit mode: block model ----------------
    private static final int EDIT_MAX = 10 * 1024 * 1024;     // files up to 10 MB can be edited
    private static final int BLOCK_LINES = 40, BLOCK_CHARS = 6000, BLOCK_LONG = 2000, BLOCK_MAX = 20000;

    /** a piece of the document. Blocks are joined with "\n", except a block with cont = true (the rest of a very long line) which is joined with nothing. */
    private static final class Block {
        final StringBuilder sb; boolean cont;
        Block(CharSequence s, boolean cont) { this.sb = new StringBuilder(s); this.cont = cont; }
    }
    private ArrayList<Block> blocks = new ArrayList<>();
    private byte[] bom = new byte[0];
    private String eol = "\n";         // the file's own line ending, put back when saving
    private boolean editing, dirty, saving, quiet, loadingEdit;
    private Block pendBlock; private int pendSel;     // where the cursor goes once that block has a view

    // undo / redo: every change is kept as a small diff (document offset, what went out, what came in) - no copy of the whole text.
    // Typing, deleting and keyboard re-composition inside one second merge into one step.
    private static final class Op {
        int start; String removed, inserted; long t;
        Op(int s, String r, String i, long t) { start = s; removed = r; inserted = i; this.t = t; }
    }
    private static final int UNDO_MAX_OPS = 4000, UNDO_MAX_CHARS = 2_000_000, MERGE_MS = 1000, MERGE_MAX = 400;
    private final ArrayList<Op> undoStack = new ArrayList<>(), redoStack = new ArrayList<>();
    private long undoChars;
    private int savedDepth;                    // undoStack size when the text equals the file; -1 = that state can't be reached any more
    private boolean lastCanUndo, lastCanRedo;

    TextPage(FileViewerActivity act, File f) {
        this.act = act; this.file = f; this.ext = Utils.ext(f.getName());
        this.night = Utils.isNight(act);
    }

    @Override View create(LayoutInflater li, ViewGroup parent) {
        View v = li.inflate(R.layout.page_text, parent, false);
        rv = v.findViewById(R.id.t_rv);
        erv = v.findViewById(R.id.t_erv);
        prog = v.findViewById(R.id.t_prog); bar = v.findViewById(R.id.t_bar);
        empty = v.findViewById(R.id.t_empty); note = v.findViewById(R.id.t_note);
        fmtBtn = v.findViewById(R.id.t_format);
        textColor = MaterialColors.getColor(act, com.google.android.material.R.attr.colorOnSurface, Color.BLACK);

        sp = Utils.prefs(act).getFloat("txt_sp", 13f);
        sp = Math.max(SP_MIN, Math.min(SP_MAX, sp));
        rv.setLayoutManager(new LinearLayoutManager(act));
        rv.setItemAnimator(null);
        ad = new ChunkAdapter();
        rv.setAdapter(ad);

        erv.setLayoutManager(new LinearLayoutManager(act));
        erv.setItemAnimator(null);
        erv.setItemViewCacheSize(10);
        eAd = new EditAdapter();
        erv.setAdapter(eAd);

        fmtBtn.setOnClickListener(x -> toggleFormat());

        pinch = new ScaleGestureDetector(act, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) { zoomLive(sp * d.getScaleFactor()); return true; }
            @Override public void onScaleEnd(ScaleGestureDetector d) { zoomDone(); }
        });
        pinch.setQuickScaleEnabled(false);

        load();
        return v;
    }

    // ---------------- reading ----------------
    private static final class Dec { String raw; byte[] bom; String cs = "UTF-8"; boolean trunc; }

    /** reads up to max bytes, detects BOM / UTF-16; null when the file can't be read */
    private static Dec read(File f, long max) {
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            long len = f.length();
            int n = (int) Math.min(len, max);
            byte[] b = new byte[n];
            int r = 0;
            while (r < n) { int k = in.read(b, r, n - r); if (k < 0) break; r += k; }
            if (r < n) b = Arrays.copyOf(b, r);
            Dec d = new Dec();
            d.trunc = len > max;
            int off = 0;
            if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) off = 3;
            else if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) { d.cs = "UTF-16LE"; off = 2; }
            else if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) { d.cs = "UTF-16BE"; off = 2; }
            d.bom = Arrays.copyOf(b, off);
            d.raw = new String(b, off, b.length - off, d.cs);
            return d;
        } catch (Throwable e) { return null; }
    }

    /** line ends -> \n and tabs -> 4 spaces; a text that has none of them is not copied at all */
    private static String norm(String r) {
        if (r.indexOf('\r') >= 0) r = r.replace("\r\n", "\n").replace('\r', '\n');
        if (r.indexOf('\t') >= 0) r = r.replace("\t", "    ");
        return r;
    }

    // ---------------- load ----------------
    private void load() {
        act.ex.execute(() -> {
            final Dec d = read(file, MAX);
            final String fs = d == null ? null : norm(d.raw);
            final List<String> ch = fs == null ? null : buildChunks(fs);
            act.h.post(() -> {
                if (act.isFinishing() || act.isDestroyed()) return;
                prog.setVisibility(View.GONE);
                if (fs == null) { empty.setText("Can't read this file"); Motion.showSoft(empty, true); return; }
                text = fs; shown = fs; truncated = d.trunc; charset = d.cs;
                json = ext.equals("json") && !d.trunc;
                totalLines = countLines(fs);
                applyChunks(ch);
                if (fs.isEmpty()) { empty.setText("Empty file"); Motion.showSoft(empty, true); }
                if (json) { fmtBtn.setVisibility(View.VISIBLE); bar.setVisibility(View.VISIBLE); }   // the bar only holds the JSON "Format" button
                if (d.trunc) {
                    note.setText("Showing the first " + Utils.fmt(MAX) + " of " + Utils.fmt(file.length()));
                    note.setVisibility(View.VISIBLE);
                }
                rv.setVisibility(View.VISIBLE);
                rv.setAlpha(0f);
                rv.animate().alpha(1f).setDuration(220).start();
            });
        });
    }

    private static int countLines(String s) {
        if (s.isEmpty()) return 0;
        int n = 1;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    /** splits the text into pieces of ~60 lines (and very long lines into 3000-char pieces) */
    private static List<String> buildChunks(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int lines = 0, i = 0, n = s.length();
        while (i <= n) {
            int e = s.indexOf('\n', i);
            if (e < 0) e = n;
            int ls = i;   // the line is s[ls, e): long lines are cut by index (a substring per piece copied the whole rest every time)
            while (e - ls > LONG_LINE) {
                sb.append(s, ls, ls + LONG_LINE).append('\n');
                ls += LONG_LINE;
                lines++;
                if (sb.length() >= CHARS_PER_CHUNK) { out.add(sb.toString()); sb.setLength(0); lines = 0; }
            }
            sb.append(s, ls, e);
            lines++;
            i = e + 1;
            boolean last = i > n;
            if (!last) sb.append('\n');
            if (!last && (lines >= LINES_PER_CHUNK || sb.length() >= CHARS_PER_CHUNK)) {
                out.add(sb.toString()); sb.setLength(0); lines = 0;
            }
            if (last) break;
        }
        if (sb.length() > 0) out.add(sb.toString());
        return out;
    }

    private void applyChunks(List<String> ch) {
        chunks = ch;
        cache = new CharSequence[ch.size()];
        ad.notifyDataSetChanged();
    }

    // ---------------- pinch to zoom ----------------
    @Override void touch(MotionEvent e) { if (pinch != null && !saving) pinch.onTouchEvent(e); }

    /** while the fingers move: only the lines on screen change size (cheap) */
    private void zoomLive(float v) {
        float n = Math.max(SP_MIN, Math.min(SP_MAX, v));
        if (n == sp) return;
        sp = n;
        RecyclerView r = editing ? erv : rv;
        for (int i = 0; i < r.getChildCount(); i++) {
            View c = r.getChildAt(i);
            if (c instanceof TextView) ((TextView) c).setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        }
    }

    /** fingers lifted: remember the size, refresh the lines that were off screen */
    private void zoomDone() {
        Utils.prefs(act).edit().putFloat("txt_sp", sp).apply();
        if (!editing) ad.notifyDataSetChanged();
    }

    // ---------------- copy ----------------
    @Override void copyAll() {
        String t = editing ? docString() : shown;
        boolean cut = false;
        if (t.length() > 100000) { t = t.substring(0, 100000); cut = true; }
        try {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(file.getName(), t));
            act.toast(cut ? "Copied the first 100,000 characters" : "Copied");
        } catch (Exception e) { act.toast("Can't copy"); }
    }

    // ---------------- edit mode ----------------
    @Override boolean isEditing() { return editing; }
    @Override boolean isDirty() { return editing && dirty && !saving; }

    @Override void startEdit() {
        if (editing || loadingEdit) return;
        if (prog.getVisibility() == View.VISIBLE) { act.toast("Still loading"); return; }
        if (file.length() > EDIT_MAX) { act.toast("This file is too large to edit"); return; }
        if (!file.canWrite()) { act.toast("This file is read-only"); return; }
        loadingEdit = true;
        Motion.showSoft(prog, true);
        act.ex.execute(() -> {
            // the whole file is read here (the viewer only keeps the first 1.5 MB) and cut into blocks off the main thread
            final Dec d = read(file, EDIT_MAX + 1L);
            List<Block> bl = null; String e = "\n";
            if (d != null && !d.trunc) {
                String r = d.raw;
                e = r.contains("\r\n") ? "\r\n" : (r.indexOf('\r') >= 0 && r.indexOf('\n') < 0) ? "\r" : "\n";
                bl = buildBlocks(r.indexOf('\r') >= 0 ? r.replace("\r\n", "\n").replace('\r', '\n') : r, false);
            }
            final List<Block> fbl = bl; final String fe = e;
            act.h.post(() -> {
                loadingEdit = false;
                if (act.isFinishing() || act.isDestroyed()) return;
                prog.setVisibility(View.GONE);
                if (fbl == null) { act.toast("Can't edit this file"); return; }
                blocks = new ArrayList<>(fbl);
                eol = fe; bom = d.bom; charset = d.cs;
                clearUndo();
                lastCanUndo = false; lastCanRedo = false;
                editing = true; dirty = false;
                eAd.notifyDataSetChanged();
                rv.setVisibility(View.GONE); bar.setVisibility(View.GONE); note.setVisibility(View.GONE); empty.setVisibility(View.GONE);
                erv.setVisibility(View.VISIBLE);
                erv.scrollToPosition(0);
                focusAt(0);
                act.editStateChanged();
            });
        });
    }

    private void exitEdit() {
        editing = false; dirty = false;
        clearUndo();
        lastCanUndo = false; lastCanRedo = false;
        hideKeyboard();
        pendBlock = null;
        blocks = new ArrayList<>();
        eAd.notifyDataSetChanged();
        erv.setVisibility(View.GONE);
        rv.setVisibility(View.VISIBLE);
        if (json) bar.setVisibility(View.VISIBLE);
        if (truncated) note.setVisibility(View.VISIBLE);
        if (text.isEmpty()) { empty.setText("Empty file"); Motion.showSoft(empty, true); }
        ad.notifyDataSetChanged();
        act.editStateChanged();
    }

    private void hideKeyboard() {
        try {
            InputMethodManager im = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(erv.getWindowToken(), 0);
        } catch (Exception ignored) { }
        View f = erv.findFocus();
        if (f != null) f.clearFocus();
    }

    /** Cancel in the heading: leave edit mode, dropping the changes (asks first if there are any) */
    @Override void cancelEdit() {
        if (!editing || saving) return;
        if (!dirty) { exitEdit(); return; }
        new MaterialAlertDialogBuilder(act).setTitle("Discard changes?").setMessage("Your edits will be lost.")
                .setPositiveButton("Discard", (d, w) -> exitEdit())
                .setNegativeButton("Keep editing", null).show();
    }

    /** Apply edit in the heading: write the text into the file (same encoding, same line endings) */
    @Override void applyEdit() {
        if (!editing || !dirty || saving) return;
        saving = true;
        hideKeyboard();
        act.invalidateOptionsMenu();
        final String edited = docString();
        final String out = eol.equals("\n") ? edited : edited.replace("\n", eol);
        final byte[] head = bom; final String cs = charset;
        act.ex.execute(() -> {
            boolean ok = true;
            try {
                byte[] body = out.getBytes(Charset.forName(cs));
                try (FileOutputStream fo = new FileOutputStream(file, false)) {
                    fo.write(head); fo.write(body); fo.flush();
                    try { fo.getFD().sync(); } catch (Exception ignored) { }
                }
                MediaScannerConnection.scanFile(act, new String[]{file.getAbsolutePath()}, null, null);
                Utils.touch();
                FileIndex.ensure(act, true);
            } catch (Throwable e) { ok = false; }
            final boolean fin = ok;
            final String viewText = fin ? edited.replace("\t", "    ") : null;
            final List<String> ch = fin ? buildChunks(viewText) : null;
            act.h.post(() -> {
                saving = false;
                if (act.isFinishing() || act.isDestroyed()) return;
                if (!fin) { act.toast("Couldn't save the file"); act.invalidateOptionsMenu(); return; }
                text = viewText; shown = text; formatted = false; truncated = false;
                json = ext.equals("json");
                fmtBtn.setText("Format");
                totalLines = countLines(text);
                applyChunks(ch);
                exitEdit();
                act.setCurrent(file);   // new size / date in the heading
                act.toast("Saved");
            });
        });
    }

    // ---------------- block model helpers ----------------
    /** cuts text into blocks of ~40 lines; a line longer than 2000 chars is cut into pieces that continue each other (cont) */
    private static List<Block> buildBlocks(String s, boolean firstCont) {
        List<Block> out = new ArrayList<>();
        StringBuilder cur = null;
        int lines = 0, i = 0, n = s.length();
        while (true) {
            int e = s.indexOf('\n', i);
            if (e < 0) e = n;
            if (e - i > BLOCK_LONG) {
                if (cur != null) { out.add(new Block(cur, false)); cur = null; }
                int p = i;
                while (p < e) {
                    int q = Math.min(e, p + BLOCK_LONG);
                    if (q < e && Character.isHighSurrogate(s.charAt(q - 1))) q--;
                    out.add(new Block(s.substring(p, q), p > i));
                    p = q;
                }
            } else {
                if (cur == null) { cur = new StringBuilder(); lines = 0; } else cur.append('\n');
                cur.append(s, i, e);
                lines++;
                if (lines >= BLOCK_LINES || cur.length() >= BLOCK_CHARS) { out.add(new Block(cur, false)); cur = null; }
            }
            if (e >= n) break;
            i = e + 1;
        }
        if (cur != null) out.add(new Block(cur, false));
        if (out.isEmpty()) out.add(new Block("", false));
        out.get(0).cont = firstCont;
        return out;
    }

    private String docString() {
        StringBuilder sb = new StringBuilder();
        for (int j = 0; j < blocks.size(); j++) {
            Block k = blocks.get(j);
            if (j > 0 && !k.cont) sb.append('\n');
            sb.append(k.sb);
        }
        return sb.toString();
    }

    private int docLength() {
        int pos = 0;
        for (int j = 0; j < blocks.size(); j++) {
            Block k = blocks.get(j);
            if (j > 0 && !k.cont) pos++;
            pos += k.sb.length();
        }
        return pos;
    }

    /** document offset where this block's text starts; -1 if it is not in the document any more */
    private int startOf(Block b) {
        int pos = 0;
        for (int j = 0; j < blocks.size(); j++) {
            Block k = blocks.get(j);
            if (j > 0 && !k.cont) pos++;
            if (k == b) return pos;
            pos += k.sb.length();
        }
        return -1;
    }

    private int blockIndexAt(int o) {
        int pos = 0, n = blocks.size();
        for (int j = 0; j < n; j++) {
            Block k = blocks.get(j);
            if (j > 0 && !k.cont) pos++;
            int end = pos + k.sb.length();
            if (o <= end) return j;
            pos = end;
        }
        return Math.max(0, n - 1);
    }

    /**
     * replaces document range [from, to) with text and returns what was removed (null when the range doesn't fit).
     * Only the blocks the range touches are rebuilt and only their rows are refreshed.
     */
    private String replaceDoc(int from, int to, String ins) {
        if (from < 0 || to < from) return null;
        int a = -1, b = -1, sa = 0, sb = 0, pos = 0;
        for (int j = 0; j < blocks.size(); j++) {
            Block k = blocks.get(j);
            if (j > 0 && !k.cont) pos++;
            int end = pos + k.sb.length();
            if (a < 0 && from <= end) { a = j; sa = pos; }
            if (b < 0 && to <= end) { b = j; sb = pos; }
            pos = end;
            if (a >= 0 && b >= 0) break;
        }
        if (a < 0 || b < 0) return null;
        Block A = blocks.get(a), B = blocks.get(b);
        int la = from - sa, lb = to - sb;
        String removed;
        if (a == b) removed = A.sb.substring(la, lb);
        else {
            StringBuilder r = new StringBuilder(A.sb.substring(la));
            for (int j = a + 1; j <= b; j++) {
                Block k = blocks.get(j);
                if (!k.cont) r.append('\n');
                if (j < b) r.append(k.sb); else r.append(k.sb, 0, lb);
            }
            removed = r.toString();
        }
        if (a == b && A.sb.length() - (lb - la) + ins.length() <= BLOCK_MAX) {
            A.sb.replace(la, lb, ins);
            eAd.notifyItemChanged(a);
            return removed;
        }
        StringBuilder merged = new StringBuilder(A.sb.length() + ins.length() + B.sb.length());
        merged.append(A.sb, 0, la).append(ins).append(B.sb, lb, B.sb.length());
        List<Block> nb = buildBlocks(merged.toString(), A.cont);
        int oldN = b - a + 1, newN = nb.size();
        for (int j = b; j >= a; j--) blocks.remove(j);
        blocks.addAll(a, nb);
        int common = Math.min(oldN, newN);
        eAd.notifyItemRangeChanged(a, common);
        if (oldN > newN) eAd.notifyItemRangeRemoved(a + newN, oldN - newN);
        else if (newN > oldN) eAd.notifyItemRangeInserted(a + oldN, newN - oldN);
        return removed;
    }

    /** puts the cursor at a document offset (scrolls there first when that part has no view yet) */
    private void focusAt(int doc) {
        if (blocks.isEmpty()) return;
        int idx = blockIndexAt(doc);
        Block b = blocks.get(idx);
        pendBlock = b;
        pendSel = Math.max(0, Math.min(b.sb.length(), doc - startOf(b)));
        RecyclerView.ViewHolder vh = erv.findViewHolderForAdapterPosition(idx);
        if (vh == null) erv.scrollToPosition(idx);                 // the row gets bound soon and onBindViewHolder puts the cursor in
        else if (!erv.hasPendingAdapterUpdates() && ((EditAdapter.VH) vh).et.blk == b) applyPending(((EditAdapter.VH) vh).et);
        // else: the row is about to be re-bound with the new text, onBindViewHolder puts the cursor in afterwards
    }

    private void applyPending(BlockEdit e) {
        if (pendBlock == null || e.blk != pendBlock) return;
        int sel = Math.max(0, Math.min(e.length(), pendSel));
        pendBlock = null;
        e.requestFocus();
        e.setSelection(sel);
    }

    /** an edit made by the editor itself (undo, redo, backspace / delete across two blocks) */
    private void editDoc(int from, int to, String ins, int caret) {
        String rem = replay(from, to, ins) ? lastRemoved : null;
        if (rem == null) return;
        record(from, rem, ins);
        focusAt(caret);
    }

    private String lastRemoved;
    /** replaceDoc without the text watchers recording it again */
    private boolean replay(int from, int to, String ins) {
        quiet = true;
        try { lastRemoved = replaceDoc(from, to, ins); return lastRemoved != null; }
        finally { quiet = false; }
    }

    /** backspace at the very start of a block: removes the character before it (the line break, or the last character of the piece before) */
    private boolean edgeBack(BlockEdit e) {
        if (!editing || saving || e.blk == null) return true;
        int off = startOf(e.blk);
        if (off > 0) editDoc(off - 1, off, "", off - 1);
        return true;
    }

    /** delete key at the very end of a block: removes the character after it */
    private boolean edgeFwd(BlockEdit e) {
        if (!editing || saving || e.blk == null) return true;
        int off = startOf(e.blk);
        if (off < 0) return true;
        int p = off + e.blk.sb.length();
        if (p < docLength()) editDoc(p, p + 1, "", p);
        return true;
    }

    // ---------------- undo / redo ----------------
    private void clearUndo() { undoStack.clear(); redoStack.clear(); undoChars = 0; savedDepth = 0; }

    private void record(int start, String removed, String inserted) {
        long now = android.os.SystemClock.uptimeMillis();
        if (!redoStack.isEmpty()) {            // a new edit after undo: the redo steps are gone
            redoStack.clear();
            if (savedDepth > undoStack.size()) savedDepth = -1;
        }
        Op last = undoStack.isEmpty() ? null : undoStack.get(undoStack.size() - 1);
        // only steps made after the last save may merge, so "back to the saved text" stays exact
        if (last != null && undoStack.size() > savedDepth && now - last.t <= MERGE_MS && !"\n".equals(inserted) && !last.inserted.endsWith("\n")) {
            if (removed.isEmpty() && !inserted.isEmpty() && last.removed.isEmpty() && start == last.start + last.inserted.length()
                    && last.inserted.length() < MERGE_MAX) {                         // typing on
                last.inserted += inserted; last.t = now; undoChars += inserted.length(); afterRecord(); return;
            }
            if (start == last.start && removed.equals(last.inserted) && !last.inserted.isEmpty()) {   // keyboard replaced its own composing text
                undoChars += inserted.length() - last.inserted.length();
                last.inserted = inserted; last.t = now;
                if (last.inserted.isEmpty() && last.removed.isEmpty()) undoStack.remove(undoStack.size() - 1);   // typed and deleted again: nothing left to undo
                afterRecord(); return;
            }
            if (inserted.isEmpty() && !removed.isEmpty() && last.inserted.isEmpty()) {
                if (start + removed.length() == last.start && last.removed.length() < MERGE_MAX) {   // backspace on
                    last.removed = removed + last.removed; last.start = start; last.t = now; undoChars += removed.length(); afterRecord(); return;
                }
                if (start == last.start && last.removed.length() < MERGE_MAX) {                      // forward delete on
                    last.removed += removed; last.t = now; undoChars += removed.length(); afterRecord(); return;
                }
            }
        }
        undoStack.add(new Op(start, removed, inserted, now));
        undoChars += removed.length() + inserted.length();
        while (undoStack.size() > 1 && (undoStack.size() > UNDO_MAX_OPS || undoChars > UNDO_MAX_CHARS)) {   // oldest steps fall off
            Op o = undoStack.remove(0);
            undoChars -= o.removed.length() + o.inserted.length();
            savedDepth = savedDepth > 0 ? savedDepth - 1 : -1;
        }
        afterRecord();
    }

    /** the Apply button / undo / redo icons only repaint when something about them really changed */
    private void afterRecord() {
        boolean d = undoStack.size() != savedDepth;
        boolean cu = !undoStack.isEmpty(), cr = !redoStack.isEmpty();
        if (d != dirty || cu != lastCanUndo || cr != lastCanRedo) {
            dirty = d; lastCanUndo = cu; lastCanRedo = cr;
            act.editStateChanged();
        }
    }

    @Override boolean canUndo() { return editing && !saving && !undoStack.isEmpty(); }
    @Override boolean canRedo() { return editing && !saving && !redoStack.isEmpty(); }

    @Override void undo() {
        if (!canUndo()) return;
        Op o = undoStack.remove(undoStack.size() - 1);
        undoChars -= o.removed.length() + o.inserted.length();
        if (!replay(o.start, o.start + o.inserted.length(), o.removed)) { clearUndo(); afterRecord(); return; }
        redoStack.add(o);
        focusAt(o.start + o.removed.length());
        afterRecord();
    }

    @Override void redo() {
        if (!canRedo()) return;
        Op o = redoStack.remove(redoStack.size() - 1);
        if (!replay(o.start, o.start + o.removed.length(), o.inserted)) { clearUndo(); afterRecord(); return; }
        undoStack.add(o);
        undoChars += o.removed.length() + o.inserted.length();
        focusAt(o.start + o.inserted.length());
        afterRecord();
    }

    /** back arrow / back key: in edit mode with changes it asks first */
    @Override boolean wantsBack() { return editing; }

    @Override boolean onBack() {
        if (!editing) return false;
        if (saving) return true;
        if (!dirty) { exitEdit(); return true; }
        new MaterialAlertDialogBuilder(act).setTitle("Save changes?").setMessage("You have unsaved edits to " + file.getName() + ".")
                .setPositiveButton("Save", (d, w) -> applyEdit())
                .setNegativeButton("Discard", (d, w) -> exitEdit())
                .setNeutralButton("Keep editing", null).show();
        return true;
    }

    private void toggleFormat() {
        if (!formatted) {
            try {
                String t = text.trim();
                Object o = new JSONTokener(t).nextValue();
                String pretty;
                if (o instanceof JSONObject) pretty = ((JSONObject) o).toString(2);
                else if (o instanceof JSONArray) pretty = ((JSONArray) o).toString(2);
                else { act.toast("Not valid JSON"); return; }
                shown = pretty.replace("\\/", "/");
                formatted = true;
            } catch (Exception e) { act.toast("Not valid JSON"); return; }
        } else { shown = text; formatted = false; }
        fmtBtn.setText(formatted ? "Original" : "Format");
        final String s = shown;
        act.ex.execute(() -> {
            final List<String> ch = buildChunks(s);
            act.h.post(() -> { if (!act.isFinishing() && !act.isDestroyed()) { applyChunks(ch); rv.scrollToPosition(0); } });
        });
    }

    @Override String extra() {
        return "Lines: " + totalLines + "\nEncoding: " + charset;
    }

    // ---------------- list ----------------
    private class ChunkAdapter extends RecyclerView.Adapter<ChunkAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            final TextView t;
            VH(TextView t) { super(t); this.t = t; }
        }
        @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            TextView t = new TextView(act);
            t.setTypeface(Typeface.MONOSPACE);
            t.setTextIsSelectable(true);
            t.setTextColor(textColor);
            int pad = (int) (16 * act.getResources().getDisplayMetrics().density);
            t.setPadding(pad, 0, pad, 0);
            t.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            return new VH(t);
        }
        @Override public void onBindViewHolder(@NonNull VH h, int p) {
            if (p >= cache.length) return;
            if (cache[p] == null) cache[p] = Highlighter.apply(chunks.get(p), ext, night);
            h.t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            h.t.setText(cache[p]);
        }
        @Override public int getItemCount() { return chunks.size(); }
    }

    // ---------------- edit list (one small EditText per block on screen) ----------------
    /** an EditText that tells the page when backspace / delete is pressed at the edge of its block (that joins it with the block next to it) */
    private static final class BlockEdit extends AppCompatEditText {
        Block blk;
        TextPage page;
        BlockEdit(Context c) { super(c); }

        private boolean caretAt(boolean start) {
            int s = getSelectionStart(), e = getSelectionEnd();
            return s == e && s == (start ? 0 : length());
        }

        @Override public InputConnection onCreateInputConnection(EditorInfo ei) {
            InputConnection ic = super.onCreateInputConnection(ei);
            if (ic == null) return null;
            return new InputConnectionWrapper(ic, true) {
                @Override public boolean deleteSurroundingText(int before, int after) {
                    if (before > 0 && caretAt(true) && page.edgeBack(BlockEdit.this)) return true;
                    if (after > 0 && caretAt(false) && page.edgeFwd(BlockEdit.this)) return true;
                    return super.deleteSurroundingText(before, after);
                }
                @Override public boolean sendKeyEvent(KeyEvent ev) {
                    if (ev.getAction() == KeyEvent.ACTION_DOWN) {
                        if (ev.getKeyCode() == KeyEvent.KEYCODE_DEL && caretAt(true) && page.edgeBack(BlockEdit.this)) return true;
                        if (ev.getKeyCode() == KeyEvent.KEYCODE_FORWARD_DEL && caretAt(false) && page.edgeFwd(BlockEdit.this)) return true;
                    }
                    return super.sendKeyEvent(ev);
                }
            };
        }

        @Override public boolean onKeyDown(int code, KeyEvent ev) {
            if (code == KeyEvent.KEYCODE_DEL && caretAt(true) && page.edgeBack(this)) return true;
            if (code == KeyEvent.KEYCODE_FORWARD_DEL && caretAt(false) && page.edgeFwd(this)) return true;
            return super.onKeyDown(code, ev);
        }
    }

    private class EditAdapter extends RecyclerView.Adapter<EditAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            final BlockEdit et;
            VH(BlockEdit t) { super(t); et = t; }
        }

        @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            final BlockEdit t = new BlockEdit(act);
            t.page = TextPage.this;
            t.setBackground(null);
            t.setTypeface(Typeface.MONOSPACE);
            t.setTextColor(textColor);
            t.setGravity(Gravity.TOP | Gravity.START);
            t.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            t.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
            t.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            t.setSaveEnabled(false);
            t.setIncludeFontPadding(false);
            t.setMinHeight(0); t.setMinimumHeight(0);
            t.setVerticalScrollBarEnabled(false);
            t.setOverScrollMode(View.OVER_SCROLL_NEVER);
            t.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
            t.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
            if (android.os.Build.VERSION.SDK_INT >= 28) t.setFallbackLineSpacing(false);   // much cheaper line measuring (emoji / Hindi fallback fonts)
            int pad = (int) (16 * act.getResources().getDisplayMetrics().density);
            t.setPadding(pad, 0, pad, 0);
            t.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            t.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence c, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence c, int start, int before, int count) {
                    if (quiet || !editing || t.blk == null) return;
                    Block b = t.blk;
                    StringBuilder sb = b.sb;
                    if (start < 0 || start + before > sb.length()) {      // out of step with the box: take its text as it is
                        sb.setLength(0); sb.append(c);
                        clearUndo(); afterRecord();
                        return;
                    }
                    String removed = before > 0 ? sb.substring(start, start + before) : "";
                    String ins = count > 0 ? c.subSequence(start, start + count).toString() : "";
                    if (removed.isEmpty() && ins.isEmpty()) return;
                    sb.replace(start, start + before, ins);
                    int base = startOf(b);
                    if (base < 0) return;
                    record(base + start, removed, ins);
                    if (sb.length() > BLOCK_MAX) {                         // a huge paste: cut that block into small ones again
                        final int caret = base + Math.max(0, t.getSelectionStart());
                        erv.post(() -> {
                            if (!editing) return;
                            int s0 = startOf(b);
                            if (s0 < 0) return;
                            int e0 = s0 + b.sb.length();
                            if (replay(e0, e0, "")) focusAt(Math.min(caret, docLength()));
                        });
                    }
                }
                @Override public void afterTextChanged(Editable e) { }
            });
            return new VH(t);
        }

        @Override public void onBindViewHolder(@NonNull VH h, int p) {
            if (p >= blocks.size()) return;
            Block b = blocks.get(p);
            BlockEdit t = h.et;
            t.blk = b;
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            quiet = true;
            try { t.setText(b.sb); } finally { quiet = false; }
            if (pendBlock == b) t.post(() -> applyPending(t));
        }

        @Override public void onViewAttachedToWindow(@NonNull VH h) {
            h.et.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);   // a zoom may have happened while this row was off screen
        }

        @Override public void onViewRecycled(@NonNull VH h) { h.et.blk = null; }

        @Override public int getItemCount() { return editing ? blocks.size() : 0; }
    }
}
