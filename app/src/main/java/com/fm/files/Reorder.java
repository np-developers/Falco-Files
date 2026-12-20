package com.fm.files;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import com.google.android.material.tabs.TabLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Order of every capsule / tab row in the app (home navigation, Recent categories, search + app tabs, filter chips).
 * A long press on any capsule opens the re-order page; the order is stored per row ("key") by label.
 */
final class Reorder {
    private Reorder() { }

    private static final String SEP = "\u001f";
    private static final String PREFIX = "ord_";

    // ---------- storage ----------
    static List<String> stored(Context c, String key) {
        String s = Utils.prefs(c).getString(PREFIX + key, "");
        List<String> l = new ArrayList<>();
        if (s == null || s.isEmpty()) return l;
        for (String p : s.split(SEP)) if (!p.isEmpty()) l.add(p);
        return l;
    }

    /** the labels the user can see now were re-ordered: they go first in that order, labels not shown right now keep their place after them */
    static void saveSubset(Context c, String key, List<String> shown) {
        List<String> out = new ArrayList<>(shown);
        for (String s : stored(c, key)) if (!out.contains(s)) out.add(s);
        Utils.prefs(c).edit().putString(PREFIX + key, TextUtils.join(SEP, out)).apply();
    }

    static void clear(Context c, String key) { Utils.prefs(c).edit().remove(PREFIX + key).apply(); }

    static void clearAll(Context c) {
        android.content.SharedPreferences sp = Utils.prefs(c);
        android.content.SharedPreferences.Editor e = sp.edit();
        for (Map.Entry<String, ?> en : sp.getAll().entrySet()) if (en.getKey().startsWith(PREFIX)) e.remove(en.getKey());
        e.apply();
    }

    // ---------- order of a fixed set (tabs / pages) ----------
    /** names in their natural (logical) order -> display position -> logical index */
    static int[] perm(Context c, String key, String[] names) {
        final List<String> st = stored(c, key);
        final int n = names.length;
        final int[] rank = new int[n];
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) {
            idx[i] = i;
            int r = st.indexOf(names[i]);
            rank[i] = r < 0 ? 1000 + i : r;
        }
        Arrays.sort(idx, (a, b) -> Integer.compare(rank[a], rank[b]));
        int[] o = new int[n];
        for (int i = 0; i < n; i++) o[i] = idx[i];
        return o;
    }

    static int[] inverse(int[] ord) {
        int[] inv = new int[ord.length];
        for (int i = 0; i < ord.length; i++) inv[ord[i]] = i;
        return inv;
    }

    static int[] identity(int n) {
        int[] o = new int[n];
        for (int i = 0; i < n; i++) o[i] = i;
        return o;
    }

    // ---------- the re-order page ----------
    static void open(Activity a, String key, String title, List<String> current, List<String> defaults) {
        Intent i = new Intent(a, ReorderActivity.class)
                .putExtra(ReorderActivity.X_KEY, key)
                .putExtra(ReorderActivity.X_TITLE, title)
                .putExtra(ReorderActivity.X_NAMES, current.toArray(new String[0]))
                .putExtra(ReorderActivity.X_DEFAULT, defaults.toArray(new String[0]));
        a.startActivity(i);
    }

    /** label of a chip: "Images • 12" and "Images • 14" are the same capsule */
    static String label(CharSequence t) {
        String s = t == null ? "" : t.toString();
        int i = s.indexOf(" \u2022 ");
        return i > 0 ? s.substring(0, i) : s;
    }

    // ---------- chip rows ----------
    /** sorts the chips of [g] by the saved order and opens the re-order page on a long press of any chip. Call after the chips were (re)built. */
    static void chips(final Activity a, final ViewGroup g, final String key, final String title) {
        final int n = g.getChildCount();
        if (n == 0) return;
        final List<View> orig = new ArrayList<>();
        final List<String> defaults = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            View v = g.getChildAt(i);
            orig.add(v);
            defaults.add(label(v instanceof android.widget.TextView ? ((android.widget.TextView) v).getText() : ""));
        }
        final List<String> st = stored(a, key);
        final List<View> sorted = new ArrayList<>(orig);
        final List<String> labels = defaults;
        Collections.sort(sorted, (x, y) -> {
            int ix = orig.indexOf(x), iy = orig.indexOf(y);
            int rx = st.indexOf(labels.get(ix)), ry = st.indexOf(labels.get(iy));
            return Integer.compare(rx < 0 ? 1000 + ix : rx, ry < 0 ? 1000 + iy : ry);
        });
        if (!sorted.equals(orig)) {
            g.removeAllViews();
            for (View v : sorted) g.addView(v);
        }
        for (View v : sorted) {
            v.setOnLongClickListener(x -> {
                List<String> now = new ArrayList<>();
                for (int i = 0; i < g.getChildCount(); i++) {
                    View c = g.getChildAt(i);
                    now.add(label(c instanceof android.widget.TextView ? ((android.widget.TextView) c).getText() : ""));
                }
                open(a, key, title, now, defaults);
                return true;
            });
        }
    }

    // ---------- tab rows ----------
    /** long press on any tab of [tabs] opens the re-order page. [defaults] = the tabs in their natural order */
    static void tabs(final Activity a, final TabLayout tabs, final String key, final String title, final String[] defaults, final int[] ord) {
        if (tabs.getChildCount() == 0 || !(tabs.getChildAt(0) instanceof ViewGroup)) return;
        ViewGroup strip = (ViewGroup) tabs.getChildAt(0);
        final List<String> now = new ArrayList<>();
        for (int d = 0; d < ord.length; d++) now.add(defaults[ord[d]]);
        for (int i = 0; i < strip.getChildCount(); i++) {
            strip.getChildAt(i).setOnLongClickListener(v -> {
                open(a, key, title, now, Arrays.asList(defaults));
                return true;
            });
        }
    }
}
