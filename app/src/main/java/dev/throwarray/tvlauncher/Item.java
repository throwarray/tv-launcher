package dev.throwarray.tvlauncher;

/** One tile on the home screen: an installed app or a shortcut. */
final class Item {
    /** A built-in's type: "bi:net" for both "bi:net" and its copy "bi:net#12". */
    String kind() {
        int h = key.indexOf('#');
        return h < 0 ? key : key.substring(0, h);
    }

    static final int APP = 0, SHORTCUT = 1, FOLDER = 2, BUILTIN = 3, SPACER = 4; // SPACER: an empty stub of spanC x spanR cells // BUILTIN: network, VPN, Bluetooth, recents, notifications, settings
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
    String iconText;       // emoji or short text drawn as the icon (null = not text)
    static final int AUTO = 0x01000000; // "work it out from what's behind" (not a colour the picker can make)
    int iconTextColor = AUTO;
    int iconColour() { return iconTextColor == AUTO ? UI.TEXT : iconTextColor; }
    int spanC = 1, spanR = 1;
    int tint;                  // built-in tiles: icon colour (0 = theme)
    int shape;                 // 0 section default, 1 square, 2 circle
    int iconScale = 100;       // icon size, percent
    String iconBuiltin;        // a status icon used as this tile's icon
    int radius = -1;           // square tiles: corner radius in dp (-1 = the section's)
    boolean shadow;            // soft shadow behind the label / clock text
    int textColor;             // label / clock text colour (0 = theme)
    int iconAlign = 4;         // icon position: horizontal*3 + vertical (0 left/top, 1 centre, 2 right/bottom; 4 = centre)
    int keyCode = 172;
    String action;             // built-in tiles: what a tap does ("key:N", "intent:URI"); null = the default         // built-in guide tile: the remote key it sends (172 guide, 170 tv, 342 epg)  // spacer size, in grid cells
    String customIcon;     // file in app storage replacing the app's own icon
    boolean customBanner;  // custom image is a 16:9 banner (fills the tile) rather than an icon
    int bg;                // 0 = default tile colour

    String displayLabel() {
        if (label != null && !label.isEmpty()) return label;
        return defaultLabel != null ? defaultLabel : key;
    }
}
