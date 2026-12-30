package app.opener.formats;

final class PackBits {
    private PackBits() {}

    /** Expands src[p, end) into out[at, at + len). False when the data does not fill that range exactly. */
    static boolean decode(byte[] src, int p, int end, byte[] out, int at, int len) {
        int stop = at + len;
        while (p < end && at < stop) {
            int n = src[p++];
            if (n == -128) continue;
            int run = n >= 0 ? n + 1 : 1 - n;
            int fit = Math.min(run, stop - at);
            if (n >= 0) {
                fit = Math.min(fit, end - p);
                System.arraycopy(src, p, out, at, fit);
                p += fit;
            } else {
                if (p >= end) return false;
                java.util.Arrays.fill(out, at, at + fit, src[p++]);
            }
            at += fit;
            if (fit < run) return false;
        }
        return at == stop;
    }
}
