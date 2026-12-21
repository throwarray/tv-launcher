package dev.throwarray.tvlauncher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.PermissionInfo;
import android.content.pm.ShortcutInfo;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RemoteViews;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

public class MainActivity extends Activity implements Flyout.Host {
    private static final int REQ_BIND = 11, REQ_CONFIG = 12, REQ_PICK_BG = 13, REQ_STORAGE = 14, REQ_PICK_ICON = 15, REQ_STORAGE_ICON = 16, REQ_CREATE_SC = 17, REQ_EXPLORER_BG = 21, REQ_EXPLORER_ICON = 22, REQ_EXPLORER_SC = 23;
    private static final int[] RADIUS_CHOICES = {0, 4, 8, 10, 14, 20, 28};
    private static final int HOST_ID = 4242;
    private static final int D_LEFT = 0, D_RIGHT = 1, D_UP = 2, D_DOWN = 3;
    private static final int[] STATUS_COL_CHOICES = {6, 8, 10, 12, 14, 16};
    private static final int[] COL_CHOICES = {2, 3, 4, 5, 6, 7, 8, 10};

    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private String currentGroup;
    private String openFolder;          // key of the folder being viewed, or null

    private LinearLayout mainCol;
    private HeaderView header;
    private LinearLayout tabs;
    private ScrollView gridScroll;
    private LinearLayout content;
    private final List<Tile> tiles = new ArrayList<>();
    private final List<WidgetFrame> widgetFrames = new ArrayList<>();
    private int movingWidget = -1;
    private Section pendingInto;      // where a shortcut or widget chosen from a menu should go
    static final String ACTION_LAUNCHER_SETTINGS = "dev.throwarray.tvlauncher.action.LAUNCHER_SETTINGS";
    static final String ACTION_NOTIFICATIONS = "dev.throwarray.tvlauncher.action.NOTIFICATIONS";
    static final String ACTION_SYSTEM_SETTINGS = "dev.throwarray.tvlauncher.action.SYSTEM_SETTINGS";
    private LinearLayout statusBar;
    private Map<String, LiveTiles.Info> liveIndex = new HashMap<>();
    private final Map<Integer, FrameLayout> liveHosts = new HashMap<>();
    private final Map<Integer, int[]> liveSize = new HashMap<>();   // tile id -> {logicalWidthPx, logicalHeightPx}
    private final Map<Integer, Integer> liveLayout = new HashMap<>(); // tile id -> layout id currently drawn
    private LinearLayout top;                       // header + tabs
    private final List<View> focusables = new ArrayList<>(); // tiles and widgets in layout order
    private NotifPanel panel;
    private Flyout flyout;
    private Background background;
    private String pendingIconKey, pendingIconPath;
    private String pendingBgPath;
    private int pendingBgType;
    private int contentW;

    private AppWidgetHost host;
    private AppWidgetManager awm;
    private int pendingWidgetId = -1;
    private AppWidgetProviderInfo pendingInfo;
    private Section pendingSection;

