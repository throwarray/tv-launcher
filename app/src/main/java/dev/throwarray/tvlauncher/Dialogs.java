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
import android.widget.FrameLayout;
import android.widget.ImageView;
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
    /** A menu row with - and + buttons. */
    static final class Stepper implements Runnable {
        final Runnable minus, plus;
        Stepper(Runnable minus, Runnable plus) { this.minus = minus; this.plus = plus; }
        @Override public void run() { }
    }

    static final class Menu {
        private final Context c;
        private final String title;
        private final List<String> names = new ArrayList<>();
        private final List<Runnable> acts = new ArrayList<>();
        private final List<Drawable> icons = new ArrayList<>();
        private Runnable rebuild;
        private final List<Boolean> closes = new ArrayList<>();

        Menu(Context c, String title) {
            this.c = c;
            this.title = title;
        }

        Menu add(String name, Runnable r) {
            return addIcon(name, null, r);
        }

        Menu step(String name, Runnable minus, Runnable plus) {
            return addIcon(name, null, new Stepper(minus, plus));
        }

        /** How to re-create this menu; used when Back returns here so changed values show up. */
        Menu rebuild(Runnable r) {
            rebuild = r;
            return this;
        }

        /** Row with a small icon on the left (flyout only). */
        Menu addIcon(String name, Drawable icon, Runnable r) {
            names.add(name);
            acts.add(r);
            icons.add(icon);
            closes.add(false);
            return this;
        }

        /** Row whose action finishes the job: using it closes the whole menu. */
        Menu addClose(String name, Runnable r) {
            addIcon(name, null, r);
            closes.set(closes.size() - 1, true);
            return this;
        }

        /** Divider line in the flyout (ignored at the start, at the end and when doubled). */
        Menu sep() {
            if (!acts.isEmpty() && acts.get(acts.size() - 1) != null) {
                names.add("");
                acts.add(null);
                icons.add(null);
                closes.add(false);
            }
            return this;
        }

        void show() {
            while (!acts.isEmpty() && acts.get(acts.size() - 1) == null) {
                acts.remove(acts.size() - 1);
                names.remove(names.size() - 1);
                icons.remove(icons.size() - 1);
                closes.remove(closes.size() - 1);
            }
            if (c instanceof Flyout.Host) {
                ((Flyout.Host) c).flyout().show(title, names, acts, icons, rebuild, closes);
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
        return swatches(c, columns, PALETTE, 56, cb);
    }

    private static GridLayout swatches(Context c, int columns, int[] palette, int cellDp, final ColorCb cb) {
        GridLayout g = new GridLayout(c);
        g.setColumnCount(columns);
        int size = UI.dp(c, cellDp), m = UI.dp(c, 4);
        for (final int col : palette) {
            TextView t = new TextView(c);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(11);
            t.setTextColor(col == 0 || col == TRANSPARENT_TILE || col == 0xFF000000 || col == 0xFF1E88E5 ? Color.WHITE : Color.BLACK);
            t.setText(col == 0 ? "Auto" : col == TRANSPARENT_TILE ? "Clear" : "");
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

    /** HSV picker: three D-pad sliders, live preview, preset swatches, Apply / Auto / None / typed hex. */
    private static View picker(final Context c, int initial, final Flyout f, final ColorCb cb) {
        final float[] hsv = new float[4];
        setFrom(hsv, initial == 0 || initial == Item.AUTO ? UI.DEFAULT_ACCENT : initial); // 0 and -1 are "Auto": start from the default
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);

        final TextView preview = new TextView(c);
        preview.setGravity(Gravity.CENTER);
        preview.setTextSize(16);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, UI.dp(c, 52));
        pp.bottomMargin = UI.dp(c, 8);
        box.addView(preview, pp);

        final View[] sliders = new View[4];
        final TextView[] readouts = new TextView[4];
        final Runnable update = new Runnable() {
            @Override public void run() {
                int col = current(hsv);
                preview.setBackground(UI.rect(col == TRANSPARENT_TILE ? 0x00FFFFFF : col, UI.dp(c, 10), 0, 0));
                preview.setText(col == TRANSPARENT_TILE ? "Clear" : String.format("#%06X", col & 0xFFFFFF));
                preview.setTextColor(Theme.onColor(col == TRANSPARENT_TILE ? 0xFF000000 : col));
                for (View s : sliders) if (s != null) s.invalidate();
                float[] hsl = hslOf(col == TRANSPARENT_TILE ? 0xFF000000 : col);
                readouts[0].setText(Math.round(hsl[0]) + "°");
                readouts[1].setText(Math.round(hsl[1] * 100) + "%");
                readouts[2].setText(Math.round(hsl[2] * 100) + "%");
                readouts[3].setText(Math.round(hsv[3] * 100) + "%");
            }
        };

        TextView pl = new TextView(c);
        pl.setText("Presets");
        pl.setTextColor(UI.DIM);
        pl.setTextSize(13);
        box.addView(pl);
        int[] base = java.util.Arrays.copyOfRange(PALETTE, 2, PALETTE.length);
        int[] presets = java.util.Arrays.copyOf(base, base.length + 1);
        presets[base.length] = TRANSPARENT_TILE;
        GridLayout g = swatches(c, 5, presets, 40, new ColorCb() {
            @Override public void on(int color) {
                setFrom(hsv, color);
                update.run();
            }
        });
        box.addView(g);

        TextView cl = new TextView(c);
        cl.setText("Custom");
        cl.setTextColor(UI.DIM);
        cl.setTextSize(13);
        cl.setPadding(0, UI.dp(c, 10), 0, UI.dp(c, 2));
        box.addView(cl);
        String[] names = {"Hue", "Saturation", "Brightness", "Opacity"};
        for (int i = 0; i < 4; i++) {
            LinearLayout line = new LinearLayout(c);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            TextView l = new TextView(c);
            l.setText(names[i]);
            l.setTextColor(UI.DIM);
            l.setTextSize(13);
            line.addView(l, new LinearLayout.LayoutParams(UI.dp(c, 86), -2));
            sliders[i] = new ColorSlider(c, i, hsv, update);
            line.addView(sliders[i], new LinearLayout.LayoutParams(0, -2, 1f));
            readouts[i] = new TextView(c);
            readouts[i].setTextColor(UI.DIM);
            readouts[i].setTextSize(13);
            line.addView(readouts[i], new LinearLayout.LayoutParams(UI.dp(c, 64), -2));
            box.addView(line);
        }

        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        TextView auto = UI.chip(c, "Auto");
        auto.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                cb.on(0);
                f.back();
            }
        });
        TextView rnd = UI.chip(c, "Random");
        rnd.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                java.util.Random r = new java.util.Random();
                hsv[0] = r.nextFloat() * 360f;
                hsv[1] = 0.45f + r.nextFloat() * 0.55f;
                hsv[2] = 0.45f + r.nextFloat() * 0.55f;
                hsv[3] = 1f;
                update.run();
            }
        });
        TextView hex = UI.chip(c, "Hex…");
        hex.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                f.dismiss();
                hexInput(c, cb);
            }
        });
        TextView apply = UI.chip(c, "Apply");
        apply.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                cb.on(current(hsv));
                f.back();
            }
        });
        View[] chips = {auto, rnd, hex, apply};
        for (View v : chips) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = UI.dp(c, 6);
            bar.addView(v, lp);
        }
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
        bl.topMargin = UI.dp(c, 8);
        bl.bottomMargin = UI.dp(c, 10);
        box.addView(bar, bl);
        update.run();
        return box;
    }

    private static final String[][] EMOJI = {
            {"TV & media", "📺 🎬 🎞️ 📽️ 🎥 🍿 🎭 🎪 🎤 🎧 🎵 🎶 📻 🎙️ 📡 🔊 🎼 🥁 🎸 🎹"},
            {"Games & sport", "🎮 🕹️ 👾 🎲 ♟️ 🧩 🏆 🎯 🃏 🎰 ⚽ 🏀 🏈 ⚾ 🎾 🏐 🏎️ 🥊 ⛳ 🎳"},
            {"Home & tech", "🏠 💡 🔌 📶 📱 💻 ⌨️ 🖥️ 🖨️ 📷 📹 🔋 🔧 ⚙️ 🛠️ 🔒 🔑 🌐 ☁️ 💾"},
            {"Fun & family", "😀 😎 🤖 👻 🦄 🚀 🌈 🔥 ⭐ ❤️ 👶 🐶 🐱 🧸 🎂 🎁 🎈 🎉 🎄 👨‍👩‍👧"},
            {"Info & everyday", "📰 📚 🗞️ ☀️ 🌤️ 🌧️ 🌙 📅 ⏰ 🗺️ 🧭 🛒 💰 ✈️ 🚗 🍕 ☕ 🍔 🍺 🏋️"},
            {"Smileys", "😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😗 😙 😚 😋 😛 😝 😜 🤪 🤨 🧐 🤓 😎 🤩 🥳 😏 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😩 🥺 😢 😭 😤 😠 😡 🤬 🤯 😳 🥵 🥶 😱 😨 😰 😥 😓 🤗 🤔 🤭 🤫 🤥 😶 😐 😑 😬 🙄 😯 😦 😧 😮 😲 🥱 😴 🤤 😪 😵 🤐 🥴 🤢 🤮 🤧 😷 🤒 🤕"},
            {"Animals & nature", "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🐦 🐤 🦆 🦅 🦉 🦇 🐺 🐗 🐴 🦄 🐝 🐛 🦋 🐌 🐞 🐜 🦂 🐢 🐍 🦎 🐙 🦑 🦀 🐠 🐟 🐬 🐳 🐋 🦈 🌵 🎄 🌲 🌳 🌴 🌱 🌿 ☘️ 🍀 🌺 🌻 🌹 🌷 🌼 🌸 💐 🍄 🌾 🌍 🌙 ⭐ ☀️ 🌈 ⚡ ❄️ 🔥 💧 🌊"},
            {"Food & drink", "🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🥑 🥦 🥕 🌽 🌶️ 🥔 🍞 🥐 🥖 🧀 🥚 🍳 🥞 🥓 🍔 🍟 🍕 🌭 🥪 🌮 🌯 🥗 🍝 🍜 🍲 🍣 🍱 🍤 🍙 🍚 🍦 🍩 🍪 🎂 🍰 🍫 🍬 🍭 🍿 ☕ 🍵 🥤 🍺 🍷 🥂 🍸 🧃"},
            {"Activities & symbols", "⚽ 🏀 🏈 ⚾ 🎾 🏐 🏉 🎱 🏓 🏸 🥅 🏒 🥊 🥋 🎿 ⛷️ 🏂 🏋️ 🤸 🧗 🚴 🏆 🥇 🥈 🥉 🎖️ 🏅 🎗️ 🎫 🎟️ 🎭 🎨 🎬 🎤 🎧 🎼 🎹 🥁 🎷 🎺 🎸 🎻 ✅ ❌ ⭕ ❗ ❓ ⚠️ 🔔 🔕 📌 📍 🔗 🔒 🔓 🔑 💡 ⚙️ 🔧 🔨 🧲 🧪 🧬 🔭 📡 🛰️ 🚀 ✨ 💎 💯 🆗 🆕 🔴 🟢 🟡 🔵 🟣 ⚫ ⚪"},
            {"Travel & places", "🚗 🚕 🚙 🚌 🚎 🏎️ 🚓 🚑 🚒 🚚 🚜 🚲 🛴 🛵 🏍️ 🚂 🚆 🚇 🚊 🚁 ✈️ 🚢 ⛵ 🚤 🛸 🏠 🏡 🏢 🏥 🏦 🏨 🏪 🏫 🏛️ ⛪ 🕌 🗼 🗽 🗺️ 🏞️ 🏖️ 🏝️ 🏔️ ⛰️ 🌋 🏕️ 🎡 🎢 🎠 🎪 🎰 🛒 🧭"},
            {"Objects", "⌚ 📱 💻 ⌨️ 🖥️ 🖨️ 🖱️ 💽 💾 💿 📀 📷 📸 📹 🎥 📺 📻 🎙️ ⏱️ ⏰ 🔋 🔌 🔦 🕯️ 💸 💵 💰 💳 🧾 ✉️ 📦 📚 📖 📰 🗞️ 📝 ✏️ 🖊️ 📅 🗓️ 📊 📈 📉 🗂️ 📁 🧰 🛠️ 🧹 🧺 🧻 🧼 🔬 🎁 🎈 🎉 🎊 🎀 🛍️ 👑 💍"},
    };

    /** Emoji grid for tile icons; "Type your own…" accepts any emoji or short text. */
    static void emojiPicker(final Context c, final TextCb cb) {
        if (!(c instanceof Flyout.Host)) {
            input(c, "Emoji or short text", "\uD83D\uDE00", cb);
            return;
        }
        final Flyout f = ((Flyout.Host) c).flyout();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView own = UI.chip(c, "Type your own…");
        own.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                f.dismiss();
                input(c, "Emoji or short text", "", cb);
            }
        });
        box.addView(own);
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String[] cat : EMOJI) {
            List<String> unique = new ArrayList<>();
            for (String e : cat[1].split(" ")) if (!e.isEmpty() && seen.add(e)) unique.add(e);
            if (unique.isEmpty()) continue;
            TextView h = new TextView(c);
            h.setText(cat[0]);
            h.setTextColor(UI.DIM);
            h.setTextSize(13);
            h.setPadding(0, UI.dp(c, 12), 0, UI.dp(c, 4));
            box.addView(h);
            GridLayout g = new GridLayout(c);
            g.setColumnCount(6);
            for (final String e : unique) {
                TextView t = new TextView(c);
                t.setText(e);
                t.setTextSize(26);
                t.setGravity(Gravity.CENTER);
                t.setFocusable(true);
                t.setClickable(true);
                StateListDrawable sl = new StateListDrawable();
                sl.addState(new int[]{android.R.attr.state_focused}, UI.rect(UI.FOCUS, UI.dp(c, 10), 0, 0));
                sl.addState(new int[]{}, UI.rect(0, UI.dp(c, 10), 0, 0));
                t.setBackground(sl);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        f.dismiss();
                        cb.on(e);
                    }
                });
                GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                lp.width = UI.dp(c, 54);
                lp.height = UI.dp(c, 54);
                g.addView(t, lp);
            }
            box.addView(g);
        }
        TextView sh = new TextView(c);
        sh.setText("Status icons");
        sh.setTextColor(UI.DIM);
        sh.setTextSize(13);
        sh.setPadding(0, UI.dp(c, 12), 0, UI.dp(c, 4));
        box.addView(sh);
        GridLayout sg = new GridLayout(c);
        sg.setColumnCount(6);
        for (final String key : Apps.BUILTIN_KEYS) {
            FrameLayout t = new FrameLayout(c);
            t.setFocusable(true);
            t.setClickable(true);
            ImageView iv = new ImageView(c);
            iv.setImageDrawable(Apps.builtinPreview(c, key));
            t.addView(iv, new FrameLayout.LayoutParams(UI.dp(c, 36), UI.dp(c, 36), Gravity.CENTER));
            StateListDrawable sl = new StateListDrawable();
            sl.addState(new int[]{android.R.attr.state_focused}, UI.rect(UI.FOCUS, UI.dp(c, 10), 0, 0));
            sl.addState(new int[]{}, UI.rect(0, UI.dp(c, 10), 0, 0));
            t.setBackground(sl);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    f.dismiss();
                    cb.on("bi:" + key);
                }
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = UI.dp(c, 54);
            lp.height = UI.dp(c, 54);
            sg.addView(t, lp);
        }
        box.addView(sg);
        f.showView("Pick an emoji", box);
    }

    /** {hue 0-360, saturation 0-1, lightness 0-1} of an ARGB colour. */
    static float[] hslOf(int argb) {
        float r = ((argb >> 16) & 0xFF) / 255f, g = ((argb >> 8) & 0xFF) / 255f, b = (argb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        float l = (max + min) / 2f, h = 0, s = 0;
        if (max != min) {
            float d = max - min;
            s = l > 0.5f ? d / (2f - max - min) : d / (max + min);
            if (max == r) h = (g - b) / d + (g < b ? 6 : 0);
            else if (max == g) h = (b - r) / d + 2;
            else h = (r - g) / d + 4;
            h *= 60f;
        }
        return new float[]{h, s, l};
    }

    /** The picked colour: fully transparent (opacity 0) is the "Clear" colour. */
    static int current(float[] hsv) {
        int a = Math.round(hsv[3] * 255);
        if (a == 0) return TRANSPARENT_TILE;
        return (a << 24) | (Color.HSVToColor(new float[]{hsv[0], hsv[1], hsv[2]}) & 0xFFFFFF);
    }

    static void setFrom(float[] hsv, int color) {
        if (color == TRANSPARENT_TILE) {
            hsv[0] = 0; hsv[1] = 0; hsv[2] = 1; hsv[3] = 0;
            return;
        }
        Color.colorToHSV(color | 0xFF000000, hsv);
        hsv[3] = Color.alpha(color) / 255f;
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
    static void colors(Context c, String title, ColorCb cb) {
        colors(c, title, 0, cb);
    }

    /** initial: the colour being edited (0 = none yet). */
    static void colors(final Context c, String title, final int initial, final ColorCb cb) {
        if (c instanceof Flyout.Host) {
            final Flyout f = ((Flyout.Host) c).flyout();
            f.showView(title, picker(c, initial, f, cb));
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
