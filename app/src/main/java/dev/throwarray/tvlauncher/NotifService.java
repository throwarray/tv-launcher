package dev.throwarray.tvlauncher;

import android.app.Notification;
import android.content.Context;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Feeds the tile badges, header count and notification centre. */
public class NotifService extends NotificationListenerService {
    static volatile NotifService instance;
    private static Context app; // for announcing changes to the screens' process
    static volatile List<StatusBarNotification> active = Collections.emptyList();
    static volatile Map<String, Integer> counts = Collections.emptyMap();
    static volatile int total;


    // "Read" is launcher-side state: id = key + post time, so an updated notification becomes unread again.
    private static final Set<String> readIds = new HashSet<>();
    private static boolean readLoaded;

    static synchronized void loadRead(Context c) {
        if (readLoaded) return;
        readLoaded = true;
        Set<String> s = c.getApplicationContext().getSharedPreferences("notif", Context.MODE_PRIVATE).getStringSet("read", null);
        if (s != null) readIds.addAll(s);
    }

    private static String idOf(StatusBarNotification s) {
        return s.getKey() + "|" + s.getPostTime();
    }

    static synchronized boolean isRead(StatusBarNotification s) {
        return readIds.contains(idOf(s));
    }

    private static void persist(Context c) {
        c.getApplicationContext().getSharedPreferences("notif", Context.MODE_PRIVATE)
                .edit().putStringSet("read", new HashSet<>(readIds)).apply();
    }

    static synchronized void setRead(Context c, StatusBarNotification s, boolean read) {
        loadRead(c);
        if (read) readIds.add(idOf(s));
        else readIds.remove(idOf(s));
        persist(c);
        recompute();
    }

    static synchronized void markAllRead(Context c) {
        loadRead(c);
        for (StatusBarNotification s : active) if (!s.isOngoing()) readIds.add(idOf(s));
        persist(c);
        recompute();
    }

    static synchronized void markPackageRead(Context c, String pkg) {
        loadRead(c);
        for (StatusBarNotification s : active) {
            if (pkg != null && pkg.equals(s.getPackageName()) && !s.isOngoing()) readIds.add(idOf(s));
        }
        persist(c);
        recompute();
    }

    /** False when the system has silenced this notification (channel or app set to no importance). */
    static boolean systemAllows(StatusBarNotification s) {
        NotifService svc = instance;
        if (svc == null || android.os.Build.VERSION.SDK_INT < 26) return true;
        try {
            NotificationListenerService.RankingMap map = svc.getCurrentRanking();
            if (map == null) return true;
            NotificationListenerService.Ranking r = new NotificationListenerService.Ranking();
            if (map.getRanking(s.getKey(), r)) return r.getImportance() != android.app.NotificationManager.IMPORTANCE_NONE;
        } catch (Throwable ignored) {
        }
        return true;
    }

    /** Recounts badges/total from the active list (ongoing and read notifications aren't counted) and notifies. */
    static void recompute() {
        Map<String, Integer> m = new HashMap<>();
        int t = 0;
        for (StatusBarNotification s : active) {
            if (s.isOngoing() || isRead(s) || !systemAllows(s)) continue;
            Integer old = m.get(s.getPackageName());
            m.put(s.getPackageName(), old == null ? 1 : old + 1);
            t++;
        }
        counts = m;
        total = t;
        fire();
    }

    static int countFor(String pkg) {
        Integer n = pkg == null ? null : counts.get(pkg);
        return n == null ? 0 : n;
    }

    static boolean accessEnabled(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(c.getPackageName());
    }

    @Override public void onListenerConnected() {
        instance = this;
        app = getApplicationContext();
        loadRead(this);
        refresh();
    }

    @Override public void onListenerDisconnected() {
        instance = null;
        active = Collections.emptyList();
        counts = Collections.emptyMap();
        total = 0;
        fire();
        if (android.os.Build.VERSION.SDK_INT >= 24 && accessEnabled(this)) {
            requestRebind(new android.content.ComponentName(this, NotifService.class));
        }
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        HeadsUp.onPosted(this, sbn);
        refresh();
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        HeadsUp.forget(sbn.getKey());
        refresh();
    }

    private void refresh() {
        List<StatusBarNotification> list = new ArrayList<>();
        boolean ok = false;
        try {
            StatusBarNotification[] arr = getActiveNotifications();
            if (arr != null) {
                for (StatusBarNotification s : arr) {
                    if ((s.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                    list.add(s);
                }
            }
            ok = true;
        } catch (Exception ignored) {
        }
        Collections.sort(list, new Comparator<StatusBarNotification>() {
            @Override public int compare(StatusBarNotification x, StatusBarNotification y) {
                return Long.compare(y.getPostTime(), x.getPostTime());
            }
        });
        if (ok) { // forget read marks of notifications that no longer exist
            Set<String> ids = new HashSet<>();
            for (StatusBarNotification s : list) ids.add(idOf(s));
            synchronized (NotifService.class) {
                loadRead(this);
                if (readIds.retainAll(ids)) persist(this);
            }
        }
        active = list;
        recompute();
    }

    private static void fire() {
        if (app != null) app.getContentResolver().notifyChange(NotifProvider.URI, null);
    }
}
