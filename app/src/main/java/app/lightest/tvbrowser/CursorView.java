package app.lightest.tvbrowser;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** Mouse-style pointer drawn over the page so a D-pad remote can click anything. */
public final class CursorView extends View {
    private final Path arrow = new Path();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float scale;
    private float x, y;
    private boolean shown, placed;

    public CursorView(Context c, AttributeSet a) {
        super(c, a);
        scale = c.getResources().getDisplayMetrics().density * 1.25f;
        setFocusable(false);
        setClickable(false);
        arrow.moveTo(0, 0);
        arrow.lineTo(0, 17);
        arrow.lineTo(4.3f, 13.2f);
        arrow.lineTo(7.4f, 20.5f);
        arrow.lineTo(10.6f, 19.1f);
        arrow.lineTo(7.6f, 12f);
        arrow.lineTo(13f, 12f);
        arrow.close();
        fill.setColor(0xFFFFFFFF);
        fill.setStyle(Paint.Style.FILL);
        stroke.setColor(0xFF000000);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.6f);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    float x() { return x; }
    float y() { return y; }
    boolean placed() { return placed; }

    void moveTo(float nx, float ny) {
        invalidateAt();
        x = nx;
        y = ny;
        placed = true;
        invalidateAt();
    }

    void setShown(boolean s) {
        if (shown == s) return;
        shown = s;
        invalidateAt();
    }

    boolean isShown2() { return shown; }

    private void invalidateAt() {
        int pad = (int) (4 * scale);
        invalidate((int) x - pad, (int) y - pad, (int) (x + 16 * scale) + pad, (int) (y + 23 * scale) + pad);
    }

    @Override protected void onDraw(Canvas c) {
        if (!shown || !placed) return;
        c.save();
        c.translate(x, y);
        c.scale(scale, scale);
        c.drawPath(arrow, fill);
        c.drawPath(arrow, stroke);
        c.restore();
    }
}
