package spike.syntax;

import io.github.treesitter.jtreesitter.InputEdit;
import io.github.treesitter.jtreesitter.InputEncoding;
import io.github.treesitter.jtreesitter.Language;
import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;
import io.github.treesitter.jtreesitter.Query;
import io.github.treesitter.jtreesitter.QueryCursor;
import io.github.treesitter.jtreesitter.Tree;
import java.lang.foreign.Arena;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import lotus.api.Highlighter;
import lotus.api.Style;

/**
 * SPIKE (task 5.1), option A: tree-sitter's C library through jtreesitter (FFM), the grammar from a native
 * library built by {@code fetch.sh}, colours from the grammar's {@code highlights.scm} with each capture name
 * mapped to a TextMate scope. Text goes in as UTF-16, so a byte offset is twice a {@code String} index.
 */
final class TreeSitterEngine implements Engine {

    /**
     * Capture names (the nvim-treesitter and Zed vocabulary) to TextMate scopes; the longest dotted prefix
     * wins, so {@code function.method.call} falls back to {@code function.method}, then {@code function}.
     */
    static final Map<String, String> SCOPES = Map.ofEntries(
            Map.entry("keyword", "keyword.control"),
            Map.entry("keyword.operator", "keyword.operator"),
            Map.entry("operator", "keyword.operator"),
            Map.entry("string", "string.quoted"),
            Map.entry("string.special", "string.regexp"),
            Map.entry("string.escape", "constant.character.escape"),
            Map.entry("number", "constant.numeric"),
            Map.entry("constant", "variable.other.constant"),
            Map.entry("constant.builtin", "constant.language"),
            Map.entry("comment", "comment"),
            Map.entry("type", "entity.name.type"),
            Map.entry("type.builtin", "storage.type.primitive"),
            Map.entry("constructor", "entity.name.function"),
            Map.entry("function", "entity.name.function"),
            Map.entry("function.builtin", "support.function"),
            Map.entry("variable", "variable.other.readwrite"),
            Map.entry("variable.builtin", "variable.language"),
            Map.entry("variable.parameter", "variable.parameter"),
            Map.entry("property", "variable.other.property"),
            Map.entry("attribute", "storage.type.annotation"),
            Map.entry("label", "entity.name.label"),
            Map.entry("tag", "entity.name.tag"),
            Map.entry("punctuation.bracket", "punctuation.section"),
            Map.entry("punctuation.delimiter", "punctuation.separator"),
            Map.entry("punctuation.special", "punctuation.definition.template-expression"),
            Map.entry("embedded", "meta.embedded"));

    static String scope(String capture) {
        for (var c = capture; ; c = c.substring(0, c.lastIndexOf('.'))) {
            var s = SCOPES.get(c);
            if (s != null) {
                return s;
            }
            if (c.indexOf('.') < 0) {
                return null;
            }
        }
    }

    private final Path work;
    private Parser parser;
    private Query query;
    private final Map<String, String> scopeOf = new java.util.HashMap<>();
    private Styles styles;
    private Doc doc;
    private Tree tree;
    private int changed;

    TreeSitterEngine(Path work) {
        this.work = work;
    }

    @Override
    public void load(String language) throws Exception {
        var ext = System.getProperty("os.name").startsWith("Mac") ? "dylib" : "so";
        var lib = work.resolve("native/libtree-sitter-" + language + "." + ext);
        var lang = Language.load(SymbolLookup.libraryLookup(lib, Arena.global()), "tree_sitter_" + language);
        parser = new Parser(lang);
        query = new Query(lang, Files.readString(work.resolve("grammars/" + language + ".scm")));
        for (var name : query.getCaptureNames()) {
            var s = scope(name);
            if (s != null) {
                scopeOf.put(name, s);
            }
        }
        styles = new Styles(language.equals("java") ? "source.java" : "source.ts");
    }

