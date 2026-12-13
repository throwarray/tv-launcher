package dev.throwarray.tvlauncher;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.content.res.XmlResourceParser;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.widget.RemoteViews;

import org.xmlpull.v1.XmlPullParser;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Live tiles: an app-pushed RemoteViews tile hosted by this launcher itself, so it works where the system widget
 * service can't be used. See docs/live-tiles.md for the contract.
 *
 * Flow: a provider app declares a receiver (action LIVE_TILE + meta-data -> tile xml). When you add that tile (and
 * approve the app once, pinned to its signing key) the launcher sends the receiver an ATTACH broadcast carrying a
 * PendingIntent. Only the app that received it can fire it, so every push through it is authentic without any
 * sender-identity check. The provider replies with RemoteViews whenever its content changes; the launcher inflates
 * them in a frame (same code path as widgets, including D-pad controls and resizing). Button taps are the
 * RemoteViews' own PendingIntents, so a tap can run the provider's code and make it push a fresh view.
 */
final class LiveTiles {
    static final String ACTION_LIVE_TILE = "dev.throwarray.tvlauncher.action.LIVE_TILE";
    static final String META = "dev.throwarray.tvlauncher.tile";
    static final String ACTION_ATTACH = "dev.throwarray.tvlauncher.action.TILE_ATTACH";
    static final String ACTION_PUSH = "dev.throwarray.tvlauncher.action.TILE_PUSH";
    static final String ACTION_REQUEST_ATTACH = "dev.throwarray.tvlauncher.action.TILE_REQUEST_ATTACH";
    static final String EXTRA_REPLY = "reply", EXTRA_VIEWS = "views", EXTRA_TOKEN = "token", EXTRA_COMPONENT = "component";
    static final String EXTRA_WIDTH_DP = "width_dp", EXTRA_HEIGHT_DP = "height_dp", EXTRA_COLS = "cols", EXTRA_ROWS = "rows";
    private static final String TAG = "LiveTiles";

    static final int NEW = 0, CHANGED = 1, APPROVED = 2;

    static final class Info {
        String pkg, cls, appLabel, label, description;
        int cols = 2, rows = 1;

        String component() {
            return pkg + "/" + cls;
        }
    }

    interface Listener {
        void onViews(int tileId);
        void onReattach();
    }

    static volatile Listener listener;
    private static final SecureRandom rnd = new SecureRandom();
    private static final Map<String, Integer> tokenToTile = new HashMap<>();
    private static final Map<Integer, String> tileToToken = new HashMap<>();
    private static final Map<Integer, RemoteViews> latest = new HashMap<>();
    private static final Map<Integer, String> attached = new HashMap<>();
    private static long lastReattach;

    private LiveTiles() {}

    // ------------------------------------------------------------------ discovery

