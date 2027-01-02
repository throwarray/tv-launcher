package dev.throwarray.tvlauncher;

import android.app.Activity;
import android.app.Application;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Registers the legacy INSTALL_SHORTCUT receiver at runtime (manifest receivers no longer get that broadcast), and
 * ends the screens' process shortly after the last launcher screen is gone, so none of its memory lingers behind
 * other apps. The services run in the default process and are never touched by that.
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

    private static String processName() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/self/cmdline"))) {
            String line = r.readLine();
            return line == null ? "" : line.trim();
        } catch (java.io.IOException e) {
            return "";
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!processName().endsWith(":ui")) return; // the background process only runs the services
        Notifs.init(this);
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
