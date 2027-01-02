package dev.throwarray.tvlauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** App discovery, icon resolution (banner / icon / manifest roundIcon) and shortcut tiles. */
final class Apps {
    private Apps() {}

    static final class Res {
        Drawable d;
        boolean banner, round;
    }

    private static final Map<String, Res> cache = new HashMap<>();

    static void clearCache() {
        cache.clear();
    }

    // ---------------------------------------------------------------- discovery

    private static LinkedHashMap<String, ResolveInfo> scan(Context c) {
        PackageManager pm = c.getPackageManager();
        LinkedHashMap<String, ResolveInfo> out = new LinkedHashMap<>();
        Set<String> leanbackPkgs = new HashSet<>();
        Intent lb = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(lb, 0)) {
            ActivityInfo ai = ri.activityInfo;
            out.put("app:" + ai.packageName + "/" + ai.name, ri);
            leanbackPkgs.add(ai.packageName);
        }
        // Apps with only a phone-style launcher entry still get a tile.
        Intent ln = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(ln, 0)) {
            ActivityInfo ai = ri.activityInfo;
            if (leanbackPkgs.contains(ai.packageName)) continue;
            out.put("app:" + ai.packageName + "/" + ai.name, ri);
        }
        return out;
    }

    static boolean pkgInstalled(PackageManager pm, String pkg) {
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Adds new apps to the first tab, drops uninstalled ones. Returns true if anything changed. */
    static boolean sync(Context c, Store st) {
        PackageManager pm = c.getPackageManager();
        LinkedHashMap<String, ResolveInfo> found = scan(c);
        boolean changed = false;

        Iterator<Item> it = st.items.iterator();
        Set<String> existing = new HashSet<>();
        while (it.hasNext()) {
            Item i = it.next();
            if (i.type == Item.SHORTCUT && i.pkg != null && !pkgInstalled(pm, i.pkg)) {
                iconFile(c, i).delete();
                it.remove();
                changed = true;
            } else if (i.type == Item.APP && !found.containsKey(i.key)) {
                it.remove();
                changed = true;
            } else {
                existing.add(i.key);
                if (i.type == Item.APP) {
                    String l = found.get(i.key).loadLabel(pm).toString();
                    if (!l.equals(i.defaultLabel)) {
                        i.defaultLabel = l;
                        changed = true;
                    }
                }
            }
        }

        ArrayList<Item> added = new ArrayList<>();
        for (Map.Entry<String, ResolveInfo> e : found.entrySet()) {
            if (existing.contains(e.getKey())) continue;
            ActivityInfo ai = e.getValue().activityInfo;
            Item n = new Item();
            n.type = Item.APP;
            n.key = e.getKey();
            n.pkg = ai.packageName;
            n.cls = ai.name;
            n.defaultLabel = e.getValue().loadLabel(pm).toString();
            Section ls = st.landingSection();
            n.group = ls.group;
            n.section = ls.id;
            added.add(n);
        }
        Collections.sort(added, new Comparator<Item>() {
            @Override public int compare(Item a, Item b) {
                return a.defaultLabel.compareToIgnoreCase(b.defaultLabel);
            }
        });
        st.items.addAll(added);
        if (st.normalize()) changed = true;
        if (changed || !added.isEmpty()) {
            st.save();
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- icons

    static Res resolve(Context c, Item it) {
        if (it.type == Item.BUILTIN) return load(c, it); // these change with the network, so they're not cached
        String ck = it.key + "|" + it.iconMode + "|" + it.customIcon + "|" + it.iconText + "|" + it.iconTextColor + "|" + it.iconBuiltin;
        Res r = cache.get(ck);
        if (r == null) {
            r = load(c, it);
            cache.put(ck, r);
        }
        Res out = new Res();
        out.banner = r.banner;
        out.round = r.round;
        Drawable.ConstantState cs = r.d.getConstantState();
        out.d = cs != null ? cs.newDrawable(c.getResources()).mutate() : r.d;
        return out;
    }

    private static Res load(Context c, Item it) {
        PackageManager pm = c.getPackageManager();
        Res r = new Res();
        // a chosen emoji, status icon or image replaces the stock built-in icon
        if (it.type == Item.BUILTIN && it.iconBuiltin == null && it.iconText == null && it.customIcon == null) {
            r.d = builtinIcon(c, it);
            return r;
        }
        if (it.iconBuiltin != null) { // a status icon, drawn in the tile's text colour
            r.d = plainBuiltin(c, it.iconBuiltin, it.iconColour());
            return r;
        }
        if (it.iconText != null) { // emoji or text, drawn in the chosen colour
            r.d = new BitmapDrawable(c.getResources(), textBitmap(it.iconText, it.iconColour()));
            return r;
        }
        if (it.customIcon != null) { // user-chosen image (disk, emoji/text, or another app's icon)
            Bitmap bmp = BitmapFactory.decodeFile(new File(c.getFilesDir(), it.customIcon).getAbsolutePath());
            if (bmp != null) {
                r.d = new BitmapDrawable(c.getResources(), bmp);
                r.banner = it.customBanner;
                r.round = !it.customBanner && it.iconMode == Item.MODE_ROUND;
                return r;
            }
        }
        try {
            if (it.type == Item.APP) {
                ActivityInfo ai = pm.getActivityInfo(new ComponentName(it.pkg, it.cls), 0);
                Drawable icon = small(c, ai.loadIcon(pm), ICON_PX);
                switch (it.iconMode) {
                    case Item.MODE_ICON:
                        r.d = icon;
                        break;
                    case Item.MODE_ROUND: {
                        Drawable rd = roundIcon(c, it.pkg, it.cls);
                        r.d = rd != null ? rd : icon;
                        r.round = true;
                        break;
                    }
                    default: { // AUTO and BANNER: banner when the app has one
                        Drawable b = small(c, ai.loadBanner(pm), BANNER_PX);
                        if (b != null) {
                            r.d = b;
                            r.banner = true;
                        } else {
                            r.d = icon;
                        }
                    }
                }
            } else {
                Drawable appBanner = it.pkg != null && it.iconMode != Item.MODE_ICON && it.iconMode != Item.MODE_ROUND
                        ? small(c, pm.getApplicationBanner(it.pkg), BANNER_PX) : null;
                File f = iconFile(c, it);
                if (appBanner != null) { // a shortcut uses its app's banner when the tile is in banner/auto mode
                    r.d = appBanner;
                    r.banner = true;
                } else if (f.exists()) {
                    Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                    if (bmp != null) r.d = new BitmapDrawable(c.getResources(), bmp);
                }
                if (r.d == null && it.pkg != null) r.d = small(c, pm.getApplicationIcon(it.pkg), ICON_PX);
                r.round = it.iconMode == Item.MODE_ROUND;
            }
        } catch (Exception ignored) {
        }
        if (r.d == null) r.d = pm.getDefaultActivityIcon();
        return r;
    }

    /**
     * Reads android:roundIcon out of the target app's AndroidManifest.xml (activity first, then
     * application). PackageManager has no public accessor for it.
     */
    static Drawable roundIcon(Context c, String pkg, String cls) {
        final String ns = "http://schemas.android.com/apk/res/android";
        try {
            Resources r = c.getPackageManager().getResourcesForApplication(pkg);
            AssetManager am = r.getAssets();
            for (int cookie = 0; cookie <= 8; cookie++) {
                XmlResourceParser p = null;
                try {
                    p = am.openXmlResourceParser(cookie, "AndroidManifest.xml");
                    String mPkg = null;
                    int appRes = 0, actRes = 0;
                    int ev;
                    while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                        if (ev != XmlPullParser.START_TAG) continue;
                        String tag = p.getName();
                        if (tag.equals("manifest")) {
                            mPkg = p.getAttributeValue(null, "package");
                        } else if (tag.equals("application")) {
                            appRes = p.getAttributeResourceValue(ns, "roundIcon", 0);
                        } else if (tag.equals("activity") || tag.equals("activity-alias")) {
                            String name = p.getAttributeValue(ns, "name");
                            if (name != null && mPkg != null && sameClass(name, mPkg, cls)) {
                                actRes = p.getAttributeResourceValue(ns, "roundIcon", 0);
                            }
                        }
                    }
                    if (!pkg.equals(mPkg)) continue; // wrong asset cookie, try the next one
                    int id = actRes != 0 ? actRes : appRes;
                    return id != 0 ? r.getDrawable(id, null) : null;
                } catch (Throwable ignored) {
                } finally {
                    if (p != null) p.close();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean sameClass(String name, String pkg, String cls) {
        if (name.equals(cls)) return true;
        if (name.startsWith(".")) return (pkg + name).equals(cls);
        return !name.contains(".") && (pkg + "." + name).equals(cls);
    }

    // ---------------------------------------------------------------- shortcuts

    static File iconFile(Context c, Item it) {
        return new File(c.getFilesDir(), "sc_" + it.key.replaceAll("[^A-Za-z0-9]", "_") + ".png");
    }

    static void saveIcon(Context c, Item it, Drawable d) {
        if (d == null) return;
        try {
            int s = 256;
            Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            d.setBounds(0, 0, s, s);
            d.draw(cv);
            FileOutputStream o = new FileOutputStream(iconFile(c, it));
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
            o.close();
        } catch (Exception ignored) {
        }
    }

    /** Adds a LauncherApps shortcut as a tile (idempotent). Needs the default-home role to read its icon. */
    static boolean addShortcut(Context c, Store st, ShortcutInfo si) {
        return addShortcut(c, st, si, null);
    }

    static boolean addShortcut(Context c, Store st, ShortcutInfo si, Section into) {
        if (Build.VERSION.SDK_INT < 25) return false;
        String key = "sc:" + si.getPackage() + "/" + si.getId();
        if (st.find(key) != null) return false;
        if (into == null) into = st.landingSection();
        Item n = new Item();
        n.type = Item.SHORTCUT;
        n.key = key;
        n.pkg = si.getPackage();
        n.shortcutId = si.getId();
        n.group = into.group;
        n.section = into.id;
        CharSequence l = si.getShortLabel();
        n.defaultLabel = l != null ? l.toString() : si.getId();
        st.items.add(n);
        st.normalize();
        try {
            LauncherApps la = (LauncherApps) c.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            saveIcon(c, n, la.getShortcutIconDrawable(si, 0));
        } catch (Exception ignored) {
        }
        st.save();
        clearCache();
        return true;
    }

    /** Adds a legacy intent-based shortcut as a tile (into = null: the tab you were last on). */
    static boolean addLegacyShortcut(Context c, Store st, Intent target, String name, Drawable icon) {
        return addLegacyShortcut(c, st, target, name, icon, null);
    }

    static boolean addLegacyShortcut(Context c, Store st, Intent target, String name, Drawable icon, Section into) {
        String uri = target.toUri(0);
        for (Item i : st.items) if (i.type == Item.SHORTCUT && uri.equals(i.intentUri)) return false; // already there
        if (into == null) into = st.landingSection();
        Item n = new Item();
        n.type = Item.SHORTCUT;
        n.key = "sc:" + java.util.UUID.randomUUID();
        n.intentUri = uri;
        n.defaultLabel = name != null ? name : "Shortcut";
        if (target.getComponent() != null) n.pkg = target.getComponent().getPackageName();
        else n.pkg = target.getPackage();
        n.group = into.group;
        n.section = into.id;
        saveIcon(c, n, icon);
        st.items.add(n);
        st.normalize();
        st.save();
        clearCache();
        return true;
    }

    /** Builds a tile from a legacy INSTALL_SHORTCUT broadcast or an ACTION_CREATE_SHORTCUT result. */
    static boolean addFromShortcutIntent(Context c, Store st, Intent i, Section into) {
        Intent target = i.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT);
        if (target == null) return false;
        String name = i.getStringExtra(Intent.EXTRA_SHORTCUT_NAME);
        Drawable icon = null;
        android.os.Parcelable p = i.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON);
        if (p instanceof Bitmap) {
            icon = new BitmapDrawable(c.getResources(), (Bitmap) p);
        } else {
            android.os.Parcelable rp = i.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE);
            if (rp instanceof Intent.ShortcutIconResource) {
                Intent.ShortcutIconResource r = (Intent.ShortcutIconResource) rp;
                try {
                    Resources res = c.getPackageManager().getResourcesForApplication(r.packageName);
                    icon = res.getDrawable(res.getIdentifier(r.resourceName, null, null), null);
                } catch (Exception ignored) {
                }
            }
        }
        return addLegacyShortcut(c, st, target, name, icon, into);
    }

    static final String[] BUILTIN_KEYS = {"bi:apps", "bi:clock", "bi:search", "bi:guide", "bi:net", "bi:vpn", "bi:bt", "bi:recents", "bi:notif", "bi:settings"};

    static Drawable builtinPreview(Context c, String key) {
        return plainBuiltin(c, key, UI.TEXT);
    }

    /** A built-in icon in one colour, with no state (used by tiles that borrow a status icon). */
    static Drawable plainBuiltin(Context c, String key, int color) {
        int res;
        switch (key) {
            case "bi:apps": res = R.drawable.ic_apps; break;
            case "bi:clock": res = R.drawable.ic_recents; break;
            case "bi:search": res = R.drawable.ic_search; break;
            case "bi:guide": res = R.drawable.ic_guide; break;
            case "bi:vpn": res = R.drawable.ic_vpn; break;
            case "bi:bt": res = R.drawable.ic_bluetooth; break;
            case "bi:recents": res = R.drawable.ic_recents; break;
            case "bi:notif": res = R.drawable.ic_notifications; break;
            case "bi:settings": res = R.drawable.ic_settings; break;
            default: res = R.drawable.ic_wifi;
        }
        Drawable d = c.getDrawable(res).mutate();
        d.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        return d;
    }

    /** Status bar icons: white when on, grey with a slash when off. */
    static Drawable builtinIcon(Context c, Item it) {
        int res;
        boolean off = false;
        switch (it.kind()) {
            case "bi:net":
                res = HeaderView.netKind == 2 ? R.drawable.ic_ethernet : HeaderView.netKind == 3 ? R.drawable.ic_cell : R.drawable.ic_wifi;
                off = HeaderView.netKind == 0;
                break;
            case "bi:vpn": res = R.drawable.ic_vpn; off = !HeaderView.vpnOn; break;
            case "bi:bt": res = R.drawable.ic_bluetooth; off = !HeaderView.btOn; break;
            case "bi:apps": res = R.drawable.ic_apps; break;
            case "bi:clock": res = R.drawable.ic_recents; break;
            case "bi:search": res = R.drawable.ic_search; break;
            case "bi:guide": res = R.drawable.ic_guide; break;
            case "bi:recents": res = R.drawable.ic_recents; break;
            case "bi:notif": res = R.drawable.ic_notifications; break;
            default: res = R.drawable.ic_settings;
        }
        Drawable icon = c.getDrawable(res).mutate();
        if (!off) {
            icon.setColorFilter(it.tint != 0 ? it.tint : UI.TEXT, PorterDuff.Mode.SRC_IN);
            return icon;
        }
        icon.setColorFilter(UI.DIM, PorterDuff.Mode.SRC_IN);
        Drawable slash = c.getDrawable(R.drawable.ic_slash).mutate();
        slash.setColorFilter(UI.DIM, PorterDuff.Mode.SRC_IN);
        return new LayerDrawable(new Drawable[]{icon, slash});
    }

    static final int BANNER_PX = 320, ICON_PX = 128, MENU_PX = 64;

    /** A copy no wider or taller than max pixels, so the app's full-size art can be collected. */
    static Drawable small(Context c, Drawable d, int max) {
        if (d == null) return null;
        int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight();
        if (w <= 0 || h <= 0) w = h = max;
        if (w <= max && h <= max && d instanceof BitmapDrawable) return d;
        float k = Math.min(1f, max / (float) Math.max(w, h));
        Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, b.getWidth(), b.getHeight());
        d.draw(new android.graphics.Canvas(b));
        return new BitmapDrawable(c.getResources(), b);
    }

    static Drawable rawDrawable(Context c, Item app, boolean banner) {
        try {
            PackageManager pm = c.getPackageManager();
            ActivityInfo ai = pm.getActivityInfo(new ComponentName(app.pkg, app.cls), 0);
            return banner ? ai.loadBanner(pm) : ai.loadIcon(pm);
        } catch (Exception e) {
            return null;
        }
    }

    static Bitmap toBitmap(Drawable d, int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        d.setBounds(0, 0, w, h);
        d.draw(cv);
        return b;
    }

    /** Renders an emoji / short text centred on a transparent square. */
    static Bitmap textBitmap(String text) {
        return textBitmap(text, 0xFFFFFFFF);
    }

    static Bitmap textBitmap(String text, int color) {
        int s = 256;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setColor(color);
        p.setTextSize(200);
        float w = p.measureText(text);
        if (w > 236) p.setTextSize(200 * 236 / w);
        android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(text, s / 2f, s / 2f - (fm.ascent + fm.descent) / 2f, p);
        return b;
    }

    /** Saves a custom tile image, returning its file name (or null on failure). */
    static String writeCustomIcon(Context c, Item it, Bitmap bmp) {
        File f = new File(c.getFilesDir(), "ci_" + it.key.replaceAll("[^A-Za-z0-9]", "_") + "_" + System.currentTimeMillis() + ".png");
        try {
            FileOutputStream o = new FileOutputStream(f);
            try {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, o);
            } finally {
                o.close();
            }
            return f.getName();
        } catch (Exception e) {
            return null;
        }
    }

    static void deleteCustomIcon(Context c, Item it) {
        if (it.customIcon != null) new File(c.getFilesDir(), it.customIcon).delete();
        it.customIcon = null;
        it.customBanner = false;
        it.iconText = null;
        it.iconBuiltin = null;
        clearCache();
    }

    static void deleteShortcut(Context c, Store st, Item it) {
        deleteCustomIcon(c, it);
        st.items.remove(it);
        iconFile(c, it).delete();
        st.save();
        clearCache();
    }
}
