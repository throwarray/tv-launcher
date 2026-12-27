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
 * Right-edge flyout used for every menu, with a navigation stack.
 * - A row in a menu that can refresh (it has a rebuild callback) stays open: the action runs and the menu re-creates
 *   itself, so labels show the new values and focus stays where it was.
 * - A "close" row closes the whole menu when used (it is for actions that finish the job, like App info or Delete).
 * - Any other row in a menu without a rebuild is a picker: after its action it returns to the menu it came from.
 * - Back goes up one level; at the top it closes.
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
        List<Boolean> closes;
        View view;
        Runnable rebuild;
        Runnable onDismiss;
        int focusIndex = -1;
    }

    private final Host host;
    private final TextView title;
    private final ScrollView scroll;
    private final LinearLayout list;
    private final Deque<Page> stack = new ArrayDeque<>();
    private Page current;
    private Page navigating;
    private boolean focusPlus; // which stepper button to return to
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

    /** Runs once when the page shown next is closed (or backed out of). */
    void setOnDismiss(Runnable r) {
        pendingDismiss = r;
    }

    /** True when the menu with this title is the one on screen. */
    boolean showing(String t) {
        return open && current != null && t.equals(current.title);
    }

    boolean isOpen() {
        return open;
    }

    void show(String t, List<String> names, List<Runnable> acts) {
        show(t, names, acts, null, null, null);
    }

    void show(String t, List<String> names, List<Runnable> acts, List<Drawable> icons) {
        show(t, names, acts, icons, null, null);
    }

    void show(String t, List<String> names, List<Runnable> acts, List<Drawable> icons, Runnable rebuild) {
        show(t, names, acts, icons, rebuild, null);
    }

    void show(String t, List<String> names, List<Runnable> acts, List<Drawable> icons, Runnable rebuild, List<Boolean> closes) {
        Page p = new Page();
        p.title = t;
        p.names = names;
        p.acts = acts;
        p.icons = icons;
        p.rebuild = rebuild;
        p.closes = closes;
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
            // popped back to a parent: replace what is shown, the stack is already adjusted
        } else if (navigating != null) {
            if (!navigating.title.equals(p.title)) {
                stack.push(navigating);
                keepIndex = -1;
            } else if (p.onDismiss == null) {
                p.onDismiss = navigating.onDismiss;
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
                if (p.acts.get(i) == null) {
                    View line = new View(c);
                    line.setBackgroundColor(0x44FFFFFF);
                    LayoutParams sp = new LayoutParams(-1, UI.dp(c, 1));
                    sp.topMargin = UI.dp(c, 8);
                    sp.bottomMargin = UI.dp(c, 14);
                    list.addView(line, sp);
                    continue;
                }
                if (p.acts.get(i) instanceof Dialogs.Stepper) {
                    final Dialogs.Stepper st = (Dialogs.Stepper) p.acts.get(i);
                    LinearLayout line = new LinearLayout(c);
                    line.setGravity(Gravity.CENTER_VERTICAL);
                    TextView name = new TextView(c);
                    name.setText(p.names.get(i));
                    name.setTextColor(UI.TEXT);
                    name.setTextSize(15);
                    name.setPadding(UI.dp(c, 8), 0, 0, 0);
                    line.addView(name, new LayoutParams(0, -2, 1f));
                    TextView less = UI.chip(c, "−"), more = UI.chip(c, "+");
                    less.setOnClickListener(new OnClickListener() {
                        @Override public void onClick(View v) { focusPlus = false; runRow(st.minus, false); }
                    });
                    more.setOnClickListener(new OnClickListener() {
                        @Override public void onClick(View v) { focusPlus = true; runRow(st.plus, false); }
                    });
                    LayoutParams bl = new LayoutParams(UI.dp(c, 56), -2);
                    bl.rightMargin = UI.dp(c, 8);
                    less.setGravity(Gravity.CENTER);
                    more.setGravity(Gravity.CENTER);
                    line.addView(less, bl);
                    line.addView(more, new LayoutParams(UI.dp(c, 56), -2));
                    LayoutParams ll = new LayoutParams(-1, -2);
                    ll.bottomMargin = UI.dp(c, 6);
                    list.addView(line, ll);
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
                final boolean cl = p.closes != null && i < p.closes.size() && p.closes.get(i);
                row.setOnClickListener(new OnClickListener() {
                    @Override public void onClick(View v) { runRow(a, cl); }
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
                setTranslationX(0);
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
                if (want >= 0 && want < list.getChildCount()) {
                    View child = list.getChildAt(want);
                    if (child instanceof LinearLayout && ((LinearLayout) child).getChildCount() == 3) {
                        child = ((LinearLayout) child).getChildAt(focusPlus ? 2 : 1);
                    }
                    if (child.requestFocus()) return;
                }
                list.requestFocus();
            }
        });
    }

    private void runRow(Runnable a, boolean close) {
        Page saved = current;
        int before = serial;
        View f = list.getFocusedChild();
        keepIndex = f == null ? -1 : list.indexOfChild(f);
        if (saved != null) saved.focusIndex = keepIndex;
        boolean stay = !close && saved != null && saved.rebuild != null;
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
        if (!close && !stack.isEmpty()) {
            popTo();
            return;
        }
        stack.clear();
        current = null;
        keepIndex = -1;
    }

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

    /** Back: up one menu level, or close at the top. */
    void back() {
        if (!open) return;
        if (stack.isEmpty()) {
            dismiss();
            return;
        }
        popTo();
    }
}
