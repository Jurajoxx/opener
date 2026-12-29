package app.opener.formats;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.junit.Test;

public class TextTest {
    private static String sniff(String ext, byte[] d) {
        return Sniffer.sniff(ext, d, d.length).toString();
    }

    private static String sniff(String ext, String s) {
        return sniff(ext, s.getBytes(StandardCharsets.UTF_8));
    }

    @Test public void sourceCodeIsText() {
        assertEquals("TEXT:c", sniff("c", "#include <stdio.h>\nint main(void) { return 0; }\n"));
        assertEquals("TEXT:h", sniff("h", "#pragma once\n"));
        assertEquals("TEXT:", sniff("", "just words"));
        assertEquals("TEXT:txt", sniff("txt", ""));
        assertEquals("TEXT:txt", sniff("txt", "BMW cars and other things, long enough to be a header"));
        assertEquals("TEXT:txt", sniff("txt", "P1 is a pin"));
        assertEquals("TEXT:c", sniff("c", "příliš žluťoučký kůň".getBytes(Charset.forName("windows-1250"))));
        assertEquals("TEXT:txt", sniff("txt", "plain ascii in utf-16".getBytes(StandardCharsets.UTF_16LE)));
        assertEquals("HEX:o", sniff("o", new byte[] {0x7f, 'E', 'L', 'F', 2, 1, 1, 0, 0, 0}));
        assertEquals("HEX:obj", sniff("obj", new byte[] {0x64, (byte) 0x86, 3, 0, 0, 0, 0, 0}));
    }

    @Test public void svg() {
        assertEquals("SVG:svg", sniff("", "<?xml version=\"1.0\"?>\n<!-- a <b> -->\n<svg xmlns=\"x\"/>"));
        assertEquals("SVG:svg", sniff("svg", "\n<svg/>"));
        assertEquals("TEXT:html", sniff("html", "<!DOCTYPE html><html><svg/></html>"));
    }

    @Test public void lines() {
        TextFile t = new TextFile("a\r\nbb\n\nc\n".getBytes(), null);
        assertEquals(4, t.lines());
        assertEquals("a", t.row(0));
        assertEquals("bb", t.row(1));
        assertEquals("", t.row(2));
        assertEquals("c", t.row(3));
        assertEquals(1, new TextFile(new byte[0], null).rows());

        String big = new String(new char[2500]).replace('\0', 'x');
        t = new TextFile((big + "\ny").getBytes(), null);
        assertEquals(4, t.rows());
        assertEquals(2, t.lines());
        assertEquals(500, t.row(2).length());
        assertEquals(2, t.number(3));
        assertEquals(2, t.rowAt(2100));
    }

    @Test public void find() {
        TextFile t = new TextFile("Foo bar foo".getBytes(), null);
        assertEquals(0, t.find("foo", 0));
        assertEquals(8, t.find("foo", 1));
        assertEquals(0, t.find("foo", 9));
        assertEquals(-1, t.find("zzz", 0));
    }

    @Test public void legacyEncodingFollowsDeviceLanguage() {
        Locale old = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("cs"));
            assertEquals("žluťoučký", new TextFile("žluťoučký".getBytes(Charset.forName("windows-1250")), null).text);
        } finally {
            Locale.setDefault(old);
        }
        assertEquals("žluť", new TextFile("žluť".getBytes(StandardCharsets.UTF_8), null).text);
        assertEquals("žluť", new TextFile("\ufeffžluť".getBytes(StandardCharsets.UTF_16LE), null).text);
    }

    @Test public void highlighting() {
        TextFile t = new TextFile("#include <a.h>\nint x = 0x1F; /* a\nb */ return \"s\\\"q\"; // end".getBytes(), null);
        Highlighter h = Highlighter.create("c", t);
        assertEquals("DIR[#include]", spans(h, t, 0));
        assertEquals("KEY[int]NUM[0x1F]COM[/* a]", spans(h, t, 1));
        assertEquals("COM[b */]KEY[return]STR[\"s\\\"q\"]COM[// end]", spans(h, t, 2));
        assertNull(Highlighter.create("txt", t));
        assertTrue(Highlighter.create("py", new TextFile("s = \"unterminated \\".getBytes(), null)) != null);
    }

    private static String spans(Highlighter h, TextFile t, int row) {
        StringBuilder b = new StringBuilder();
        String s = t.row(row);
        String[] names = {"COM", "STR", "NUM", "KEY", "DIR"};
        h.highlight(row, s, (a, e, type) -> b.append(names[type]).append('[').append(s, a, e).append(']'));
        return b.toString();
    }
}
