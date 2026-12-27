package dev.throwarray.tvlauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.widget.TextClock;

/** A TextClock drawn like PlainText (no high-contrast outline). */
class PlainClock extends TextClock {
    PlainClock(Context c) {
        super(c);
        PlainText.read(c);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!PlainText.draw(this, canvas)) super.onDraw(canvas);
    }
}
