package app.opener.formats;

import java.io.IOException;
import java.io.InputStream;

/** Fast ASCII tokenizer for the text-based model formats. */
final class Scan {
    private final InputStream in;
    private final byte[] buf = new byte[1 << 16];
    private int pos, len;
    private final char[] word = new char[256];

    Scan(InputStream in) {
        this.in = in;
    }

    int peek() throws IOException {
        if (pos == len) {
            pos = 0;
            len = Math.max(0, in.read(buf));
            if (len == 0) return -1;
        }
        return buf[pos] & 0xff;
    }

    int read() throws IOException {
        int c = peek();
        if (c >= 0) pos++;
        return c;
    }

    void readFully(byte[] b, int n) throws IOException {
        for (int i = 0; i < n; ) {
            if (peek() < 0) throw new FormatException("File is truncated");
            int k = Math.min(n - i, len - pos);
            System.arraycopy(buf, pos, b, i, k);
            pos += k;
            i += k;
        }
    }

    void skipLine() throws IOException {
        int c;
        while ((c = read()) >= 0 && c != '\n') {
            if (c == '\r') {
                if (peek() == '\n') read();
                return;
            }
        }
    }

    /** Moves to the next token on this line; false at the end of the line or at a # comment. A trailing backslash joins lines. */
    boolean more() throws IOException {
        while (true) {
            int c = peek();
            if (c < 0 || c == '\n' || c == '\r' || c == '#') return false;
            if (c == '\\') {
                read();
                skipLine();
            } else if (c <= ' ') {
                read();
            } else {
                return true;
            }
        }
    }

    /** Next token anywhere, or null at the end of the file. */
    String next() throws IOException {
        int c;
        while ((c = peek()) >= 0 && c <= ' ') read();
        return c < 0 ? null : word();
    }

    String word() throws IOException {
        int n = 0, c;
        while ((c = peek()) > ' ') {
            if (n < word.length) word[n++] = (char) c;
            read();
        }
        return new String(word, 0, n);
    }

    /** Next token anywhere as a number. */
    double nextNumber() throws IOException {
        int c;
        while ((c = peek()) >= 0 && c <= ' ') read();
        if (c < 0) throw new FormatException("File is truncated");
        return number();
    }

    /** Parses a number at the current position and discards the rest of the token. NaN if it is not one. */
    double number() throws IOException {
        double v = prefixNumber();
        while (peek() > ' ') read();
        return v;
    }

    /** Parses a number and stops at the first character that is not part of it. */
    double prefixNumber() throws IOException {
        boolean neg = false;
        int c = peek();
        if (c == '-' || c == '+') {
            neg = c == '-';
            read();
        }
        long m = 0;
        int exp = 0, digits = 0;
        boolean frac = false;
        while (true) {
            c = peek();
            if (c >= '0' && c <= '9') {
                digits++;
                if (m < 100_000_000_000_000_000L) {
                    m = m * 10 + (c - '0');
                    if (frac) exp--;
                } else if (!frac) {
                    exp++;
                }
            } else if (c == '.' && !frac) {
                frac = true;
            } else {
                break;
            }
            read();
        }
        if (digits == 0) return Double.NaN;
        if (c == 'e' || c == 'E') {
            read();
            boolean eneg = false;
            c = peek();
            if (c == '-' || c == '+') {
                eneg = c == '-';
                read();
            }
            int e = 0;
            while ((c = peek()) >= '0' && c <= '9') {
                if (e < 10000) e = e * 10 + (c - '0');
                read();
            }
            exp += eneg ? -e : e;
        }
        double v = exp == 0 ? m : exp < 0 && exp >= -22 ? m / Math.pow(10, -exp) : m * Math.pow(10, exp);
        return neg ? -v : v;
    }
}
