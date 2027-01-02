package dev.throwarray.tvlauncher;

import android.app.Notification;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;

/**
 * Lives in the background process with the notification listener and the accessibility service. The screens run in
 * their own process (":ui") and ask for what they show through call(); changes are announced on URI.
 */
public class NotifProvider extends ContentProvider {
    static final Uri URI = Uri.parse("content://dev.throwarray.tvlauncher.notifs");

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context c = getContext();
        NotifService svc = NotifService.instance;
        switch (method) {
            case "snapshot": {
                ArrayList<Bundle> notes = new ArrayList<>();
                for (StatusBarNotification s : NotifService.active) {
                    if (notes.size() >= 100) break; // keeps the reply well under the binder limit
                    Notification n = s.getNotification();
                    Bundle b = new Bundle();
                    b.putString("key", s.getKey());
                    b.putString("pkg", s.getPackageName());
                    b.putLong("time", s.getPostTime());
                    b.putBoolean("ongoing", s.isOngoing());
                    b.putBoolean("counted", !s.isOngoing() && NotifService.systemAllows(s));
                    b.putBoolean("read", NotifService.isRead(s));
                    b.putCharSequence("title", cut(n.extras.getCharSequence(Notification.EXTRA_TITLE)));
                    b.putCharSequence("text", cut(n.extras.getCharSequence(Notification.EXTRA_TEXT)));
                    b.putParcelable("intent", n.contentIntent);
                    notes.add(b);
                }
                Bundle out = new Bundle();
                out.putBoolean("on", svc != null);
                out.putBoolean("recents", RecentsService.running);
                out.putParcelableArrayList("notes", notes);
                return out;
            }
            case "read": {
                for (StatusBarNotification s : NotifService.active) {
                    if (s.getKey().equals(arg)) NotifService.setRead(c, s, extras == null || extras.getBoolean("read", true));
                }
                break;
            }
            case "readAll": NotifService.markAllRead(c); break;
            case "readPkg": NotifService.markPackageRead(c, arg); break;
            case "dismiss": if (svc != null) svc.cancelNotification(arg); break;
            case "dismissAll": if (svc != null) svc.cancelAllNotifications(); break;
            default: break;
        }
        return null;
    }

    private static CharSequence cut(CharSequence s) {
        if (s == null) return null;
        return s.length() > 300 ? s.subSequence(0, 300).toString() : s.toString();
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