    @Override
    public void open(Doc d) {
        doc = d;
        if (tree != null) {
            tree.close();
        }
        tree = parser.parse(d.text(), InputEncoding.UTF_16LE).orElseThrow();
    }

    @Override
    public void edit(Doc before, Doc after, int offset, int removed, String inserted) {
        int line = before.lineOf(offset);
        var start = new Point(line, 2 * (offset - before.start(line)));
        int oldEnd = offset + removed;
        int oldLine = before.lineOf(oldEnd);
        int newEnd = offset + inserted.length();
        int newLine = after.lineOf(newEnd);
        tree.edit(new InputEdit(2 * offset, 2 * oldEnd, 2 * newEnd, start,
                new Point(oldLine, 2 * (oldEnd - before.start(oldLine))),
                new Point(newLine, 2 * (newEnd - after.start(newLine)))));
        var next = parser.parse(after.text(), InputEncoding.UTF_16LE, tree).orElseThrow();
        changed = tree.getChangedRanges(next).size();
        tree.close();
        tree = next;
        doc = after;
    }

    private record Capture(int start, int end, int pattern, String scope) {
    }

    /** Paints captures into one scope per character: inner nodes over outer ones, a later pattern over an earlier one. */
    private String[] paint(int first, int last) {
        int from = doc.start(first);
        int to = doc.end(last);
        var found = new ArrayList<Capture>();
        try (var cursor = new QueryCursor(query)) {
            cursor.setByteRange(2 * from, 2 * to);
            cursor.findCaptures(tree.getRootNode()).forEach(e -> {
                var match = e.getValue();
                var capture = match.captures().get(e.getKey());
                var scope = scopeOf.get(capture.name());
                if (scope != null) {
                    var node = capture.node();
                    found.add(new Capture(node.getStartByte() / 2, node.getEndByte() / 2, match.patternIndex(), scope));
                }
            });
        }
        found.sort((a, b) -> a.end - a.start != b.end - b.start
                ? Integer.compare(b.end - b.start, a.end - a.start)
                : Integer.compare(a.pattern, b.pattern));
        var at = new String[to - from];
        for (var c : found) {
            Arrays.fill(at, Math.max(0, c.start - from), Math.min(at.length, c.end - from), c.scope);
        }
        return at;
    }

    @Override
    public List<Highlighter.Line> rows(int first, int last) {
        var at = paint(first, last);
        int from = doc.start(first);
        var out = new ArrayList<Highlighter.Line>(last - first + 1);
        for (int l = first; l <= last; l++) {
            var tokens = new ArrayList<Highlighter.Token>();
            int s = doc.start(l) - from;
            int e = doc.end(l) - from;
            for (int i = s; i < e; ) {
                int j = i + 1;
                while (j < e && at[j] == at[i]) {
                    j++;
                }
                if (at[i] != null) {
                    Style st = styles.of(at[i]);
                    if (!st.equals(Style.empty())) {
                        tokens.add(new Highlighter.Token(i - s, j - s, st));
                    }
                }
                i = j;
            }
            out.add(new Highlighter.Line(tokens, 0));
        }
        return out;
    }

    @Override
    public List<String> debug(int first, int last) {
        var at = paint(first, last);
        int from = doc.start(first);
        var out = new ArrayList<String>();
        for (int l = first; l <= last; l++) {
            var sb = new StringBuilder();
            int s = doc.start(l) - from;
            int e = doc.end(l) - from;
            for (int i = s; i < e; ) {
                int j = i + 1;
                while (j < e && at[j] == at[i]) {
                    j++;
                }
                if (at[i] != null) {
                    sb.append('[').append(doc.text(), from + i, from + j).append("|").append(at[i]).append("] ");
                }
                i = j;
            }
            out.add(sb.toString());
        }
        return out;
    }

    @Override
    public String note() {
        return "errors=" + tree.getRootNode().hasError() + " changedRangesLastEdit=" + changed;
    }
}
