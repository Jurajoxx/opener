package app.opener.formats;

import java.io.IOException;
import java.io.InputStream;

/** Toolpath preview of 3D-printer and CNC G-code. */
final class Gcode {
    private Gcode() {}

    static void load(Source src, Mesh m) throws IOException {
        run(src, m, true);
        // No extrusion at all: CNC or laser code, so draw every cutting move.
        if (m.isEmpty()) run(src, m, false);
        m.colorLinesByHeight();
    }

    private static void run(Source src, Mesh m, boolean printer) throws IOException {
        double[] pos = new double[4];
        double[] val = new double[128];
        boolean[] has = new boolean[128];
        boolean relative = false, relativeE = false;
        double unit = 1;
        int motion = 0;
        try (InputStream in = src.open()) {
            Scan s = new Scan(in);
            while (s.peek() >= 0) {
                java.util.Arrays.fill(has, false);
                int g = -1, mcode = -1;
                boolean set = false;
                while (s.more()) {
                    int c = s.read();
                    if (c == ';') break;
                    if (c == '(') {
                        while (s.peek() >= 0 && s.peek() != ')' && s.peek() != '\n') s.read();
                        if (s.peek() == ')') s.read();
                        continue;
                    }
                    if (c >= 'a' && c <= 'z') c -= 32;
                    if (c < 'A' || c > 'Z') continue;
                    double v = s.more() ? s.prefixNumber() : Double.NaN;
                    if (c == 'G') {
                        int code = (int) v;
                        if (v != code) continue;
                        if (code <= 3 && code >= 0) motion = g = code;
                        else if (code == 20) unit = 25.4;
                        else if (code == 21) unit = 1;
                        else if (code == 90) relative = relativeE = false;
                        else if (code == 91) relative = relativeE = true;
                        else if (code == 92) set = true;
                        else g = code;
                    } else if (c == 'M') {
                        mcode = (int) v;
                    } else if (v == v) {
                        val[c] = v;
                        has[c] = true;
                    }
                }
                s.skipLine();
                if (mcode == 82) relativeE = false;
                if (mcode == 83) relativeE = true;
                if (mcode >= 0) continue;
                if (g == 28) {
                    boolean all = !has['X'] && !has['Y'] && !has['Z'];
                    for (int i = 0; i < 3; i++) if (all || has["XYZ".charAt(i)]) pos[i] = 0;
                    continue;
                }
                if (g > 3) continue;
                double[] to = pos.clone();
                boolean moved = false;
                for (int i = 0; i < 4; i++) {
                    char axis = "XYZE".charAt(i);
                    if (!has[axis]) continue;
                    if (i < 3) moved = true;
                    double v = val[axis] * unit;
                    to[i] = (i == 3 ? relativeE : relative) && !set ? pos[i] + v : v;
                }
                boolean draw = moved && !set && motion > 0 && (!printer || to[3] > pos[3]);
                if (draw && motion == 1) {
                    m.line(pos[0], pos[1], pos[2], to[0], to[1], to[2], Mesh.DEFAULT_COLOR);
                } else if (draw) {
                    arc(m, pos, to, val, has, unit, motion == 2);
                }
                pos = to;
            }
        }
    }

    private static void arc(Mesh m, double[] a, double[] b, double[] val, boolean[] has, double unit, boolean cw)
            throws IOException {
        double cx, cy;
        if (has['R']) {
            double r = val['R'] * unit, dx = b[0] - a[0], dy = b[1] - a[1];
            double d2 = dx * dx + dy * dy;
            if (d2 == 0) return;
            double h = Math.sqrt(Math.max(0, r * r / d2 - 0.25)) * (cw == r > 0 ? 1 : -1);
            cx = (a[0] + b[0]) / 2 + dy * h;
            cy = (a[1] + b[1]) / 2 - dx * h;
        } else {
            cx = a[0] + (has['I'] ? val['I'] * unit : 0);
            cy = a[1] + (has['J'] ? val['J'] * unit : 0);
        }
        double r = Math.hypot(a[0] - cx, a[1] - cy);
        double t0 = Math.atan2(a[1] - cy, a[0] - cx), t1 = Math.atan2(b[1] - cy, b[0] - cx);
        double sweep = t1 - t0;
        if (cw && sweep >= -1e-9) sweep -= 2 * Math.PI;
        if (!cw && sweep <= 1e-9) sweep += 2 * Math.PI;
        int n = Math.max(2, (int) Math.ceil(Math.abs(sweep) / 0.15));
        double px = a[0], py = a[1], pz = a[2];
        for (int i = 1; i <= n; i++) {
            double t = t0 + sweep * i / n;
            double x = i == n ? b[0] : cx + r * Math.cos(t), y = i == n ? b[1] : cy + r * Math.sin(t);
            double z = a[2] + (b[2] - a[2]) * i / n;
            m.line(px, py, pz, x, y, z, Mesh.DEFAULT_COLOR);
            px = x;
            py = y;
            pz = z;
        }
    }
}
