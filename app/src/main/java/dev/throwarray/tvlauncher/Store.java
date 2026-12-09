package dev.throwarray.tvlauncher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * All launcher state persisted as one JSON blob.
 * Hierarchy: group (tab) -> section (named block, own column count + widgets) -> tile or folder -> tile.
 */
final class Store {
    static final String ALL = "All Apps";
    static final int DEFAULT_COLS = 6;

    final List<String> groups = new ArrayList<>();
    final List<Section> sections = new ArrayList<>();
    final List<Item> items = new ArrayList<>();
    boolean showHidden;

    // Launcher-wide look: background (0 default, 1 colour, 2 image, 3 video) and tile corner radius (dp)
    int bgType;
    int bgColor = 0xFF0E1217;
    String bgFile;
    int bgDim = 35;
    int tileRadius = 10;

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
        bgType = 0;
        bgColor = 0xFF0E1217;
        bgFile = null;
        bgDim = 35;
        tileRadius = 10;
        JSONObject legacyWidgets = null;
        if (raw != null) {
            try {
                JSONObject o = new JSONObject(raw);
                showHidden = o.optBoolean("showHidden");
                bgType = o.optInt("bgType", 0);
                bgColor = o.optInt("bgColor", 0xFF0E1217);
                bgFile = o.optString("bgFile", null);
                bgDim = o.optInt("bgDim", 35);
                tileRadius = o.optInt("radius", 10);
                JSONArray g = o.optJSONArray("groups");
                if (g != null) for (int i = 0; i < g.length(); i++) groups.add(g.getString(i));
                JSONArray sa = o.optJSONArray("sections");
                if (sa != null) for (int i = 0; i < sa.length(); i++) sections.add(readSection(sa.getJSONObject(i)));
                JSONArray a = o.optJSONArray("items");
                if (a != null) for (int i = 0; i < a.length(); i++) items.add(readItem(a.getJSONObject(i)));
                if (sa == null) legacyWidgets = o.optJSONObject("widgets"); // pre-sections format: widgets were per group
            } catch (JSONException ignored) {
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
        return true;
    }

    /** Repairs references (missing sections, bad folders...). Returns true if it changed anything. */
    boolean normalize() {
        boolean ch = false;
        if (!groups.contains(ALL)) {
            groups.add(0, ALL);
            ch = true;
        }
        for (Iterator<Section> it = sections.iterator(); it.hasNext(); ) {
            if (!groups.contains(it.next().group)) {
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
            if (!groups.contains(i.group)) {
                i.group = ALL;
                ch = true;
            }
            Section s = section(i.section);
            if (s == null || !s.group.equals(i.group)) {
                i.section = firstSection(i.group).id;
                ch = true;
            }
        }
        for (Item i : items) {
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
        return ch;
    }

    void save() {
        try {
            JSONObject o = new JSONObject();
            o.put("showHidden", showHidden);
            o.put("bgType", bgType);
            o.put("bgColor", bgColor);
            if (bgFile != null) o.put("bgFile", bgFile);
            o.put("bgDim", bgDim);
            o.put("radius", tileRadius);
            JSONArray g = new JSONArray();
            for (String s : groups) g.put(s);
            o.put("groups", g);
            JSONArray sa = new JSONArray();
            for (Section s : sections) sa.put(writeSection(s));
            o.put("sections", sa);
            JSONArray a = new JSONArray();
            for (Item i : items) a.put(writeItem(i));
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
        s.group = o.optString("group", ALL);
        s.name = o.optString("name", "");
        s.cols = Math.max(1, o.optInt("cols", DEFAULT_COLS));
        s.showTitle = o.optBoolean("title", true);
        s.showLabels = o.optBoolean("labels", true);
        JSONArray w = o.optJSONArray("widgets");
        if (w != null) for (int i = 0; i < w.length(); i++) s.widgets.add(w.optInt(i));
        return s;
    }

    private static JSONObject writeSection(Section s) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", s.id);
        o.put("group", s.group);
        o.put("name", s.name);
        o.put("cols", s.cols);
        o.put("title", s.showTitle);
        o.put("labels", s.showLabels);
        JSONArray w = new JSONArray();
        for (int id : s.widgets) w.put(id);
        o.put("widgets", w);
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
        i.group = o.optString("group", ALL);
        i.section = o.optString("sec", null);
        i.folder = o.optString("folder", null);
        i.hidden = o.optBoolean("hidden");
        i.iconMode = o.optInt("mode");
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
        o.put("mode", i.iconMode);
        o.put("bg", i.bg);
        return o;
    }

    // ------------------------------------------------------------------ items

    Item find(String key) {
        if (key == null) return null;
        for (Item i : items) if (i.key.equals(key)) return i;
        return null;
    }

    /** Tiles of a section at one level: folder == null for the top level, or a folder's key for its contents. */
    List<Item> itemsIn(Section s, String folderKey, boolean includeHidden) {
        List<Item> out = new ArrayList<>();
        for (Item i : items) {
            if (!s.id.equals(i.section)) continue;
            boolean same = folderKey == null ? i.folder == null : folderKey.equals(i.folder);
            if (same && (includeHidden || !i.hidden)) out.add(i);
        }
        return out;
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

    boolean addGroup(String name) {
        name = name.trim();
        if (name.isEmpty() || groups.contains(name)) return false;
        groups.add(name);
        normalize();
        return true;
    }

    boolean renameGroup(String old, String name) {
        name = name.trim();
        if (old.equals(ALL) || name.isEmpty() || groups.contains(name)) return false;
        groups.set(groups.indexOf(old), name);
        for (Item i : items) if (old.equals(i.group)) i.group = name;
        for (Section s : sections) if (old.equals(s.group)) s.group = name;
        return true;
    }

    /** Removes a group, moving its tiles to All Apps. Returns widget ids that were attached to it. */
    List<Integer> removeGroup(String g) {
        List<Integer> w = new ArrayList<>();
        if (g.equals(ALL)) return w;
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
                i.group = ALL;
                i.section = null;
            }
        }
        normalize();
        return w;
    }

    void shiftGroup(String g, int delta) {
        int i = groups.indexOf(g), j = i + delta;
        if (g.equals(ALL) || i < 0 || j < 1 || j >= groups.size()) return; // All Apps stays first
        groups.remove(i);
        groups.add(j, g);
    }
}
