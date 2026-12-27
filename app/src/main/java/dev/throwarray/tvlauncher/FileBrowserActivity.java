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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;

/**
 * The launcher's own file browser, used for every "browse" action. Width is capped so it reads well on a TV.
 * Up goes to the parent folder; Back cancels. A "Type a path or URL" row takes a file path, a content:// URI or an
 * http(s) URL. In folder mode "Use this folder" returns the current folder.
 * Result: EXTRA_PATH (absent when cancelled).
 */
public class FileBrowserActivity extends Activity {
    static final String EXTRA_START = "start", EXTRA_MIME = "mime", EXTRA_PATH = "path", EXTRA_FOLDER_MODE = "folder";
    private static final int REQ_PERM = 31;
    private static final int MAX_WIDTH_DP = 640;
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

        FrameLayout outer = new FrameLayout(this);
        outer.setBackgroundColor(UI.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int width = Math.min(getResources().getDisplayMetrics().widthPixels - 2 * UI.dp(this, 48), UI.dp(this, MAX_WIDTH_DP));
        root.setPadding(0, UI.dp(this, 28), 0, UI.dp(this, 16));
        outer.addView(root, new FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL));

        title = new TextView(this);
        title.setTextColor(UI.TEXT);
        title.setTextSize(18);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.START);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        TextView up = UI.chip(this, "‹  Up one folder");
        up.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { goUp(); }
        });
        TextView cancel = UI.chip(this, "Cancel");
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cancel(); }
        });
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-2, -2);
        np.rightMargin = UI.dp(this, 8);
        nav.addView(up, np);
        nav.addView(cancel);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
        nl.topMargin = UI.dp(this, 10);
        nl.bottomMargin = UI.dp(this, 10);
        root.addView(nav, nl);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list, new ScrollView.LayoutParams(-1, -2));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(outer);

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
        row("Type a path or URL…", new Runnable() {
            @Override public void run() { typePath(); }
        });
        if (folderMode) {
            row("Use this folder", new Runnable() {
                @Override public void run() { choose(dir.getAbsolutePath()); }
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
        list.getChildAt(0).requestFocus();
    }

    private void typePath() {
        Dialogs.input(this, "Path, content:// URI or URL", "", new Dialogs.TextCb() {
            @Override public void on(String s) {
                s = s.trim();
                if (!s.isEmpty()) choose(s);
            }
        });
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

    private void goUp() {
        if (dir.getParentFile() != null) {
            dir = dir.getParentFile();
            load();
        }
    }

    private void choose(String path) {
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_PATH, path));
        finish();
    }

    private void cancel() {
        setResult(RESULT_CANCELED);
        finish();
    }

    /** Back cancels the browser; it does not go up a folder (that is the Up button). */
    @Override
    public void onBackPressed() {
        cancel();
    }
}
