package app.opener.formats;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

/** Decoded text split into display rows. */
public final class TextFile {
    /** Rows longer than this are split, so minified one-line files stay scrollable. */
    static final int MAX_ROW = 1000;

    public final String text;
    public final Charset charset;
    private int[] starts = new int[1024];
    /** Source line number of each row; 0 marks the continuation of a split line. */
    private int[] numbers = new int[1024];
    private int rows;
    private int lines;

    public TextFile(byte[] data, Charset forced) {
        charset = forced != null ? forced : detect(data);
        String s = new String(data, charset);
        text = s.startsWith("\ufeff") ? s.substring(1) : s;
        split();
    }

    private void split() {
        int n = text.length();
        int start = 0;
        while (true) {
            int end = start;
            while (end < n && text.charAt(end) != '\n' && text.charAt(end) != '\r') end++;
            add(start, ++lines);
            for (int p = start + MAX_ROW; p < end; p += MAX_ROW) {
                if (Character.isLowSurrogate(text.charAt(p))) p--;
                add(p, 0);
            }
            if (end >= n) break;
            if (text.charAt(end) == '\r' && end + 1 < n && text.charAt(end + 1) == '\n') end++;
            start = end + 1;
            if (start >= n) break;
        }
    }

    private void add(int start, int number) {
        if (rows == starts.length) {
            starts = Arrays.copyOf(starts, rows * 2);
            numbers = Arrays.copyOf(numbers, rows * 2);
        }
        starts[rows] = start;
        numbers[rows++] = number;
    }

    public int rows() {
        return rows;
    }

    public int lines() {
        return lines;
    }

    public int start(int row) {
        return starts[row];
    }

    public int number(int row) {
        return numbers[row];
    }

    public String row(int row) {
        int from = starts[row];
        int to = row + 1 < rows ? starts[row + 1] : text.length();
        while (to > from && (text.charAt(to - 1) == '\n' || text.charAt(to - 1) == '\r')) to--;
        return text.substring(from, to);
    }

    /** Row containing the character offset. */
    public int rowAt(int offset) {
        int i = Arrays.binarySearch(starts, 0, rows, offset);
        return i >= 0 ? i : -i - 2;
    }

    /** Case-insensitive search that wraps around. Returns the offset, or -1. */
    public int find(String needle, int from) {
        int n = needle.length();
        int span = text.length() - n + 1;
        if (n == 0 || span <= 0) return -1;
        for (int k = 0; k < span; k++) {
            int i = (from + k) % span;
            if (text.regionMatches(true, i, needle, 0, n)) return i;
        }
        return -1;
    }

    static Charset detect(byte[] b) {
        Charset wide = wideCharset(b);
        if (wide != null) return wide;
        return isUtf8(b) ? StandardCharsets.UTF_8 : legacyCharset();
    }

    /** Pre-Unicode 8-bit charset customary for the device language. */
    private static Charset legacyCharset() {
        String name;
        switch (Locale.getDefault().getLanguage()) {
            case "cs": case "sk": case "pl": case "hu": case "sl": case "hr": case "ro":
                name = "windows-1250"; break;
            case "ru": case "uk": case "bg": case "be": case "sr": case "mk":
                name = "windows-1251"; break;
            case "el": name = "windows-1253"; break;
            case "tr": name = "windows-1254"; break;
            case "ja": name = "Shift_JIS"; break;
            case "zh": name = "GB18030"; break;
            case "ko": name = "EUC-KR"; break;
            default: name = "windows-1252";
        }
        return Charset.isSupported(name) ? Charset.forName(name) : StandardCharsets.ISO_8859_1;
    }

    private static Charset wideCharset(byte[] b) {
        if (b.length < 2) return null;
        int b0 = b[0] & 0xff, b1 = b[1] & 0xff;
        if (b0 == 0xff && b1 == 0xfe) {
            return b.length >= 4 && b[2] == 0 && b[3] == 0 ? Charset.forName("UTF-32LE") : StandardCharsets.UTF_16LE;
        }
        if (b0 == 0xfe && b1 == 0xff) return StandardCharsets.UTF_16BE;
        // No BOM: mostly-ASCII UTF-16 has zeros in nearly every other byte and none in the rest.
        int n = Math.min(b.length, 2048) & ~1;
        int even = 0, odd = 0;
        for (int i = 0; i < n; i += 2) {
            if (b[i] == 0) even++;
            if (b[i + 1] == 0) odd++;
        }
        if (n >= 8 && even == 0 && odd > n / 2 * 0.8) return StandardCharsets.UTF_16LE;
        if (n >= 8 && odd == 0 && even > n / 2 * 0.8) return StandardCharsets.UTF_16BE;
        return null;
    }

    private static boolean isUtf8(byte[] b) {
        CharsetDecoder d = StandardCharsets.UTF_8.newDecoder();
        ByteBuffer in = ByteBuffer.wrap(b);
        CharBuffer out = CharBuffer.allocate(8192);
        while (true) {
            // endOfInput=false: a sequence cut off at the end of a prefix is not an error.
            CoderResult r = d.decode(in, out, false);
            if (r.isError()) return false;
            if (r.isUnderflow()) return true;
            out.clear();
        }
    }

    /** Judges a prefix of a file. */
    static boolean looksLikeText(byte[] b) {
        Charset wide = wideCharset(b);
        if (wide != null) {
            String s = new String(b, 0, b.length & ~3, wide);
            int bad = 0;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == 0 || c == 0xfffd || !Character.isDefined(c)) bad++;
            }
            return bad * 50 <= s.length();
        }
        int control = 0;
        for (byte v : b) {
            if (v == 0) return false;
            if (v > 0 && v < 32 && v != '\n' && v != '\r' && v != '\t' && v != '\f' && v != 27) control++;
        }
        if (isUtf8(b)) return control * 10 <= b.length;
        return control * 100 <= b.length;
    }
}
