package app.opener.formats;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** ASCII DXF: lines, arcs, polylines, splines, faces and block inserts. Text and hatches are not drawn. */
final class Dxf {
    private static final int[] ACI = {Mesh.DEFAULT_COLOR, Mesh.rgb(230, 60, 60), Mesh.rgb(220, 200, 40),
            Mesh.rgb(60, 190, 80), Mesh.rgb(40, 190, 200), Mesh.rgb(80, 110, 240), Mesh.rgb(210, 80, 210)};

    private static final class Entity {
        final String type;
        final List<Integer> codes = new ArrayList<>();
        final List<String> values = new ArrayList<>();
        final List<Entity> vertices = new ArrayList<>();

        Entity(String type) {
            this.type = type;
        }

        String str(int code) {
            int i = codes.indexOf(code);
            return i < 0 ? null : values.get(i);
        }

        double num(int code, double fallback) {
            String s = str(code);
            return s == null ? fallback : parse(s);
        }

        double num(int code) {
            return num(code, 0);
        }

        List<Double> list(int code) {
            List<Double> r = new ArrayList<>();
            for (int i = 0; i < codes.size(); i++) if (codes.get(i) == code) r.add(parse(values.get(i)));
            return r;
        }

        private static double parse(String s) {
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }

    private final Mesh mesh;
    private final Map<String, List<Entity>> blocks = new HashMap<>();
    private final Map<String, Entity> blockHeads = new HashMap<>();
    private int color;
    private double[] tf = Matrix.IDENTITY;

    private Dxf(Mesh mesh) {
        this.mesh = mesh;
    }

    static void load(Source src, Mesh mesh) throws IOException {
        new Dxf(mesh).run(src);
    }

    private void run(Source src) throws IOException {
        List<Entity> main = new ArrayList<>();
        List<Entity> target = null;
        Entity current = null, polyline = null;
        String section = "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(src.open(), StandardCharsets.ISO_8859_1))) {
            String c, v;
            while ((c = r.readLine()) != null && (v = r.readLine()) != null) {
                int code;
                try {
                    code = Integer.parseInt(c.trim());
                } catch (NumberFormatException e) {
                    throw new FormatException("Not a valid DXF file");
                }
                v = v.trim();
                if (code != 0) {
                    if (code == 2 && current != null && current.type.equals("SECTION")) section = v;
                    if (current != null) {
                        current.codes.add(code);
                        current.values.add(v);
                    }
                    if (code == 2 && current != null && current.type.equals("BLOCK")) {
                        blocks.put(v, target = new ArrayList<>());
                        blockHeads.put(v, current);
                    }
                    continue;
                }
                current = new Entity(v);
                if (v.equals("ENDSEC")) section = "";
                if (section.equals("ENTITIES")) target = main;
                else if (!section.equals("BLOCKS")) target = null;
                if (v.equals("BLOCK") || v.equals("ENDBLK")) target = null;
                if (target == null) continue;
                if (v.equals("VERTEX") && polyline != null) polyline.vertices.add(current);
                else if (v.equals("SEQEND")) polyline = null;
                else {
                    target.add(current);
                    polyline = v.equals("POLYLINE") ? current : null;
                }
            }
        }
        draw(main, 0);
    }

    private void draw(List<Entity> list, int depth) throws IOException {
        for (Entity e : list) {
            int aci = (int) e.num(62, 0);
            color = aci > 0 && aci < ACI.length ? ACI[aci] : Mesh.DEFAULT_COLOR;
            draw(e, depth);
        }
    }

    private void draw(Entity e, int depth) throws IOException {
        double x = e.num(10), y = e.num(20), z = e.num(30);
        switch (e.type) {
            case "LINE": line(x, y, z, e.num(11), e.num(21), e.num(31)); break;
            case "POINT": mesh.point(tx(0, x, y, z), tx(1, x, y, z), tx(2, x, y, z), color); break;
            case "CIRCLE": ellipse(e, x, y, z, e.num(40), 0, 1, 0, 2 * Math.PI); break;
            case "ARC": {
                double a = Math.toRadians(e.num(50)), b = Math.toRadians(e.num(51));
                ellipse(e, x, y, z, e.num(40), 0, 1, a, b <= a ? b + 2 * Math.PI : b);
                break;
            }
            case "ELLIPSE": {
                double a = e.num(41), b = e.num(42, 2 * Math.PI);
                ellipse(e, x, y, z, e.num(11), e.num(21), e.num(40, 1), a, b <= a ? b + 2 * Math.PI : b);
                break;
            }
            case "3DFACE": case "SOLID": case "TRACE": {
                double[][] p = new double[4][3];
                for (int i = 0; i < 4; i++) {
                    double[] q = {e.num(10 + i), e.num(20 + i), e.num(30 + i)};
                    if (i == 3 && e.str(13) == null) q = p[2];
                    p[i] = q;
                }
                if (!e.type.equals("3DFACE")) { // SOLID stores corners in zig-zag order
                    double[] t = p[2];
                    p[2] = p[3];
                    p[3] = t;
                }
                face(p[0], p[1], p[2]);
                face(p[0], p[2], p[3]);
                break;
            }
            case "LWPOLYLINE": lightPolyline(e); break;
            case "POLYLINE": polyline(e); break;
            case "SPLINE": spline(e); break;
            case "INSERT": insert(e, depth); break;
            default:
        }
    }

