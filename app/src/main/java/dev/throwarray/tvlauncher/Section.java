package dev.throwarray.tvlauncher;

import java.util.ArrayList;
import java.util.List;

/** A named block inside a tab (group). Has its own column count and widget strip. */
final class Section {
    String id;
    String group;
    String name = "";
    int cols = Store.DEFAULT_COLS;
    boolean showTitle = true;   // header above the tiles
    boolean showLabels = true;  // app titles under the tiles
    final List<Integer> widgets = new ArrayList<>();
}
