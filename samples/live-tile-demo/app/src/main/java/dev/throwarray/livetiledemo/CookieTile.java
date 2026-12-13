package dev.throwarray.livetiledemo;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.RemoteViews;

/**
 * A cookie clicker living on the Home screen. The buttons are broadcast PendingIntents back to this receiver; each
 * tap changes state and pushes a fresh view. Ovens add cookies per second, settled from timestamps so it keeps
 * counting even if this process was killed in between.
 */
public class CookieTile extends BroadcastReceiver {
    private static final String ACTION_BAKE = "dev.throwarray.livetiledemo.BAKE";
    private static final String ACTION_BUY = "dev.throwarray.livetiledemo.BUY";
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static Context appCtx;
    private static boolean ticking;

    private static final Runnable TICK = new Runnable() {
        @Override public void run() {
            ticking = false;
            if (appCtx == null) return;
            long[] s = load(appCtx);
            settle(s);
            save(appCtx, s);
            render(appCtx, s);
            schedule(s);
        }
    };

    @Override
    public void onReceive(Context c, Intent i) {
        appCtx = c.getApplicationContext();
        long[] s = load(c); // {cookies, ovens, lastMillis}
        settle(s);
        String a = i.getAction();
        if (ACTION_BAKE.equals(a)) {
            s[0]++;
        } else if (ACTION_BUY.equals(a)) {
            long cost = cost(s);
            if (s[0] >= cost) {
                s[0] -= cost;
                s[1]++;
            }
        } else if (!LiveTile.handleAttach(i, CookieTile.class)) {
            return;
        }
        save(c, s);
        render(c, s);
        schedule(s);
    }

    private static long cost(long[] s) {
        return 10 + 5 * s[1];
    }

    private static void schedule(long[] s) {
        if (s[1] > 0 && !ticking && LiveTile.attached(CookieTile.class)) {
            ticking = true;
            H.postDelayed(TICK, 1000);
        }
    }

    private static void render(Context c, long[] s) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.tile_cookie);
        rv.setTextViewText(R.id.count, s[0] + " cookies");
        rv.setTextViewText(R.id.rate, s[1] + " ovens · " + s[1] + "/s");
        rv.setTextViewText(R.id.buy, "Oven " + cost(s));
        rv.setOnClickPendingIntent(R.id.bake, action(c, ACTION_BAKE, 1));
        rv.setOnClickPendingIntent(R.id.buy, action(c, ACTION_BUY, 2));
        LiveTile.push(c, CookieTile.class, rv);
    }

    private static PendingIntent action(Context c, String action, int code) {
        return PendingIntent.getBroadcast(c, code, new Intent(c, CookieTile.class).setAction(action), 0);
    }

    private static void settle(long[] s) {
        long now = System.currentTimeMillis();
        if (s[2] == 0) s[2] = now;
        long secs = (now - s[2]) / 1000;
        if (secs > 0) {
            s[0] += s[1] * secs;
            s[2] += secs * 1000;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("cookie", Context.MODE_PRIVATE);
    }

    private static long[] load(Context c) {
        SharedPreferences p = sp(c);
        return new long[]{p.getLong("cookies", 0), p.getLong("ovens", 0), p.getLong("last", 0)};
    }

    private static void save(Context c, long[] s) {
        sp(c).edit().putLong("cookies", s[0]).putLong("ovens", s[1]).putLong("last", s[2]).apply();
    }
}
