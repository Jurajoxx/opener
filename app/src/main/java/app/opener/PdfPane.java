package app.opener;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.view.Menu;
import android.view.MenuItem;
import java.io.IOException;
import java.util.concurrent.Executor;

final class PdfPane extends Pane {
    private final MainActivity activity;
    private final PdfRenderer pdf;
    private final Executor worker;
    private final ZoomView zoom;
    private int page;

    /** Opens the document; call on the worker thread. */
    static PdfRenderer open(UriSource src) throws IOException {
        ParcelFileDescriptor fd = src.descriptor();
        try {
            return new PdfRenderer(fd);
        } catch (SecurityException e) {
            fd.close();
            throw new IOException("This PDF is protected by a password");
        } catch (IOException | RuntimeException e) {
            fd.close();
            throw e;
        }
    }

    PdfPane(MainActivity activity, PdfRenderer pdf, Executor worker) {
        this.activity = activity;
        this.pdf = pdf;
        this.worker = worker;
        zoom = new ZoomView(activity);
        zoom.swipe = this::turn;
        view = zoom;
        info = label();
        show();
    }

    private String label() {
        return "Page " + (page + 1) + " of " + pdf.getPageCount();
    }

    private void turn(int by) {
        int next = page + by;
        if (next < 0 || next >= pdf.getPageCount()) return;
        page = next;
        info = label();
        activity.updateInfo();
        show();
    }

    private void show() {
        int wanted = page;
        worker.execute(() -> {
            if (wanted != page) return;
            try (PdfRenderer.Page p = pdf.openPage(wanted)) {
                // Enough detail for about 3x zoom on a phone.
                float k = 3200f / Math.max(p.getWidth(), p.getHeight());
                Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(p.getWidth() * k)),
                        Math.max(1, Math.round(p.getHeight() * k)), Bitmap.Config.ARGB_8888);
                b.eraseColor(Color.WHITE);
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                BitmapDrawable d = new BitmapDrawable(activity.getResources(), b);
                d.setTargetDensity(b.getDensity());
                activity.runOnUiThread(() -> {
                    if (wanted == page) zoom.setImage(d);
                });
            } catch (RuntimeException | OutOfMemoryError e) {
                activity.runOnUiThread(() -> activity.toast("This page could not be drawn"));
            }
        });
    }

    @Override void menu(Menu menu) {
        if (pdf.getPageCount() < 2) return;
        menu.add(0, R.id.previous, 0, "Prev").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, R.id.next, 0, "Next").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
    }

    @Override boolean onMenu(MenuItem item) {
        if (item.getItemId() == R.id.previous) turn(-1);
        else if (item.getItemId() == R.id.next) turn(1);
        else return false;
        return true;
    }

    @Override void close() {
        worker.execute(pdf::close);
    }
}
