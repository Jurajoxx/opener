package app.opener;

import android.annotation.SuppressLint;
import android.content.Context;
import android.opengl.GLSurfaceView;
import android.view.GestureDetector;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import app.opener.formats.Mesh;
import java.util.Locale;
import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;

/** 3D view: one finger rotates, two fingers move and zoom, double tap resets. */
final class ModelPane extends Pane {
    private final Surface surface;
    private final ModelRenderer renderer;

    ModelPane(Context c, Mesh mesh) {
        renderer = new ModelRenderer(mesh);
        surface = new Surface(c, renderer);
        view = surface;
        StringBuilder b = new StringBuilder();
        if (mesh.triangles.count > 0) b.append(count(mesh.triangles.count / 3, "triangle"));
        if (mesh.lines.count > 0) b.append(count(mesh.lines.count / 2, "segment"));
        if (mesh.points.count > 0) b.append(count(mesh.points.count, "point"));
        b.append(String.format(Locale.ROOT, "%.4g × %.4g × %.4g", mesh.max[0] - mesh.min[0], mesh.max[1] - mesh.min[1],
                mesh.max[2] - mesh.min[2]));
        if (mesh.note != null) b.append(". ").append(mesh.note);
        info = b.toString();
    }

    private static String count(long n, String what) {
        return String.format(Locale.ROOT, "%,d %s%s, ", n, what, n == 1 ? "" : "s");
    }

    @Override void menu(Menu menu) {
        menu.add(0, R.id.edges, 0, "Show edges").setCheckable(true).setChecked(renderer.edges);
        menu.add(0, R.id.reset, 0, "Reset view");
    }

    @Override boolean onMenu(MenuItem item) {
        if (item.getItemId() == R.id.edges) {
            renderer.edges = !renderer.edges;
            item.setChecked(renderer.edges);
        } else if (item.getItemId() == R.id.reset) {
            renderer.reset();
        } else {
            return false;
        }
        surface.requestRender();
        return true;
    }

    @Override void resume() {
        surface.onResume();
    }

    @Override void pause() {
        surface.onPause();
    }

    private static final class Surface extends GLSurfaceView {
        private final ModelRenderer renderer;
        private final ScaleGestureDetector pinch;
        private final GestureDetector taps;
        private float lastX, lastY;
        private int lastPointers;

        Surface(Context c, ModelRenderer r) {
            super(c);
            renderer = r;
            setEGLContextClientVersion(3);
            setEGLConfigChooser((egl, display) -> {
                for (int samples = 4; samples >= 0; samples -= 4) {
                    int[] want = {EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
                            EGL10.EGL_DEPTH_SIZE, 16, EGL10.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */,
                            EGL10.EGL_SAMPLE_BUFFERS, samples > 0 ? 1 : 0, EGL10.EGL_SAMPLES, samples, EGL10.EGL_NONE};
                    EGLConfig[] found = new EGLConfig[1];
                    int[] n = new int[1];
                    if (egl.eglChooseConfig(display, want, found, 1, n) && n[0] > 0) return found[0];
                }
                throw new IllegalArgumentException("OpenGL ES 3 is not available");
            });
            setPreserveEGLContextOnPause(true);
            setRenderer(r);
            setRenderMode(RENDERMODE_WHEN_DIRTY);
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    renderer.zoom(d.getScaleFactor());
                    return true;
                }
            });
            pinch.setQuickScaleEnabled(false);
            taps = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDoubleTap(MotionEvent e) {
                    renderer.reset();
                    return true;
                }
            });
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            pinch.onTouchEvent(e);
            taps.onTouchEvent(e);
            int n = e.getPointerCount();
            float x = 0, y = 0;
            for (int i = 0; i < n; i++) {
                x += e.getX(i) / n;
                y += e.getY(i) / n;
            }
            // The centre jumps when a finger is added or lifted, so skip those events.
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && n == lastPointers) {
                float dx = (x - lastX) / getHeight(), dy = (y - lastY) / getHeight();
                if (n == 1) renderer.rotate(dx, dy);
                else renderer.pan(dx, dy);
            }
            lastPointers = e.getActionMasked() == MotionEvent.ACTION_POINTER_UP ? -1 : n;
            lastX = x;
            lastY = y;
            requestRender();
            return true;
        }
    }
}
