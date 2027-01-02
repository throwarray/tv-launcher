package dev.throwarray.tvlauncher;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The recent-apps list behind RecentsActivity.
 * Source 1 (Shizuku): the system's own task list (`dumpsys activity recents`) plus the running processes, so cards
 * show which apps are really active. Source 2 (no Shizuku): an MRU list recorded by RecentsService (accessibility
 * window-change events). Killing uses `am force-stop` through Shizuku, else killBackgroundProcesses.
 */
final class Recents {
    interface Cb { void done(List<Entry> list, boolean activeKnown); }

    static final class Entry {
        String pkg, label;
        Drawable icon, banner;
        boolean active;
    }

    private static final String PREFS = "recents";
    private static final int MAX = 20;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Pattern RECENT = Pattern.compile("Recent #\\d+:");
    private static final Pattern REAL = Pattern.compile("realActivity=([A-Za-z0-9._$]+)/");
    private static final Pattern CMP = Pattern.compile("cmp=([A-Za-z0-9._$]+)/");
    private static final Pattern ATTR = Pattern.compile("\\bA=(?:\\d+:)?([A-Za-z][A-Za-z0-9._]*)");

    private Recents() {}

    // ------------------------------------------------------------------ MRU recorded by the accessibility service

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_MULTI_PROCESS);
    }

    static List<String> mru(Context c) {
        List<String> out = new ArrayList<>();
        String raw = sp(c).getString("mru", null);
        if (raw == null) return out;
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException ignored) {
        }
        return out;
    }

    private static void saveMru(Context c, List<String> l) {
        JSONArray a = new JSONArray();
        for (int i = 0; i < l.size() && i < 30; i++) a.put(l.get(i));
        sp(c).edit().putString("mru", a.toString()).apply();
    }

    static boolean launchable(Context c, String pkg) {
        if (pkg == null || pkg.equals(c.getPackageName())) return false;
        PackageManager pm = c.getPackageManager();
        return pm.getLeanbackLaunchIntentForPackage(pkg) != null || pm.getLaunchIntentForPackage(pkg) != null;
    }

    /** Called for every window change: the app now in front becomes the most recent. */
    static void noteForeground(Context c, String pkg) {
        if (!launchable(c, pkg)) return;
        List<String> l = mru(c);
        if (!l.isEmpty() && l.get(0).equals(pkg)) return;
        l.remove(pkg);
        l.add(0, pkg);
        saveMru(c, l);
    }

    static void forget(Context c, String pkg) {
        List<String> l = mru(c);
        if (l.remove(pkg)) saveMru(c, l);
    }

    // ------------------------------------------------------------------ building the list

    static void load(final Context c, final Cb cb) {
        load(c, cb, 0);
    }

    private static void load(final Context c, final Cb cb, final int attempt) {
        if (ShizukuHelper.ready()) {
            ShizukuHelper.exec("dumpsys activity recents; echo '===PS==='; (ps -A -o NAME 2>/dev/null || ps)", new ShizukuHelper.Result() {
                @Override public void done(String out) {
                    int cut = out.indexOf("===PS===");
                    String dump = cut >= 0 ? out.substring(0, cut) : out;
                    String ps = cut >= 0 ? out.substring(cut + 8) : "";
                    List<String> pkgs = parseRecents(dump);
                    if (pkgs.isEmpty()) pkgs = mru(c);
                    cb.done(build(c, pkgs, parseProcs(ps)), true);
                }
            });
        } else if (attempt < 6 && ShizukuHelper.connecting()) { // binder up, user service still binding
            main.postDelayed(new Runnable() {
                @Override public void run() { load(c, cb, attempt + 1); }
            }, 300);
        } else {
            cb.done(build(c, mru(c), null), false);
        }
    }

    private static List<Entry> build(Context c, List<String> pkgs, Set<String> running) {
        PackageManager pm = c.getPackageManager();
        List<Entry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String p : pkgs) {
            if (out.size() >= MAX) break;
            if (!seen.add(p) || !launchable(c, p)) continue;
            Entry e = new Entry();
            e.pkg = p;
            try {
                e.label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(p, 0)));
                e.icon = Apps.small(c, pm.getApplicationIcon(p), Apps.ICON_PX);
                e.banner = Apps.small(c, pm.getApplicationBanner(p), Apps.BANNER_PX);
            } catch (Exception ex) {
                continue;
            }
            e.active = running != null && running.contains(p);
            out.add(e);
        }
        return out;
    }

    /** Package names of `dumpsys activity recents` tasks, most recent first (Android 9-11 formats). */
    static List<String> parseRecents(String dump) {
        Set<String> out = new LinkedHashSet<>();
        String[] lines = dump.split("\n");
        int start = -1;
        for (int i = 0; i <= lines.length; i++) {
            boolean boundary = i == lines.length || RECENT.matcher(lines[i]).find();
            if (!boundary) continue;
            if (start >= 0) {
                String pkg = null;
                for (int j = start; j < i && pkg == null; j++) {
                    Matcher m = REAL.matcher(lines[j]);
                    if (m.find()) pkg = m.group(1);
                }
                for (int j = start; j < i && pkg == null; j++) {
                    Matcher m = CMP.matcher(lines[j]);
                    if (m.find()) pkg = m.group(1);
                }
                if (pkg == null) {
                    Matcher m = ATTR.matcher(lines[start]);
                    if (m.find()) pkg = m.group(1);
                }
                if (pkg != null) out.add(pkg);
            }
            start = i;
        }
        return new ArrayList<>(out);
    }

    /** Package names that currently have a process (last column of `ps`, minus any ":service" suffix). */
    static Set<String> parseProcs(String ps) {
        Set<String> out = new HashSet<>();
        for (String line : ps.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String name = line.substring(line.lastIndexOf(' ') + 1);
            int colon = name.indexOf(':');
            if (colon > 0) name = name.substring(0, colon);
            if (name.indexOf('.') > 0 && name.matches("[A-Za-z0-9._$-]+")) out.add(name);
        }
        return out;
    }

    // ------------------------------------------------------------------ killing

    /** Force-stops the app: `am force-stop` through Shizuku, else the non-privileged background kill. */
    static void kill(final Context c, String pkg, final Runnable then) {
        if (ShizukuHelper.ready() && ShizukuHelper.safePkg(pkg)) {
            ShizukuHelper.exec("am force-stop " + pkg, new ShizukuHelper.Result() {
                @Override public void done(String out) {
                    then.run();
                }
            });
            return;
        }
        try {
            ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).killBackgroundProcesses(pkg);
        } catch (Exception ignored) {
        }
        then.run();
    }
}
