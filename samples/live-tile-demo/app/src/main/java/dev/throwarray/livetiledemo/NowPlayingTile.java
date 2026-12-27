package dev.throwarray.livetiledemo;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.widget.RemoteViews;

/**
 * Now playing: title/artist and Previous / Play-Pause / Next buttons. The buttons send media key events (no special
 * permission). Title and state come from MediaListener, which needs notification access enabled for this app:
 *   adb shell cmd notification allow_listener dev.throwarray.livetiledemo/dev.throwarray.livetiledemo.MediaListener
 */
public class NowPlayingTile extends BroadcastReceiver {
    private static final String ACTION_PREV = "dev.throwarray.livetiledemo.PREV";
    private static final String ACTION_PLAY = "dev.throwarray.livetiledemo.PLAY";
    private static final String ACTION_NEXT = "dev.throwarray.livetiledemo.NEXT";

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (ACTION_PREV.equals(a)) key(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        else if (ACTION_PLAY.equals(a)) key(c, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        else if (ACTION_NEXT.equals(a)) key(c, KeyEvent.KEYCODE_MEDIA_NEXT);
        else if (!LiveTile.handleAttach(i, NowPlayingTile.class)) return;
        render(c.getApplicationContext());
    }

    private static void key(Context c, int code) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    private static final android.os.Handler H = new android.os.Handler(android.os.Looper.getMainLooper());
    private static Context appCtx;
    private static boolean ticking;
    private static final Runnable TICK = new Runnable() {
        @Override public void run() {
            ticking = false;
            if (appCtx != null && MediaListener.playing) render(appCtx);
        }
    };

    static void render(Context c) {
        appCtx = c.getApplicationContext();
        boolean known = MediaListener.connected;
        String title = known && MediaListener.title != null ? MediaListener.title : "Nothing playing";
        String artist = !known ? "Enable notification access for titles" : MediaListener.artist == null ? "" : MediaListener.artist;
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.tile_nowplaying);
        rv.setTextViewText(R.id.np_title, title);
        rv.setTextViewText(R.id.np_artist, artist);
        rv.setImageViewResource(R.id.np_play, known && MediaListener.playing ? R.drawable.ic_pause : R.drawable.ic_play);
        long dur = known ? MediaListener.duration : 0;
        long pos = known ? MediaListener.position : 0;
        if (known && MediaListener.playing) {
            pos += (long) ((SystemClock.elapsedRealtime() - MediaListener.positionAt) * MediaListener.speed);
        }
        if (dur > 0) pos = Math.min(pos, dur);
        int permille = dur > 0 ? (int) (1000L * pos / dur) : 0;
        rv.setProgressBar(R.id.np_bar, 1000, permille, false);
        rv.setTextViewText(R.id.np_time, dur > 0 ? clock(pos) + " / " + clock(dur) : "");
        rv.setOnClickPendingIntent(R.id.np_prev, action(c, ACTION_PREV, 1));
        rv.setOnClickPendingIntent(R.id.np_play, action(c, ACTION_PLAY, 2));
        rv.setOnClickPendingIntent(R.id.np_next, action(c, ACTION_NEXT, 3));
        if (MediaListener.playing && !ticking) {
            ticking = true;
            H.postDelayed(TICK, 2000);
        }
        LiveTile.push(c, NowPlayingTile.class, rv);
    }

    private static PendingIntent action(Context c, String action, int code) {
        return PendingIntent.getBroadcast(c, code, new Intent(c, NowPlayingTile.class).setAction(action), 0);
    }
}
