package app.opener.formats;

import java.nio.charset.StandardCharsets;

/** Decoded pixels in 0xAARRGGBB order, not premultiplied. */
public final class Raster {
    private static final long MAX_PIXELS = 100_000_000;

    public final int width, height;
    public final int[] argb;
    /** Shown to the user next to the image size, for example when part of the file is damaged. */
    public String note;

    static final String DAMAGED = "File is damaged";

    Raster(int width, int height) throws FormatException {
        if (width <= 0 || height <= 0) throw new FormatException("Invalid image size: " + width + " x " + height);
        if ((long) width * height > MAX_PIXELS) throw new FormatException("Image is too large: " + width + " x " + height);
        this.width = width;
        this.height = height;
        argb = new int[width * height];
    }

    private Raster(int width, int height, int[] argb) {
        this.width = width;
        this.height = height;
        this.argb = argb;
    }

    static int rgb(int r, int g, int b) {
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    static int clamp(double v) {
        return v <= 0 || v != v ? 0 : v >= 255 ? 255 : (int) (v + 0.5);
    }

    /** Naive CMYK conversion; inputs are ink amounts 0-255. */
    static int cmyk(int c, int m, int y, int k) {
        return rgb((255 - c) * (255 - k) / 255, (255 - m) * (255 - k) / 255, (255 - y) * (255 - k) / 255);
    }

    void flipVertical() {
        int[] row = new int[width];
        for (int y = 0; y < height / 2; y++) {
            int a = y * width, b = (height - 1 - y) * width;
            System.arraycopy(argb, a, row, 0, width);
            System.arraycopy(argb, b, argb, a, width);
            System.arraycopy(row, 0, argb, b, width);
        }
    }

    /** Averages k x k blocks until the image has at most maxPixels pixels. */
    public Raster shrink(int maxPixels) {
        int k = 1;
        while ((long) (width / k) * (height / k) > maxPixels) k++;
        if (k == 1) return this;
        int w = Math.max(1, width / k), h = Math.max(1, height / k);
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                long a = 0, r = 0, g = 0, b = 0;
                int n = 0;
                for (int j = y * k; j < Math.min(height, y * k + k); j++) {
                    for (int i = x * k; i < Math.min(width, x * k + k); i++, n++) {
                        int c = argb[j * width + i], ca = c >>> 24;
                        a += ca;
                        r += ca * (c >> 16 & 255);
                        g += ca * (c >> 8 & 255);
                        b += ca * (c & 255);
                    }
                }
                if (a > 0) out[y * w + x] = (int) (a / n) << 24 | (int) (r / a) << 16 | (int) (g / a) << 8 | (int) (b / a);
            }
        }
        Raster r = new Raster(w, h, out);
        r.note = note;
        return r;
    }

    public static Raster decode(String format, byte[] d) throws FormatException {
        try {
            switch (format) {
                case "tga": return SimpleRasters.tga(d);
                case "pcx": return SimpleRasters.pcx(d);
                case "pnm": return SimpleRasters.pnm(d);
                case "qoi": return SimpleRasters.qoi(d);
                case "farbfeld": return SimpleRasters.farbfeld(d);
                case "hdr": return SimpleRasters.hdr(d);
                case "xbm": return SimpleRasters.xbm(new String(d, StandardCharsets.ISO_8859_1));
                case "xpm": return SimpleRasters.xpm(new String(d, StandardCharsets.ISO_8859_1));
                case "dds": return Dds.decode(d);
                case "psd": return Psd.decode(d);
                case "fits": return Fits.decode(d);
                case "xwd": return Xwd.decode(d);
                case "sun": return SunRaster.decode(d);
                case "tiff": return Tiff.decode(d);
                default: throw new FormatException("Unknown image format: " + format);
            }
        } catch (IndexOutOfBoundsException | java.nio.BufferUnderflowException | IllegalArgumentException
                | NegativeArraySizeException | ArithmeticException e) {
            throw new FormatException("The image file is damaged or truncated");
        }
    }

    /** Largest PNG or JPEG stored in an Apple icon file, or null. */
    public static byte[] icnsImage(byte[] d) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(d);
        byte[] best = null;
        for (int p = 8; p + 8 < d.length; ) {
            int len = b.getInt(p + 4);
            if (len < 8 || len > d.length - p) break;
            boolean ok = Sniffer.at(d, p + 8, "\u0089PNG") || Sniffer.at(d, p + 8, "\u00ff\u00d8\u00ff");
            if (ok && (best == null || len - 8 > best.length)) best = java.util.Arrays.copyOfRange(d, p + 8, p + len);
            p += len;
        }
        return best;
    }
}
