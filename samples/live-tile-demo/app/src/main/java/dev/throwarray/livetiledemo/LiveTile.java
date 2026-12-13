package dev.throwarray.livetiledemo;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import java.util.HashMap;
import java.util.Map;

/**
 * Provider-side helper for the launcher's live-tile contract (docs/live-tiles.md). Copy this class into your app.
 * Keeps the reply PendingIntent the launcher hands out and pushes RemoteViews through it.
 */
public final class LiveTile {
    public static final String ACTION_ATTACH = "dev.throwarray.tvlauncher.action.TILE_ATTACH";
    public static final String ACTION_REQUEST_ATTACH = "dev.throwarray.tvlauncher.action.TILE_REQUEST_ATTACH";
    private static final String LAUNCHER = "dev.throwarray.tvlauncher";
    private static final Map<String, PendingIntent> replies = new HashMap<>();

    private LiveTile() {}

    /** Call first in onReceive. Returns true if this was the launcher attaching (the tile should push its view). */
    public static boolean handleAttach(Intent i, Class<?> tile) {
        if (!ACTION_ATTACH.equals(i.getAction())) return false;
        PendingIntent pi = i.getParcelableExtra("reply");
        if (pi != null) replies.put(tile.getName(), pi);
        return true;
    }

    /** Whether the launcher has told us where to send views (false after our process restarted). */
    public static boolean attached(Class<?> tile) {
        return replies.containsKey(tile.getName());
    }

    /** Sends the tile's current view to the launcher; asks for a fresh attach if we lost the reply channel. */
    public static void push(Context c, Class<?> tile, RemoteViews views) {
        PendingIntent pi = replies.get(tile.getName());
        if (pi == null) {
            requestAttach(c, tile);
            return;
        }
        try {
            pi.send(c, 0, new Intent().putExtra("views", views));
        } catch (PendingIntent.CanceledException e) {
            replies.remove(tile.getName());
            requestAttach(c, tile);
        }
    }

    public static void requestAttach(Context c, Class<?> tile) {
        c.sendBroadcast(new Intent(ACTION_REQUEST_ATTACH).setPackage(LAUNCHER)
                .putExtra("component", new ComponentName(c, tile).flattenToString()));
    }
}
