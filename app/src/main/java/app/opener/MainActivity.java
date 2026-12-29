package app.opener;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import app.opener.formats.Mesh;
import app.opener.formats.Models;
import app.opener.formats.Sniffer;
import app.opener.formats.Source;
import app.opener.formats.TextFile;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** The whole app: picks or receives a file, finds out what it is and shows it. */
public final class MainActivity extends Activity {
    private enum Mode { AUTO, TEXT, HEX, WEB }

    private static final int PICK = 1;
    private static final int MAX_TEXT = 16 << 20;
    private static final int MAX_HEX = 32 << 20;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private FrameLayout root;
    private Uri uri;
    private Pane pane;
    /** The current file can also be rendered by the browser engine. */
    private boolean web;
    /** Increases with every load so that results of abandoned ones are dropped. */
    private int generation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        root = new FrameLayout(this);
        setContentView(root);
        Intent i = getIntent();
        Uri given = i.getData();
        if (given == null && Intent.ACTION_SEND.equals(i.getAction())) given = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (given == null && state != null) given = state.getParcelable("uri");
        if (given != null) open(given, Mode.AUTO);
        else message("View images, text and 3D models.\nNothing leaves this device.");
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putParcelable("uri", uri);
    }

    @Override protected void onResume() {
        super.onResume();
        if (pane != null) pane.resume();
    }

    @Override protected void onPause() {
        if (pane != null) pane.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        generation++;
        if (pane != null) pane.close();
        worker.shutdown();
        super.onDestroy();
    }

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            startActivityForResult(i, PICK);
        } catch (ActivityNotFoundException e) {
            toast("This device has no file picker");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == PICK && result == RESULT_OK && data != null && data.getData() != null) {
            open(data.getData(), Mode.AUTO);
        }
    }

    void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    void updateInfo() {
        getActionBar().setSubtitle(pane == null ? null : pane.info);
    }

    /** Shows text with an "Open file" button below. */
    private void message(String text) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, pad);
        t.setTextIsSelectable(true);
        Button b = new Button(this);
        b.setText("Open file");
        b.setOnClickListener(v -> pick());
        box.addView(t);
        box.addView(b, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        show(null, box);
    }

    private void show(Pane next, View view) {
        if (pane != null) {
            pane.pause();
            root.removeAllViews();
            pane.close();
        }
        pane = next;
        root.removeAllViews();
        root.addView(view);
        updateInfo();
        invalidateOptionsMenu();
    }

    /** Runs the slow part on the worker thread, then builds the pane on the UI thread. */
    void load(Callable<Supplier<Pane>> work) {
        int id = ++generation;
        ProgressBar bar = new ProgressBar(this);
        root.addView(bar, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        worker.execute(() -> {
            if (id != generation) return;
            Supplier<Pane> result;
            try {
                result = work.call();
            } catch (OutOfMemoryError e) {
                result = null;
                fail(id, "This file is too large for the memory of this device.");
            } catch (SecurityException e) {
                result = null;
                fail(id, "Android does not allow access to this file. Use “Open file” to pick it instead.");
            } catch (Exception | StackOverflowError e) {
                result = null;
                String m = e.getMessage();
                fail(id, "Could not show this file.\n\n" + (m == null ? e.getClass().getSimpleName() : m)
                        + "\n\nThe ⋮ menu can still show it as text or hex.");
            }
            Supplier<Pane> ready = result;
            if (ready != null) runOnUiThread(() -> {
                if (id != generation) return;
                try {
                    Pane p = ready.get();
                    show(p, p.view);
                } catch (RuntimeException e) {
                    message("Could not show this file.\n\n" + e.getMessage());
                }
            });
        });
    }

    private void fail(int id, String text) {
        runOnUiThread(() -> {
            if (id == generation) message(text);
        });
    }

    private void open(Uri target, Mode mode) {
        uri = target;
        web = false;
        String last = target.getLastPathSegment();
        setTitle(last == null ? getString(R.string.app_name) : last.substring(last.lastIndexOf('/') + 1));
        load(() -> {
            UriSource src = UriSource.create(getContentResolver(), target);
            runOnUiThread(() -> {
                if (target.equals(uri)) setTitle(src.name);
            });
            return prepare(src, src, mode);
        });
    }

    private Supplier<Pane> prepare(UriSource file, Source src, Mode mode) throws Exception {
        Sniffer.Result type = Sniffer.sniff(src.ext(), src.head(Sniffer.HEAD), src.size());
        if (type.kind == Sniffer.Kind.GZIP && mode != Mode.HEX && src == file) {
            return prepare(file, src.gunzipped(), mode);
        }
        boolean svg = type.kind == Sniffer.Kind.SVG;
        web = svg || Arrays.asList("html", "htm", "xhtml").contains(type.format);
        if (mode == Mode.TEXT) return text(src, svg ? "svg" : src.ext());
        if (mode == Mode.HEX) return hex(src);
        if (mode == Mode.WEB) {
            String s = new TextFile(src.all(), null).text;
            return () -> new WebPane(this, s, svg);
        }
        switch (type.kind) {
            case TEXT: return text(src, type.format);
            case SVG: return picture(Pictures.svg(src));
            case IMAGE: return picture(Pictures.decode(getResources(), src, false, type.format));
            case RASTER: return picture(Pictures.decode(getResources(), src, true, type.format));
            case MODEL: return model(type.format, src);
            case ZIP: return archive(src);
            case PDF: {
                PdfRenderer pdf = PdfPane.open(file);
                return () -> new PdfPane(this, pdf, worker);
            }
            default: return hex(src);
        }
    }

    private Supplier<Pane> picture(Pictures p) {
        return () -> new ImagePane(this, p);
    }

    private Supplier<Pane> model(String format, Source src) throws Exception {
        Mesh mesh = Models.load(format, src);
        return () -> new ModelPane(this, mesh);
    }

    private Supplier<Pane> text(Source src, String ext) throws IOException {
        byte[] b = src.head(MAX_TEXT + 1);
        boolean cut = b.length > MAX_TEXT;
        if (cut) b = Arrays.copyOf(b, MAX_TEXT);
        TextPane.Data d = new TextPane.Data(b, ext, cut ? ", first 16 MB only" : "", null);
        return () -> new TextPane(this, d);
    }

    private Supplier<Pane> hex(Source src) throws IOException {
        byte[] b = src.head(MAX_HEX + 1);
        boolean cut = b.length > MAX_HEX;
        byte[] shown = cut ? Arrays.copyOf(b, MAX_HEX) : b;
        return () -> new HexPane(this, shown, cut ? " (start of the file)" : "");
    }

    /** Shows the picture or model inside known container formats, otherwise a list of the contents. */
    private Supplier<Pane> archive(Source src) throws Exception {
        StringBuilder names = new StringBuilder();
        byte[] buf = new byte[1 << 16];
        try (ZipInputStream zip = new ZipInputStream(src.open())) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (e.getName().equals("3D/3dmodel.model")) return model("3mf", src);
                boolean merged = e.getName().equals("mergedimage.png"); // Krita and OpenRaster
                ByteArrayOutputStream out = merged ? new ByteArrayOutputStream() : null;
                long size = 0;
                int n;
                while ((n = zip.read(buf)) > 0) {
                    size += n;
                    if (merged) out.write(buf, 0, n);
                }
                if (merged) return picture(Pictures.decode(getResources(), Source.of("", out.toByteArray()), false, "png"));
                names.append(String.format(java.util.Locale.ROOT, "%,14d  %s\n", size, e.getName()));
            }
        }
        TextPane.Data d = new TextPane.Data(names.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8), "zip",
                ", archive contents", null);
        return () -> new TextPane(this, d);
    }

    @Override public boolean onCreateOptionsMenu(Menu menu) {
        if (pane != null) pane.menu(menu);
        menu.add(0, R.id.open, 0, "Open file…");
        if (uri != null) {
            SubMenu as = menu.addSubMenu("View as");
            as.add(0, R.id.as_auto, 0, "Automatic");
            as.add(0, R.id.as_text, 0, "Text");
            as.add(0, R.id.as_hex, 0, "Hex");
            if (web) as.add(0, R.id.as_web, 0, "Web page (offline)");
        }
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.open) pick();
        else if (id == R.id.as_auto) open(uri, Mode.AUTO);
        else if (id == R.id.as_text) open(uri, Mode.TEXT);
        else if (id == R.id.as_hex) open(uri, Mode.HEX);
        else if (id == R.id.as_web) open(uri, Mode.WEB);
        else return pane != null && pane.onMenu(item) || super.onOptionsItemSelected(item);
        return true;
    }
}
