package dev.throwarray.tvlauncher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * All launcher state persisted as one JSON blob.
 * Hierarchy: group (tab) -> section (named block, own column count + widgets) -> tile or folder -> tile.
 */
final class Store {
    static final String DEFAULT_GROUP = "Home"; // only used when no tab exists (fresh install)
    static final int DEFAULT_COLS = 6;
    static final String STATUS = "status"; // id of the status bar: one row shared by every tab

    final List<String> groups = new ArrayList<>();
    final List<Section> sections = new ArrayList<>();
    final List<Item> items = new ArrayList<>();
    boolean showHidden;
    final Map<String, JSONObject> builtinState = new HashMap<>(); // built-in key -> its saved tile state
    String bgCredit;
    String defaultSection;      // where new shortcuts and installed apps go (null = the active tab)            // credit line for the last random photo, if that is the background
    final Map<Integer, String> liveTiles = new HashMap<>(); // negative id -> "pkg/cls" of a live-tile receiver
    int tileSeq;                                            // last allocated live-tile id (counts down)
    boolean showStatus = true;  // network / VPN / Bluetooth icons in the header
    String activeGroup;        // the tab you were last on: new shortcuts land there

    // Launcher-wide look: background (0 default, 1 colour, 2 image, 3 video) and tile corner radius (dp)
    int bgType;
    int bgColor = 0xFF0E1217;
    String bgFile;
    int bgDim = 35;
    int bgSeed;      // dominant colour of an image/video background (0 = unknown), feeds the Auto theme
    int bgLuma;      // its average brightness 0-100
    int tileRadius = 10;
    boolean hideHeader;   // collapse the clock/status header while scrolling down
    int menuColor;   // 0 = Auto (derived from the background)
    int textColor;   // 0 = Auto
    private boolean legacyAuto;
    int cardColor;   // default tile colour, 0 = Auto
    int accent;      // 0 = default accent colour
    int highlight;   // 0 = default tile/widget focus border colour

    private final SharedPreferences sp;
    private String lastRaw;
    private boolean loaded;

    Store(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("launcher", Context.MODE_PRIVATE);
        load();
    }

