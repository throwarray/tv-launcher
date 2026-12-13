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
    boolean showLabels = true;  // app titles under the tiles
    final List<Integer> widgets = new ArrayList<>();
    final List<String> order = new ArrayList<>();   // top-level layout order: item keys and "w:<widgetId>"
    final Map<Integer, Integer> widgetScale = new HashMap<>();  // widget id -> content scale percent; missing = auto
    final Map<Integer, Integer> widgetBg = new HashMap<>();    // widget id -> fill colour; missing = none
    final Map<Integer, int[]> widgetSize = new HashMap<>(); // widget id -> {columns, rows}; missing = auto
}
