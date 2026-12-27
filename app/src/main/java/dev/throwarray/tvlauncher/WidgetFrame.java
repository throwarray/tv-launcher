package dev.throwarray.tvlauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Focusable tile around an AppWidgetHostView, with deterministic D-pad behaviour:
 * - Normally the frame is the only focus stop (the widget's insides are blocked), so arrows always move
 *   cleanly between tiles and widgets.
 * - OK on the frame: a widget with no tappable controls runs the call-to-action (open its app); one control is
 *   pressed directly; several controls enter "controls mode" where arrows move between them and Back leaves.
 * - Holding OK opens the widget menu, wherever focus is.
 * - The border is drawn from live focus state on every draw, so it can't get stuck.
 */
final class WidgetFrame extends FrameLayout {
    private static boolean hinted;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int radiusPx;
    private final float stroke;
    private final Runnable onCta, onLong;
    private boolean longFired, moving, controls, swallowBackUp;

    private final Runnable longRun = new Runnable() {
        @Override public void run() {
            longFired = true;
            onLong.run();
        }
    };

    WidgetFrame(Context c, final int radiusPx, Runnable onCta, Runnable onLong) {
        super(c);
        this.radiusPx = radiusPx;
        this.onCta = onCta;
        this.onLong = onLong;
        stroke = UI.dp(c, 3);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        setFocusable(true);
        setClickable(true);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radiusPx);
            }
        });
        setClipToOutline(true);
        setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { activate(); }
        });
    }

    void setFill(int fill) {
        setBackground(UI.rect(fill, radiusPx, 0, 0));
    }

    void setMoving(boolean m) {
        moving = m;
        invalidate();
    }

    // ------------------------------------------------------------------ controls mode

    private List<View> actions() {
        List<View> out = new ArrayList<>();
        if (getChildCount() > 0) collect(getChildAt(0), out, true);
        return out;
    }

    private static void collect(View v, List<View> out, boolean root) {
        if (!root && v.isShown() && v.isEnabled() && v.isClickable() && v.isFocusable()) out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out, false);
        }
    }

    private void activate() {
        List<View> acts = actions();
        if (acts.isEmpty()) {
            onCta.run();
        } else if (acts.size() == 1) {
            acts.get(0).performClick();
        } else {
            enterControls(acts.get(0));
        }
    }

    private void enterControls(View first) {
        controls = true;
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        if (!first.requestFocus()) {
            exitControls();
            onCta.run();
            return;
        }
        invalidate();
        if (!hinted) {
            hinted = true;
            Toast.makeText(getContext(), "Widget controls: arrows move, OK presses, Back leaves", Toast.LENGTH_SHORT).show();
        }
    }

    private void exitControls() {
        controls = false;
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        requestFocus();
        invalidate();
    }

    private static boolean inside(View v, View ancestor) {
        while (v != null && v != ancestor) {
            android.view.ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return v == ancestor && v != null;
    }

    private static int dirOf(int kc) {
        switch (kc) {
            case KeyEvent.KEYCODE_DPAD_LEFT: return View.FOCUS_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return View.FOCUS_RIGHT;
            case KeyEvent.KEYCODE_DPAD_UP: return View.FOCUS_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return View.FOCUS_DOWN;
            default: return 0;
        }
    }

    private void navigateControls(int dir) {
        View f = findFocus();
        View n = f == null ? null : f.focusSearch(dir);
        if (n != null && n != f && getChildCount() > 0 && n != getChildAt(0) && inside(n, getChildAt(0))) {
            n.requestFocus(dir);
            return;
        }
        exitControls(); // nothing further inside in that direction: leave the widget and keep going
        View out = focusSearch(dir);
        if (out != null && out != this && !inside(out, this)) out.requestFocus(dir);
    }

    // ------------------------------------------------------------------ drawing / focus bookkeeping

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (moving || hasFocus()) {
            paint.setColor(moving ? UI.HIGHLIGHT : (controls ? UI.FOCUS : UI.HIGHLIGHT));
            float h = stroke / 2f;
            canvas.drawRoundRect(h, h, getWidth() - h, getHeight() - h, radiusPx, radiusPx, paint);
        }
    }

    @Override
    protected void onFocusChanged(boolean gained, int direction, Rect previouslyFocused) {
        super.onFocusChanged(gained, direction, previouslyFocused);
        invalidate();
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        invalidate();
    }

    @Override
    public void clearChildFocus(View child) {
        super.clearChildFocus(child);
        if (controls && !hasFocus()) { // focus left while in controls mode (e.g. a flyout opened): reset
            controls = false;
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        }
        invalidate();
    }

    // ------------------------------------------------------------------ keys

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int kc = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (controls && hasFocus()) {
            if (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_ESCAPE) {
                if (down) {
                    swallowBackUp = true;
                    exitControls();
                }
                return true;
            }
            int dir = dirOf(kc);
            if (dir != 0) {
                if (down) navigateControls(dir);
                return true;
            }
        }
        if (!down && swallowBackUp && (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_ESCAPE)) {
            swallowBackUp = false;
            return true;
        }
        if (hasFocus() && (kc == KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER
                || kc == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            if (down) {
                if (e.getRepeatCount() == 0) {
                    longFired = false;
                    postDelayed(longRun, ViewConfiguration.getLongPressTimeout());
                } else if (longFired) {
                    return true;
                }
            } else {
                removeCallbacks(longRun);
                if (longFired) {
                    longFired = false;
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(e);
    }
}
