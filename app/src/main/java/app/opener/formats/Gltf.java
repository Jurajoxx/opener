package app.opener.formats;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

/** glTF 2.0, binary or JSON with embedded buffers. Shows geometry with material base colours, not textures. */
final class Gltf {
    private final Mesh mesh;
    private JSONObject root;
    private ByteBuffer[] buffers;

    private Gltf(Mesh mesh) {
        this.mesh = mesh;
    }

    static void load(Source src, Mesh mesh) throws Exception {
        mesh.yUp = true;
        new Gltf(mesh).run(src.all());
    }

    private void run(byte[] data) throws Exception {
        ByteBuffer bin = null;
        if (Sniffer.starts(data, "glTF")) {
            ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            b.position(12);
            while (b.remaining() >= 8) {
                int len = b.getInt(), type = b.getInt();
                if (len < 0 || len > b.remaining()) throw new FormatException("File is truncated");
                int at = b.position();
                if (type == 0x4e4f534a) root = new JSONObject(new String(data, at, len, StandardCharsets.UTF_8));
                else if (type == 0x004e4942 && bin == null) bin = slice(data, at, len);
                b.position(at + len);
            }
        } else {
            root = new JSONObject(new String(data, StandardCharsets.UTF_8));
        }
        if (root == null) throw new FormatException("Not a glTF 2.0 file");
        JSONArray required = array(root, "extensionsRequired");
        for (int i = 0; i < required.length(); i++) {
            String e = required.getString(i);
            if (e.contains("draco") || e.contains("meshopt")) {
                throw new FormatException("This glTF uses compressed geometry (" + e + "), which is not supported");
            }
        }
        JSONArray list = array(root, "buffers");
        buffers = new ByteBuffer[list.length()];
        for (int i = 0; i < buffers.length; i++) {
            String uri = list.getJSONObject(i).optString("uri", "");
            if (uri.isEmpty()) buffers[i] = bin;
            else if (uri.startsWith("data:")) {
                byte[] d = Base64.getMimeDecoder().decode(uri.substring(uri.indexOf(',') + 1));
                buffers[i] = slice(d, 0, d.length);
            } else {
                throw new FormatException("This glTF keeps its geometry in a separate file (" + uri
                        + "). Only self-contained .glb/.gltf files can be opened.");
            }
        }
        JSONArray scenes = array(root, "scenes");
        JSONArray nodes = array(root, "nodes");
        if (scenes.length() > 0) {
            JSONArray top = array(scenes.getJSONObject(root.optInt("scene", 0)), "nodes");
            for (int i = 0; i < top.length(); i++) node(nodes, top.getInt(i), Matrix.IDENTITY, 0);
        } else {
            for (int i = 0; i < array(root, "meshes").length(); i++) mesh(i, Matrix.IDENTITY);
        }
    }

