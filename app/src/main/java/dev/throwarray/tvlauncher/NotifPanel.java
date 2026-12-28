package dev.throwarray.tvlauncher;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.StateListDrawable;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Right-edge notification centre. OK on a row opens the notification; the chips on the right mark it
 * read/unread or dismiss it. Read notifications are dimmed and no longer counted in badges. No nested menus.
 */
final class NotifPanel extends LinearLayout {
    interface Host {
        void grantAccess();
        void close();
    }

    private static final class Row {
        View main, read, dismiss;
    }

    private final Host host;
    private final LinearLayout list;
    private final TextView empty, grant, clear, markAll;

    NotifPanel(final Context c, final Host host) {
        super(c);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(UI.MENU);
        int pad = UI.dp(c, 20);
        setPadding(pad, pad, pad, pad);
        setClickable(true);

        TextView title = new TextView(c);
        title.setText("Notifications");
        title.setTextColor(UI.TEXT);
        title.setTextSize(22);
        addView(title);

        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(HORIZONTAL);
        markAll = UI.chip(c, "Mark all read");
        markAll.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { NotifService.markAllRead(c); }
        });
        clear = UI.chip(c, "Clear all");
        clear.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                NotifService s = NotifService.instance;
                if (s != null) s.cancelAllNotifications();
            }
        });
        TextView close = UI.chip(c, "Close");
        close.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { host.close(); }
        });
        View[] chips = {markAll, clear, close};
        for (View v : chips) {
            LayoutParams bp = new LayoutParams(-2, -2);
            bp.rightMargin = UI.dp(c, 8);
            bar.addView(v, bp);
        }
        LayoutParams barLp = new LayoutParams(-2, -2);
        barLp.topMargin = UI.dp(c, 10);
        barLp.bottomMargin = UI.dp(c, 10);
        addView(bar, barLp);

        grant = UI.chip(c, "Grant notification access");
        grant.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { host.grantAccess(); }
        });
        addView(grant);

        empty = new TextView(c);
        empty.setTextColor(UI.DIM);
        empty.setTextSize(15);
        empty.setPadding(0, UI.dp(c, 10), 0, 0);
        addView(empty);

        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(c);
        list.setOrientation(VERTICAL);
        sv.addView(list, new ScrollView.LayoutParams(-1, -2));
        addView(sv, new LayoutParams(-1, 0, 1f));
    }

    private View row(final Context c, final StatusBarNotification s) {
        PackageManager pm = c.getPackageManager();
        final boolean isRead = NotifService.isRead(s);
        final Row r = new Row();
        LinearLayout wrap = new LinearLayout(c);
        wrap.setOrientation(HORIZONTAL);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams wp = new LayoutParams(-1, -2);
        wp.bottomMargin = UI.dp(c, 6);
        wrap.setLayoutParams(wp);

        LinearLayout main = new LinearLayout(c);
        main.setOrientation(HORIZONTAL);
        main.setGravity(Gravity.CENTER_VERTICAL);
        int p = UI.dp(c, 10);
        main.setPadding(p, p, p, p);
        main.setFocusable(true);
        main.setClickable(true);
        main.setAlpha(isRead ? 0.5f : 1f);
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_focused}, UI.rect((UI.FOCUS & 0x00FFFFFF) | 0x88000000, UI.dp(c, 10), 0, 0));
        sl.addState(new int[]{}, UI.rect(0, UI.dp(c, 10), 0, 0));
        main.setBackground(sl);
        wrap.addView(main, new LayoutParams(0, -2, 1f));
        r.main = main;

        ImageView icon = new ImageView(c);
        try {
            icon.setImageDrawable(Apps.small(icon.getContext(), pm.getApplicationIcon(s.getPackageName()), Apps.ICON_PX));
        } catch (Exception ignored) {
        }
        main.addView(icon, new LayoutParams(UI.dp(c, 40), UI.dp(c, 40)));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(VERTICAL);
        LayoutParams cp = new LayoutParams(0, -2, 1f);
        cp.leftMargin = p;
        main.addView(col, cp);

        Notification n = s.getNotification();
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        String app;
        try {
            app = pm.getApplicationLabel(pm.getApplicationInfo(s.getPackageName(), 0)).toString();
        } catch (Exception e) {
            app = s.getPackageName();
        }
        String when = DateUtils.getRelativeTimeSpanString(s.getPostTime()).toString();
        col.addView(line(c, app + " · " + when + (s.isOngoing() ? " · ongoing" : ""), UI.DIM, 12, 1));
        if (!TextUtils.isEmpty(title)) col.addView(line(c, title.toString(), UI.TEXT, 15, 1));
        if (!TextUtils.isEmpty(text)) col.addView(line(c, text.toString(), UI.DIM, 13, 2));

        final PendingIntent pi = n.contentIntent;
        main.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (pi == null) {
                    Dialogs.toast(c, "This notification has nothing to open");
                    return;
                }
                try {
                    pi.send();
                    NotifService.setRead(c, s, true); // opening it counts as reading it
                    host.close();
                } catch (PendingIntent.CanceledException e) {
                    Dialogs.toast(c, "That notification can't be opened any more");
                }
            }
        });

        if (!s.isOngoing()) {
            TextView rd = UI.chip(c, isRead ? "Unread" : "Read");
            rd.setContentDescription(isRead ? "Mark as unread" : "Mark as read");
            rd.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) { NotifService.setRead(c, s, !isRead); }
            });
            LayoutParams rp = new LayoutParams(-2, -2);
            rp.leftMargin = UI.dp(c, 6);
            wrap.addView(rd, rp);
            r.read = rd;

            TextView x = UI.chip(c, "✕");
            x.setContentDescription("Dismiss");
            x.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    NotifService svc = NotifService.instance;
                    if (svc != null) svc.cancelNotification(s.getKey());
                }
            });
            LayoutParams xp = new LayoutParams(-2, -2);
            xp.leftMargin = UI.dp(c, 6);
            wrap.addView(x, xp);
            r.dismiss = x;
        }
        wrap.setTag(r);
        return wrap;
    }

    private static TextView line(Context c, String s, int color, int sp, int maxLines) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(sp);
        t.setMaxLines(maxLines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /** Rebuilds the rows, keeping focus on the same row and the same control (row / read / dismiss). */
    void refresh() {
        Context c = getContext();
        int idx = -1, which = 0;
        View f = findFocus();
        if (f != null) {
            for (int i = 0; i < list.getChildCount(); i++) {
                Row r = (Row) list.getChildAt(i).getTag();
                if (f == r.main) { idx = i; which = 0; }
                else if (f == r.read) { idx = i; which = 1; }
                else if (f == r.dismiss) { idx = i; which = 2; }
            }
        }
        boolean access = NotifService.instance != null;
        List<StatusBarNotification> data = new ArrayList<>(NotifService.active);
        list.removeAllViews();
        for (StatusBarNotification s : data) list.addView(row(c, s));
        grant.setVisibility(access ? GONE : VISIBLE);
        clear.setVisibility(access ? VISIBLE : GONE);
        markAll.setVisibility(access ? VISIBLE : GONE);
        empty.setVisibility(data.isEmpty() ? VISIBLE : GONE);
        empty.setText(access ? "No notifications" : "Notification access is off, so nothing can be shown.");
        if (idx >= 0) {
            if (list.getChildCount() == 0) {
                (access ? clear : grant).requestFocus();
            } else {
                Row r = (Row) list.getChildAt(Math.min(idx, list.getChildCount() - 1)).getTag();
                View target = which == 1 ? r.read : which == 2 ? r.dismiss : r.main;
                (target != null ? target : r.main).requestFocus();
            }
        }
    }

    void focusFirst() {
        if (list.getChildCount() > 0) ((Row) list.getChildAt(0).getTag()).main.requestFocus();
        else if (grant.getVisibility() == VISIBLE) grant.requestFocus();
        else clear.requestFocus();
    }
}
