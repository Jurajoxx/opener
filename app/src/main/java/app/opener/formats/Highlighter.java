package app.opener.formats;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Small single-pass syntax highlighter; good enough for reading, not a real lexer. */
public final class Highlighter {
    public static final int COMMENT = 0, STRING = 1, NUMBER = 2, KEYWORD = 3, DIRECTIVE = 4;

    public interface Sink {
        void span(int start, int end, int type);
    }

    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList((
            "abstract alignas alignof and as asm assert async auto await begin bool boolean break byte case catch char "
            + "class concept const constexpr constinit continue crate debugger decltype def default defer del delete do "
            + "double dyn elif else elseif elsif end endif enum esac except explicit export extends extern false False fi "
            + "final finally float fn for foreach friend from func function global go goto if impl implements implicit "
            + "import in inline instanceof int int8_t int16_t int32_t int64_t interface internal is lambda let local long "
            + "loop match mod module move mut mutable namespace native new nil noexcept None nonlocal not null nullptr "
            + "object of operator or override package pass private protected pub public raise ref register restrict "
            + "return self Self sealed short signed size_t sizeof static static_assert static_cast strictfp string "
            + "struct super switch synchronized template then this thread_local throw throws trait transient true True try "
            + "type typedef typeid typename typeof uint8_t uint16_t uint32_t uint64_t union unsafe unsigned until use "
            + "using val var virtual void volatile wchar_t when where while with yield").split(" ")));
    private static final Set<String> SQL = new HashSet<>(Arrays.asList((
            "add all alter and as asc begin between by case char commit constraint create default delete desc distinct "
            + "drop else end exists foreign from full group having if in index inner insert int integer into is join key "
            + "left like limit not null on or order outer primary references right select set table text then union "
            + "unique update values varchar view when where with").split(" ")));

    private static final class Lang {
        final String line, line2, open, close, quotes;
        final boolean directives, xml;
        final Set<String> words;

        Lang(String line, String line2, String open, String close, String quotes, boolean directives, boolean xml,
                Set<String> words) {
            this.line = line;
            this.line2 = line2;
            this.open = open;
            this.close = close;
            this.quotes = quotes;
            this.directives = directives;
            this.xml = xml;
            this.words = words;
        }
    }

    private static final Map<String, Lang> LANGS = new HashMap<>();

    private static void lang(String exts, Lang lang) {
        for (String e : exts.split(" ")) LANGS.put(e, lang);
    }

    static {
        Set<String> none = new HashSet<>(Arrays.asList("true", "false", "null", "yes", "no", "on", "off"));
        lang("c h cc cpp cxx c++ hh hpp hxx h++ inl ino pde m mm cl cu glsl vert frag comp geom hlsl fx metal",
                new Lang("//", null, "/*", "*/", "\"'", true, false, KEYWORDS));
        lang("java kt kts js mjs cjs jsx ts tsx cs go rs swift scala groovy gradle dart zig v sv svh scad proto d vala "
                + "dts dtsi overlay", new Lang("//", null, "/*", "*/", "\"'`", false, false, KEYWORDS));
        lang("php", new Lang("//", "#", "/*", "*/", "\"'", false, false, KEYWORDS));
        lang("json json5 jsonc gltf ipynb geojson css scss less", new Lang("//", null, "/*", "*/", "\"'", false, false, none));
        lang("py pyw pyi gd", new Lang("#", null, "\"\"\"", "\"\"\"", "\"'", false, false, KEYWORDS));
        lang("sh bash zsh fish rb pl pm r jl ex exs nim tcl awk ps1", new Lang("#", null, null, null, "\"'", false, false, KEYWORDS));
        lang("yaml yml toml cfg conf properties mk mak cmake dockerfile env desktop service gitignore",
                new Lang("#", null, null, null, "\"", false, false, none));
        lang("ini inf reg", new Lang(";", "#", null, null, "\"", false, false, none));
        lang("sql", new Lang("--", null, "/*", "*/", "'\"", false, false, SQL));
        lang("lua", new Lang("--", null, "--[[", "]]", "\"'", false, false, KEYWORDS));
        lang("vhd vhdl hs elm", new Lang("--", null, "{-", "-}", "\"", false, false, KEYWORDS));
        lang("asm s nasm", new Lang(";", "//", "/*", "*/", "\"'", true, false, none));
        lang("gcode gco nc ngc lisp el scm clj", new Lang(";", null, null, null, "\"", false, false, none));
        lang("tex bib sty cls erl hrl mat", new Lang("%", null, null, null, "", false, false, none));
        lang("xml html htm xhtml svg xsl xsd plist ui qrc vcxproj csproj kml gpx dae amf x3d urdf sdf launch",
                new Lang(null, null, "<!--", "-->", "\"", false, true, none));
    }

    private final Lang lang;
    private final BitSet startsInBlock = new BitSet();

    private Highlighter(Lang lang) {
        this.lang = lang;
    }

    /** Returns null when the extension has no highlighting. */
    public static Highlighter create(String ext, TextFile file) {
        Lang lang = LANGS.get(ext);
        if (lang == null) return null;
        Highlighter h = new Highlighter(lang);
        if (lang.open != null) {
            boolean in = false;
            for (int i = 0; i < file.rows(); i++) {
                if (in) h.startsInBlock.set(i);
                in = h.scan(file.row(i), in, null);
            }
        }
        return h;
    }

    public void highlight(int row, String s, Sink sink) {
        scan(s, startsInBlock.get(row), sink);
    }

    /** Tokenizes one row; returns whether a block comment is still open at its end. */
    private boolean scan(String s, boolean inBlock, Sink sink) {
        int n = s.length();
        int i = 0;
        boolean first = true;
        while (i < n) {
            if (inBlock) {
                int end = s.indexOf(lang.close, i);
                int stop = end < 0 ? n : end + lang.close.length();
                emit(sink, i, stop, COMMENT);
                if (end < 0) return true;
                inBlock = false;
                i = stop;
                continue;
            }
            char c = s.charAt(i);
            if (c == ' ' || c == '\t') {
                i++;
                continue;
            }
            int start = i;
            if (lang.open != null && s.startsWith(lang.open, i)) {
                int end = s.indexOf(lang.close, i + lang.open.length());
                i = end < 0 ? n : end + lang.close.length();
                emit(sink, start, i, COMMENT);
                if (end < 0) return true;
            } else if (lang.line != null && s.startsWith(lang.line, i) || lang.line2 != null && s.startsWith(lang.line2, i)) {
                emit(sink, i, n, COMMENT);
                return false;
            } else if (first && lang.directives && (c == '#' || c == '.')) {
                i++;
                while (i < n && s.charAt(i) == ' ') i++;
                while (i < n && Character.isLetter(s.charAt(i))) i++;
                emit(sink, start, i, DIRECTIVE);
            } else if (lang.quotes.indexOf(c) >= 0) {
                i++;
                while (i < n && s.charAt(i) != c) i += s.charAt(i) == '\\' ? 2 : 1;
                i = Math.min(n, i + 1);
                emit(sink, start, i, STRING);
            } else if (lang.xml && c == '<') {
                i++;
                while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || "/?!:-_.".indexOf(s.charAt(i)) >= 0)) i++;
                emit(sink, start, i, KEYWORD);
            } else if (!lang.xml && c >= '0' && c <= '9') {
                i++;
                while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '.' || s.charAt(i) == '_')) i++;
                emit(sink, start, i, NUMBER);
            } else if (Character.isLetter(c) || c == '_') {
                i++;
                while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) i++;
                if (sink != null) {
                    String word = s.substring(start, i);
                    if (lang.words.contains(lang.words == SQL ? word.toLowerCase(java.util.Locale.ROOT) : word)) {
                        emit(sink, start, i, KEYWORD);
                    }
                }
            } else {
                i++;
            }
            first = false;
        }
        return inBlock;
    }

    private static void emit(Sink sink, int start, int end, int type) {
        if (sink != null && end > start) sink.span(start, end, type);
    }
}
