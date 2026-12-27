package dev.throwarray.tvlauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.KeyEvent;
import android.view.View;

/** One D-pad friendly HSV slider (hue, saturation or value): LEFT/RIGHT nudge it, holding speeds up. */
final class ColorSlider extends View {
    static final int HUE = 0, SAT = 1, VAL = 2, ALPHA = 3;

    private final int kind;
    private final float[] hsv;   // shared with the picker: {hue 0-360, sat 0-1, val 0-1}
    private final Runnable onChange;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();

    ColorSlider(Context c, int kind, float[] hsv, Runnable onChange) {
        super(c);
        this.kind = kind;
        this.hsv = hsv;
        this.onChange = onChange;
        setFocusable(true);
        setClickable(true);
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(resolveSize(UI.dp(getContext(), 240), w), UI.dp(getContext(), 40));
    }

    private int at(float t) { // colour at position t (0-1) along this slider's track
        switch (kind) {
            case HUE: return Color.HSVToColor(new float[]{t * 360f, 1f, 1f});
            case SAT: return Color.HSVToColor(new float[]{hsv[0], t, hsv[2]});
            case ALPHA: return (Math.round(t * 255) << 24) | (Color.HSVToColor(new float[]{hsv[0], hsv[1], hsv[2]}) & 0xFFFFFF);
            default: return Color.HSVToColor(new float[]{hsv[0], hsv[1], t});
        }
    }

    private float fraction() {
        return kind == HUE ? hsv[0] / 360f : kind == SAT ? hsv[1] : kind == ALPHA ? hsv[3] : hsv[2];
    }

    @Override
    protected void onDraw(Canvas cv) {
        Context c = getContext();
        float pad = UI.dp(c, 14), cy = getHeight() / 2f, th = UI.dp(c, 18) / 2f;
        track.set(pad, cy - th, getWidth() - pad, cy + th);
        int n = kind == HUE ? 7 : 2;
        int[] colors = new int[n];
        for (int i = 0; i < n; i++) colors[i] = at(i / (float) (n - 1));
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(track.left, 0, track.right, 0, colors, null, Shader.TileMode.CLAMP));
        cv.drawRoundRect(track, th, th, paint);
        paint.setShader(null);
        if (isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(UI.dp(c, 3));
            paint.setColor(UI.HIGHLIGHT);
            RectF r = new RectF(track);
            r.inset(-UI.dp(c, 4), -UI.dp(c, 4));
            cv.drawRoundRect(r, th + UI.dp(c, 4), th + UI.dp(c, 4), paint);
        }
        float x = track.left + fraction() * track.width();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        cv.drawCircle(x, cy, th + UI.dp(c, 3), paint);
        paint.setColor(at(fraction()));
        cv.drawCircle(x, cy, th - UI.dp(c, 1), paint);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return super.onKeyDown(keyCode, e);
        int dir = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
        boolean fast = e.getRepeatCount() > 4;
        if (kind == HUE) {
            hsv[0] = Math.max(0f, Math.min(360f, hsv[0] + dir * (fast ? 15f : 5f)));
        } else {
            float step = fast ? 0.12f : 0.04f;
            int i = kind;
            hsv[i] = Math.max(0f, Math.min(1f, hsv[i] + dir * step));
        }
        onChange.run();
        return true;
    }
}
