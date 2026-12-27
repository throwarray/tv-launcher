package dev.throwarray.tvlauncher;

import android.app.Activity;
import android.app.Application;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Registers the legacy INSTALL_SHORTCUT receiver at runtime (manifest receivers no longer get that broadcast), and
 * ends the process shortly after the last launcher screen is gone, so none of its memory lingers behind other apps.
 * The notification listener brings the process straight back without any screens.
 */
public class LauncherApp extends Application {
    static boolean waiting; // another app owes a result: don't end the process

    private int visible;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable end = new Runnable() {
        @Override public void run() {
            if (visible == 0 && !waiting) android.os.Process.killProcess(android.os.Process.myPid());
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            registerReceiver(new InstallShortcutReceiver(), new IntentFilter("com.android.launcher.action.INSTALL_SHORTCUT"));
        } catch (Throwable ignored) {
        }
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityStarted(Activity a) {
                visible++;
                main.removeCallbacks(end);
            }
            @Override public void onActivityStopped(Activity a) {
                if (--visible == 0 && !a.isChangingConfigurations()) main.postDelayed(end, 1500);
            }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityResumed(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }
}
