package dev.throwarray.tvlauncher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Optional accessibility service. It (1) records which app comes to the front so the recents list works without
 * Shizuku, and (2) opens the recents screen from anywhere when the remote's APP_SWITCH key is pressed (on remotes
 * that have one). It never reads window content.
 */
public class RecentsService extends AccessibilityService {
    static volatile boolean running;

    @Override
    protected void onServiceConnected() {
        running = true;
        getContentResolver().notifyChange(NotifProvider.URI, null);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        running = false;
        getContentResolver().notifyChange(NotifProvider.URI, null);
        return super.onUnbind(intent);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getPackageName() != null) {
            Recents.noteForeground(this, e.getPackageName().toString());
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_APP_SWITCH) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            startActivity(new Intent(this, RecentsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        return true;
    }
}
