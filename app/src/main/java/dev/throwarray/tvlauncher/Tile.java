package dev.throwarray.tvlauncher;

import android.content.Context;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.graphics.drawable.Drawable;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** One focusable grid cell: coloured card (banner or icon) + label + notification badge. */
final class Tile extends LinearLayout {
    final Item item;
    private final FrameLayout card;
    private final GradientDrawable border;
    private ImageView icon;
    private int baseIcon;
    private TextView labelView;
    private android.widget.TextClock clockTime;
    private int fill;
    private boolean textSet;
    private View face; // banner or folder preview: scaled when there is no plain icon
    private final TextView badge;
    private final boolean moving;

    Tile(Context c, Item it, int cardW, int cardH, Apps.Res res, List<Drawable> folderPreview, int badgeCount, boolean moving,
         int radiusPx, boolean showLabel, boolean showArrow) {
        super(c);
        this.item = it;
        this.moving = moving;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setFocusable(true);
        setClickable(true);
        setLongClickable(true);
        int pad = UI.dp(c, 4);
        setPadding(pad, pad, pad, pad);
        setClipChildren(false);
        setClipToPadding(false);

        card = new FrameLayout(c);
        card.setBackground(UI.rect(it.bg != 0 ? it.bg : (it.type == Item.FOLDER ? 0xFF3A4660 : UI.CARD), radiusPx, 0, 0));
        border = UI.rect(0, radiusPx, UI.dp(c, 3), moving ? UI.HIGHLIGHT : 0);
        card.setForeground(border);
        addView(card, new LayoutParams(cardW, cardH));

        if (it.type == Item.FOLDER) {
            GridLayout g = new GridLayout(c);
            g.setColumnCount(2);
            g.setRowCount(2);
            int cell = (cardH - 2 * UI.dp(c, 8)) / 2;
            for (int i = 0; i < 4; i++) {
                ImageView mini = new ImageView(c);
                mini.setScaleType(ImageView.ScaleType.FIT_CENTER);
                if (folderPreview != null && i < folderPreview.size()) mini.setImageDrawable(folderPreview.get(i));
                GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                lp.width = cell;
                lp.height = cell;
                lp.setMargins(UI.dp(c, 2), UI.dp(c, 2), UI.dp(c, 2), UI.dp(c, 2));
                g.addView(mini, lp);
            }
            card.addView(g, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            face = g;
        } else {
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(res.d);
        if (res.banner) {
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            final int r = radiusPx;
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
                }
            });
            iv.setClipToOutline(true);
            card.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            face = iv;
        } else {
            int s = it.type == Item.BUILTIN ? UI.dp(c, 36) : cardH - 2 * UI.dp(c, 8);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (res.round) {
                iv.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View v, Outline o) {
                        o.setOval(0, 0, v.getWidth(), v.getHeight());
                    }
                });
                iv.setClipToOutline(true);
            }
            card.addView(iv, new FrameLayout.LayoutParams(s, s, Gravity.CENTER));
            icon = iv;
            baseIcon = s;
        }
        }

        badge = new TextView(c);
        badge.setTextColor(UI.TEXT);
        badge.setTextSize(11);
        badge.setGravity(Gravity.CENTER);
        badge.setMinWidth(UI.dp(c, 20));
        badge.setPadding(UI.dp(c, 5), UI.dp(c, 1), UI.dp(c, 5), UI.dp(c, 1));
        badge.setBackground(UI.rect(0xFFE53935, UI.dp(c, 10), 0, 0));
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        bp.setMargins(0, UI.dp(c, 4), UI.dp(c, 4), 0);
        card.addView(badge, bp);
        setBadge(badgeCount);

        if (showArrow) { // shortcut indicator, bottom-left
            ImageView arrow = new ImageView(c);
            arrow.setImageResource(R.drawable.ic_shortcut_arrow);
            arrow.setColorFilter(UI.TEXT, android.graphics.PorterDuff.Mode.SRC_IN);
            int ap = UI.dp(c, 3);
            arrow.setPadding(ap, ap, ap, ap);
            arrow.setBackground(UI.rect(0xCC000000, UI.dp(c, 9), 0, 0));
            FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(UI.dp(c, 18), UI.dp(c, 18), Gravity.BOTTOM | Gravity.START);
            alp.setMargins(UI.dp(c, 4), 0, 0, UI.dp(c, 4));
            card.addView(arrow, alp);
        }

        TextView label = new PlainText(c);
        labelView = label;
        label.setText(it.displayLabel());
        label.setTextColor(UI.TEXT);
        label.setTextSize(12);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        LayoutParams lp = new LayoutParams(cardW, -2);
        lp.topMargin = UI.dp(c, 4);
        addView(label, lp);
        if (!showLabel) label.setVisibility(GONE);

        if (it.hidden) setAlpha(0.45f);
    }

    /** Section / tile style: fill colour and corner radius. */
    void restyle(int fill, int radiusPx) {
        radius = radiusPx;
        this.fill = fill;
        card.setBackground(UI.rect(fill, radiusPx, 0, 0));
        border.setCornerRadius(radiusPx);
    }

    /** Icon size as a fraction of the default (0.25 to 2). */
    void setIconScale(float f) {
        if (icon == null) {
            if (face != null) {
                face.setScaleX(f);
                face.setScaleY(f);
            }
            return;
        }
        int s = Math.round(baseIcon * f);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) icon.getLayoutParams();
        lp.width = s;
        lp.height = s;
        icon.setLayoutParams(lp);
    }

    /** Icon position inside the tile: horizontal*3 + vertical (see Item.iconAlign). */
    void setIconAlign(int a) {
        if (icon == null) return;
        int h = a / 3, v = a % 3;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) icon.getLayoutParams();
        lp.gravity = (h == 0 ? Gravity.START : h == 2 ? Gravity.END : Gravity.CENTER_HORIZONTAL)
                | (v == 0 ? Gravity.TOP : v == 2 ? Gravity.BOTTOM : Gravity.CENTER_VERTICAL);
        icon.setLayoutParams(lp);
    }

    private android.widget.TextClock clockDate;
    private boolean clockWide = true;
    private float clockScale = 1f;

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (clockDate == null) return;
        boolean wide = w / getResources().getDisplayMetrics().density >= 120 * clockScale;
        if (wide == clockWide && ow != 0) return;
        clockWide = wide;
        if (wide) {
            clockDate.setFormat12Hour("EEEE, MMMM d");
            clockDate.setFormat24Hour("EEEE, MMMM d");
            clockDate.setVisibility(VISIBLE);
        } else {
            clockDate.setFormat12Hour("a");
            clockDate.setFormat24Hour("");
            clockDate.setVisibility(android.text.format.DateFormat.is24HourFormat(getContext()) ? GONE : VISIBLE);
        }
    }

    /** A date and time tile: a live clock in place of the icon (TextClock keeps itself up to date). */
    void setClock(float scale, int align) {
        if (icon == null) return;
        card.removeView(icon);
        icon = null;
        Context c = getContext();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(VERTICAL);
        int h = align / 3, v = align % 3;
        col.setGravity((h == 0 ? Gravity.START : h == 2 ? Gravity.END : Gravity.CENTER_HORIZONTAL)
                | (v == 0 ? Gravity.TOP : v == 2 ? Gravity.BOTTOM : Gravity.CENTER_VERTICAL));
        int edge = UI.dp(c, 6);
        col.setPadding(edge, edge, edge, edge);
        clockScale = scale;
        android.widget.TextClock tc = new PlainClock(c);
        tc.setFormat12Hour("h:mm a");
        tc.setFormat24Hour("HH:mm");
        tc.setTextSize(18 * scale);
        tc.setTextColor(UI.TEXT);
        tc.setSingleLine(true);
        android.widget.TextClock dc = new PlainClock(c);
        clockDate = dc;
        dc.setFormat12Hour("EEEE, MMMM d");
        dc.setFormat24Hour("EEEE, MMMM d");
        dc.setTextSize(11 * scale);
        dc.setTextColor(UI.DIM);
        dc.setSingleLine(true);
        clockTime = tc;
        col.addView(tc, new LayoutParams(-2, -2));
        col.addView(dc, new LayoutParams(-2, -2));
        card.addView(col, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
    }

    private int radius;

    /** Repaints the fill only (Auto colours are worked out from where the tile sits). */
    void setFill(int fill) {
        this.fill = fill;
        card.setBackground(UI.rect(fill, radius, 0, 0));
    }

    /** The card's size, for tiles that span more than one cell. */
    void resize(int w, int h) {
        card.setLayoutParams(new LayoutParams(w, h));
    }

    /** Recolours the label and any clock text (not the badge). */
    void setTextColour(int colour) {
        textSet = true;
        paintText(this, colour);
    }

    private void paintText(View v, int colour) {
        if (v == badge) return;
        if (v instanceof TextView) ((TextView) v).setTextColor(colour);
        else if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) paintText(g.getChildAt(i), colour);
        }
    }

    /** Everything left on Auto takes a colour that reads against what is actually behind it. */
    void autoColours(int behind) {
        int onCard = Theme.onColor(MainActivity.over(fill, behind));
        if (!textSet) {
            labelView.setTextColor(Theme.onColor(behind));
            if (clockTime != null) clockTime.setTextColor(onCard);
            if (clockDate != null) clockDate.setTextColor((onCard & 0x00FFFFFF) | 0xC0000000);
        }
        if (item.shadow) MainActivity.shade(this, true, badge);
        if (icon == null) return;
        boolean stock = item.type == Item.BUILTIN && item.iconText == null && item.iconBuiltin == null && item.customIcon == null;
        if ((stock && item.tint == 0) || (item.iconBuiltin != null && item.iconTextColor == Item.AUTO)) {
            icon.setColorFilter(onCard, android.graphics.PorterDuff.Mode.SRC_IN);
        } else if (item.iconText != null && item.iconTextColor == Item.AUTO) {
            icon.setImageBitmap(Apps.textBitmap(item.iconText, onCard));
        }
    }

    void setBadge(int n) {
        if (n <= 0) {
            badge.setVisibility(GONE);
        } else {
            badge.setText(n > 99 ? "99+" : String.valueOf(n));
            badge.setVisibility(VISIBLE);
        }
    }

    @Override
    protected void onFocusChanged(boolean gained, int direction, Rect previouslyFocused) {
        super.onFocusChanged(gained, direction, previouslyFocused);
        border.setStroke(UI.dp(getContext(), 3), gained ? UI.HIGHLIGHT : (moving ? UI.HIGHLIGHT : 0));
        float s = gained && getWidth() > 0 ? 1f + UI.dp(getContext(), 4) / (float) getWidth() : 1f;
        animate().scaleX(s).scaleY(s).setDuration(120).start();
        if (gained) bringToFront();
    }
}
