package com.fm.files;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.appbar.MaterialToolbar;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Re-order page: drag the capsules / tabs of one row into the order you like. Saved while you drag. */
public class ReorderActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    static final String X_KEY = "key", X_TITLE = "title", X_NAMES = "names", X_DEFAULT = "defaults";

    private final List<String> items = new ArrayList<>();
    private List<String> defaults = new ArrayList<>();
    private String key;
    private boolean changed;
    private Adapter ad;
    private ItemTouchHelper touch;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this);
        setContentView(R.layout.activity_reorder);
        key = getIntent().getStringExtra(X_KEY);
        if (key == null) key = "x";
        String title = getIntent().getStringExtra(X_TITLE);
        MaterialToolbar tb = findViewById(R.id.toolbar);
        tb.setTitle(title == null ? "Re-order" : title);
        tb.setNavigationOnClickListener(v -> finish());
        String[] names = getIntent().getStringArrayExtra(X_NAMES);
        String[] defs = getIntent().getStringArrayExtra(X_DEFAULT);
        if (names != null) items.addAll(Arrays.asList(names));
        defaults = defs == null ? new ArrayList<>(items) : new ArrayList<>(Arrays.asList(defs));

        RecyclerView rv = findViewById(R.id.rv);
        rv.setLayoutManager(new LinearLayoutManager(this));
        ad = new Adapter();
        rv.setAdapter(ad);
        touch = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override public boolean onMove(@NonNull RecyclerView r, @NonNull RecyclerView.ViewHolder vh, @NonNull RecyclerView.ViewHolder t) {
                int from = vh.getBindingAdapterPosition(), to = t.getBindingAdapterPosition();
                if (from < 0 || to < 0) return false;
                String s = items.remove(from);
                items.add(to, s);
                ad.notifyItemMoved(from, to);
                changed = true;
                Reorder.saveSubset(ReorderActivity.this, key, items);
                return true;
            }
            @Override public void onSwiped(@NonNull RecyclerView.ViewHolder vh, int d) { }
            @Override public boolean isLongPressDragEnabled() { return true; }
            @Override public void onSelectedChanged(RecyclerView.ViewHolder vh, int state) {
                super.onSelectedChanged(vh, state);
                if (state == ItemTouchHelper.ACTION_STATE_DRAG && vh != null) {
                    vh.itemView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    vh.itemView.animate().scaleX(1.03f).scaleY(1.03f).setDuration(180).start();
                }
            }
            @Override public void clearView(@NonNull RecyclerView r, @NonNull RecyclerView.ViewHolder vh) {
                super.clearView(r, vh);
                vh.itemView.animate().scaleX(1f).scaleY(1f).setDuration(200).start();
            }
        });
        touch.attachToRecyclerView(rv);

        findViewById(R.id.btnReset).setOnClickListener(v -> {
            items.clear();
            items.addAll(defaults);
            Reorder.clear(this, key);
            changed = true;
            ad.notifyDataSetChanged();
            Toast.makeText(this, "Back to the default order", Toast.LENGTH_SHORT).show();
        });
    }

    /** the screen underneath rebuilds itself with the new order (see FilesApp: uiVersion) */
    @Override protected void onPause() {
        if (changed) { Profile.uiVersion++; changed = false; }
        super.onPause();
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            final TextView name; final View handle;
            VH(View v) { super(v); name = v.findViewById(R.id.name); handle = v.findViewById(R.id.handle); }
        }
        @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup p, int t) {
            return new VH(LayoutInflater.from(p.getContext()).inflate(R.layout.item_reorder, p, false));
        }
        @Override public void onBindViewHolder(@NonNull final VH h, int pos) {
            h.name.setText(items.get(pos));
            h.handle.setOnTouchListener((v, e) -> {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) touch.startDrag(h);
                return false;
            });
        }
        @Override public int getItemCount() { return items.size(); }
    }
}
