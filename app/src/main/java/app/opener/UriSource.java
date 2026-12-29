package app.opener;

import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import app.opener.formats.Source;
import java.io.FileDescriptor;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Reads a document handed to the app by the file picker or another app. */
final class UriSource extends Source {
    private final ContentResolver resolver;
    private final Uri uri;
    private final long size;

    private UriSource(ContentResolver resolver, Uri uri, String name, long size) {
        super(name);
        this.resolver = resolver;
        this.uri = uri;
        this.size = size;
    }

    static UriSource create(ContentResolver resolver, Uri uri) {
        String name = null;
        if ("content".equals(uri.getScheme())) {
            try (Cursor c = resolver.query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) name = c.getString(0);
            } catch (RuntimeException e) {
                // Some providers do not support queries; the path is good enough.
            }
        }
        if (name == null) name = uri.getLastPathSegment();
        long size = -1;
        // The descriptor's length is reliable; the size column of many providers is not.
        try (AssetFileDescriptor fd = resolver.openAssetFileDescriptor(uri, "r")) {
            if (fd != null) size = fd.getLength();
        } catch (IOException | RuntimeException e) {
            // Unknown size is fine; a real problem will surface when reading.
        }
        return new UriSource(resolver, uri, name == null ? "file" : name.substring(name.lastIndexOf('/') + 1), size);
    }

    @Override public InputStream open() throws IOException {
        InputStream in = resolver.openInputStream(uri);
        if (in == null) throw new FileNotFoundException("The file could not be opened");
        return in;
    }

    @Override public long size() {
        return size;
    }

    /** A seekable descriptor. Data that only comes as a stream is held in memory, never written to storage. */
    ParcelFileDescriptor descriptor() throws IOException {
        ParcelFileDescriptor fd = resolver.openFileDescriptor(uri, "r");
        if (fd == null) throw new FileNotFoundException("The file could not be opened");
        try {
            Os.lseek(fd.getFileDescriptor(), 0, OsConstants.SEEK_SET);
            return fd;
        } catch (ErrnoException e) {
            fd.close();
        }
        if (Build.VERSION.SDK_INT < 30) throw new IOException("Save this file to the device before opening it");
        try {
            FileDescriptor mem = Os.memfd_create("document", 0);
            try (InputStream in = open(); FileOutputStream out = new FileOutputStream(mem)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                Os.lseek(mem, 0, OsConstants.SEEK_SET);
                return ParcelFileDescriptor.dup(mem);
            }
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }
}
