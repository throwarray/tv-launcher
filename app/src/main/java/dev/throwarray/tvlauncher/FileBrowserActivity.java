package dev.throwarray.tvlauncher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;

/**
 * The launcher's own file browser, used for every "browse" action. Folders open on OK; in folder mode a
 * "Use this folder" row returns the current folder, otherwise OK on a matching file returns it.
 * Result: EXTRA_PATH. Back goes up a folder, and closes at the top.
 */
public class FileBrowserActivity extends Activity {
    static final String EXTRA_START = "start", EXTRA_MIME = "mime", EXTRA_PATH = "path", EXTRA_FOLDER_MODE = "folder";
    private static final int REQ_PERM = 31;
    private static final String[] IMAGE_EXT = {"png", "jpg", "jpeg", "gif", "webp", "bmp"};
    private static final String[] VIDEO_EXT = {"mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp"};

    private File dir;
    private String mime = "";
    private boolean folderMode;
    private TextView title;
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.apply(new Store(this));
        Intent in = getIntent();
        mime = in.getStringExtra(EXTRA_MIME) == null ? "" : in.getStringExtra(EXTRA_MIME);
        folderMode = in.getBooleanExtra(EXTRA_FOLDER_MODE, false);
        String start = in.getStringExtra(EXTRA_START);
        File s = start == null ? null : new File(start);
        dir = s != null && s.isDirectory() ? s : Environment.getExternalStorageDirectory();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UI.BG);
        int pad = UI.dp(this, 48);
        root.setPadding(pad, UI.dp(this, 28), pad, UI.dp(this, 16));
        title = new TextView(this);
        title.setTextColor(UI.TEXT);
        title.setTextSize(20);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.START);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list, new ScrollView.LayoutParams(-1, -2));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PERM);
        } else {
            load();
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req == REQ_PERM) load(); // shows what can be read, whatever the answer was
        else super.onRequestPermissionsResult(req, perms, results);
    }

    private void load() {
        list.removeAllViews();
        title.setText(dir.getAbsolutePath());
        if (folderMode) {
            row("Use this folder", new Runnable() {
                @Override public void run() { choose(dir.getAbsolutePath()); }
            });
        }
        if (dir.getParentFile() != null) {
            row("..  (up)", new Runnable() {
                @Override public void run() {
                    dir = dir.getParentFile();
                    load();
                }
            });
        }
        File[] fs = dir.listFiles();
        if (fs == null) {
            note("Can't read this folder. Allow storage access for this launcher.");
            return;
        }
        Arrays.sort(fs, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (final File f : fs) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) {
                row("\uD83D\uDCC1  " + f.getName(), new Runnable() {
                    @Override public void run() {
                        dir = f;
                        load();
                    }
                });
            } else if (!folderMode && matches(f.getName())) {
                row(f.getName(), new Runnable() {
                    @Override public void run() { choose(f.getAbsolutePath()); }
                });
            }
        }
        if (list.getChildCount() > 0) list.getChildAt(0).requestFocus();
    }

    private void row(String text, Runnable action) {
        TextView t = UI.chip(this, text);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setTextSize(16);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { action.run(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = UI.dp(this, 6);
        list.addView(t, lp);
    }

    private void note(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(UI.DIM);
        t.setTextSize(15);
        list.addView(t);
    }

    private boolean matches(String name) {
        String n = name.toLowerCase();
        String[] ext = mime.startsWith("image/") ? IMAGE_EXT : mime.startsWith("video/") ? VIDEO_EXT : null;
        if (ext == null) return true;
        for (String e : ext) if (n.endsWith("." + e)) return true;
        return false;
    }

    private void choose(String path) {
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_PATH, path));
        finish();
    }

    @Override
    public void onBackPressed() {
        if (dir.getParentFile() != null) {
            dir = dir.getParentFile();
            load();
        } else {
            super.onBackPressed();
        }
    }
}
