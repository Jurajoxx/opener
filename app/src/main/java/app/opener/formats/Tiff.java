package app.opener.formats;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** First page of a baseline TIFF: strips or tiles; uncompressed, LZW, Deflate or PackBits. */
final class Tiff {
    private final ByteBuffer b;
    private final byte[] d;
    private final Map<Integer, long[]> tags = new HashMap<>();

    private Tiff(byte[] d) {
        this.d = d;
        b = ByteBuffer.wrap(d).order(d[0] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
    }

    static Raster decode(byte[] d) throws FormatException {
        return new Tiff(d).run();
    }

    private void readTags() {
        int p = b.getInt(4);
        int n = b.getShort(p) & 0xffff;
        for (int i = 0; i < n; i++) {
            int e = p + 2 + i * 12;
            int type = b.getShort(e + 2), count = b.getInt(e + 4);
            int size = type == 3 ? 2 : type == 4 ? 4 : type == 1 ? 1 : 0;
            if (size == 0 || count < 0 || count > d.length) continue;
            int at = (long) size * count <= 4 ? e + 8 : b.getInt(e + 8);
            long[] v = new long[count];
            for (int k = 0; k < count; k++) {
                v[k] = size == 2 ? b.getShort(at + k * 2) & 0xffff : size == 4 ? b.getInt(at + k * 4) & 0xffffffffL
                        : b.get(at + k) & 0xff;
            }
            tags.put(b.getShort(e) & 0xffff, v);
        }
    }

    private int tag(int id, int fallback) {
        long[] v = tags.get(id);
        return v == null || v.length == 0 ? fallback : Math.toIntExact(v[0]);
    }

    private Raster run() throws FormatException {
        readTags();
        int w = tag(256, 0), h = tag(257, 0), bits = tag(258, 1), compression = tag(259, 1);
        int photo = tag(262, 1), spp = tag(277, 1), predictor = tag(317, 1), sample = tag(339, 1);
        boolean planar = tag(284, 1) == 2, tiled = tags.containsKey(322);
        Raster r = new Raster(w, h);
        int tw = tiled ? tag(322, w) : w, th = tiled ? tag(323, h) : Math.min(h, Math.max(1, tag(278, h) & 0x7fffffff));
        long[] offsets = tags.get(tiled ? 324 : 273), counts = tags.get(tiled ? 325 : 279);
        if (offsets == null || tw <= 0 || th <= 0) throw new FormatException("The TIFF file has no image data");
        if (bits != 1 && bits != 2 && bits != 4 && bits != 8 && bits != 16 && bits != 32) {
            throw new FormatException("Unsupported TIFF depth: " + bits);
        }
        if (photo > 3 && photo != 5) throw new FormatException("Unsupported TIFF colour space " + photo);
        if (predictor > 2) throw new FormatException("Unsupported TIFF predictor");
        if (sample < 1 || sample > 4) throw new FormatException("Unsupported TIFF sample format " + sample);
        if (sample == 3 && bits != 16 && bits != 32) throw new FormatException("Unsupported TIFF depth: " + bits + "-bit float");
        if (sample == 2 && photo > 1) throw new FormatException("Unsupported TIFF: signed colour samples");
        if (tag(266, 1) != 1) throw new FormatException("Unsupported TIFF bit order (FillOrder 2)");
        int color = photo == 2 ? 3 : photo == 5 ? 4 : 1;
        if (tiled && (long) tw * th > Math.max(1 << 24, 4L * w * h)) throw new FormatException("The TIFF data is damaged");
        if (spp < color || spp > 64) throw new FormatException("Unsupported TIFF layout");
        boolean alpha = spp > color && tags.containsKey(338) && tag(338, 0) != 0;
        boolean premultiplied = tag(338, 0) == 1;
        int used = color + (alpha ? 1 : 0);
        long[] map = tags.get(320);

        int across = (w + tw - 1) / tw, down = (h + th - 1) / th, inBlock = planar ? 1 : spp;
        int stride = Math.toIntExact(((long) tw * inBlock * bits + 7) / 8);
        byte[][] block = new byte[planar ? used : 1][Math.multiplyExact(stride, th)];
        // Greyscale data deeper than 8 bits rarely spans the full range, so stretch it.
        double[] range = (bits >= 16 || sample == 2) && color == 1 ? new double[] {Double.MAX_VALUE, -Double.MAX_VALUE} : null;
        float[] deep = range == null ? null : new float[w * h];
        double full = sample == 3 ? 1 : Math.pow(2, bits) - 1;
        double[] v = new double[used];
        boolean damaged = false, any = false;
        for (int ty = 0; ty < down; ty++) {
            for (int tx = 0; tx < across; tx++) {
                int rows = tiled ? th : Math.min(th, h - ty * th);
                for (int k = 0; k < block.length; k++) {
                    int i = ty * across + tx + k * across * down;
                    int at = (int) Math.min(offsets[i], d.length);
                    int len = counts == null ? d.length - at : (int) Math.min(counts[i], d.length - at);
                    // Blank the buffer, or missing data would show as a copy of the previous strip.
                    java.util.Arrays.fill(block[k], (byte) 0);
                    damaged |= !expand(compression, at, len, block[k], stride * rows);
                    any |= len > 0;
                    if (predictor == 2) undoPredictor(block[k], stride, rows, tw, inBlock, bits);
                }
                for (int y = 0; y < rows && ty * th + y < h; y++) {
                    for (int x = 0; x < tw && tx * tw + x < w; x++) {
                        for (int k = 0; k < used; k++) {
                            v[k] = planar ? value(block[k], y * stride, x, bits, sample)
                                    : value(block[0], y * stride, x * spp + k, bits, sample);
                        }
                        int o = (ty * th + y) * w + tx * tw + x;
                        if (photo == 3) {
                            int c = (int) v[0], n = map == null ? 0 : map.length / 3;
                            r.argb[o] = c < n ? Raster.rgb((int) map[c] >> 8, (int) map[c + n] >> 8, (int) map[c + 2 * n] >> 8)
                                    : 0xff000000;
                            continue;
                        }
                        if (deep != null) {
                            deep[o] = (float) v[0];
                            if (v[0] < range[0]) range[0] = v[0];
                            if (v[0] > range[1]) range[1] = v[0];
                        }
                        double a = alpha ? v[color] / full : 1;
                        double s = 255 / full / (alpha && premultiplied && a > 0 ? a : 1);
                        int c0 = Raster.clamp(v[0] * s);
                        int c;
                        if (color == 3) c = Raster.rgb(c0, Raster.clamp(v[1] * s), Raster.clamp(v[2] * s));
                        else if (color == 4) {
                            c = Raster.cmyk(c0, Raster.clamp(v[1] * s), Raster.clamp(v[2] * s), Raster.clamp(v[3] * s));
                        } else {
                            if (photo == 0) c0 = 255 - c0;
                            c = Raster.rgb(c0, c0, c0);
                        }
                        r.argb[o] = c & 0xffffff | Raster.clamp(a * 255) << 24;
                    }
                }
            }
        }
        if (!any) throw new FormatException("The TIFF file has no image data");
        if (damaged) r.note = Raster.DAMAGED;
        if (deep != null) {
            double k = range[1] > range[0] ? 255 / (range[1] - range[0]) : 0;
            for (int i = 0; i < deep.length; i++) {
                int c = Raster.clamp((deep[i] - range[0]) * k);
                if (photo == 0) c = 255 - c;
                r.argb[i] = r.argb[i] & 0xff000000 | c * 0x010101;
            }
        }
        return orient(r, tag(274, 1));
    }

    private static Raster orient(Raster r, int o) throws FormatException {
        if (o < 2 || o > 8) return r;
        boolean swap = o >= 5;
        Raster t = new Raster(swap ? r.height : r.width, swap ? r.width : r.height);
        for (int y = 0; y < t.height; y++) {
            for (int x = 0; x < t.width; x++) {
                int sx = swap ? y : x, sy = swap ? x : y;
                if (o == 2 || o == 3 || o == 7 || o == 8) sx = r.width - 1 - sx;
                if (o == 3 || o == 4 || o == 6 || o == 7) sy = r.height - 1 - sy;
                t.argb[y * t.width + x] = r.argb[sy * r.width + sx];
            }
        }
        t.note = r.note;
        return t;
    }

    private double value(byte[] a, int row, int i, int bits, int sample) {
        if (bits < 8) return a[row + i * bits / 8] >> 8 - bits - i * bits % 8 & (1 << bits) - 1;
        if (bits == 8) return sample == 2 ? a[row + i] : a[row + i] & 0xff;
        boolean little = b.order() == ByteOrder.LITTLE_ENDIAN;
        int p = row + i * bits / 8, v = 0, size = bits / 8;
        for (int k = 0; k < size; k++) v = v << 8 | a[little ? p + size - 1 - k : p + k] & 0xff;
        if (sample == 3) return bits == 32 ? Float.intBitsToFloat(v) : half(v);
        if (sample == 2) return bits == 16 ? (short) v : v;
        return v & 0xffffffffL;
    }

    /** IEEE 754 half precision. */
    static float half(int v) {
        int exp = v >> 10 & 31, m = v & 1023;
        double f = exp == 0 ? m * 0x1p-24 : exp < 31 ? (1024 + m) * Math.pow(2, exp - 25)
                : m == 0 ? Double.POSITIVE_INFINITY : Double.NaN;
        return (float) ((v & 0x8000) == 0 ? f : -f);
    }

    private void undoPredictor(byte[] a, int stride, int rows, int w, int spp, int bits) throws FormatException {
        if (bits != 8 && bits != 16) throw new FormatException("Unsupported TIFF predictor depth");
        int low = b.order() == ByteOrder.LITTLE_ENDIAN ? 0 : 1;
        for (int y = 0; y < rows; y++) {
            int o = y * stride;
            for (int i = spp; i < w * spp; i++) {
                if (bits == 8) {
                    a[o + i] += a[o + i - spp];
                } else {
                    int p = o + i * 2, q = p - spp * 2;
                    int v = (a[p + low] & 255) + (a[q + low] & 255) + ((a[p + 1 - low] & 255) + (a[q + 1 - low] & 255) << 8);
                    a[p + low] = (byte) v;
                    a[p + 1 - low] = (byte) (v >> 8);
                }
            }
        }
    }

    /** Fills out[0, size). False when the data ends early or is recognisably damaged. */
    private boolean expand(int compression, int at, int len, byte[] out, int size) throws FormatException {
        switch (compression) {
            case 1: System.arraycopy(d, at, out, 0, Math.min(len, size)); return len >= size;
            case 5: return lzw(at, at + len, out, size);
            case 8: case 32946: {
                Inflater z = new Inflater();
                try {
                    z.setInput(d, at, len);
                    int n = 0, k;
                    while (n < size && (k = z.inflate(out, n, size - n)) > 0) n += k;
                    // Reading on to the end of the stream makes the inflater verify its checksum.
                    byte[] rest = new byte[4096];
                    while (n == size && z.inflate(rest) > 0) { /* padding rows some writers add */ }
                    return n == size;
                } catch (DataFormatException e) {
                    return false;
                } finally {
                    z.end();
                }
            }
            case 32773: return PackBits.decode(d, at, at + len, out, 0, size);
            case 2: case 3: case 4: throw new FormatException("Fax-compressed TIFF is not supported");
            case 6: case 7: throw new FormatException("JPEG-compressed TIFF is not supported");
            default: throw new FormatException("Unsupported TIFF compression " + compression);
        }
    }

    private boolean lzw(int p, int end, byte[] out, int size) throws FormatException {
        if (end - p >= 2 && d[p] == 0 && (d[p + 1] & 1) != 0) {
            throw new FormatException("Unsupported TIFF compression 5 (old-style LZW)");
        }
        int[] prefix = new int[4097], length = new int[4097];
        byte[] last = new byte[4097];
        for (int i = 0; i < 256; i++) {
            last[i] = (byte) i;
            length[i] = 1;
        }
        int next = 258, width = 9, prev = -1, acc = 0, have = 0, o = 0;
        while (o < size) {
            while (have < width) {
                if (p >= end) return false;
                acc = acc << 8 | d[p++] & 255;
                have += 8;
            }
            int code = acc >>> have - width & (1 << width) - 1;
            have -= width;
            if (code == 257) return false;
            if (code == 256) {
                next = 258;
                width = 9;
                prev = -1;
                continue;
            }
            if (code > next || code == next && prev < 0) return false;
            int source = code < next ? code : prev;
            int n = length[source] + (code < next ? 0 : 1);
            int c = source;
            byte first = 0;
            for (int i = o + length[source] - 1; i >= o; i--) {
                first = last[c];
                if (i < size) out[i] = first;
                c = prefix[c];
            }
            if (code == next && o + n - 1 < size) out[o + n - 1] = first;
            if (prev >= 0 && next < 4096) {
                prefix[next] = prev;
                length[next] = length[prev] + 1;
                last[next++] = first;
            }
            // TIFF switches code width one entry early.
            if (next >= (1 << width) - 1 && width < 12) width++;
            o += n;
            prev = code;
        }
        return true;
    }
}
