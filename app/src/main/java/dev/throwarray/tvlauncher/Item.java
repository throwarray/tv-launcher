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
    String group;          // tab name; null = the first tab (assigned by Store.normalize)
    String section;        // Section id inside the group
    String folder;         // key of the containing folder item, or null
    boolean hidden;
    boolean noLabels;      // folders: hide app titles inside this folder
    boolean noTitle;       // folders: hide the title bar when opened
    boolean noArrow;       // shortcut tiles: hide the shortcut arrow overlay
    int iconMode = MODE_AUTO;
    String customIcon;     // file in app storage replacing the app's own icon
    boolean customBanner;  // custom image is a 16:9 banner (fills the tile) rather than an icon
    int bg;                // 0 = default tile colour

    String displayLabel() {
        if (label != null && !label.isEmpty()) return label;
        return defaultLabel != null ? defaultLabel : key;
    }
}
