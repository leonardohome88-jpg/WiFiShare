package com.wifishare.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/** Imagen con zoom por pellizco, doble toque, desplazamiento y gesto lateral para cambiar de imagen. */
public final class ZoomImageView extends ImageView {
    public interface Nav { void next(); void prev(); void tap(); }

    private final Matrix m = new Matrix();
    private float scale = 1f, minScale = 1f;
    private final ScaleGestureDetector sg;
    private final GestureDetector gd;
    private Nav nav;

    public ZoomImageView(Context c) {
        super(c);
        setScaleType(ScaleType.MATRIX);
        sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float f = d.getScaleFactor();
                float ns = Math.max(minScale, Math.min(minScale * 8, scale * f));
                f = ns / scale;
                scale = ns;
                m.postScale(f, f, d.getFocusX(), d.getFocusY());
                clamp();
                return true;
            }
        });
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (scale > minScale * 1.05f) fit();
                else {
                    scale = minScale * 2.5f;
                    m.postScale(2.5f, 2.5f, e.getX(), e.getY());
                    clamp();
                }
                return true;
            }

            @Override public boolean onSingleTapConfirmed(MotionEvent e) { performClick(); return true; }

            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (scale > minScale * 1.01f) { m.postTranslate(-dx, -dy); clamp(); }
                return true;
            }

            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null || b == null || nav == null || scale > minScale * 1.01f) return false;
                float dx = b.getX() - a.getX();
                if (Math.abs(dx) > getWidth() / 6f && Math.abs(vx) > Math.abs(vy)) {
                    if (dx < 0) nav.next(); else nav.prev();
                    return true;
                }
                return false;
            }
        });
    }

    public void setNav(Nav n) { nav = n; }

    @Override public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        post(new Runnable() { @Override public void run() { fit(); } });
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        fit();
    }

    private void fit() {
        if (getDrawable() == null || getWidth() == 0) return;
        float dw = getDrawable().getIntrinsicWidth(), dh = getDrawable().getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) return;
        minScale = Math.min(getWidth() / dw, getHeight() / dh);
        scale = minScale;
        m.reset();
        m.postScale(scale, scale);
        m.postTranslate((getWidth() - dw * scale) / 2, (getHeight() - dh * scale) / 2);
        setImageMatrix(m);
    }

    private void clamp() {
        if (getDrawable() == null) return;
        RectF r = new RectF(0, 0, getDrawable().getIntrinsicWidth(), getDrawable().getIntrinsicHeight());
        m.mapRect(r);
        float dx = 0, dy = 0, w = getWidth(), h = getHeight();
        if (r.width() <= w) dx = (w - r.width()) / 2 - r.left;
        else if (r.left > 0) dx = -r.left;
        else if (r.right < w) dx = w - r.right;
        if (r.height() <= h) dy = (h - r.height()) / 2 - r.top;
        else if (r.top > 0) dy = -r.top;
        else if (r.bottom < h) dy = h - r.bottom;
        m.postTranslate(dx, dy);
        setImageMatrix(m);
    }

    @Override public boolean performClick() {
        super.performClick();
        if (nav != null) nav.tap();
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        sg.onTouchEvent(e);
        gd.onTouchEvent(e);
        return true;
    }
}
