package app.opener.formats;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** First image of a FITS file, from the primary header or an IMAGE extension. */
final class Fits {
    private static final int BLOCK = 2880, CARD = 80;

    private final byte[] d;
    private final ByteBuffer b;
    private Map<String, String> cards;
    private int bits, at;
    private double scale, zero;
    private Long blank;

    private Fits(byte[] d) {
        this.d = d;
        b = ByteBuffer.wrap(d); // FITS data is big-endian
    }

    static Raster decode(byte[] d) throws FormatException {
        return new Fits(d).run();
    }

    private Raster run() throws FormatException {
        Map<String, String> image = null;
        int imageAt = 0, images = 0;
        boolean compressed = false;
        long p = 0;
        while (p + BLOCK <= d.length) {
            int data;
            try {
                data = readHeader((int) p);
            } catch (FormatException e) {
                if (image != null) break; // only something after the image is damaged
                throw e;
            }
            String type = cards.get("XTENSION");
            if (p > 0 && type == null) break; // trailing records that are not an extension
            if ((type == null || type.equals("IMAGE")) && number("NAXIS", 0) > 0) {
                images++;
                if (image == null) {
                    image = cards;
                    imageAt = data;
                }
            }
            compressed |= "T".equals(cards.get("ZIMAGE"));
            long size = dataSize();
            p = data + (size + BLOCK - 1) / BLOCK * BLOCK;
        }
        if (image == null) {
            throw new FormatException(compressed ? "Unsupported FITS variant: tile-compressed image"
                    : "This FITS file contains no image, only headers or tables");
        }
        cards = image;
        at = imageAt;
        return draw(images);
    }

    /** Reads cards up to END and returns the offset of the data that follows. */
    private int readHeader(int p) throws FormatException {
        cards = new HashMap<>();
        int start = p;
        for (; p + CARD <= d.length; p += CARD) {
            String card = new String(d, p, CARD, StandardCharsets.ISO_8859_1);
            String key = card.substring(0, 8).trim();
            if (key.equals("END")) return start + (p + CARD - start + BLOCK - 1) / BLOCK * BLOCK;
            if (card.charAt(8) != '=') continue;
            String value = card.substring(9).trim();
            if (value.startsWith("'")) {
                int end = value.indexOf('\'', 1);
                value = value.substring(1, end < 0 ? value.length() : end).trim();
            } else if (value.indexOf('/') >= 0) {
                value = value.substring(0, value.indexOf('/')).trim();
            }
            cards.putIfAbsent(key, value);
        }
        throw new FormatException("The FITS header is damaged: no END card");
    }

    private double real(String key, double fallback) throws FormatException {
        String s = cards.get(key);
        if (s == null || s.isEmpty()) return fallback;
        try {
            return Double.parseDouble(s.replace('D', 'E').replace('d', 'e'));
        } catch (NumberFormatException e) {
            throw new FormatException("The FITS header is damaged: " + key + " = " + s);
        }
    }

    private long number(String key, long fallback) throws FormatException {
        double v = real(key, fallback);
        if (v != Math.rint(v) || Math.abs(v) > 1e15) throw new FormatException("The FITS header is damaged: " + key);
        return (long) v;
    }

    private long dataSize() throws FormatException {
        long axes = number("NAXIS", 0);
        if (axes < 0 || axes > 999) throw new FormatException("The FITS header is damaged: NAXIS");
        if (axes == 0) return 0;
        // Random groups mark themselves with NAXIS1 = 0, which does not count towards the size.
        boolean groups = number("NAXIS1", 0) == 0 && "T".equals(cards.get("GROUPS"));
        long n = 1;
        for (int i = groups ? 2 : 1; i <= axes; i++) n = Math.multiplyExact(n, axis(i));
        n = Math.addExact(n, number("PCOUNT", 0));
        return Math.multiplyExact(Math.multiplyExact(n, number("GCOUNT", 1)), Math.abs(number("BITPIX", 8)) / 8);
    }

