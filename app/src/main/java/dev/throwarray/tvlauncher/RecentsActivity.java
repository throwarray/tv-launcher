package dev.throwarray.tvlauncher;

import android.animation.LayoutTransition;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Recent apps carousel over whatever is on screen. LEFT/RIGHT browse, OK opens, DOWN force-stops an active app
 * (and removes an already-stopped one from the list), UP or Back closes.
 */
public class RecentsActivity extends Activity {
    private LinearLayout row;
    private HorizontalScrollView scroll;
    private TextView status;
    private final List<Recents.Entry> entries = new ArrayList<>();
    private boolean activeKnown;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ShizukuHelper.init(this);
        Theme.apply(new Store(this));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor((UI.BG & 0x00FFFFFF) | 0xE6000000);

        TextView title = new TextView(this);
        title.setText("Recent apps");
        title.setTextColor(UI.TEXT);
        title.setTextSize(26);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tp.setMargins(UI.dp(this, 64), UI.dp(this, 40), 0, 0);
        root.addView(title, tp);

        scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        // end padding = half a screen minus half a card, so the first and last cards can sit in the centre
        int cardSlot = UI.dp(this, 260) + UI.dp(this, 32) + UI.dp(this, 16);
        int side = Math.max(UI.dp(this, 56), (getResources().getDisplayMetrics().widthPixels - cardSlot) / 2);
        row.setPadding(side, UI.dp(this, 32), side, UI.dp(this, 32));
        scroll.addView(row);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));

        status = new TextView(this);
        status.setTextColor(UI.DIM);
        status.setTextSize(15);
        status.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        sp.bottomMargin = UI.dp(this, 36);
        root.addView(status, sp);

        setContentView(root);
        status.setText("Loading…");
        Recents.load(this, new Recents.Cb() {
            @Override public void done(List<Recents.Entry> list, boolean known) {
                entries.clear();
                entries.addAll(list);
                activeKnown = known;
                populate();
            }
        });
    }

    private void populate() {
        row.removeAllViews();
        if (entries.isEmpty()) {
            status.setText(ShizukuHelper.ready()
                    ? "No recent apps"
                    : "No recent apps yet. Connect Shizuku, or enable recents tracking in the launcher menu (Permissions).");
            return;
        }
        status.setText("◀ ▶ browse     OK open     ▼ close app     ▲ / Back exit"
                + (activeKnown ? "" : "\nActive apps can't be detected without Shizuku; ▼ still stops them."));
        for (Recents.Entry e : entries) row.addView(card(e));
        // like Alt-Tab: start on the previous app, not the one you were just in
        row.getChildAt(Math.min(1, row.getChildCount() - 1)).requestFocus();
    }

    private View card(final Recents.Entry e) {
        final int w = UI.dp(this, 260), h = w * 9 / 16;
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setFocusable(true);
        card.setClickable(true);
        int pad = UI.dp(this, 16); // room for the focus ring and the zoom, so nothing gets clipped
        card.setPadding(pad, pad, pad, pad);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = UI.dp(this, 16);
        card.setLayoutParams(lp);

        final int radius = UI.dp(this, 12);
        final FrameLayout face = new FrameLayout(this);
        face.setBackground(UI.rect(UI.CARD, radius, 0, 0));
        final GradientDrawable ring = UI.rect(0, radius, UI.dp(this, 3), 0);
        face.setForeground(ring); // drawn above the artwork, so it's visible on banners too
        ImageView iv = new ImageView(this);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        iv.setClipToOutline(true);
        Drawable d = e.banner;
        if (d != null) {
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            face.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            d = e.icon;
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            face.addView(iv, new FrameLayout.LayoutParams(h - UI.dp(this, 24), h - UI.dp(this, 24), Gravity.CENTER));
        }
        iv.setImageDrawable(d);
        final View dot = new View(this);
        dot.setBackground(UI.rect(UI.GOOD, UI.dp(this, 7), 0, 0));
        FrameLayout.LayoutParams dp = new FrameLayout.LayoutParams(UI.dp(this, 14), UI.dp(this, 14), Gravity.TOP | Gravity.END);
        dp.setMargins(0, UI.dp(this, 8), UI.dp(this, 8), 0);
        dot.setVisibility(e.active ? View.VISIBLE : View.GONE);
        face.addView(dot, dp);
        card.addView(face, new LinearLayout.LayoutParams(w, h));

        TextView label = new TextView(this);
        label.setText(e.label);
        label.setTextColor(UI.TEXT);
        label.setTextSize(16);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(w, -2);
        ll.topMargin = UI.dp(this, 8);
        card.addView(label, ll);

        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean focused) {
                float z = focused && v.getWidth() > 0 ? 1f + UI.dp(v.getContext(), 4) / (float) v.getWidth() : 1f;
                v.animate().scaleX(z).scaleY(z).setDuration(120).start();
                ring.setStroke(UI.dp(RecentsActivity.this, 3), focused ? UI.HIGHLIGHT : 0);
                v.setZ(focused ? UI.dp(RecentsActivity.this, 8) : 0); // draw above neighbours without reordering them
                if (focused) centre(v);
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { open(e); }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                quickMenu(e, card);
                return true;
            }
        });
        card.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int keyCode, KeyEvent ev) {
                if (keyCode == KeyEvent.KEYCODE_MENU && ev.getAction() == KeyEvent.ACTION_DOWN) {
                    quickMenu(e, card);
                    return true;
                }
                if (keyCode != KeyEvent.KEYCODE_DPAD_DOWN && keyCode != KeyEvent.KEYCODE_DPAD_UP) return false;
                if (ev.getAction() == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) openAllApps();
                    else down(e, card, dot);
                }
                return true;
            }
        });
        return card;
    }

    /** DOWN: force-stop the app and take it off the list. */
    private void down(final Recents.Entry e, final View card, final View dot) {
        Recents.kill(this, e.pkg, new Runnable() {
            @Override public void run() { }
        });
        removeCard(e, card);
    }

    /** Takes a card off the list: focus moves to a neighbour first, then the card fades out. */
    private void removeCard(final Recents.Entry e, final View card) {
        int i = row.indexOfChild(card);
        View next = i + 1 < row.getChildCount() ? row.getChildAt(i + 1) : (i > 0 ? row.getChildAt(i - 1) : null);
        if (next != null) next.requestFocus();
        Recents.forget(this, e.pkg);
        entries.remove(e);
        card.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(180).withEndAction(new Runnable() {
            @Override public void run() {
                row.removeView(card);
                if (row.getChildCount() == 0) finish();
            }
        }).start();
    }

    /** Long-press or Menu on a card: quick actions. */
    private void quickMenu(final Recents.Entry e, final View card) {
        Dialogs.Menu m = new Dialogs.Menu(this, e.label);
        m.add("Open", new Runnable() {
            @Override public void run() { open(e); }
        });
        m.add("Stop app", new Runnable() {
            @Override public void run() {
                Recents.kill(RecentsActivity.this, e.pkg, new Runnable() {
                    @Override public void run() { }
                });
                Toast.makeText(RecentsActivity.this, "Stopped " + e.label, Toast.LENGTH_SHORT).show();
            }
        });
        m.add("Remove from list", new Runnable() {
            @Override public void run() { removeCard(e, card); }
        });
        m.add("App info", new Runnable() {
            @Override public void run() {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + e.pkg)));
                } catch (Exception ex) {
                    Toast.makeText(RecentsActivity.this, "App info isn't available on this device", Toast.LENGTH_SHORT).show();
                }
            }
        });
        m.show();
    }

    /** UP from the recents list opens All apps. */
    private void openAllApps() {
        startActivity(new Intent(this, AllAppsActivity.class));
        finish();
    }

    /** Keep the focused card in the middle of the screen (and fully in frame). */
    private void centre(final View card) {
        scroll.post(new Runnable() {
            @Override public void run() {
                int x = card.getLeft() + card.getWidth() / 2 - scroll.getWidth() / 2;
                scroll.smoothScrollTo(Math.max(0, x), 0);
            }
        });
    }

    private final java.util.Set<String> killedOnce = new java.util.HashSet<>();

    private void open(Recents.Entry e) {
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(e.pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(e.pkg);
        if (i == null) {
            Toast.makeText(this, "Couldn't open " + e.label, Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
