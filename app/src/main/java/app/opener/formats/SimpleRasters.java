package app.opener.formats;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** TGA, PCX, Netpbm, QOI, farbfeld, Radiance HDR, XBM and XPM. */
final class SimpleRasters {
    private SimpleRasters() {}

    private static int u8(byte[] d, int i) {
        return d[i] & 0xff;
    }

    private static int le16(byte[] d, int i) {
        return u8(d, i) | u8(d, i + 1) << 8;
    }

    static Raster tga(byte[] d) throws FormatException {
        int type = u8(d, 2), mapStart = le16(d, 3), mapLen = le16(d, 5), mapBits = u8(d, 7);
        int bits = u8(d, 16), flags = u8(d, 17), base = type & 7;
        if ((type & ~11) != 0 || base < 1 || base > 3) throw new FormatException("Unsupported TGA type " + type);
        Raster r = new Raster(le16(d, 12), le16(d, 14));
        int p = 18 + u8(d, 0);
        int[] map = new int[mapStart + mapLen];
        if (u8(d, 1) != 0) {
            int size = (mapBits + 7) / 8;
            for (int i = 0; i < mapLen; i++, p += size) map[mapStart + i] = tgaColor(d, p, mapBits, false);
        }
        int size = (bits + 7) / 8;
        boolean rle = (type & 8) != 0;
        boolean alpha = (flags & 15) > 0;
        boolean anyAlpha = false;
        int n = r.argb.length;
        for (int i = 0; i < n; ) {
            int run = n - i;
            boolean repeat = false;
            if (rle) {
                int h = u8(d, p++);
                run = Math.min(run, (h & 127) + 1);
                repeat = h > 127;
            }
            for (int k = 0; k < run; k++) {
                int c;
                if (base == 1) c = map[size == 1 ? u8(d, p) : le16(d, p)];
                else if (base == 3) c = u8(d, p) * 0x010101 | (size == 2 ? u8(d, p + 1) << 24 : 0xff000000);
                else c = tgaColor(d, p, bits, alpha);
                anyAlpha |= c >>> 24 != 0;
                r.argb[i++] = c;
                if (!repeat || k == run - 1) p += size;
            }
        }
        // Many writers claim an alpha channel but leave it zero.
        if (!anyAlpha) for (int i = 0; i < n; i++) r.argb[i] |= 0xff000000;
        if ((flags & 32) == 0) r.flipVertical();
        if ((flags & 16) != 0) {
            for (int y = 0; y < r.height; y++) {
                for (int a = y * r.width, b = a + r.width - 1; a < b; a++, b--) {
                    int t = r.argb[a];
                    r.argb[a] = r.argb[b];
                    r.argb[b] = t;
                }
            }
        }
        return r;
    }

    private static int tgaColor(byte[] d, int p, int bits, boolean alpha) throws FormatException {
        switch (bits) {
            case 15: case 16: {
                int v = le16(d, p);
                return Raster.rgb((v >> 10 & 31) * 255 / 31, (v >> 5 & 31) * 255 / 31, (v & 31) * 255 / 31);
            }
            case 24: return Raster.rgb(u8(d, p + 2), u8(d, p + 1), u8(d, p));
            case 32:
                return (alpha ? u8(d, p + 3) << 24 : 0xff000000) | u8(d, p + 2) << 16 | u8(d, p + 1) << 8 | u8(d, p);
            default: throw new FormatException("Unsupported TGA depth " + bits);
        }
    }

    static Raster pcx(byte[] d) throws FormatException {
        int bits = u8(d, 3), planes = u8(d, 65), stride = le16(d, 66);
        Raster r = new Raster(le16(d, 8) - le16(d, 4) + 1, le16(d, 10) - le16(d, 6) + 1);
        boolean paletted = d.length > 769 && u8(d, d.length - 769) == 12;
        byte[] row = new byte[stride * planes];
        int p = 128;
        for (int y = 0; y < r.height; y++) {
            for (int i = 0; i < row.length; ) {
                int v = u8(d, p++), run = 1;
                if (u8(d, 2) == 1 && v >= 192) {
                    run = v & 63;
                    v = u8(d, p++);
                }
                while (run-- > 0 && i < row.length) row[i++] = (byte) v;
            }
            for (int x = 0; x < r.width; x++) {
                int c;
                if (bits == 8 && planes >= 3) {
                    c = Raster.rgb(u8(row, x), u8(row, x + stride), u8(row, x + 2 * stride));
                } else {
                    int v = 0;
                    for (int k = 0; k < planes; k++) {
                        int b = u8(row, k * stride + x * bits / 8);
                        v |= (b >> 8 - bits - x * bits % 8 & (1 << bits) - 1) << k * bits;
                    }
                    if (bits == 8 && !paletted) c = Raster.rgb(v, v, v);
                    else if (bits == 1 && planes == 1) c = v == 0 ? 0xff000000 : 0xffffffff;
                    else {
                        int q = bits == 8 ? d.length - 768 + v * 3 : 16 + v * 3;
                        c = Raster.rgb(u8(d, q), u8(d, q + 1), u8(d, q + 2));
                    }
                }
                r.argb[y * r.width + x] = c;
            }
        }
        return r;
    }

