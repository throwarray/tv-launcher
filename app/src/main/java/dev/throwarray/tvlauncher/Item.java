package dev.throwarray.tvlauncher;

/** One tile on the home screen: an installed app or a shortcut. */
final class Item {
    static final int APP = 0, SHORTCUT = 1, FOLDER = 2;
    static final int MODE_AUTO = 0, MODE_BANNER = 1, MODE_ICON = 2, MODE_ROUND = 3;

    String key;            // "app:pkg/cls" or "sc:..."
    int type;
    String pkg;            // app package, or the shortcut's target package (may be null)
    String cls;            // app activity class
    String shortcutId;     // pinned/static shortcut id (LauncherApps)
    String intentUri;      // legacy shortcut intent
    String label;          // user rename (null = default)
    String defaultLabel;
    String group = Store.ALL;
    String section;        // Section id inside the group
    String folder;         // key of the containing folder item, or null
    boolean hidden;
    int iconMode = MODE_AUTO;
    int bg;                // 0 = default tile colour

    String displayLabel() {
        if (label != null && !label.isEmpty()) return label;
        return defaultLabel != null ? defaultLabel : key;
    }
}
