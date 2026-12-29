package app.opener;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;

final class ImagePane extends Pane {
    private final ZoomView zoom;

    ImagePane(Context c, Pictures p) {
        zoom = new ZoomView(c);
        zoom.setImage(p.drawable);
        view = zoom;
        info = p.info;
    }

    @Override void menu(Menu menu) {
        menu.add(0, R.id.background, 0, "Background");
    }

    @Override boolean onMenu(MenuItem item) {
        if (item.getItemId() != R.id.background) return false;
        zoom.nextBackground();
        return true;
    }
}
