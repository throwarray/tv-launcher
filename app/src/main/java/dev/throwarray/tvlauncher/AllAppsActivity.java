package dev.throwarray.tvlauncher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Every launchable app as a grid. Each tile shows focus, its notification count, and a small green dot when the app
 * is running (needs Shizuku). OK opens; long-press or Menu gives Open, Stop app, Remove from list and App info.
 * Exported: adb shell am start -a dev.throwarray.tvlauncher.action.ALL_APPS
 */
public class AllAppsActivity extends Activity {
    private static final int COLS = 6;
    private final List<ResolveInfo> apps = new ArrayList<>();
    private final Set<String> running = new HashSet<>();
    private ScrollView scroll;
    private GridLayout grid;
    private int focusIdx;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.apply(new Store(this));
        ShizukuHelper.init(this);
        loadApps();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UI.BG);
        int pad = UI.dp(this, 48);
        root.setPadding(pad, UI.dp(this, 32), pad, UI.dp(this, 16));

        TextView title = new TextView(this);
        title.setText("All apps");
        title.setTextColor(UI.TEXT);
        title.setTextSize(26);
        root.addView(title);

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, UI.dp(this, 24), 0, UI.dp(this, 24));
        grid = new GridLayout(this);
        grid.setColumnCount(COLS);
        scroll.addView(grid, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        rebuild();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshRunning();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            View f = getCurrentFocus();
            if (f != null && f.getTag() instanceof ResolveInfo) {
                quickMenu((ResolveInfo) f.getTag());
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    private void loadApps() {
        apps.clear();
        PackageManager pm = getPackageManager();
        List<ResolveInfo> all = new ArrayList<>();
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0));
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));
        Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : all) {
            if (seen.add(ri.activityInfo.packageName)) apps.add(ri);
        }
        Collections.sort(apps, new Comparator<ResolveInfo>() {
            @Override public int compare(ResolveInfo a, ResolveInfo b) {
                return String.valueOf(a.loadLabel(getPackageManager())).compareToIgnoreCase(
                        String.valueOf(b.loadLabel(getPackageManager())));
            }
        });
    }

    /** Which apps have a live process, via Shizuku. Without Shizuku nothing is marked as running. */
    private void refreshRunning() {
        if (!ShizukuHelper.ready()) {
            running.clear();
            rebuild();
            return;
        }
        ShizukuHelper.exec("ps -A -o NAME 2>/dev/null || ps", new ShizukuHelper.Result() {
            @Override public void done(String out) {
                running.clear();
                running.addAll(Recents.parseProcs(out));
                rebuild();
            }
        });
    }

    /** Re-creates the grid, keeping the focus on the same position. */
    private void rebuild() {
        grid.removeAllViews();
        int cellW = (getResources().getDisplayMetrics().widthPixels - 2 * UI.dp(this, 48)) / COLS;
        for (int i = 0; i < apps.size(); i++) {
            View c = cell(apps.get(i), i);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(i / COLS), GridLayout.spec(i % COLS, 1f));
            lp.width = cellW - 2 * UI.dp(this, 8);
            lp.setMargins(UI.dp(this, 8), UI.dp(this, 8), UI.dp(this, 8), UI.dp(this, 8));
            grid.addView(c, lp);
        }
        if (grid.getChildCount() > 0) {
            grid.getChildAt(Math.min(focusIdx, grid.getChildCount() - 1)).requestFocus();
        }
    }

    private View cell(final ResolveInfo ri, final int idx) {
        final String pkg = ri.activityInfo.packageName;
        final int radius = UI.dp(this, 12);
        final GradientDrawable ring = UI.rect(UI.CARD, radius, 0, 0);

        FrameLayout cell = new FrameLayout(this);
        cell.setFocusable(true);
        cell.setClickable(true);
        cell.setBackground(ring);
        cell.setTag(ri);
        cell.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View f, boolean focused) {
                if (focused) {
                    focusIdx = idx;
                    f.post(new Runnable() {
                        @Override public void run() { scrollIntoView(f); }
                    });
                }
                ring.setStroke(focused ? UI.dp(AllAppsActivity.this, 3) : 0, UI.HIGHLIGHT);
                f.setScaleX(focused && f.getWidth() > 0 ? 1f + UI.dp(AllAppsActivity.this, 4) / (float) f.getWidth() : 1f);
                f.setScaleY(f.getScaleX());
                f.setZ(focused ? UI.dp(AllAppsActivity.this, 8) : 0);
            }
        });
        cell.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launch(ri); }
        });
        cell.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                quickMenu(ri);
                return true;
            }
        });

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(UI.dp(this, 8), UI.dp(this, 14), UI.dp(this, 8), UI.dp(this, 10));
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(Apps.small(this, ri.loadIcon(getPackageManager()), Apps.ICON_PX));
        col.addView(icon, new LinearLayout.LayoutParams(UI.dp(this, 56), UI.dp(this, 56)));
        TextView label = new TextView(this);
        label.setText(ri.loadLabel(getPackageManager()));
        label.setTextColor(UI.TEXT);
        label.setTextSize(12);
        label.setSingleLine(true);
        label.setGravity(Gravity.CENTER);
        col.addView(label, new LinearLayout.LayoutParams(-1, -2));
        cell.addView(col, new FrameLayout.LayoutParams(-1, -1));

        int n = NotifService.countFor(pkg);
        if (n > 0) {
            TextView badge = new TextView(this);
            badge.setText(n > 99 ? "99+" : String.valueOf(n));
            badge.setTextColor(UI.TEXT);
            badge.setTextSize(11);
            badge.setGravity(Gravity.CENTER);
            badge.setMinWidth(UI.dp(this, 20));
            badge.setPadding(UI.dp(this, 5), UI.dp(this, 1), UI.dp(this, 5), UI.dp(this, 1));
            badge.setBackground(UI.rect(0xFFE53935, UI.dp(this, 10), 0, 0));
            cell.addView(badge, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        }
        if (running.contains(pkg)) {
            View dot = new View(this);
            dot.setBackground(UI.rect(UI.GOOD, UI.dp(this, 4), 0, 0));
            FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(UI.dp(this, 8), UI.dp(this, 8), Gravity.TOP | Gravity.START);
            dl.setMargins(UI.dp(this, 10), UI.dp(this, 10), 0, 0);
            cell.addView(dot, dl);
        }
        return cell;
    }

    /** Scrolls just enough that the focused tile, with its ring and zoom, is fully on screen. */
    private void scrollIntoView(View f) {
        int pad = UI.dp(this, 24);
        int top = f.getTop() - pad, bottom = f.getBottom() + pad;
        int sy = scroll.getScrollY(), h = scroll.getHeight();
        if (top < sy) scroll.smoothScrollTo(0, Math.max(0, top));
        else if (bottom > sy + h) scroll.smoothScrollTo(0, bottom - h);
    }

    private void launch(ResolveInfo ri) {
        String pkg = ri.activityInfo.packageName;
        Intent in = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (in == null) in = getPackageManager().getLaunchIntentForPackage(pkg);
        if (in != null) {
            startActivity(in);
            finish();
        }
    }

    private void quickMenu(final ResolveInfo ri) {
        final String pkg = ri.activityInfo.packageName;
        final String label = String.valueOf(ri.loadLabel(getPackageManager()));
        Dialogs.Menu m = new Dialogs.Menu(this, label);
        m.add("Open", new Runnable() {
            @Override public void run() { launch(ri); }
        });
        m.add("Stop app", new Runnable() {
            @Override public void run() {
                running.remove(pkg);
                Recents.kill(AllAppsActivity.this, pkg, new Runnable() {
                    @Override public void run() { rebuild(); }
                });
                Toast.makeText(AllAppsActivity.this, "Stopped " + label, Toast.LENGTH_SHORT).show();
            }
        });
        m.add("App info", new Runnable() {
            @Override public void run() {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + pkg)));
                } catch (Exception e) {
                    Toast.makeText(AllAppsActivity.this, "App info isn't available on this device", Toast.LENGTH_SHORT).show();
                }
            }
        });
        m.show();
    }
}
