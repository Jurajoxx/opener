package app.opener;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import app.opener.formats.FormatException;
import app.opener.formats.Raster;
import app.opener.formats.Source;
import com.caverock.androidsvg.SVG;
import com.caverock.androidsvg.SVGExternalFileResolver;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/** Turns image files into drawables. */
final class Pictures {
    /** Bigger images are reduced while decoding to keep memory use sane. */
    private static final int MAX_PIXELS = 24_000_000;
    /** Largest bitmap edge every GPU can draw in one piece. */
    private static final int MAX_EDGE = 4096;

    final Drawable drawable;
    final String info;

    private Pictures(Drawable drawable, String info) {
        this.drawable = drawable;
        this.info = info;
    }

    static Pictures decode(Resources res, Source src, boolean raster, String format) throws IOException {
        byte[] data = src.all();
        if (!raster) return system(res, data);
        if (format.equals("icns")) {
            byte[] inner = Raster.icnsImage(data);
            if (inner == null) throw new FormatException("This icon has no PNG or JPEG image inside");
            return system(res, inner);
        }
        // Camera raw files are TIFF containers; Android can develop them, our decoder would find only a thumbnail.
        boolean raw = format.equals("tiff") && !src.ext().startsWith("tif");
        if (raw) {
            try {
                return system(res, data);
            } catch (IOException e) {
                // fall through
            }
        }
        Raster r = Raster.decode(format, data);
        String info = r.width + " × " + r.height + (r.note == null ? "" : ". " + r.note);
        r = r.shrink(MAX_PIXELS);
        return new Pictures(wrap(res, Bitmap.createBitmap(r.argb, r.width, r.height, Bitmap.Config.ARGB_8888)), info);
    }

    private static Pictures system(Resources res, byte[] data) throws IOException {
        String[] info = {""};
        Drawable d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(data)), (dec, header, s) -> {
            int w = header.getSize().getWidth(), h = header.getSize().getHeight();
            info[0] = w + " × " + h;
            int k = 1;
            while ((long) (w / k) * (h / k) > MAX_PIXELS) k++;
            if (k > 1) dec.setTargetSampleSize(k);
            if (!header.isAnimated()) dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            dec.setOnPartialImageListener(e -> true); // show what there is of a truncated file
        });
        if (d instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) d).start();
        if (d instanceof BitmapDrawable) d = wrap(res, ((BitmapDrawable) d).getBitmap());
        return new Pictures(d, info[0]);
    }

    private static Drawable wrap(Resources res, Bitmap b) {
        if (b.getWidth() > MAX_EDGE || b.getHeight() > MAX_EDGE) return new Tiles(b);
        BitmapDrawable d = new BitmapDrawable(res, b);
        d.setTargetDensity(b.getDensity()); // one drawable unit per pixel
        return d;
    }

    static Pictures svg(Source src) throws Exception {
        // Fonts named in the file are looked up on the device, falling back to its sans-serif instead of a serif.
        SVG.registerExternalFileResolver(new SVGExternalFileResolver() {
            @Override public Typeface resolveFont(String family, int weight, String style) {
                boolean italic = !"Normal".equalsIgnoreCase(style);
                return Typeface.create(Typeface.create(family, Typeface.NORMAL), Math.max(1, Math.min(1000, weight)), italic);
            }
        });
        SVG svg;
        try (InputStream in = src.open()) {
            svg = SVG.getFromInputStream(in);
        }
        float w = svg.getDocumentWidth(), h = svg.getDocumentHeight();
        RectF box = svg.getDocumentViewBox();
        if (box != null && (box.width() <= 0 || box.height() <= 0)) box = null;
        if (w <= 0 || h <= 0) {
            if (box != null) {
                // One missing side follows from the aspect ratio.
                float ratio = box.width() / box.height();
                if (w > 0) h = w / ratio;
                else if (h > 0) w = h * ratio;
                else {
                    w = box.width();
                    h = box.height();
                }
            } else {
                if (w <= 0) w = 512;
                if (h <= 0) h = 512;
            }
        }
        if (box == null) svg.setDocumentViewBox(0, 0, w, h);
        String info = Math.round(w) + " × " + Math.round(h);
        // Drawn as vectors at any zoom; this size only sets the coordinate range.
        float k = 1024 / Math.max(w, h);
        int pw = Math.max(1, Math.round(w * k)), ph = Math.max(1, Math.round(h * k));
        svg.setDocumentWidth("100%");
        svg.setDocumentHeight("100%");
        return new Pictures(new Vector(svg.renderToPicture(pw, ph)), info);
    }

    private abstract static class Simple extends Drawable {
        @Override public void setAlpha(int alpha) {}

        @Override public void setColorFilter(ColorFilter filter) {}

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static final class Vector extends Simple {
        final Picture picture;

        Vector(Picture picture) {
            this.picture = picture;
        }

        @Override public void draw(Canvas c) {
            c.save();
            c.clipRect(0, 0, picture.getWidth(), picture.getHeight());
            c.drawPicture(picture);
            c.restore();
        }

        @Override public int getIntrinsicWidth() {
            return picture.getWidth();
        }

        @Override public int getIntrinsicHeight() {
            return picture.getHeight();
        }
    }

    /** A bitmap too long for one GPU texture, such as a scrolling screenshot. */
    private static final class Tiles extends Simple {
        static final int SIZE = 2048;
        final int width, height;
        final Bitmap[] tiles;
        final int across;
        final Paint paint = new Paint();

        Tiles(Bitmap b) {
            width = b.getWidth();
            height = b.getHeight();
            across = (width + SIZE - 1) / SIZE;
            tiles = new Bitmap[across * ((height + SIZE - 1) / SIZE)];
            for (int i = 0; i < tiles.length; i++) {
                int x = i % across * SIZE, y = i / across * SIZE;
                tiles[i] = Bitmap.createBitmap(b, x, y, Math.min(SIZE, width - x), Math.min(SIZE, height - y));
            }
        }

        @Override public void setFilterBitmap(boolean filter) {
            paint.setFilterBitmap(filter);
        }

        @Override public void draw(Canvas c) {
            for (int i = 0; i < tiles.length; i++) c.drawBitmap(tiles[i], i % across * SIZE, i / across * SIZE, paint);
        }

        @Override public int getIntrinsicWidth() {
            return width;
        }

        @Override public int getIntrinsicHeight() {
            return height;
        }
    }
}