    private String movingKey;
    private long moveStart;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        Theme.apply(store);
        currentGroup = store.landingGroup();
        Apps.sync(this, store);
        ShizukuHelper.init(this);
        try {
            awm = AppWidgetManager.getInstance(this);
            host = new AppWidgetHost(this, HOST_ID) {
                @Override
                protected AppWidgetHostView onCreateView(Context context, int appWidgetId, AppWidgetProviderInfo appWidget) {
                    return new WidgetHostView(context);
                }
            };
        } catch (Throwable t) {
            host = null;
        }
        buildUi();
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener(
                new ViewTreeObserver.OnGlobalFocusChangeListener() {
                    @Override public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                        for (WidgetFrame w : widgetFrames) w.invalidate(); // borders are drawn from live focus state
                    }
                });
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addDataScheme("package");
        registerReceiver(pkgReceiver, f);
        NotifService.listeners.add(notifListener);
        LiveTiles.listener = liveListener;
        refreshAll(null);
        handleIntent(getIntent());
    }

    @Override
    protected void onStart() {
        super.onStart();
        header.start();
        background.onStart();
        if (host != null) {
            try {
                host.startListening();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean changed = store.load();
        changed |= Apps.sync(this, store);
        if (changed) {
            Apps.clearCache();
            refreshAll(focusedKey());
        }
        notifListener.run();
        attachLive(true); // providers may have restarted since we last talked
    }

    @Override
    protected void onStop() {
        super.onStop();
        header.stop();
        background.onStop();
        if (host != null) {
            try {
                host.stopListening();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        NotifService.listeners.remove(notifListener);
        if (LiveTiles.listener == liveListener) LiveTiles.listener = null;
        try {
            unregisterReceiver(pkgReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent i) { // HOME pressed
        super.onNewIntent(i);
        movingKey = null;
        movingWidget = -1;
        openFolder = null;
        flyout.dismiss();
        if (panel.isShown()) closePanel();
        gridScroll.scrollTo(0, 0);
        rebuildGrid(null);
        focusFirstTile();
        handleIntent(i);
    }

    private final Runnable resync = new Runnable() {
        @Override public void run() {
            Apps.clearCache();
            Apps.sync(MainActivity.this, store);
            refreshAll(focusedKey());
        }
    };

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            main.removeCallbacks(resync);
            main.postDelayed(resync, 800);
        }
    };

    private final Runnable notifListener = new Runnable() {
        @Override public void run() {
            header.setNotifCount(NotifService.total);
            for (Tile t : tiles) t.setBadge(badgeFor(t.item));
            if (panel.isShown()) panel.refresh();
        }
    };

    private int badgeFor(Item it) {
        if (it.type == Item.BUILTIN) return "bi:notif".equals(it.key) ? NotifService.total : 0;
        if (it.type != Item.FOLDER) return NotifService.countFor(it.pkg);
        int n = 0;
        Section s = store.section(it.section);
        if (s != null) for (Item c : store.itemsIn(s, it.key, true)) n += NotifService.countFor(c.pkg);
        return n;
    }

    // ------------------------------------------------------------------ Flyout.Host

    @Override public Flyout flyout() {
        return flyout;
    }

    @Override public void onFlyoutChanged() {
        updateBlock();
    }

    /** While a flyout or the notification centre is open, the main UI can't take focus (traps the D-pad). */
    private void updateBlock() {
        boolean block = flyout.isOpen() || panel.isShown();
        mainCol.setDescendantFocusability(block ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
    }

    // ------------------------------------------------------------------ UI construction

    private void buildUi() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int padH = UI.dp(this, 48);
        contentW = screenW - 2 * padH;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(UI.BG);
        background = new Background(this);
        root.addView(background, new FrameLayout.LayoutParams(-1, -1));
        background.apply(store);

        mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setPadding(padH, UI.dp(this, 20), padH, UI.dp(this, 8));
        root.addView(mainCol, new FrameLayout.LayoutParams(-1, -1));

        header = new HeaderView(this);
        header.setActions(new Runnable() {
            @Override public void run() { togglePanel(); }
        }, new Runnable() {
            @Override public void run() { showLauncherMenu(); }
        }, new Runnable() {
            @Override public void run() { showLauncherMenu(); }
        });

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(UI.dp(this, 4), 0, UI.dp(this, 4), 0);
        tabScroll.addView(tabs);

        top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.addView(header, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = UI.dp(this, 14);
        tp.bottomMargin = UI.dp(this, 6);
        statusBar = new LinearLayout(this);
        statusBar.setOrientation(LinearLayout.VERTICAL);
        header.setStatusBar(statusBar);
        top.addView(tabScroll, tp);

        gridScroll = new ScrollView(this);
        gridScroll.setVerticalScrollBarEnabled(false);
        gridScroll.setClipChildren(false);
        gridScroll.setClipToPadding(false);
        gridScroll.setPadding(0, UI.dp(this, 8), 0, UI.dp(this, 8));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        LinearLayout scrollRoot = new LinearLayout(this);
        scrollRoot.setOrientation(LinearLayout.VERTICAL);
        scrollRoot.setClipChildren(false);
        scrollRoot.setClipToPadding(false);
        scrollRoot.addView(content, new LinearLayout.LayoutParams(-1, -2));
        gridScroll.addView(scrollRoot, new ViewGroup.LayoutParams(-1, -2));
        if (store.hideHeader) {
            scrollRoot.addView(top, 0, new LinearLayout.LayoutParams(-1, -2)); // scrolls away with the content (not sticky)
        } else {
            mainCol.addView(top, new LinearLayout.LayoutParams(-1, -2));
        }
        mainCol.addView(gridScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        HeaderView.onChange = new Runnable() {
            @Override public void run() {
                if (statusBar != null && !flyout.isOpen()) rebuildGrid(focusedKey());
            }
        };
        header.setStatusVisible(store.showStatus);
        header.setRecentsAction(new Runnable() {
            @Override public void run() { startActivity(new Intent(MainActivity.this, RecentsActivity.class)); }
        });

        panel = new NotifPanel(this, new NotifPanel.Host() {
            @Override public void grantAccess() { grantNotificationAccess(); }
            @Override public void close() { closePanel(); }
        });
        panel.setVisibility(View.GONE);
        root.addView(panel, new FrameLayout.LayoutParams(UI.dp(this, 460), -1, Gravity.END));

        flyout = new Flyout(this, this);
        root.addView(flyout, new FrameLayout.LayoutParams(UI.dp(this, 380), -1, Gravity.END));

        setContentView(root);
    }

    private void refreshAll(String focusKey) {
        if (!store.groups.contains(currentGroup)) currentGroup = store.groups.get(0);
        rebuildTabs();
        rebuildGrid(focusKey);
        if (focusKey == null) focusFirstTile();
    }

    private void rebuildTabs() {
        tabs.removeAllViews();
        for (final String g : store.groups) {
            TextView t = UI.chip(this, g);
            t.setSelected(g.equals(currentGroup));
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectGroup(g); }
            });
            t.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    showGroupMenu(g);
                    return true;
                }
            });
            tabs.addView(t, tabParams());
        }
        TextView plus = UI.chip(this, "+");
        plus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { newGroup(); }
        });
        tabs.addView(plus, tabParams());
    }

    private LinearLayout.LayoutParams tabParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = UI.dp(this, 8);
        return lp;
    }

    private void selectGroup(String g) {
        currentGroup = g;
        if (!g.equals(store.activeGroup)) {
            store.activeGroup = g;
            store.save();
        }
        openFolder = null;
        rebuildTabs();
        rebuildGrid(null);
        for (int i = 0; i < tabs.getChildCount(); i++) {
            if (tabs.getChildAt(i).isSelected()) tabs.getChildAt(i).requestFocus();
        }
    }

    private int cardWFor(int cols) {
        return contentW / Math.max(1, cols) - 2 * UI.dp(this, 8);
    }

    private void rebuildGrid(String focusKey) {
        content.removeAllViews();
        tiles.clear();
        widgetFrames.clear();
        focusables.clear();
        liveHosts.clear();
        liveIndex = store.liveTiles.isEmpty() ? new HashMap<String, LiveTiles.Info>() : LiveTiles.index(this);
        if (openFolder != null) {
            Item f = store.find(openFolder);
            if (f == null || !f.group.equals(currentGroup)) openFolder = null;
        }
        if (openFolder != null) {
            Item f = store.find(openFolder);
            Section s = store.section(f.section);
            TextView back = UI.chip(this, "‹  " + f.displayLabel() + "   (back)");
            back.setTag("back");
            back.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { closeFolder(); }
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.bottomMargin = UI.dp(this, 10);
            if (!f.noTitle) content.addView(back, bp);
            content.addView(buildGrid(s, new ArrayList<Object>(store.itemsIn(s, openFolder, store.showHidden)), !f.noLabels));
        } else {
            List<Section> secs = store.sectionsIn(currentGroup);
            boolean anyHeaders = secs.size() > 1 || !secs.get(0).name.isEmpty();
            for (Section s : secs) {
                boolean headers = s.showTitle && (anyHeaders || s.titleSet);
                if (headers) content.addView(sectionHeader(s));
                List<Object> entries = entriesFor(s);
                if (entries.isEmpty() && headers) {
                    TextView e = new TextView(this);
                    e.setText("Empty — use a tile's menu to move things here");
                    e.setTextColor(UI.DIM);
                    e.setTextSize(13);
                    e.setPadding(UI.dp(this, 10), UI.dp(this, 4), 0, UI.dp(this, 14));
                    content.addView(e);
                } else {
                    content.addView(buildGrid(s, entries));
                }
            }
        }
        rebuildStatus();
        View target = null;
        if (focusKey != null) {
            for (Tile t : tiles) if (t.item.key.equals(focusKey)) target = t;
            if (target == null) target = findByTag(content, focusKey);
        }
        if (target != null) target.requestFocus();
    }

    private TextView sectionHeader(final Section s) {
        TextView h = UI.header(this, (s.name.isEmpty() ? "Main" : s.name));
        h.setTag("sec:" + s.id);
        h.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSectionMenu(s); }
        });
        h.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showSectionMenu(s);
                return true;
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = UI.dp(this, 8);
        h.setLayoutParams(lp);
        return h;
    }

    /** Corner radius for a shape: 0 = the section's shape, 1 = square, 2 = circle. */
    private int tileRadiusPx(Section s, int shape, int cardW) {
        int sh = shape != 0 ? shape : (s.round ? 2 : 1);
        if (sh == 2) return cardW / 2;
        return s.radius >= 0 ? UI.dp(this, s.radius) : UI.dp(this, store.tileRadius);
    }

    private int tileRadiusPx(Section s, Item it, int cardW) {
        return tileRadiusPx(s, it != null ? it.shape : 0, cardW);
    }

    /** Pushes each row's tiles to the left, centre or right, using empty stub cells. */
    private void alignRows(Mosaic g, Section s) {
        if (s.align == 0) return;
        int rows = 0;
        for (int i = 0; i < g.getChildCount(); i++) {
            Mosaic.LP lp = (Mosaic.LP) g.getChildAt(i).getLayoutParams();
            rows = Math.max(rows, lp.row + lp.rs);
        }
        for (int r = 0; r < rows; r++) {
            List<Mosaic.LP> inRow = new ArrayList<>();
            int used = 0;
            for (int i = 0; i < g.getChildCount(); i++) {
                Mosaic.LP lp = (Mosaic.LP) g.getChildAt(i).getLayoutParams();
                if (lp.row == r) {
                    inRow.add(lp);
                    used = Math.max(used, lp.col + lp.cs);
                }
            }
            int lead = Math.max(0, s.cols - used);
            if (lead == 0 || inRow.isEmpty()) continue;
            int left = s.align == 2 ? lead : lead / 2;
            int right = lead - left;
            for (Mosaic.LP lp : inRow) lp.col += left;
            if (left > 0) addFiller(g, left, r, 0);
            if (right > 0) addFiller(g, right, r, used + left);
        }
    }

    private void addFiller(Mosaic g, int cs, int row, int col) {
        Mosaic.LP fl = new Mosaic.LP();
        fl.row = row;
        fl.col = col;
        fl.cs = cs;
        fl.rs = 1;
        g.addView(new View(this), fl);
    }

    /** The status bar: one row shared by every tab; its rows are as tall as the widgets placed in it. */
    private void rebuildStatus() {
        statusBar.removeAllViews();
        Section s = store.statusSection();
        List<Object> entries = entriesFor(s);
        if (entries.isEmpty()) {
            TextView hint = new TextView(this);
            hint.setText("Status bar: shortcuts, widgets and spacers here appear on every tab. Add them from the status bar's section settings");
            hint.setTextColor(UI.DIM);
            hint.setTextSize(12);
            hint.setPadding(UI.dp(this, 10), UI.dp(this, 4), 0, UI.dp(this, 4));
            statusBar.addView(hint);
            return;
        }
        statusBar.addView(buildGrid(s, entries, false));
    }

    private int labelBlockPx;

    /** Height a tile's label adds under its card. */
    private int labelBlock() {
        if (labelBlockPx == 0) {
            TextView t = new TextView(this);
            t.setTextSize(12);
            t.setSingleLine(true);
            t.setText("Ag");
            t.measure(0, 0);
            labelBlockPx = UI.dp(this, 4) + t.getMeasuredHeight();
        }
        return labelBlockPx;
    }

    /** {cellW, cellH, cardW, cardH} in px for a section's mosaic. */
    private int[] cellMetrics(Section s) {
        return cellMetrics(s, s.showLabels);
    }

    private int[] cellMetrics(Section s, boolean labels) {
        if (Store.STATUS.equals(s.id)) { // status bar: square cells on one row
            int cw = contentW / Math.max(1, s.cols), tm = UI.dp(this, 4), pad = UI.dp(this, 4);
            int card = cw - 2 * (tm + pad);  // the tile adds its own padding inside the margin
            return new int[]{cw, card + 2 * (tm + pad), card, card};
        }
        int cellW = contentW / Math.max(1, s.cols);
        int cardW = cardWFor(s.cols), cardH = cardW * 9 / 16;
        int cellH = cardH + UI.dp(this, 16) + (labels ? labelBlock() : 0);
        return new int[]{cellW, cellH, cardW, cardH};
    }

    /** A section's tiles and widgets in layout order: Item, or Integer (widget id). */
    private List<Object> entriesFor(Section s) {
        List<Object> out = new ArrayList<>();
        for (String t : store.entries(s, store.showHidden)) {
            if (t.startsWith("w:")) {
                int id = Integer.parseInt(t.substring(2));
                if (id < 0 ? store.liveTiles.containsKey(id) : host != null && awm != null && awm.getAppWidgetInfo(id) != null) out.add(id);
            } else {
                Item i = store.find(t);
                if (i != null) out.add(i);
            }
        }
        return out;
    }

    /** Widget size in grid cells: the chosen size, else derived from the widget's own minimum size. */
    private int[] widgetSpan(Section s, int id, AppWidgetProviderInfo info) {
        int[] sz = s.widgetSize.get(id);
        int[] m = cellMetrics(s);
        int c, r;
        if (sz != null && sz.length == 3 && sz[0] == 0) {
            c = sz[1];
            r = sz[2];
        } else if (sz != null && sz.length == 2) {
            c = sz[0];
            r = sz[1];
        } else if (sz != null && sz.length == 3 && sz[0] == 1) { // older free-size setting (dp): nearest cells
            c = (int) Math.ceil(sz[1] * density() / m[0]);
            r = (int) Math.ceil(sz[2] * density() / m[1]);
        } else if (id < 0) {
            LiveTiles.Info li = liveInfoFor(id);
            c = li != null ? li.cols : 2;
            r = li != null ? li.rows : 1;
        } else if (info != null) {
            c = (int) Math.ceil((double) info.minWidth / m[0]);
            r = (int) Math.ceil((double) info.minHeight / m[1]);
        } else {
            c = 2;
            r = 1;
        }
        return new int[]{Math.max(1, Math.min(s.cols, c)), Store.STATUS.equals(s.id) ? Math.max(1, r) : Math.max(1, Math.min(6, r))};
    }

    /** Content scale: the chosen percentage, else shrink just enough to fit the widget's minimum size (never below 50%). */
    private float widgetScaleFor(Section s, int id, AppWidgetProviderInfo info, int wpx, int hpx) {
        Integer pct = s.widgetScale.get(id);
        if (pct != null && pct > 0) return Math.max(0.5f, Math.min(2f, pct / 100f));
        int minW = info.minResizeWidth > 0 ? Math.min(info.minResizeWidth, info.minWidth) : info.minWidth;
        int minH = info.minResizeHeight > 0 ? Math.min(info.minResizeHeight, info.minHeight) : info.minHeight;
        float f = 1f;
        if (minW > 0) f = Math.min(f, wpx / (float) minW);
        if (minH > 0) f = Math.min(f, hpx / (float) minH);
        return Math.max(0.5f, Math.min(1f, f)); // full size unless the minimum size needs shrinking
    }

    private WidgetFrame widgetFrame(Section s, final int id, final AppWidgetProviderInfo info, int cs, int rs, int[] m) {
        if (id < 0) return liveFrame(s, id, cs, rs, m);
        AppWidgetHostView hv;
        try {
            hv = host.createView(this, id, info);
        } catch (Throwable t) {
            return null;
        }
        hv.setAppWidget(id, info);
        float d = density();
        int tm = UI.dp(this, 4);
        int wpx = cs * m[0] - 4 * tm, hpx = (rs - 1) * m[1] + m[3]; // same edges as the tile cards around it
        float scale = widgetScaleFor(s, id, info, wpx, hpx);
        int lw = Math.round(wpx / scale), lh = Math.round(hpx / scale); // the size the widget believes it has
        try {
            int wd = Math.round(lw / d), hd = Math.round(lh / d);
            hv.updateAppWidgetSize(null, wd, hd, wd, hd);
        } catch (Throwable ignored) {
        }
        hv.setPivotX(0f);
        hv.setPivotY(0f);
        hv.setScaleX(scale);
        hv.setScaleY(scale);
        final Section sec = s;
        WidgetFrame w = new WidgetFrame(this, tileRadiusPx(s, s.widgetShape.containsKey(id) ? s.widgetShape.get(id) : 0, m[2]), new Runnable() {
            @Override public void run() { openWidgetApp(info); }
        }, new Runnable() {
            @Override public void run() { showWidgetMenu(sec, id); }
        });
        w.setTag("wid:" + id);
        w.setMoving(id == movingWidget);
        Integer wbg = s.widgetBg.get(id);
        if (wbg != null) w.setBackground(UI.rect(wbg, UI.dp(this, store.tileRadius), 0, 0));
        w.addView(hv, new FrameLayout.LayoutParams(lw, lh));
        return w;
    }

    private Mosaic buildGrid(Section s, List<Object> entries) {
        return buildGrid(s, entries, s.showLabels);
    }

    private Mosaic buildGrid(Section s, List<Object> entries, boolean labels) {
        int[] m = cellMetrics(s, labels);
        int tm = UI.dp(this, 4);
        Mosaic g = new Mosaic(this, s.cols, m[0], m[1]);
        if (s.bgColor != 0) g.setBackground(UI.rect(s.bgColor, UI.dp(this, 12), 0, 0));
        int n = entries.size();
        int[][] spans = new int[n][];
        AppWidgetProviderInfo[] infos = new AppWidgetProviderInfo[n];
        for (int i = 0; i < n; i++) {
            Object o = entries.get(i);
            if (o instanceof Integer) {
                infos[i] = (Integer) o < 0 ? null : awm.getAppWidgetInfo((Integer) o);
                spans[i] = widgetSpan(s, (Integer) o, infos[i]);
            } else if (((Item) o).type == Item.SPACER) {
                spans[i] = new int[]{((Item) o).spanC, ((Item) o).spanR};
            } else {
                spans[i] = new int[]{1, 1};
            }
        }
        int[][] pos = Mosaic.place(spans, s.cols);
        for (int i = 0; i < n; i++) {
            Object o = entries.get(i);
            Mosaic.LP lp = new Mosaic.LP();
            lp.row = pos[i][0];
            lp.col = pos[i][1];
            lp.cs = Math.min(spans[i][0], s.cols);
            lp.rs = spans[i][1];
            if (o instanceof Item && ((Item) o).type == Item.SPACER) {
                lp.setMargins(tm, tm, tm, tm);
                View sp = spacerView((Item) o);
                g.addView(sp, lp);
                focusables.add(sp);
                continue;
            }
            if (o instanceof Item) {
                final Item it = (Item) o;
                Apps.Res res = null;
                List<Drawable> preview = null;
                if (it.type == Item.FOLDER) {
                    preview = new ArrayList<>();
                    for (Item c : store.itemsIn(s, it.key, store.showHidden)) {
                        if (preview.size() == 4) break;
                        preview.add(Apps.resolve(this, c).d);
                    }
                } else {
                    res = Apps.resolve(this, it);
                }
                Tile t = new Tile(this, it, m[2], m[3], res, preview, badgeFor(it), it.key.equals(movingKey),
                        tileRadiusPx(s, it, m[2]), labels, it.type == Item.SHORTCUT && !it.noArrow);
                t.restyle(it.bg != 0 ? it.bg : (it.type == Item.FOLDER ? 0xFF3A4660 : (s.cardColor != 0 ? s.cardColor : UI.CARD)), tileRadiusPx(s, it, m[2]));
                t.setIconScale(it.iconScale / 100f);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { launch(it); }
                });
                t.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        showTileMenu(it);
                        return true;
                    }
                });
                lp.setMargins(tm, tm, tm, tm);
                g.addView(t, lp);
                tiles.add(t);
                focusables.add(t);
            } else {
                WidgetFrame f = widgetFrame(s, (Integer) o, infos[i], lp.cs, lp.rs, m);
                if (f == null) continue;
                lp.setMargins(2 * tm, 2 * tm, 2 * tm, m[1] - m[3] - 2 * tm);
                g.addView(f, lp);
                widgetFrames.add(f);
                focusables.add(f);
            }
        }
        alignRows(g, s);
        return g;
    }

    private static View findByTag(View v, String tag) {
        if (tag.equals(v.getTag())) return v;
        if (v instanceof AppWidgetHostView || !(v instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) {
            View r = findByTag(g.getChildAt(i), tag);
            if (r != null) return r;
        }
        return null;
    }

    /** Tag ("sec:…", "wid:…", "back") of the focused view or its closest tagged ancestor. */
    private static String tagOf(View v) {
        while (v != null) {
            if (v.getTag() instanceof String) return (String) v.getTag();
            ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return null;
    }

    private void focusFirstTile() {
        if (panel.isShown() || flyout.isOpen()) return;
        if (!focusables.isEmpty()) {
            focusables.get(0).requestFocus();
            return;
        }
        for (int i = 0; i < content.getChildCount(); i++) {
            if (content.getChildAt(i).isFocusable()) {
                content.getChildAt(i).requestFocus();
                return;
            }
        }
        if (tabs.getChildCount() > 0) tabs.getChildAt(0).requestFocus();
    }

    private String focusedKey() {
        View f = getCurrentFocus();
        if (f instanceof Tile) return ((Tile) f).item.key;
        return tagOf(f);
    }

    // ------------------------------------------------------------------ keys / back

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int kc = e.getKeyCode();
        if (movingWidget != -1) {
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            switch (kc) {
                case KeyEvent.KEYCODE_DPAD_LEFT: if (down) moveWidgetDir(D_LEFT); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) moveWidgetDir(D_RIGHT); return true;
                case KeyEvent.KEYCODE_DPAD_UP: if (down) moveWidgetDir(D_UP); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: if (down) moveWidgetDir(D_DOWN); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_BACK:
                case KeyEvent.KEYCODE_ESCAPE:
                    if (!down && SystemClock.uptimeMillis() - moveStart > 400) endWidgetMove();
                    return true;
                default:
                    break;
            }
        } else if (movingKey != null) {
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            switch (kc) {
                case KeyEvent.KEYCODE_DPAD_LEFT: if (down) moveDir(D_LEFT); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) moveDir(D_RIGHT); return true;
                case KeyEvent.KEYCODE_DPAD_UP: if (down) moveDir(D_UP); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: if (down) moveDir(D_DOWN); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_BACK:
                case KeyEvent.KEYCODE_ESCAPE:
                    // end on key-up (ignoring the stray key-up from the menu click that started the move)
                    if (!down && SystemClock.uptimeMillis() - moveStart > 400) endMove();
                    return true;
                default:
                    break;
            }
        } else if (e.getAction() == KeyEvent.ACTION_DOWN && kc == KeyEvent.KEYCODE_MENU && e.getRepeatCount() == 0) {
            if (flyout.isOpen()) {
                flyout.dismiss();
                return true;
            }
            View f = getCurrentFocus();
            if (f instanceof Tile) {
                showTileMenu(((Tile) f).item);
            } else if (tagOf(f) != null && tagOf(f).startsWith("sec:")) {
                Section s = store.section(tagOf(f).substring(4));
                if (s != null) showSectionMenu(s);
            } else if (tagOf(f) != null && tagOf(f).startsWith("wid:")) {
                int id = Integer.parseInt(tagOf(f).substring(4));
                Section s = sectionOfWidget(id);
                if (s != null) showWidgetMenu(s, id);
            } else {
                showLauncherMenu();
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onBackPressed() {
        if (flyout.isOpen()) flyout.back();
        else if (panel.isShown()) closePanel();
        else if (openFolder != null) closeFolder();
        else focusFirstTile(); // a launcher never finishes
    }

    private int moveCols() {
        Item cur = store.find(movingKey);
        Section s = cur == null ? null : store.section(cur.section);
        return s == null ? Store.DEFAULT_COLS : s.cols;
    }

    /** A spacer: an empty stub. Focus shows a faint ring; OK or long-press opens its size menu. */
    private View spacerView(final Item it) {
        final GradientDrawable ring = UI.rect(0, UI.dp(this, store.tileRadius), 0, 0);
        FrameLayout f = new FrameLayout(this);
        f.setFocusable(true);
        f.setClickable(true);
        f.setBackground(ring);
        f.setTag(it.key);
        f.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean focused) {
                ring.setStroke(focused ? UI.dp(MainActivity.this, 2) : 0, UI.HIGHLIGHT);
            }
        });
        f.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSpacerMenu(it); }
        });
        f.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showSpacerMenu(it);
                return true;
            }
        });
        return f;
    }

    /** Spacer menu: width and height in cells, move, remove. */
    private void showSpacerMenu(final Item it) {
        final Section sec = store.section(it.section);
        if (sec == null) return;
        Dialogs.Menu m = new Dialogs.Menu(this, "Spacer").rebuild(new Runnable() {
            @Override public void run() { showSpacerMenu(it); }
        });
        m.add("Wider", new Runnable() {
            @Override public void run() { it.spanC = Math.min(sec.cols, it.spanC + 1); store.save(); rebuildGrid(it.key); }
        });
        m.add("Narrower", new Runnable() {
            @Override public void run() { it.spanC = Math.max(1, it.spanC - 1); store.save(); rebuildGrid(it.key); }
        });
        m.add("Taller", new Runnable() {
            @Override public void run() { it.spanR = Math.min(6, it.spanR + 1); store.save(); rebuildGrid(it.key); }
        });
        m.add("Shorter", new Runnable() {
            @Override public void run() { it.spanR = Math.max(1, it.spanR - 1); store.save(); rebuildGrid(it.key); }
        });
        m.sep();
        m.addClose("Move (reorder)", new Runnable() {
            @Override public void run() { startMove(it); }
        });
        m.addClose("Remove spacer", new Runnable() {
            @Override public void run() {
                sec.order.remove(it.key);
                store.items.remove(it);
                store.save();
                rebuildGrid(null);
                focusFirstTile();
            }
        });
        m.show();
    }

    private void startMove(Item it) {
        movingKey = it.key;
        moveStart = SystemClock.uptimeMillis();
        rebuildGrid(it.key);
        Dialogs.toast(this, "Move: use the D-pad, press OK when done");
    }

    /**
     * Moves an entry in the direction pressed, judged by where things are on screen (so a 2x2 widget, or a tile next to
     * a tall widget, behaves the way you see it): the entry takes the neighbouring entry's slot and the rest reflow.
     */
    private boolean moveEntry(Section s, String me, int dir) {
        List<String> toks = store.entries(s, store.showHidden);
        int n = toks.size(), idx = toks.indexOf(me);
        if (idx < 0) return false;
        int[][] spans = new int[n][];
        for (int i = 0; i < n; i++) {
            String t = toks.get(i);
            if (t.startsWith("w:")) {
                int id = Integer.parseInt(t.substring(2));
                AppWidgetProviderInfo info = id < 0 || awm == null ? null : awm.getAppWidgetInfo(id);
                spans[i] = widgetSpan(s, id, info);
            } else {
                Item si = store.find(t);
                spans[i] = si != null && si.type == Item.SPACER ? new int[]{si.spanC, si.spanR} : new int[]{1, 1};
            }
        }
        int target = neighbour(Mosaic.place(spans, s.cols), spans, idx, dir, s.cols);
        if (target < 0) return false;
        int p = s.order.indexOf(me);
        s.order.remove(p);
        int q = s.order.indexOf(toks.get(target));
        s.order.add(dir == D_LEFT || dir == D_UP ? q : q + 1, me);
        return true;
    }

    private static int neighbour(int[][] pos, int[][] sp, int i, int dir, int cols) {
        int r = pos[i][0], c = pos[i][1], rs = sp[i][1], cs = Math.min(sp[i][0], cols);
        int best = -1, bestScore = Integer.MAX_VALUE;
        for (int j = 0; j < pos.length; j++) {
            if (j == i) continue;
            int jr = pos[j][0], jc = pos[j][1], jrs = sp[j][1], jcs = Math.min(sp[j][0], cols);
            boolean rowOverlap = jr < r + rs && jr + jrs > r;
            boolean colOverlap = jc < c + cs && jc + jcs > c;
            int primary = -1, tie = 0;
            if (dir == D_LEFT && rowOverlap && jc + jcs <= c) { primary = c - (jc + jcs); tie = Math.abs(jr - r); }
            else if (dir == D_RIGHT && rowOverlap && jc >= c + cs) { primary = jc - (c + cs); tie = Math.abs(jr - r); }
            else if (dir == D_UP && colOverlap && jr + jrs <= r) { primary = r - (jr + jrs); tie = Math.abs(jc - c); }
            else if (dir == D_DOWN && colOverlap && jr >= r + rs) { primary = jr - (r + rs); tie = Math.abs(jc - c); }
            if (primary < 0) continue;
            int score = primary * 1000 + tie;
            if (score < bestScore) {
                bestScore = score;
                best = j;
            }
        }
        if (best >= 0) return best;
        // nothing in line: left/right continue through reading order, up/down use the nearest row above/below
        if (dir == D_LEFT) return i > 0 ? i - 1 : -1;
        if (dir == D_RIGHT) return i + 1 < pos.length ? i + 1 : -1;
        for (int j = 0; j < pos.length; j++) {
            if (j == i) continue;
            int jr = pos[j][0], jc = pos[j][1], jrs = sp[j][1];
            int primary = dir == D_UP ? (jr + jrs <= r ? r - (jr + jrs) : -1) : (jr >= r + rs ? jr - (r + rs) : -1);
            if (primary < 0) continue;
            int score = primary * 1000 + Math.abs(jc - c);
            if (score < bestScore) {
                bestScore = score;
                best = j;
            }
        }
        return best;
    }

    private void moveDir(int dir) {
        Item cur = store.find(movingKey);
        if (cur == null) return;
        Section s = store.section(cur.section);
        if (cur.folder == null) {
            if (!moveEntry(s, cur.key, dir)) return;
        } else { // folder contents are a plain grid: step by position
            int step = dir == D_LEFT ? -1 : dir == D_RIGHT ? 1 : dir == D_UP ? -s.cols : s.cols;
            List<Item> list = store.itemsIn(s, cur.folder, store.showHidden);
            int i = list.indexOf(cur), j = i + step;
            if (i < 0 || j < 0 || j >= list.size()) return;
            store.swap(cur, list.get(j));
        }
        store.save();
        rebuildGrid(movingKey);
    }

    private void endMove() {
        String k = movingKey;
        movingKey = null;
        rebuildGrid(k);
    }

    // ------------------------------------------------------------------ launching / folders

    private void launch(Item it) {
        if (it.type == Item.BUILTIN) {
            try {
            switch (it.key) {
                case "bi:apps": startActivity(new Intent(this, AllAppsActivity.class)); break;
                case "bi:recents": startActivity(new Intent(this, RecentsActivity.class)); break;
                case "bi:notif": togglePanel(); break;
                case "bi:settings": showLauncherMenu(); break;
                case "bi:vpn": HeaderView.launch(this, new Intent(Settings.ACTION_VPN_SETTINGS)); break;
                case "bi:bt": HeaderView.launch(this, new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); break;
                default: HeaderView.launch(this, new Intent(Settings.ACTION_WIFI_SETTINGS));
            }
            } catch (Exception e) {
                try {
                    HeaderView.openSettings(this);
                } catch (Exception ignored) {
                }
                Dialogs.toast(this, "That screen isn't available on this device");
            }
            return;
        }
        if (it.type == Item.FOLDER) {
            openFolder = it.key;
            rebuildGrid(null);
            focusFirstTile();
            return;
        }
        try {
            if (it.type == Item.APP) {
                Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        .setComponent(new ComponentName(it.pkg, it.cls))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                startActivity(i);
            } else if (it.shortcutId != null && Build.VERSION.SDK_INT >= 25) {
                LauncherApps la = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
                la.startShortcut(it.pkg, it.shortcutId, null, null, Process.myUserHandle());
            } else if (it.intentUri != null) {
                launchIntentShortcut(it);
            }
        } catch (SecurityException e) {
            Dialogs.toast(this, "Android refused to open " + it.displayLabel()
                    + (it.shortcutId != null ? " (this launcher must be the default home app)" : "") + ": " + e.getMessage());
        } catch (Exception e) {
            Dialogs.toast(this, "Couldn't open " + it.displayLabel() + ": " + e.getMessage());
        }
    }

    private void launchIntentShortcut(Item it) throws Exception {
        Intent i = Intent.parseUri(it.intentUri, 0);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (SecurityException | ActivityNotFoundException e) { // e.g. a screen the app doesn't export
            ComponentName cn = i.getComponent();
            if (cn != null && ShizukuHelper.safePkg(cn.getPackageName()) && ShizukuHelper.safeClass(cn.getClassName())) {
                if (shizukuReady()) shell("am start -n '" + cn.getPackageName() + "/" + cn.getClassName() + "'", "Opened");
            } else {
                throw e;
            }
        }
    }

    private void closeFolder() {
        String k = openFolder;
        openFolder = null;
        rebuildGrid(k);
    }

    private void newFolder(final Section s) {
        Dialogs.input(this, "New folder", "Folder", new Dialogs.TextCb() {
            @Override public void on(String name) {
                Item f = store.addFolder(s, name);
                store.save();
                rebuildGrid(f.key);
            }
        });
    }

    private void openSystemSettings() {
        HeaderView.openSettings(this);
    }

    // ------------------------------------------------------------------ tile menu

    private void showTileMenu(final Item it) {
        if (it.type == Item.SPACER) {
            showSpacerMenu(it);
            return;
        }
        Dialogs.Menu m = new Dialogs.Menu(this, it.displayLabel()).rebuild(new Runnable() {
            @Override public void run() { showTileMenu(it); }
        });
        final boolean inStatus = Store.STATUS.equals(it.section);
        pendingInto = null;
        // what it is
        if (it.type == Item.FOLDER) {
            m.add("Open", new Runnable() {
                @Override public void run() { launch(it); }
            });
        } else if (it.pkg != null) {
            m.addClose("App info", new Runnable() {
                @Override public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + it.pkg)));
                    } catch (Exception e) {
                        Dialogs.toast(MainActivity.this, "App info isn't available on this device");
                    }
                }
            });
        }
        if (it.type == Item.SHORTCUT) {
            m.addClose("Delete shortcut", new Runnable() {
                @Override public void run() {
                    Dialogs.confirm(MainActivity.this, "Delete shortcut", "Remove \"" + it.displayLabel() + "\"?", new Runnable() {
                        @Override public void run() {
                            Apps.deleteShortcut(MainActivity.this, store, it);
                            rebuildGrid(null);
                            focusFirstTile();
                        }
                    });
                }
            });
        }
        if (it.type == Item.FOLDER) {
            m.addClose("Delete folder", new Runnable() {
                @Override public void run() {
                    Dialogs.confirm(MainActivity.this, "Delete folder",
                            "Tiles inside \"" + it.displayLabel() + "\" stay in this section.", new Runnable() {
                                @Override public void run() {
                                    if (it.key.equals(openFolder)) openFolder = null;
                                    store.removeFolder(it);
                                    store.save();
                                    rebuildGrid(null);
                                    focusFirstTile();
                                }
                            });
                }
            });
        }
        m.sep();
        // where it goes
        m.addClose("Rename", new Runnable() {
            @Override public void run() { renameTile(it); }
        });
        m.addClose("Move (reorder)", new Runnable() {
            @Override public void run() { startMove(it); }
        });
        if (it.type != Item.FOLDER) {
            Section sec = store.section(it.section);
            if (it.folder != null || (sec != null && !store.foldersIn(sec).isEmpty())) {
                m.add("Move to folder…", new Runnable() {
                    @Override public void run() { moveToFolder(it); }
                });
            }
            if (store.sections.size() > 1) {
                m.add("Move to section…", new Runnable() {
                    @Override public void run() { moveToSection(it); }
                });
            }
        }
        m.add("Move to group…", new Runnable() {
            @Override public void run() { moveToGroup(it); }
        });
        m.sep();
        // how it looks and shows
        if (it.type != Item.FOLDER) {
            m.add("Icon…", new Runnable() {
                @Override public void run() { showIconMenu(it); }
            });
        }
        m.add("Tile colour…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Tile colour", it.bg, new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        it.bg = color;
                        store.save();
                        rebuildGrid(it.key);
                    }
                });
            }
        });
        if (it.type == Item.FOLDER) {
            m.add("App titles inside: " + (it.noLabels ? "hidden" : "shown"), new Runnable() {
                @Override public void run() {
                    it.noLabels = !it.noLabels;
                    store.save();
                    rebuildGrid(it.key);
                }
            });
            m.add("Folder title bar: " + (it.noTitle ? "hidden" : "shown"), new Runnable() {
                @Override public void run() {
                    it.noTitle = !it.noTitle;
                    store.save();
                    rebuildGrid(it.key);
                }
            });
        }
        m.add(it.hidden ? "Unhide" : "Hide", new Runnable() {
            @Override public void run() {
                it.hidden = !it.hidden;
                store.save();
                rebuildGrid(store.showHidden ? it.key : null);
                if (!store.showHidden) focusFirstTile();
            }
        });
        if (it.type != Item.FOLDER) {
            m.add("Reset tile", new Runnable() {
                @Override public void run() {
                    it.label = null;
                    it.iconMode = Item.MODE_AUTO;
                    it.bg = 0;
                    it.shape = 0;
                    it.iconScale = 100;
                    it.tint = 0;
                    it.iconTextColor = 0xFFFFFFFF;
                    Apps.deleteCustomIcon(MainActivity.this, it);
                    store.save();
                    rebuildGrid(it.key);
                }
            });
        }
        if (it.type == Item.APP && badgeFor(it) > 0) {
            m.add("Mark notifications read", new Runnable() {
                @Override public void run() {
                    NotifService.markPackageRead(MainActivity.this, it.pkg);
                    rebuildGrid(it.key);
                }
            });
        }
        m.sep();
        // shortcuts and system tools for the app
        if (it.type == Item.APP) {
            m.add("Shortcuts…", new Runnable() {
                @Override public void run() { showShortcutsMenu(it); }
            });
            m.add("Shizuku actions…", new Runnable() {
                @Override public void run() { shizukuMenu(it); }
            });
            m.sep();
        }
        // section and launcher settings
        final Section sec = store.section(it.section);
        if (sec != null) {
            m.add("Section settings…", new Runnable() {
                @Override public void run() { showSectionMenu(sec); }
            });
        }
        m.add("Launcher settings…", new Runnable() {
            @Override public void run() { showLauncherMenu(); }
        });
        m.show();
    }

    private void renameTile(final Item it) {
        Dialogs.input(this, "Rename", it.displayLabel(), new Dialogs.TextCb() {
            @Override public void on(String s) {
                s = s.trim();
                it.label = s.isEmpty() || s.equals(it.defaultLabel) ? null : s;
                store.save();
                rebuildGrid(it.key);
            }
        });
    }

    private void moveToFolder(final Item it) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Move to folder");
        if (it.folder != null) {
            m.add("Out of folder", new Runnable() {
                @Override public void run() {
                    store.setFolder(it, null);
                    store.save();
                    rebuildGrid(null);
                    focusFirstTile();
                }
            });
        }
        Section sec = store.section(it.section);
        if (sec != null) {
            for (final Item f : store.foldersIn(sec)) {
                if (f == it || f.key.equals(it.folder)) continue;
                m.add(f.displayLabel(), new Runnable() {
                    @Override public void run() {
                        store.setFolder(it, f);
                        store.save();
                        rebuildGrid(null);
                        focusFirstTile();
                    }
                });
            }
        }
        m.show();
    }

    /** Move a tile to any section; the status bar is one of them. */
    private void moveToSection(final Item it) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Move to section");
        for (final Section s : store.sections) {
            if (s.id.equals(it.section) && it.folder == null) continue;
            String name = Store.STATUS.equals(s.id) ? "Status bar" : s.group + " · " + (s.name.isEmpty() ? "Main" : s.name);
            m.add(name, new Runnable() {
                @Override public void run() {
                    store.moveItem(it, s);
                    store.save();
                    rebuildGrid(null);
                    focusFirstTile();
                }
            });
        }
        m.show();
    }

    private void moveToGroup(final Item it) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Move to group");
        for (final String g : store.groups) {
            if (g.equals(it.group) && it.folder == null) continue;
            m.add(g, new Runnable() {
                @Override public void run() {
                    store.moveItem(it, store.firstSection(g));
                    store.save();
                    rebuildGrid(null);
                    focusFirstTile();
                }
            });
        }
        m.show();
    }

    private void showIconMenu(final Item it) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Icon").rebuild(new Runnable() {
            @Override public void run() { showIconMenu(it); }
        });
        final String[] shapeNames = {"section default", "square", "circle"};
        m.add("Shape: " + shapeNames[it.shape], new Runnable() {
            @Override public void run() {
                Dialogs.Menu sm = new Dialogs.Menu(MainActivity.this, "Shape");
                for (int i = 0; i < shapeNames.length; i++) {
                    final int idx = i;
                    sm.add(shapeNames[i] + (idx == it.shape ? "  ✓" : ""), new Runnable() {
                        @Override public void run() {
                            it.shape = idx;
                            store.save();
                            rebuildGrid(it.key);
                        }
                    });
                }
                sm.show();
            }
        });
        m.add("Icon size: " + it.iconScale + "%…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu zm = new Dialogs.Menu(MainActivity.this, "Icon size");
                for (final int pct : new int[]{25, 50, 75, 100, 125, 150, 175, 200}) {
                    zm.add(pct + "%" + (pct == it.iconScale ? "  ✓" : ""), new Runnable() {
                        @Override public void run() {
                            it.iconScale = pct;
                            store.save();
                            rebuildGrid(it.key);
                        }
                    });
                }
                zm.show();
            }
        });
        m.sep();
        if (it.type == Item.SHORTCUT) {
            m.add("Shortcut arrow: " + (it.noArrow ? "hidden" : "shown"), new Runnable() {
                @Override public void run() {
                    it.noArrow = !it.noArrow;
                    store.save();
                    rebuildGrid(it.key);
                }
            });
            m.sep();
        }
        m.add("Style (banner / square / round)…", new Runnable() {
            @Override public void run() { iconStyle(it); }
        });
        m.sep();
        m.add("Image from file path…", new Runnable() {
            @Override public void run() { askIconPath(it); }
        });
        m.add("Browse for image…", new Runnable() {
            @Override public void run() {
                pendingIconKey = it.key;
                startActivityForResult(new Intent(MainActivity.this, FileBrowserActivity.class)
                        .putExtra(FileBrowserActivity.EXTRA_MIME, "image/"), REQ_EXPLORER_ICON);
            }
        });
        m.add("Emoji…", new Runnable() {
            @Override public void run() {
                Dialogs.emojiPicker(MainActivity.this, new Dialogs.TextCb() {
                    @Override public void on(String s) {
                        s = s.trim();
                        if (s.isEmpty()) return;
                        if (s.length() > 12) s = s.substring(0, 12);
                        applyText(it, s);
                    }
                });
            }
        });
        m.add("Icon from another app…", new Runnable() {
            @Override public void run() { pickAppIcon(it, false); }
        });
        if (it.type == Item.BUILTIN) {
            m.add("Icon colour…", new Runnable() {
                @Override public void run() {
                    Dialogs.colors(MainActivity.this, "Icon colour", it.tint, new Dialogs.ColorCb() {
                        @Override public void on(int color) {
                            int c = (color == 0 || color == Dialogs.TRANSPARENT_TILE) ? 0 : color;
                            it.tint = c;
                            store.save();
                            rebuildGrid(it.key);
                        }
                    });
                }
            });
        }
        if (it.iconText != null || it.iconBuiltin != null) {
            m.add("Text colour…", new Runnable() {
                @Override public void run() {
                    Dialogs.colors(MainActivity.this, "Text colour", it.iconTextColor, new Dialogs.ColorCb() {
                        @Override public void on(int color) {
                            it.iconTextColor = (color == 0 || color == Dialogs.TRANSPARENT_TILE) ? 0xFFFFFFFF : color;
                            store.save();
                            Apps.clearCache();
                            rebuildGrid(it.key);
                        }
                    });
                }
            });
        }
        if (it.customIcon != null || it.iconText != null) {
            m.sep();
            m.add("Use the original icon", new Runnable() {
                @Override public void run() {
                    Apps.deleteCustomIcon(MainActivity.this, it);
                    store.save();
                    rebuildGrid(it.key);
                }
            });
        }
        m.show();
    }

    private void applyText(Item it, String text) {
        Apps.deleteCustomIcon(this, it);
        if (text.startsWith("bi:")) {
            it.iconBuiltin = text.substring(3);
        } else {
            it.iconText = text;
        }
        store.save();
        Apps.clearCache();
        rebuildGrid(it.key);
    }

    private void applyCustomIcon(Item it, Bitmap bmp, boolean banner) {
        String name = Apps.writeCustomIcon(this, it, bmp);
        if (name == null) {
            Dialogs.toast(this, "Couldn't save that icon");
            return;
        }
        Apps.deleteCustomIcon(this, it); // drops the previous custom file
        it.customIcon = name;
        it.customBanner = banner;
        store.save();
        Apps.clearCache();
        rebuildGrid(it.key);
    }

    private void pickAppIcon(final Item target, final boolean banner) {
        List<Item> apps = new ArrayList<>();
        for (Item i : store.items) if (i.type == Item.APP) apps.add(i);
        Collections.sort(apps, new java.util.Comparator<Item>() {
            @Override public int compare(Item a, Item b) {
                return a.displayLabel().compareToIgnoreCase(b.displayLabel());
            }
        });
        Dialogs.Menu m = new Dialogs.Menu(this, banner ? "Use banner from…" : "Use icon from…");
        for (final Item a : apps) {
            m.addIcon(a.displayLabel(), Apps.rawDrawable(this, a, false), new Runnable() {
                @Override public void run() {
                    Drawable d = Apps.rawDrawable(MainActivity.this, a, banner);
                    if (d == null) {
                        Dialogs.toast(MainActivity.this, banner ? "That app has no banner" : "Couldn't read that icon");
                        return;
                    }
                    applyCustomIcon(target, banner ? Apps.toBitmap(d, 320, 180) : Apps.toBitmap(d, 256, 256), banner);
                }
            });
        }
        m.show();
    }

    private void askIconPath(final Item it) {
        Dialogs.input(this, "Icon image path", "/sdcard/", new Dialogs.TextCb() {
            @Override public void on(String s) {
                s = s.trim();
                if (s.isEmpty()) return;
                if (Build.VERSION.SDK_INT >= 23
                        && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                    pendingIconPath = s;
                    pendingIconKey = it.key;
                    requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE_ICON);
                    return;
                }
                importIconPath(it.key, s);
            }
        });
    }

    private void importIconPath(String key, String path) {
        final File f = new File(path);
        importIcon(key, new Source() {
            @Override public InputStream open() throws IOException {
                return new FileInputStream(f);
            }
        });
    }

    /** Reads an image (file or document), shrinks it, and uses it as the tile's icon (16:9-ish images become banners). */
    private void importIcon(final String key, final Source src) {
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap bmp = null;
                String err = null;
                try {
                    InputStream in = src.open();
                    if (in == null) throw new IOException("couldn't open the file");
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    try {
                        byte[] buf = new byte[64 * 1024];
                        int n, total = 0;
                        while ((n = in.read(buf)) > 0) {
                            bo.write(buf, 0, n);
                            total += n;
                            if (total > 24 * 1024 * 1024) throw new IOException("file is too large for an icon");
                        }
                    } finally {
                        in.close();
                    }
                    byte[] data = bo.toByteArray();
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    if (o.outWidth <= 0) throw new IOException("not a readable image");
                    int sample = 1;
                    while (o.outWidth / (sample * 2) >= 640 && o.outHeight / (sample * 2) >= 640) sample *= 2;
                    o.inJustDecodeBounds = false;
                    o.inSampleSize = sample;
                    bmp = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    if (bmp == null) throw new IOException("not a readable image");
                    int max = Math.max(bmp.getWidth(), bmp.getHeight());
                    if (max > 640) {
                        float k = 640f / max;
                        bmp = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(bmp.getWidth() * k)),
                                Math.max(1, Math.round(bmp.getHeight() * k)), true);
                    }
                } catch (Exception e) {
                    err = String.valueOf(e.getMessage());
                }
                final Bitmap fb = bmp;
                final String ferr = err;
                main.post(new Runnable() {
                    @Override public void run() {
                        Item it = store.find(key);
                        if (ferr != null || fb == null || it == null) {
                            Dialogs.toast(MainActivity.this, "Couldn't use that image: " + (ferr == null ? "unknown error" : ferr));
                            return;
                        }
                        applyCustomIcon(it, fb, fb.getWidth() >= fb.getHeight() * 3 / 2);
                    }
                });
            }
        }).start();
    }

    private void iconStyle(final Item it) {
        final String[] names = {"Auto (banner if the app has one)", "Banner", "Square icon", "Round icon (manifest roundIcon)"};
        Dialogs.Menu m = new Dialogs.Menu(this, "Icon style");
        for (int i = 0; i < names.length; i++) {
            final int mode = i;
            m.add(names[i], new Runnable() {
                @Override public void run() {
                    it.iconMode = mode;
                    store.save();
                    rebuildGrid(it.key);
                }
            });
        }
        m.show();
    }

    // ------------------------------------------------------------------ shortcuts

    /** Apps that offer to create shortcuts (ACTION_CREATE_SHORTCUT): pick one, it returns a shortcut we add as a tile. */
    /** Add a shortcut: the launcher's own file browser, the apps that offer shortcuts, and an installed app's shortcuts. */
    private void pickShortcutCreator() {
        final PackageManager pm = getPackageManager();
        Dialogs.Menu m = new Dialogs.Menu(this, "Add shortcut");
        m.add("File browser (folder shortcut)…", new Runnable() {
            @Override public void run() {
                startActivityForResult(new Intent(MainActivity.this, FileBrowserActivity.class)
                        .putExtra(FileBrowserActivity.EXTRA_FOLDER_MODE, true), REQ_EXPLORER_SC);
            }
        });
        m.add("Shortcuts from an installed app…", new Runnable() {
            @Override public void run() { pickAppForShortcuts(); }
        });
        List<ResolveInfo> l = pm.queryIntentActivities(new Intent(Intent.ACTION_CREATE_SHORTCUT), 0);
        if (!l.isEmpty()) m.sep();
        for (ResolveInfo ri : l) {
            final ComponentName cn = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
            m.addIcon(String.valueOf(ri.loadLabel(pm)), ri.loadIcon(pm), new Runnable() {
                @Override public void run() {
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(cn), REQ_CREATE_SC);
                    } catch (Exception e) {
                        Dialogs.toast(MainActivity.this, "Couldn't open that app: " + e.getMessage());
                    }
                }
            });
        }
        m.show();
    }

    private void showShortcutsMenu(final Item it) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Shortcuts: " + it.displayLabel());
        m.add("Make a tile for a screen in this app…", new Runnable() {
            @Override public void run() { pickActivityShortcut(it); }
        });
        m.add("The app's own shortcuts…", new Runnable() {
            @Override public void run() { showAppShortcuts(it); }
        });
        m.sep();
        m.add("What are these?", new Runnable() {
            @Override public void run() {
                showInfo("Shortcuts", "Make a tile for a screen: adds a new tile that opens one specific screen of this app "
                        + "directly (for example a page inside Settings). Screens the app doesn't export need Shizuku.\n\n"
                        + "The app's own shortcuts: the quick actions an app publishes itself (like \"New tab\"). "
                        + "Only the default home app can read them, and most TV apps publish none.");
            }
        });
        m.show();
    }

    private void pickActivityShortcut(final Item app) {
        final PackageManager pm = getPackageManager();
        ActivityInfo[] acts;
        try {
            acts = pm.getPackageInfo(app.pkg, PackageManager.GET_ACTIVITIES).activities;
        } catch (Exception e) {
            Dialogs.toast(this, "Couldn't read this app's screens");
            return;
        }
        if (acts == null || acts.length == 0) {
            Dialogs.toast(this, "This app lists no screens");
            return;
        }
        List<ActivityInfo> list = new ArrayList<>(Arrays.asList(acts));
        Collections.sort(list, new java.util.Comparator<ActivityInfo>() {
            @Override public int compare(ActivityInfo a, ActivityInfo b) {
                if (a.exported != b.exported) return a.exported ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        Dialogs.Menu m = new Dialogs.Menu(this, "Make a tile for…");
        for (final ActivityInfo ai : list) {
            String label = String.valueOf(ai.loadLabel(pm));
            String simple = ai.name.substring(ai.name.lastIndexOf('.') + 1);
            String text = (label.isEmpty() || label.equals(app.displayLabel()) ? simple : label + " — " + simple)
                    + (ai.exported ? "" : "  (needs Shizuku)");
            m.addIcon(text, ai.loadIcon(pm), new Runnable() {
                @Override public void run() { createActivityShortcut(app, ai); }
            });
        }
        m.show();
    }

    private void createActivityShortcut(Item app, ActivityInfo ai) {
        PackageManager pm = getPackageManager();
        String label = String.valueOf(ai.loadLabel(pm));
        String simple = ai.name.substring(ai.name.lastIndexOf('.') + 1);
        String name = label.isEmpty() || label.equals(app.displayLabel()) ? app.displayLabel() + " · " + simple : label;
        Intent i = new Intent().setComponent(new ComponentName(ai.packageName, ai.name));
        Section into = pendingInto != null ? pendingInto : store.section(app.section);
        pendingInto = null;
        boolean ok = Apps.addLegacyShortcut(this, store, i, name, ai.loadIcon(pm), into);
        Dialogs.toast(this, ok ? "Added \"" + name + "\" to " + into.group : "That tile already exists");
        if (ok) refreshAll(focusedKey());
    }

    private void showAppShortcuts(final Item it) {
        if (Build.VERSION.SDK_INT < 25) {
            Dialogs.toast(this, "App shortcuts need Android 7.1+");
            return;
        }
        LauncherApps la = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
        try {
            if (!la.hasShortcutHostPermission()) {
                Dialogs.toast(this, "Set this launcher as the default home app to read app shortcuts");
                return;
            }
            LauncherApps.ShortcutQuery q = new LauncherApps.ShortcutQuery();
            q.setPackage(it.pkg);
            q.setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                    | LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                    | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
            final List<ShortcutInfo> list = la.getShortcuts(q, Process.myUserHandle());
            if (list == null || list.isEmpty()) {
                Dialogs.toast(this, "This app has no shortcuts");
                return;
            }
            Dialogs.Menu m = new Dialogs.Menu(this, "Add shortcut as tile");
            for (final ShortcutInfo si : list) {
                CharSequence l = si.getShortLabel();
                m.add(l != null ? l.toString() : si.getId(), new Runnable() {
                    @Override public void run() {
                        Section into = pendingInto != null ? pendingInto : store.section(it.section);
                        pendingInto = null;
                        boolean ok = Apps.addShortcut(MainActivity.this, store, si, into);
                        Dialogs.toast(MainActivity.this, ok ? "Added to " + into.group : "Already added");
                        if (ok) refreshAll(focusedKey());
                    }
                });
            }
            m.show();
        } catch (Exception e) {
            Dialogs.toast(this, "Couldn't read shortcuts: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ Shizuku

    private boolean shizukuReady() {
        String msg = ShizukuHelper.prepare();
        if (msg != null) Dialogs.toast(this, msg);
        return msg == null;
    }

    private void shell(String cmd, final String doneMsg) {
        ShizukuHelper.exec(cmd, new ShizukuHelper.Result() {
            @Override public void done(String out) {
                out = out == null ? "" : out.trim();
                if (out.length() > 200) out = out.substring(0, 200) + "…";
                Dialogs.toast(MainActivity.this, out.isEmpty() ? doneMsg : out);
            }
        });
    }

    private void shizukuMenu(final Item it) {
        final String pkg = it.pkg;
        if (!ShizukuHelper.safePkg(pkg)) return;
        Dialogs.Menu m = new Dialogs.Menu(this, "Shizuku: " + it.displayLabel());
        m.add("Force stop", new Runnable() {
            @Override public void run() {
                if (shizukuReady()) shell("am force-stop " + pkg, "Stopped");
            }
        });
        m.add("Clear cache", new Runnable() {
            @Override public void run() {
                if (shizukuReady()) shell("pm clear --cache-only " + pkg, "Cache cleared");
            }
        });
        m.add("Clear data…", new Runnable() {
            @Override public void run() {
                Dialogs.confirm(MainActivity.this, "Clear data", "Erase ALL data for " + it.displayLabel() + "?",
                        new Runnable() {
                            @Override public void run() {
                                if (shizukuReady()) shell("pm clear " + pkg, "Data cleared");
                            }
                        });
            }
        });
        m.add("Permissions…", new Runnable() {
            @Override public void run() { permissions(pkg); }
        });
        m.show();
    }

    private void permissions(final String pkg) {
        final List<String> perms = new ArrayList<>();
        final List<Boolean> granted = new ArrayList<>();
        try {
            PackageManager pm = getPackageManager();
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            if (pi.requestedPermissions != null) {
                for (int i = 0; i < pi.requestedPermissions.length; i++) {
                    try {
                        PermissionInfo info = pm.getPermissionInfo(pi.requestedPermissions[i], 0);
                        if ((info.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE) != PermissionInfo.PROTECTION_DANGEROUS) continue;
                    } catch (PackageManager.NameNotFoundException e) {
                        continue;
                    }
                    perms.add(pi.requestedPermissions[i]);
                    granted.add((pi.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0);
                }
            }
        } catch (Exception e) {
            Dialogs.toast(this, "Couldn't read permissions");
            return;
        }
        if (perms.isEmpty()) {
            Dialogs.toast(this, "This app requests no runtime permissions");
            return;
        }
        final String[] names = new String[perms.size()];
        final boolean[] checked = new boolean[perms.size()];
        final boolean[] original = new boolean[perms.size()];
        for (int i = 0; i < names.length; i++) {
            String p = perms.get(i);
            names[i] = p.substring(p.lastIndexOf('.') + 1);
            checked[i] = original[i] = granted.get(i);
        }
        Dialogs.builder(this).setTitle("Permissions")
                .setMultiChoiceItems(names, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    @Override public void onClick(DialogInterface d, int which, boolean isChecked) {
                        checked[which] = isChecked;
                    }
                })
                .setPositiveButton("Apply", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (!shizukuReady()) return;
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < names.length; i++) {
                            if (checked[i] == original[i]) continue;
                            sb.append("pm ").append(checked[i] ? "grant " : "revoke ")
                                    .append(pkg).append(' ').append(perms.get(i)).append("; ");
                        }
                        if (sb.length() > 0) shell(sb.toString(), "Permissions updated");
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ------------------------------------------------------------------ groups & sections

    private void newGroup() {
        Dialogs.input(this, "New group", "", new Dialogs.TextCb() {
            @Override public void on(String s) {
                if (!store.addGroup(s)) {
                    Dialogs.toast(MainActivity.this, "Pick a unique, non-empty name");
                    return;
                }
                store.save();
                selectGroup(s.trim());
            }
        });
    }

    private void newSection(final String group) {
        Dialogs.input(this, "New section", "", new Dialogs.TextCb() {
            @Override public void on(String s) {
                Section sec = store.addSection(group, s);
                store.save();
                if (!group.equals(currentGroup)) currentGroup = group;
                refreshAll("sec:" + sec.id);
            }
        });
    }

    private void showGroupMenu(final String g) {
        Dialogs.Menu m = new Dialogs.Menu(this, g);
        m.add("Launcher settings…", new Runnable() {
            @Override public void run() { showLauncherMenu(); }
        });
        m.sep();
        m.add("Sections…", new Runnable() {
            @Override public void run() {
                selectGroup(g);
                showSectionsList(g);
            }
        });
        m.add("New section", new Runnable() {
            @Override public void run() { newSection(g); }
        });
        {
            m.add("Rename", new Runnable() {
                @Override public void run() {
                    Dialogs.input(MainActivity.this, "Rename group", g, new Dialogs.TextCb() {
                        @Override public void on(String s) {
                            if (!store.renameGroup(g, s)) {
                                Dialogs.toast(MainActivity.this, "Pick a unique, non-empty name");
                                return;
                            }
                            store.save();
                            if (currentGroup.equals(g)) currentGroup = s.trim();
                            refreshAll(null);
                        }
                    });
                }
            });
            m.add("Move left", new Runnable() {
                @Override public void run() {
                    store.shiftGroup(g, -1);
                    store.save();
                    rebuildTabs();
                }
            });
            m.add("Move right", new Runnable() {
                @Override public void run() {
                    store.shiftGroup(g, 1);
                    store.save();
                    rebuildTabs();
                }
            });
            m.add("Delete group", new Runnable() {
                @Override public void run() {
                    if (store.groups.size() <= 1) {
                        Dialogs.toast(MainActivity.this, "Keep at least one tab. Add another before deleting this one.");
                        return;
                    }
                    String dest = store.groups.get(0).equals(g) ? store.groups.get(1) : store.groups.get(0);
                    Dialogs.confirm(MainActivity.this, "Delete group",
                            "Tiles in \"" + g + "\" move to \"" + dest + "\".", new Runnable() {
                                @Override public void run() {
                                    for (int id : store.removeGroup(g)) {
                                        releaseWidget(id);
                                    }
                                    store.save();
                                    currentGroup = store.groups.get(0);
                                    openFolder = null;
                                    refreshAll(null);
                                }
                            });
                }
            });
        }
        m.show();
    }

    private void showSectionsList(String group) {
        Dialogs.Menu sm = new Dialogs.Menu(this, "Sections in " + group);
        for (final Section s : store.sectionsIn(group)) {
            sm.add((s.name.isEmpty() ? "Main" : s.name) + (s.widgets.isEmpty() ? "" : "  (" + s.widgets.size() + " widgets)"),
                    new Runnable() {
                        @Override public void run() { showSectionMenu(s); }
                    });
        }
        sm.add("Status bar", new Runnable() {
            @Override public void run() { showSectionMenu(store.statusSection()); }
        });
        sm.show();
    }

    private void showSectionMenu(final Section s) {
        final boolean status = Store.STATUS.equals(s.id);
        Dialogs.Menu m = new Dialogs.Menu(this, s.name.isEmpty() ? "Section" : s.name).rebuild(new Runnable() {
            @Override public void run() { showSectionMenu(s); }
        });
        if (!status) {
            m.add("Rename", new Runnable() {
                @Override public void run() {
                    Dialogs.input(MainActivity.this, "Rename section", s.name, new Dialogs.TextCb() {
                        @Override public void on(String n) {
                            s.name = n.trim();
                            store.save();
                            rebuildGrid("sec:" + s.id);
                        }
                    });
                }
            });
            m.add("Section title: " + (s.showTitle ? "shown" : "hidden"), new Runnable() {
                @Override public void run() {
                    s.showTitle = !s.showTitle;
                    s.titleSet = true;
                    store.save();
                    rebuildGrid(null);
                    focusFirstTile();
                }
            });
            m.add("App titles: " + (s.showLabels ? "shown" : "hidden"), new Runnable() {
                @Override public void run() {
                    s.showLabels = !s.showLabels;
                    store.save();
                    rebuildGrid(null);
                    focusFirstTile();
                }
            });
        }
        m.add("Appearance…", new Runnable() {
            @Override public void run() { showSectionAppearance(s); }
        });
        m.sep();
        m.add("Add spacer", new Runnable() {
            @Override public void run() {
                Item sp = store.addSpacer(s);
                store.save();
                rebuildGrid(sp.key);
            }
        });
        m.add("Add widget", new Runnable() {
            @Override public void run() { addWidget(s); }
        });
        m.add("New folder", new Runnable() {
            @Override public void run() { newFolder(s); }
        });
        m.add("Add shortcut from an app…", new Runnable() {
            @Override public void run() {
                pendingInto = s;
                pickShortcutCreator();
            }
        });
        m.add("Group settings…", new Runnable() {
            @Override public void run() { showGroupMenu(status ? currentGroup : s.group); }
        });
        if (!status) {
            m.sep();
            m.add("Move up", new Runnable() {
                @Override public void run() {
                    store.shiftSection(s, -1);
                    store.save();
                    rebuildGrid("sec:" + s.id);
                }
            });
            m.add("Move down", new Runnable() {
                @Override public void run() {
                    store.shiftSection(s, 1);
                    store.save();
                    rebuildGrid("sec:" + s.id);
                }
            });
            if (store.sectionsIn(s.group).size() <= 1) {
                m.add("Delete section (a tab keeps at least one)", new Runnable() {
                    @Override public void run() {
                        Dialogs.toast(MainActivity.this, "Add another section first, or delete the whole tab from its long-press menu");
                    }
                });
            } else {
                m.addClose("Delete section", new Runnable() {
                    @Override public void run() {
                        Dialogs.confirm(MainActivity.this, "Delete section", "Its tiles move to another section in this group.", new Runnable() {
                            @Override public void run() {
                                for (int id : store.removeSection(s)) releaseWidget(id);
                                store.save();
                                refreshAll(null);
                            }
                        });
                    }
                });
            }
        }
        m.show();
    }

    /** A section's look: tiles per row, shape, corner radius, tile colour, alignment. */
    private void showSectionAppearance(final Section s) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Appearance").rebuild(new Runnable() {
            @Override public void run() { showSectionAppearance(s); }
        });
        m.add("Tiles per row (" + s.cols + ")…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu cm = new Dialogs.Menu(MainActivity.this, "Tiles per row");
                for (int n0 = 1; n0 <= 20; n0++) {
                    final int n = n0;
                    cm.add(n + (n == s.cols ? "  ✓" : ""), new Runnable() {
                        @Override public void run() {
                            s.cols = n;
                            store.save();
                            rebuildGrid("sec:" + s.id);
                        }
                    });
                }
                cm.show();
            }
        });
        m.add("Tile shape: " + (s.round ? "circle" : "square"), new Runnable() {
            @Override public void run() {
                s.round = !s.round;
                store.save();
                rebuildGrid("sec:" + s.id);
            }
        });
        m.add("Corner radius: " + (s.radius < 0 ? "default" : s.radius + " dp") + "…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu rm = new Dialogs.Menu(MainActivity.this, "Corner radius");
                for (final int r : new int[]{-1, 0, 4, 8, 10, 14, 20, 28}) {
                    rm.add((r < 0 ? "default" : r + " dp") + (r == s.radius ? "  ✓" : ""), new Runnable() {
                        @Override public void run() {
                            s.radius = r;
                            store.save();
                            rebuildGrid("sec:" + s.id);
                        }
                    });
                }
                rm.show();
            }
        });
        m.add("Tile colour: " + (s.cardColor == 0 ? "Auto" : "set") + "…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Tile colour (section)", s.cardColor, new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        s.cardColor = color;
                        store.save();
                        rebuildGrid("sec:" + s.id);
                    }
                });
            }
        });
        m.add("Section background: " + (s.bgColor == 0 ? "none" : "colour") + "…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Section background", s.bgColor, new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        s.bgColor = (color == 0 || color == Dialogs.TRANSPARENT_TILE) ? 0 : color;
                        store.save();
                        rebuildGrid("sec:" + s.id);
                    }
                });
            }
        });
        final String[] alignNames = {"Left", "Centre", "Right"};
        m.add("Alignment: " + alignNames[s.align] + "…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu am = new Dialogs.Menu(MainActivity.this, "Alignment");
                for (int i = 0; i < alignNames.length; i++) {
                    final int idx = i;
                    am.add(alignNames[i] + (idx == s.align ? "  ✓" : ""), new Runnable() {
                        @Override public void run() {
                            s.align = idx;
                            store.save();
                            rebuildGrid("sec:" + s.id);
                        }
                    });
                }
                am.show();
            }
        });
        m.show();
    }

    private interface SectionCb { void on(Section s); }

    /** Runs cb on the current tab's only section, or asks which one. */
    private void withSection(String title, final SectionCb cb) {
        List<Section> secs = store.sectionsIn(currentGroup);
        if (secs.size() == 1) {
            cb.on(secs.get(0));
            return;
        }
        Dialogs.Menu m = new Dialogs.Menu(this, title);
        for (final Section s : secs) {
            m.add(s.name.isEmpty() ? "Main" : s.name, new Runnable() {
                @Override public void run() { cb.on(s); }
            });
        }
        m.show();
    }

    // ------------------------------------------------------------------ launcher menu

    private void pickAppForShortcuts() {
        List<Item> apps = new ArrayList<>();
        for (Item i : store.items) if (i.type == Item.APP) apps.add(i);
        Collections.sort(apps, new java.util.Comparator<Item>() {
            @Override public int compare(Item a, Item b) {
                return a.displayLabel().compareToIgnoreCase(b.displayLabel());
            }
        });
        Dialogs.Menu m = new Dialogs.Menu(this, "Shortcuts for…");
        for (final Item a : apps) {
            m.addIcon(a.displayLabel(), Apps.rawDrawable(this, a, false), new Runnable() {
                @Override public void run() { showShortcutsMenu(a); }
            });
        }
        m.show();
    }

    /** Applies a look change without closing the menu: the palette and background update, tiles and tabs rebuild. */
    private void applyLook() {
        Theme.apply(store);
        background.apply(store);
        if (flyout.showing("Background")) showBackgroundMenu();
        refreshAll(focusedKey());
    }

    /** Other apps can open the launcher's menus: LAUNCHER_SETTINGS, NOTIFICATIONS, SYSTEM_SETTINGS. */
    private void handleIntent(Intent i) {
        if (i == null || i.getAction() == null) return;
        String a = i.getAction();
        if (ACTION_LAUNCHER_SETTINGS.equals(a)) {
            showLauncherMenu();
        } else if (ACTION_NOTIFICATIONS.equals(a)) {
            if (!panel.isShown()) togglePanel();
        } else if (ACTION_SYSTEM_SETTINGS.equals(a)) {
            HeaderView.openSettings(this);
        }
    }

    private void showLauncherMenu() {
        Dialogs.Menu m = new Dialogs.Menu(this, "Launcher");
        m.add("System settings…", new Runnable() {
            @Override public void run() { HeaderView.openSettings(MainActivity.this); }
        });
        m.add("New group", new Runnable() {
            @Override public void run() { newGroup(); }
        });
        m.add("New section", new Runnable() {
            @Override public void run() { newSection(currentGroup); }
        });
        m.sep();
        m.sep();
        m.add("Appearance…", new Runnable() {
            @Override public void run() { showAppearanceMenu(); }
        });
        m.add("Permissions & Shizuku…", new Runnable() {
            @Override public void run() { showPermissionsMenu(); }
        });
        m.show();
    }

    /** Everything about how the launcher looks. */
    private void showAppearanceMenu() {
        Dialogs.Menu m = new Dialogs.Menu(this, "Appearance").rebuild(new Runnable() { @Override public void run() { showAppearanceMenu(); } });
        m.add("Background…", new Runnable() {
            @Override public void run() { showBackgroundMenu(); }
        });
        m.add(store.showHidden ? "Hide hidden tiles" : "Show hidden tiles", new Runnable() {
            @Override public void run() {
                store.showHidden = !store.showHidden;
                store.save();
                rebuildGrid(null);
                focusFirstTile();
            }
        });
        m.add("Colours…", new Runnable() {
            @Override public void run() { showColoursMenu(); }
        });
        m.add("Tile corner radius (" + store.tileRadius + ")…", new Runnable() {
            @Override public void run() { showRadiusMenu(); }
        });
        m.sep();
        m.add("Header scrolls with content: " + (store.hideHeader ? "on" : "off"), new Runnable() {
            @Override public void run() {
                store.hideHeader = !store.hideHeader;
                store.save();
                recreate();
            }
        });
        m.show();
    }

    private interface ColourSetter { void set(int color); }

    private void colourEntry(Dialogs.Menu m, final String name, final int current, final ColourSetter setter) {
        m.add(name + (current == 0 ? ": Auto" : ""), new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, name + " (Auto = match the background)", current, new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        setter.set((color == 0 || color == Dialogs.TRANSPARENT_TILE) ? 0 : color);
                        store.save();
                        applyLook();
                    }
                });
            }
        });
    }

    /** Every colour the launcher's UI uses; each can follow the background (Auto) or be set by hand. */
    private void showColoursMenu() {
        Dialogs.Menu m = new Dialogs.Menu(this, "Colours").rebuild(new Runnable() { @Override public void run() { showColoursMenu(); } });
        colourEntry(m, "Accent", store.accent, new ColourSetter() {
            @Override public void set(int c) { store.accent = c; }
        });
        colourEntry(m, "Tile highlight", store.highlight, new ColourSetter() {
            @Override public void set(int c) { store.highlight = c; }
        });
        colourEntry(m, "Menu", store.menuColor, new ColourSetter() {
            @Override public void set(int c) { store.menuColor = c; }
        });
        colourEntry(m, "Text", store.textColor, new ColourSetter() {
            @Override public void set(int c) { store.textColor = c; }
        });
        colourEntry(m, "Default tile colour", store.cardColor, new ColourSetter() {
            @Override public void set(int c) { store.cardColor = c; }
        });
        m.show();
    }

    // ------------------------------------------------------------------ notification popups

    private void showPopupsMenu() {
        Dialogs.Menu m = new Dialogs.Menu(this, "Notification popups").rebuild(new Runnable() { @Override public void run() { showPopupsMenu(); } });
        final boolean on = HeadsUp.enabled(this);
        m.add("Popups: " + (on ? "on" : "off"), new Runnable() {
            @Override public void run() {
                HeadsUp.setEnabled(MainActivity.this, !on);
                if (!on && !HeadsUp.canShow(MainActivity.this)) grantOverlay();
                else if (!on && NotifService.instance == null) Dialogs.toast(MainActivity.this, "Popups need notification access (Permissions & Shizuku)");
            }
        });
        m.add("Overlay permission: " + (HeadsUp.canShow(this) ? "on" : "off"), new Runnable() {
            @Override public void run() { grantOverlay(); }
        });
        m.add("Show for " + HeadsUp.seconds(this) + " s…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu dm = new Dialogs.Menu(MainActivity.this, "Show for");
                for (final int secs : new int[]{3, 6, 10, 15}) {
                    dm.add(secs + " seconds" + (secs == HeadsUp.seconds(MainActivity.this) ? "  ✓" : ""), new Runnable() {
                        @Override public void run() { HeadsUp.setSeconds(MainActivity.this, secs); }
                    });
                }
                dm.show();
            }
        });
        m.add("Position: " + HeadsUp.POSITIONS[HeadsUp.position(this)] + "…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu pm = new Dialogs.Menu(MainActivity.this, "Position");
                for (int i = 0; i < HeadsUp.POSITIONS.length; i++) {
                    final int pos = i;
                    pm.add(HeadsUp.POSITIONS[i] + (i == HeadsUp.position(MainActivity.this) ? "  ✓" : ""), new Runnable() {
                        @Override public void run() { HeadsUp.setPosition(MainActivity.this, pos); }
                    });
                }
                pm.show();
            }
        });
        m.sep();
        m.add("Show a test popup", new Runnable() {
            @Override public void run() {
                if (!HeadsUp.canShow(MainActivity.this)) {
                    grantOverlay();
                    return;
                }
                HeadsUp.show(MainActivity.this, getPackageName(), "Heads-up test", "This is how incoming notifications will look.");
            }
        });
        m.show();
    }

    private void grantOverlay() {
        if (HeadsUp.canShow(this)) {
            Dialogs.toast(this, "Overlay permission is already on");
            return;
        }
        if (ShizukuHelper.ready()) {
            shell("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow", "Overlay permission requested");
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            Dialogs.toast(this, "No overlay permission screen on this device. Connect Shizuku and try again.");
        }
    }

    /** Access the launcher needs from the system: notifications, Shizuku, widgets, default home, recents. */
    private void showPermissionsMenu() {
        Dialogs.Menu m = new Dialogs.Menu(this, "Permissions & Shizuku").rebuild(new Runnable() { @Override public void run() { showPermissionsMenu(); } });
        m.add("Shizuku: " + ShizukuHelper.statusText(), new Runnable() {
            @Override public void run() {
                String msg = ShizukuHelper.prepare();
                Dialogs.toast(MainActivity.this, msg == null ? "Shizuku is connected" : msg);
            }
        });
        m.add("Notification access: " + (NotifService.instance != null ? "on" : "off"), new Runnable() {
            @Override public void run() { grantNotificationAccess(); }
        });
        m.add("Widget permission: " + (canBindWidgets() ? "on" : "off"), new Runnable() {
            @Override public void run() {
                if (canBindWidgets()) {
                    showInfo("Widget permission", "Already granted. Widgets can be added.");
                    return;
                }
                grantWidgetBind(new ShizukuHelper.Result() {
                    @Override public void done(String out) {
                        if (canBindWidgets()) showInfo("Widget permission", "Granted. Widgets can be added now.");
                        else showInfo("Widget permission", "Android still refuses to bind widgets. Command output:\n\n" + out);
                    }
                });
            }
        });
        m.add("Notification popups…", new Runnable() {
            @Override public void run() { showPopupsMenu(); }
        });
        m.add("Recents tracking: " + (RecentsService.running ? "on" : "off"), new Runnable() {
            @Override public void run() { enableRecentsTracking(); }
        });
        m.add("Default home: " + (isDefaultHome() ? "on" : "off"), new Runnable() {
            @Override public void run() {
                if (shizukuReady()) {
                    shell("pm set-home-activity " + getPackageName() + "/" + MainActivity.class.getName(),
                            "Requested; press Home to check");
                }
            }
        });
        m.show();
    }

    private boolean isDefaultHome() {
        ResolveInfo ri = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return ri != null && ri.activityInfo != null && getPackageName().equals(ri.activityInfo.packageName);
    }

    /** Turns on the accessibility service behind the recents list (and the app-switch key). */
    private void enableRecentsTracking() {
        if (RecentsService.running) {
            Dialogs.toast(this, "Recents tracking is already on");
            return;
        }
        if (ShizukuHelper.ready()) {
            String comp = getPackageName() + "/" + RecentsService.class.getName();
            String cur = Settings.Secure.getString(getContentResolver(), "enabled_accessibility_services");
            String all = cur == null || cur.isEmpty() ? comp : (cur.contains(comp) ? cur : cur + ":" + comp);
            shell("settings put secure enabled_accessibility_services '" + all + "' && settings put secure accessibility_enabled 1",
                    "Recents tracking enabled");
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception e) {
            Dialogs.toast(this, "No accessibility screen on this device. Connect Shizuku and try again.");
        }
    }

    private void showInfo(String title, String msg) {
        Dialogs.builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show();
    }

    // ------------------------------------------------------------------ look: background, corner radius

    private void showRadiusMenu() {
        Dialogs.Menu m = new Dialogs.Menu(this, "Tile corner radius").rebuild(new Runnable() { @Override public void run() { showRadiusMenu(); } });
        for (final int r : RADIUS_CHOICES) {
            m.add(r + (r == store.tileRadius ? "  ✓" : "") + (r == 0 ? "  (square)" : ""), new Runnable() {
                @Override public void run() {
                    store.tileRadius = r;
                    store.save();
                    rebuildGrid(null);
                    focusFirstTile();
                }
            });
        }
        m.show();
    }

    private interface Source { InputStream open() throws IOException; }

    private void showBackgroundMenu() {
        Dialogs.Menu m = new Dialogs.Menu(this, "Background").rebuild(new Runnable() { @Override public void run() { showBackgroundMenu(); } });
        m.add("Random photo (Unsplash)", new Runnable() {
            @Override public void run() { randomPhoto(); }
        });
        m.sep();
        if (store.bgCredit != null) m.add(store.bgCredit, new Runnable() {
            @Override public void run() { }
        });
        m.add("Solid colour…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Background colour", store.bgType == 1 ? store.bgColor : 0, new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        if (color == 0 || color == Dialogs.TRANSPARENT_TILE) {
                            store.bgType = 0;
                        } else {
                            store.bgType = 1;
                            store.bgColor = color | 0xFF000000;
                        }
                        store.bgSeed = 0;
                        store.save();
                        applyLook();
                    }
                });
            }
        });
        m.add("Image from file path…", new Runnable() {
            @Override public void run() { askBackgroundPath(2); }
        });
        m.add("Video from file path…", new Runnable() {
            @Override public void run() { askBackgroundPath(3); }
        });
        m.add("Browse for image…", new Runnable() {
            @Override public void run() { browseBackground(2); }
        });
        m.add("Browse for video…", new Runnable() {
            @Override public void run() { browseBackground(3); }
        });
        m.sep();
        m.add("Dim image/video (" + store.bgDim + "%)…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu dm = new Dialogs.Menu(MainActivity.this, "Dim");
                for (final int d : new int[]{0, 20, 35, 50, 65, 80}) {
                    dm.add(d + "%" + (d == store.bgDim ? "  ✓" : ""), new Runnable() {
                        @Override public void run() {
                            store.bgDim = d;
                            store.save();
                            applyLook();
                        }
                    });
                }
                dm.show();
            }
        });
        m.add("Reset to default", new Runnable() {
            @Override public void run() {
                deleteBackgroundFile();
                store.bgType = 0;
                store.bgSeed = 0;
                store.save();
                applyLook();
            }
        });
        m.show();
    }

    /** Random photo from Lorem Picsum, which serves Unsplash photos (no API key needed). */
    private String pendingCredit;

    /** Looks up who took the photo behind a Lorem Picsum (Unsplash) URL: "Photo by <author> · <link>". */
    private String fetchCredit(String url) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("/id/(\\d+)/").matcher(url);
        if (!m.find()) return null;
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL("https://picsum.photos/id/" + m.group(1) + "/info").openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            java.io.InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            org.json.JSONObject j = new org.json.JSONObject(bo.toString("UTF-8"));
            return "Photo by " + j.optString("author", "unknown") + " · " + j.optString("url", "unsplash.com");
        } catch (Exception e) {
            return null;
        }
    }

    private void randomPhoto() {
        importBackground(2, new Source() {
            @Override public InputStream open() throws IOException {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL("https://picsum.photos/1920/1080?random=" + System.nanoTime()).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(20000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", "TVLauncher");
                int code = c.getResponseCode();
                if (code != 200) throw new IOException("server returned " + code);
                pendingCredit = fetchCredit(c.getURL().toString());
                return c.getInputStream();
            }
        });
    }

    private void askBackgroundPath(final int type) {
        Dialogs.input(this, type == 2 ? "Image file path" : "Video file path", "/sdcard/", new Dialogs.TextCb() {
            @Override public void on(String s) {
                s = s.trim();
                if (s.isEmpty()) return;
                if (Build.VERSION.SDK_INT >= 23
                        && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                    pendingBgPath = s;
                    pendingBgType = type;
                    requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
                    return;
                }
                importPath(type, s);
            }
        });
    }

    private void importPath(int type, String path) {
        final File f = new File(path);
        importBackground(type, new Source() {
            @Override public InputStream open() throws IOException {
                return new FileInputStream(f);
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req == REQ_STORAGE_ICON && pendingIconPath != null) {
            String path = pendingIconPath;
            pendingIconPath = null;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) importIconPath(pendingIconKey, path);
            else Dialogs.toast(this, "Storage permission denied. Try \"Browse\" instead.");
        } else if (req == REQ_STORAGE && pendingBgPath != null) {
            String path = pendingBgPath;
            pendingBgPath = null;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) importPath(pendingBgType, path);
            else Dialogs.toast(this, "Storage permission denied. Try \"Browse\" instead.");
        } else {
            super.onRequestPermissionsResult(req, perms, results);
        }
    }

    private void browseBackground(int type) {
        pendingBgType = type;
        startActivityForResult(new Intent(this, FileBrowserActivity.class)
                .putExtra(FileBrowserActivity.EXTRA_MIME, type == 2 ? "image/" : "video/"), REQ_EXPLORER_BG);
    }

    private void deleteBackgroundFile() {
        if (store.bgFile != null) new File(getFilesDir(), store.bgFile).delete();
        store.bgFile = null;
    }

    /** Copies the chosen file into app storage (so it survives and needs no storage permission later), then applies it. */
    private void importBackground(final int type, final Source src) {
        Dialogs.toast(this, "Importing…");
        new Thread(new Runnable() {
            @Override public void run() {
                final File dest = new File(getFilesDir(), "bg_" + System.currentTimeMillis() + (type == 2 ? ".img" : ".vid"));
                String err = null;
                try {
                    InputStream in = src.open();
                    if (in == null) throw new IOException("couldn't open the file");
                    OutputStream out = new FileOutputStream(dest);
                    try {
                        byte[] buf = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    } finally {
                        out.close();
                        in.close();
                    }
                    if (type == 2) {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeFile(dest.getAbsolutePath(), o);
                        if (o.outWidth <= 0) throw new IOException("not a readable image");
                    }
                } catch (Exception e) {
                    err = String.valueOf(e.getMessage());
                    dest.delete();
                }
                int[] pal = null; // dominant colour + brightness, for the Auto theme
                if (err == null) {
                    try {
                        if (type == 2) {
                            Bitmap small = Background.decode(dest, 96, 96);
                            if (small != null) pal = Theme.seedOf(small);
                        } else {
                            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                            try {
                                mmr.setDataSource(dest.getAbsolutePath());
                                Bitmap frame = mmr.getFrameAtTime(1000000);
                                if (frame != null) pal = Theme.seedOf(frame);
                            } finally {
                                mmr.release();
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                final int[] fpal = pal;
                final String ferr = err;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (ferr != null) {
                            Dialogs.toast(MainActivity.this, "Couldn't use that file: " + ferr);
                            return;
                        }
                        deleteBackgroundFile();
                        store.bgType = type;
                        store.bgFile = dest.getName();
                        store.bgSeed = fpal != null ? fpal[0] : 0;
                        store.bgLuma = fpal != null ? fpal[1] : 0;
                        store.bgCredit = pendingCredit;
                        pendingCredit = null;
                        store.save();
                        applyLook();
                    }
                });
            }
        }).start();
    }

    // ------------------------------------------------------------------ notification centre

    private void togglePanel() {
        if (panel.isShown()) {
            closePanel();
        } else {
            panel.setVisibility(View.VISIBLE);
            updateBlock();
            panel.refresh();
            panel.focusFirst();
        }
    }

    private void closePanel() {
        panel.setVisibility(View.GONE);
        updateBlock();
        header.notifButton().requestFocus();
    }

    private void grantNotificationAccess() {
        if (NotifService.accessEnabled(this)) {
            Dialogs.toast(this, "Notification access is already on");
            return;
        }
        final String comp = getPackageName() + "/" + NotifService.class.getName();
        if (ShizukuHelper.ready()) {
            shell("cmd notification allow_listener " + comp, "Notification access requested");
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (Exception e) {
            String msg = ShizukuHelper.prepare();
            Dialogs.toast(this, "No access screen on this device. Connect Shizuku and retry, or run: adb shell cmd notification allow_listener "
                    + comp + (msg != null ? "\n" + msg : ""));
        }
    }

    // ------------------------------------------------------------------ widgets

    private float density() {
        return getResources().getDisplayMetrics().density;
    }

    private Section sectionOfWidget(int id) {
        for (Section s : store.sections) if (s.widgets.contains(id)) return s;
        return null;
    }

    /** Widget call-to-action: open the app that owns the widget. */
    private void openWidgetApp(AppWidgetProviderInfo info) {
        openPackage(info.provider.getPackageName());
    }

    private void openPackage(String pkg) {
        PackageManager pm = getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) {
            Dialogs.toast(this, "This widget's app has no launchable screen");
            return;
        }
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Dialogs.toast(this, "Couldn't open the widget's app");
        }
    }

    private void showWidgetMenu(final Section s, final int id) {
        final AppWidgetProviderInfo info = id < 0 || awm == null ? null : awm.getAppWidgetInfo(id);
        final LiveTiles.Info li = id < 0 ? liveInfoFor(id) : null;
        String label = li != null ? li.label : info == null ? "Widget" : String.valueOf(info.loadLabel(getPackageManager()));
        Dialogs.Menu m = new Dialogs.Menu(this, label);
        if (li != null) {
            m.add("Open app", new Runnable() {
                @Override public void run() { openPackage(li.pkg); }
            });
            m.add("App info", new Runnable() {
                @Override public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + li.pkg)));
                    } catch (Exception e) {
                        Dialogs.toast(MainActivity.this, "App info isn't available on this device");
                    }
                }
            });
            m.add("Revoke permission", new Runnable() {
                @Override public void run() {
                    LiveTiles.revoke(MainActivity.this, li.pkg);
                    rebuildGrid("wid:" + id);
                }
            });
        }
        if (info != null) {
            m.add("Open app", new Runnable() {
                @Override public void run() { openWidgetApp(info); }
            });
            m.add("App info", new Runnable() {
                @Override public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + info.provider.getPackageName())));
                    } catch (Exception e) {
                        Dialogs.toast(MainActivity.this, "App info isn't available on this device");
                    }
                }
            });
        }
        m.sep();
        m.add("Resize & scale…", new Runnable() {
            @Override public void run() { showWidgetSizer(s, id); }
        });
        m.add("Shape: " + shapeLabel(s.widgetShape.containsKey(id) ? s.widgetShape.get(id) : 0), new Runnable() {
            @Override public void run() { showWidgetShape(s, id); }
        });
        m.add("Background colour…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Widget background", s.widgetBg.containsKey(id) ? s.widgetBg.get(id) : 0, new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        if (color == 0 || color == Dialogs.TRANSPARENT_TILE) s.widgetBg.remove(id);
                        else s.widgetBg.put(id, color);
                        store.save();
                        rebuildGrid("wid:" + id);
                    }
                });
            }
        });
        m.add("Move (reorder)", new Runnable() {
            @Override public void run() { startWidgetMove(id); }
        });
        if (store.sections.size() > 1) {
            m.add("Move to section…", new Runnable() {
                @Override public void run() { moveWidgetToSection(s, id); }
            });
        }
        m.add("Section settings…", new Runnable() {
            @Override public void run() { showSectionMenu(s); }
        });
        m.add("Launcher settings…", new Runnable() {
            @Override public void run() { showLauncherMenu(); }
        });
        m.sep();
        m.add("Remove widget", new Runnable() {
            @Override public void run() { removeWidget(s, id); }
        });
        m.show();
    }

    private String shapeLabel(int shape) {
        return shape == 1 ? "square" : shape == 2 ? "circle" : "section default";
    }

    private void showWidgetShape(final Section s, final int id) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Widget shape");
        for (final int shape : new int[]{0, 1, 2}) {
            int cur = s.widgetShape.containsKey(id) ? s.widgetShape.get(id) : 0;
            m.add(shapeLabel(shape) + (shape == cur ? "  ✓" : ""), new Runnable() {
                @Override public void run() {
                    if (shape == 0) s.widgetShape.remove(id);
                    else s.widgetShape.put(id, shape);
                    store.save();
                    rebuildGrid("wid:" + id);
                }
            });
        }
        m.show();
    }

    // -- resize & scale: Width / Height / Scale steppers, applied live behind the flyout

    private int effectiveScalePct(Section s, int id, AppWidgetProviderInfo info) {
        if (id < 0 || info == null) return 100;
        int[] m = cellMetrics(s), sp = widgetSpan(s, id, info);
        int tm = UI.dp(this, 4);
        return Math.round(widgetScaleFor(s, id, info, sp[0] * m[0] - 4 * tm, (sp[1] - 1) * m[1] + m[3]) * 100);
    }

    private void stepSpan(Section s, int id, AppWidgetProviderInfo info, int dc, int dr) {
        int[] sp = widgetSpan(s, id, info);
        int rmax = Store.STATUS.equals(s.id) ? 99 : 6;
        s.widgetSize.put(id, new int[]{0, Math.max(1, Math.min(s.cols, sp[0] + dc)), Math.max(1, Math.min(rmax, sp[1] + dr))});
        store.save();
        rebuildGrid(null);
    }

    private void stepScale(Section s, int id, AppWidgetProviderInfo info, int dir) {
        Integer manual = s.widgetScale.get(id);
        int cur = manual != null && manual > 0 ? manual : effectiveScalePct(s, id, info);
        int next = dir > 0 ? Math.min(200, cur + 5) : Math.max(50, cur - 5);
        s.widgetScale.put(id, next);
        store.save();
        rebuildGrid(null);
    }

    private LinearLayout stepRow(String label, TextView value, View.OnClickListener minus, View.OnClickListener plus) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(UI.TEXT);
        l.setTextSize(15);
        r.addView(l, new LinearLayout.LayoutParams(UI.dp(this, 74), -2));
        value.setTextColor(UI.DIM);
        value.setTextSize(14);
        r.addView(value, new LinearLayout.LayoutParams(UI.dp(this, 96), -2));
        TextView mi = UI.chip(this, "−");
        mi.setOnClickListener(minus);
        TextView pl = UI.chip(this, "+");
        pl.setOnClickListener(plus);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        cp.rightMargin = UI.dp(this, 8);
        r.addView(mi, cp);
        r.addView(pl, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.bottomMargin = UI.dp(this, 8);
        r.setLayoutParams(rp);
        return r;
    }

    private void showWidgetSizer(final Section s, final int id) {
        final AppWidgetProviderInfo info = id < 0 || awm == null ? null : awm.getAppWidgetInfo(id);
        if (id >= 0 && info == null) return;
        final TextView vw = new TextView(this), vh = new TextView(this), vs = new TextView(this);
        final Runnable refresh = new Runnable() {
            @Override public void run() {
                int[] sp = widgetSpan(s, id, info);
                vw.setText(sp[0] + (sp[0] == 1 ? " col" : " cols"));
                vh.setText(sp[1] + (sp[1] == 1 ? " row" : " rows"));
                Integer pct = s.widgetScale.get(id);
                vs.setText(pct != null && pct > 0 ? pct + "%" : "auto " + effectiveScalePct(s, id, info) + "%");
            }
        };
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(stepRow("Width", vw, new View.OnClickListener() {
            @Override public void onClick(View v) { stepSpan(s, id, info, -1, 0); refresh.run(); }
        }, new View.OnClickListener() {
            @Override public void onClick(View v) { stepSpan(s, id, info, 1, 0); refresh.run(); }
        }));
        box.addView(stepRow("Height", vh, new View.OnClickListener() {
            @Override public void onClick(View v) { stepSpan(s, id, info, 0, -1); refresh.run(); }
        }, new View.OnClickListener() {
            @Override public void onClick(View v) { stepSpan(s, id, info, 0, 1); refresh.run(); }
        }));
        box.addView(stepRow("Scale", vs, new View.OnClickListener() {
            @Override public void onClick(View v) { stepScale(s, id, info, -1); refresh.run(); }
        }, new View.OnClickListener() {
            @Override public void onClick(View v) { stepScale(s, id, info, 1); refresh.run(); }
        }));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        TextView autoSize = UI.chip(this, "Auto size");
        autoSize.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                s.widgetSize.remove(id);
                store.save();
                rebuildGrid(null);
                refresh.run();
            }
        });
        TextView autoScale = UI.chip(this, "Auto scale");
        autoScale.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                s.widgetScale.remove(id);
                store.save();
                rebuildGrid(null);
                refresh.run();
            }
        });
        TextView done = UI.chip(this, "Done");
        done.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { flyout.dismiss(); }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.rightMargin = UI.dp(this, 8);
        bar.addView(autoSize, bp);
        bar.addView(autoScale, bp);
        bar.addView(done);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-2, -2);
        barLp.topMargin = UI.dp(this, 6);
        box.addView(bar, barLp);
        flyout.setOnDismiss(new Runnable() {
            @Override public void run() { rebuildGrid("wid:" + id); } // give the widget focus back
        });
        flyout.showView("Resize & scale", box);
        refresh.run();
    }

    // -- reorder: same feel as moving tiles (arrows swap with the neighbour, OK to finish)

    private void startWidgetMove(int id) {
        movingWidget = id;
        moveStart = SystemClock.uptimeMillis();
        rebuildGrid("wid:" + id);
        Dialogs.toast(this, "Move: use the arrows, press OK when done");
    }

    private void moveWidgetDir(int dir) {
        Section s = sectionOfWidget(movingWidget);
        if (s == null || !moveEntry(s, "w:" + movingWidget, dir)) return;
        store.save();
        rebuildGrid("wid:" + movingWidget);
    }

    private void endWidgetMove() {
        int id = movingWidget;
        movingWidget = -1;
        rebuildGrid("wid:" + id);
    }

    private void moveWidgetToSection(final Section from, final int id) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Move to section");
        for (final Section to : store.sections) {
            if (to == from) continue;
            String name = Store.STATUS.equals(to.id) ? "Status bar" : to.group + " · " + (to.name.isEmpty() ? "Main" : to.name);
            m.add(name, new Runnable() {
                @Override public void run() {
                    from.widgets.remove(Integer.valueOf(id));
                    from.order.remove("w:" + id);
                    to.widgets.add(id);
                    to.order.add(0, "w:" + id);
                    int[] sz = from.widgetSize.remove(id);
                    if (sz != null) to.widgetSize.put(id, sz);
                    Integer bg = from.widgetBg.remove(id);
                    if (bg != null) to.widgetBg.put(id, bg);
                    Integer sc = from.widgetScale.remove(id);
                    if (sc != null) to.widgetScale.put(id, sc);
                    store.save();
                    rebuildGrid("wid:" + id);
                }
            });
        }
        m.show();
    }

    private void removeWidget(final Section s, final int id) {
        Dialogs.confirm(this, "Widget", "Remove this widget?", new Runnable() {
            @Override public void run() {
                s.widgets.remove(Integer.valueOf(id));
                s.widgetSize.remove(id);
                s.widgetBg.remove(id);
                s.widgetScale.remove(id);
                releaseWidget(id);
                store.save();
                rebuildGrid("sec:" + s.id);
                focusFirstTile();
            }
        });
    }

    private void addWidget(final Section s) {
        PackageManager pm = getPackageManager();
        Dialogs.Menu m = new Dialogs.Menu(this, "Add widget");
        int count = 0;
        for (final Item b : store.items) { // the built-in tiles (network, recents, ...) can go in any section
            if (b.type != Item.BUILTIN) continue;
            m.addIcon(b.displayLabel() + "  (built-in tile)", Apps.builtinPreview(this, b.key), new Runnable() {
                @Override public void run() { placeBuiltin(s, b); }
            });
            count++;
        }
        for (final LiveTiles.Info li : LiveTiles.discover(this)) { // apps that push their own tiles (docs/live-tiles.md)
            Drawable ic = null;
            try {
                ic = pm.getApplicationIcon(li.pkg);
            } catch (Exception ignored) {
            }
            m.addIcon(li.label + "  (live tile · " + li.appLabel + ")", ic, new Runnable() {
                @Override public void run() { approveAndAddLive(s, li); }
            });
            count++;
        }
        boolean systemOk = host != null && awm != null && pm.hasSystemFeature(PackageManager.FEATURE_APP_WIDGETS);
        List<AppWidgetProviderInfo> ps = null;
        if (systemOk) {
            try {
                ps = awm.getInstalledProviders();
            } catch (Throwable t) {
                ps = null;
            }
        }
        if (ps != null && !ps.isEmpty()) {
            if (count > 0) m.sep();
            for (final AppWidgetProviderInfo p : ps) {
                m.add(p.loadLabel(pm) + "  (" + p.provider.getPackageName() + ")", new Runnable() {
                    @Override public void run() {
                        pendingSection = s;
                        beginBind(p);
                    }
                });
                count++;
            }
        }
        if (count == 0) {
            Dialogs.toast(this, systemOk ? "No widgets or live tiles are installed" : "This device has no app widgets, and no app offers live tiles");
            return;
        }
        m.show();
    }

    // ------------------------------------------------------------------ live tiles

    private void placeBuiltin(Section s, Item b) {
        b.section = s.id;
        b.folder = null;
        b.hidden = false;
        if (!s.order.contains(b.key)) s.order.add(0, b.key);
        store.save();
        rebuildGrid(b.key);
    }

    private LiveTiles.Info liveInfoFor(int tileId) {
        String comp = store.liveTiles.get(tileId);
        return comp == null ? null : liveIndex.get(comp);
    }

    private void releaseWidget(int id) {
        if (id < 0) {
            store.liveTiles.remove(id);
            LiveTiles.forget(id);
        } else if (host != null) {
            host.deleteAppWidgetId(id);
        }
    }

    private void approveAndAddLive(final Section s, final LiveTiles.Info li) {
        if (LiveTiles.status(this, li) == LiveTiles.APPROVED) {
            addLiveTile(s, li);
            return;
        }
        promptApprove(li, new Runnable() {
            @Override public void run() { addLiveTile(s, li); }
        });
    }

    /** One-time consent, remembered against the app's signing key (a different key means a different publisher). */
    private void promptApprove(final LiveTiles.Info li, final Runnable then) {
        String d = LiveTiles.digest(getPackageManager(), li.pkg);
        int st = LiveTiles.status(this, li);
        String msg = "\"" + li.label + "\" from " + li.appLabel + " (" + li.pkg + ") will draw live content on your Home "
                + "screen, and its buttons can run that app's code.\n\nIt can't read your launcher or start other apps by itself.\n\n"
                + "Signing key: " + (d == null ? "unavailable" : d.substring(0, 16) + "…")
                + (st == LiveTiles.CHANGED ? "\n\nThis app is now signed with a DIFFERENT key than the one you approved." : "");
        AlertDialog dlg = Dialogs.builder(this).setTitle("Allow live tile?").setMessage(msg)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Allow", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int w) {
                        LiveTiles.approve(MainActivity.this, li);
                        then.run();
                    }
                }).create();
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus(); // the safe answer is the default
    }

    private void addLiveTile(Section s, LiveTiles.Info li) {
        int id = store.newTileId();
        store.liveTiles.put(id, li.component());
        s.widgets.add(id);
        s.order.add(0, "w:" + id);
        store.save();
        rebuildGrid("wid:" + id);
    }

    private final LiveTiles.Listener liveListener = new LiveTiles.Listener() {
        @Override public void onViews(int tileId) {
            FrameLayout h = liveHosts.get(tileId);
            if (h != null) drawLive(h, tileId);
        }

        @Override public void onReattach() {
            attachLive(true);
        }
    };

    private void attachLive(boolean force) {
        float d = density();
        for (Map.Entry<Integer, int[]> e : liveSize.entrySet()) {
            int id = e.getKey();
            LiveTiles.Info li = liveInfoFor(id);
            if (li == null || LiveTiles.status(this, li) != LiveTiles.APPROVED || !liveHosts.containsKey(id)) continue;
            LiveTiles.attach(this, id, li, Math.round(e.getValue()[0] / d), Math.round(e.getValue()[1] / d), force);
        }
    }

    private WidgetFrame liveFrame(Section s, final int id, int cs, int rs, int[] m) {
        int tm = UI.dp(this, 4);
        int wpx = cs * m[0] - 4 * tm, hpx = (rs - 1) * m[1] + m[3];
        Integer pct = s.widgetScale.get(id);
        float scale = pct != null && pct > 0 ? Math.max(0.5f, Math.min(2f, pct / 100f)) : 1f;
        int lw = Math.round(wpx / scale), lh = Math.round(hpx / scale);
        FrameLayout host = new FrameLayout(this);
        host.setPivotX(0f);
        host.setPivotY(0f);
        host.setScaleX(scale);
        host.setScaleY(scale);
        final Section sec = s;
        WidgetFrame w = new WidgetFrame(this, tileRadiusPx(s, s.widgetShape.containsKey(id) ? s.widgetShape.get(id) : 0, cs * m[0] / 2), new Runnable() {
            @Override public void run() { liveCta(id); }
        }, new Runnable() {
            @Override public void run() { showWidgetMenu(sec, id); }
        });
        w.setTag("wid:" + id);
        w.setMoving(id == movingWidget);
        Integer wbg = s.widgetBg.get(id);
        if (wbg != null) w.setBackground(UI.rect(wbg, UI.dp(this, store.tileRadius), 0, 0));
        w.addView(host, new FrameLayout.LayoutParams(lw, lh));
        liveHosts.put(id, host);
        liveSize.put(id, new int[]{lw, lh});
        liveLayout.remove(id);
        drawLive(host, id);
        LiveTiles.Info li = liveInfoFor(id);
        if (li != null && LiveTiles.status(this, li) == LiveTiles.APPROVED) {
            float d = density();
            LiveTiles.attach(this, id, li, Math.round(lw / d), Math.round(lh / d), false);
        }
        return w;
    }

    /** OK on a live tile with nothing to press: review a pending approval, otherwise open the app. */
    private void liveCta(final int id) {
        final LiveTiles.Info li = liveInfoFor(id);
        if (li == null) {
            Dialogs.toast(this, "That tile's app isn't installed any more. Hold OK to remove it.");
            return;
        }
        if (LiveTiles.status(this, li) != LiveTiles.APPROVED) {
            promptApprove(li, new Runnable() {
                @Override public void run() { rebuildGrid("wid:" + id); }
            });
        } else {
            openPackage(li.pkg);
        }
    }

    private void drawLive(FrameLayout host, int id) {
        LiveTiles.Info li = liveInfoFor(id);
        if (li == null) {
            placeholder(host, id, "App not installed");
            return;
        }
        int st = LiveTiles.status(this, li);
        if (st != LiveTiles.APPROVED) {
            placeholder(host, id, st == LiveTiles.CHANGED ? "Signing key changed. Press OK to review." : "Not allowed yet. Press OK to review.");
            return;
        }
        RemoteViews rv = LiveTiles.latest(id);
        if (rv == null) {
            placeholder(host, id, "Waiting for " + li.label + "…");
            return;
        }
        try {
            Integer last = liveLayout.get(id);
            if (last != null && last == rv.getLayoutId() && host.getChildCount() == 1) {
                rv.reapply(this, host.getChildAt(0)); // same layout: update in place so focus survives
            } else {
                host.removeAllViews();
                View v = rv.apply(this, host);
                host.addView(v);
                liveLayout.put(id, rv.getLayoutId());
            }
            WidgetHostView.makeActionable(host, true);
        } catch (Throwable t) {
            placeholder(host, id, "Couldn't draw this tile");
        }
    }

    private void placeholder(FrameLayout host, int id, String text) {
        host.removeAllViews();
        liveLayout.remove(id);
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(UI.DIM);
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        t.setPadding(UI.dp(this, 12), UI.dp(this, 8), UI.dp(this, 12), UI.dp(this, 8));
        host.addView(t, new FrameLayout.LayoutParams(-1, -1));
    }

    /** Probes whether Android currently lets this launcher bind widgets (allocates and frees a throwaway id). */
    private boolean canBindWidgets() {
        if (host == null || awm == null) return false;
        try {
            List<AppWidgetProviderInfo> ps = awm.getInstalledProviders();
            if (ps == null || ps.isEmpty()) return false;
            int id = host.allocateAppWidgetId();
            boolean ok = awm.bindAppWidgetIdIfAllowed(id, ps.get(0).provider);
            host.deleteAppWidgetId(id);
            return ok;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Grants this launcher the widget-bind permission through Shizuku: the BIND_APPWIDGET appop and runtime grant
     * (the route that works for other launchers on Fire OS), then the service-level whitelist as a last resort.
     * Empty/"ok" output means the command was accepted.
     */
    private void grantWidgetBind(final ShizukuHelper.Result cb) {
        if (!shizukuReady()) return;
        final String pkg = getPackageName();
        String cmd = "r=$(appops set " + pkg + " BIND_APPWIDGET allow 2>&1); echo \"appops: ${r:-ok}\"; "
                + "r=$(pm grant " + pkg + " android.permission.BIND_APPWIDGET 2>&1); echo \"pm grant: ${r:-ok}\"";
        ShizukuHelper.exec(cmd, new ShizukuHelper.Result() {
            @Override public void done(final String first) {
                ShizukuHelper.exec("@grantbind " + pkg, new ShizukuHelper.Result() {
                    @Override public void done(String second) {
                        cb.done(first + "\nwhitelist: " + second);
                    }
                });
            }
        });
    }

    private void beginBind(AppWidgetProviderInfo info) {
        try {
            pendingWidgetId = host.allocateAppWidgetId();
            pendingInfo = info;
            if (awm.bindAppWidgetIdIfAllowed(pendingWidgetId, info.provider)) {
                configureOrAdd();
            } else if (ShizukuHelper.ready()) {
                grantWidgetBind(new ShizukuHelper.Result() {
                    @Override public void done(String out) {
                        boolean ok = false;
                        try {
                            ok = pendingInfo != null && awm.bindAppWidgetIdIfAllowed(pendingWidgetId, pendingInfo.provider);
                        } catch (Throwable ignored) {
                        }
                        if (ok) configureOrAdd();
                        else bindRefused("Grant results:\n" + out);
                    }
                });
            } else {
                bindRefused(null);
            }
        } catch (Throwable t) {
            abortWidget();
            Dialogs.toast(this, "Couldn't add widget: " + t.getMessage());
        }
    }

    /** Binding was refused: use the system permission screen only if this device has one. */
    private void bindRefused(String detail) {
        Intent i = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingWidgetId)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, pendingInfo.provider);
        if (getPackageManager().resolveActivity(i, 0) != null) {
            startActivityForResult(i, REQ_BIND);
            return;
        }
        abortWidget();
        showInfo("Widget couldn't be added",
                "Android refused to bind the widget: this launcher doesn't hold the bind-widget permission."
                        + (detail != null ? "\n\n" + detail : "\n\nConnect Shizuku (Launcher menu) and try again."));
    }

    private void configureOrAdd() {
        if (pendingInfo != null && pendingInfo.configure != null) {
            try {
                host.startAppWidgetConfigureActivityForResult(this, pendingWidgetId, 0, REQ_CONFIG, null);
                return;
            } catch (Throwable t) {
                abortWidget();
                Dialogs.toast(this, "Widget configuration failed");
                return;
            }
        }
        commitWidget();
    }

    private void commitWidget() {
        if (pendingSection != null) {
            pendingSection.widgets.add(pendingWidgetId);
            pendingSection.order.add(0, "w:" + pendingWidgetId);
            store.save();
        }
        String key = pendingSection == null ? null : "sec:" + pendingSection.id;
        pendingWidgetId = -1;
        pendingInfo = null;
        pendingSection = null;
        rebuildGrid(key);
    }

    private void abortWidget() {
        if (pendingWidgetId != -1 && host != null) host.deleteAppWidgetId(pendingWidgetId);
        pendingWidgetId = -1;
        pendingInfo = null;
        pendingSection = null;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_BIND) {
            if (res == RESULT_OK) configureOrAdd();
            else abortWidget();
        } else if (req == REQ_CONFIG) {
            if (res == RESULT_OK) commitWidget();
            else abortWidget();
        } else if (req == REQ_CREATE_SC) {
            if (res == RESULT_OK && data != null) {
                boolean ok = Apps.addFromShortcutIntent(this, store, data, pendingInto);
                pendingInto = null;
                Dialogs.toast(this, ok ? "Shortcut added to " + store.landingGroup() : "That app didn't return a new shortcut");
                if (ok) refreshAll(focusedKey());
            }
        } else if (req == REQ_EXPLORER_BG) {
            String p = res == RESULT_OK && data != null ? data.getStringExtra(FileBrowserActivity.EXTRA_PATH) : null;
            if (p != null) importPath(pendingBgType, p);
        } else if (req == REQ_EXPLORER_ICON) {
            String p = res == RESULT_OK && data != null ? data.getStringExtra(FileBrowserActivity.EXTRA_PATH) : null;
            if (p != null && pendingIconKey != null) importIconPath(pendingIconKey, p);
        } else if (req == REQ_EXPLORER_SC) {
            String p = res == RESULT_OK && data != null ? data.getStringExtra(FileBrowserActivity.EXTRA_PATH) : null;
            if (p != null) {
                Intent target = new Intent(this, FileBrowserActivity.class).putExtra(FileBrowserActivity.EXTRA_START, p);
                Section into = pendingInto != null ? pendingInto : store.landingSection();
                pendingInto = null;
                if (Apps.addLegacyShortcut(this, store, target, new File(p).getName(), null, into)) refreshAll(focusedKey());
            }
        } else if (req == REQ_PICK_ICON) {
            if (res == RESULT_OK && data != null && data.getData() != null && pendingIconKey != null) {
                final Uri uri = data.getData();
                importIcon(pendingIconKey, new Source() {
                    @Override public InputStream open() throws IOException {
                        return getContentResolver().openInputStream(uri);
                    }
                });
            }
        } else if (req == REQ_PICK_BG) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                final Uri uri = data.getData();
                importBackground(pendingBgType, new Source() {
                    @Override public InputStream open() throws IOException {
                        return getContentResolver().openInputStream(uri);
                    }
                });
            }
        } else {
            super.onActivityResult(req, res, data);
        }
    }
}
