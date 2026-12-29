package app.opener.formats;

import java.util.ArrayList;
import java.util.List;

/** Geometry ready for drawing: unindexed triangles, line segments and points, stored in fixed-size chunks. */
public final class Mesh {
    /** Vertices per chunk; a multiple of 6 so no triangle or segment straddles two chunks. */
    static final int CHUNK = 3 * 65536;
    /** 0xAABBGGRR, which is RGBA byte order in memory. */
    public static final int DEFAULT_COLOR = rgb(0x9f, 0xb4, 0xc7);
    private static final long MAX_VERTICES = 36_000_000;

    public static final class Chunk {
        public float[] xyz = new float[768];
        /** Null when every vertex has the default colour. */
        public int[] colors;
        public int count;
    }

    public static final class Batch {
        public final List<Chunk> chunks = new ArrayList<>();
        public long count;
    }

    public final Batch triangles = new Batch();
    public final Batch lines = new Batch();
    public final Batch points = new Batch();
    public final float[] min = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
    public final float[] max = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
    public boolean yUp;
    /** Shown to the user when part of the file could not be displayed. */
    public String note;

    public static int rgb(int r, int g, int b) {
        return 0xff000000 | (b & 255) << 16 | (g & 255) << 8 | (r & 255);
    }

    public static int rgb(float r, float g, float b) {
        return rgb(unit(r), unit(g), unit(b));
    }

    private static int unit(float v) {
        return Math.max(0, Math.min(255, Math.round(v * 255)));
    }

    public boolean isEmpty() {
        return triangles.count + lines.count + points.count == 0;
    }

    public void triangle(double ax, double ay, double az, double bx, double by, double bz,
            double cx, double cy, double cz, int color) throws FormatException {
        if (!finite(ax, ay, az) || !finite(bx, by, bz) || !finite(cx, cy, cz)) return;
        vertex(triangles, ax, ay, az, color);
        vertex(triangles, bx, by, bz, color);
        vertex(triangles, cx, cy, cz, color);
    }

    public void line(double ax, double ay, double az, double bx, double by, double bz, int color) throws FormatException {
        if (!finite(ax, ay, az) || !finite(bx, by, bz)) return;
        vertex(lines, ax, ay, az, color);
        vertex(lines, bx, by, bz, color);
    }

    public void point(double x, double y, double z, int color) throws FormatException {
        if (finite(x, y, z)) vertex(points, x, y, z, color);
    }

    /** Fan-triangulates a polygon of vertex indices, ignoring faces that point outside the vertex list. */
    void polygon(FloatList v, IntList colors, int[] idx, int n, int color) throws FormatException {
        int count = v.size / 3;
        for (int i = 0; i < n; i++) if (idx[i] < 0 || idx[i] >= count) return;
        for (int i = 2; i < n; i++) {
            int a = idx[0] * 3, b = idx[i - 1] * 3, c = idx[i] * 3;
            float[] p = v.a;
            if (!finite(p[a], p[a + 1], p[a + 2]) || !finite(p[b], p[b + 1], p[b + 2])
                    || !finite(p[c], p[c + 1], p[c + 2])) continue;
            vertex(triangles, p[a], p[a + 1], p[a + 2], color(colors, idx[0], color));
            vertex(triangles, p[b], p[b + 1], p[b + 2], color(colors, idx[i - 1], color));
            vertex(triangles, p[c], p[c + 1], p[c + 2], color(colors, idx[i], color));
        }
    }

    private static int color(IntList colors, int i, int fallback) {
        return colors != null && i < colors.size ? colors.a[i] : fallback;
    }

    private static boolean finite(double x, double y, double z) {
        double s = Math.abs(x) + Math.abs(y) + Math.abs(z);
        return s < 1e30; // also false for NaN
    }

    private void vertex(Batch b, double dx, double dy, double dz, int color) throws FormatException {
        Chunk c = b.chunks.isEmpty() ? null : b.chunks.get(b.chunks.size() - 1);
        if (c == null || c.count == CHUNK) {
            if (b.count >= MAX_VERTICES) throw new FormatException("Model is too large to display");
            c = new Chunk();
            if (b.count > 0) c.xyz = new float[CHUNK * 3];
            b.chunks.add(c);
        }
        int i = c.count++;
        b.count++;
        if (i * 3 == c.xyz.length) {
            int len = Math.min(CHUNK * 3, c.xyz.length * 4);
            c.xyz = java.util.Arrays.copyOf(c.xyz, len);
            if (c.colors != null) c.colors = java.util.Arrays.copyOf(c.colors, len / 3);
        }
        float x = (float) dx, y = (float) dy, z = (float) dz;
        c.xyz[i * 3] = x;
        c.xyz[i * 3 + 1] = y;
        c.xyz[i * 3 + 2] = z;
        if (c.colors == null && color != DEFAULT_COLOR) {
            c.colors = new int[c.xyz.length / 3];
            java.util.Arrays.fill(c.colors, 0, i, DEFAULT_COLOR);
        }
        if (c.colors != null) c.colors[i] = color;
        if (x < min[0]) min[0] = x;
        if (y < min[1]) min[1] = y;
        if (z < min[2]) min[2] = z;
        if (x > max[0]) max[0] = x;
        if (y > max[1]) max[1] = y;
        if (z > max[2]) max[2] = z;
    }

    /** Colours line work from blue (low) to red (high). */
    void colorLinesByHeight() {
        float range = Math.max(1e-6f, max[2] - min[2]);
        for (Chunk c : lines.chunks) {
            c.colors = new int[c.xyz.length / 3];
            for (int i = 0; i < c.count; i++) {
                float t = (c.xyz[i * 3 + 2] - min[2]) / range;
                c.colors[i] = rgb(0.25f + 0.75f * t, 0.75f - Math.abs(t - 0.5f), 1 - 0.8f * t);
            }
        }
    }

    static final class FloatList {
        float[] a = new float[3072];
        int size;

        void add(double v) {
            if (size == a.length) a = java.util.Arrays.copyOf(a, size * 2);
            a[size++] = (float) v;
        }
    }

    static final class IntList {
        int[] a = new int[1024];
        int size;

        void add(int v) {
            if (size == a.length) a = java.util.Arrays.copyOf(a, size * 2);
            a[size++] = v;
        }
    }
}
