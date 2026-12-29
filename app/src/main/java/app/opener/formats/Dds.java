package app.opener.formats;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** First mip level of a DDS texture: BC1-BC5 or uncompressed. */
final class Dds {
    private Dds() {}

    static Raster decode(byte[] d) throws FormatException {
        ByteBuffer b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        Raster r = new Raster(b.getInt(16), b.getInt(12));
        int flags = b.getInt(80), four = b.getInt(84), bits = b.getInt(88);
        int p = 128, bc = 0;
        if ((flags & 4) != 0) {
            String cc = new String(d, 84, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            switch (cc) {
                case "DXT1": bc = 1; break;
                case "DXT2": case "DXT3": bc = 2; break;
                case "DXT4": case "DXT5": bc = 3; break;
                case "ATI1": case "BC4U": bc = 4; break;
                case "ATI2": case "BC5U": bc = 5; break;
                case "DX10": {
                    int f = b.getInt(128);
                    p = 148;
                    if (f >= 70 && f <= 83 || f >= 27 && f <= 29 || f >= 87 && f <= 91) {
                        if (f >= 70) bc = f <= 72 ? 1 : f <= 75 ? 2 : f <= 78 ? 3 : f <= 81 ? 4 : f <= 84 ? 5 : 0;
                        if (bc == 0) {
                            boolean rgba = f <= 29;
                            return masks(b, r, p, 32, rgba ? 0xff : 0xff0000, 0xff00, rgba ? 0xff0000 : 0xff, 0xff000000);
                        }
                        break;
                    }
                    throw new FormatException("Unsupported DDS format (DXGI " + f + ")");
                }
                default: throw new FormatException("Unsupported DDS format " + (four == 0 ? "" : cc.trim()));
            }
        }
        if (bc == 0) {
            int red = b.getInt(92), green = b.getInt(96), blue = b.getInt(100);
            if ((flags & 0x20000) != 0) green = blue = red; // luminance
            return masks(b, r, p, bits, red, green, blue, (flags & 1) != 0 ? b.getInt(104) : 0);
        }
        int size = bc == 1 || bc == 4 ? 8 : 16;
        int[] px = new int[16], alpha = new int[16], second = new int[16];
        for (int y = 0; y < r.height; y += 4) {
            for (int x = 0; x < r.width; x += 4, p += size) {
                if (bc <= 3) colors(b, bc == 1 ? p : p + 8, bc == 1, px);
                if (bc == 2) {
                    long a = b.getLong(p);
                    for (int i = 0; i < 16; i++) alpha[i] = (int) (a >>> i * 4 & 15) * 17;
                } else if (bc >= 3) {
                    ramp(b, p, alpha);
                    if (bc == 5) ramp(b, p + 8, second);
                }
                for (int i = 0; i < 16; i++) {
                    int tx = x + i % 4, ty = y + i / 4;
                    if (tx >= r.width || ty >= r.height) continue;
                    int c = px[i];
                    if (bc == 2 || bc == 3) c = c & 0xffffff | alpha[i] << 24;
                    else if (bc == 4) c = Raster.rgb(alpha[i], alpha[i], alpha[i]);
                    else if (bc == 5) c = Raster.rgb(alpha[i], second[i], 0);
                    r.argb[ty * r.width + tx] = c;
                }
            }
        }
        return r;
    }

    private static void colors(ByteBuffer b, int p, boolean dxt1, int[] out) {
        int c0 = b.getShort(p) & 0xffff, c1 = b.getShort(p + 2) & 0xffff, bits = b.getInt(p + 4);
        int[] c = {from565(c0), from565(c1), 0, 0};
        if (dxt1 && c0 <= c1) {
            c[2] = mix(c[0], c[1], 1, 1);
        } else {
            c[2] = mix(c[0], c[1], 2, 1);
            c[3] = mix(c[0], c[1], 1, 2);
        }
        for (int i = 0; i < 16; i++) out[i] = c[bits >>> i * 2 & 3];
    }

    private static int from565(int v) {
        return Raster.rgb((v >> 11) * 255 / 31, (v >> 5 & 63) * 255 / 63, (v & 31) * 255 / 31);
    }

    private static int mix(int a, int b, int wa, int wb) {
        int s = wa + wb;
        return Raster.rgb(((a >> 16 & 255) * wa + (b >> 16 & 255) * wb) / s,
                ((a >> 8 & 255) * wa + (b >> 8 & 255) * wb) / s, ((a & 255) * wa + (b & 255) * wb) / s);
    }

    private static void ramp(ByteBuffer b, int p, int[] out) {
        long v = b.getLong(p);
        int a0 = (int) v & 255, a1 = (int) (v >> 8) & 255;
        for (int i = 0; i < 16; i++) {
            int k = (int) (v >>> 16 + i * 3) & 7;
            if (k == 0) out[i] = a0;
            else if (k == 1) out[i] = a1;
            else if (a0 > a1) out[i] = ((8 - k) * a0 + (k - 1) * a1) / 7;
            else out[i] = k == 6 ? 0 : k == 7 ? 255 : ((6 - k) * a0 + (k - 1) * a1) / 5;
        }
    }

    private static Raster masks(ByteBuffer b, Raster r, int p, int bits, int red, int green, int blue, int alpha)
            throws FormatException {
        int size = bits / 8;
        if (size < 1 || size > 4) throw new FormatException("Unsupported DDS depth " + bits);
        for (int i = 0; i < r.argb.length; i++, p += size) {
            int v = 0;
            for (int k = 0; k < size; k++) v |= (b.get(p + k) & 0xff) << k * 8;
            r.argb[i] = (alpha == 0 ? 255 : field(v, alpha)) << 24 | field(v, red) << 16 | field(v, green) << 8
                    | field(v, blue);
        }
        return r;
    }

    private static int field(int v, int mask) {
        if (mask == 0) return 0;
        int shift = Integer.numberOfTrailingZeros(mask);
        long max = (mask & 0xffffffffL) >>> shift;
        return (int) (((v & mask & 0xffffffffL) >>> shift) * 255 / max);
    }
}
