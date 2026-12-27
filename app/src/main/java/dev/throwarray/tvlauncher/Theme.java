package dev.throwarray.tvlauncher;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * "Auto" theme: derives menu / text / surface / accent / highlight colours from the launcher background
 * (solid colour, or the dominant colour and brightness sampled from an image or video frame).
 * With the default background nothing changes from the stock palette.
 */
final class Theme {
    private Theme() {}

    static void apply(Store st) {
        UI.BG = 0xFF0E1217;
        UI.CARD = 0xFF2A323D;
        UI.PILL = 0xFF1B222B;
        UI.MENU = 0xF2161C24;
        UI.TEXT = 0xFFFFFFFF;
        UI.DIM = 0xFF8A94A0;
        UI.FOCUS = UI.DEFAULT_ACCENT;
        UI.SELECTED = 0xFF1F4E8C;
        UI.HIGHLIGHT = 0xFFFFFFFF;

        int seed = 0, luma = 0;
        if (st.bgType == 1) {
            seed = st.bgColor | 0xFF000000;
            luma = lumaPct(seed);
            UI.BG = seed;
        } else if ((st.bgType == 2 || st.bgType == 3) && st.bgSeed != 0) {
            seed = st.bgSeed;
            luma = st.bgLuma * (100 - st.bgDim) / 100; // brightness after the dim scrim
        }
        if (seed != 0) derive(seed, luma);

        if (st.cardColor != 0) UI.CARD = st.cardColor | 0xFF000000; // manual colours win over the derived palette
        if (st.menuColor != 0) UI.MENU = 0xF2000000 | (st.menuColor & 0xFFFFFF);
        if (st.textColor != 0) {
            UI.TEXT = st.textColor | 0xFF000000;
            UI.DIM = mix(UI.TEXT, lumaPct(UI.TEXT) > 50 ? 0xFF000000 : 0xFFFFFFFF, 0.45f);
        }
        if (st.accent != 0) { // manual accent wins over the derived one
            UI.FOCUS = st.accent | 0xFF000000;
            UI.SELECTED = scale(UI.FOCUS, 0.55f);
        }
        if (st.highlight != 0) UI.HIGHLIGHT = st.highlight | 0xFF000000;
        UI.ON_ACCENT = onColor(UI.FOCUS);
        if (seed != 0) UI.CARD = mix(UI.BG, UI.TEXT, 0.14f); // tiles and widgets on Auto: a step from the background
    }

    private static void derive(int seed, int luma) {
        float[] hsv = new float[3];
        Color.colorToHSV(seed, hsv);
        float h = hsv[0], s = hsv[1], v = hsv[2];
        boolean colorful = s > 0.15f && v > 0.12f;
        boolean light = luma > 58;
        float tint = colorful ? Math.min(s, 0.55f) : 0.08f;
        int accent;
        if (!light) {
            UI.PILL = hsv(h, tint * 0.8f, 0.17f);
            UI.CARD = hsv(h, tint * 0.7f, 0.24f);
            UI.MENU = 0xF2000000 | (hsv(h, tint * 0.9f, 0.11f) & 0xFFFFFF);
            UI.TEXT = 0xFFFFFFFF;
            UI.DIM = 0xFF9AA3AE;
            accent = colorful ? hsv(h, clamp(s, 0.55f, 0.9f), 0.92f) : UI.DEFAULT_ACCENT;
            UI.HIGHLIGHT = mix(accent, 0xFFFFFFFF, 0.75f);
            UI.SELECTED = scale(accent, 0.55f);
        } else {
            UI.PILL = hsv(h, tint * 0.25f, 0.94f);
            UI.CARD = hsv(h, tint * 0.3f, 0.88f);
            UI.MENU = 0xF2000000 | (hsv(h, tint * 0.2f, 0.97f) & 0xFFFFFF);
            UI.TEXT = 0xFF11161C;
            UI.DIM = 0xFF55606C;
            accent = colorful ? hsv(h, clamp(s, 0.6f, 0.95f), 0.55f) : 0xFF2F5FB0;
            UI.HIGHLIGHT = scale(accent, 0.6f);
            UI.SELECTED = mix(accent, 0xFFFFFFFF, 0.35f);
        }
        UI.FOCUS = accent;
    }

    /** {dominant vibrant colour, average brightness 0-100} sampled from a bitmap. */
    static int[] seedOf(Bitmap bmp) {
        Bitmap b = Bitmap.createScaledBitmap(bmp, 24, 24, true);
        double[] w = new double[12], ws = new double[12], wv = new double[12];
        double lumaSum = 0, rs = 0, gs = 0, bs = 0;
        float[] hsv = new float[3];
        int n = b.getWidth() * b.getHeight();
        for (int y = 0; y < b.getHeight(); y++) {
            for (int x = 0; x < b.getWidth(); x++) {
                int p = b.getPixel(x, y);
                lumaSum += lumaPct(p);
                rs += Color.red(p);
                gs += Color.green(p);
                bs += Color.blue(p);
                Color.colorToHSV(p, hsv);
                double weight = hsv[1] * hsv[2];
                int k = ((int) (hsv[0] / 30f)) % 12;
                w[k] += weight;
                ws[k] += hsv[1] * weight;
                wv[k] += hsv[2] * weight;
            }
        }
        int best = 0;
        for (int i = 1; i < 12; i++) if (w[i] > w[best]) best = i;
        int seed;
        if (w[best] < n * 0.02) { // nearly grey: use the average colour
            seed = Color.rgb((int) (rs / n), (int) (gs / n), (int) (bs / n));
        } else {
            seed = hsv(best * 30f + 15f, (float) (ws[best] / w[best]), (float) (wv[best] / w[best]));
        }
        if (b != bmp) b.recycle();
        return new int[]{seed | 0xFF000000, (int) (lumaSum / n)};
    }

    static int lumaPct(int c) {
        return (int) ((0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) * 100 / 255);
    }

    /** Black or white, whichever reads better on c. */
    static int onColor(int c) {
        return lumaPct(c) > 62 ? 0xFF11161C : 0xFFFFFFFF;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int hsv(float h, float s, float v) {
        return Color.HSVToColor(new float[]{h, clamp(s, 0f, 1f), clamp(v, 0f, 1f)});
    }

    private static int scale(int c, float f) {
        return 0xFF000000 | ((int) (Color.red(c) * f) << 16) | ((int) (Color.green(c) * f) << 8) | (int) (Color.blue(c) * f);
    }

    private static int mix(int a, int b, float t) {
        return 0xFF000000
                | ((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t) << 16)
                | ((int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t) << 8)
                | (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
    }
}
