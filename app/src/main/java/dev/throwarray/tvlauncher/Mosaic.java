package dev.throwarray.tvlauncher;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/**
 * Windows-8-style tile mosaic: a fixed grid of equal cells where a child can span several columns/rows
 * (1x1 tiles, bigger widgets). Placement and sizes are exact, so widgets line up with the tiles.
 */
final class Mosaic extends ViewGroup {
    static final class LP extends MarginLayoutParams {
        int row, col, cs = 1, rs = 1;

        LP() {
            super(-2, -2);
        }
    }

    private int cols;
    private final int cellW, cellH;

    Mosaic(Context c, int cols, int cellW, int cellH) {
        super(c);
        this.cols = cols;
        this.cellW = cellW;
        this.cellH = cellH;
        setClipChildren(false);
        setClipToPadding(false);
    }

    /** Sets the number of columns once the placement is known (sideways scrolling). */
    void setCols(int c) {
        cols = Math.max(1, c);
        requestLayout();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int rows = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            LP lp = (LP) v.getLayoutParams();
            int w = lp.cs * cellW - lp.leftMargin - lp.rightMargin;
            int h = lp.rs * cellH - lp.topMargin - lp.bottomMargin;
            v.measure(MeasureSpec.makeMeasureSpec(Math.max(0, w), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(Math.max(0, h), MeasureSpec.EXACTLY));
            rows = Math.max(rows, lp.row + lp.rs);
        }
        setMeasuredDimension(cols * cellW, rows * cellH);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            LP lp = (LP) v.getLayoutParams();
            int left = lp.col * cellW + lp.leftMargin, top = lp.row * cellH + lp.topMargin;
            v.layout(left, top, left + v.getMeasuredWidth(), top + v.getMeasuredHeight());
        }
    }

    @Override protected boolean checkLayoutParams(ViewGroup.LayoutParams p) {
        return p instanceof LP;
    }

    @Override protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new LP();
    }

    @Override protected ViewGroup.LayoutParams generateLayoutParams(ViewGroup.LayoutParams p) {
        return new LP();
    }

    @Override public ViewGroup.LayoutParams generateLayoutParams(AttributeSet attrs) {
        return new LP();
    }

    /**
     * Column-first placement for sideways scrolling: fills each column top to bottom, 'rows' high (or as high as the
     * tallest item), then moves right. Columns are unlimited. Returns {row, col}.
     */
    static int[][] placeColumns(int[][] spans, int rows) {
        int high = rows;
        for (int[] sp : spans) high = Math.max(high, sp[1]);
        java.util.Set<Long> used = new java.util.HashSet<>();
        int[][] pos = new int[spans.length][2];
        int cr = 0, cc = 0;
        for (int i = 0; i < spans.length; i++) {
            int cs = spans[i][0], rs = spans[i][1];
            boolean placed = false;
            for (int c = cc; !placed; c++) {
                for (int r = c == cc ? cr : 0; r + rs <= high && !placed; r++) {
                    boolean free = true;
                    for (int x = c; x < c + cs; x++) for (int y = r; y < r + rs; y++) free &= !used.contains(x * 1000L + y);
                    if (!free) continue;
                    for (int x = c; x < c + cs; x++) for (int y = r; y < r + rs; y++) used.add(x * 1000L + y);
                    pos[i][0] = r;
                    pos[i][1] = c;
                    cc = c;
                    cr = r + rs;
                    placed = true;
                }
            }
        }
        return pos;
    }

    /** Flow placement: entries keep their order, skipping cells already covered by taller neighbours. Returns {row, col}. */
    static int[][] place(int[][] spans, int cols) {
        java.util.List<boolean[]> occ = new java.util.ArrayList<>();
        int[][] pos = new int[spans.length][2];
        int cr = 0, cc = 0;
        for (int i = 0; i < spans.length; i++) {
            int cs = Math.min(spans[i][0], cols), rs = spans[i][1];
            boolean placed = false;
            for (int r = cr; !placed; r++) {
                for (int c = (r == cr ? cc : 0); c + cs <= cols && !placed; c++) {
                    if (free(occ, r, c, cs, rs, cols)) {
                        mark(occ, r, c, cs, rs, cols);
                        pos[i][0] = r;
                        pos[i][1] = c;
                        cr = r;
                        cc = c + cs;
                        placed = true;
                    }
                }
            }
        }
        return pos;
    }

    private static boolean free(java.util.List<boolean[]> occ, int r, int c, int cs, int rs, int cols) {
        for (int y = r; y < r + rs; y++) {
            if (y >= occ.size()) continue;
            for (int x = c; x < c + cs; x++) if (occ.get(y)[x]) return false;
        }
        return true;
    }

    private static void mark(java.util.List<boolean[]> occ, int r, int c, int cs, int rs, int cols) {
        while (occ.size() < r + rs) occ.add(new boolean[cols]);
        for (int y = r; y < r + rs; y++) for (int x = c; x < c + cs; x++) occ.get(y)[x] = true;
    }
}
