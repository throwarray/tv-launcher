package dev.throwarray.tvlauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/**
 * Shizuku plumbing. Order matters: binder received -> permission granted -> bind user service.
 * Commands run in a user service as the Shizuku uid, off the main thread.
 */
final class ShizukuHelper {
    private ShizukuHelper() {}

    interface Result { void done(String out); }

    static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService pool = Executors.newSingleThreadExecutor();
    private static volatile IShellService svc;
    private static boolean binding;
    private static Context app;

    private static final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder b) {
            binding = false;
            svc = (b != null && b.pingBinder()) ? IShellService.Stub.asInterface(b) : null;
            fire();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            binding = false;
            svc = null;
            fire();
        }
    };

    static void init(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        Shizuku.addBinderReceivedListenerSticky(new Shizuku.OnBinderReceivedListener() {
            @Override public void onBinderReceived() {
                bindIfPermitted();
                fire();
            }
        });
        Shizuku.addBinderDeadListener(new Shizuku.OnBinderDeadListener() {
            @Override public void onBinderDead() {
                svc = null;
                binding = false;
                fire();
            }
        });
        Shizuku.addRequestPermissionResultListener(new Shizuku.OnRequestPermissionResultListener() {
            @Override public void onRequestPermissionResult(int requestCode, int grantResult) {
                if (grantResult == PackageManager.PERMISSION_GRANTED) bindIfPermitted();
                fire();
            }
        });
    }

    private static void fire() {
        main.post(new Runnable() {
            @Override public void run() {
                for (Runnable r : listeners) r.run();
            }
        });
    }

    private static void bindIfPermitted() {
        if (svc != null || binding || app == null) return;
        try {
            if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return;
            binding = true;
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                    new ComponentName(app.getPackageName(), ShellService.class.getName()))
                    .daemon(false).processNameSuffix("shell").version(1);
            Shizuku.bindUserService(args, conn);
        } catch (Throwable t) {
            binding = false;
        }
    }

    /** True while the Shizuku binder and permission are there but the user service hasn't connected yet. */
    static boolean connecting() {
        try {
            return svc == null && Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean ready() {
        return svc != null;
    }

    static String statusText() {
        if (svc != null) return "connected";
        try {
            if (!Shizuku.pingBinder()) return "not running";
            if (Shizuku.isPreV11()) return "needs Shizuku 11+";
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return "permission needed";
            return "connecting…";
        } catch (Throwable t) {
            return "unavailable";
        }
    }

    /** Returns null when commands can run now; otherwise a message for the user (and starts the connect flow). */
    static String prepare() {
        if (svc != null) return null;
        try {
            if (!Shizuku.pingBinder()) return "Shizuku isn't running. Start it, then try again.";
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                if (Shizuku.shouldShowRequestPermissionRationale()) {
                    return "Shizuku permission was denied. Allow this launcher inside the Shizuku app.";
                }
                Shizuku.requestPermission(1);
                return "Allow this launcher in the Shizuku prompt, then try again.";
            }
            bindIfPermitted();
            return "Connecting to Shizuku… try again in a moment.";
        } catch (Throwable t) {
            return "Shizuku unavailable: " + t.getMessage();
        }
    }

    static void exec(final String cmd, final Result r) {
        final IShellService s = svc;
        if (s == null) {
            r.done("Shizuku not connected");
            return;
        }
        pool.execute(new Runnable() {
            @Override public void run() {
                String o;
                try {
                    o = s.exec(cmd);
                } catch (Throwable t) {
                    o = "Error: " + t;
                }
                final String out = o;
                main.post(new Runnable() {
                    @Override public void run() {
                        r.done(out);
                    }
                });
            }
        });
    }

    static boolean safeClass(String c) {
        return c != null && c.matches("[A-Za-z0-9._$]+");
    }

    static boolean safePkg(String p) {
        return p != null && p.matches("[A-Za-z0-9._]+");
    }
}
