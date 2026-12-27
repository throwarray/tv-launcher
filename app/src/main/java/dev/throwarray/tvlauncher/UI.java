package dev.throwarray.tvlauncher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.PorterDuff;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** Small programmatic-view helpers (the whole UI is built in code, no layout XML). */
final class UI {
    static final int DEFAULT_ACCENT = 0xFF3D7BD9;
    static final int GOOD = 0xFF7ED68B;
    // Palette: filled in by Theme.apply() from the background (Auto) and the user's accent/highlight overrides.
    static int BG = 0xFF0E1217, CARD = 0xFF2A323D, PILL = 0xFF1B222B, MENU = 0xF2161C24;
    static int TEXT = 0xFFFFFFFF, DIM = 0xFF8A94A0;
    static int FOCUS = DEFAULT_ACCENT, SELECTED = 0xFF1F4E8C, HIGHLIGHT = 0xFFFFFFFF, ON_ACCENT = 0xFFFFFFFF;

    private UI() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rect(int fill, int radiusPx, int strokePx, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        if (strokePx > 0) g.setStroke(strokePx, strokeColor);
        return g;
    }

    /** A focusable text button/chip: blue when focused, darker blue when selected. */
    static TextView chip(Context c, String text) {
        TextView t = new PlainText(c);
        t.setText(text);
        t.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_focused}, {android.R.attr.state_selected}, {}},
                new int[]{ON_ACCENT, Theme.onColor(SELECTED), TEXT}));
        t.setTextSize(14);
        t.setSingleLine(true);
        t.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        t.setFocusable(true);
        t.setClickable(true);
        int r = dp(c, 18);
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_focused}, rect(FOCUS, r, 0, 0));
        sl.addState(new int[]{android.R.attr.state_selected}, rect(SELECTED, r, 0, 0));
        sl.addState(new int[]{}, rect(PILL, r, 0, 0));
        t.setBackground(sl);
        return t;
    }

    /** A non-focusable status pill. */
    static TextView pill(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(13);
        t.setSingleLine(true);
        t.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        t.setBackground(rect(PILL, dp(c, 16), 0, Color.TRANSPARENT));
        return t;
    }

    /** Square focusable icon button (vector drawable tinted white). */
    static FrameLayout iconButton(Context c, int drawableRes, String description) {
        FrameLayout f = new FrameLayout(c);
        f.setFocusable(true);
        f.setClickable(true);
        f.setContentDescription(description);
        int r = dp(c, 12);
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_focused}, rect(FOCUS, r, 0, 0));
        sl.addState(new int[]{}, rect(PILL, r, 0, 0));
        f.setBackground(sl);
        ImageView iv = new ImageView(c);
        iv.setImageResource(drawableRes);
        iv.setColorFilter(TEXT, PorterDuff.Mode.SRC_IN);
        f.addView(iv, new FrameLayout.LayoutParams(dp(c, 24), dp(c, 24), Gravity.CENTER));
        return f;
    }

    /** Focusable section header label (flat, highlights on focus). */
    static TextView header(Context c, String text) {
        TextView t = new PlainText(c);
        t.setText(text);
        t.setTextColor(DIM);
        t.setTextSize(16);
        t.setSingleLine(true);
        t.setPadding(dp(c, 10), dp(c, 6), dp(c, 10), dp(c, 6));
        t.setFocusable(true);
        t.setClickable(true);
        t.setLongClickable(true);
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_focused}, rect(FOCUS, dp(c, 8), 0, 0));
        sl.addState(new int[]{}, rect(0, dp(c, 8), 0, 0));
        t.setBackground(sl);
        return t;
    }
}
