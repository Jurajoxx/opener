package app.opener.formats;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Entry point for 3D files, plus the simple mesh formats: STL, OBJ, PLY, OFF, 3DS. */
public final class Models {
    private Models() {}

    public static Mesh load(String format, Source src) throws Exception {
        Mesh m = new Mesh();
        switch (format) {
            case "stl": stl(src, m); break;
            case "obj": obj(src, m); break;
            case "ply": ply(src, m); break;
            case "off": off(src, m); break;
            case "3ds": threeDs(src, m); break;
            case "glb": case "gltf": Gltf.load(src, m); break;
            case "3mf": XmlModels.threeMf(src, m); break;
            case "amf": XmlModels.amf(src, m); break;
            case "gcode": Gcode.load(src, m); break;
            case "dxf": Dxf.load(src, m); break;
            default: throw new FormatException("Unknown model format: " + format);
        }
        if (m.isEmpty()) throw new FormatException("No geometry found in this file");
        return m;
    }

    private static void stl(Source src, Mesh m) throws IOException {
        byte[] head = src.head(1024);
        long n = head.length < 84 ? 0
                : ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt(80) & 0xffffffffL;
        String start = new String(head, java.nio.charset.StandardCharsets.ISO_8859_1);
        boolean ascii = src.size() != 84 + 50 * n && TextFile.looksLikeText(head) && start.trim().startsWith("solid");
        try (InputStream in = src.open()) {
            Scan s = new Scan(in);
            if (ascii) {
                double[] v = new double[9];
                int k = 0;
                String w;
                while ((w = s.next()) != null) {
                    if (w.equalsIgnoreCase("vertex")) {
                        for (int i = 0; i < 3; i++) {
                            double d = s.nextNumber();
                            if (k < 9) v[k++] = d;
                        }
                    } else if (w.equalsIgnoreCase("endloop") || w.equalsIgnoreCase("endfacet")) {
                        if (k == 9) m.triangle(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], Mesh.DEFAULT_COLOR);
                        k = 0;
                    }
                }
                return;
            }
            byte[] rec = new byte[84];
            s.readFully(rec, 84);
            ByteBuffer b = ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN);
            // The triangle count is wrong in some exporters' files, so read records until the data ends.
            long i = 0;
            try {
                while (s.peek() >= 0) {
                    s.readFully(rec, 50);
                    m.triangle(b.getFloat(12), b.getFloat(16), b.getFloat(20), b.getFloat(24), b.getFloat(28),
                            b.getFloat(32), b.getFloat(36), b.getFloat(40), b.getFloat(44), Mesh.DEFAULT_COLOR);
                    if (++i == n) break;
                }
            } catch (FormatException e) {
                if (m.isEmpty() || i >= n) throw e;
            }
            if (i < n) m.note = "File is incomplete: " + i + " of " + n + " triangles";
        }
    }

    private static void obj(Source src, Mesh m) throws IOException {
        m.yUp = true;
        Mesh.FloatList v = new Mesh.FloatList();
        Mesh.IntList colors = null;
        int[] idx = new int[64];
        try (InputStream in = src.open()) {
            Scan s = new Scan(in);
            while (s.peek() >= 0) {
                if (s.more()) {
                    String w = s.word();
                    if (w.equals("v")) {
                        double[] p = new double[7];
                        int n = 0;
                        while (n < 7 && s.more()) p[n++] = s.number();
                        for (int i = 0; i < 3; i++) v.add(p[i]);
                        if (n >= 6) {
                            if (colors == null) {
                                colors = new Mesh.IntList();
                                for (int i = 3; i < v.size; i += 3) colors.add(Mesh.DEFAULT_COLOR);
                            }
                            colors.add(Mesh.rgb((float) p[3], (float) p[4], (float) p[5]));
                        } else if (colors != null) {
                            colors.add(Mesh.DEFAULT_COLOR);
                        }
                    } else if (w.equals("f") || w.equals("l") || w.equals("p")) {
                        int n = 0;
                        while (s.more()) {
                            int i = (int) s.number();
                            if (n == idx.length) idx = Arrays.copyOf(idx, n * 2);
                            idx[n++] = i < 0 ? v.size / 3 + i : i - 1;
                        }
                        if (w.equals("f")) m.polygon(v, colors, idx, n, Mesh.DEFAULT_COLOR);
                        else if (w.equals("l")) {
                            for (int i = 1; i < n; i++) {
                                int a = idx[i - 1], b = idx[i];
                                if (a < 0 || b < 0 || a >= v.size / 3 || b >= v.size / 3) continue;
                                m.line(v.a[a * 3], v.a[a * 3 + 1], v.a[a * 3 + 2], v.a[b * 3], v.a[b * 3 + 1],
                                        v.a[b * 3 + 2], Mesh.DEFAULT_COLOR);
                            }
                        }
                    }
                }
                s.skipLine();
            }
        }
        pointsIfNoFaces(v, colors, m);
    }

    private static void pointsIfNoFaces(Mesh.FloatList v, Mesh.IntList colors, Mesh m) throws FormatException {
        if (!m.isEmpty()) return;
        for (int i = 0; i + 2 < v.size; i += 3) {
            m.point(v.a[i], v.a[i + 1], v.a[i + 2],
                    colors != null && i / 3 < colors.size ? colors.a[i / 3] : Mesh.DEFAULT_COLOR);
        }
    }

    private static final class Prop {
        String name, type, countType;
    }

    private static final class Element {
        String name;
        long count;
        final List<Prop> props = new ArrayList<>();
    }

    private static void ply(Source src, Mesh m) throws IOException {
        try (InputStream in = src.open()) {
            Scan s = new Scan(in);
            List<Element> elements = new ArrayList<>();
            String format = "ascii";
            while (true) {
                if (s.peek() < 0) throw new FormatException("PLY header is incomplete");
                String w = s.more() ? s.word() : "";
                if (w.equals("format") && s.more()) format = s.word();
                else if (w.equals("element")) {
                    Element e = new Element();
                    e.name = s.more() ? s.word() : "";
                    e.count = s.more() ? (long) s.number() : 0;
                    elements.add(e);
                } else if (w.equals("property") && !elements.isEmpty()) {
                    Prop p = new Prop();
                    p.type = s.more() ? s.word() : "";
                    if (p.type.equals("list")) {
                        p.countType = s.more() ? s.word() : "";
                        p.type = s.more() ? s.word() : "";
                    }
                    p.name = s.more() ? s.word() : "";
                    elements.get(elements.size() - 1).props.add(p);
                }
                s.skipLine();
                if (w.equals("end_header")) break;
            }
            int mode = format.equals("ascii") ? 0 : format.equals("binary_big_endian") ? 2 : 1;
            Mesh.FloatList v = new Mesh.FloatList();
            Mesh.IntList colors = new Mesh.IntList();
            byte[] tmp = new byte[8];
            int[] idx = new int[64];
            for (Element e : elements) {
                boolean vertex = e.name.equals("vertex");
                boolean colored = false;
                for (Prop p : e.props) colored |= vertex && p.name.matches("(diffuse_)?red|r");
                for (long i = 0; i < e.count; i++) {
                    double x = 0, y = 0, z = 0, r = 0, g = 0, b = 0;
                    int n = 0;
                    for (Prop p : e.props) {
                        if (p.countType != null) {
                            int count = (int) plyValue(s, p.countType, mode, tmp);
                            boolean face = p.name.startsWith("vertex_ind");
                            for (int k = 0; k < count; k++) {
                                int value = (int) plyValue(s, p.type, mode, tmp);
                                if (!face) continue;
                                if (n == idx.length) idx = Arrays.copyOf(idx, n * 2);
                                idx[n++] = value;
                            }
                            continue;
                        }
                        double d = plyValue(s, p.type, mode, tmp);
                        if (!vertex) continue;
                        double c = p.type.startsWith("float") || p.type.startsWith("double") ? d * 255 : d;
                        switch (p.name) {
                            case "x": x = d; break;
                            case "y": y = d; break;
                            case "z": z = d; break;
                            case "red": case "r": case "diffuse_red": r = c; break;
                            case "green": case "g": case "diffuse_green": g = c; break;
                            case "blue": case "b": case "diffuse_blue": b = c; break;
                            default:
                        }
                    }
                    if (vertex) {
                        v.add(x);
                        v.add(y);
                        v.add(z);
                        if (colored) colors.add(Mesh.rgb((int) r, (int) g, (int) b));
                    } else if (e.name.equals("face")) {
                        m.polygon(v, colors, idx, n, Mesh.DEFAULT_COLOR);
                    }
                }
            }
            pointsIfNoFaces(v, colors, m);
        }
    }

    private static double plyValue(Scan s, String type, int mode, byte[] t) throws IOException {
        if (mode == 0) return s.nextNumber();
        int size;
        switch (type) {
            case "char": case "int8": case "uchar": case "uint8": size = 1; break;
            case "short": case "int16": case "ushort": case "uint16": size = 2; break;
            case "int": case "int32": case "uint": case "uint32": case "float": case "float32": size = 4; break;
            case "double": case "float64": size = 8; break;
            default: throw new FormatException("Unknown PLY type: " + type);
        }
        s.readFully(t, size);
        long bits = 0;
        for (int i = 0; i < size; i++) bits = bits << 8 | (t[mode == 2 ? i : size - 1 - i] & 0xff);
        if (type.startsWith("float") && size == 4) return Float.intBitsToFloat((int) bits);
        if (size == 8) return Double.longBitsToDouble(bits);
        if (type.startsWith("u")) return bits;
        int shift = 64 - size * 8;
        return bits << shift >> shift;
    }

    private static void off(Source src, Mesh m) throws IOException {
        try (InputStream in = src.open()) {
            Scan s = new Scan(in);
            // "OFF", "COFF", "NOFF"... is optional, and the counts may follow on the same line.
            boolean colored = false;
            double[] counts = new double[2];
            for (int got = 0; got < 2 && offLine(s); ) {
                if (s.peek() >= 'A') {
                    String w = s.word();
                    if (w.endsWith("OFF")) colored = w.contains("C");
                    if (w.startsWith("4") || w.startsWith("n")) throw new FormatException("Only 3D OFF files are supported");
                    if (!s.more()) s.skipLine();
                    continue;
                }
                counts[got++] = s.number();
                if (got == 2) s.skipLine();
            }
            double nv = counts[0], nf = counts[1];
            Mesh.FloatList v = new Mesh.FloatList();
            Mesh.IntList colors = new Mesh.IntList();
            double[] p = new double[16];
            for (int i = 0; i < nv; i++) {
                if (!offLine(s)) throw new FormatException("File is truncated");
                int n = 0;
                while (n < 16 && s.more()) p[n++] = s.number();
                for (int k = 0; k < 3; k++) v.add(k < n ? p[k] : Double.NaN);
                if (colored && n >= 6) {
                    int c = n == 6 ? 3 : n - 4;
                    double k = p[c] <= 1 && p[c + 1] <= 1 && p[c + 2] <= 1 ? 1 : 1 / 255.0;
                    colors.add(Mesh.rgb((float) (p[c] * k), (float) (p[c + 1] * k), (float) (p[c + 2] * k)));
                }
                s.skipLine();
            }
            int[] idx = new int[64];
            for (int i = 0; i < nf; i++) {
                if (!offLine(s)) break;
                int n = (int) s.number();
                if (n > idx.length) idx = new int[Math.min(n, 1 << 20)];
                int k = 0;
                while (k < n && k < idx.length && s.more()) idx[k++] = (int) s.number();
                m.polygon(v, colors, idx, k, Mesh.DEFAULT_COLOR);
                s.skipLine();
            }
            pointsIfNoFaces(v, colors, m);
        }
    }

    private static boolean offLine(Scan s) throws IOException {
        while (s.peek() >= 0) {
            if (s.more()) return true;
            s.skipLine();
        }
        return false;
    }

    private static void threeDs(Source src, Mesh m) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(src.all()).order(ByteOrder.LITTLE_ENDIAN);
        threeDsChunks(b, b.limit(), m, new Mesh.FloatList[1]);
    }

    private static void threeDsChunks(ByteBuffer b, int end, Mesh m, Mesh.FloatList[] verts) throws IOException {
        while (b.position() + 6 <= end) {
            int at = b.position();
            int id = b.getShort() & 0xffff;
            long len = b.getInt() & 0xffffffffL;
            if (len < 6) return;
            int stop = (int) Math.min(end, at + len);
            if (id == 0x4d4d || id == 0x3d3d || id == 0x4100) {
                threeDsChunks(b, stop, m, verts);
            } else if (id == 0x4000) {
                while (b.position() < stop && b.get() != 0) { /* object name */ }
                threeDsChunks(b, stop, m, verts);
            } else if (id == 0x4110) {
                Mesh.FloatList v = verts[0] = new Mesh.FloatList();
                int n = b.getShort() & 0xffff;
                for (int i = 0; i < n * 3 && b.position() + 4 <= stop; i++) v.add(b.getFloat());
            } else if (id == 0x4120 && verts[0] != null) {
                int n = b.getShort() & 0xffff;
                int[] idx = new int[3];
                for (int i = 0; i < n && b.position() + 8 <= stop; i++) {
                    for (int k = 0; k < 3; k++) idx[k] = b.getShort() & 0xffff;
                    b.getShort();
                    m.polygon(verts[0], null, idx, 3, Mesh.DEFAULT_COLOR);
                }
            }
            b.position(stop);
        }
    }
}