    private static String newId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /** Reloads from disk. Returns true if the in-memory state changed. */
    boolean load() {
        String raw = sp.getString("data", null);
        if (loaded && (raw == null ? lastRaw == null : raw.equals(lastRaw))) return false;
        loaded = true;
        lastRaw = raw;
        groups.clear();
        sections.clear();
        items.clear();
        showHidden = false;
        activeGroup = null;
        builtinState.clear();
        bgCredit = null;
        defaultSection = null;
        showStatus = true;
        liveTiles.clear();
        tileSeq = 0;
        bgType = 0;
        bgColor = 0xFF0E1217;
        bgFile = null;
        bgDim = 35;
        bgSeed = 0;
        bgLuma = 0;
        tileRadius = 10;
        accent = 0;
        highlight = 0;
        menuColor = 0;
        textColor = 0;
        legacyAuto = false;
        cardColor = 0;
        hideHeader = false;
        JSONObject legacyWidgets = null;
        if (raw != null) {
            try {
                JSONObject o = new JSONObject(raw);
                showHidden = o.optBoolean("showHidden");
                activeGroup = o.optString("active", null);
                showStatus = o.optBoolean("status", true);
                tileSeq = o.optInt("tseq", 0);
                JSONObject bp = o.optJSONObject("bplace");
                if (bp != null) {
                    Iterator<String> pk = bp.keys();
                    while (pk.hasNext()) {
                        String k = pk.next();
                        JSONObject state = bp.optJSONObject(k);
                        if (state != null) builtinState.put(k, state);
                    }
                }
                bgCredit = o.optString("bcred", null);
                defaultSection = o.optString("defsec", null);
                JSONObject lt = o.optJSONObject("ltiles");
                if (lt != null) {
                    Iterator<String> lit = lt.keys();
                    while (lit.hasNext()) {
                        String k = lit.next();
                        try {
                            liveTiles.put(Integer.parseInt(k), lt.getString(k));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                bgType = o.optInt("bgType", 0);
                bgColor = o.optInt("bgColor", 0xFF0E1217);
                bgFile = o.optString("bgFile", null);
                bgDim = o.optInt("bgDim", 35);
                bgSeed = o.optInt("bgSeed", 0);
                bgLuma = o.optInt("bgLuma", 0);
                tileRadius = o.optInt("radius", 10);
                hideHeader = o.optBoolean("hideHdr");
                menuColor = o.optInt("cmenu", 0);
                textColor = o.optInt("ctext", 0);
                legacyAuto = !o.has("av");
                cardColor = o.optInt("ccard", 0);
                accent = o.optInt("accent", 0);
                highlight = o.optInt("hl", 0);
                JSONArray g = o.optJSONArray("groups");
                if (g != null) for (int i = 0; i < g.length(); i++) groups.add(g.getString(i));
                JSONArray sa = o.optJSONArray("sections");
                if (sa != null) for (int i = 0; i < sa.length(); i++) sections.add(readSection(sa.getJSONObject(i)));
                JSONArray a = o.optJSONArray("items");
                if (a != null) for (int i = 0; i < a.length(); i++) {
                    Item ri = readItem(a.getJSONObject(i));
                    if (ri.type != Item.BUILTIN) items.add(ri); // stale saved copies are ignored; they are regenerated
                }
                if (!o.optBoolean("arrow", true)) { // older builds had one global switch
                    for (Item i : items) if (i.type == Item.SHORTCUT) i.noArrow = true;
                }
                if (sa == null) legacyWidgets = o.optJSONObject("widgets"); // pre-sections format: widgets were per group
            } catch (JSONException ignored) {
            }
        }
        addBuiltins();
        if (legacyAuto) {
            for (Item i : items) if (i.iconTextColor == -1) i.iconTextColor = Item.AUTO;
            for (Section s : sections) {
                if (s.bgColor == -1) s.bgColor = Item.AUTO;
                for (Map.Entry<Integer, Integer> e : s.widgetBg.entrySet()) if (e.getValue() == -1) e.setValue(Item.AUTO);
            }
        }
        normalize();
        if (legacyWidgets != null) {
            Iterator<String> it = legacyWidgets.keys();
            while (it.hasNext()) {
                String g = it.next();
                Section s = firstSection(g);
                JSONArray ids = legacyWidgets.optJSONArray(g);
                if (s != null && ids != null) for (int i = 0; i < ids.length(); i++) s.widgets.add(ids.optInt(i));
            }
        }
        if (legacyWidgets != null) normalizeOrders();
        return true;
    }

    /** Repairs references (missing sections, bad folders...). Returns true if it changed anything. */
    boolean normalize() {
        boolean ch = false;
        java.util.Set<Integer> liveRefs = new java.util.HashSet<>();
        for (Section s : sections) {
            s.widgetSize.keySet().retainAll(s.widgets);
            s.widgetBg.keySet().retainAll(s.widgets);
            s.widgetScale.keySet().retainAll(s.widgets);
            s.widgetShape.keySet().retainAll(s.widgets);
            s.widgetAlign.keySet().retainAll(s.widgets);
            s.widgetRadius.keySet().retainAll(s.widgets);
            s.widgetText.keySet().retainAll(s.widgets);
            s.widgetShadow.keySet().retainAll(s.widgets);
            for (int id : s.widgets) if (id < 0) liveRefs.add(id);
        }
        liveTiles.keySet().retainAll(liveRefs);
        statusSection();

        if (groups.isEmpty()) {
            groups.add(DEFAULT_GROUP);
            ch = true;
        }
        for (Iterator<Section> it = sections.iterator(); it.hasNext(); ) {
            Section sec = it.next();
            if (!STATUS.equals(sec.id) && !groups.contains(sec.group)) {
                it.remove();
                ch = true;
            }
        }
        for (String g : groups) {
            if (firstSection(g) == null) {
                Section s = new Section();
                s.id = newId();
                s.group = g;
                sections.add(s);
                ch = true;
            }
        }
        for (Item i : items) {
            if (i.group == null || !groups.contains(i.group)) { // new apps/shortcuts land in the first tab
                i.group = groups.get(0);
                ch = true;
            }
            if (STATUS.equals(i.section)) continue;
            Section s = section(i.section);
            if (s == null || !s.group.equals(i.group)) {
                i.section = firstSection(i.group).id;
                ch = true;
            }
        }
        for (Item i : items) { // (second pass below fixes folders first)
            if (i.folder == null) continue;
            Item f = find(i.folder);
            if (f == null || f.type != Item.FOLDER || i.type == Item.FOLDER) {
                i.folder = null;
                ch = true;
            } else if (!f.section.equals(i.section)) {
                i.section = f.section;
                i.group = f.group;
                ch = true;
            }
        }
        statusSection();
        if (normalizeOrders()) ch = true;
        return ch;
    }

    /** Keeps every section's order list equal to its real top-level tiles + widgets. */
    boolean normalizeOrders() {
        boolean ch = false;
        for (Section s : sections) {
            java.util.Set<String> valid = new java.util.LinkedHashSet<>();
            for (Item i : items) if (s.id.equals(i.section) && i.folder == null) valid.add(i.key);
            for (int w : s.widgets) valid.add("w:" + w);
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (Iterator<String> it = s.order.iterator(); it.hasNext(); ) {
                String t = it.next();
                if (!valid.contains(t) || !seen.add(t)) {
                    it.remove();
                    ch = true;
                }
            }
            List<String> missing = new ArrayList<>();
            for (String t : valid) if (!seen.contains(t)) missing.add(t);
            if (missing.isEmpty()) continue;
            ch = true;
            if (s.order.isEmpty()) { // first run on older data: widgets used to sit above the tiles
                for (String t : missing) if (t.startsWith("w:")) s.order.add(t);
                for (String t : missing) if (!t.startsWith("w:")) s.order.add(t);
            } else {
                s.order.addAll(missing);
            }
        }
        return ch;
    }

    void save() {
        normalizeOrders();
        try {
            JSONObject o = new JSONObject();
            o.put("showHidden", showHidden);
            if (activeGroup != null) o.put("active", activeGroup);
            o.put("status", showStatus);
            o.put("tseq", tileSeq);
            JSONObject bp = new JSONObject();
            for (Item i : items) {
                if (i.type == Item.BUILTIN) builtinState.put(i.key, writeItem(i));
            }
            for (Map.Entry<String, JSONObject> e : builtinState.entrySet()) bp.put(e.getKey(), e.getValue());
            o.put("bplace", bp);
            if (bgCredit != null) o.put("bcred", bgCredit);
            if (defaultSection != null) o.put("defsec", defaultSection);
            JSONObject lt = new JSONObject();
            for (Map.Entry<Integer, String> e : liveTiles.entrySet()) lt.put(String.valueOf(e.getKey()), e.getValue());
            o.put("ltiles", lt);
            o.put("bgType", bgType);
            o.put("bgColor", bgColor);
            if (bgFile != null) o.put("bgFile", bgFile);
            o.put("bgDim", bgDim);
            o.put("bgSeed", bgSeed);
            o.put("bgLuma", bgLuma);
            o.put("radius", tileRadius);
            o.put("hideHdr", hideHeader);
            o.put("cmenu", menuColor);
            o.put("ctext", textColor);
            o.put("av", 1);
            o.put("ccard", cardColor);
            o.put("accent", accent);
            o.put("hl", highlight);
            JSONArray g = new JSONArray();
            for (String s : groups) g.put(s);
            o.put("groups", g);
            JSONArray sa = new JSONArray();
            for (Section s : sections) sa.put(writeSection(s));
            o.put("sections", sa);
            JSONArray a = new JSONArray();
            for (Item i : items) if (i.type != Item.BUILTIN) a.put(writeItem(i));
            o.put("items", a);
            String raw = o.toString();
            sp.edit().putString("data", raw).apply();
            lastRaw = raw;
        } catch (JSONException ignored) {
        }
    }

    private static Section readSection(JSONObject o) {
        Section s = new Section();
        s.id = o.optString("id");
        s.group = o.optString("group", null);
        s.name = o.optString("name", "");
        s.cols = Math.max(1, o.optInt("cols", DEFAULT_COLS));
        s.showTitle = o.optBoolean("title", true);
        s.titleSet = o.optBoolean("tset");
        s.round = o.optBoolean("round");
        s.radius = o.optInt("radius", -1);
        s.cardColor = o.optInt("ccol", 0);
        s.align = o.optInt("align", Store.STATUS.equals(s.id) ? 2 : 0);
        s.bgColor = o.optInt("sbg", 0);
        s.wrap = o.optBoolean("wrap");
        s.textColor = o.optInt("stc");
        s.headerColor = o.optInt("shc");
        s.overflow = o.optInt("ovf");
        s.rows = Math.max(1, o.optInt("srows", 1));
        JSONObject wr = o.optJSONObject("wrad");
        if (wr != null) {
            Iterator<String> rk = wr.keys();
            while (rk.hasNext()) {
                String k = rk.next();
                try {
                    s.widgetRadius.put(Integer.parseInt(k), wr.optInt(k));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        JSONObject wt = o.optJSONObject("wtxt");
        if (wt != null) {
            Iterator<String> tk = wt.keys();
            while (tk.hasNext()) {
                String k = tk.next();
                try {
                    s.widgetText.put(Integer.parseInt(k), wt.optInt(k));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        JSONObject wsd = o.optJSONObject("wshd");
        if (wsd != null) {
            Iterator<String> sk = wsd.keys();
            while (sk.hasNext()) {
                String k = sk.next();
                try {
                    s.widgetShadow.put(Integer.parseInt(k), wsd.optInt(k));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        JSONObject wal = o.optJSONObject("walign2");
        if (wal != null) {
            Iterator<String> ak = wal.keys();
            while (ak.hasNext()) {
                String k = ak.next();
                try {
                    s.widgetAlign.put(Integer.parseInt(k), wal.optInt(k));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        JSONObject wsh = o.optJSONObject("wshape");
        if (wsh != null) {
            Iterator<String> wk = wsh.keys();
            while (wk.hasNext()) {
                String k = wk.next();
                try {
                    s.widgetShape.put(Integer.parseInt(k), wsh.optInt(k));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        s.showLabels = o.optBoolean("labels", true);
        JSONArray w = o.optJSONArray("widgets");
        if (w != null) for (int i = 0; i < w.length(); i++) s.widgets.add(w.optInt(i));
        JSONArray ord = o.optJSONArray("order");
        if (ord != null) for (int i = 0; i < ord.length(); i++) s.order.add(ord.optString(i));
        JSONObject wsc = o.optJSONObject("wscale");
        if (wsc != null) {
            Iterator<String> sit = wsc.keys();
            while (sit.hasNext()) {
                String k = sit.next();
                try {
                    s.widgetScale.put(Integer.parseInt(k), wsc.optInt(k));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        JSONObject wb = o.optJSONObject("wbg");
        if (wb != null) {
            Iterator<String> bit = wb.keys();
            while (bit.hasNext()) {
                String k = bit.next();
                try {
                    s.widgetBg.put(Integer.parseInt(k), wb.optInt(k));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        JSONObject ws = o.optJSONObject("wsize");
        if (ws != null) {
            Iterator<String> it = ws.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONArray a = ws.optJSONArray(k);
                if (a != null && (a.length() == 2 || a.length() == 3)) {
                    int[] v = new int[a.length()];
                    for (int n = 0; n < v.length; n++) v[n] = a.optInt(n);
                    try {
                        s.widgetSize.put(Integer.parseInt(k), v);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return s;
    }

    private static JSONObject writeSection(Section s) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", s.id);
        o.put("group", s.group);
        o.put("name", s.name);
        o.put("cols", s.cols);
        o.put("title", s.showTitle);
        if (s.titleSet) o.put("tset", true);
        if (s.round) o.put("round", true);
        o.put("radius", s.radius);
        o.put("ccol", s.cardColor);
        o.put("align", s.align);
        o.put("sbg", s.bgColor);
        if (s.wrap) o.put("wrap", true);
        if (s.textColor != 0) o.put("stc", s.textColor);
        if (s.headerColor != 0) o.put("shc", s.headerColor);
        if (s.overflow != 0) o.put("ovf", s.overflow);
        if (s.rows != 1) o.put("srows", s.rows);
        JSONObject wal = new JSONObject();
        for (Map.Entry<Integer, Integer> e : s.widgetAlign.entrySet()) wal.put(String.valueOf(e.getKey()), (int) e.getValue());
        o.put("walign2", wal);
        JSONObject wsd = new JSONObject();
        for (Map.Entry<Integer, Integer> e : s.widgetShadow.entrySet()) wsd.put(String.valueOf(e.getKey()), (int) e.getValue());
        o.put("wshd", wsd);
        JSONObject wt = new JSONObject();
        for (Map.Entry<Integer, Integer> e : s.widgetText.entrySet()) wt.put(String.valueOf(e.getKey()), (int) e.getValue());
        o.put("wtxt", wt);
        JSONObject wr = new JSONObject();
        for (Map.Entry<Integer, Integer> e : s.widgetRadius.entrySet()) wr.put(String.valueOf(e.getKey()), (int) e.getValue());
        o.put("wrad", wr);
        JSONObject wsh = new JSONObject();
        for (Map.Entry<Integer, Integer> e : s.widgetShape.entrySet()) wsh.put(String.valueOf(e.getKey()), (int) e.getValue());
        o.put("wshape", wsh);
        o.put("labels", s.showLabels);
        JSONArray w = new JSONArray();
        for (int id : s.widgets) w.put(id);
        o.put("widgets", w);
        JSONObject ws = new JSONObject();
        for (Map.Entry<Integer, int[]> e : s.widgetSize.entrySet()) {
            JSONArray arr = new JSONArray();
            for (int v : e.getValue()) arr.put(v);
            ws.put(String.valueOf(e.getKey()), arr);
        }
        o.put("wsize", ws);
        JSONArray ord = new JSONArray();
        for (String t : s.order) ord.put(t);
        o.put("order", ord);
        JSONObject wsc = new JSONObject();
        for (Map.Entry<Integer, Integer> e : s.widgetScale.entrySet()) wsc.put(String.valueOf(e.getKey()), (int) e.getValue());
        o.put("wscale", wsc);
        JSONObject wb = new JSONObject();
        for (Map.Entry<Integer, Integer> e : s.widgetBg.entrySet()) wb.put(String.valueOf(e.getKey()), (int) e.getValue());
        o.put("wbg", wb);
        return o;
    }

    private static Item readItem(JSONObject o) {
        Item i = new Item();
        i.key = o.optString("key");
        i.type = o.optInt("type");
        i.pkg = o.optString("pkg", null);
        i.cls = o.optString("cls", null);
        i.shortcutId = o.optString("sid", null);
        i.intentUri = o.optString("uri", null);
        i.label = o.optString("label", null);
        i.defaultLabel = o.optString("dlabel", null);
        i.group = o.optString("group", null);
        i.section = o.optString("sec", null);
        i.folder = o.optString("folder", null);
        i.hidden = o.optBoolean("hidden");
        i.noLabels = o.optBoolean("nolabels");
        i.spanC = Math.max(1, o.optInt("sc", 1));
        i.spanR = Math.max(1, o.optInt("sr", 1));
        i.shape = o.optInt("shape");
        i.iconScale = o.optInt("isc", 100);
        i.iconBuiltin = o.optString("ibi", null);
        i.tint = o.optInt("btn");
        i.radius = o.optInt("rad", -1);
        i.iconAlign = o.optInt("ial2", 4);
        i.keyCode = o.optInt("kc", 172);
        i.action = o.optString("act", null);
        i.textColor = o.optInt("txc");
        i.shadow = o.optBoolean("shd");
        i.noTitle = o.optBoolean("notitle");
        i.noArrow = o.optBoolean("noarrow");
        i.iconMode = o.optInt("mode");
        i.customIcon = o.optString("cicon", null);
        i.iconText = o.optString("itext", null);
        i.iconTextColor = o.optInt("itcol", Item.AUTO);
        i.customBanner = o.optBoolean("cbanner");
        i.bg = o.optInt("bg");
        return i;
    }

    private static JSONObject writeItem(Item i) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("key", i.key);
        o.put("type", i.type);
        if (i.pkg != null) o.put("pkg", i.pkg);
        if (i.cls != null) o.put("cls", i.cls);
        if (i.shortcutId != null) o.put("sid", i.shortcutId);
        if (i.intentUri != null) o.put("uri", i.intentUri);
        if (i.label != null) o.put("label", i.label);
        if (i.defaultLabel != null) o.put("dlabel", i.defaultLabel);
        o.put("group", i.group);
        if (i.section != null) o.put("sec", i.section);
        if (i.folder != null) o.put("folder", i.folder);
        o.put("hidden", i.hidden);
        if (i.noLabels) o.put("nolabels", true);
        if (i.spanC != 1) o.put("sc", i.spanC);
        if (i.spanR != 1) o.put("sr", i.spanR);
        if (i.shape != 0) o.put("shape", i.shape);
        if (i.iconScale != 100) o.put("isc", i.iconScale);
        if (i.iconBuiltin != null) o.put("ibi", i.iconBuiltin);
        if (i.tint != 0) o.put("btn", i.tint);
        if (i.radius >= 0) o.put("rad", i.radius);
        if (i.iconAlign != 4) o.put("ial2", i.iconAlign);
        if (i.keyCode != 172) o.put("kc", i.keyCode);
        if (i.action != null) o.put("act", i.action);
        if (i.textColor != 0) o.put("txc", i.textColor);
        if (i.shadow) o.put("shd", true);
        if (i.iconBuiltin != null || i.iconTextColor != Item.AUTO) o.put("itcol", i.iconTextColor);
        if (i.noTitle) o.put("notitle", true);
        if (i.noArrow) o.put("noarrow", true);
        o.put("mode", i.iconMode);
        if (i.customIcon != null) o.put("cicon", i.customIcon);
        if (i.iconText != null) {
            o.put("itext", i.iconText);
            o.put("itcol", i.iconTextColor);
        }
        if (i.customBanner) o.put("cbanner", true);
        o.put("bg", i.bg);
        return o;
    }

    // ------------------------------------------------------------------ items

    Item find(String key) {
        if (key == null) return null;
        for (Item i : items) if (i.key.equals(key)) return i;
        return null;
    }

    /** Tiles of a section at one level: folder == null for the top level (in layout order), or a folder's contents. */
    List<Item> itemsIn(Section s, String folderKey, boolean includeHidden) {
        List<Item> out = new ArrayList<>();
        if (folderKey == null) {
            java.util.Map<String, Item> byKey = new java.util.LinkedHashMap<>();
            for (Item i : items) if (s.id.equals(i.section) && i.folder == null) byKey.put(i.key, i);
            for (String t : s.order) {
                Item i = byKey.remove(t);
                if (i != null && (includeHidden || !i.hidden)) out.add(i);
            }
            for (Item i : byKey.values()) if (includeHidden || !i.hidden) out.add(i); // not ordered yet
            return out;
        }
        for (Item i : items) {
            if (s.id.equals(i.section) && folderKey.equals(i.folder) && (includeHidden || !i.hidden)) out.add(i);
        }
        return out;
    }

    /** Layout order of a section's visible tiles and widgets: item keys and "w:<id>" tokens. */
    List<String> entries(Section s, boolean includeHidden) {
        java.util.Map<String, Item> byKey = new java.util.HashMap<>();
        for (Item i : items) if (s.id.equals(i.section) && i.folder == null) byKey.put(i.key, i);
        List<String> out = new ArrayList<>();
        for (String t : s.order) {
            if (t.startsWith("w:")) {
                out.add(t);
            } else {
                Item i = byKey.get(t);
                if (i != null && (includeHidden || !i.hidden)) out.add(t);
            }
        }
        return out;
    }

    /** Swaps two entries in a section's layout order. */
    void swapEntries(Section s, String a, String b) {
        int x = s.order.indexOf(a), y = s.order.indexOf(b);
        if (x < 0 || y < 0) return;
        s.order.set(x, b);
        s.order.set(y, a);
    }

    List<Item> foldersIn(Section s) {
        List<Item> out = new ArrayList<>();
        for (Item i : items) if (i.type == Item.FOLDER && s.id.equals(i.section)) out.add(i);
        return out;
    }

    void swap(Item a, Item b) {
        int x = items.indexOf(a), y = items.indexOf(b);
        if (x < 0 || y < 0) return;
        items.set(x, b);
        items.set(y, a);
    }

    /** Moves a tile (and a folder's contents) to the end of another section. */
    void moveItem(Item it, Section s) {
        it.group = s.group;
        it.section = s.id;
        it.folder = null;
        items.remove(it);
        items.add(it);
        if (it.type == Item.FOLDER) {
            for (Item c : items) {
                if (it.key.equals(c.folder)) {
                    c.group = s.group;
                    c.section = s.id;
                }
            }
        }
    }

    void setFolder(Item it, Item folderOrNull) {
        if (folderOrNull == null) {
            it.folder = null;
        } else {
            it.folder = folderOrNull.key;
            it.group = folderOrNull.group;
            it.section = folderOrNull.section;
        }
        items.remove(it);
        items.add(it);
    }

    Item addFolder(Section s, String name) {
        Item f = new Item();
        f.type = Item.FOLDER;
        f.key = "fd:" + newId();
        f.defaultLabel = name.trim().isEmpty() ? "Folder" : name.trim();
        f.group = s.group;
        f.section = s.id;
        items.add(f);
        return f;
    }

    /** Deletes a folder; its contents stay in the section. */
    void removeFolder(Item f) {
        for (Item c : items) if (f.key.equals(c.folder)) c.folder = null;
        items.remove(f);
    }

    // ------------------------------------------------------------------ sections

    Section section(String id) {
        if (id == null) return null;
        for (Section s : sections) if (s.id.equals(id)) return s;
        return null;
    }

    List<Section> sectionsIn(String g) {
        List<Section> out = new ArrayList<>();
        for (Section s : sections) if (s.group.equals(g)) out.add(s);
        return out;
    }

    Section firstSection(String g) {
        for (Section s : sections) if (s.group.equals(g)) return s;
        return null;
    }

    Section addSection(String g, String name) {
        Section s = new Section();
        s.id = newId();
        s.group = g;
        s.name = name.trim();
        sections.add(s);
        return s;
    }

    /** Removes a section; its tiles move to the group's first remaining section. Returns its widget ids. */
    List<Integer> removeSection(Section s) {
        List<Section> all = sectionsIn(s.group);
        if (all.size() <= 1) return new ArrayList<>();
        Section target = all.get(0) == s ? all.get(1) : all.get(0);
        for (Item i : items) if (s.id.equals(i.section)) i.section = target.id;
        sections.remove(s);
        if (s.id.equals(defaultSection)) defaultSection = null;
        return new ArrayList<>(s.widgets);
    }

    void shiftSection(Section s, int delta) {
        List<Section> all = sectionsIn(s.group);
        int i = all.indexOf(s), j = i + delta;
        if (i < 0 || j < 0 || j >= all.size()) return;
        int x = sections.indexOf(s), y = sections.indexOf(all.get(j));
        sections.set(x, all.get(j));
        sections.set(y, s);
    }

    // ------------------------------------------------------------------ groups

    /** Adds a spacer (an empty stub) to the top of a section. */
    Item addSpacer(Section s) {
        Item it = new Item();
        it.type = Item.SPACER;
        it.key = "sp:" + newId();
        it.defaultLabel = "Spacer";
        it.group = s.group;
        it.section = s.id;
        items.add(it);
        s.order.add(0, it.key);
        return it;
    }

    /** Built-in tiles (network, VPN, Bluetooth, recents, notifications, settings): generated each launch, never saved. */
    /** Default status bar items: network, VPN and Bluetooth, then recents, notifications and settings (right-aligned). */
    private void addBuiltins() {
        Section s = statusSection();
        String[][] defs = {{"bi:apps", "All apps"}, {"bi:clock", "Date & time"}, {"bi:search", "Search"}, {"bi:guide", "TV guide"}, {"bi:net", "Network"}, {"bi:vpn", "VPN"}, {"bi:bt", "Bluetooth"},
                {"bi:recents", "Recent apps"}, {"bi:notif", "Notifications"}, {"bi:settings", "Settings"}};
        for (String[] d : defs) {
            if (find(d[0]) != null) continue;
            JSONObject st = builtinState.get(d[0]);
            Item it = st != null ? readItem(st) : new Item(); // everything saved comes back as it was
            it.type = Item.BUILTIN;
            it.key = d[0];
            it.defaultLabel = d[1];
            it.group = "";
            if (it.section == null || section(it.section) == null) it.section = s.id;
            items.add(it);
        }
        // the first status items sit at the start of the row, in the order above
        for (int i = defs.length - 1; i >= 0; i--) {
            Item it = find(defs[i][0]);
            if (it != null && s.id.equals(it.section) && !s.order.contains(it.key)) s.order.add(0, it.key);
        }
    }

    /** The status bar: a single shared row (square tiles and one-row widgets), not part of any tab. */
    Section statusSection() {
        Section s = section(STATUS);
        if (s == null) {
            s = new Section();
            s.id = STATUS;
            s.group = "";
            s.cols = 12;
            s.showTitle = false;
            s.showLabels = false;
            s.align = 2;
            sections.add(s);
        }
        return s;
    }

    /** Allocates an id for a live tile (negative, so it never clashes with a system widget id). */
    int newTileId() {
        return --tileSeq;
    }

    /** Where new shortcuts go: the tab you were last on (or the first tab). */
    String landingGroup() {
        return activeGroup != null && groups.contains(activeGroup) ? activeGroup : groups.get(0);
    }

    Section landingSection() {
        Section d = defaultSection == null ? null : section(defaultSection);
        if (d != null && (STATUS.equals(d.id) || groups.contains(d.group))) return d;
        return firstSection(landingGroup());
    }

    boolean addGroup(String name) {
        name = name.trim();
        if (name.isEmpty() || groups.contains(name)) return false;
        groups.add(name);
        normalize();
        return true;
    }

    boolean renameGroup(String old, String name) {
        name = name.trim();
        if (name.isEmpty() || groups.contains(name) || !groups.contains(old)) return false;
        groups.set(groups.indexOf(old), name);
        for (Item i : items) if (old.equals(i.group)) i.group = name;
        for (Section s : sections) if (old.equals(s.group)) s.group = name;
        return true;
    }

    /** Removes a tab (never the last one), moving its tiles to the first remaining tab. Returns its widget ids. */
    List<Integer> removeGroup(String g) {
        List<Integer> w = new ArrayList<>();
        if (groups.size() <= 1 || !groups.contains(g)) return w;
        groups.remove(g);
        for (Iterator<Section> it = sections.iterator(); it.hasNext(); ) {
            Section s = it.next();
            if (g.equals(s.group)) {
                w.addAll(s.widgets);
                it.remove();
            }
        }
        for (Item i : items) {
            if (g.equals(i.group)) {
                i.group = null;
                i.section = null;
            }
        }
        normalize();
        return w;
    }

    void shiftGroup(String g, int delta) {
        int i = groups.indexOf(g), j = i + delta;
        if (i < 0 || j < 0 || j >= groups.size()) return;
        groups.remove(i);
        groups.add(j, g);
    }
}