    private static ByteBuffer slice(byte[] d, int at, int len) {
        return ByteBuffer.wrap(d, at, len).slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    private static JSONArray array(JSONObject o, String key) {
        JSONArray a = o.optJSONArray(key);
        return a == null ? new JSONArray() : a;
    }

    private void node(JSONArray nodes, int index, double[] parent, int depth) throws Exception {
        if (depth > 100) throw new FormatException("glTF nodes are nested too deeply");
        JSONObject n = nodes.getJSONObject(index);
        double[] local = new double[12];
        JSONArray m = n.optJSONArray("matrix");
        if (m != null) {
            for (int r = 0; r < 3; r++) for (int c = 0; c < 4; c++) local[r * 4 + c] = m.getDouble(c * 4 + r);
        } else {
            JSONArray t = n.optJSONArray("translation"), q = n.optJSONArray("rotation"), s = n.optJSONArray("scale");
            double x = 0, y = 0, z = 0, w = 1;
            if (q != null) {
                x = q.getDouble(0);
                y = q.getDouble(1);
                z = q.getDouble(2);
                w = q.getDouble(3);
            }
            double[] rot = {1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w),
                    2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w),
                    2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)};
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 3; c++) local[r * 4 + c] = rot[r * 3 + c] * (s == null ? 1 : s.getDouble(c));
                local[r * 4 + 3] = t == null ? 0 : t.getDouble(r);
            }
        }
        double[] world = Matrix.mul(parent, local);
        if (n.has("mesh")) mesh(n.getInt("mesh"), world);
        JSONArray children = array(n, "children");
        for (int i = 0; i < children.length(); i++) node(nodes, children.getInt(i), world, depth + 1);
    }

    private void mesh(int index, double[] world) throws Exception {
        JSONArray prims = array(array(root, "meshes").getJSONObject(index), "primitives");
        for (int i = 0; i < prims.length(); i++) primitive(prims.getJSONObject(i), world);
    }

    private void primitive(JSONObject p, double[] world) throws Exception {
        JSONObject attrs = p.getJSONObject("attributes");
        if (!attrs.has("POSITION")) return;
        Mesh.FloatList v = new Mesh.FloatList();
        v.a = accessor(attrs.getInt("POSITION"), 3);
        v.size = v.a.length;
        Matrix.apply(world, v.a, v.size);

        int color = Mesh.DEFAULT_COLOR;
        if (p.has("material")) {
            JSONObject pbr = array(root, "materials").getJSONObject(p.getInt("material"))
                    .optJSONObject("pbrMetallicRoughness");
            if (pbr != null) {
                if (pbr.has("baseColorTexture")) mesh.note = "Textures are not shown";
                JSONArray f = pbr.optJSONArray("baseColorFactor");
                if (f != null) color = Mesh.rgb(srgb(f.getDouble(0)), srgb(f.getDouble(1)), srgb(f.getDouble(2)));
            }
        }
        Mesh.IntList colors = null;
        if (attrs.has("COLOR_0")) {
            int a = attrs.getInt("COLOR_0");
            int k = array(root, "accessors").getJSONObject(a).getString("type").equals("VEC4") ? 4 : 3;
            float[] c = accessor(a, k);
            colors = new Mesh.IntList();
            for (int i = 0; i + k <= c.length; i += k) colors.add(Mesh.rgb(srgb(c[i]), srgb(c[i + 1]), srgb(c[i + 2])));
        }
        int n = v.size / 3;
        int[] idx = null;
        if (p.has("indices")) {
            // Values reach 2^32 but floats are exact only to 2^24, so indices are read as ints.
            idx = indices(p.getInt("indices"));
            n = idx.length;
        }
        int mode = p.optInt("mode", 4);
        int[] t = new int[3];
        if (mode >= 4) {
            for (int i = 0; i + 2 < n; i += mode == 4 ? 3 : 1) {
                t[0] = at(idx, mode == 6 ? 0 : i);
                t[1] = at(idx, i + 1);
                t[2] = at(idx, i + 2);
                mesh.polygon(v, colors, t, 3, color);
            }
        } else if (mode == 0) {
            for (int i = 0; i < n; i++) {
                int a = at(idx, i);
                if (a < 0 || a * 3 + 2 >= v.size) continue;
                mesh.point(v.a[a * 3], v.a[a * 3 + 1], v.a[a * 3 + 2],
                        colors != null && a < colors.size ? colors.a[a] : color);
            }
        } else {
            for (int i = 0; i < (mode == 2 ? n : n - 1); i += mode == 1 ? 2 : 1) {
                int a = at(idx, i) * 3, b = at(idx, (i + 1) % n) * 3;
                if (a < 0 || b < 0 || a + 2 >= v.size || b + 2 >= v.size) continue;
                mesh.line(v.a[a], v.a[a + 1], v.a[a + 2], v.a[b], v.a[b + 1], v.a[b + 2], color);
            }
        }
    }

    private static int at(int[] idx, int i) {
        return idx == null ? i : idx[i];
    }

    private static float srgb(double c) {
        return (float) (c <= 0.0031308 ? 12.92 * c : 1.055 * Math.pow(c, 1 / 2.4) - 0.055);
    }

    /** Buffer positioned info for an accessor: {start, stride, componentType, count}. */
    private ByteBuffer locate(JSONObject a, int width, int[] out) throws Exception {
        int type = a.getInt("componentType");
        int size = type == 5120 || type == 5121 ? 1 : type == 5122 || type == 5123 ? 2 : 4;
        int count = a.getInt("count");
        if (!a.has("bufferView")) throw new FormatException("This glTF has no readable geometry data");
        JSONObject view = array(root, "bufferViews").getJSONObject(a.getInt("bufferView"));
        ByteBuffer b = buffers[view.getInt("buffer")];
        int stride = view.optInt("byteStride", size * width);
        long start = view.optLong("byteOffset", 0) + a.optLong("byteOffset", 0);
        if (b == null || count < 0 || start < 0 || start + (long) stride * Math.max(0, count - 1) + size * width > b.limit()) {
            throw new FormatException("File is truncated");
        }
        out[0] = (int) start;
        out[1] = stride;
        out[2] = type;
        out[3] = count;
        return b;
    }

    private float[] accessor(int index, int width) throws Exception {
        JSONObject a = array(root, "accessors").getJSONObject(index);
        int[] at = new int[4];
        ByteBuffer b = locate(a, width, at);
        boolean norm = a.optBoolean("normalized", false);
        float[] r = new float[Math.multiplyExact(at[3], width)];
        for (int i = 0, o = 0; i < at[3]; i++) {
            int p = at[0] + i * at[1];
            for (int k = 0; k < width; k++) {
                float v;
                switch (at[2]) {
                    case 5120: v = b.get(p + k); if (norm) v /= 127; break;
                    case 5121: v = b.get(p + k) & 0xff; if (norm) v /= 255; break;
                    case 5122: v = b.getShort(p + k * 2); if (norm) v /= 32767; break;
                    case 5123: v = b.getShort(p + k * 2) & 0xffff; if (norm) v /= 65535; break;
                    case 5126: v = b.getFloat(p + k * 4); break;
                    default: throw new FormatException("Unsupported glTF component type");
                }
                r[o++] = v;
            }
        }
        return r;
    }

    private int[] indices(int index) throws Exception {
        int[] at = new int[4];
        ByteBuffer b = locate(array(root, "accessors").getJSONObject(index), 1, at);
        int[] r = new int[at[3]];
        for (int i = 0; i < r.length; i++) {
            int p = at[0] + i * at[1];
            r[i] = at[2] == 5121 ? b.get(p) & 0xff : at[2] == 5123 ? b.getShort(p) & 0xffff : b.getInt(p);
        }
        return r;
    }
}
