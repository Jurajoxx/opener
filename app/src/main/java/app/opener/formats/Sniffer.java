package app.opener.formats;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Decides how to show a file from its content first and its name second. MIME types are not trusted. */
public final class Sniffer {
    public enum Kind { TEXT, SVG, IMAGE, RASTER, MODEL, PDF, ZIP, GZIP, HEX }

    public static final int HEAD = 4096;

    public static final class Result {
        public final Kind kind;
        /** Lower-case format id such as "stl" or "tga". */
        public final String format;

        Result(Kind kind, String format) {
            this.kind = kind;
            this.format = format;
        }

        @Override public String toString() {
            return kind + ":" + format;
        }
    }

    private static final Set<String> TEXT_MODELS = new HashSet<>(Arrays.asList(
            "obj", "off", "amf", "gltf", "gcode", "gco", "g", "nc", "ngc", "tap", "cnc", "dxf"));

    private Sniffer() {}

    /** @param size total size in bytes, or -1 when unknown */
    public static Result sniff(String ext, byte[] h, long size) {
        if (h.length == 0) return new Result(Kind.TEXT, "txt");
        if (starts(h, "%PDF-")) return new Result(Kind.PDF, "pdf");
        if (u8(h, 0) == 0x1f && u8(h, 1) == 0x8b) return new Result(Kind.GZIP, "gz");

        if (starts(h, "\u0089PNG")) return image("png");
        if (u8(h, 0) == 0xff && u8(h, 1) == 0xd8 && u8(h, 2) == 0xff) return image("jpeg");
        if (starts(h, "GIF87a") || starts(h, "GIF89a")) return image("gif");
        if (starts(h, "RIFF") && at(h, 8, "WEBP")) return image("webp");
        if (starts(h, "BM") && h.length > 26 && le32(h, 6) == 0) return image("bmp");
        if (h.length > 22 && le16(h, 0) == 0 && (le16(h, 2) == 1 || le16(h, 2) == 2)
                && le16(h, 4) > 0 && u8(h, 9) == 0 && !ext.equals("tga")) return image("ico");
        if (at(h, 4, "ftyp") && isImageBrand(h)) return image("heif");
        if (starts(h, "II*\0") || starts(h, "MM\0*")) return raster("tiff");
        if (starts(h, "FUJIFILMCCD-RAW") || starts(h, "IIRO") || starts(h, "IIU\0")) return image("raw");
        if (starts(h, "8BPS")) return raster("psd");
        if (starts(h, "DDS |")) return raster("dds");
        if (starts(h, "qoif")) return raster("qoi");
        if (u8(h, 0) == 0x59 && u8(h, 1) == 0xa6 && u8(h, 2) == 0x6a && u8(h, 3) == 0x95) return raster("sun");
        if (starts(h, "farbfeld")) return raster("farbfeld");
        if (starts(h, "#?RADIANCE") || starts(h, "#?RGBE")) return raster("hdr");
        if (starts(h, "SIMPLE  =")) return raster("fits");
        if (Xwd.matches(h, size)) return raster("xwd");
        if (starts(h, "icns")) return raster("icns");
        if (starts(h, "/* XPM */")) return raster("xpm");
        if (isPnm(h)) return raster("pnm");

        if (starts(h, "glTF")) return model("glb");
        if (starts(h, "ply\n") || starts(h, "ply\r")) return model("ply");
        if (starts(h, "PK\3\4")) {
            if (ext.equals("3mf") || ext.equals("amf")) return model(ext);
            return new Result(Kind.ZIP, "zip");
        }

        boolean text = TextFile.looksLikeText(h);
        String s = new String(h, StandardCharsets.ISO_8859_1);
        if (text && (ext.equals("svg") || isSvg(s))) return new Result(Kind.SVG, "svg");
        // Exact size match is a stronger signal than the word "solid", which many binary STLs also start with.
        if (h.length >= 84 && size == 84 + 50 * (le32(h, 80) & 0xffffffffL)) return model("stl");
        if (ext.equals("stl") || (text && s.trim().startsWith("solid") && s.contains("facet"))) return model("stl");
        if (ext.equals("3ds") && le16(h, 0) == 0x4d4d) return model("3ds");
        if (text && TEXT_MODELS.contains(ext)) {
            if (Arrays.asList("gco", "g", "nc", "ngc", "tap", "cnc").contains(ext)) return model("gcode");
            return model(ext);
        }
        if (ext.equals("dxf") && starts(h, "AutoCAD Binary DXF")) return new Result(Kind.HEX, "dxf");
        if (text && ext.equals("xbm")) return raster("xbm");
        if (ext.equals("tga") || ext.equals("icb") || ext.equals("vda")) return raster("tga");
        if (ext.equals("pcx") && h[0] == 10) return raster("pcx");
        return text ? new Result(Kind.TEXT, ext) : new Result(Kind.HEX, ext);
    }

    private static Result image(String f) {
        return new Result(Kind.IMAGE, f);
    }

    private static Result raster(String f) {
        return new Result(Kind.RASTER, f);
    }

    private static Result model(String f) {
        return new Result(Kind.MODEL, f);
    }

    private static boolean isImageBrand(byte[] h) {
        for (String b : new String[] {"heic", "heix", "hevc", "heim", "heis", "mif1", "msf1", "avif", "avis", "crx "}) {
            if (at(h, 8, b)) return true;
        }
        return false;
    }

    private static boolean isPnm(byte[] h) {
        if (h.length < 7 || h[0] != 'P') return false;
        int t = h[1];
        if (!(t >= '1' && t <= '7' || t == 'f' || t == 'F')) return false;
        if (h[2] != '\n' && h[2] != '\r' && h[2] != ' ' && h[2] != '\t') return false;
        int i = 2;
        while (i < h.length && h[i] <= ' ' && h[i] >= 0) i++;
        if (i >= h.length) return false;
        return h[i] == '#' || (t == '7' ? h[i] == 'W' : h[i] >= '0' && h[i] <= '9');
    }

    /** True when the root element (after prolog, comments and doctype) is svg. */
    private static boolean isSvg(String s) {
        int i = 0;
        while ((i = s.indexOf('<', i)) >= 0) {
            if (s.startsWith("<!--", i)) i = s.indexOf("-->", i);
            else if (s.startsWith("<?", i)) i = s.indexOf("?>", i);
            else if (s.startsWith("<!DOCTYPE", i)) {
                return s.substring(i + 9).trim().toLowerCase(Locale.ROOT).startsWith("svg");
            } else {
                return s.startsWith("<svg", i) || s.startsWith("<svg:svg", i);
            }
            if (i < 0) return false;
        }
        return false;
    }

    static boolean starts(byte[] h, String magic) {
        return at(h, 0, magic);
    }

    static boolean at(byte[] h, int off, String magic) {
        if (h.length < off + magic.length()) return false;
        for (int i = 0; i < magic.length(); i++) {
            if ((h[off + i] & 0xff) != magic.charAt(i)) return false;
        }
        return true;
    }

    private static int u8(byte[] h, int i) {
        return i < h.length ? h[i] & 0xff : -1;
    }

    private static int le16(byte[] h, int i) {
        return i + 1 < h.length ? (h[i] & 0xff) | (h[i + 1] & 0xff) << 8 : -1;
    }

    private static int le32(byte[] h, int i) {
        return i + 3 < h.length ? le16(h, i) | le16(h, i + 2) << 16 : -1;
    }
}
