package app.opener.formats;

import java.nio.ByteBuffer;

/** X Window dump, version 7 (X11), laid out as in X11/XWDFile.h. */
final class Xwd {
    private static final int HEADER = 100;

    private Xwd() {}

    /** The format has no magic number, so every enumerated header field has to make sense. */
    static boolean matches(byte[] h, long size) {
        if (h.length < HEADER) return false;
        ByteBuffer b = ByteBuffer.wrap(h);
        long header = b.getInt(0) & 0xffffffffL, colors = b.getInt(76) & 0xffffffffL;
        int depth = b.getInt(12), bpp = b.getInt(44);
        return header >= HEADER && b.getInt(4) == 7
                && in(b.getInt(8), 0, 1, 2) && depth >= 1 && depth <= 32
                && b.getInt(16) > 0 && b.getInt(20) > 0
                && in(b.getInt(28), 0, 1) && in(b.getInt(32), 8, 16, 32) && in(b.getInt(36), 0, 1)
                && in(b.getInt(40), 8, 16, 32) && in(bpp, 1, 2, 4, 8, 16, 24, 32)
                && b.getInt(48) > 0 && b.getInt(52) >= 0 && b.getInt(52) <= 5
                && header + colors * 12 < size;
    }

    private static boolean in(int v, int... allowed) {
        for (int a : allowed) if (v == a) return true;
        return false;
    }

    static Raster decode(byte[] d) throws FormatException {
        if (!matches(d, d.length)) throw new FormatException("The X window dump header is damaged");
        ByteBuffer b = ByteBuffer.wrap(d); // the header and colours are always big-endian
        int format = b.getInt(8), depth = b.getInt(12), xoffset = b.getInt(24), unit = b.getInt(32), bpp = b.getInt(44);
        int visual = b.getInt(52), colors = b.getInt(76), map = b.getInt(0);
        boolean msb = b.getInt(28) == 1, msbBits = b.getInt(36) == 1;
        long stride = b.getInt(48), at = map + colors * 12L;
        Raster r = new Raster(b.getInt(16), b.getInt(20));
        int w = r.width, h = r.height;
        boolean planar = format != 2; // one bit per pixel and plane, the highest plane first
        int planes = planar ? depth : 1;
        if (format == 0 && depth != 1) throw new FormatException("Unsupported X window dump: XYBitmap with depth " + depth);
        if (xoffset < 0 || xoffset > 0 && !planar) throw new FormatException("Unsupported X window dump: x offset " + xoffset);
        if (!planar && depth > bpp) throw new FormatException("The X window dump header is damaged: depth " + depth + " in " + bpp + " bits");
        if (((long) w + xoffset) * (planar ? 1 : bpp) > stride * 8) {
            throw new FormatException("The X window dump header is damaged: rows are too short");
        }

        int[] masks = {b.getInt(56), b.getInt(60), b.getInt(64)};
        boolean direct = visual >= 4;
        int[][] ramp = null;
        java.util.HashMap<Integer, Integer> palette = new java.util.HashMap<>();
        if (direct) {
            for (int m : masks) {
                int field = m == 0 ? 0 : m >>> Integer.numberOfTrailingZeros(m);
                if (field == 0 || (field & field + 1) != 0) {
                    throw new FormatException(String.format("Unsupported X window dump colour masks %x %x %x", masks[0], masks[1], masks[2]));
                }
            }
            if (visual == 5 && colors > 0) ramp = ramps(b, map, colors, masks);
        } else {
            for (int i = 0; i < colors; i++) {
                int p = map + i * 12;
                palette.put(b.getInt(p), 0xff000000 | (d[p + 4] & 0xff) << 16 | (d[p + 6] & 0xff) << 8 | d[p + 8] & 0xff);
            }
            // Without a colour map only a grey scale has a defined meaning.
            if (colors == 0 && (visual > 1 || depth > 16)) throw new FormatException("The X window dump has no colour map");
        }

        int all = depth == 32 ? -1 : (1 << depth) - 1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = 0;
                boolean present = true;
                if (planar || bpp == 1) {
                    int bit = x + xoffset, k = bit >> 3;
                    if (msb != msbBits) k ^= unit / 8 - 1; // the bytes of each unit are swapped
                    for (int i = 0; i < planes; i++) {
                        long q = at + (y + (long) i * h) * stride + k;
                        if (q >= d.length) present = false;
                        else v = v << 1 | d[(int) q] >> (msbBits ? 7 - (bit & 7) : bit & 7) & 1;
                    }
                } else {
                    long q = at + y * stride + ((long) x * bpp >> 3);
                    int bytes = Math.max(1, bpp / 8);
                    if (q + bytes > d.length) present = false;
                    else if (bpp < 8) {
                        int s = x * bpp & 7;
                        v = d[(int) q] >> (msb ? 8 - bpp - s : s) & (1 << bpp) - 1;
                    } else {
                        for (int i = 0; i < bytes; i++) v = v << 8 | d[(int) q + (msb ? i : bytes - 1 - i)] & 0xff;
                    }
                }
                if (!present) { // stays transparent
                    r.note = Raster.DAMAGED;
                    continue;
                }
                int c = 0xff000000;
                if (direct) {
                    for (int j = 0; j < 3; j++) {
                        int s = Integer.numberOfTrailingZeros(masks[j]);
                        int f = (v & masks[j]) >>> s, max = masks[j] >>> s;
                        c |= (ramp != null ? ramp[j][f] : (int) ((f & 0xffffffffL) * 255.0 / (max & 0xffffffffL) + .5)) << 16 - 8 * j;
                    }
                } else if (colors > 0) {
                    Integer e = palette.get(v & all);
                    if (e == null) throw new FormatException("The X window dump is damaged: colour " + (v & all) + " is not in its map");
                    c = e;
                } else {
                    c |= Raster.clamp((v & all) * 255.0 / all) * 0x10101;
                }
                r.argb[y * w + x] = c;
            }
        }
        return r;
    }

    /** DirectColor looks up each component separately. Every map entry sets one step of each component. */
    private static int[][] ramps(ByteBuffer b, int map, int colors, int[] masks) throws FormatException {
        int[][] ramp = new int[3][];
        for (int j = 0; j < 3; j++) {
            int s = Integer.numberOfTrailingZeros(masks[j]), max = masks[j] >>> s;
            if (max < 0 || max > 0xffff) throw new FormatException("Unsupported X window dump: DirectColor with more than 16 bits per colour");
            ramp[j] = new int[max + 1];
            for (int i = 0; i < colors; i++) {
                int p = map + i * 12;
                ramp[j][(b.getInt(p) & masks[j]) >>> s] = b.get(p + 4 + 2 * j) & 0xff;
            }
        }
        return ramp;
    }
}
