package dev.throwarray.tvlauncher;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/** Runs in the Shizuku user-service process (shell/root uid). */
public class ShellService extends IShellService.Stub {
    public ShellService() {}

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String exec(String command) {
        // Internal command (no wire-format change): whitelist a package for binding app widgets by calling
        // IAppWidgetService.setBindAppWidgetPermission from this privileged process.
        if (command.startsWith("@grantbind ")) return grantWidgetBind(command.substring(11).trim());
        try {
            Process p = new ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            int code = p.waitFor();
            if (code != 0) sb.append(sb.length() > 0 ? "\n" : "").append("(exit ").append(code).append(')');
            return sb.toString();
        } catch (Exception e) {
            return "Error: " + e;
        }
    }

    private static String grantWidgetBind(String pkg) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            android.os.IBinder b = (android.os.IBinder) sm.getMethod("getService", String.class).invoke(null, "appwidget");
            if (b == null) return "Error: appwidget service not found";
            Class<?> stub = Class.forName("com.android.internal.appwidget.IAppWidgetService$Stub");
            Object svc = stub.getMethod("asInterface", android.os.IBinder.class).invoke(null, b);
            try {
                svc.getClass().getMethod("setBindAppWidgetPermission", String.class, int.class, boolean.class)
                        .invoke(svc, pkg, 0, true);
            } catch (NoSuchMethodException e) { // pre-Android 7 signature
                svc.getClass().getMethod("setBindAppWidgetPermission", String.class, boolean.class)
                        .invoke(svc, pkg, true);
            }
            return "ok";
        } catch (java.lang.reflect.InvocationTargetException e) {
            return "Error: " + e.getCause();
        } catch (Throwable t) {
            return "Error: " + t;
        }
    }
}
