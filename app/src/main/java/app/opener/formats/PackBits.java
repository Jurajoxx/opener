package app.opener.formats;

final class PackBits {
    private PackBits() {}

    /** Expands src[p, end) into out[at, at + len). Tolerates short input. */
    static void decode(byte[] src, int p, int end, byte[] out, int at, int len) {
        int stop = at + len;
        while (p < end && at < stop) {
            int n = src[p++];
            if (n >= 0) {
                for (int i = 0; i <= n && at < stop && p < end; i++) out[at++] = src[p++];
            } else if (n != -128 && p < end) {
                byte v = src[p++];
                for (int i = 0; i <= -n && at < stop; i++) out[at++] = v;
            }
        }
    }
}
