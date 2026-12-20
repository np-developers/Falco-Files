package com.fm.files;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import androidx.appcompat.widget.AppCompatTextView;

/**
 * One-line text that, when too long, scrolls sideways without stopping like a news ticker:
 * as the end of the name leaves on the left, the same name is already coming in from the right. Short text stays still.
 */
public class TickerView extends AppCompatTextView {
    private float off;            // how far the text has moved left (px)
    private long last;
    private String shown = "";
    private final float speed;    // px per second
    private final float gap;      // space between the end of the name and its next copy

    public TickerView(Context c) { this(c, null); }
    public TickerView(Context c, AttributeSet a) {
        super(c, a);
        float d = c.getResources().getDisplayMetrics().density;
        speed = 38 * d; gap = 56 * d;
        setSingleLine(true);
        setEllipsize(null);
    }

    @Override protected void onTextChanged(CharSequence t, int s, int b, int a) {
        super.onTextChanged(t, s, b, a);
        String n = t == null ? "" : t.toString();
        if (!n.equals(shown)) { shown = n; off = 0f; last = 0; }   // same text again: the scroll goes on, no restart
    }

    @Override protected void onDraw(Canvas c) {
        String t = shown;
        float avail = getWidth() - getTotalPaddingLeft() - getTotalPaddingRight();
        float w = getPaint().measureText(t);
        if (t.isEmpty() || w <= avail || avail <= 0) { off = 0f; last = 0; super.onDraw(c); return; }
        long now = android.os.SystemClock.uptimeMillis();
        if (last != 0) off += (now - last) / 1000f * speed;
        last = now;
        float cycle = w + gap;
        if (off >= cycle) off %= cycle;
        getPaint().setColor(getCurrentTextColor());
        c.save();
        c.clipRect(getTotalPaddingLeft(), 0, getWidth() - getTotalPaddingRight(), getHeight());
        float x = getTotalPaddingLeft() - off, y = getBaseline();
        for (int i = 0; i < 2; i++) c.drawText(t, x + i * cycle, y, getPaint());
        c.restore();
        postInvalidateOnAnimation();
    }

    @Override protected void onDetachedFromWindow() { last = 0; super.onDetachedFromWindow(); }
    @Override protected void onWindowVisibilityChanged(int v) { super.onWindowVisibilityChanged(v); last = 0; if (v == VISIBLE) invalidate(); }
}
