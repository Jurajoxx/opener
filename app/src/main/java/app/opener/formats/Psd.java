package app.opener.formats;

import java.nio.ByteBuffer;

/** Flattened composite image of a Photoshop file (PSD and PSB). */
final class Psd {
    private Psd() {}

    static Raster decode(byte[] d) throws FormatException {
        ByteBuffer b = ByteBuffer.wrap(d);
        boolean big = b.getShort(4) == 2;
        int channels = b.getShort(12), depth = b.getShort(22), mode = b.getShort(24);
        Raster r = new Raster(b.getInt(18), b.getInt(14));
        int w = r.width, h = r.height;
        int palette = 30;
        long p = 30 + (b.getInt(26) & 0xffffffffL);
        p += 4 + (b.getInt((int) p) & 0xffffffffL);
        int layers = (int) p;
        p += big ? 8 + b.getLong((int) p) : 4 + (b.getInt((int) p) & 0xffffffffL);
        int at = Math.toIntExact(p);
        int compression = b.getShort(at);
        at += 2;
        if (compression > 1) throw new FormatException("Unsupported PSD compression");
        if (depth != 1 && depth != 8 && depth != 16) throw new FormatException("Unsupported PSD depth: " + depth);

        int base = mode == 3 || mode == 9 ? 3 : mode == 4 ? 4 : 1;
        if (channels < base) throw new FormatException("Unsupported PSD colour mode");
        // A negative layer count means the first extra channel is the transparency of the composite.
        int info = layers + (big ? 8 : 4);
        boolean alpha = false;
        if (at - 2 > info + (big ? 10 : 6)) {
            long len = big ? b.getLong(info) : b.getInt(info);
            alpha = len > 0 && channels > base && b.getShort(info + (big ? 8 : 4)) < 0;
        }
        int used = base + (alpha ? 1 : 0);
        int stride = depth == 1 ? (w + 7) / 8 : w * depth / 8;
        byte[][] plane = new byte[used][w * h];
        byte[] row = new byte[stride];
        boolean damaged = false;
        int table = at, entry = big ? 4 : 2;
        if (compression == 1) at += channels * h * entry;
        for (int c = 0; c < used; c++) {
            for (int y = 0; y < h; y++) {
                if (compression == 1) {
                    int q = table + (c * h + y) * entry;
                    int len = big ? b.getInt(q) : b.getShort(q) & 0xffff;
                    java.util.Arrays.fill(row, (byte) 0);
                    damaged |= len < 0 || len > d.length - at || !PackBits.decode(d, at, at + len, row, 0, stride);
                    at = len < 0 || len > d.length - at ? d.length : at + len;
                } else {
                    System.arraycopy(d, at, row, 0, stride);
                    at += stride;
                }
                int o = y * w;
                for (int x = 0; x < w; x++) {
                    plane[c][o + x] = depth == 1 ? (byte) ((row[x / 8] >> 7 - x % 8 & 1) == 0 ? 255 : 0)
                            : row[depth == 8 ? x : x * 2];
                }
            }
        }
        for (int i = 0; i < r.argb.length; i++) {
            int v = plane[0][i] & 255, c;
            switch (mode) {
                case 0: case 1: case 8: c = Raster.rgb(v, v, v); break;
                case 2: c = Raster.rgb(d[palette + v] & 255, d[palette + 256 + v] & 255, d[palette + 512 + v] & 255); break;
                case 3: c = Raster.rgb(v, plane[1][i] & 255, plane[2][i] & 255); break;
                case 4: c = Raster.cmyk(255 - v, 255 - (plane[1][i] & 255), 255 - (plane[2][i] & 255),
                        255 - (plane[3][i] & 255)); break;
                case 9: c = lab(v, plane[1][i] & 255, plane[2][i] & 255); break;
                default: throw new FormatException("Unsupported PSD colour mode");
            }
            if (alpha) c = c & 0xffffff | plane[base][i] << 24;
            r.argb[i] = c;
        }
        if (damaged) r.note = Raster.DAMAGED;
        return r;
    }

    private static int lab(int l, int a, int b) {
        double fy = (l / 2.55 + 16) / 116, fx = fy + (a - 128) / 500.0, fz = fy - (b - 128) / 200.0;
        double x = 0.9505 * inv(fx), y = inv(fy), z = 1.089 * inv(fz);
        return Raster.rgb(gamma(3.2406 * x - 1.5372 * y - 0.4986 * z), gamma(-0.9689 * x + 1.8758 * y + 0.0415 * z),
                gamma(0.0557 * x - 0.204 * y + 1.057 * z));
    }

    private static double inv(double t) {
        return t > 6.0 / 29 ? t * t * t : (t - 16.0 / 116) / 7.787;
    }

    private static int gamma(double v) {
        return Raster.clamp(255 * (v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055));
    }
}
