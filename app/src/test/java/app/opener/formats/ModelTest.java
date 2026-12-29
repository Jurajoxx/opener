package app.opener.formats;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

public class ModelTest {
    private static Mesh load(String name) throws Exception {
        return load(Samples.source("mesh/" + name));
    }

    private static Mesh load(Source src) throws Exception {
        Sniffer.Result r = Sniffer.sniff(src.ext(), src.head(Sniffer.HEAD), src.size());
        assertEquals(src.name, Sniffer.Kind.MODEL, r.kind);
        return Models.load(r.format, src);
    }

    private static void assertBox(String name, long triangles) throws Exception {
        Mesh m = load(name);
        assertEquals(name, triangles * 3, m.triangles.count);
        assertArrayEquals(name, new float[] {5, 5, 5}, m.min, 1e-4f);
        assertArrayEquals(name, new float[] {15, 25, 35}, m.max, 1e-4f);
    }

    @Test public void boxInEveryFormat() throws Exception {
        for (String n : new String[] {"box.stl", "ascii.stl", "solid_bin.stl", "box.ply", "ascii.ply", "color.ply",
                "box.off", "box.obj", "box.glb", "scene.glb", "embed.gltf", "box.3mf", "scene.3mf", "box.amf",
                "box.3ds"}) {
            assertBox(n, 12);
        }
        assertBox("quad.obj", 2);
    }

    @Test public void vertexColours() throws Exception {
        assertEquals(Mesh.rgb(255, 0, 0), load("color.ply").triangles.chunks.get(0).colors[0]);
    }

    @Test public void truncatedStlShowsWhatIsThere() throws Exception {
        byte[] d = Samples.read("mesh/box.stl");
        Mesh m = load(Source.of("x.stl", java.util.Arrays.copyOf(d, 84 + 50 * 7 + 20)));
        assertEquals(21, m.triangles.count);
        assertNotNull(m.note);
    }

    @Test public void stlWithoutExtension() throws Exception {
        byte[] d = Samples.read("mesh/box.stl");
        assertEquals(36, load(Source.of("document:42", d)).triangles.count);
        d = Samples.read("mesh/ascii.stl");
        assertEquals(36, load(Source.of("document:42", d)).triangles.count);
    }

    @Test public void largeMeshSpansChunks() throws Exception {
        Mesh m = new Mesh();
        for (int i = 0; i < 100_000; i++) m.triangle(i, 0, 0, i, 1, 0, i, 0, 1, i == 90_000 ? 7 : Mesh.DEFAULT_COLOR);
        assertEquals(2, m.triangles.chunks.size());
        assertEquals(300_000, m.triangles.count);
        int at = 270_000 - Mesh.CHUNK;
        assertEquals(7, m.triangles.chunks.get(1).colors[at]);
        assertEquals(Mesh.DEFAULT_COLOR, m.triangles.chunks.get(1).colors[at - 1]);
        assertEquals(90_000f, m.triangles.chunks.get(1).xyz[at * 3], 0);
    }

    @Test public void gcode() throws Exception {
        Mesh m = load("print.gcode");
        assertArrayEquals(new float[] {5, 5, 5}, new float[] {m.min[0], m.min[1], m.min[2]}, 0.01f);
        assertEquals(15, m.max[0], 0.01);
        assertEquals(35, m.max[2], 0.01);
        Mesh c = load("cnc.nc");
        assertEquals(25.4, c.max[0], 0.01);
        assertEquals(-2.54, c.min[2], 0.01);
    }

    @Test public void dxf() throws Exception {
        Mesh m = load("a.dxf");
        assertEquals(6, m.triangles.count);
        // The rotated, scaled block insert ends at (20, 35); the bulge arc dips to y = -5.
        assertEquals(20, m.max[0], 1e-3);
        assertEquals(35, m.max[1], 1e-3);
        assertEquals(-5, m.min[1], 0.02);
    }

    @Test(timeout = 60000) public void survivesDamage() throws Exception {
        java.util.Random rnd = new java.util.Random(1);
        for (String name : Samples.names("mesh")) {
            byte[] data = Samples.read("mesh/" + name);
            for (int i = 0; i < 40; i++) {
                byte[] d = java.util.Arrays.copyOf(data, i % 3 == 0 ? rnd.nextInt(data.length) + 1 : data.length);
                for (int k = 0; k < i % 5; k++) d[rnd.nextInt(d.length)] = (byte) rnd.nextInt();
                Source src = Source.of(name, d);
                Sniffer.Result r = Sniffer.sniff(src.ext(), src.head(Sniffer.HEAD), d.length);
                if (r.kind != Sniffer.Kind.MODEL) continue;
                try {
                    assertTrue(!Models.load(r.format, src).isEmpty());
                } catch (Exception expected) {
                    // The app shows any exception as an error message.
                } catch (Error e) {
                    throw new AssertionError(name + " round " + i, e);
                }
            }
        }
    }

    @Test public void explainsUnsupportedGltf() throws Exception {
        try {
            load(Source.of("a.gltf", "{\"asset\":{},\"buffers\":[{\"uri\":\"a.bin\",\"byteLength\":4}]}".getBytes()));
            fail();
        } catch (FormatException e) {
            assertTrue(e.getMessage().contains("a.bin"));
        }
    }
}