    private static final class PnmReader {
        final byte[] d;
        int p = 2;

        PnmReader(byte[] d) {
            this.d = d;
        }

        String token() {
            while (true) {
                if (d[p] == '#') while (d[p] != '\n') p++;
                else if (d[p] > ' ') break;
                else p++;
            }
            int s = p;
            while (p < d.length && d[p] > ' ') p++;
            return new String(d, s, p - s, java.nio.charset.StandardCharsets.ISO_8859_1);
        }

        int num() {
            return Integer.parseInt(token());
        }

        /** Plain PBM digits may be written without separators. */
        int bit() {
            while (d[p] != '0' && d[p] != '1') p++;
            return d[p++] - '0';
        }
    }

    static Raster pnm(byte[] d) throws FormatException {
        PnmReader in = new PnmReader(d);
        char type = (char) d[1];
        int w = 0, h = 0, max = 1, ch = type == '3' || type == '6' || type == 'F' ? 3 : 1;
        if (type == 'f' || type == 'F') {
            w = in.num();
            h = in.num();
            boolean little = Double.parseDouble(in.token()) < 0;
            in.p++;
            Raster r = new Raster(w, h);
            ByteBuffer b = ByteBuffer.wrap(d, in.p, d.length - in.p)
                    .order(little ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
            for (int i = 0; i < r.argb.length; i++) {
                int x = tone(b.getFloat());
                r.argb[i] = ch == 1 ? Raster.rgb(x, x, x) : Raster.rgb(x, tone(b.getFloat()), tone(b.getFloat()));
            }
            r.flipVertical();
            return r;
        }
        if (type == '7') {
            String t;
            while (!(t = in.token()).equals("ENDHDR")) {
                if (t.equals("WIDTH")) w = in.num();
                else if (t.equals("HEIGHT")) h = in.num();
                else if (t.equals("DEPTH")) ch = in.num();
                else if (t.equals("MAXVAL")) max = in.num();
                else if (t.equals("TUPLTYPE")) in.token();
            }
        } else {
            w = in.num();
            h = in.num();
            if (type != '1' && type != '4') max = in.num();
        }
        if (ch < 1 || ch > 4 || max < 1 || max > 65535) throw new FormatException("Unsupported Netpbm file");
        Raster r = new Raster(w, h);
        boolean plain = type <= '3';
        if (!plain) in.p++;
        int[] v = new int[ch];
        for (int y = 0, i = 0; y < h; y++) {
            for (int x = 0; x < w; x++, i++) {
                if (type == '1') v[0] = 1 - in.bit();
                else if (type == '4') v[0] = 1 - (d[in.p + x / 8] >> 7 - x % 8 & 1);
                else {
                    for (int k = 0; k < ch; k++) {
                        if (plain) v[k] = in.num();
                        else if (max < 256) v[k] = u8(d, in.p++);
                        else {
                            v[k] = u8(d, in.p) << 8 | u8(d, in.p + 1);
                            in.p += 2;
                        }
                    }
                }
                for (int k = 0; k < ch; k++) v[k] = Math.min(255, v[k] * 255 / max);
                int a = ch == 2 ? v[1] : ch == 4 ? v[3] : 255;
                r.argb[i] = a << 24 | (ch < 3 ? v[0] * 0x010101 : v[0] << 16 | v[1] << 8 | v[2]);
            }
            if (type == '4') in.p += (w + 7) / 8;
        }
        return r;
    }

    static Raster qoi(byte[] d) throws FormatException {
        ByteBuffer b = ByteBuffer.wrap(d);
        Raster r = new Raster(b.getInt(4), b.getInt(8));
        int[] seen = new int[64];
        int c = 0xff000000, p = 14, run = 0;
        for (int i = 0; i < r.argb.length; i++) {
            if (run > 0) run--;
            else {
                int t = u8(d, p++);
                if (t == 0xfe || t == 0xff) {
                    int a = t == 0xff ? u8(d, p + 3) << 24 : c & 0xff000000;
                    c = a | u8(d, p) << 16 | u8(d, p + 1) << 8 | u8(d, p + 2);
                    p += t == 0xff ? 4 : 3;
                } else if (t < 64) {
                    c = seen[t];
                } else if (t < 128) {
                    c = add(c, (t >> 4 & 3) - 2, (t >> 2 & 3) - 2, (t & 3) - 2);
                } else if (t < 192) {
                    int q = u8(d, p++), g = (t & 63) - 32;
                    c = add(c, g - 8 + (q >> 4), g, g - 8 + (q & 15));
                } else {
                    run = t & 63;
                }
                seen[((c >> 16 & 255) * 3 + (c >> 8 & 255) * 5 + (c & 255) * 7 + (c >>> 24) * 11) % 64] = c;
            }
            r.argb[i] = c;
        }
        return r;
    }

    private static int add(int c, int r, int g, int b) {
        return c & 0xff000000 | ((c >> 16) + r & 255) << 16 | ((c >> 8) + g & 255) << 8 | c + b & 255;
    }

    static Raster farbfeld(byte[] d) throws FormatException {
        ByteBuffer b = ByteBuffer.wrap(d);
        Raster r = new Raster(b.getInt(8), b.getInt(12));
        for (int i = 0, p = 16; i < r.argb.length; i++, p += 8) {
            r.argb[i] = u8(d, p + 6) << 24 | u8(d, p) << 16 | u8(d, p + 2) << 8 | u8(d, p + 4);
        }
        return r;
    }

    private static int tone(double v) {
        return Raster.clamp(Math.pow(Math.max(0, v), 1 / 2.2) * 255);
    }

    /** CIE XYZ to Radiance's standard RGB primaries with their equal-energy white point. */
    private static final double[] XYZ_RGB = {2.5653, -1.1668, -0.3985,
            -1.0221, 1.9783, 0.0438, 0.0747, -0.2519, 1.1772};

    static Raster hdr(byte[] d) throws FormatException {
        int p = 0;
        boolean xyz = false;
        double exposure = 1;
        while (true) { // header lines up to an empty one
            int s = p;
            while (d[p] != '\n') p++;
            String line = new String(d, s, p++ - s, java.nio.charset.StandardCharsets.ISO_8859_1).trim();
            if (line.isEmpty()) break;
            if (line.startsWith("FORMAT=")) {
                String format = line.substring(7).trim();
                xyz = format.equals("32-bit_rle_xyze");
                if (!xyz && !format.equals("32-bit_rle_rgbe")) throw new FormatException("Unsupported HDR format " + format);
            } else if (line.startsWith("EXPOSURE=")) {
                exposure *= Double.parseDouble(line.substring(9).trim());
            }
        }
        int s = p;
        while (d[p] != '\n') p++;
        String size = new String(d, s, p++ - s, java.nio.charset.StandardCharsets.ISO_8859_1).trim();
        String[] dim = size.split("\\s+");
        if (!size.matches("[-+]Y\\s+\\d+\\s+[-+]X\\s+\\d+")) {
            throw new FormatException("Unsupported HDR pixel order: " + size);
        }
        int h = Integer.parseInt(dim[1]), w = Integer.parseInt(dim[3]);
        Raster r = new Raster(w, h);
        byte[] row = new byte[w * 4];
        for (int y = 0; y < h; y++) {
            if (w >= 8 && w < 32768 && d[p] == 2 && d[p + 1] == 2 && d[p + 2] >= 0) {
                p += 4;
                for (int k = 0; k < 4; k++) {
                    for (int x = 0; x < w; ) {
                        int n = u8(d, p++);
                        boolean repeat = n > 128;
                        if (repeat) n -= 128;
                        while (n-- > 0) {
                            row[x++ * 4 + k] = d[p];
                            if (!repeat || n == 0) p++;
                        }
                    }
                }
            } else {
                for (int x = 0, shift = 0; x < w; p += 4) {
                    if (x > 0 && d[p] == 1 && d[p + 1] == 1 && d[p + 2] == 1) {
                        int n = u8(d, p + 3) << shift;
                        shift += 8;
                        while (n-- > 0) System.arraycopy(row, x * 4 - 4, row, x++ * 4, 4);
                    } else {
                        System.arraycopy(d, p, row, x++ * 4, 4);
                        shift = 0;
                    }
                }
            }
            for (int x = 0; x < w; x++) {
                double f = u8(row, x * 4 + 3) == 0 ? 0 : Math.pow(2, u8(row, x * 4 + 3) - 136);
                double a = u8(row, x * 4) * f, b = u8(row, x * 4 + 1) * f, c = u8(row, x * 4 + 2) * f;
                if (xyz) {
                    double cx = a, cy = b, cz = c;
                    a = XYZ_RGB[0] * cx + XYZ_RGB[1] * cy + XYZ_RGB[2] * cz;
                    b = XYZ_RGB[3] * cx + XYZ_RGB[4] * cy + XYZ_RGB[5] * cz;
                    c = XYZ_RGB[6] * cx + XYZ_RGB[7] * cy + XYZ_RGB[8] * cz;
                }
                r.argb[y * w + (dim[2].startsWith("-") ? w - 1 - x : x)] = Raster.rgb(tone(a), tone(b), tone(c));
            }
        }
        // By the file format, EXPOSURE has already been applied to the stored pixels, so they are shown as they are.
        if (exposure != 1) r.note = String.format(java.util.Locale.ROOT, "Exposure %.4g", exposure);
        if (dim[0].startsWith("+")) r.flipVertical();
        return r;
    }

    static Raster xbm(String s) throws FormatException {
        Matcher m = Pattern.compile("_width\\s+(\\d+)[\\s\\S]*?_height\\s+(\\d+)").matcher(s);
        if (!m.find()) throw new FormatException("Not a valid XBM file");
        Raster r = new Raster(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
        boolean words = s.contains("short");
        int unit = words ? 16 : 8, stride = (r.width + unit - 1) / unit;
        Matcher n = Pattern.compile("0[xX]([0-9a-fA-F]+)").matcher(s);
        java.util.Arrays.fill(r.argb, 0xffffffff);
        for (int i = 0; i < stride * r.height && n.find(); i++) {
            int v = Integer.parseInt(n.group(1), 16);
            for (int b = 0; b < unit; b++) {
                int x = i % stride * unit + b;
                if (x < r.width && (v >> b & 1) != 0) r.argb[i / stride * r.width + x] = 0xff000000;
            }
        }
        return r;
    }

    static Raster xpm(String s) throws FormatException {
        java.util.List<String> q = new java.util.ArrayList<>();
        Matcher m = Pattern.compile("\"([^\"]*)\"").matcher(s);
        while (m.find()) q.add(m.group(1));
        String[] head = q.get(0).trim().split("\\s+");
        int colors = Integer.parseInt(head[2]), cpp = Integer.parseInt(head[3]);
        Raster r = new Raster(Integer.parseInt(head[0]), Integer.parseInt(head[1]));
        Map<String, Integer> map = new HashMap<>();
        for (int i = 1; i <= colors; i++) {
            String line = q.get(i);
            String[] t = line.substring(cpp).trim().split("\\s+");
            int c = 0xff000000;
            for (String key : new String[] {"m", "g4", "g", "c"}) { // the last match wins, so colour is preferred
                for (int k = 0; k + 1 < t.length; k += 2) if (t[k].equals(key)) c = xColor(t[k + 1]);
            }
            map.put(line.substring(0, cpp), c);
        }
        for (int y = 0; y < r.height; y++) {
            String line = q.get(1 + colors + y);
            for (int x = 0; x < r.width; x++) {
                Integer c = map.get(line.substring(x * cpp, x * cpp + cpp));
                r.argb[y * r.width + x] = c == null ? 0 : c;
            }
        }
        return r;
    }

    private static int xColor(String s) {
        if (s.equalsIgnoreCase("none")) return 0;
        if (s.startsWith("#")) {
            int k = (s.length() - 1) / 3; // digits per channel
            int c = 0;
            for (int i = 0; i < 3; i++) {
                String part = s.substring(1 + i * k, 1 + i * k + k);
                c = c << 8 | Integer.parseInt(k == 1 ? part + part : part.substring(0, 2), 16);
            }
            return 0xff000000 | c;
        }
        switch (s.toLowerCase(java.util.Locale.ROOT)) {
            case "white": return 0xffffffff;
            case "red": return 0xffff0000;
            case "green": return 0xff00ff00;
            case "blue": return 0xff0000ff;
            case "yellow": return 0xffffff00;
            case "cyan": return 0xff00ffff;
            case "magenta": return 0xffff00ff;
            case "gray": case "grey": return 0xffbebebe;
            default:
                Matcher m = Pattern.compile("gr[ae]y(\\d+)").matcher(s);
                int v = m.matches() ? Math.min(255, Integer.parseInt(m.group(1)) * 255 / 100) : 0;
                return Raster.rgb(v, v, v);
        }
    }
}