    private double tx(int row, double x, double y, double z) {
        return Matrix.apply(tf, row, x, y, z);
    }

    private void line(double ax, double ay, double az, double bx, double by, double bz) throws IOException {
        mesh.line(tx(0, ax, ay, az), tx(1, ax, ay, az), tx(2, ax, ay, az),
                tx(0, bx, by, bz), tx(1, bx, by, bz), tx(2, bx, by, bz), color);
    }

    private void face(double[] a, double[] b, double[] c) throws IOException {
        mesh.triangle(tx(0, a[0], a[1], a[2]), tx(1, a[0], a[1], a[2]), tx(2, a[0], a[1], a[2]),
                tx(0, b[0], b[1], b[2]), tx(1, b[0], b[1], b[2]), tx(2, b[0], b[1], b[2]),
                tx(0, c[0], c[1], c[2]), tx(1, c[0], c[1], c[2]), tx(2, c[0], c[1], c[2]), color);
    }

    /** (ux, uy) is the major axis; ratio scales the minor one. A downward extrusion mirrors X. */
    private void ellipse(Entity e, double x, double y, double z, double ux, double uy, double ratio, double a, double b)
            throws IOException {
        double mirror = e.num(230, 1) < 0 && !e.type.equals("ELLIPSE") ? -1 : 1;
        if (e.type.equals("ELLIPSE") && e.num(230, 1) < 0) ratio = -ratio;
        int n = Math.max(2, Math.min(720, (int) Math.ceil((b - a) / 0.1)));
        double px = 0, py = 0;
        for (int i = 0; i <= n; i++) {
            double t = a + (b - a) * i / n, c = Math.cos(t), s = Math.sin(t) * ratio;
            double qx = mirror * (x + ux * c - uy * s), qy = y + uy * c + ux * s;
            if (i > 0) line(px, py, z, qx, qy, z);
            px = qx;
            py = qy;
        }
    }

    private void lightPolyline(Entity e) throws IOException {
        List<double[]> p = new ArrayList<>();
        for (int i = 0; i < e.codes.size(); i++) {
            int c = e.codes.get(i);
            if (c == 10) p.add(new double[] {Entity.parse(e.values.get(i)), 0, e.num(38), 0});
            else if (c == 20 && !p.isEmpty()) p.get(p.size() - 1)[1] = Entity.parse(e.values.get(i));
            else if (c == 42 && !p.isEmpty()) p.get(p.size() - 1)[3] = Entity.parse(e.values.get(i));
        }
        path(p, ((int) e.num(70) & 1) != 0, e.num(230, 1) < 0);
    }

    private void polyline(Entity e) throws IOException {
        int flags = (int) e.num(70);
        List<double[]> p = new ArrayList<>();
        List<int[]> faces = new ArrayList<>();
        for (Entity v : e.vertices) {
            int f = (int) v.num(70);
            if ((flags & 64) != 0 && (f & 128) != 0 && (f & 64) == 0) {
                faces.add(new int[] {(int) v.num(71), (int) v.num(72), (int) v.num(73), (int) v.num(74)});
            } else {
                p.add(new double[] {v.num(10), v.num(20), v.num(30, e.num(30)), v.num(42)});
            }
        }
        if ((flags & 64) != 0) { // polyface mesh; negative indices only mark hidden edges
            for (int[] f : faces) {
                int a = Math.abs(f[0]) - 1, b = Math.abs(f[1]) - 1, c = Math.abs(f[2]) - 1, d = Math.abs(f[3]) - 1;
                int n = p.size();
                if (a < 0 || b < 0 || c < 0 || a >= n || b >= n || c >= n || d >= n) continue;
                face(p.get(a), p.get(b), p.get(c));
                if (d >= 0) face(p.get(a), p.get(c), p.get(d));
            }
        } else if ((flags & 16) != 0) { // M x N grid
            int m = (int) e.num(71), n = (int) e.num(72);
            if (m < 1 || n < 1 || (long) m * n > p.size()) return;
            for (int i = 0; i + 1 < m + (flags & 1); i++) {
                for (int j = 0; j + 1 < n + (flags >> 5 & 1); j++) {
                    int i1 = (i + 1) % m, j1 = (j + 1) % n;
                    face(p.get(i * n + j), p.get(i1 * n + j), p.get(i1 * n + j1));
                    face(p.get(i * n + j), p.get(i1 * n + j1), p.get(i * n + j1));
                }
            }
        } else {
            path(p, (flags & 1) != 0, e.num(230, 1) < 0);
        }
    }

