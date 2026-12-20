package dev.throwarray.tvlauncher;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Right-edge flyout used for every menu. It keeps a navigation stack: opening a submenu from a row pushes the menu
 * you came from, Back pops to it, and re-showing a menu with the same title (after a value changed) refreshes it in
 * place without closing it or moving your selection. Focus is trapped while open (via Host) and handed back on close.
 */
final class Flyout extends LinearLayout {
    interface Host {
        Flyout flyout();
        void onFlyoutChanged();
    }

    private static final class Page {
        String title;
        List<String> names;
        List<Runnable> acts;
        List<Drawable> icons;
        View view;
        Runnable rebuild;     // re-creates this page (so Back shows fresh values)
        Runnable onDismiss;   // runs when this page is closed or backed out of
        int focusIndex = -1;  // row that opened a deeper page
    }

    private final Host host;
    private final TextView title;
    private final ScrollView scroll;
    private final LinearLayout list;
    private final Deque<Page> stack = new ArrayDeque<>();
    private Page current;
    private Page navigating;      // page whose row action is running right now
    private Runnable pendingDismiss;
    private boolean backing;
    private int serial;
    private int keepIndex = -1;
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

    /** Runs once when the page shown next is closed (or backed out of), after focus has been handed back. */
    void setOnDismiss(Runnable r) {
        pendingDismiss = r;
    }

    boolean isOpen() {
        return open;
    }

    // ------------------------------------------------------------------ showing pages

    void show(String t, List<String> names, List<Runnable> acts) {
        show(t, names, acts, null, null);
    }

    void show(String t, List<String> names, List<Runnable> acts, List<Drawable> icons) {
        show(t, names, acts, icons, null);
    }

    void show(String t, List<String> names, List<Runnable> acts, List<Drawable> icons, Runnable rebuild) {
        Page p = new Page();
        p.title = t;
        p.names = names;
        p.acts = acts;
        p.icons = icons;
        p.rebuild = rebuild;
        present(p);
    }

    void showView(String t, View content) {
        Page p = new Page();
        p.title = t;
        p.view = content;
        present(p);
    }

    private void present(Page p) {
        serial++;
        p.onDismiss = pendingDismiss;
        pendingDismiss = null;
        if (backing) {
            // popped back to a parent: replace what is shown, stack already adjusted
        } else if (navigating != null) {
            if (!navigating.title.equals(p.title)) {
                stack.push(navigating); // deeper: remember where we came from
                keepIndex = -1;
            } else if (p.onDismiss == null) {
                p.onDismiss = navigating.onDismiss; // same menu refreshed after a change
            }
        } else if (open && current != null) {
            if (!current.title.equals(p.title)) stack.push(current);
            else if (p.onDismiss == null) p.onDismiss = current.onDismiss;
        } else {
            stack.clear();
            keepIndex = -1;
        }
        current = p;
        render(p);
    }

    private void render(final Page p) {
        Context c = getContext();
        list.removeAllViews();
        if (p.view != null) {
            list.addView(p.view);
        } else {
            for (int i = 0; i < p.names.size(); i++) {
                if (p.acts.get(i) == null) { // separator
                    View line = new View(c);
                    line.setBackgroundColor(0x44FFFFFF);
                    LayoutParams sp = new LayoutParams(-1, UI.dp(c, 1));
                    sp.topMargin = UI.dp(c, 8);
                    sp.bottomMargin = UI.dp(c, 14);
                    list.addView(line, sp);
                    continue;
                }
                TextView row = UI.chip(c, p.names.get(i));
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setTextSize(15);
                Drawable ic = p.icons == null ? null : p.icons.get(i);
                if (ic != null) {
                    int sz = UI.dp(c, 32);
                    ic.setBounds(0, 0, sz, sz);
                    row.setCompoundDrawables(ic, null, null, null);
                    row.setCompoundDrawablePadding(UI.dp(c, 12));
                }
                final Runnable a = p.acts.get(i);
                row.setOnClickListener(new OnClickListener() {
                    @Override public void onClick(View v) { runRow(a); }
                });
                LayoutParams lp = new LayoutParams(-1, -2);
                lp.bottomMargin = UI.dp(c, 6);
                list.addView(row, lp);
            }
        }
        reveal(p.title);
    }

    private void reveal(String t) {
        title.setText(t);
        if (!open) {
            returnFocus = ((Activity) getContext()).getCurrentFocus();
            open = true;
            setVisibility(VISIBLE);
            if (SystemClock.uptimeMillis() - closedAt < 400) {
                setTranslationX(0); // reopened straight away (a refresh, or a submenu): don't slide again
            } else {
                setTranslationX(UI.dp(getContext(), 380));
                animate().translationX(0).setDuration(140).start();
            }
        }
        scroll.scrollTo(0, 0);
        host.onFlyoutChanged();
        final int want = keepIndex;
        keepIndex = -1;
        post(new Runnable() {
            @Override public void run() {
                if (!open) return;
                if (want >= 0 && want < list.getChildCount() && list.getChildAt(want).requestFocus()) return;
                list.requestFocus();
            }
        });
    }

    // ------------------------------------------------------------------ navigating / closing

    /**
     * A row was chosen. A menu with a rebuild callback stays open: the action runs, and the menu is re-created so its
     * labels show the new values. A picker without one closes and pops back to the menu it came from. A row that
     * opened another page becomes a submenu.
     */
    private void runRow(Runnable a) {
        Page saved = current;
        int before = serial;
        View f = list.getFocusedChild();
        keepIndex = f == null ? -1 : list.indexOfChild(f);
        if (saved != null) saved.focusIndex = keepIndex;
        boolean stay = saved != null && saved.rebuild != null;
        navigating = saved;
        if (!stay) hide();
        try {
            a.run();
        } finally {
            navigating = null;
        }
        if (serial != before) return;
        if (stay && current == saved) {
            keepIndex = saved.focusIndex;
            saved.rebuild.run();
            return;
        }
        if (!stack.isEmpty()) {
            popTo();
            return;
        }
        stack.clear();
        current = null;
        keepIndex = -1;
    }

    /** Returns to the menu one level up, refreshed, opening the flyout if it was closed. */
    private void popTo() {
        Page leaving = current;
        if (leaving != null && leaving.onDismiss != null) {
            Runnable r = leaving.onDismiss;
            leaving.onDismiss = null;
            r.run();
        }
        Page parent = stack.pop();
        keepIndex = parent.focusIndex;
        backing = true;
        try {
            if (parent.rebuild != null) parent.rebuild.run();
            else present(parent);
        } finally {
            backing = false;
        }
    }

    private void hide() {
        if (!open) return;
        open = false;
        closedAt = SystemClock.uptimeMillis();
        animate().cancel();
        setVisibility(GONE);
        host.onFlyoutChanged();
        View r = returnFocus;
        returnFocus = null;
        if (r != null && r.isAttachedToWindow() && r.isShown()) r.requestFocus();
    }

    /** Closes the whole menu stack. */
    void dismiss() {
        Page c = current;
        stack.clear();
        current = null;
        navigating = null;
        keepIndex = -1;
        hide();
        if (c != null && c.onDismiss != null) {
            Runnable r = c.onDismiss;
            c.onDismiss = null;
            r.run();
        }
    }

    /** Back: up one menu level, or close when at the top. */
    void back() {
        if (!open) return;
        if (stack.isEmpty()) {
            dismiss();
            return;
        }
        popTo();
    }
}