    private long axis(int i) throws FormatException {
        long n = number("NAXIS" + i, 0);
        if (n < 0) throw new FormatException("The FITS header is damaged: NAXIS" + i);
        return n;
    }

    /** Physical value of a sample; NaN when undefined. */
    private double value(long i) {
        int p = Math.toIntExact(at + i * (Math.abs(bits) / 8));
        long raw;
        switch (bits) {
            case 8: raw = d[p] & 0xff; break;
            case 16: raw = b.getShort(p); break;
            case 32: raw = b.getInt(p); break;
            case 64: raw = b.getLong(p); break;
            case -32: return b.getFloat(p) * scale + zero;
            default: return b.getDouble(p) * scale + zero;
        }
        return blank != null && raw == blank ? Double.NaN : raw * scale + zero;
    }

    private Raster draw(int images) throws FormatException {
        bits = (int) number("BITPIX", 0);
        if (bits != 8 && bits != 16 && bits != 32 && bits != 64 && bits != -32 && bits != -64) {
            throw new FormatException("Unsupported FITS sample type: BITPIX " + bits);
        }
        long axes = number("NAXIS", 0);
        if ("T".equals(cards.get("GROUPS")) && axis(1) == 0) throw new FormatException("Unsupported FITS variant: random groups");
        if (axes == 1) throw new FormatException("Unsupported FITS variant: one-dimensional data");
        long w = axis(1), h = axis(2), planes = 1;
        for (int i = 3; i <= axes; i++) planes = Math.multiplyExact(planes, axis(i));
        if (w > Integer.MAX_VALUE || h > Integer.MAX_VALUE) throw new FormatException("Image is too large: " + w + " x " + h);
        if (planes < 1) throw new FormatException("This FITS image is empty");
        scale = real("BSCALE", 1);
        zero = real("BZERO", 0);
        blank = bits > 0 && cards.containsKey("BLANK") ? number("BLANK", 0) : null;
        Raster r = new Raster((int) w, (int) h);
        boolean rgb = axes >= 3 && axis(3) == 3 && planes == 3;
        long plane = w * h, total = rgb ? plane * 3 : plane;
        long present = Math.min(total, (long) Math.max(0, d.length - at) / (Math.abs(bits) / 8));
        if (present == 0) throw new FormatException("The FITS file ends before its image data");

        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (long i = 0; i < present; i++) {
            double v = value(i);
            if (Double.isNaN(v) || Double.isInfinite(v)) continue;
            if (v < lo) lo = v;
            if (v > hi) hi = v;
        }
        StringBuilder note = new StringBuilder();
        if (present < total) note.append(Raster.DAMAGED).append(". ");
        boolean plain = bits == 8 && scale == 1 && zero == 0;
        if (plain || bits < 0 && lo >= 0 && hi <= 1) {
            lo = 0;
            hi = plain ? 255 : 1;
        } else if (lo <= hi) {
            note.append(String.format(Locale.ROOT, "Black %.4g, white %.4g. ", lo, hi));
        }
        if (rgb) note.append("3 planes as RGB. ");
        else if (planes > 1) note.append("Plane 1 of ").append(planes).append(". ");
        if (images > 1) note.append("Image 1 of ").append(images).append(". ");
        double k = hi > lo ? 255 / (hi - lo) : 0;
        for (int y = 0; y < r.height; y++) {
            for (int x = 0; x < r.width; x++) {
                long i = y * w + x;
                int o = (int) ((h - 1 - y) * w + x); // the first row is the bottom one
                int c = 0xff;
                for (int j = 0; j < 3; j++) {
                    long s = rgb ? i + j * plane : i;
                    double v = s < present ? value(s) : Double.NaN;
                    if (Double.isNaN(v)) { // undefined samples are transparent
                        c = 0;
                        break;
                    }
                    c = c << 8 | Raster.clamp((v - lo) * k);
                }
                r.argb[o] = c;
            }
        }
        if (note.length() > 0) r.note = note.substring(0, note.length() - 2);
        return r;
    }
}
