package dev.throwarray.tvlauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Entry point for live-tile pushes (via the PendingIntent we hand out) and re-attach requests. */
public class TileReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (LiveTiles.ACTION_PUSH.equals(a)) LiveTiles.onPush(c, i);
        else if (LiveTiles.ACTION_REQUEST_ATTACH.equals(a)) LiveTiles.onRequestAttach(c, i);
    }
}
