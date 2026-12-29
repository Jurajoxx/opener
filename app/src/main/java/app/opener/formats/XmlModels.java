package app.opener.formats;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/** 3MF and AMF. */
final class XmlModels {
    private XmlModels() {}

    private abstract static class Handler extends DefaultHandler {
        abstract void start(String tag, Attributes a) throws Exception;

        @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
            try {
                start(tag(local, q), a);
            } catch (Exception e) {
                throw e instanceof SAXException ? (SAXException) e : new SAXException(e);
            }
        }

        static String tag(String local, String q) {
            return local != null && !local.isEmpty() ? local : q.substring(q.indexOf(':') + 1);
        }

        /** Never fetch external DTDs or entities. */
        @Override public InputSource resolveEntity(String publicId, String systemId) {
            return new InputSource(new ByteArrayInputStream(new byte[0]));
        }
    }

    private static String attr(Attributes a, String name) {
        for (int i = 0; i < a.getLength(); i++) {
            String q = a.getQName(i);
            if (q == null || q.isEmpty()) q = a.getLocalName(i);
            if (q.endsWith(name) && (q.length() == name.length() || q.charAt(q.length() - name.length() - 1) == ':')) {
                return a.getValue(i);
            }
        }
        return null;
    }

    private static int intAttr(Attributes a, String name, int fallback) {
        String s = attr(a, name);
        return s == null ? fallback : Integer.parseInt(s.trim());
    }

    private static void parse(InputStream in, Handler h) throws Exception {
        XMLReader r = SAXParserFactory.newInstance().newSAXParser().getXMLReader();
        r.setContentHandler(h);
        r.setEntityResolver(h);
        r.setErrorHandler(h);
        try {
            // The parser may close its input; for zip entries that would end the archive too.
            r.parse(new InputSource(new FilterInputStream(in) {
                @Override public void close() {}
            }));
        } catch (SAXException e) {
            if (e.getException() != null) throw e.getException();
            throw new FormatException("Damaged XML: " + e.getMessage());
        }
    }

    private static final class Part {
        final String path, object;
        final double[] transform;

        Part(String path, String object, double[] transform) {
            this.path = path;
            this.object = object;
            this.transform = transform;
        }
    }

    private static final class Obj {
        final Mesh.FloatList v = new Mesh.FloatList();
        final Mesh.IntList tri = new Mesh.IntList();
        final Mesh.IntList colors = new Mesh.IntList();
        final List<Part> parts = new ArrayList<>();
        String pid;
        int pindex;
    }

    static void threeMf(Source src, Mesh mesh) throws Exception {
        Map<String, Obj> objects = new HashMap<>();
        List<Part> build = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(src.open())) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                String path = e.getName().startsWith("/") ? e.getName() : "/" + e.getName();
                if (path.toLowerCase(java.util.Locale.ROOT).endsWith(".model")) {
                    parse(zip, new ThreeMfHandler(path, objects, build));
                }
            }
        }
        for (Part p : build) emit(objects, p, Matrix.IDENTITY, mesh, 0);
        if (mesh.isEmpty()) {
            for (Obj o : objects.values()) emit(o, Matrix.IDENTITY, mesh);
        }
    }

    private static void emit(Map<String, Obj> objects, Part p, double[] parent, Mesh mesh, int depth) throws Exception {
        if (depth > 50) throw new FormatException("3MF components are nested too deeply");
        Obj o = objects.get(p.path + "#" + p.object);
        if (o == null) return;
        double[] t = Matrix.mul(parent, p.transform);
        emit(o, t, mesh);
        for (Part c : o.parts) emit(objects, c, t, mesh, depth + 1);
    }

    private static void emit(Obj o, double[] t, Mesh mesh) throws Exception {
        Mesh.FloatList v = new Mesh.FloatList();
        v.a = java.util.Arrays.copyOf(o.v.a, o.v.size);
        v.size = o.v.size;
        Matrix.apply(t, v.a, v.size);
        int[] idx = new int[3];
        for (int i = 0; i + 2 < o.tri.size; i += 3) {
            System.arraycopy(o.tri.a, i, idx, 0, 3);
            mesh.polygon(v, null, idx, 3, o.colors.a[i / 3]);
        }
    }

    private static final class ThreeMfHandler extends Handler {
        final String path;
        final Map<String, Obj> objects;
        final List<Part> build;
        final Map<String, List<Integer>> palettes = new HashMap<>();
        List<Integer> palette;
        Obj obj;

        ThreeMfHandler(String path, Map<String, Obj> objects, List<Part> build) {
            this.path = path;
            this.objects = objects;
            this.build = build;
        }

        @Override void start(String tag, Attributes a) {
            switch (tag) {
                case "basematerials": case "colorgroup":
                    palettes.put(attr(a, "id"), palette = new ArrayList<>());
                    break;
                case "base": if (palette != null) palette.add(color(attr(a, "displaycolor"))); break;
                case "color": if (palette != null) palette.add(color(attr(a, "color"))); break;
                case "object":
                    objects.put(path + "#" + attr(a, "id"), obj = new Obj());
                    obj.pid = attr(a, "pid");
                    obj.pindex = intAttr(a, "pindex", 0);
                    break;
                case "vertex":
                    if (obj == null) break;
                    obj.v.add(Double.parseDouble(attr(a, "x")));
                    obj.v.add(Double.parseDouble(attr(a, "y")));
                    obj.v.add(Double.parseDouble(attr(a, "z")));
                    break;
                case "triangle":
                    if (obj == null) break;
                    obj.tri.add(intAttr(a, "v1", -1));
                    obj.tri.add(intAttr(a, "v2", -1));
                    obj.tri.add(intAttr(a, "v3", -1));
                    String pid = attr(a, "pid");
                    List<Integer> p = palettes.get(pid != null ? pid : obj.pid);
                    int i = intAttr(a, "p1", obj.pindex);
                    obj.colors.add(p != null && i >= 0 && i < p.size() ? p.get(i) : Mesh.DEFAULT_COLOR);
                    break;
                case "component": if (obj != null) obj.parts.add(part(a)); break;
                case "item": build.add(part(a)); break;
                default:
            }
        }

        private Part part(Attributes a) {
            String other = attr(a, "path");
            double[] m = Matrix.IDENTITY;
            String t = attr(a, "transform");
            if (t != null) {
                // Stored as four rows of three for row vectors, so transpose.
                String[] s = t.trim().split("\\s+");
                if (s.length == 12) {
                    m = new double[12];
                    for (int i = 0; i < 12; i++) m[i % 3 * 4 + i / 3] = Double.parseDouble(s[i]);
                }
            }
            return new Part(other != null ? other : path, attr(a, "objectid"), m);
        }

        private static int color(String s) {
            if (s == null || !s.matches("#[0-9a-fA-F]{6,8}")) return Mesh.DEFAULT_COLOR;
            int c = Integer.parseInt(s.substring(1, 7), 16);
            return Mesh.rgb(c >> 16, c >> 8, c);
        }
    }

    static void amf(Source src, Mesh mesh) throws Exception {
        if (Sniffer.starts(src.head(4), "PK\3\4")) {
            try (ZipInputStream zip = new ZipInputStream(src.open())) {
                if (zip.getNextEntry() == null) throw new FormatException("Empty archive");
                parse(zip, new AmfHandler(mesh));
            }
        } else {
            try (InputStream in = src.open()) {
                parse(in, new AmfHandler(mesh));
            }
        }
    }

    private static final class AmfHandler extends Handler {
        final Mesh mesh;
        final StringBuilder text = new StringBuilder();
        Mesh.FloatList v = new Mesh.FloatList();
        final double[] xyz = new double[3];
        final int[] idx = new int[3];

        AmfHandler(Mesh mesh) {
            this.mesh = mesh;
        }

        @Override void start(String tag, Attributes a) {
            text.setLength(0);
            if (tag.equals("vertices")) v = new Mesh.FloatList();
        }

        @Override public void characters(char[] ch, int start, int length) {
            text.append(ch, start, length);
        }

        @Override public void endElement(String uri, String local, String q) throws SAXException {
            String t = tag(local, q);
            try {
                switch (t) {
                    case "x": case "y": case "z": xyz[t.charAt(0) - 'x'] = Double.parseDouble(text.toString().trim()); break;
                    case "coordinates": for (double d : xyz) v.add(d); break;
                    case "v1": case "v2": case "v3": idx[t.charAt(1) - '1'] = Integer.parseInt(text.toString().trim()); break;
                    case "triangle": mesh.polygon(v, null, idx, 3, Mesh.DEFAULT_COLOR); break;
                    default:
                }
            } catch (FormatException | NumberFormatException e) {
                throw new SAXException(e);
            }
            text.setLength(0);
        }
    }
}
