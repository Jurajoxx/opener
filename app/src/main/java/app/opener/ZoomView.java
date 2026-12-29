package app.opener;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

/** Shows a drawable with pinch zoom, pan, fling and double-tap zoom. */
final class ZoomView extends View {
    interface Swipe {
        void swipe(int direction);
    }

    private static final int[] BACKGROUNDS = {0, 0xffffffff, 0xff000000, 0xff808080};

    private Drawable image;
    private final Matrix matrix = new Matrix();
    private float scale, x, y;
    private float fit = 1;
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private final OverScroller scroller;
    private final Paint checker = new Paint();
    private final Paint plain = new Paint();
    private final RectF area = new RectF();
    private int background;
    Swipe swipe;

    ZoomView(Context c) {
        super(c);
        scroller = new OverScroller(c);
        int s = Math.round(8 * getResources().getDisplayMetrics().density);
        Bitmap tile = Bitmap.createBitmap(new int[] {0xffffffff, 0xffdddddd, 0xffdddddd, 0xffffffff}, 2, 2,
                Bitmap.Config.ARGB_8888);
        BitmapShader shader = new BitmapShader(Bitmap.createScaledBitmap(tile, s * 2, s * 2, false),
                Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        checker.setShader(shader);
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                zoom(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) {
                scroller.forceFinished(true);
                return true;
            }

            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                x -= dx;
                y -= dy;
                settle();
                return true;
            }

            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (swipe != null && scale <= fit * 1.01f) {
                    if (Math.abs(vx) > Math.abs(vy) * 1.5f) swipe.swipe(vx < 0 ? 1 : -1);
                    return true;
                }
                int w = Math.round(getWidth() - image.getIntrinsicWidth() * scale);
                int h = Math.round(getHeight() - image.getIntrinsicHeight() * scale);
                scroller.fling((int) x, (int) y, (int) vx, (int) vy, Math.min(0, w), 0, Math.min(0, h), 0);
                postInvalidateOnAnimation();
                return true;
            }

            @Override public boolean onDoubleTap(MotionEvent e) {
                // Fill the screen when that is a real step, as with long screenshots.
                float fill = Math.max(getWidth() / (float) image.getIntrinsicWidth(),
                        getHeight() / (float) image.getIntrinsicHeight()) / fit;
                zoom(scale > fit * 1.3f ? fit / scale : fill > 1.5f ? fill : 3, e.getX(), e.getY());
                return true;
            }
        });
    }

    void setImage(Drawable d) {
        if (image != null) image.setCallback(null);
        image = d;
        d.setCallback(this);
        d.setBounds(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
        fit();
    }

    void nextBackground() {
        background = (background + 1) % BACKGROUNDS.length;
        invalidate();
    }

    private void fit() {
        if (image == null || getWidth() == 0 || getHeight() == 0) return;
        fit = Math.min(getWidth() / (float) image.getIntrinsicWidth(), getHeight() / (float) image.getIntrinsicHeight());
        scale = fit;
        settle();
    }

    private void zoom(float factor, float cx, float cy) {
        float next = Math.max(fit, Math.min(fit * 200, scale * factor));
        x = cx - (cx - x) * next / scale;
        y = cy - (cy - y) * next / scale;
        scale = next;
        settle();
    }

    /** Keeps the image on screen, centred along any axis where it is smaller than the view. */
    private void settle() {
        x = clamp(x, getWidth() - image.getIntrinsicWidth() * scale);
        y = clamp(y, getHeight() - image.getIntrinsicHeight() * scale);
        invalidate();
    }

    private static float clamp(float v, float room) {
        return room >= 0 ? room / 2 : Math.max(room, Math.min(0, v));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        fit();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (image == null) return false;
        pinch.onTouchEvent(e);
        gestures.onTouchEvent(e);
        return true;
    }

    @Override public void computeScroll() {
        if (image != null && scroller.computeScrollOffset()) {
            x = scroller.getCurrX();
            y = scroller.getCurrY();
            settle();
        }
    }

    @Override protected boolean verifyDrawable(Drawable who) {
        return who == image || super.verifyDrawable(who);
    }

    @Override public void invalidateDrawable(Drawable who) {
        invalidate(); // animation frames: the default would invalidate untransformed bounds
    }

    @Override protected void onDraw(Canvas canvas) {
        if (image == null || scale == 0) return;
        plain.setColor(BACKGROUNDS[background]);
        area.set(x, y, x + image.getIntrinsicWidth() * scale, y + image.getIntrinsicHeight() * scale);
        canvas.drawRect(area, background == 0 ? checker : plain);
        matrix.setScale(scale, scale);
        matrix.postTranslate(x, y);
        canvas.save();
        canvas.concat(matrix);
        // Show crisp pixels rather than a blur when zoomed far in.
        image.setFilterBitmap(scale < 4);
        image.draw(canvas);
        canvas.restore();
    }
}