    static List<Info> discover(Context c) {
        PackageManager pm = c.getPackageManager();
        List<Info> out = new ArrayList<>();
        try {
            for (ResolveInfo ri : pm.queryBroadcastReceivers(new Intent(ACTION_LIVE_TILE), PackageManager.GET_META_DATA)) {
                ActivityInfo ai = ri.activityInfo;
                if (ai.packageName.equals(c.getPackageName())) continue;
                try {
                    if (!ai.exported || !ai.enabled) throw new Exception("receiver is not exported and enabled");
                    Info i = parse(pm, ai);
                    i.pkg = ai.packageName;
                    i.cls = ai.name;
                    i.appLabel = String.valueOf(ai.applicationInfo.loadLabel(pm));
                    out.add(i);
                } catch (Exception e) {
                    Log.w(TAG, ai.packageName + "/" + ai.name + ": " + e.getMessage());
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "discovery failed: " + t);
        }
        Collections.sort(out, new Comparator<Info>() {
            @Override public int compare(Info a, Info b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        return out;
    }

    static Map<String, Info> index(Context c) {
        Map<String, Info> m = new HashMap<>();
        for (Info i : discover(c)) m.put(i.component(), i);
        return m;
    }

    private static Info parse(PackageManager pm, ActivityInfo ai) throws Exception {
        XmlResourceParser p = ai.loadXmlMetaData(pm, META);
        if (p == null) throw new Exception("no " + META + " resource");
        try {
            String spec = null, label = null, desc = "", cols = "2", rows = "1";
            boolean root = false;
            int depth = 0, events = 0, ev;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (++events > 64) throw new Exception("too many XML events");
                if (ev == XmlPullParser.START_TAG) {
                    depth++;
                    if (depth > 2) throw new Exception("XML nested deeper than 2");
                    if (depth == 1) {
                        if (!"live-tile".equals(p.getName())) throw new Exception("root element is not <live-tile>");
                        root = true;
                        int n = p.getAttributeCount();
                        if (n > 16) throw new Exception("more than 16 attributes");
                        for (int i = 0; i < n; i++) {
                            String ns = p.getAttributeNamespace(i);
                            if (ns != null && !ns.isEmpty()) continue;
                            String name = p.getAttributeName(i), v = p.getAttributeValue(i);
                            if ("spec".equals(name)) spec = v;
                            else if ("label".equals(name)) label = v;
                            else if ("description".equals(name)) desc = v;
                            else if ("cols".equals(name)) cols = v;
                            else if ("rows".equals(name)) rows = v;
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    depth--;
                }
            }
            if (!root) throw new Exception("no <live-tile> element");
            if (!"1".equals(spec)) throw new Exception("spec is not 1");
            if (label == null || label.length() > 24 || !label.matches("[A-Za-z0-9 .&+'-]+") || !label.equals(label.trim())) {
                throw new Exception("label must be 1-24 characters of letters, digits, space . & + ' -");
            }
            if (desc.length() > 48 || !desc.matches("[A-Za-z0-9 .&+'-]*")) throw new Exception("bad description");
            Info i = new Info();
            i.label = label;
            i.description = desc;
            i.cols = Math.max(1, Math.min(6, Integer.parseInt(cols)));
            i.rows = Math.max(1, Math.min(6, Integer.parseInt(rows)));
            return i;
        } finally {
            p.close();
        }
    }

    // ------------------------------------------------------------------ approval (pinned to the app's signing key)

    /** SHA-256 of the app's single signing certificate, or null if it has none/several. */
    static String digest(PackageManager pm, String pkg) {
        try {
            byte[] cert;
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                SigningInfo si = pi.signingInfo;
                if (si == null || si.hasMultipleSigners()) return null;
                Signature[] s = si.getApkContentsSigners();
                if (s == null || s.length != 1) return null;
                cert = s[0].toByteArray();
            } else {
                @SuppressWarnings("deprecation")
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
                if (pi.signatures == null || pi.signatures.length != 1) return null;
                cert = pi.signatures[0].toByteArray();
            }
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(cert)) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("livetiles", Context.MODE_PRIVATE);
    }

    static int status(Context c, Info i) {
        String d = digest(c.getPackageManager(), i.pkg);
        String saved = sp(c).getString(i.pkg, null);
        if (d == null || saved == null) return NEW;
        return saved.equals(d) ? APPROVED : CHANGED;
    }

    static void approve(Context c, Info i) {
        String d = digest(c.getPackageManager(), i.pkg);
        if (d != null) sp(c).edit().putString(i.pkg, d).apply();
    }

    static void revoke(Context c, String pkg) {
        sp(c).edit().remove(pkg).apply();
    }

    // ------------------------------------------------------------------ runtime wiring

    static RemoteViews latest(int tileId) {
        return latest.get(tileId);
    }

    static void forget(int tileId) {
        String t = tileToToken.remove(tileId);
        if (t != null) tokenToTile.remove(t);
        latest.remove(tileId);
        attached.remove(tileId);
    }

    /** Tells the provider about this tile (and how big it is) and hands it the reply PendingIntent. */
    static void attach(Context c, int tileId, Info info, int wdp, int hdp, boolean force) {
        String sz = wdp + "x" + hdp;
        if (!force && sz.equals(attached.get(tileId))) return;
        String token = tileToToken.get(tileId);
        if (token == null) {
            byte[] b = new byte[16];
            rnd.nextBytes(b);
            StringBuilder h = new StringBuilder();
            for (byte x : b) h.append(String.format("%02x", x));
            token = h.toString();
            tileToToken.put(tileId, token);
            tokenToTile.put(token, tileId);
        }
        Intent base = new Intent(ACTION_PUSH).setComponent(new ComponentName(c, TileReceiver.class))
                .setData(Uri.parse("livetile://" + token)).putExtra(EXTRA_TOKEN, token);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, base, PendingIntent.FLAG_UPDATE_CURRENT);
        Intent a = new Intent(ACTION_ATTACH).setComponent(new ComponentName(info.pkg, info.cls))
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                .putExtra(EXTRA_REPLY, pi).putExtra(EXTRA_WIDTH_DP, wdp).putExtra(EXTRA_HEIGHT_DP, hdp)
                .putExtra(EXTRA_COLS, info.cols).putExtra(EXTRA_ROWS, info.rows);
        try {
            c.sendBroadcast(a);
            attached.put(tileId, sz);
        } catch (Exception e) {
            Log.w(TAG, "attach failed for " + info.component() + ": " + e);
        }
    }

    /** A provider fired its reply PendingIntent. The token is the capability: only the app we attached knows it. */
    static void onPush(Context c, Intent i) {
        String token = i.getStringExtra(EXTRA_TOKEN);
        Integer tile = token == null ? null : tokenToTile.get(token);
        if (tile == null) return;
        try {
            RemoteViews rv = i.getParcelableExtra(EXTRA_VIEWS);
            if (rv == null) return;
            latest.put(tile, rv);
            Listener l = listener;
            if (l != null) l.onViews(tile);
        } catch (Throwable t) {
            Log.w(TAG, "bad push: " + t);
        }
    }

    /** A provider restarted and lost its reply channel: send it a fresh ATTACH (rate limited). */
    static void onRequestAttach(Context c, Intent i) {
        long now = System.currentTimeMillis();
        if (now - lastReattach < 1500) return;
        lastReattach = now;
        attached.clear();
        Listener l = listener;
        if (l != null) l.onReattach();
    }
}
