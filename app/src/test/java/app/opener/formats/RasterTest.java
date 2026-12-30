package app.opener.formats;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.ByteBuffer;
import org.junit.Test;

/** Compares each decoder with pixels produced by an independent implementation. */
public class RasterTest {
    @Test public void matchesReferenceDecoders() throws Exception {
        StringBuilder bad = new StringBuilder();
        for (String name : Samples.names("raster")) {
            if (name.endsWith(".rgba")) continue;
            byte[] data = Samples.read("raster/" + name);
            Source src = Source.of(name, data);
            Sniffer.Result r = Sniffer.sniff(src.ext(), src.head(Sniffer.HEAD), data.length);
            try {
                assertEquals(Sniffer.Kind.RASTER, r.kind);
                int diff = maxDifference(Raster.decode(r.format, data), Samples.read("raster/" + name + ".rgba"));
                // Block compression and CMYK round trips are inexact; RGBE loses precision in dark channels.
                int allowed = name.endsWith("hdr") ? 30 : name.matches(".*(dds|pfm|cmyk.psd)") ? 9 : 1;
                if (diff > allowed) bad.append(name).append(" differs by ").append(diff).append('\n');
            } catch (Exception | AssertionError e) {
                bad.append(name).append(' ').append(r).append(' ').append(e).append('\n');
            }
        }
        assertEquals("", bad.toString());
    }

    private static int maxDifference(Raster r, byte[] expected) {
        ByteBuffer b = ByteBuffer.wrap(expected);
        assertEquals(b.getInt(), r.width);
        assertEquals(b.getInt(), r.height);
        int worst = 0;
        for (int c : r.argb) {
            int er = b.get() & 255, eg = b.get() & 255, eb = b.get() & 255, ea = b.get() & 255;
            worst = Math.max(worst, Math.abs((c >>> 24) - ea));
            if (ea == 0) continue;
            worst = Math.max(worst, Math.max(Math.abs((c >> 16 & 255) - er),
                    Math.max(Math.abs((c >> 8 & 255) - eg), Math.abs((c & 255) - eb))));
        }
        return worst;
    }

    private static Raster load(String name) throws Exception {
        return load(name, Samples.read("raster/" + name));
    }

    private static Raster load(String name, byte[] d) throws Exception {
        Sniffer.Result r = Sniffer.sniff(Source.of(name, d).ext(), java.util.Arrays.copyOf(d, Math.min(d.length, Sniffer.HEAD)),
                d.length);
        return Raster.decode(r.format, d);
    }

    /** Intact files carry no warning; files with overwritten compressed data do. */
    @Test public void reportsDamage() throws Exception {
        for (String name : new String[] {"lzw.tif", "defl.tif", "pack.tif", "strips.tif", "raw.tif", "rle.psd"}) {
            assertEquals(name, null, load(name).note);
            // Cut the file in the middle of its largest block, the pixel data.
            byte[] d = Samples.read("raster/" + name);
            int at = name.endsWith("psd") ? d.length - 300 : d.length - Math.min(700, d.length / 4);
            assertEquals(name, Raster.DAMAGED, load(name, java.util.Arrays.copyOf(d, at)).note);
        }
        // Flipped bytes inside a run-length or deflate stream.
        for (String name : new String[] {"defl.tif", "rle.psd"}) {
            byte[] d = Samples.read("raster/" + name);
            for (int i = 0; i < 20; i++) d[d.length - 400 + i] ^= 0x55;
            assertEquals(name, Raster.DAMAGED, load(name, d).note);
        }
    }

    /** Written by Radiance's own ra_xyze, which leaves normal brightness and a tiny EXPOSURE in the file. */
    @Test public void hdrExposureIsAlreadyApplied() throws Exception {
        assertEquals("Exposure 0.005587", load("xyze.hdr").note);
        byte[] d = Samples.read("raster/a.hdr");
        String s = new String(d, java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] e = s.replaceFirst("FORMAT", "EXPOSURE=4\nEXPOSURE= 2\nFORMAT")
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        Raster r = load("e.hdr", e);
        assertEquals("Exposure 8.000", r.note);
        org.junit.Assert.assertArrayEquals(load("a.hdr").argb, r.argb);
    }

    private static String error(String name, byte[] d) throws Exception {
        try {
            load(name, d);
            return "no error";
        } catch (FormatException e) {
            return e.getMessage();
        }
    }

