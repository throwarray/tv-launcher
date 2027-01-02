package dev.throwarray.tvlauncher;

import android.app.PendingIntent;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** The screens' copy of what the background process knows (see NotifProvider). */
final class Notifs {
    static final class Note {
        String key, pkg;
        long time;
        boolean ongoing, counted, read;
        CharSequence title, text;
        PendingIntent intent;
    }

    static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    static List<Note> active = Collections.emptyList();
    static Map<String, Integer> counts = Collections.emptyMap();
    static int total;
    static boolean connected, recents;
    private static Context app;

    private Notifs() {}

    static void init(Context c) {
        app = c.getApplicationContext();
        app.getContentResolver().registerContentObserver(NotifProvider.URI, true, new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean self) { refresh(); }
        });
        refresh();
    }

    static void refresh() {
        Bundle all = call("snapshot", null, null);
        if (all == null) return;
        all.setClassLoader(Notifs.class.getClassLoader());
        List<Note> list = new ArrayList<>();
        Map<String, Integer> m = new HashMap<>();
        int t = 0;
        ArrayList<Bundle> notes = all.getParcelableArrayList("notes");
        if (notes != null) {
            for (Bundle b : notes) {
                Note n = new Note();
                n.key = b.getString("key");
                n.pkg = b.getString("pkg");
                n.time = b.getLong("time");
                n.ongoing = b.getBoolean("ongoing");
                n.counted = b.getBoolean("counted");
                n.read = b.getBoolean("read");
                n.title = b.getCharSequence("title");
                n.text = b.getCharSequence("text");
                n.intent = b.getParcelable("intent");
                list.add(n);
                if (n.counted && !n.read) {
                    Integer old = m.get(n.pkg);
                    m.put(n.pkg, old == null ? 1 : old + 1);
                    t++;
                }
            }
        }
        active = list;
        counts = m;
        total = t;
        connected = all.getBoolean("on");
        recents = all.getBoolean("recents");
        for (Runnable r : listeners) r.run();
    }

    private static Bundle call(String method, String arg, Bundle extras) {
        try {
            return app.getContentResolver().call(NotifProvider.URI, method, arg, extras);
        } catch (Exception e) {
            return null;
        }
    }

    static int countFor(String pkg) {
        Integer n = pkg == null ? null : counts.get(pkg);
        return n == null ? 0 : n;
    }

    static void setRead(String key, boolean read) {
        Bundle b = new Bundle();
        b.putBoolean("read", read);
        call("read", key, b);
    }

    static void markAllRead() { call("readAll", null, null); }
    static void markPackageRead(String pkg) { call("readPkg", pkg, null); }
    static void dismiss(String key) { call("dismiss", key, null); }
    static void dismissAll() { call("dismissAll", null, null); }
}
