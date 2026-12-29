package app.opener.formats;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

final class Samples {
    private static final File DIR = new File("src/test/resources/samples");

    private Samples() {}

    static String[] names(String dir) {
        String[] n = new File(DIR, dir).list();
        Arrays.sort(n);
        return n;
    }

    static byte[] read(String path) throws Exception {
        return Files.readAllBytes(new File(DIR, path).toPath());
    }

    static Source source(String path) throws Exception {
        return Source.of(new File(path).getName(), read(path));
    }
}