    /** Points are {x, y, z, bulge}; a bulge is tan(angle / 4) of the arc to the next point. */
    private void path(List<double[]> p, boolean closed, boolean mirrored) throws IOException {
        if (mirrored) for (double[] q : p) {
            q[0] = -q[0];
            q[3] = -q[3];
        }
        for (int i = 0; i < p.size() - (closed ? 0 : 1); i++) {
            double[] a = p.get(i), b = p.get((i + 1) % p.size());
            double sweep = 4 * Math.atan(a[3]);
            double dx = b[0] - a[0], dy = b[1] - a[1];
            if (Math.abs(sweep) < 1e-6 || dx == 0 && dy == 0) {
                line(a[0], a[1], a[2], b[0], b[1], b[2]);
                continue;
            }
            double k = 0.5 / Math.tan(sweep / 2);
            double cx = (a[0] + b[0]) / 2 - dy * k, cy = (a[1] + b[1]) / 2 + dx * k;
            int n = Math.max(2, (int) Math.ceil(Math.abs(sweep) / 0.1));
            double px = a[0], py = a[1];
            for (int s = 1; s <= n; s++) {
                double t = sweep * s / n, c = Math.cos(t), q = Math.sin(t);
                double x = cx + (a[0] - cx) * c - (a[1] - cy) * q, y = cy + (a[0] - cx) * q + (a[1] - cy) * c;
                line(px, py, a[2], x, y, a[2]);
                px = x;
                py = y;
            }
        }
    }

    private void spline(Entity e) throws IOException {
        List<Double> xs = e.list(10), ys = e.list(20), zs = e.list(30), knots = e.list(40), w = e.list(41);
        int degree = (int) e.num(71, 3), n = Math.min(xs.size(), ys.size());
        boolean fit = n == 0;
        if (fit) {
            xs = e.list(11);
            ys = e.list(21);
            zs = e.list(31);
            n = Math.min(xs.size(), ys.size());
        }
        if (n < 2) return;
        if (fit || degree < 1 || degree > 10 || n <= degree || knots.size() < n + degree + 1) {
            for (int i = 1; i < n; i++) {
                line(xs.get(i - 1), ys.get(i - 1), z(zs, i - 1), xs.get(i), ys.get(i), z(zs, i));
            }
            return;
        }
        double lo = knots.get(degree), hi = knots.get(n);
        int steps = Math.min(5000, n * 8);
        double[] prev = null;
        for (int s = 0; s <= steps; s++) {
            double t = lo + (hi - lo) * s / steps;
            int k = degree;
            while (k < n - 1 && t >= knots.get(k + 1)) k++;
            double[][] d = new double[degree + 1][];
            for (int j = 0; j <= degree; j++) {
                int i = j + k - degree;
                double wi = i < w.size() ? w.get(i) : 1;
                d[j] = new double[] {xs.get(i) * wi, ys.get(i) * wi, z(zs, i) * wi, wi};
            }
            for (int r = 1; r <= degree; r++) { // de Boor
                for (int j = degree; j >= r; j--) {
                    double left = knots.get(j + k - degree), span = knots.get(j + 1 + k - r) - left;
                    double a = span == 0 ? 0 : (t - left) / span;
                    for (int c = 0; c < 4; c++) d[j][c] = (1 - a) * d[j - 1][c] + a * d[j][c];
                }
            }
            double[] q = d[degree];
            for (int c = 0; c < 3; c++) q[c] /= q[3];
            if (prev != null) line(prev[0], prev[1], prev[2], q[0], q[1], q[2]);
            prev = q;
        }
    }

    private static double z(List<Double> zs, int i) {
        return i < zs.size() ? zs.get(i) : 0;
    }

    private void insert(Entity e, int depth) throws IOException {
        String name = e.str(2);
        List<Entity> block = blocks.get(name);
        if (block == null || depth > 16) return;
        Entity head = blockHeads.get(name);
        double a = Math.toRadians(e.num(50)), c = Math.cos(a), s = Math.sin(a);
        double sx = e.num(41, 1), sy = e.num(42, 1), sz = e.num(43, 1);
        double bx = head.num(10), by = head.num(20), bz = head.num(30);
        double mirror = e.num(230, 1) < 0 ? -1 : 1;
        double[] outer = tf;
        int columns = Math.max(1, Math.min(1000, (int) e.num(70, 1)));
        int rows = Math.max(1, Math.min(1000, (int) e.num(71, 1)));
        for (int i = 0; i < columns; i++) {
            for (int j = 0; j < rows; j++) {
                double ox = i * e.num(44), oy = j * e.num(45);
                double[] local = {mirror * c * sx, mirror * -s * sy, 0, 0, s * sx, c * sy, 0, 0, 0, 0, mirror * sz, 0};
                local[3] = mirror * (e.num(10) + c * ox - s * oy) - local[0] * bx - local[1] * by;
                local[7] = e.num(20) + s * ox + c * oy - local[4] * bx - local[5] * by;
                local[11] = mirror * (e.num(30) - sz * bz);
                tf = Matrix.mul(outer, local);
                draw(block, depth + 1);
            }
        }
        tf = outer;
    }
}
