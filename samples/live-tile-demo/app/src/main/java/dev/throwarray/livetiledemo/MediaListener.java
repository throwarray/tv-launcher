package dev.throwarray.livetiledemo;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.service.notification.NotificationListenerService;

import java.util.List;

/**
 * Notification listener whose only job is to be allowed to read the active media sessions (title, artist, playing),
 * and to tell NowPlayingTile when they change. It doesn't read or store any notification.
 */
public class MediaListener extends NotificationListenerService {
    static volatile String title, artist;
    static volatile boolean playing, connected;
    static volatile long duration, position, positionAt;   // ms; positionAt = elapsedRealtime when position was read
    static volatile float speed = 1f;

    private MediaController controller;

    private final MediaSessionManager.OnActiveSessionsChangedListener sessions =
            new MediaSessionManager.OnActiveSessionsChangedListener() {
                @Override public void onActiveSessionsChanged(List<MediaController> controllers) {
                    pick(controllers);
                }
            };

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) {
            update();
        }

        @Override public void onMetadataChanged(MediaMetadata metadata) {
            update();
        }
    };

    @Override
    public void onListenerConnected() {
        connected = true;
        try {
            MediaSessionManager msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            ComponentName me = new ComponentName(this, MediaListener.class);
            msm.addOnActiveSessionsChangedListener(sessions, me);
            pick(msm.getActiveSessions(me));
        } catch (SecurityException e) {
            connected = false;
            NowPlayingTile.render(getApplicationContext());
        }
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        if (controller != null) controller.unregisterCallback(callback);
        controller = null;
        NowPlayingTile.render(getApplicationContext());
    }

    private void pick(List<MediaController> list) {
        if (controller != null) controller.unregisterCallback(callback);
        controller = list == null || list.isEmpty() ? null : list.get(0);
        if (controller != null) controller.registerCallback(callback);
        update();
    }

    private void update() {
        MediaMetadata md = controller == null ? null : controller.getMetadata();
        String t = null, a = null;
        if (md != null) {
            t = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            if (t == null) t = md.getString(MediaMetadata.METADATA_KEY_TITLE);
            a = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
            if (a == null) a = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        }
        title = t;
        artist = a;
        PlaybackState st = controller == null ? null : controller.getPlaybackState();
        playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
        duration = md == null ? 0 : md.getLong(MediaMetadata.METADATA_KEY_DURATION);
        position = st == null ? 0 : st.getPosition();
        positionAt = android.os.SystemClock.elapsedRealtime();
        speed = st == null || st.getPlaybackSpeed() <= 0 ? 1f : st.getPlaybackSpeed();
        NowPlayingTile.render(getApplicationContext());
    }
}
