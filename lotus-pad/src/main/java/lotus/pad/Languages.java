package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lotus.api.FontWeight;
import lotus.api.Highlighter;
import lotus.api.Style;
import lotus.kit.Theme;

/**
 * Lotuspad's syntax colours: a few small lexers, line by line, coloured with theme tokens only (keywords in
 * {@code info}, strings in {@code success}, numbers in {@code warning}, comments muted). Pure; each
 * highlighter is made once per language and theme, so editors can remember its work.
 */
final class Languages {

    private Languages() {
    }

    /** Colours for each kind of token, from the theme. */
    record Palette(Style keyword, Style string, Style number, Style comment, Style type, Style annotation,
                   Style heading, Style tag) {
        static Palette of(Theme t) {
            return new Palette(Style.empty().color(t.info()).fontWeight(FontWeight.MEDIUM), Style.empty().color(t.success()),
                    Style.empty().color(t.warning()), Style.empty().color(t.mutedForeground()),
                    Style.empty().color(t.foreground()).fontWeight(FontWeight.MEDIUM), Style.empty().color(t.warning()),
                    Style.empty().color(t.foreground()).fontWeight(FontWeight.BOLD), Style.empty().color(t.info()));
        }
    }

    private static final Map<String, Set<String>> KEYWORDS = Map.of(
            "java", words("abstract assert boolean break byte case catch char class const continue default do double "
                    + "else enum extends final finally float for goto if implements import instanceof int interface "
                    + "long native new package private protected public return short static strictfp super switch "
                    + "synchronized this throw throws transient try void volatile while var record sealed permits "
                    + "yield non-sealed true false null"),
            "js", words("break case catch class const continue debugger default delete do else export extends false "
                    + "finally for function if import in instanceof let new null return super switch this throw true "
                    + "try typeof var void while with yield async await of static get set type interface enum "
                    + "implements private public protected readonly as from undefined"),
            "c", words("auto break case char const continue default do double else enum extern float for goto if "
                    + "inline int long register return short signed sizeof static struct switch typedef union "
                    + "unsigned void volatile while class namespace template typename public private protected "
                    + "virtual override new delete true false nullptr using bool"),
            "rust", words("as async await break const continue crate dyn else enum extern false fn for if impl in let "
                    + "loop match mod move mut pub ref return self Self static struct super trait true type unsafe use "
                    + "where while"),
            "go", words("break case chan const continue default defer else fallthrough for func go goto if import "
                    + "interface map package range return select struct switch type var true false nil"),
            "swift", words("class deinit enum extension func import init let protocol struct subscript typealias var "
                    + "break case continue default defer do else fallthrough for guard if in repeat return switch "
                    + "where while as catch false is nil self Self super throw throws true try public private "
                    + "internal fileprivate static override mutating"),
            "kotlin", words("as break class continue do else false for fun if in interface is null object package "
                    + "return super this throw true try typealias val var when while by catch constructor "
                    + "data enum finally get import init open override private protected public sealed set "
                    + "companion lateinit suspend"),
            "python", words("False None True and as assert async await break class continue def del elif else except "
                    + "finally for from global if import in is lambda nonlocal not or pass raise return try while "
                    + "with yield self match case"),
            "shell", words("if then else elif fi case esac for while until do done in function return export local "
                    + "readonly echo exit set unset"),
            "css", words("important inherit initial unset auto none"));

    private static Set<String> words(String all) {
        return Set.of(all.split(" "));
    }

    /** The language of a file name, as the status bar names it and the lexer to use. */
    record Language(String name, String lexer, String keywords) {
    }

    static Language of(String fileName) {
        var name = fileName.toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        var ext = dot < 0 ? "" : name.substring(dot + 1);
        return switch (ext) {
            case "java" -> new Language("Java", "c", "java");
            case "kt", "kts" -> new Language("Kotlin", "c", "kotlin");
            case "scala" -> new Language("Scala", "c", "java");
            case "js", "mjs", "cjs", "jsx" -> new Language("JavaScript", "c", "js");
            case "ts", "tsx" -> new Language("TypeScript", "c", "js");
            case "c", "h" -> new Language("C", "c", "c");
            case "cpp", "cc", "hpp", "cxx" -> new Language("C++", "c", "c");
            case "rs" -> new Language("Rust", "c", "rust");
            case "go" -> new Language("Go", "c", "go");
            case "swift" -> new Language("Swift", "c", "swift");
            case "css", "scss" -> new Language("CSS", "c", "css");
            case "py" -> new Language("Python", "hash", "python");
            case "sh", "bash", "zsh" -> new Language("Shell", "hash", "shell");
            case "yml", "yaml" -> new Language("YAML", "hash", "");
            case "toml", "properties", "ini", "conf" -> new Language(ext.equals("toml") ? "TOML" : "Config", "hash", "");
            case "json" -> new Language("JSON", "json", "");
            case "md", "markdown" -> new Language("Markdown", "md", "");
            case "xml", "html", "htm", "svg", "xhtml" -> new Language(ext.equals("xml") ? "XML" : "HTML", "xml", "");
            case "txt", "" -> new Language("Plain Text", "none", "");
            default -> new Language(ext.toUpperCase(Locale.ROOT), "none", "");
        };
    }

