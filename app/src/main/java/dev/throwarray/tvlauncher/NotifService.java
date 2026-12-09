package dev.throwarray.tvlauncher;

import android.app.Notification;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Feeds the tile badges, header count and notification centre. */
public class NotifService extends NotificationListenerService {
    static volatile NotifService instance;
    static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    static volatile List<StatusBarNotification> active = Collections.emptyList();
    static volatile Map<String, Integer> counts = Collections.emptyMap();
    static volatile int total;

    private static final Handler main = new Handler(Looper.getMainLooper());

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
        refresh();
    }

    @Override public void onListenerDisconnected() {
        instance = null;
        active = Collections.emptyList();
        counts = Collections.emptyMap();
        total = 0;
        fire();
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        refresh();
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        refresh();
    }

    private void refresh() {
        List<StatusBarNotification> list = new ArrayList<>();
        Map<String, Integer> m = new HashMap<>();
        int t = 0;
        try {
            StatusBarNotification[] a = getActiveNotifications();
            if (a != null) {
                for (StatusBarNotification s : a) {
                    if ((s.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                    list.add(s);
                    if (!s.isOngoing()) { // ongoing (media, downloads) shown in the centre, not counted
                        Integer old = m.get(s.getPackageName());
                        m.put(s.getPackageName(), old == null ? 1 : old + 1);
                        t++;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        Collections.sort(list, new Comparator<StatusBarNotification>() {
            @Override public int compare(StatusBarNotification x, StatusBarNotification y) {
                return Long.compare(y.getPostTime(), x.getPostTime());
            }
        });
        active = list;
        counts = m;
        total = t;
        fire();
    }

    private static void fire() {
        main.post(new Runnable() {
            @Override public void run() {
                for (Runnable r : listeners) r.run();
            }
        });
    }
}
