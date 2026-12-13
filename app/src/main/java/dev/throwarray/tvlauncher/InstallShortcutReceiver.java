package dev.throwarray.tvlauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Legacy com.android.launcher.action.INSTALL_SHORTCUT support (also registered dynamically by LauncherApp). */
public class InstallShortcutReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Apps.addFromShortcutIntent(c, new Store(c), i, null);
    }
}