    private static final Map<List<Object>, Highlighter> MADE = new ConcurrentHashMap<>();

    /** The highlighter for {@code language} in {@code theme}: the same instance every time. */
    static Highlighter highlighter(Language language, Theme theme) {
        return MADE.computeIfAbsent(List.of(language, theme), k -> {
            var p = Palette.of(theme);
            var keywords = KEYWORDS.getOrDefault(language.keywords(), Set.of());
            return switch (language.lexer()) {
                case "c" -> clike(keywords, p, language.keywords().equals("java"));
                case "hash" -> hash(keywords, p);
                case "json" -> json(p);
                case "md" -> markdown(p);
                case "xml" -> xml(p);
                default -> Highlighter.NONE;
            };
        });
    }

    // ---- lexers ----------------------------------------------------------------------------------

    static final int BLOCK_COMMENT = 1;
    static final int TEXT_BLOCK = 2;

    /** C family: // and block comments, strings and chars, numbers, keywords, Capitalised types, @annotations. */
    static Highlighter clike(Set<String> keywords, Palette p, boolean textBlocks) {
        return (line, state) -> {
            var out = new ArrayList<Highlighter.Token>();
            int i = 0;
            int n = line.length();
            if (state == BLOCK_COMMENT || state == TEXT_BLOCK) {
                var close = state == BLOCK_COMMENT ? "*/" : "\"\"\"";
                int end = line.indexOf(close);
                if (end < 0) {
                    out.add(new Highlighter.Token(0, n, state == BLOCK_COMMENT ? p.comment() : p.string()));
                    return new Highlighter.Line(out, state);
                }
                i = end + close.length();
                out.add(new Highlighter.Token(0, i, state == BLOCK_COMMENT ? p.comment() : p.string()));
            }
            while (i < n) {
                char c = line.charAt(i);
                if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') {
                    out.add(new Highlighter.Token(i, n, p.comment()));
                    return new Highlighter.Line(out, 0);
                }
                if (c == '/' && i + 1 < n && line.charAt(i + 1) == '*') {
                    int end = line.indexOf("*/", i + 2);
                    if (end < 0) {
                        out.add(new Highlighter.Token(i, n, p.comment()));
                        return new Highlighter.Line(out, BLOCK_COMMENT);
                    }
                    out.add(new Highlighter.Token(i, end + 2, p.comment()));
                    i = end + 2;
                } else if (textBlocks && line.startsWith("\"\"\"", i)) {
                    int end = line.indexOf("\"\"\"", i + 3);
                    if (end < 0) {
                        out.add(new Highlighter.Token(i, n, p.string()));
                        return new Highlighter.Line(out, TEXT_BLOCK);
                    }
                    out.add(new Highlighter.Token(i, end + 3, p.string()));
                    i = end + 3;
                } else if (c == '"' || c == '\'' || c == '`') {
                    int end = quoted(line, i, c);
                    out.add(new Highlighter.Token(i, end, p.string()));
                    i = end;
                } else if (Character.isDigit(c)) {
                    int end = number(line, i);
                    out.add(new Highlighter.Token(i, end, p.number()));
                    i = end;
                } else if (c == '@' && i + 1 < n && Character.isJavaIdentifierStart(line.charAt(i + 1))) {
                    int end = word(line, i + 1);
                    out.add(new Highlighter.Token(i, end, p.annotation()));
                    i = end;
                } else if (Character.isJavaIdentifierStart(c)) {
                    int end = word(line, i);
                    var w = line.substring(i, end);
                    if (keywords.contains(w)) {
                        out.add(new Highlighter.Token(i, end, p.keyword()));
                    } else if (Character.isUpperCase(c) && w.length() > 1 && !w.equals(w.toUpperCase(Locale.ROOT))) {
                        out.add(new Highlighter.Token(i, end, p.type()));
                    }
                    i = end;
                } else {
                    i++;
                }
            }
            return new Highlighter.Line(out, 0);
        };
    }

    /** Python, shell, YAML, TOML: # comments, strings, numbers, keywords; YAML and TOML keys as types. */
    static Highlighter hash(Set<String> keywords, Palette p) {
        return (line, state) -> {
            var out = new ArrayList<Highlighter.Token>();
            int n = line.length();
            int i = 0;
            if (keywords.isEmpty()) { // a key before ':' or '=' at the start of the line
                int lead = 0;
                while (lead < n && (line.charAt(lead) == ' ' || line.charAt(lead) == '-')) {
                    lead++;
                }
                int sep = lead;
                while (sep < n && (Character.isLetterOrDigit(line.charAt(sep)) || "_-.".indexOf(line.charAt(sep)) >= 0)) {
                    sep++;
                }
                if (sep > lead && sep < n && (line.charAt(sep) == ':' || line.charAt(sep) == '=' || line.charAt(sep) == ' ')) {
                    int after = sep;
                    while (after < n && line.charAt(after) == ' ') {
                        after++;
                    }
                    if (after < n && (line.charAt(after) == ':' || line.charAt(after) == '=')) {
                        out.add(new Highlighter.Token(lead, sep, p.type()));
                        i = after;
                    }
                }
                if (line.stripLeading().startsWith("[")) { // a TOML or INI section
                    out.add(new Highlighter.Token(0, n, p.heading()));
                    return new Highlighter.Line(out, 0);
                }
            }
            while (i < n) {
                char c = line.charAt(i);
                if (c == '#') {
                    out.add(new Highlighter.Token(i, n, p.comment()));
                    break;
                } else if (c == '"' || c == '\'') {
                    int end = quoted(line, i, c);
                    out.add(new Highlighter.Token(i, end, p.string()));
                    i = end;
                } else if (Character.isDigit(c) && (i == 0 || !Character.isLetter(line.charAt(i - 1)))) {
                    int end = number(line, i);
                    out.add(new Highlighter.Token(i, end, p.number()));
                    i = end;
                } else if (Character.isLetter(c) || c == '_') {
                    int end = word(line, i);
                    if (keywords.contains(line.substring(i, end))) {
                        out.add(new Highlighter.Token(i, end, p.keyword()));
                    }
                    i = end;
                } else {
                    i++;
                }
            }
            return new Highlighter.Line(out, 0);
        };
    }

    /** JSON: keys as types, other strings, numbers and literals. */
    static Highlighter json(Palette p) {
        return (line, state) -> {
            var out = new ArrayList<Highlighter.Token>();
            int n = line.length();
            int i = 0;
            while (i < n) {
                char c = line.charAt(i);
                if (c == '"') {
                    int end = quoted(line, i, c);
                    int after = end;
                    while (after < n && line.charAt(after) == ' ') {
                        after++;
                    }
                    out.add(new Highlighter.Token(i, end, after < n && line.charAt(after) == ':' ? p.type() : p.string()));
                    i = end;
                } else if (Character.isDigit(c) || (c == '-' && i + 1 < n && Character.isDigit(line.charAt(i + 1)))) {
                    int end = number(line, i + (c == '-' ? 1 : 0));
                    out.add(new Highlighter.Token(i, end, p.number()));
                    i = end;
                } else if (Character.isLetter(c)) {
                    int end = word(line, i);
                    if (Set.of("true", "false", "null").contains(line.substring(i, end))) {
                        out.add(new Highlighter.Token(i, end, p.keyword()));
                    }
                    i = end;
                } else {
                    i++;
                }
            }
            return new Highlighter.Line(out, 0);
        };
    }

    static final int FENCE = 3;

    /** Markdown: headings, fenced code, `code`, list markers and links. */
    static Highlighter markdown(Palette p) {
        return (line, state) -> {
            var out = new ArrayList<Highlighter.Token>();
            int n = line.length();
            var trimmed = line.stripLeading();
            if (trimmed.startsWith("```")) {
                out.add(new Highlighter.Token(0, n, p.comment()));
                return new Highlighter.Line(out, state == FENCE ? 0 : FENCE);
            }
            if (state == FENCE) {
                out.add(new Highlighter.Token(0, n, p.string()));
                return new Highlighter.Line(out, FENCE);
            }
            if (trimmed.startsWith("#")) {
                out.add(new Highlighter.Token(0, n, p.heading()));
                return new Highlighter.Line(out, 0);
            }
            int lead = n - trimmed.length();
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("> ")) {
                out.add(new Highlighter.Token(lead, lead + 1, p.keyword()));
            }
            for (int i = 0; i < n; i++) {
                char c = line.charAt(i);
                if (c == '`') {
                    int end = line.indexOf('`', i + 1);
                    end = end < 0 ? n : end + 1;
                    out.add(new Highlighter.Token(i, end, p.string()));
                    i = end - 1;
                } else if (c == '[') {
                    int close = line.indexOf("](", i);
                    int end = close < 0 ? -1 : line.indexOf(')', close);
                    if (end > 0) {
                        out.add(new Highlighter.Token(i, end + 1, p.tag()));
                        i = end;
                    }
                }
            }
            return new Highlighter.Line(sorted(out), 0);
        };
    }

    static final int XML_COMMENT = 4;

    /** XML and HTML: tags, attribute names and values, comments across lines. */
    static Highlighter xml(Palette p) {
        return (line, state) -> {
            var out = new ArrayList<Highlighter.Token>();
            int n = line.length();
            int i = 0;
            if (state == XML_COMMENT) {
                int end = line.indexOf("-->");
                if (end < 0) {
                    out.add(new Highlighter.Token(0, n, p.comment()));
                    return new Highlighter.Line(out, XML_COMMENT);
                }
                out.add(new Highlighter.Token(0, end + 3, p.comment()));
                i = end + 3;
            }
            while (i < n) {
                if (line.startsWith("<!--", i)) {
                    int end = line.indexOf("-->", i + 4);
                    if (end < 0) {
                        out.add(new Highlighter.Token(i, n, p.comment()));
                        return new Highlighter.Line(out, XML_COMMENT);
                    }
                    out.add(new Highlighter.Token(i, end + 3, p.comment()));
                    i = end + 3;
                } else if (line.charAt(i) == '<') {
                    int j = i + 1;
                    while (j < n && (line.charAt(j) == '/' || line.charAt(j) == '?' || line.charAt(j) == '!')) {
                        j++;
                    }
                    int end = j;
                    while (end < n && (Character.isLetterOrDigit(line.charAt(end)) || ":-_.".indexOf(line.charAt(end)) >= 0)) {
                        end++;
                    }
                    out.add(new Highlighter.Token(i, end, p.tag()));
                    i = end;
                    while (i < n && line.charAt(i) != '>') { // attributes
                        char c = line.charAt(i);
                        if (c == '"' || c == '\'') {
                            int q = quoted(line, i, c);
                            out.add(new Highlighter.Token(i, q, p.string()));
                            i = q;
                        } else if (Character.isLetter(c)) {
                            int w = i;
                            while (w < n && (Character.isLetterOrDigit(line.charAt(w)) || ":-_".indexOf(line.charAt(w)) >= 0)) {
                                w++;
                            }
                            out.add(new Highlighter.Token(i, w, p.annotation()));
                            i = w;
                        } else {
                            i++;
                        }
                    }
                    if (i < n) {
                        out.add(new Highlighter.Token(i, i + 1, p.tag()));
                        i++;
                    }
                } else {
                    i++;
                }
            }
            return new Highlighter.Line(out, 0);
        };
    }

    // ---- scanning --------------------------------------------------------------------------------

    /** The index after a quoted string starting at {@code i} (or the line's end), honouring backslashes. */
    private static int quoted(String line, int i, char quote) {
        int j = i + 1;
        while (j < line.length()) {
            char c = line.charAt(j);
            if (c == '\\') {
                j += 2;
                continue;
            }
            if (c == quote) {
                return j + 1;
            }
            j++;
        }
        return line.length();
    }

    private static int number(String line, int i) {
        int j = i;
        while (j < line.length() && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '.'
                || line.charAt(j) == '_')) {
            j++;
        }
        return j;
    }

    private static int word(String line, int i) {
        int j = i;
        while (j < line.length() && (Character.isJavaIdentifierPart(line.charAt(j)) || line.charAt(j) == '-'
                && j + 1 < line.length() && line.startsWith("sealed", j + 1))) {
            j++;
        }
        return j;
    }

    private static List<Highlighter.Token> sorted(List<Highlighter.Token> tokens) {
        var out = new ArrayList<>(tokens);
        out.sort(java.util.Comparator.comparingInt(Highlighter.Token::start));
        var clean = new ArrayList<Highlighter.Token>();
        int at = 0;
        for (var t : out) {
            if (t.start() >= at) {
                clean.add(t);
                at = t.end();
            }
        }
        return clean;
    }
}
