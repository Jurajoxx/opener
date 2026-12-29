package app.opener.formats;

/** 3x4 affine transform: rows of [linear | translation]. */
final class Matrix {
    static final double[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0};

    private Matrix() {}

    /** a * b: applies b first. */
    static double[] mul(double[] a, double[] b) {
        double[] r = new double[12];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 4; j++) {
                r[i * 4 + j] = a[i * 4] * b[j] + a[i * 4 + 1] * b[4 + j] + a[i * 4 + 2] * b[8 + j]
                        + (j == 3 ? a[i * 4 + 3] : 0);
            }
        }
        return r;
    }

    static double apply(double[] m, int row, double x, double y, double z) {
        return m[row * 4] * x + m[row * 4 + 1] * y + m[row * 4 + 2] * z + m[row * 4 + 3];
    }

    static void apply(double[] m, float[] v, int n) {
        for (int i = 0; i + 2 < n; i += 3) {
            double x = v[i], y = v[i + 1], z = v[i + 2];
            for (int r = 0; r < 3; r++) v[i + r] = (float) apply(m, r, x, y, z);
        }
    }
}
