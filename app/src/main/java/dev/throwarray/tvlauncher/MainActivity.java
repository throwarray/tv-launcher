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
    private final List<Runnable> autoApply = new ArrayList<>(); // repaints Auto fills once laid out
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
        Notifs.listeners.add(notifListener);
        LiveTiles.listener = liveListener;
        String resume = getSharedPreferences("resume", MODE_PRIVATE).getString("focus", null);
        getSharedPreferences("resume", MODE_PRIVATE).edit().clear().apply();
        refreshAll(resume);
        handleIntent(getIntent());
    }

    @Override
    protected void onStart() {
        super.onStart();
        header.start();
        background.onStart();
        if (trimmed) {
            trimmed = false;
            background.apply(store);
            refreshAll(trimFocus);
        }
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
        trim();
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
        Notifs.listeners.remove(notifListener);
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
            header.setNotifCount(Notifs.total);
            for (Tile t : tiles) t.setBadge(badgeFor(t.item));
            if (panel.isShown()) panel.refresh();
        }
    };

    private int badgeFor(Item it) {
        if (it.type == Item.BUILTIN) return "bi:notif".equals(it.kind()) ? Notifs.total : 0;
        if (it.type == Item.SHORTCUT) return 0; // shortcuts don't show a count: it reads as alerts
        if (it.type != Item.FOLDER) return Notifs.countFor(it.pkg);
        int n = 0;
        Section s = store.section(it.section);
        if (s != null) for (Item c : store.itemsIn(s, it.key, true)) n += Notifs.countFor(c.pkg);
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
        background.onSample = new Runnable() {
            @Override public void run() {
                for (Runnable r : autoApply) r.run();
            }
        };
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
        autoApply.clear();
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
        content.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                content.getViewTreeObserver().removeOnPreDrawListener(this);
                for (Runnable r : autoApply) r.run();
                return true;
            }
        });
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
        if (s.headerColor != 0) {
            h.setTextColor(s.headerColor);
        } else {
            final TextView head = h;
            autoApply.add(new Runnable() {
                @Override public void run() { head.setTextColor(Theme.onColor(backdrop(s, null, head))); }
            });
        }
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

    private int widgetRadiusPx(Section s, int id, int cardW) {
        int shape = s.widgetShape.containsKey(id) ? s.widgetShape.get(id) : 0;
        boolean square = shape == 1 || (shape == 0 && !s.round);
        if (square && s.widgetRadius.containsKey(id)) return UI.dp(this, s.widgetRadius.get(id));
        return tileRadiusPx(s, shape, cardW);
    }

    private int tileRadiusPx(Section s, Item it, int cardW) {
        boolean square = it != null && (it.shape == 1 || (it.shape == 0 && !s.round));
        if (square && it.radius >= 0) return UI.dp(this, it.radius);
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
        if (s.showTitle && s.titleSet) {
            LinearLayout titled = new LinearLayout(this);
            titled.setOrientation(LinearLayout.VERTICAL);
            titled.addView(sectionHeader(s));
            titled.addView(buildGrid(s, entries, s.showLabels));
            statusBar.addView(titled, new LinearLayout.LayoutParams(-1, -2));
        } else {
            statusBar.addView(buildGrid(s, entries, s.showLabels));
        }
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
        if (pct != null && pct > 0) return Math.max(0.25f, Math.min(2f, pct / 100f));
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
        WidgetFrame w = new WidgetFrame(this, widgetRadiusPx(s, id, m[2]), new Runnable() {
            @Override public void run() { openWidgetApp(info); }
        }, new Runnable() {
            @Override public void run() { showWidgetMenu(sec, id); }
        });
        w.setTag("wid:" + id);
        w.setMoving(id == movingWidget);
        Integer wbg = s.widgetBg.get(id);
        if (wbg != null && wbg == Item.AUTO) {
            w.setFill(UI.CARD);
            final WidgetFrame wf = w;
            autoApply.add(new Runnable() {
                @Override public void run() { wf.setFill(autoFill(backdrop(s, null, wf))); }
            });
        } else if (wbg != null) {
            w.setFill(wbg);
        }
        int wa = s.widgetAlign.containsKey(id) ? s.widgetAlign.get(id) : 4;
        int ah = wa / 3, av = wa % 3;
        int hw = ah == 1 ? lw : Math.min(lw, info.minWidth);
        int hh = av == 1 ? lh : Math.min(lh, info.minHeight);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(hw, hh, Gravity.TOP | Gravity.START);
        hv.setTranslationX((wpx - hw * scale) * ah / 2f);
        hv.setTranslationY((hpx - hh * scale) * av / 2f);
        if (ah != 1 || av != 1) {
            try {
                float dd = density();
                int wd = Math.round(hw / dd), hd = Math.round(hh / dd);
                hv.updateAppWidgetSize(null, wd, hd, wd, hd);
            } catch (Throwable ignored) {
            }
        }
        w.addView(hv, hl);
        keepTextColour(s, id, w);
        return w;
    }

    private View buildGrid(Section s, List<Object> entries) {
        return buildGrid(s, entries, s.showLabels);
    }

    private View buildGrid(Section s, List<Object> entries, boolean labels) {
        int[] m = cellMetrics(s, labels);
        int tm = UI.dp(this, 4);
        Mosaic g = new Mosaic(this, s.cols, m[0], m[1]);
        g.setTag(s.id);
        if (s.bgColor != 0) g.setBackground(UI.rect(s.bgColor == Item.AUTO ? UI.CARD : s.bgColor, UI.dp(this, 12), 0, 0));
        if (s.bgColor == Item.AUTO) {
            final View gv = g;
            autoApply.add(new Runnable() {
                @Override public void run() { gv.setBackground(UI.rect(autoAt(gv), UI.dp(MainActivity.this, 12), 0, 0)); }
            });
        }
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
                spans[i] = new int[]{((Item) o).spanC, ((Item) o).spanR};
            }
        }
        boolean sideways = s.overflow == 1;
        int[][] pos = sideways ? Mosaic.placeColumns(spans, Math.max(1, s.rows)) : Mosaic.place(spans, s.cols);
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
                t.restyle(it.bg == Item.AUTO ? UI.CARD : it.bg != 0 ? it.bg : (it.type == Item.FOLDER ? 0xFF3A4660 : (s.cardColor != 0 ? s.cardColor : UI.CARD)), tileRadiusPx(s, it, m[2]));
                if (it.bg == Item.AUTO || (it.bg == 0 && it.type != Item.FOLDER && s.cardColor == 0)) {
                    final Tile at = t;
                    final Section as = s;
                    autoApply.add(new Runnable() {
                        @Override public void run() { at.setFill(autoFill(backdrop(as, null, at))); }
                    });
                }
                t.setIconScale(it.iconScale / 100f);
                t.setIconAlign(it.iconAlign);
                t.resize(m[2] + (lp.cs - 1) * m[0], m[3] + (lp.rs - 1) * m[1]);
                if (it.type == Item.BUILTIN && "bi:clock".equals(it.kind())) t.setClock(it.iconScale / 100f, it.iconAlign);
                int textColour = it.textColor != 0 ? it.textColor : s.textColor;
                if (textColour != 0) t.setTextColour(textColour);
                final Tile ct = t;
                final Section cs = s;
                final View grid = g;
                autoApply.add(new Runnable() {
                    @Override public void run() { ct.autoColours(backdrop(cs, grid, ct)); }
                });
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
        if (sideways) {
            int mc = 0;
            for (int i = 0; i < n; i++) mc = Math.max(mc, pos[i][1] + Math.min(spans[i][0], s.cols));
            g.setCols(Math.max(s.cols, mc));
            if (mc <= s.cols) alignRows(g, s);
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setClipChildren(false);
            hs.addView(g);
            return hs;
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
        if (captureKeyFor != null && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            Item t = captureKeyFor;
            captureKeyFor = null;
            if (kc != KeyEvent.KEYCODE_BACK) {
                t.action = "key:" + kc;
                store.save();
                rebuildGrid(t.key);
            } else {
                Dialogs.toast(this, "Cancelled");
            }
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN && !flyout.isOpen() && movingKey == null && movingWidget == -1) {
            View f = getCurrentFocus();
            if (f != null && kc == KeyEvent.KEYCODE_DPAD_DOWN && isInside(f, statusBar)) { // status bar: down goes into the tiles
                View t = firstGridFocusable();
                if (t != null) {
                    t.requestFocus();
                    return true;
                }
            }
            if (f != null && f.getParent() instanceof Mosaic
                    && (kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                Mosaic g = (Mosaic) f.getParent();
                boolean left = kc == KeyEvent.KEYCODE_DPAD_LEFT;
                View n = sameRowNeighbour(g, f, left);
                if (n == null && wrapOn(g)) n = wrapRow(g, f, left);
                if (n != null) n.requestFocus();
                return true; // at the edge of a row without wrap-around, stay put
            }
        }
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
        addSizeRows(m, look(it));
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

    private static boolean owesResult(int req) {
        return req == REQ_BIND || req == REQ_CONFIG || req == REQ_CREATE_SC;
    }

    @Override
    public void startActivityForResult(Intent intent, int req, Bundle options) {
        if (owesResult(req)) LauncherApp.waiting = true;
        super.startActivityForResult(intent, req, options);
    }

    @Override
    public void startIntentSenderForResult(android.content.IntentSender sender, int req, Intent fill, int mask,
            int values, int extra, Bundle options) throws android.content.IntentSender.SendIntentException {
        if (owesResult(req)) LauncherApp.waiting = true;
        super.startIntentSenderForResult(sender, req, fill, mask, values, extra, options);
    }

    private void launch(Item it) {
        if (it.type == Item.BUILTIN && it.action != null) {
            runAction(it.action);
            return;
        }
        if (it.type == Item.BUILTIN) {
            try {
            switch (it.kind()) {
                case "bi:apps": startActivity(new Intent(this, AllAppsActivity.class)); break;
                case "bi:guide": showActionChooser(it); break;
                case "bi:clock": HeaderView.launch(this, new Intent(Settings.ACTION_DATE_SETTINGS)); break;
                case "bi:search": startActivity(new Intent(this, SearchActivity.class)); break;
                case "bi:recents": startActivity(new Intent(this, RecentsActivity.class)); break;
                case "bi:notif": togglePanel(); break;
                case "bi:settings": showLauncherMenu(); break;
                case "bi:vpn": openVpn(); break;
                case "bi:bt": HeaderView.launchFirst(this,
                        new Intent().setComponent(new ComponentName("com.amazon.tv.settings.v2",
                                "com.amazon.tv.settings.v2.tv.controllers_bluetooth_devices.ControllersAndBluetoothActivity")),
                        new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                    break;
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
            if (fallbackShell(it)) return;
            Dialogs.toast(this, "Android refused to open " + it.displayLabel()
                    + (it.shortcutId != null ? " (this launcher must be the default home app)" : "") + ": " + e.getMessage());
        } catch (Exception e) {
            if (fallbackShell(it)) return;
            Dialogs.toast(this, "Couldn't open " + it.displayLabel() + ": " + e.getMessage());
        }
    }

    /** Launcher-category start through the shell (Shizuku). Leanback first, then the phone launcher category. */
    private boolean fallbackShell(Item it) {
        if (it.type != Item.APP || it.pkg == null || !ShizukuHelper.safePkg(it.pkg) || !ShizukuHelper.ready()) return false;
        shell("monkey -p " + it.pkg + " -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p " + it.pkg
                + " -c android.intent.category.LAUNCHER 1", "Opened");
        return true;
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
        pendingInto = null;
        actionFor = null;
        Dialogs.Menu m = new Dialogs.Menu(this, it.displayLabel()).rebuild(new Runnable() {
            @Override public void run() { showTileMenu(it); }
        });
        if (it.type != Item.FOLDER) {
            m.add("Open app", new Runnable() {
                @Override public void run() {
                    flyout.dismiss();
                    launch(it);
                }
            });
        }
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
        if (it.type == Item.APP) {
            m.add("Shizuku actions…", new Runnable() {
                @Override public void run() { shizukuMenu(it); }
            });
        }
        if (it.type == Item.BUILTIN) {
            m.addClose("Remove", new Runnable() {
                @Override public void run() {
                    store.removeItem(it);
                    Apps.deleteCustomIcon(MainActivity.this, it);
                    store.save();
                    rebuildGrid(null);
                    focusFirstTile();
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
        }
        addMoveMenu(m, store.section(it.section), new MoveTo() {
            @Override public void to(Section s) {
                store.moveItem(it, s);
                store.save();
                rebuildGrid(null);
                focusFirstTile();
            }
        });
        m.add(it.hidden ? "Unhide" : "Hide", new Runnable() {
            @Override public void run() {
                it.hidden = !it.hidden;
                store.save();
                rebuildGrid(store.showHidden ? it.key : null);
                if (!store.showHidden) focusFirstTile();
            }
        });
        if (it.type == Item.APP && badgeFor(it) > 0) {
            m.add("Mark notifications read", new Runnable() {
                @Override public void run() {
                    Notifs.markPackageRead(it.pkg);
                    rebuildGrid(it.key);
                }
            });
        }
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
        m.sep();
        m.add("Appearance…", new Runnable() {
            @Override public void run() { showAppearance(look(it)); }
        });
        if (it.type == Item.APP) {
            m.add("Shortcuts…", new Runnable() {
                @Override public void run() { showShortcutsMenu(it); }
            });
        }
        m.sep();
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

    /** What the Appearance menu can change. Tiles and widgets each implement it, so they get the same rows. */
    private abstract class Look {
        Section sec;
        abstract int cols();
        abstract int rows();
        abstract void size(int c, int r);
        abstract void originalSize();
        abstract String scaleLabel();
        abstract int scale();            // percent; 0 = auto
        abstract void scale(int pct);
        abstract int align();            // horizontal*3 + vertical
        abstract void align(int code);
        abstract int shape();
        abstract void shape(int v);
        abstract int radius();           // dp, -1 = the section's
        abstract void radius(int dp);
        abstract int colour();
        abstract void colour(int picked);
        abstract int text();             // 0 = as designed
        abstract void text(int picked);
        abstract String shadowLabel();
        abstract void toggleShadow();
        abstract void reset();
        boolean hasIcon() { return false; }
        boolean autoScale() { return false; }
        void icon() { }
        boolean square() { return shape() == 1 || (shape() == 0 && sec != null && !sec.round); }
    }

    private Look look(final Item it) {
        Look l = new Look() {
            private void done() { store.save(); rebuildGrid(it.key); }
            @Override int cols() { return it.spanC; }
            @Override int rows() { return it.spanR; }
            @Override void size(int c, int r) { it.spanC = c; it.spanR = r; done(); }
            @Override void originalSize() { size(1, 1); }
            @Override String scaleLabel() { return it.iconScale + "%"; }
            @Override int scale() { return it.iconScale; }
            @Override void scale(int p) { it.iconScale = p; done(); }
            @Override int align() { return it.iconAlign; }
            @Override void align(int c) { it.iconAlign = c; done(); }
            @Override int shape() { return it.shape; }
            @Override void shape(int v) { it.shape = v; done(); }
            @Override int radius() { return it.radius; }
            @Override void radius(int d) { it.radius = d; done(); }
            @Override int colour() { return it.bg; }
            @Override void colour(int c) { it.bg = c == 0 ? Item.AUTO : c; done(); }
            @Override String shadowLabel() { return it.shadow ? "on" : "off"; }
            @Override void toggleShadow() { it.shadow = !it.shadow; done(); }
            @Override int text() { return it.textColor; }
            @Override void text(int c) { it.textColor = c == Dialogs.TRANSPARENT_TILE ? 0 : c; done(); }
            @Override boolean hasIcon() { return true; }
            @Override void icon() { showIconMenu(it); }
            @Override void reset() {
                it.label = null;
                it.iconMode = Item.MODE_AUTO;
                it.bg = 0;
                it.textColor = 0;
                it.shadow = false;
                it.shape = 0;
                it.radius = -1;
                it.spanC = 1;
                it.spanR = 1;
                it.iconScale = 100;
                it.iconAlign = 4;
                it.tint = 0;
                it.iconTextColor = Item.AUTO;
                it.action = null;
                it.keyCode = 172;
                Apps.deleteCustomIcon(MainActivity.this, it);
                done();
            }
        };
        l.sec = store.section(it.section);
        return l;
    }

    private Look look(final Section s, final int id) {
        final AppWidgetProviderInfo info = id < 0 || awm == null ? null : awm.getAppWidgetInfo(id);
        Look l = new Look() {
            private void done() { store.save(); rebuildGrid("wid:" + id); }
            private int get(java.util.Map<Integer, Integer> map, int def) { return map.containsKey(id) ? map.get(id) : def; }
            private void put(java.util.Map<Integer, Integer> map, int v, int def) {
                if (v == def) map.remove(id); else map.put(id, v);
                done();
            }
            @Override int cols() { return widgetSpan(s, id, info)[0]; }
            @Override int rows() { return widgetSpan(s, id, info)[1]; }
            @Override void size(int c, int r) { s.widgetSize.put(id, new int[]{0, c, r}); done(); }
            @Override void originalSize() { s.widgetSize.remove(id); done(); }
            @Override String scaleLabel() {
                return scale() > 0 ? scale() + "%" : "auto " + effectiveScalePct(s, id, info) + "%";
            }
            @Override int scale() { return get(s.widgetScale, 0); }
            @Override void scale(int p) { put(s.widgetScale, p, 0); }
            @Override boolean autoScale() { return true; }
            @Override int align() { return get(s.widgetAlign, 4); }
            @Override void align(int c) { put(s.widgetAlign, c, 4); }
            @Override int shape() { return get(s.widgetShape, 0); }
            @Override void shape(int v) { put(s.widgetShape, v, 0); }
            @Override int radius() { return get(s.widgetRadius, -1); }
            @Override void radius(int d) { put(s.widgetRadius, d, -1); }
            @Override int colour() { return get(s.widgetBg, 0); }
            @Override void colour(int c) {
                if (c == Dialogs.TRANSPARENT_TILE) s.widgetBg.remove(id);
                else s.widgetBg.put(id, c == 0 ? Item.AUTO : c);
                done();
            }
            @Override String shadowLabel() {
                int v = get(s.widgetShadow, 0);
                return v == 1 ? "on" : v == 2 ? "off" : "as designed";
            }
            @Override void toggleShadow() { put(s.widgetShadow, (get(s.widgetShadow, 0) + 1) % 3, 0); }
            @Override int text() { return get(s.widgetText, 0); }
            @Override void text(int c) { put(s.widgetText, c == Dialogs.TRANSPARENT_TILE ? 0 : c == 0 ? Item.AUTO : c, 0); }
            @Override void reset() {
                s.widgetText.remove(id);
                s.widgetShadow.remove(id);
                s.widgetSize.remove(id);
                s.widgetScale.remove(id);
                s.widgetAlign.remove(id);
                s.widgetShape.remove(id);
                s.widgetRadius.remove(id);
                s.widgetBg.remove(id);
                done();
            }
        };
        l.sec = s;
        return l;
    }

    /** A row that opens a list of values with the current one ticked. */
    private void choiceRow(Dialogs.Menu m, final String title, final String shown, final String[] names,
                           final int[] values, final int current, final AlignSet set) {
        m.add(title + ": " + shown + "…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu c = new Dialogs.Menu(MainActivity.this, title);
                for (int i = 0; i < names.length; i++) {
                    final int v = values[i];
                    c.add(names[i] + (v == current ? "  ✓" : ""), new Runnable() {
                        @Override public void run() { set.set(v); }
                    });
                }
                c.show();
            }
        });
    }

    private void addSizeRows(Dialogs.Menu m, final Look l) {
        final int maxC = l.sec == null ? Store.DEFAULT_COLS : l.sec.cols;
        final int maxR = l.sec != null && Store.STATUS.equals(l.sec.id) ? 99 : 6;
        m.step("Width: " + l.cols(), new Runnable() {
            @Override public void run() { l.size(Math.max(1, l.cols() - 1), l.rows()); }
        }, new Runnable() {
            @Override public void run() { l.size(Math.min(maxC, l.cols() + 1), l.rows()); }
        });
        m.step("Height: " + l.rows(), new Runnable() {
            @Override public void run() { l.size(l.cols(), Math.max(1, l.rows() - 1)); }
        }, new Runnable() {
            @Override public void run() { l.size(l.cols(), Math.min(maxR, l.rows() + 1)); }
        });
        m.add("Original size", new Runnable() {
            @Override public void run() { l.originalSize(); }
        });
    }

    /** Scale moves in steps of 5%, starting from what is on screen. */
    private static void stepScale(Look l, int dir) {
        int cur = Integer.parseInt(l.scaleLabel().replaceAll("[^0-9]", ""));
        l.scale(Math.max(25, Math.min(200, Math.round(cur / 5f) * 5 + dir * 5)));
    }


    private void addScaleRows(Dialogs.Menu m, final Look l) {
        m.step("Scale: " + l.scaleLabel(), new Runnable() {
            @Override public void run() { stepScale(l, -1); }
        }, new Runnable() {
            @Override public void run() { stepScale(l, 1); }
        });
        if (l.autoScale() && l.scale() != 0) {
            m.add("Auto scale", new Runnable() {
                @Override public void run() { l.scale(0); }
            });
        }
        final int code = l.align();
        String[] h = {"Left", "Centre", "Right"}, v = {"Top", "Centre", "Bottom"};
        int[] three = {0, 1, 2};
        choiceRow(m, "Horizontal", h[code / 3], h, three, code / 3, new AlignSet() {
            @Override public void set(int x) { l.align(x * 3 + code % 3); }
        });
        choiceRow(m, "Vertical", v[code % 3], v, three, code % 3, new AlignSet() {
            @Override public void set(int y) { l.align((code / 3) * 3 + y); }
        });
    }

    /** Appearance, the same rows in the same order for every tile and widget. */
    private void showAppearance(final Look l) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Appearance").rebuild(new Runnable() {
            @Override public void run() { showAppearance(l); }
        });
        if (l.hasIcon()) {
            m.add("Icon…", new Runnable() {
                @Override public void run() { l.icon(); }
            });
        }
        addSizeRows(m, l);
        if (!l.hasIcon()) addScaleRows(m, l); // tiles have these under Icon…
        int[] three = {0, 1, 2};
        choiceRow(m, "Shape", shapeLabel(l.shape()), new String[]{"section default", "square", "circle"}, three, l.shape(), new AlignSet() {
            @Override public void set(int x) { l.shape(x); }
        });
        choiceRow(m, "Corner radius", !l.square() ? "none (circle)" : l.radius() < 0 ? "section default" : l.radius() + " dp",
                new String[]{"section default", "0 dp", "4 dp", "8 dp", "10 dp", "14 dp", "20 dp", "28 dp"},
                new int[]{-1, 0, 4, 8, 10, 14, 20, 28}, l.radius(), new AlignSet() {
                    @Override public void set(int x) {
                        if (x >= 0 && !l.square()) l.shape(1);
                        l.radius(x);
                    }
                });
        m.add("Background colour…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Background colour", l.colour(), new Dialogs.ColorCb() {
                    @Override public void on(int color) { l.colour(color); }
                });
            }
        });
        m.add("Text colour…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Text colour", l.text(), new Dialogs.ColorCb() {
                    @Override public void on(int color) { l.text(color); }
                });
            }
        });
        m.add("Text shadow: " + l.shadowLabel(), new Runnable() {
            @Override public void run() { l.toggleShadow(); }
        });
        m.sep();
        m.add("Reset appearance", new Runnable() {
            @Override public void run() { l.reset(); }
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

    private interface AlignSet { void set(int v); }


    private void showIconMenu(final Item it) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Icon").rebuild(new Runnable() {
            @Override public void run() { showIconMenu(it); }
        });
        final boolean picture = it.type != Item.FOLDER && !"bi:clock".equals(it.kind());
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
        if (picture) {
        m.add("Style (banner / square / round)…", new Runnable() {
            @Override public void run() { iconStyle(it); }
        });
        m.sep();
        m.add("Browse for image…", new Runnable() {
            @Override public void run() {
                pendingIconKey = it.key;
                startActivityForResult(new Intent(MainActivity.this, FileBrowserActivity.class)
                        .putExtra(FileBrowserActivity.EXTRA_MIME, "image/"), REQ_EXPLORER_ICON);
            }
        });
        m.add("Emoji or status icon…", new Runnable() {
            @Override public void run() {
                Dialogs.emojiPicker(MainActivity.this, new Dialogs.TextCb() {
                    @Override public void on(String s) {
                        s = s.trim();
                        if (s.isEmpty()) return;
                        if (!s.startsWith("bi:") && s.length() > 12) s = s.substring(0, 12);
                        applyText(it, s);
                    }
                });
            }
        });
        m.add("Icon from another app…", new Runnable() {
            @Override public void run() { pickAppIcon(it, false); }
        });
        // one colour row for every icon that can be recoloured: built-ins, borrowed status icons, emoji and text
        final boolean drawn = it.iconText != null || it.iconBuiltin != null; // these use the text colour
        if (drawn || (it.type == Item.BUILTIN && it.customIcon == null)) {
            m.add("Icon colour…", new Runnable() {
                @Override public void run() {
                    int cur = drawn ? it.iconTextColor : it.tint;
                    Dialogs.colors(MainActivity.this, "Icon colour", cur, new Dialogs.ColorCb() {
                        @Override public void on(int color) {
                            boolean auto = color == 0 || color == Dialogs.TRANSPARENT_TILE;
                            if (drawn) it.iconTextColor = auto ? Item.AUTO : color;
                            else it.tint = auto ? 0 : color;
                            store.save();
                            Apps.clearCache();
                            rebuildGrid(it.key);
                        }
                    });
                }
            });
        }
            m.sep();
        }
        addScaleRows(m, look(it));
        if (it.customIcon != null || it.iconText != null || it.iconBuiltin != null) {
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
        final String p = path;
        importIcon(key, new Source() {
            @Override public InputStream open() throws IOException {
                return openAny(p);
            }
        });
    }

    /** A file path, a content:// URI or an http(s) URL. */
    private InputStream openAny(String p) throws IOException {
        if (p.startsWith("content:")) return getContentResolver().openInputStream(Uri.parse(p));
        if (p.startsWith("http://") || p.startsWith("https://")) {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(p).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(true);
            return c.getInputStream();
        }
        return new FileInputStream(p);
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
            m.addIcon(String.valueOf(ri.loadLabel(pm)), Apps.small(this, ri.loadIcon(pm), Apps.MENU_PX), new Runnable() {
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
            m.addIcon(text, Apps.small(this, ai.loadIcon(pm), Apps.MENU_PX), new Runnable() {
                @Override public void run() { createActivityShortcut(app, ai); }
            });
        }
        m.show();
    }

    private void createActivityShortcut(Item app, ActivityInfo ai) {
        if (actionFor != null) {
            setAction(ai.exported
                    ? "intent:" + new Intent().setClassName(ai.packageName, ai.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).toUri(0)
                    : "shell:" + ai.packageName + "/" + ai.name);
            return;
        }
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
                        if (actionFor != null) {
                            setAction("sc:" + si.getPackage() + "\n" + si.getId());
                            return;
                        }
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
        boolean[] checked = new boolean[perms.size()];
        boolean[] original = new boolean[perms.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = original[i] = granted.get(i);
        showPermissionRows(pkg, perms, checked, original);
    }

    /** One row per permission: tap to toggle; Apply sends the changes through Shizuku. */
    private void showPermissionRows(final String pkg, final List<String> perms, final boolean[] checked, final boolean[] original) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Permissions").rebuild(new Runnable() {
            @Override public void run() { showPermissionRows(pkg, perms, checked, original); }
        });
        for (int i = 0; i < perms.size(); i++) {
            final int idx = i;
            String p = perms.get(i);
            String shortName = p.substring(p.lastIndexOf('.') + 1);
            m.add((checked[i] ? "On   " : "Off  ") + shortName, new Runnable() {
                @Override public void run() { checked[idx] = !checked[idx]; }
            });
        }
        m.sep();
        m.addClose("Apply", new Runnable() {
            @Override public void run() {
                if (!shizukuReady()) return;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < checked.length; i++) {
                    if (checked[i] == original[i]) continue;
                    sb.append("pm ").append(checked[i] ? "grant " : "revoke ").append(pkg).append(' ').append(perms.get(i)).append("; ");
                }
                if (sb.length() > 0) shell(sb.toString(), "Permissions updated");
            }
        });
        m.show();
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
        m.add("Sections…", new Runnable() {
            @Override public void run() {
                selectGroup(g);
                showSectionsList(g);
            }
        });
        m.add("New group", new Runnable() {
            @Override public void run() { newGroup(); }
        });
        m.add("New section", new Runnable() {
            @Override public void run() { newSection(g); }
        });
        m.sep();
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
                Dialogs.confirm(MainActivity.this, "Delete group", "Tiles in \"" + g + "\" move to \"" + dest + "\".", new Runnable() {
                    @Override public void run() {
                        for (int id : store.removeGroup(g)) releaseWidget(id);
                        store.save();
                        currentGroup = store.groups.get(0);
                        openFolder = null;
                        refreshAll(null);
                    }
                });
            }
        });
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
        actionFor = null;
        final boolean status = Store.STATUS.equals(s.id);
        Dialogs.Menu m = new Dialogs.Menu(this, s.name.isEmpty() ? "Section" : s.name).rebuild(new Runnable() {
            @Override public void run() { showSectionMenu(s); }
        });
        {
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
            final boolean titled = s.showTitle && (!status || s.titleSet);
            m.add("Section title: " + (titled ? "shown" : "hidden"), new Runnable() {
                @Override public void run() {
                    s.showTitle = !titled;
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
        {
            m.add("Wrap around rows: " + (s.wrap ? "on" : "off"), new Runnable() {
                @Override public void run() {
                    s.wrap = !s.wrap;
                    store.save();
                    rebuildGrid("sec:" + s.id);
                }
            });
            m.add((store.defaultSection != null && store.defaultSection.equals(s.id) ? "✓ " : "") + "Use for new shortcuts & apps", new Runnable() {
                @Override public void run() {
                    boolean on = s.id.equals(store.defaultSection);
                    store.defaultSection = on ? null : s.id;
                    store.save();
                    Dialogs.toast(MainActivity.this, on ? "New shortcuts and apps go to the first tab again" : "New shortcuts and apps go here");
                }
            });
        }
        m.add("Appearance…", new Runnable() {
            @Override public void run() { showSectionAppearance(s); }
        });
        m.sep();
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
    private interface MoveTo { void to(Section s); }

    /** "Move to…" rows: every tab's sections under the tab's name, then the status bar. */
    private void addMoveRows(Dialogs.Menu m, Section from, final MoveTo mt) {
        for (String g : store.groups) {
            boolean first = true;
            for (final Section s : store.sectionsIn(g)) {
                if (s == from) continue;
                if (first) {
                    m.sep();
                    first = false;
                }
                m.addClose(g + " · " + (s.name.isEmpty() ? "Main" : s.name), new Runnable() {
                    @Override public void run() { mt.to(s); }
                });
            }
        }
        final Section st = store.statusSection();
        if (st != from) {
            m.sep();
            m.addClose("Status bar", new Runnable() {
                @Override public void run() { mt.to(st); }
            });
        }
    }

    /** The "Move to…" row: opens the list of places to move to. */
    private void addMoveMenu(Dialogs.Menu m, final Section from, final MoveTo mt) {
        m.add("Move to…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu mm = new Dialogs.Menu(MainActivity.this, "Move to");
                addMoveRows(mm, from, mt);
                mm.show();
            }
        });
    }

    private void moveWidgetTo(final Section from, final int id, final Section to) {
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
        Integer v = from.widgetShape.remove(id);
        if (v != null) to.widgetShape.put(id, v);
        v = from.widgetAlign.remove(id);
        if (v != null) to.widgetAlign.put(id, v);
        v = from.widgetShadow.remove(id);
        if (v != null) to.widgetShadow.put(id, v);
        v = from.widgetText.remove(id);
        if (v != null) to.widgetText.put(id, v);
        v = from.widgetRadius.remove(id);
        if (v != null) to.widgetRadius.put(id, v);
        store.save();
        rebuildGrid("wid:" + id);
    }


    /** Drops every per-item colour in the section, so tiles and widgets all follow Auto. */
    private void allAuto(Section s) {
        s.cardColor = 0;
        for (Item it : store.items) {
            if (!s.id.equals(it.section)) continue;
            it.bg = 0;
            it.textColor = 0;
            it.tint = 0;
            it.iconTextColor = Item.AUTO;
        }
        for (int id : s.widgets) {
            s.widgetBg.put(id, Item.AUTO);
            s.widgetText.put(id, Item.AUTO);
        }
        Apps.clearCache();
    }

    private void showSectionAppearance(final Section s) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Appearance").rebuild(new Runnable() {
            @Override public void run() { showSectionAppearance(s); }
        });
        m.add("Text colour (all items): " + (s.textColor == 0 ? "Auto" : "set") + "…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Text colour (section)", s.textColor, new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        s.textColor = color == Dialogs.TRANSPARENT_TILE ? 0 : color;
                        for (Item it : store.items) if (s.id.equals(it.section)) it.textColor = 0;
                        s.widgetText.clear();
                        store.save();
                        rebuildGrid("sec:" + s.id);
                    }
                });
            }
        });
        m.add("Header colour: " + (s.headerColor == 0 ? "Auto" : "set") + "…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Header colour", s.headerColor, new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        s.headerColor = color == Dialogs.TRANSPARENT_TILE ? 0 : color;
                        store.save();
                        rebuildGrid("sec:" + s.id);
                    }
                });
            }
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
        m.add("Overflow: " + (s.overflow == 1 ? "scroll sideways" : "wrap to rows"), new Runnable() {
            @Override public void run() {
                s.overflow = s.overflow == 1 ? 0 : 1;
                store.save();
                rebuildGrid("sec:" + s.id);
            }
        });
        if (s.overflow == 1) {
            m.add("Rows when scrolling (" + s.rows + ")…", new Runnable() {
                @Override public void run() {
                    Dialogs.Menu rm = new Dialogs.Menu(MainActivity.this, "Rows");
                    for (int n = 1; n <= 6; n++) {
                        final int rr = n;
                        rm.add(n + (n == s.rows ? "  ✓" : ""), new Runnable() {
                            @Override public void run() {
                                s.rows = rr;
                                store.save();
                                rebuildGrid("sec:" + s.id);
                            }
                        });
                    }
                    rm.show();
                }
            });
        }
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
                        if (color == 0) allAuto(s);
                        store.save();
                        rebuildGrid("sec:" + s.id);
                    }
                });
            }
        });
        m.add("Section background: " + (s.bgColor == 0 ? "none" : s.bgColor == Item.AUTO ? "auto" : "colour") + "…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Section background", s.bgColor, new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        s.bgColor = color == 0 ? Item.AUTO : (color == Dialogs.TRANSPARENT_TILE ? 0 : color);
                        if (color == 0) allAuto(s);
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

    /** True when v is inside ancestor (or is it). */
    private static boolean isInside(View v, View ancestor) {
        while (v != null) {
            if (v == ancestor) return true;
            android.view.ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return false;
    }


    /** Auto colour for a view: the background behind it, a step lighter toward the text colour. */
    /** The Auto fill: the background colour moved toward whatever contrasts with it, so it never looks see-through. */
    static int autoFill(int behind) {
        return lighten(behind, Theme.onColor(behind), 0.24f);
    }

    private int autoAt(View v) {
        return autoFill(background.colour());
    }

    /** Mixes c toward another colour by t (0 = c, 1 = toward). */
    static int lighten(int c, int toward, float t) {
        int r = (int) (((c >> 16) & 0xFF) + (((toward >> 16) & 0xFF) - ((c >> 16) & 0xFF)) * t);
        int g = (int) (((c >> 8) & 0xFF) + (((toward >> 8) & 0xFF) - ((c >> 8) & 0xFF)) * t);
        int b = (int) ((c & 0xFF) + ((toward & 0xFF) - (c & 0xFF)) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private boolean wrapOn(android.view.ViewParent p) {
        Object tg = ((View) p).getTag();
        Section sx = tg == null ? null : store.section(String.valueOf(tg));
        return sx != null && sx.wrap;
    }

    /** The first tile or widget under the tabs (not in the status bar). */
    private View firstGridFocusable() {
        for (View v : focusables) if (!isInside(v, statusBar)) return v;
        return null;
    }

    /** The nearest focusable to the left/right in the same row, or null. */
    private View sameRowNeighbour(Mosaic g, View f, boolean left) {
        Mosaic.LP fl = (Mosaic.LP) f.getLayoutParams();
        View best = null;
        int bestCol = left ? -1 : Integer.MAX_VALUE;
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            if (v == f || !v.isFocusable()) continue;
            Mosaic.LP lp = (Mosaic.LP) v.getLayoutParams();
            if (lp.row != fl.row) continue;
            if (left ? (lp.col < fl.col && lp.col > bestCol) : (lp.col > fl.col && lp.col < bestCol)) {
                bestCol = lp.col;
                best = v;
            }
        }
        return best;
    }

    /** The leftmost (or rightmost) focusable in the same row, for wrapping. */
    private View wrapRow(Mosaic g, View f, boolean toRight) {
        int row = ((Mosaic.LP) f.getLayoutParams()).row;
        View best = null;
        int bestCol = toRight ? -1 : Integer.MAX_VALUE;
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            Mosaic.LP lp = (Mosaic.LP) v.getLayoutParams();
            if (lp.row != row || !v.isFocusable()) continue;
            if (toRight ? lp.col > bestCol : lp.col < bestCol) {
                bestCol = lp.col;
                best = v;
            }
        }
        return best == f ? null : best;
    }

    /** The TV guide has no public intent; the remote's key code is sent through Shizuku (see the tile's Remote key). */
    private boolean trimmed;
    private String trimFocus;

    private void trim() {
        if (isChangingConfigurations() || isFinishing()) return;
        trimFocus = focusedKey();
        trimmed = true;
        getSharedPreferences("resume", MODE_PRIVATE).edit().putString("focus", trimFocus).commit();
        content.removeAllViews();
        statusBar.removeAllViews();
        tiles.clear();
        focusables.clear();
        widgetFrames.clear();
        liveHosts.clear();
        autoApply.clear();
        background.release();
        Apps.clearCache();
        Runtime.getRuntime().gc();
    }

    private Item captureKeyFor;
    private String actionFor; // tile whose action is being picked with the shortcut menus (null = adding a shortcut)

    private void setAction(String action) {
        Item it = store.find(actionFor);
        actionFor = null;
        if (it == null) return;
        it.action = action;
        store.save();
        flyout.dismiss();
        rebuildGrid(it.key);
    }

    /** What a built-in tile does when tapped: press a remote key, or pick an app or screen (or go back to the default). */
    private void showActionChooser(final Item it) {
        Dialogs.Menu m = new Dialogs.Menu(this, it.displayLabel());
        if ("bi:guide".equals(it.kind())) {
            m.addClose("Open the TV guide", new Runnable() {
                @Override public void run() {
                    it.action = "guide:";
                    store.save();
                    openGuide();
                }
            });
        }
        m.addClose("Press a remote key…", new Runnable() {
            @Override public void run() {
                captureKeyFor = it;
                Dialogs.toast(MainActivity.this, "Press the remote key to use (Back cancels)");
            }
        });
        m.add("Pick an app, screen or shortcut…", new Runnable() {
            @Override public void run() {
                actionFor = it.key;
                pickShortcutCreator();
            }
        });
        if (it.action != null) {
            m.addClose("Back to the default", new Runnable() {
                @Override public void run() {
                    it.action = null;
                    store.save();
                    rebuildGrid(it.key);
                }
            });
        }
        m.show();
    }


    /** Runs a built-in tile's action: "key:N" sends a key through Shizuku, "intent:URI" opens an activity. */
    private void runAction(String a) {
        try {
            if (a.equals("guide:") || a.equals("key:172")) { // an injected guide key is ignored on Fire TV
                openGuide();
            } else if (a.startsWith("key:")) {
                if (shizukuReady()) shell("input keyevent " + a.substring(4), "Sent");
            } else if (a.startsWith("shell:")) {
                String c = a.substring(6);
                if (shizukuReady() && c.indexOf('\'') < 0) shell("am start -n '" + c + "'", "Opened");
            } else if (a.startsWith("sc:") && Build.VERSION.SDK_INT >= 25) {
                String[] p = a.substring(3).split("\n", 2);
                ((LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE)).startShortcut(p[0], p[1], null, null, Process.myUserHandle());
            } else if (a.startsWith("intent:")) {
                Intent i = Intent.parseUri(a.substring(7), 0);
                startActivity(i);
            }
        } catch (Exception e) {
            Dialogs.toast(this, "That action isn't available on this device");
        }
    }

    /** Fire TV's guide screen, else the standard Android TV "view programmes / channels" requests. */
    private void openVpnSettings() {
        HeaderView.launchFirst(this, new Intent(Settings.ACTION_VPN_SETTINGS), new Intent(Settings.ACTION_WIRELESS_SETTINGS));
    }

    private boolean openApp(String pkg) {
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        startActivity(i);
        return true;
    }

    /** The only installed VPN app, or (with Shizuku) the one whose VPN service is running; else VPN settings. */
    private void openVpn() {
        final List<ComponentName> apps = new ArrayList<>();
        for (ResolveInfo r : getPackageManager().queryIntentServices(new Intent("android.net.VpnService"), 0)) {
            apps.add(new ComponentName(r.serviceInfo.packageName, r.serviceInfo.name));
        }
        if (!HeaderView.vpnOn || apps.isEmpty()) {
            openVpnSettings();
        } else if (apps.size() == 1) {
            if (!openApp(apps.get(0).getPackageName())) openVpnSettings();
        } else if (ShizukuHelper.ready()) {
            ShizukuHelper.exec("dumpsys activity services", new ShizukuHelper.Result() {
                @Override public void done(String out) {
                    for (ComponentName c : apps) {
                        if ((out.contains(c.flattenToShortString() + "}") || out.contains(c.flattenToString() + "}"))
                                && openApp(c.getPackageName())) return;
                    }
                    openVpnSettings();
                }
            });
        } else {
            openVpnSettings();
        }
    }

    private void openGuide() {
        final String amazon = "com.amazon.tv.livetv/.GuideWrapperActivity";
        Intent[] tries = {
                new Intent().setClassName("com.amazon.tv.livetv", "com.amazon.tv.livetv.GuideWrapperActivity"),
                new Intent(Intent.ACTION_VIEW, android.media.tv.TvContract.Programs.CONTENT_URI),
                new Intent(Intent.ACTION_VIEW, android.media.tv.TvContract.Channels.CONTENT_URI)
        };
        for (Intent i : tries) {
            try {
                startActivity(i);
                return;
            } catch (SecurityException e) { // there, but not open to apps: start it from the shell
                if (ShizukuHelper.ready()) {
                    shell("am start -n " + amazon, "Guide");
                    return;
                }
            } catch (Exception ignored) {
            }
        }
        Dialogs.toast(this, "No TV guide found on this device");
    }

    private void sendGuideKey(Item it) {
        if (!shizukuReady()) return;
        shell("input keyevent " + it.keyCode, "Sent");
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            Dialogs.toast(this, url);
        }
    }

    private void showLauncherMenu() {
        if (panel.isShown()) closePanel();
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
                else if (!on && !Notifs.connected) Dialogs.toast(MainActivity.this, "Popups need notification access (Permissions & Shizuku)");
            }
        });
        m.add("Include quiet notifications: " + (HeadsUp.includeQuiet(this) ? "on" : "off"), new Runnable() {
            @Override public void run() { HeadsUp.setIncludeQuiet(MainActivity.this, !HeadsUp.includeQuiet(MainActivity.this)); }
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
        m.add("Notification access: " + (Notifs.connected ? "on" : "off"), new Runnable() {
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
        m.add("Recents tracking: " + (Notifs.recents ? "on" : "off"), new Runnable() {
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
        if (Notifs.recents) {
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
        if (store.bgCredit != null) {
            final String[] cr = store.bgCredit.split("\n", 2);
            m.add("Photo by " + cr[0] + "  ·  open on Unsplash", new Runnable() {
                @Override public void run() { openUrl(cr.length > 1 ? cr[1] : "https://unsplash.com"); }
            });
        }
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
            return j.optString("author", "unknown") + "\n" + j.optString("url", "https://unsplash.com");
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
        final String p = path;
        importBackground(type, new Source() {
            @Override public InputStream open() throws IOException {
                return openAny(p);
            }
        });
    }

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
        Dialogs.Menu m = new Dialogs.Menu(this, label).rebuild(new Runnable() {
            @Override public void run() { showWidgetMenu(s, id); }
        });
        if (li != null) {
            m.add("Open app", new Runnable() {
                @Override public void run() { openPackage(li.pkg); }
            });
            m.addClose("App info", new Runnable() {
                @Override public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + li.pkg)));
                    } catch (Exception e) {
                        Dialogs.toast(MainActivity.this, "App info isn't available on this device");
                    }
                }
            });
        } else if (info != null) {
            m.add("Open app", new Runnable() {
                @Override public void run() { openWidgetApp(info); }
            });
            m.addClose("App info", new Runnable() {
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
        m.add("Appearance…", new Runnable() {
            @Override public void run() { showAppearance(look(s, id)); }
        });
        m.sep();
        m.addClose("Move (reorder)", new Runnable() {
            @Override public void run() { startWidgetMove(id); }
        });
        addMoveMenu(m, s, new MoveTo() {
            @Override public void to(Section to) { moveWidgetTo(s, id, to); }
        });
        m.addClose("Remove widget", new Runnable() {
            @Override public void run() { removeWidget(s, id); }
        });
        m.sep();
        m.add("Section settings…", new Runnable() {
            @Override public void run() { showSectionMenu(s); }
        });
        m.add("Launcher settings…", new Runnable() {
            @Override public void run() { showLauncherMenu(); }
        });
        if (li != null) {
            m.sep();
            m.addClose("Revoke permission", new Runnable() {
                @Override public void run() {
                    LiveTiles.revoke(MainActivity.this, li.pkg);
                    rebuildGrid("wid:" + id);
                }
            });
        }
        m.show();
    }


    private String shapeLabel(int shape) {
        return shape == 1 ? "square" : shape == 2 ? "circle" : "section default";
    }


    // -- resize & scale: Width / Height / Scale steppers, applied live behind the flyout

    /** Scale for a live tile: its chosen percentage, else shrink just enough to fit its declared size (never past 100%). */
    private float liveScaleFor(Section s, int id, int wpx, int hpx) {
        Integer pct = s.widgetScale.get(id);
        if (pct != null && pct > 0) return Math.max(0.25f, Math.min(2f, pct / 100f));
        LiveTiles.Info li = liveInfoFor(id);
        if (li == null) return 1f;
        int[] m = cellMetrics(s);
        int tm = UI.dp(this, 4);
        int minW = li.cols * m[0] - 4 * tm, minH = (li.rows - 1) * m[1] + m[3];
        float f = 1f;
        if (minW > 0) f = Math.min(f, wpx / (float) minW);
        if (minH > 0) f = Math.min(f, hpx / (float) minH);
        return Math.max(0.5f, Math.min(1f, f));
    }

    /** The colour behind v: the launcher background there, under the section's own background if it has one. */
    private int backdrop(Section s, View grid, View v) {
        int under = background.colour();
        if (s.bgColor == 0) return under;
        return over(s.bgColor == Item.AUTO ? autoFill(under) : s.bgColor, under);
    }

    /** top (with its alpha) painted over an opaque colour. */
    static int over(int top, int under) {
        return lighten(under, top | 0xFF000000, (top >>> 24) / 255f);
    }

    /** Holds every text in a widget at one colour, for as long as the widget is on screen. */
    private void keepTextColour(final Section s, final int id, final View frame) {
        final Integer own = s.widgetText.get(id), shadow = s.widgetShadow.get(id);
        final Integer chosen = own != null ? own : (s.textColor != 0 ? Integer.valueOf(s.textColor) : null);
        if (chosen == null && shadow == null) return;
        final android.view.ViewTreeObserver.OnPreDrawListener paint = new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                int colour = chosen == null ? 0 : chosen;
                if (colour == Item.AUTO) { // readable on the widget's fill, or on what's behind it
                    int under = backdrop(s, null, frame);
                    Integer fill = s.widgetBg.get(id);
                    if (fill != null) under = over(fill == Item.AUTO ? autoFill(under) : fill, under);
                    colour = PlainText.highContrast ? 0xFFFFFFFF : Theme.onColor(under);
                }
                if (chosen != null) paintText(frame, colour);
                if (shadow != null) shade(frame, shadow == 1, null);
                return true;
            }
        };
        frame.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnPreDrawListener(paint); }
            @Override public void onViewDetachedFromWindow(View v) { v.getViewTreeObserver().removeOnPreDrawListener(paint); }
        });
    }

    /**
     * A soft dark shadow behind light text. Dark text never gets one (a light shadow reads as a white outline).
     * Only touches views that need it, so it doesn't redraw forever.
     */
    static void shade(View v, boolean on, View skip) {
        if (v == skip) return;
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            boolean light = Theme.onColor(t.getCurrentTextColor() | 0xFF000000) != 0xFFFFFFFF;
            float d = t.getResources().getDisplayMetrics().density;
            if (on && light) {
                if (t.getShadowRadius() == 0 || t.getShadowColor() != 0xB0000000) t.setShadowLayer(2 * d, 0, d, 0xB0000000);
            } else if (t.getShadowRadius() != 0) {
                t.setShadowLayer(0, 0, 0, 0);
            }
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) shade(g.getChildAt(i), on, skip);
        }
    }

    private static void paintText(View v, int colour) {
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            if (t.getCurrentTextColor() != colour) t.setTextColor(colour);
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) paintText(g.getChildAt(i), colour);
        }
    }

    /** Aligns a live tile's content inside its full area, when its root layout supports it. */
    private static void alignContent(View root, int code) {
        int h = code / 3, v = code % 3;
        int g = (h == 0 ? Gravity.START : h == 2 ? Gravity.END : Gravity.CENTER_HORIZONTAL)
                | (v == 0 ? Gravity.TOP : v == 2 ? Gravity.BOTTOM : Gravity.CENTER_VERTICAL);
        if (root instanceof android.widget.LinearLayout) ((android.widget.LinearLayout) root).setGravity(g);
        else if (root instanceof android.widget.RelativeLayout) ((android.widget.RelativeLayout) root).setGravity(g);
    }

    private int effectiveScalePct(Section s, int id, AppWidgetProviderInfo info) {
        if (id < 0) {
            int[] m = cellMetrics(s), sp = widgetSpan(s, id, null);
            int tm = UI.dp(this, 4);
            return Math.round(liveScaleFor(s, id, sp[0] * m[0] - 4 * tm, (sp[1] - 1) * m[1] + m[3]) * 100);
        }
        if (info == null) return 100;
        int[] m = cellMetrics(s), sp = widgetSpan(s, id, info);
        int tm = UI.dp(this, 4);
        return Math.round(widgetScaleFor(s, id, info, sp[0] * m[0] - 4 * tm, (sp[1] - 1) * m[1] + m[3]) * 100);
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
        final PackageManager pm = getPackageManager();
        Dialogs.Menu m = new Dialogs.Menu(this, "Add to " + (s.name.isEmpty() ? "section" : s.name));
        m.addIcon("Spacer", null, new Runnable() {
            @Override public void run() {
                Item sp = store.addSpacer(s);
                store.save();
                rebuildGrid(sp.key);
            }
        });
        m.sep();
        for (final String[] d : Store.BUILTINS) {
            m.addIcon(d[1] + "  (built-in tile)", Apps.builtinPreview(this, d[0]), new Runnable() {
                @Override public void run() {
                    Item made = store.addBuiltin(s, d);
                    store.save();
                    rebuildGrid(made.key);
                }
            });
        }
        m.sep();
        for (final LiveTiles.Info li : LiveTiles.discover(this)) {
            Drawable ic = null;
            try {
                ic = Apps.small(this, pm.getApplicationIcon(li.pkg), Apps.MENU_PX);
            } catch (Exception ignored) {
            }
            m.addIcon(li.label + "  (live tile · " + li.appLabel + ")", ic, new Runnable() {
                @Override public void run() { approveAndAddLive(s, li); }
            });
        }
        m.sep();
        boolean systemOk = host != null && awm != null && pm.hasSystemFeature(PackageManager.FEATURE_APP_WIDGETS);
        List<AppWidgetProviderInfo> ps = null;
        if (systemOk) {
            try {
                ps = awm.getInstalledProviders();
            } catch (Throwable t) {
                ps = null;
            }
        }
        if (ps != null) {
            for (final AppWidgetProviderInfo p : ps) {
                Drawable ic = null;
                try {
                    ic = Apps.small(this, pm.getApplicationIcon(p.provider.getPackageName()), Apps.MENU_PX);
                } catch (Exception ignored) {
                }
                m.addIcon(p.loadLabel(pm) + "  (" + p.provider.getPackageName() + ")", ic, new Runnable() {
                    @Override public void run() {
                        pendingSection = s;
                        beginBind(p);
                    }
                });
            }
        }
        m.show();
    }

    // ------------------------------------------------------------------ live tiles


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
        float scale = liveScaleFor(s, id, wpx, hpx);
        int lw = Math.round(wpx / scale), lh = Math.round(hpx / scale);
        FrameLayout host = new FrameLayout(this);
        host.setPivotX(0f);
        host.setPivotY(0f);
        host.setScaleX(scale);
        host.setScaleY(scale);
        final Section sec = s;
        WidgetFrame w = new WidgetFrame(this, widgetRadiusPx(s, id, cs * m[0] / 2), new Runnable() {
            @Override public void run() { liveCta(id); }
        }, new Runnable() {
            @Override public void run() { showWidgetMenu(sec, id); }
        });
        w.setTag("wid:" + id);
        w.setMoving(id == movingWidget);
        Integer wbg = s.widgetBg.get(id);
        if (wbg != null && wbg == Item.AUTO) {
            w.setFill(UI.CARD);
            final WidgetFrame wf = w;
            autoApply.add(new Runnable() {
                @Override public void run() { wf.setFill(autoFill(backdrop(s, null, wf))); }
            });
        } else if (wbg != null) {
            w.setFill(wbg);
        }
        final int code = s.widgetAlign.containsKey(id) ? s.widgetAlign.get(id) : 4;
        if (code != 4) {
            host.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                @Override public void onChildViewAdded(View parent, View child) { alignContent(child, code); }
                @Override public void onChildViewRemoved(View parent, View child) { }
            });
        }
        w.addView(host, new FrameLayout.LayoutParams(lw, lh, Gravity.TOP | Gravity.START));
        keepTextColour(s, id, w);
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
        LauncherApp.waiting = false;
        if (req == REQ_BIND) {
            if (res == RESULT_OK) configureOrAdd();
            else abortWidget();
        } else if (req == REQ_CONFIG) {
            if (res == RESULT_OK) commitWidget();
            else abortWidget();
        } else if (req == REQ_CREATE_SC) {
            if (res == RESULT_OK && data != null && actionFor != null) {
                Intent target = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT);
                if (target != null) setAction("intent:" + target.toUri(0));
                else actionFor = null;
            } else if (res == RESULT_OK && data != null) {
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
                if (actionFor != null) {
                    setAction("intent:" + target.toUri(0));
                    return;
                }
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
