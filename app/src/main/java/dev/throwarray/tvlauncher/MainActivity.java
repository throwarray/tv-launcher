package dev.throwarray.tvlauncher;

import android.Manifest;
import android.app.Activity;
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
import android.content.pm.LauncherApps;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ShortcutInfo;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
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
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity implements Flyout.Host {
    private static final int REQ_BIND = 11, REQ_CONFIG = 12, REQ_PICK_BG = 13, REQ_STORAGE = 14;
    private static final int[] RADIUS_CHOICES = {0, 4, 8, 10, 14, 20, 28};
    private static final int HOST_ID = 4242;
    private static final int[] COL_CHOICES = {2, 3, 4, 5, 6, 7, 8, 10};

    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private String currentGroup = Store.ALL;
    private String openFolder;          // key of the folder being viewed, or null

    private LinearLayout mainCol;
    private HeaderView header;
    private LinearLayout tabs;
    private ScrollView gridScroll;
    private LinearLayout content;
    private final List<Tile> tiles = new ArrayList<>();
    private NotifPanel panel;
    private Flyout flyout;
    private Background background;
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
        Apps.sync(this, store);
        ShizukuHelper.init(this);
        try {
            awm = AppWidgetManager.getInstance(this);
            host = new AppWidgetHost(this, HOST_ID);
        } catch (Throwable t) {
            host = null;
        }
        buildUi();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addDataScheme("package");
        registerReceiver(pkgReceiver, f);
        NotifService.listeners.add(notifListener);
        refreshAll(null);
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
        try {
            unregisterReceiver(pkgReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent i) { // HOME pressed
        super.onNewIntent(i);
        movingKey = null;
        openFolder = null;
        flyout.dismiss();
        if (panel.isShown()) closePanel();
        gridScroll.scrollTo(0, 0);
        rebuildGrid(null);
        focusFirstTile();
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
            @Override public void run() { openSystemSettings(); }
        }, new Runnable() {
            @Override public void run() { showLauncherMenu(); }
        });
        mainCol.addView(header, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabScroll.addView(tabs);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = UI.dp(this, 14);
        tp.bottomMargin = UI.dp(this, 6);
        mainCol.addView(tabScroll, tp);

        gridScroll = new ScrollView(this);
        gridScroll.setVerticalScrollBarEnabled(false);
        gridScroll.setClipChildren(false);
        gridScroll.setClipToPadding(false);
        gridScroll.setPadding(0, UI.dp(this, 8), 0, UI.dp(this, 8));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        gridScroll.addView(content, new ViewGroup.LayoutParams(-1, -2));
        mainCol.addView(gridScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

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
        if (!store.groups.contains(currentGroup)) currentGroup = Store.ALL;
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
            content.addView(back, bp);
            content.addView(buildGrid(s, store.itemsIn(s, openFolder, store.showHidden)));
        } else {
            List<Section> secs = store.sectionsIn(currentGroup);
            boolean anyHeaders = secs.size() > 1 || !secs.get(0).name.isEmpty();
            for (Section s : secs) {
                boolean headers = anyHeaders && s.showTitle;
                if (headers) content.addView(sectionHeader(s));
                View strip = widgetStrip(s);
                if (strip != null) content.addView(strip);
                List<Item> list = store.itemsIn(s, null, store.showHidden);
                if (list.isEmpty() && headers) {
                    TextView e = new TextView(this);
                    e.setText("Empty — use a tile's menu to move things here");
                    e.setTextColor(UI.DIM);
                    e.setTextSize(13);
                    e.setPadding(UI.dp(this, 10), UI.dp(this, 4), 0, UI.dp(this, 14));
                    content.addView(e);
                } else {
                    content.addView(buildGrid(s, list));
                }
            }
        }
        View target = null;
        if (focusKey != null) {
            for (Tile t : tiles) if (t.item.key.equals(focusKey)) target = t;
            if (target == null) {
                for (int i = 0; i < content.getChildCount(); i++) {
                    Object tag = content.getChildAt(i).getTag();
                    if (focusKey.equals(tag)) target = content.getChildAt(i);
                }
            }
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

    private GridLayout buildGrid(Section s, List<Item> list) {
        GridLayout g = new GridLayout(this);
        g.setColumnCount(s.cols);
        g.setClipChildren(false);
        g.setClipToPadding(false);
        int cw = cardWFor(s.cols), ch = cw * 9 / 16, m = UI.dp(this, 4);
        for (int i = 0; i < list.size(); i++) {
            final Item it = list.get(i);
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
            Tile t = new Tile(this, it, cw, ch, res, preview, badgeFor(it), it.key.equals(movingKey),
                    UI.dp(this, store.tileRadius), s.showLabels);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { launch(it); }
            });
            t.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    showTileMenu(it);
                    return true;
                }
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(i / s.cols), GridLayout.spec(i % s.cols, 1f));
            lp.width = 0;
            lp.setMargins(m, m, m, m);
            g.addView(t, lp);
            tiles.add(t);
        }
        return g;
    }

    private void focusFirstTile() {
        if (panel.isShown() || flyout.isOpen()) return;
        if (!tiles.isEmpty()) {
            tiles.get(0).requestFocus();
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
        if (f != null && f.getTag() instanceof String) return (String) f.getTag();
        return null;
    }

    // ------------------------------------------------------------------ keys / back

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int kc = e.getKeyCode();
        if (movingKey != null) {
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            switch (kc) {
                case KeyEvent.KEYCODE_DPAD_LEFT: if (down) moveBy(-1); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) moveBy(1); return true;
                case KeyEvent.KEYCODE_DPAD_UP: if (down) moveBy(-moveCols()); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: if (down) moveBy(moveCols()); return true;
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
            } else if (f != null && f.getTag() instanceof String && ((String) f.getTag()).startsWith("sec:")) {
                Section s = store.section(((String) f.getTag()).substring(4));
                if (s != null) showSectionMenu(s);
            } else {
                showLauncherMenu();
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onBackPressed() {
        if (flyout.isOpen()) flyout.dismiss();
        else if (panel.isShown()) closePanel();
        else if (openFolder != null) closeFolder();
        else focusFirstTile(); // a launcher never finishes
    }

    private int moveCols() {
        Item cur = store.find(movingKey);
        Section s = cur == null ? null : store.section(cur.section);
        return s == null ? Store.DEFAULT_COLS : s.cols;
    }

    private void startMove(Item it) {
        movingKey = it.key;
        moveStart = SystemClock.uptimeMillis();
        rebuildGrid(it.key);
        Dialogs.toast(this, "Move: use the D-pad, press OK when done");
    }

    private void moveBy(int step) {
        Item cur = store.find(movingKey);
        if (cur == null) return;
        Section s = store.section(cur.section);
        List<Item> list = store.itemsIn(s, cur.folder, store.showHidden);
        int i = list.indexOf(cur), j = i + step;
        if (i < 0 || j < 0 || j >= list.size()) return;
        store.swap(cur, list.get(j));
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
                Intent i = Intent.parseUri(it.intentUri, 0);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        } catch (Exception e) {
            Dialogs.toast(this, it.type == Item.SHORTCUT && it.shortcutId != null
                    ? "Couldn't start shortcut (launcher must be the default home app)"
                    : "Couldn't open " + it.displayLabel());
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
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Dialogs.toast(this, "No system settings activity found");
        }
    }

    // ------------------------------------------------------------------ tile menu

    private void showTileMenu(final Item it) {
        Dialogs.Menu m = new Dialogs.Menu(this, it.displayLabel());
        if (it.type == Item.FOLDER) {
            m.add("Open", new Runnable() {
                @Override public void run() { launch(it); }
            });
        } else if (it.pkg != null) {
            m.add("App info", new Runnable() {
                @Override public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + it.pkg)));
                    } catch (Exception e) {
                        Dialogs.toast(MainActivity.this, "App info isn't available on this device");
                    }
                }
            });
        }
        m.add("Rename", new Runnable() {
            @Override public void run() { renameTile(it); }
        });
        m.add("Move (reorder)", new Runnable() {
            @Override public void run() { startMove(it); }
        });
        if (it.type != Item.FOLDER) {
            final Section sec = store.section(it.section);
            if (it.folder != null || (sec != null && !store.foldersIn(sec).isEmpty())) {
                m.add("Move to folder…", new Runnable() {
                    @Override public void run() { moveToFolder(it); }
                });
            }
        }
        if (store.sectionsIn(it.group).size() > 1) {
            m.add("Move to section…", new Runnable() {
                @Override public void run() { moveToSection(it); }
            });
        }
        m.add("Move to group…", new Runnable() {
            @Override public void run() { moveToGroup(it); }
        });
        if (it.type != Item.FOLDER) {
            m.add("Icon style…", new Runnable() {
                @Override public void run() { iconStyle(it); }
            });
        }
        m.add("Tile colour…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Tile colour", new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        it.bg = color;
                        store.save();
                        rebuildGrid(it.key);
                    }
                });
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
        if (it.type != Item.FOLDER) {
            m.add("Reset tile", new Runnable() {
                @Override public void run() {
                    it.label = null;
                    it.iconMode = Item.MODE_AUTO;
                    it.bg = 0;
                    store.save();
                    rebuildGrid(it.key);
                }
            });
        }
        m.add("Section settings…", new Runnable() {
            @Override public void run() {
                Section sc = store.section(it.section);
                if (sc != null) showSectionMenu(sc);
            }
        });
        m.sep();
        if (it.type == Item.APP) {
            m.add("App shortcuts…", new Runnable() {
                @Override public void run() { showAppShortcuts(it); }
            });
            m.add("Shizuku actions…", new Runnable() {
                @Override public void run() { shizukuMenu(it); }
            });
        }
        m.sep();
        if (it.type == Item.SHORTCUT) {
            m.add("Delete shortcut", new Runnable() {
                @Override public void run() {
                    Dialogs.confirm(MainActivity.this, "Delete shortcut", "Remove \"" + it.displayLabel() + "\"?",
                            new Runnable() {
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
            m.add("Delete folder", new Runnable() {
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

    private void moveToSection(final Item it) {
        Dialogs.Menu m = new Dialogs.Menu(this, "Move to section");
        for (final Section s : store.sectionsIn(it.group)) {
            if (s.id.equals(it.section) && it.folder == null) continue;
            m.add(s.name.isEmpty() ? "Main" : s.name, new Runnable() {
                @Override public void run() {
                    store.moveItem(it, s);
                    store.save();
                    rebuildGrid(it.key);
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
                        boolean ok = Apps.addShortcut(MainActivity.this, store, si);
                        Dialogs.toast(MainActivity.this, ok ? "Added to All Apps" : "Already added");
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
        m.add("Sections…", new Runnable() {
            @Override public void run() {
                selectGroup(g);
                Dialogs.Menu sm = new Dialogs.Menu(MainActivity.this, "Sections in " + g);
                for (final Section s : store.sectionsIn(g)) {
                    sm.add(s.name.isEmpty() ? "Main" : s.name, new Runnable() {
                        @Override public void run() { showSectionMenu(s); }
                    });
                }
                sm.show();
            }
        });
        m.add("New section", new Runnable() {
            @Override public void run() { newSection(g); }
        });
        if (!g.equals(Store.ALL)) {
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
                    Dialogs.confirm(MainActivity.this, "Delete group",
                            "Tiles in \"" + g + "\" move back to All Apps.", new Runnable() {
                                @Override public void run() {
                                    for (int id : store.removeGroup(g)) {
                                        if (host != null) host.deleteAppWidgetId(id);
                                    }
                                    store.save();
                                    currentGroup = Store.ALL;
                                    openFolder = null;
                                    refreshAll(null);
                                }
                            });
                }
            });
        }
        m.show();
    }

    private void showSectionMenu(final Section s) {
        Dialogs.Menu m = new Dialogs.Menu(this, s.name.isEmpty() ? "Section" : s.name);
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
        m.add("Tiles per row (" + s.cols + ")…", new Runnable() {
            @Override public void run() {
                Dialogs.Menu cm = new Dialogs.Menu(MainActivity.this, "Tiles per row");
                for (final int n : COL_CHOICES) {
                    cm.add(n + (n == s.cols ? "  ✓" : "") + (n <= 4 ? "  (large)" : ""), new Runnable() {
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
        m.add("Section title: " + (s.showTitle ? "shown" : "hidden"), new Runnable() {
            @Override public void run() {
                s.showTitle = !s.showTitle;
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
        m.sep();
        m.add("Add widget", new Runnable() {
            @Override public void run() { addWidget(s); }
        });
        m.add("New folder", new Runnable() {
            @Override public void run() { newFolder(s); }
        });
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
        if (store.sectionsIn(s.group).size() > 1) {
            m.add("Delete section", new Runnable() {
                @Override public void run() {
                    Dialogs.confirm(MainActivity.this, "Delete section",
                            "Its tiles move to another section in this group.", new Runnable() {
                                @Override public void run() {
                                    for (int id : store.removeSection(s)) {
                                        if (host != null) host.deleteAppWidgetId(id);
                                    }
                                    store.save();
                                    refreshAll(null);
                                }
                            });
                }
            });
        }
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

    private void showLauncherMenu() {
        Dialogs.Menu m = new Dialogs.Menu(this, "Launcher");
        m.add("New group", new Runnable() {
            @Override public void run() { newGroup(); }
        });
        m.add("New section", new Runnable() {
            @Override public void run() { newSection(currentGroup); }
        });
        m.add("New folder", new Runnable() {
            @Override public void run() {
                withSection("New folder in…", new SectionCb() {
                    @Override public void on(Section s) { newFolder(s); }
                });
            }
        });
        m.add("Add widget", new Runnable() {
            @Override public void run() {
                withSection("Add widget to…", new SectionCb() {
                    @Override public void on(Section s) { addWidget(s); }
                });
            }
        });
        m.sep();
        m.add(store.showHidden ? "Hide hidden tiles" : "Show hidden tiles", new Runnable() {
            @Override public void run() {
                store.showHidden = !store.showHidden;
                store.save();
                rebuildGrid(null);
                focusFirstTile();
            }
        });
        m.add("Background…", new Runnable() {
            @Override public void run() { showBackgroundMenu(); }
        });
        m.add("Tile corner radius (" + store.tileRadius + ")…", new Runnable() {
            @Override public void run() { showRadiusMenu(); }
        });
        m.sep();
        m.add("Notification access: " + (NotifService.instance != null ? "on" : "off"), new Runnable() {
            @Override public void run() { grantNotificationAccess(); }
        });
        m.add("Shizuku: " + ShizukuHelper.statusText(), new Runnable() {
            @Override public void run() {
                String msg = ShizukuHelper.prepare();
                Dialogs.toast(MainActivity.this, msg == null ? "Shizuku is connected" : msg);
            }
        });
        m.add("Widget permission (Shizuku)", new Runnable() {
            @Override public void run() {
                grantWidgetBind(new ShizukuHelper.Result() {
                    @Override public void done(String out) {
                        showInfo("Widget permission", out + "\n\n(\"ok\" = accepted.) Try adding a widget now.");
                    }
                });
            }
        });
        m.add("Make default home (Shizuku)", new Runnable() {
            @Override public void run() {
                if (shizukuReady()) {
                    shell("pm set-home-activity " + getPackageName() + "/" + MainActivity.class.getName(),
                            "Requested; press Home to check");
                }
            }
        });
        m.show();
    }

    private void showInfo(String title, String msg) {
        Dialogs.builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show();
    }

    // ------------------------------------------------------------------ look: background, corner radius

    private void showRadiusMenu() {
        Dialogs.Menu m = new Dialogs.Menu(this, "Tile corner radius");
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
        Dialogs.Menu m = new Dialogs.Menu(this, "Background");
        m.add("Solid colour…", new Runnable() {
            @Override public void run() {
                Dialogs.colors(MainActivity.this, "Background colour", new Dialogs.ColorCb() {
                    @Override public void on(int color) {
                        if (color == 0 || color == Dialogs.TRANSPARENT_TILE) {
                            store.bgType = 0;
                        } else {
                            store.bgType = 1;
                            store.bgColor = color | 0xFF000000;
                        }
                        store.save();
                        background.apply(store);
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
                            background.apply(store);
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
                store.save();
                background.apply(store);
            }
        });
        m.show();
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
        if (req == REQ_STORAGE && pendingBgPath != null) {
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
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type == 2 ? "image/*" : "video/*");
        try {
            startActivityForResult(i, REQ_PICK_BG);
        } catch (ActivityNotFoundException e) {
            Dialogs.toast(this, "No file picker on this device. Use the file path option.");
        }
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
                        store.save();
                        background.apply(store);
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

    private View widgetStrip(final Section s) {
        if (host == null || awm == null || s.widgets.isEmpty()) return null;
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        boolean any = false;
        for (final int id : new ArrayList<>(s.widgets)) {
            AppWidgetProviderInfo info = awm.getAppWidgetInfo(id);
            if (info == null) continue;
            AppWidgetHostView hv;
            try {
                hv = host.createView(this, id, info);
            } catch (Throwable t) {
                continue;
            }
            hv.setAppWidget(id, info);
            FrameLayout w = new FrameLayout(this);
            w.setFocusable(true);
            w.setClickable(true);
            w.setBackground(UI.rect(0, UI.dp(this, 8), UI.dp(this, 2), 0));
            w.addView(hv, new FrameLayout.LayoutParams(-1, -1));
            w.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean f) {
                    v.setBackground(UI.rect(0, UI.dp(MainActivity.this, 8), UI.dp(MainActivity.this, 2), f ? UI.TEXT : 0));
                }
            });
            w.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { removeWidget(s, id); } // OK on a widget = remove prompt
            });
            int wpx = Math.max(UI.dp(this, 160), Math.min(info.minWidth, UI.dp(this, 480)));
            int hpx = Math.max(UI.dp(this, 90), Math.min(info.minHeight, UI.dp(this, 200)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(wpx, hpx);
            lp.rightMargin = UI.dp(this, 8);
            bar.addView(w, lp);
            any = true;
        }
        if (!any) return null;
        HorizontalScrollView sv = new HorizontalScrollView(this);
        sv.setHorizontalScrollBarEnabled(false);
        sv.addView(bar);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = UI.dp(this, 4);
        lp.bottomMargin = UI.dp(this, 4);
        sv.setLayoutParams(lp);
        return sv;
    }

    private void removeWidget(final Section s, final int id) {
        Dialogs.confirm(this, "Widget", "Remove this widget?", new Runnable() {
            @Override public void run() {
                s.widgets.remove(Integer.valueOf(id));
                if (host != null) host.deleteAppWidgetId(id);
                store.save();
                rebuildGrid("sec:" + s.id);
                focusFirstTile();
            }
        });
    }

    private void addWidget(final Section s) {
        if (host == null || awm == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_APP_WIDGETS)) {
            Dialogs.toast(this, "This device doesn't support app widgets");
            return;
        }
        final List<AppWidgetProviderInfo> ps;
        try {
            ps = awm.getInstalledProviders();
        } catch (Throwable t) {
            Dialogs.toast(this, "Couldn't list widgets on this device");
            return;
        }
        if (ps == null || ps.isEmpty()) {
            Dialogs.toast(this, "No widgets are installed");
            return;
        }
        PackageManager pm = getPackageManager();
        Dialogs.Menu m = new Dialogs.Menu(this, "Add widget");
        for (final AppWidgetProviderInfo p : ps) {
            m.add(p.loadLabel(pm) + "  (" + p.provider.getPackageName() + ")", new Runnable() {
                @Override public void run() {
                    pendingSection = s;
                    beginBind(p);
                }
            });
        }
        m.show();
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
