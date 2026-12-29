package app.opener;

import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

/** One way of showing a file. */
abstract class Pane {
    View view;
    /** Short facts shown under the file name. */
    String info = "";

    /** Adds this pane's own actions. */
    void menu(Menu menu) {}

    boolean onMenu(MenuItem item) {
        return false;
    }

    void resume() {}

    void pause() {}

    void close() {}
}
