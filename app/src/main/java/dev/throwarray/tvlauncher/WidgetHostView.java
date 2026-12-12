package dev.throwarray.tvlauncher;

import android.appwidget.AppWidgetHostView;
import android.content.Context;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RemoteViews;

/**
 * Widget host view that makes a widget's tappable controls reachable with a D-pad: every clickable view gets
 * focusable plus a visible focus ring (RemoteViews views are only clickable, so they never took focus).
 */
final class WidgetHostView extends AppWidgetHostView {
    WidgetHostView(Context c) {
        super(c);
    }

    @Override
    public void updateAppWidget(RemoteViews remoteViews) {
        super.updateAppWidget(remoteViews);
        makeActionable(this, true);
    }

    private static void makeActionable(View v, boolean root) {
        if (!root && v.isClickable() && !v.isFocusable()) {
            v.setFocusable(true);
            if (Build.VERSION.SDK_INT >= 23 && v.getForeground() == null) {
                Context c = v.getContext();
                StateListDrawable ring = new StateListDrawable();
                ring.addState(new int[]{android.R.attr.state_focused},
                        UI.rect((UI.FOCUS & 0x00FFFFFF) | 0x55000000, UI.dp(c, 8), UI.dp(c, 3), UI.FOCUS));
                ring.addState(new int[]{}, UI.rect(0, UI.dp(c, 8), 0, 0));
                v.setForeground(ring);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) makeActionable(g.getChildAt(i), false);
        }
    }
}
