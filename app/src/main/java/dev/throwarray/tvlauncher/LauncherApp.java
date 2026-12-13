package dev.throwarray.tvlauncher;

import android.app.Application;
import android.content.IntentFilter;

/**
 * Registers the legacy INSTALL_SHORTCUT receiver at runtime: since Android 8 manifest receivers no longer get
 * that implicit broadcast, but a receiver registered by the running process still does.
 */
public class LauncherApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        try {
            registerReceiver(new InstallShortcutReceiver(), new IntentFilter("com.android.launcher.action.INSTALL_SHORTCUT"));
        } catch (Throwable ignored) {
        }
    }
}
