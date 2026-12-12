package dev.throwarray.tvlauncher;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** Right-edge flyout used for every menu. Slides in, traps D-pad focus (via Host), restores focus on close. */
final class Flyout extends LinearLayout {
    interface Host {
        Flyout flyout();
        void onFlyoutChanged();
    }

    private final Host host;
    private final TextView title;
    private final ScrollView scroll;
    private final LinearLayout list;
    private View returnFocus;
    private boolean open;
    private long closedAt;

    Flyout(Context c, Host host) {
        super(c);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(UI.MENU);
        int pad = UI.dp(c, 20);
        setPadding(pad, pad, pad, pad);
        setClickable(true);

        title = new TextView(c);
        title.setTextColor(UI.TEXT);
        title.setTextSize(20);
        title.setSingleLine(true);
        title.setPadding(0, 0, 0, UI.dp(c, 12));
        addView(title);

        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(c);
        list.setOrientation(VERTICAL);
        scroll.addView(list, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, 0, 1f));
        setVisibility(GONE);
    }

    boolean isOpen() {
        return open;
    }

    void show(String t, List<String> names, List<Runnable> acts) {
        show(t, names, acts, null);
    }

    void show(String t, List<String> names, final List<Runnable> acts, List<android.graphics.drawable.Drawable> icons) {
        Context c = getContext();
        list.removeAllViews();
        for (int i = 0; i < names.size(); i++) {
            if (acts.get(i) == null) { // separator
                View line = new View(c);
                line.setBackgroundColor(0x44FFFFFF);
                LayoutParams sp = new LayoutParams(-1, UI.dp(c, 1));
                sp.topMargin = UI.dp(c, 8);
                sp.bottomMargin = UI.dp(c, 14);
                list.addView(line, sp);
                continue;
            }
            TextView row = UI.chip(c, names.get(i));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setTextSize(15);
            android.graphics.drawable.Drawable ic = icons == null ? null : icons.get(i);
            if (ic != null) {
                int sz = UI.dp(c, 32);
                ic.setBounds(0, 0, sz, sz);
                row.setCompoundDrawables(ic, null, null, null);
                row.setCompoundDrawablePadding(UI.dp(c, 12));
            }
            final Runnable a = acts.get(i);
            row.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    dismiss();
                    a.run();
                }
            });
            LayoutParams lp = new LayoutParams(-1, -2);
            lp.bottomMargin = UI.dp(c, 6);
            list.addView(row, lp);
        }
        reveal(t);
    }

    void showView(String t, View content) {
        list.removeAllViews();
        list.addView(content);
        reveal(t);
    }

    private void reveal(String t) {
        title.setText(t);
        if (!open) {
            View f = ((Activity) getContext()).getCurrentFocus();
            returnFocus = f;
            open = true;
            setVisibility(VISIBLE);
            if (android.os.SystemClock.uptimeMillis() - closedAt < 400) {
                setTranslationX(0); // reopened straight away (e.g. resizing): don't slide again
            } else {
                setTranslationX(UI.dp(getContext(), 380));
                animate().translationX(0).setDuration(140).start();
            }
        }
        scroll.scrollTo(0, 0);
        host.onFlyoutChanged();
        post(new Runnable() {
            @Override public void run() {
                if (open) list.requestFocus();
            }
        });
    }

    void dismiss() {
        if (!open) return;
        open = false;
        closedAt = android.os.SystemClock.uptimeMillis();
        animate().cancel();
        setVisibility(GONE);
        host.onFlyoutChanged();
        View r = returnFocus;
        returnFocus = null;
        if (r != null && r.isAttachedToWindow() && r.isShown()) r.requestFocus();
    }
}
