package app.opener.formats;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;

/** A named, re-openable stream of bytes. Never writes anything. */
public abstract class Source {
    public final String name;

    protected Source(String name) {
        this.name = name == null ? "" : name;
    }

    public abstract InputStream open() throws IOException;

    /** Size in bytes, or -1 when unknown. */
    public long size() {
        return -1;
    }

    public String ext() {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }

    /** Reads up to {@code max} bytes from the start. */
    public byte[] head(int max) throws IOException {
        try (InputStream in = open()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(max, 1 << 16));
            byte[] buf = new byte[1 << 16];
            int n;
            while (max > 0 && (n = in.read(buf, 0, Math.min(buf.length, max))) > 0) {
                out.write(buf, 0, n);
                max -= n;
            }
            return out.toByteArray();
        }
    }

    public byte[] all() throws IOException {
        long size = size();
        if (size > 0 && size < Integer.MAX_VALUE - 16) {
            // Known size: fill one array, avoiding a doubling buffer.
            byte[] data = new byte[(int) size];
            int off = 0;
            try (InputStream in = open()) {
                int n;
                while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
                if (off == data.length && in.read() < 0) return data;
                if (off < data.length) return java.util.Arrays.copyOf(data, off);
            }
        }
        return head(Integer.MAX_VALUE - 16);
    }

    public static Source of(String name, byte[] data) {
        return new Source(name) {
            @Override public InputStream open() {
                return new ByteArrayInputStream(data);
            }

            @Override public long size() {
                return data.length;
            }
        };
    }

    /** View of the decompressed content of a .gz file, named without the suffix. */
    public Source gunzipped() {
        Source outer = this;
        String inner = name;
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".gz")) inner = name.substring(0, name.length() - 3);
        else if (lower.endsWith(".svgz")) inner = name.substring(0, name.length() - 1);
        return new Source(inner) {
            @Override public InputStream open() throws IOException {
                return new GZIPInputStream(outer.open(), 1 << 16);
            }
        };
    }
}
