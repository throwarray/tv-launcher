package dev.throwarray.tvlauncher;

import android.app.Activity;
import android.app.SearchManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Search. A text field (move to it with the D-pad and type), a Search button, and a dropdown choosing what to search:
 * installed apps by name, files by name, or any app that offers search, which gets the query.
 */
public class SearchActivity extends Activity {
    private static final int MAX_RESULTS = 60;
    private EditText query;
    private Spinner target;
    private LinearLayout results;
    private final List<ResolveInfo> searchers = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.apply(new Store(this));
        final PackageManager pm = getPackageManager();
        searchers.clear();
        searchers.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_SEARCH), 0));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UI.BG);
        int pad = UI.dp(this, 48);
        root.setPadding(pad, UI.dp(this, 28), pad, UI.dp(this, 16));

        TextView title = new TextView(this);
        title.setText("Search");
        title.setTextColor(UI.TEXT);
        title.setTextSize(26);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        query = new EditText(this);
        query.setSingleLine(true);
        query.setHint("Type to search");
        query.setHintTextColor(UI.DIM);
        query.setTextColor(UI.TEXT);
        query.setTextSize(18);
        query.setFocusable(true);
        query.setFocusableInTouchMode(true);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setBackground(UI.rect(UI.CARD, UI.dp(this, 12), 0, 0));
        query.setPadding(UI.dp(this, 14), UI.dp(this, 10), UI.dp(this, 14), UI.dp(this, 10));
        query.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    run();
                    return true;
                }
                return false;
            }
        });
        row.addView(query, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView go = UI.chip(this, "Search");
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { run(); }
        });
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-2, -2);
        gl.leftMargin = UI.dp(this, 10);
        row.addView(go, gl);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = UI.dp(this, 14);
        root.addView(row, rl);

        List<String> names = new ArrayList<>();
        names.add("Apps");
        names.add("Files");
        for (ResolveInfo ri : searchers) names.add("In " + ri.loadLabel(pm));
        target = new Spinner(this);
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        target.setAdapter(ad);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = UI.dp(this, 10);
        root.addView(target, sl);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        sv.addView(results, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams svl = new LinearLayout.LayoutParams(-1, 0, 1f);
        svl.topMargin = UI.dp(this, 14);
        root.addView(sv, svl);

        setContentView(root);
        query.requestFocus();
    }

    private void run() {
        String q = query.getText().toString().trim();
        results.removeAllViews();
        if (q.isEmpty()) return;
        int idx = target.getSelectedItemPosition();
        if (idx == 0) apps(q);
        else if (idx == 1) files(q);
        else searchIn(searchers.get(idx - 2), q);
    }

    private void row(String text, Runnable action) {
        TextView t = UI.chip(this, text);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setTextSize(16);
        final Runnable a = action;
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { a.run(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = UI.dp(this, 6);
        results.addView(t, lp);
    }

    private void note(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(UI.DIM);
        t.setTextSize(15);
        results.addView(t);
    }

    private void apps(String q) {
        PackageManager pm = getPackageManager();
        String needle = q.toLowerCase(Locale.ROOT);
        List<ResolveInfo> all = new ArrayList<>();
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0));
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));
        int n = 0;
        for (final ResolveInfo ri : all) {
            final String pkg = ri.activityInfo.packageName;
            if (!String.valueOf(ri.loadLabel(pm)).toLowerCase(Locale.ROOT).contains(needle)) continue;
            n++;
            row(String.valueOf(ri.loadLabel(pm)), new Runnable() {
                @Override public void run() {
                    Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
                    if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
                    if (i != null) {
                        startActivity(i);
                        finish();
                    }
                }
            });
        }
        if (n == 0) note("No apps match");
    }

    private void files(String q) {
        if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            note("Allow storage for this launcher to search files");
            return;
        }
        List<File> found = new ArrayList<>();
        walk(Environment.getExternalStorageDirectory(), q.toLowerCase(Locale.ROOT), 0, found);
        if (found.isEmpty()) {
            note("No files match");
            return;
        }
        Collections.sort(found, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
        });
        for (final File f : found) {
            row(f.getName() + "  ·  " + (f.getParentFile() == null ? "" : f.getParentFile().getName()), new Runnable() {
                @Override public void run() {
                    startActivity(new Intent(SearchActivity.this, FileBrowserActivity.class)
                            .putExtra(FileBrowserActivity.EXTRA_START,
                                    f.isDirectory() ? f.getAbsolutePath() : f.getParent()));
                    finish();
                }
            });
        }
    }

    private void searchIn(ResolveInfo ri, final String q) {
        try {
            startActivity(new Intent(Intent.ACTION_SEARCH)
                    .setClassName(ri.activityInfo.packageName, ri.activityInfo.name)
                    .putExtra(SearchManager.QUERY, q));
            finish();
        } catch (Exception e) {
            note("That app couldn't search");
        }
    }

    /** Looks down a few folders deep, collecting names that contain the query. */
    private static void walk(File dir, String needle, int depth, List<File> out) {
        if (depth > 3 || out.size() >= MAX_RESULTS || dir == null) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (out.size() >= MAX_RESULTS) return;
            if (f.getName().startsWith(".")) continue;
            if (f.getName().toLowerCase(Locale.ROOT).contains(needle)) out.add(f);
            if (f.isDirectory()) walk(f, needle, depth + 1, out);
        }
    }
}
