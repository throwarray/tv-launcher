package dev.throwarray.tvlauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.TextView;

/**
 * Single-line text drawn as filled shapes, so the system's high-contrast outline isn't added to it. Its shadow (the
 * launcher's own toggle) is drawn here too. Emoji, icons and multi-line text use the normal drawing.
 */
class PlainText extends TextView {
    static boolean highContrast; // the system's "high-contrast text" setting; only then is drawing done by hand

    PlainText(Context c) {
        super(c);
        read(c);
    }

    static void read(Context c) {
        highContrast = android.provider.Settings.Secure.getInt(c.getContentResolver(), "high_text_contrast_enabled", 0) == 1;
    }

    private static final java.util.WeakHashMap<TextView, Object[]> shapes = new java.util.WeakHashMap<>();

    @Override
    protected void onDraw(Canvas canvas) {
        if (!draw(this, canvas)) super.onDraw(canvas);
    }

    static boolean draw(TextView v, Canvas canvas) {
        if (!highContrast || v.getLayout() == null || v.getLineCount() != 1) return false;
        for (Object d : v.getCompoundDrawables()) if (d != null) return false;
        String all = v.getText().toString();
        for (int i = 0; i < all.length(); i++) {
            char ch = all.charAt(i);
            if (Character.isSurrogate(ch) || ch == 0xFE0F || (ch >= 0x2600 && ch <= 0x26FF)) return false;
        }
        int left = v.getCompoundPaddingLeft();
        float room = v.getWidth() - left - v.getCompoundPaddingRight();
        String text = TextUtils.ellipsize(all, v.getPaint(), room, TextUtils.TruncateAt.END).toString();
        Paint p = new Paint(v.getPaint());
        p.setStyle(Paint.Style.FILL);
        p.clearShadowLayer();
        float wide = p.measureText(text);
        int g = Gravity.getAbsoluteGravity(v.getGravity(), v.getLayoutDirection()) & Gravity.HORIZONTAL_GRAVITY_MASK;
        float x = g == Gravity.CENTER_HORIZONTAL ? left + (room - wide) / 2f : g == Gravity.RIGHT ? left + room - wide : left;
        String key = text + '|' + x + '|' + v.getBaseline() + '|' + p.getTextSize();
        Object[] made = shapes.get(v);
        if (made == null || !made[0].equals(key)) {
            Path fresh = new Path();
            p.getTextPath(text, 0, text.length(), x, v.getBaseline(), fresh);
            made = new Object[]{key, fresh};
            shapes.put(v, made);
        }
        Path path = (Path) made[1];
        canvas.save();
        canvas.translate(v.getScrollX(), v.getScrollY());
        if (v.getShadowRadius() > 0) {
            float off = v.getResources().getDisplayMetrics().density;
            p.setColor(v.getShadowColor());
            canvas.translate(0, off);
            canvas.drawPath(path, p);
            canvas.translate(0, -off);
        }
        p.setColor(v.getCurrentTextColor());
        canvas.drawPath(path, p);
        canvas.restore();
        return true;
    }
}
