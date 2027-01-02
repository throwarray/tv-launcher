package dev.throwarray.tvlauncher;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

/**
 * Heads-up style popups for incoming notifications, drawn over whatever app is on screen (needs the "draw over other
 * apps" permission and notification access). One popup at a time, auto-dismissed; it never takes focus or input,
 * so it can't interrupt what you're doing. Open the notification centre to act on it.
 */
final class HeadsUp {
    static final String[] POSITIONS = {"Top right", "Top left", "Bottom right", "Bottom left", "Top centre"};
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Map<String, String> last = new HashMap<>();
    private static View current;
    private static WindowManager currentWm;
    private static Runnable remover;

    private HeadsUp() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("headsup", Context.MODE_MULTI_PROCESS);
    }

    static boolean enabled(Context c) {
        return sp(c).getBoolean("on", false);
    }

    static void setEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean("on", on).apply();
    }

    /** Quiet (low-priority) notifications also pop up. On by default, since many apps post on quiet channels. */
    static boolean includeQuiet(Context c) {
        return sp(c).getBoolean("quiet", true);
    }

    static void setIncludeQuiet(Context c, boolean on) {
        sp(c).edit().putBoolean("quiet", on).apply();
    }

    static int seconds(Context c) {
        return sp(c).getInt("secs", 6);
    }

    static void setSeconds(Context c, int s) {
        sp(c).edit().putInt("secs", s).apply();
    }

    static int position(Context c) {
        return Math.max(0, Math.min(POSITIONS.length - 1, sp(c).getInt("pos", 0)));
    }

    static void setPosition(Context c, int p) {
        sp(c).edit().putInt("pos", p).apply();
    }

    static boolean canShow(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }

    /** Called by the notification listener for every posted notification. */
    @SuppressWarnings("deprecation")
    static void onPosted(Context c, StatusBarNotification sbn) {
        if (!enabled(c) || !canShow(c)) return;
        Notification n = sbn.getNotification();
        if (!NotifService.systemAllows(sbn) || sbn.isOngoing() || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0
                || sbn.getPackageName().equals(c.getPackageName())
                || (!includeQuiet(c) && n.priority <= Notification.PRIORITY_LOW)) return;
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(text)) return;
        String sig = title + "|" + text;
        if (sig.equals(last.get(sbn.getKey()))) return; // progress/refresh updates of the same message
        if (last.size() > 100) last.clear();
        last.put(sbn.getKey(), sig);
        show(c, sbn.getPackageName(), title, text);
    }

    static void forget(String key) {
        last.remove(key);
    }

    static void show(final Context c, final String pkg, final CharSequence title, final CharSequence text) {
        main.post(new Runnable() {
            @Override public void run() {
                hide();
                Context app = c.getApplicationContext();
                Theme.apply(new Store(app));
                String label = pkg;
                try {
                    label = String.valueOf(app.getPackageManager().getApplicationLabel(app.getPackageManager().getApplicationInfo(pkg, 0)));
                } catch (Exception ignored) {
                }
                LinearLayout b = new LinearLayout(app);
                b.setOrientation(LinearLayout.HORIZONTAL);
                b.setGravity(Gravity.CENTER_VERTICAL);
                int pad = UI.dp(app, 16);
                b.setPadding(pad, pad, pad, pad);
                b.setBackground(UI.rect((UI.MENU & 0x00FFFFFF) | 0xF5000000, UI.dp(app, 14), UI.dp(app, 1), 0x44FFFFFF));
                ImageView icon = new ImageView(app);
                try {
                    icon.setImageDrawable(Apps.small(app, app.getPackageManager().getApplicationIcon(pkg), Apps.ICON_PX));
                } catch (Exception ignored) {
                }
                b.addView(icon, new LinearLayout.LayoutParams(UI.dp(app, 44), UI.dp(app, 44)));
                LinearLayout col = new LinearLayout(app);
                col.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
                cp.leftMargin = UI.dp(app, 14);
                b.addView(col, cp);
                col.addView(line(app, label, UI.DIM, 12, 1, false));
                if (!TextUtils.isEmpty(title)) col.addView(line(app, title.toString(), UI.TEXT, 17, 1, true));
                if (!TextUtils.isEmpty(text)) col.addView(line(app, text.toString(), UI.TEXT, 14, 2, false));

                WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
                int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(UI.dp(app, 380), -2, type,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
                int pos = position(app);
                lp.gravity = pos == 0 ? Gravity.TOP | Gravity.END : pos == 1 ? Gravity.TOP | Gravity.START
                        : pos == 2 ? Gravity.BOTTOM | Gravity.END : pos == 3 ? Gravity.BOTTOM | Gravity.START
                        : Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                lp.x = UI.dp(app, 40);
                lp.y = UI.dp(app, 32);
                try {
                    wm.addView(b, lp);
                } catch (Exception e) {
                    return; // no overlay permission after all
                }
                b.setAlpha(0f);
                b.animate().alpha(1f).setDuration(180).start();
                current = b;
                currentWm = wm;
                remover = new Runnable() {
                    @Override public void run() { hide(); }
                };
                main.postDelayed(remover, seconds(app) * 1000L);
            }
        });
    }

    private static TextView line(Context c, String s, int color, int sp, int lines, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(sp);
        t.setMaxLines(lines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    static void hide() {
        if (remover != null) main.removeCallbacks(remover);
        remover = null;
        if (current != null && currentWm != null) {
            try {
                currentWm.removeView(current);
            } catch (Exception ignored) {
            }
        }
        current = null;
        currentWm = null;
    }
}
