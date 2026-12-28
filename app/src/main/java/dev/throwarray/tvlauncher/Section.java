package dev.throwarray.tvlauncher;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A named block inside a tab (group). Has its own column count and widget strip. */
final class Section {
    String id;
    String group;
    String name = "";
    int cols = Store.DEFAULT_COLS;
    boolean showTitle = true;   // header above the tiles
    boolean titleSet;
    boolean round;
    int radius = -1;           // tile corner radius in dp (-1 = the launcher default)
    int cardColor;             // default tile colour for this section (0 = Auto)
    int align;                 // 0 left, 1 centre, 2 right
    int bgColor;               // section background (0 = none)
    boolean wrap;              // LEFT/RIGHT wraps around the row
    final java.util.Map<Integer, Integer> widgetRadius = new java.util.HashMap<>(); // widget id -> corner radius dp
    final java.util.Map<Integer, Integer> widgetText = new java.util.HashMap<>(); // widget id -> text colour
    final java.util.Map<Integer, Integer> widgetShadow = new java.util.HashMap<>(); // widget id -> 1 on, 2 off
    int textColor;             // text of every tile and widget here (0 = Auto)
    int headerColor;           // the section title (0 = Auto)
    int overflow;              // 0 wrap onto new rows, 1 fill columns top-to-bottom and scroll sideways
    int rows = 1;              // rows used when scrolling sideways
    final java.util.Map<Integer, Integer> widgetAlign = new java.util.HashMap<>(); // widget id -> 0 left / 2 right (absent = centre)
    final java.util.Map<Integer, Integer> widgetShape = new java.util.HashMap<>(); // widget id -> 1 square / 2 circle (absent = section)              // tiles and widgets are circles instead of rounded squares           // the owner chose the title setting (so it applies even for an unnamed single section)
    boolean showLabels = true;  // app titles under the tiles
    final List<Integer> widgets = new ArrayList<>();
    final List<String> order = new ArrayList<>();   // top-level layout order: item keys and "w:<widgetId>"
    final Map<Integer, Integer> widgetScale = new HashMap<>();  // widget id -> content scale percent; missing = auto
    final Map<Integer, Integer> widgetBg = new HashMap<>();    // widget id -> fill colour; missing = none
    final Map<Integer, int[]> widgetSize = new HashMap<>(); // widget id -> {columns, rows}; missing = auto
}
