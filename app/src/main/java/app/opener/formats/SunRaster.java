package app.opener.formats;

import java.nio.ByteBuffer;

/** Sun rasterfile: old, standard, run-length encoded and RGB types. */
final class SunRaster {
    private SunRaster() {}

    static Raster decode(byte[] d) throws FormatException {
        ByteBuffer b = ByteBuffer.wrap(d); // big-endian
        int depth = b.getInt(12), type = b.getInt(20), mapType = b.getInt(24), mapLength = b.getInt(28);
        if (type < 0 || type > 3) {
            throw new FormatException("Unsupported Sun Raster type " + type + (type == 4 ? " (TIFF)" : type == 5 ? " (IFF)" : ""));
        }
        if (depth != 1 && depth != 8 && depth != 24 && depth != 32) {
            throw new FormatException("Unsupported Sun Raster depth: " + depth + "-bit");
        }
        if (mapLength < 0 || mapLength > d.length - 32) throw new FormatException("The Sun Raster colour map is damaged");
        if (mapLength > 0 && mapType != 1) throw new FormatException("Unsupported Sun Raster colour map type " + mapType);
        Raster r = new Raster(b.getInt(4), b.getInt(8));
        int w = r.width, colors = mapLength / 3, p = 32 + mapLength;
        long stride = ((long) w * depth + 15) / 16 * 2, size = stride * r.height;
        if (size > Integer.MAX_VALUE - 16) throw new FormatException("Image is too large: " + w + " x " + r.height);
        if (p >= d.length) throw new FormatException("The Sun Raster file has no image data");
        if (type == 2) {
            // An escape 80 n v stands for n + 1 times v, 80 00 for a single 80. Runs may cross rows.
            byte[] out = new byte[(int) size];
            int n = 0;
            while (n < size && p < d.length) {
                byte v = d[p++];
                int run = 1;
                if (v == (byte) 0x80) {
                    if (p >= d.length) break;
                    int count = d[p++] & 0xff;
                    if (count > 0) {
                        if (p >= d.length) break;
                        v = d[p++];
                        run = count + 1;
                    }
                }
                for (; run > 0 && n < size; run--) out[n++] = v;
            }
            if (n < size) r.note = Raster.DAMAGED;
            d = java.util.Arrays.copyOf(out, n);
            p = 0;
        } else if (d.length - p < size) {
            // Some writers leave out the padding of the last row.
            if (d.length - p < size - (stride - ((long) w * depth + 7) / 8)) r.note = Raster.DAMAGED;
        }
        int map = 32, step = depth / 8;
        byte[] file = b.array();
        for (int y = 0; y < r.height; y++) {
            for (int x = 0; x < w; x++) {
                long at = p + y * stride + (depth == 1 ? x >> 3 : (long) x * step);
                if (at + Math.max(1, step) > d.length) continue; // missing data stays transparent
                int q = (int) at, c;
                if (depth <= 8) {
                    int v = depth == 8 ? d[q] & 0xff : d[q] >> (7 - (x & 7)) & 1;
                    if (colors == 0) {
                        c = depth == 8 ? v * 0x10101 : v == 0 ? 0xffffff : 0; // without a map, 1 is black
                    } else if (v < colors) {
                        c = (file[map + v] & 0xff) << 16 | (file[map + colors + v] & 0xff) << 8 | file[map + 2 * colors + v] & 0xff;
                    } else {
                        throw new FormatException("The Sun Raster file is damaged: colour " + v + " of " + colors);
                    }
                } else {
                    if (depth == 32) q++; // the unused byte comes first
                    int red = d[q] & 0xff, green = d[q + 1] & 0xff, blue = d[q + 2] & 0xff;
                    if (type != 3) {
                        int t = red;
                        red = blue;
                        blue = t;
                    }
                    if (colors == 256) { // true colour through a lookup table, such as gamma
                        red = file[map + red] & 0xff;
                        green = file[map + 256 + green] & 0xff;
                        blue = file[map + 512 + blue] & 0xff;
                    } else if (colors > 0) {
                        throw new FormatException("Unsupported Sun Raster: " + depth + "-bit with " + colors + " map colours");
                    }
                    c = red << 16 | green << 8 | blue;
                }
                r.argb[y * w + x] = 0xff000000 | c;
            }
        }
        return r;
    }
}
