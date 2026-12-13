package dev.throwarray.livetiledemo;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** A live clock. TextClock ticks by itself, so the tile pushes once per attach and never again. */
public class ClockTile extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (!LiveTile.handleAttach(i, ClockTile.class)) return;
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.tile_clock);
        // One tappable control: OK on the tile presses it directly (opens the demo app).
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, DemoActivity.class), 0);
        rv.setOnClickPendingIntent(R.id.root, open);
        LiveTile.push(c, ClockTile.class, rv);
    }
}