    @Test public void namesUnsupportedHdr() throws Exception {
        String s = new String(Samples.read("raster/a.hdr"), java.nio.charset.StandardCharsets.ISO_8859_1);
        java.nio.charset.Charset c = java.nio.charset.StandardCharsets.ISO_8859_1;
        assertEquals("Unsupported HDR format 32-bit_foo", error("a.hdr", s.replaceFirst("32-bit_rle_rgbe", "32-bit_foo").getBytes(c)));
        assertEquals("Unsupported HDR pixel order: +X 26 +Y 37", error("a.hdr", s.replace("-Y 26 +X 37", "+X 26 +Y 37").getBytes(c)));
    }

    @Test public void fits() throws Exception {
        assertEquals("Black 0.000, white 36.43", load("f32.fits").note);
        assertEquals(null, load("unit.fits").note);
        assertEquals("3 planes as RGB", load("cube.fits").note);
        assertEquals("Black 0.000, white 2.550e+04. Plane 1 of 5", load("ext.fits").note);
        byte[] d = Samples.read("raster/u8.fits");
        assertEquals(Raster.DAMAGED, load("u8.fits", java.util.Arrays.copyOf(d, 2880 + 500)).note);
        assertEquals("Unsupported FITS variant: tile-compressed image",
                error("z.fits", Samples.read("other/compressed.fits")));
        assertEquals("This FITS file contains no image, only headers or tables",
                error("t.fits", Samples.read("other/table.fits")));
    }

    @Test public void sunRaster() throws Exception {
        assertEquals(null, load("im_raw.ras").note);
        byte[] d = Samples.read("raster/im_ff.sun"); // run-length encoded
        assertEquals(Raster.DAMAGED, load("im_ff.sun", java.util.Arrays.copyOf(d, 2000)).note);
        d = Samples.read("raster/im_raw.ras");
        assertEquals(Raster.DAMAGED, load("im_raw.ras", java.util.Arrays.copyOf(d, 2000)).note);
        d[23] = 5;
        assertEquals("Unsupported Sun Raster type 5 (IFF)", error("im_raw.ras", d));
        d[23] = 1;
        d[15] = 4;
        assertEquals("Unsupported Sun Raster depth: 4-bit", error("im_raw.ras", d));
    }

    @Test public void xwd() throws Exception {
        byte[] d = Samples.read("raster/x_true24.xwd");
        assertEquals(null, load("x_true24.xwd").note);
        assertEquals(Raster.DAMAGED, load("x_true24.xwd", java.util.Arrays.copyOf(d, d.length - 500)).note);
        d[59] = 5; // red mask with a gap
        assertEquals("Unsupported X window dump colour masks ff0005 ff00 ff", error("x_true24.xwd", d));
        d[7] = 6; // the old X10 version is not recognised at all
        assertEquals(Sniffer.Kind.HEX, Sniffer.sniff("xwd", java.util.Arrays.copyOf(d, Sniffer.HEAD), d.length).kind);
    }

    @Test public void halfFloat() {
        assertEquals(1f, Tiff.half(0x3c00), 0);
        assertEquals(-2f, Tiff.half(0xc000), 0);
        assertEquals(65504f, Tiff.half(0x7bff), 0);
        assertEquals(5.9604645e-8f, Tiff.half(1), 0);
        assertTrue(Float.isNaN(Tiff.half(0x7e00)));
    }

    @Test public void shrinkKeepsColour() throws Exception {
        Raster r = Raster.decode("pnm", Samples.read("raster/p6.ppm")).shrink(100);
        assertTrue(r.width * r.height <= 100);
        assertEquals(255, r.argb[0] >>> 24);
    }

    /** Damaged files must fail with a message, never crash or hang. */
    @Test(timeout = 60000) public void survivesDamage() throws Exception {
        java.util.Random rnd = new java.util.Random(1);
        for (String name : Samples.names("raster")) {
            if (name.endsWith(".rgba")) continue;
            byte[] data = Samples.read("raster/" + name);
            Source src = Source.of(name, data);
            String format = Sniffer.sniff(src.ext(), src.head(Sniffer.HEAD), data.length).format;
            for (int i = 0; i < 60; i++) {
                byte[] d = java.util.Arrays.copyOf(data, i % 3 == 0 ? rnd.nextInt(data.length) + 1 : data.length);
                for (int k = 0; k < i % 5; k++) d[rnd.nextInt(Math.min(d.length, 200))] = (byte) rnd.nextInt();
                try {
                    Raster.decode(format, d);
                } catch (FormatException | OutOfMemoryError expected) {
                    // The app reports both; a damaged header can claim a huge but valid size.
                } catch (Throwable t) {
                    throw new AssertionError(name + " round " + i, t);
                }
            }
        }
    }
}
