package dev.throwarray.tvlauncher;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** D-pad friendly dialogs. */
final class Dialogs {
    private Dialogs() {}

    interface TextCb { void on(String s); }
    interface ColorCb { void on(int color); }

    static AlertDialog.Builder builder(Context c) {
        return new AlertDialog.Builder(c, AlertDialog.THEME_DEVICE_DEFAULT_DARK);
    }

    static void toast(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_LONG).show();
    }

    /** Collects entries then shows them as a list. */
    static final class Menu {
        private final Context c;
        private final String title;
        private final List<String> names = new ArrayList<>();
        private final List<Runnable> acts = new ArrayList<>();
        private final List<Drawable> icons = new ArrayList<>();

        Menu(Context c, String title) {
            this.c = c;
            this.title = title;
        }

        Menu add(String name, Runnable r) {
            return addIcon(name, null, r);
        }

        /** Row with a small icon on the left (flyout only). */
        Menu addIcon(String name, Drawable icon, Runnable r) {
            names.add(name);
            acts.add(r);
            icons.add(icon);
            return this;
        }

        /** Divider line in the flyout (ignored at the start, at the end and when doubled). */
        Menu sep() {
            if (!acts.isEmpty() && acts.get(acts.size() - 1) != null) {
                names.add("");
                acts.add(null);
                icons.add(null);
            }
            return this;
        }

        void show() {
            while (!acts.isEmpty() && acts.get(acts.size() - 1) == null) {
                acts.remove(acts.size() - 1);
                names.remove(names.size() - 1);
                icons.remove(icons.size() - 1);
            }
            if (c instanceof Flyout.Host) {
                ((Flyout.Host) c).flyout().show(title, names, acts, icons);
                return;
            }
            final List<String> dn = new ArrayList<>();
            final List<Runnable> da = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                if (acts.get(i) != null) {
                    dn.add(names.get(i));
                    da.add(acts.get(i));
                }
            }
            builder(c).setTitle(title)
                    .setItems(dn.toArray(new String[0]), new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            da.get(which).run();
                        }
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        }
    }

    static void pick(Context c, String title, final String[] names, final TextCb cb) {
        if (c instanceof Flyout.Host) {
            Menu m = new Menu(c, title);
            for (final String n : names) {
                m.add(n, new Runnable() {
                    @Override public void run() { cb.on(n); }
                });
            }
            m.show();
            return;
        }
        builder(c).setTitle(title)
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        cb.on(names[which]);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    static void input(Context c, String title, String initial, final TextCb cb) {
        final EditText e = new EditText(c);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setText(initial == null ? "" : initial);
        e.setSelectAllOnFocus(true);
        builder(c).setTitle(title).setView(e)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        cb.on(e.getText().toString());
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    static void confirm(Context c, String title, String msg, final Runnable yes) {
        builder(c).setTitle(title).setMessage(msg)
                .setPositiveButton("Yes", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        yes.run();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    static final int TRANSPARENT_TILE = 0x00FFFFFF;
    private static final int[] PALETTE = {
            0, TRANSPARENT_TILE, 0xFF000000, 0xFFFFFFFF, 0xFFE53935,
            0xFFFB8C00, 0xFFFDD835, 0xFF43A047, 0xFF00897B, 0xFF1E88E5,
            0xFF3949AB, 0xFF8E24AA, 0xFFD81B60, 0xFF6D4C41, 0xFF546E7A};

    private static GridLayout swatches(Context c, int columns, final ColorCb cb) {
        GridLayout g = new GridLayout(c);
        g.setColumnCount(columns);
        int size = UI.dp(c, 56), m = UI.dp(c, 4);
        for (final int col : PALETTE) {
            TextView t = new TextView(c);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(11);
            t.setTextColor(col == 0 || col == TRANSPARENT_TILE || col == 0xFF000000 || col == 0xFF1E88E5 ? Color.WHITE : Color.BLACK);
            t.setText(col == 0 ? "Auto" : col == TRANSPARENT_TILE ? "None" : "");
            int fill = col == 0 ? UI.CARD : (col == TRANSPARENT_TILE ? 0xFF000000 : col);
            StateListDrawable sl = new StateListDrawable();
            sl.addState(new int[]{android.R.attr.state_focused}, UI.rect(fill, UI.dp(c, 8), UI.dp(c, 4), Color.WHITE));
            sl.addState(new int[]{}, UI.rect(fill, UI.dp(c, 8), UI.dp(c, 1), 0xFF555555));
            t.setBackground(sl);
            t.setFocusable(true);
            t.setClickable(true);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { cb.on(col); }
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = size;
            lp.height = size;
            lp.setMargins(m, m, m, m);
            g.addView(t, lp);
        }
        return g;
    }

    private static void hexInput(final Context c, final ColorCb cb) {
        input(c, "Colour (RRGGBB)", "", new TextCb() {
            @Override public void on(String s) {
                try {
                    cb.on(Color.parseColor("#" + s.trim().replace("#", "")));
                } catch (IllegalArgumentException ex) {
                    toast(c, "Not a valid hex colour");
                }
            }
        });
    }

    /** Colour swatches. 0 = default colour, TRANSPARENT_TILE = no fill. Flyout when available, else a dialog. */
    static void colors(final Context c, String title, final ColorCb cb) {
        if (c instanceof Flyout.Host) {
            final Flyout f = ((Flyout.Host) c).flyout();
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            box.addView(swatches(c, 4, new ColorCb() {
                @Override public void on(int color) {
                    f.dismiss();
                    cb.on(color);
                }
            }));
            TextView hex = UI.chip(c, "Custom hex…");
            hex.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    f.dismiss();
                    hexInput(c, cb);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = UI.dp(c, 10);
            box.addView(hex, lp);
            f.showView(title, box);
            return;
        }
        final Dialog[] holder = new Dialog[1];
        GridLayout g = swatches(c, 5, new ColorCb() {
            @Override public void on(int color) {
                holder[0].dismiss();
                cb.on(color);
            }
        });
        int pad = UI.dp(c, 16);
        g.setPadding(pad, pad, pad, pad);
        holder[0] = builder(c).setTitle(title).setView(g)
                .setNeutralButton("Hex…", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { hexInput(c, cb); }
                })
                .setNegativeButton("Cancel", null)
                .create();
        holder[0].show();
    }
}
