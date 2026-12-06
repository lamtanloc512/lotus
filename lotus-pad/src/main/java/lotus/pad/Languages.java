package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lotus.api.Highlighter;
import lotus.api.Style;
import lotus.api.Syntax;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;

/**
 * Lotuspad's syntax colours: a few small lexers, line by line, that name what they find with TextMate scopes
 * ({@code keyword.control}, {@code string.quoted}, {@code comment.line}...) and colour it as a
 * {@link SyntaxTheme} says: the Auvyx one made from the theme's tokens, or an imported TextMate or VS Code
 * theme. Pure; each highlighter is made once per language and syntax theme, so editors can remember its work.
 */
final class Languages {

    private Languages() {
    }

    /** The TextMate scope each kind of token is named with, as TextMate and VS Code grammars name it. */
    enum Kind {
        KEYWORD("keyword.control"), STRING("string.quoted"), NUMBER("constant.numeric"),
        CONSTANT("constant.language"), COMMENT("comment.line"), BLOCK_COMMENT("comment.block"),
        TYPE("entity.name.type"), ANNOTATION("storage.type.annotation"), HEADING("markup.heading"),
        TAG("entity.name.tag"), ATTRIBUTE("entity.other.attribute-name"), KEY("support.type.property-name"),
        LINK("markup.underline.link"), RAW("markup.inline.raw"), LIST("punctuation.definition.list"),
        INSERTED("markup.inserted"), DELETED("markup.deleted");

        final String scope;

        Kind(String scope) {
            this.scope = scope;
        }
    }

    /** How each kind of token looks in a language, from a syntax theme. */
    record Palette(Map<Kind, Style> styles) {
        static Palette of(SyntaxTheme syntax, String root) {
            var styles = new java.util.EnumMap<Kind, Style>(Kind.class);
            for (var k : Kind.values()) {
                styles.put(k, syntax.style(root, k.scope + "." + root.substring(root.lastIndexOf('.') + 1)));
            }
            return new Palette(Map.copyOf(styles));
        }

        static Palette of(Theme t) {
            return of(SyntaxTheme.of(t), "source");
        }

        Style get(Kind k) {
            return styles.get(k);
        }

        Style keyword() {
            return get(Kind.KEYWORD);
        }

        Style string() {
            return get(Kind.STRING);
        }

        Style number() {
            return get(Kind.NUMBER);
        }

        Style comment() {
            return get(Kind.COMMENT);
        }

        Style type() {
            return get(Kind.TYPE);
        }

        Style annotation() {
            return get(Kind.ANNOTATION);
        }

        Style heading() {
            return get(Kind.HEADING);
        }

        Style tag() {
            return get(Kind.TAG);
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

    /** Scala's: its own words, not Java's. */
    private static final Set<String> SCALA = words("abstract case catch class def do else enum export extends false final "
            + "finally for forSome given if implicit import lazy match new null object override package private protected "
            + "return sealed super then this throw trait true try type val var while with yield using");

    private static Set<String> words(String all) {
        return Set.of(all.split(" "));
    }

    /** The language of a file name, as the status bar names it and the lexer to use. */
    record Language(String name, String lexer, String keywords) {

        /** Its TextMate root scope, as grammars name it: {@code source.java}, {@code text.html.markdown}... */
        String scope() {
            return switch (name) {
                case "C++" -> "source.cpp";
                case "Shell" -> "source.shell";
                case "Config" -> "source.ini";
                case "Markdown" -> "text.html.markdown";
                case "XML" -> "text.xml";
                case "HTML" -> "text.html.basic";
                case "Plain Text" -> "text.plain";
                default -> LanguageCatalog.scope(name).orElse("source." + name.toLowerCase(Locale.ROOT)
                        .replace("javascript", "js").replace("typescript", "ts").replace(" ", ""));
            };
        }

        /**
         * The pairs it closes as typed: round, square and curly brackets, and the quotes it writes strings with
         * (a Rust apostrophe is a lifetime as often as a character, so Rust has only double quotes); a catalog
         * language closes its family's quotes ({@link LanguageCatalog.Lex}). Languages Lotuspad knows nothing about
         * close nothing.
         */
        Syntax syntax() {
            return syntax(true);
        }

        /** {@link #syntax()} closing pairs as typed or not: one value per language and setting, made once. */
        Syntax syntax(boolean autoClose) {
            return SYNTAXES.computeIfAbsent(name + (autoClose ? "" : "/off"), _ -> pairs().autoClose(autoClose));
        }

        private Syntax pairs() {
            var pairs = switch (name) {
                case "Java", "Scala", "C", "C++", "Python", "YAML", "TOML", "Config" -> Syntax.of(BRACKETS, "\"'");
                case "Kotlin", "JavaScript", "TypeScript", "Go", "Shell" -> Syntax.of(BRACKETS, "\"'`");
                case "Rust", "Swift" -> Syntax.of(BRACKETS, "\"");
                case "CSS", "HTML", "XML" -> Syntax.of(BRACKETS, "\"'");
                case "JSON" -> Syntax.of("[]{}", "\"");
                case "Markdown" -> Syntax.of("()[]", "`");
                default -> lexer.equals("c") ? Syntax.of(BRACKETS, "\"'")
                        : family().map(f -> Syntax.of(BRACKETS, f.quotes())).orElse(Syntax.NONE);
            };
            return pairs.comment(comment());
        }

        /**
         * How it comments lines out: {@code //} for the C family and its kin, {@code #} for Python, shell and the
         * configuration formats, a block pair for CSS, Markdown, XML and HTML, none for JSON and plain text; a
         * catalog language as its family writes a line comment, else a block one.
         */
        Syntax.Comment comment() {
            return switch (name) {
                case "Java", "Kotlin", "Scala", "JavaScript", "TypeScript", "C", "C++", "Rust", "Go", "Swift" ->
                        new Syntax.Comment.Line("//");
                case "Python", "Shell", "YAML", "TOML", "Config" -> new Syntax.Comment.Line("#");
                case "CSS" -> new Syntax.Comment.Block("/*", "*/");
                case "HTML", "XML", "Markdown" -> new Syntax.Comment.Block("<!--", "-->");
                default -> lexer.equals("c") ? new Syntax.Comment.Line("//") : lexer.equals("hash")
                        ? new Syntax.Comment.Line("#") : family().map(Languages::comment).orElse(Syntax.Comment.NONE);
            };
        }

        /** How its family writes comments and strings, when the generic lexer reads it. */
        java.util.Optional<LanguageCatalog.Lex> family() {
            return java.util.Optional.ofNullable(LanguageCatalog.FAMILIES.get(lexer));
        }

        /** What opens a block at the end of a line: a colon too in Python and YAML. */
        String opens() {
            return name.equals("Python") || name.equals("YAML") ? "{([:" : "{([";
        }
    }

    private static final String BRACKETS = "()[]{}";

    private static Syntax.Comment comment(LanguageCatalog.Lex lex) {
        return !lex.lines().isEmpty() ? new Syntax.Comment.Line(lex.lines().getFirst())
                : lex.open().isEmpty() ? Syntax.Comment.NONE : new Syntax.Comment.Block(lex.open(), lex.close());
    }

    private static final Map<String, Syntax> SYNTAXES = new ConcurrentHashMap<>();

    /** The language a fenced code block's info word names: {@code java}, {@code ts}, {@code python}, {@code bash}... */
    static Language ofFence(String word) {
        var w = word.strip().toLowerCase(Locale.ROOT);
        var ext = switch (w) {
            case "javascript", "node" -> "js";
            case "typescript" -> "ts";
            case "python", "python3", "py3" -> "py";
            case "bash", "shell", "console", "shellsession", "zsh", "sh", "terminal" -> "sh";
            case "rust" -> "rs";
            case "kotlin" -> "kt";
            case "c++" -> "cpp";
            case "golang" -> "go";
            case "markdown" -> "md";
            case "yaml" -> "yml";
            case "jsonc", "json5" -> "json";
            default -> w;
        };
        return LanguageCatalog.fence(w).map(Languages::of).orElseGet(() -> of("code." + ext));
    }

    /**
     * The language of a file name, or of a path's last name: by the whole name first ({@code Dockerfile},
     * {@code .gitignore}, {@code CMakeLists.txt}), then by the extension; one Lotuspad does not know is named by its
     * extension and coloured by nothing.
     */
    static Language of(String fileName) {
        var base = fileName.substring(Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\')) + 1);
        var name = base.toLowerCase(Locale.ROOT);
        var known = LanguageCatalog.of(name);
        int dot = name.lastIndexOf('.');
        var ext = dot < 0 ? "" : name.substring(dot + 1);
        if (known.isPresent()) {
            return known.get();
        }
        return switch (ext) {
            case "java", "jsh" -> new Language("Java", "c", "java");
            case "kt", "kts" -> new Language("Kotlin", "c", "kotlin");
            case "scala", "sc", "sbt", "mill" -> new Language("Scala", "c", "scala");
            case "js", "mjs", "cjs", "jsx", "es6" -> new Language("JavaScript", "c", "js");
            case "ts", "tsx", "mts", "cts" -> new Language("TypeScript", "c", "js");
            case "c", "h" -> new Language("C", "c", "c");
            case "cpp", "cc", "hpp", "cxx", "hh", "hxx", "h++", "c++", "ipp", "tpp", "inl", "ino" ->
                    new Language("C++", "c", "c");
            case "rs" -> new Language("Rust", "c", "rust");
            case "go" -> new Language("Go", "c", "go");
            case "swift" -> new Language("Swift", "c", "swift");
            case "css", "scss", "sass", "less", "styl", "pcss", "postcss" -> new Language("CSS", "c", "css");
            case "py", "pyi", "pyw", "pyx", "pxd", "bzl", "star", "wsgi", "ipy", "gyp" ->
                    new Language("Python", "hash", "python");
            case "sh", "bash", "zsh", "fish", "ksh", "csh", "tcsh", "command", "bats" ->
                    new Language("Shell", "hash", "shell");
            case "yml", "yaml", "cff" -> new Language("YAML", "hash", "");
            case "toml", "properties", "ini", "conf", "cfg", "cnf", "env", "desktop", "service", "timer", "socket",
                 "mount", "inf", "editorconfig", "gitconfig", "npmrc" ->
                    new Language(ext.equals("toml") ? "TOML" : "Config", "hash", "");
            case "json", "jsonc", "json5", "jsonl", "ndjson", "geojson", "webmanifest", "har", "ipynb",
                 "code-workspace", "babelrc", "eslintrc", "prettierrc" -> new Language("JSON", "json", "");
            case "md", "markdown", "mdx", "mkd", "mdown", "markdn", "mdwn", "rmd", "qmd" ->
                    new Language("Markdown", "md", "");
            case "xml", "xsd", "xsl", "xslt", "plist", "csproj", "fsproj", "vbproj", "props", "targets", "resx",
                 "xaml", "fxml", "wsdl", "iml", "storyboard", "xib", "rss", "atom", "kml", "gpx", "nuspec", "pom" ->
                    new Language("XML", "xml", "");
            case "html", "htm", "svg", "xhtml", "vue", "svelte", "astro", "jsp", "asp", "aspx", "cshtml", "razor",
                 "erb", "hbs", "handlebars", "mustache", "njk", "twig", "liquid", "ejs", "jinja", "j2", "tmpl",
                 "gohtml" -> new Language("HTML", "xml", "");
            case "txt", "text", "" -> new Language("Plain Text", "none", "");
            default -> new Language(ext.toUpperCase(Locale.ROOT), "none", "");
        };
    }

    private static final Map<List<Object>, Highlighter> MADE = new ConcurrentHashMap<>();

    /** The highlighter for {@code language} in {@code theme}'s own syntax colours. */
    static Highlighter highlighter(Language language, Theme theme) {
        return highlighter(language, SyntaxTheme.of(theme));
    }

    /** The highlighter for {@code language} in {@code syntax}: the same instance every time. */
    static Highlighter highlighter(Language language, SyntaxTheme syntax) {
        return MADE.computeIfAbsent(List.of(language, syntax), k -> lexer(language, Palette.of(syntax, language.scope())));
    }

    private static Highlighter lexer(Language language, Palette p) {
        var keywords = language.keywords().equals("scala") ? SCALA : KEYWORDS.getOrDefault(language.keywords(),
                LanguageCatalog.KEYWORDS.getOrDefault(language.keywords(), Set.of()));
        return switch (language.lexer()) {
            case "c" -> clike(keywords, p, Set.of("java", "scala", "kotlin", "groovy", "dart", "cs")
                    .contains(language.keywords()));
            case "hash" -> hash(keywords, p);
            case "json" -> json(p);
            case "md" -> markdown(p);
            case "xml" -> xml(p);
            case "diff" -> diff(p);
            default -> language.family().map(f -> family(f, keywords, p)).orElse(Highlighter.NONE);
        };
    }

    /** What the lexer names, not how it looks: each kind of token has a colour of its own, its ordinal in red. */
    private static final Palette KINDS = new Palette(java.util.Arrays.stream(Kind.values()).collect(
            java.util.stream.Collectors.toUnmodifiableMap(k -> k,
                    k -> Style.empty().color(lotus.api.Color.rgb(k.ordinal() + 1, 0, 0)))));

    /** The kinds of token the language's lexer finds are not names: words, strings, numbers, comments, markup. */
    private static final Set<Kind> NAMES = java.util.EnumSet.of(Kind.TYPE, Kind.ANNOTATION, Kind.TAG, Kind.ATTRIBUTE);

    /**
     * Whether the character at {@code index} of {@code text} is part of a name that something can be defined as: a
     * variable, a function, a type, an annotation, a tag. It is not when the lexer of {@code language} takes it for a
     * keyword, a literal (a number, {@code true}, {@code null}), a string, a comment or any other markup. This reads
     * the lexer's kinds, not its colours, so a theme that colours keywords as names does not change it.
     */
    static boolean names(Language language, CharSequence text, int index) {
        if (index < 0 || index >= text.length()) {
            return false;
        }
        var kinds = MADE.computeIfAbsent(List.of(language, "kinds"), k -> lexer(language, KINDS));
        int lineStart = 0;
        int state = Highlighter.START;
        while (true) {
            int lineEnd = lineStart;
            while (lineEnd < text.length() && text.charAt(lineEnd) != '\n') {
                lineEnd++;
            }
            var line = kinds.line(text.subSequence(lineStart, lineEnd).toString(), state);
            if (index <= lineEnd) {
                for (var t : line.tokens()) {
                    if (t.start() + lineStart <= index && index < t.end() + lineStart) {
                        int ordinal = t.style().color().map(lotus.api.Color::red).orElse(0) - 1;
                        return ordinal >= 0 && NAMES.contains(Kind.values()[ordinal]);
                    }
                }
                return true; // between tokens: a plain name, which the lexers leave alone
            }
            state = line.end();
            lineStart = lineEnd + 1;
        }
    }

    // ---- lexers ----------------------------------------------------------------------------------

    static final int BLOCK_COMMENT = 1;

    /** Words that are values, not keywords: {@code constant.language}. */
    private static final Set<String> CONSTANTS = Set.of("true", "false", "null", "nil", "nullptr", "undefined",
            "None", "True", "False");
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
                    out.add(new Highlighter.Token(0, n, state == BLOCK_COMMENT ? p.get(Kind.BLOCK_COMMENT) : p.string()));
                    return new Highlighter.Line(out, state);
                }
                i = end + close.length();
                out.add(new Highlighter.Token(0, i, state == BLOCK_COMMENT ? p.get(Kind.BLOCK_COMMENT) : p.string()));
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
                        out.add(new Highlighter.Token(i, n, p.get(Kind.BLOCK_COMMENT)));
                        return new Highlighter.Line(out, BLOCK_COMMENT);
                    }
                    out.add(new Highlighter.Token(i, end + 2, p.get(Kind.BLOCK_COMMENT)));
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
                    if (CONSTANTS.contains(w)) {
                        out.add(new Highlighter.Token(i, end, p.get(Kind.CONSTANT)));
                    } else if (keywords.contains(w)) {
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
                        out.add(new Highlighter.Token(lead, sep, p.get(Kind.KEY)));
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
                    var w = line.substring(i, end);
                    if (CONSTANTS.contains(w) && !keywords.isEmpty()) {
                        out.add(new Highlighter.Token(i, end, p.get(Kind.CONSTANT)));
                    } else if (keywords.contains(w)) {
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
                    out.add(new Highlighter.Token(i, end, after < n && line.charAt(after) == ':' ? p.get(Kind.KEY) : p.string()));
                    i = end;
                } else if (Character.isDigit(c) || (c == '-' && i + 1 < n && Character.isDigit(line.charAt(i + 1)))) {
                    int end = number(line, i + (c == '-' ? 1 : 0));
                    out.add(new Highlighter.Token(i, end, p.number()));
                    i = end;
                } else if (Character.isLetter(c)) {
                    int end = word(line, i);
                    if (Set.of("true", "false", "null").contains(line.substring(i, end))) {
                        out.add(new Highlighter.Token(i, end, p.get(Kind.CONSTANT)));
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
                out.add(new Highlighter.Token(0, n, p.get(Kind.RAW)));
                return new Highlighter.Line(out, FENCE);
            }
            if (trimmed.startsWith("#")) {
                out.add(new Highlighter.Token(0, n, p.heading()));
                return new Highlighter.Line(out, 0);
            }
            int lead = n - trimmed.length();
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("> ")) {
                out.add(new Highlighter.Token(lead, lead + 1, p.get(Kind.LIST)));
            }
            for (int i = 0; i < n; i++) {
                char c = line.charAt(i);
                if (c == '`') {
                    int end = line.indexOf('`', i + 1);
                    end = end < 0 ? n : end + 1;
                    out.add(new Highlighter.Token(i, end, p.get(Kind.RAW)));
                    i = end - 1;
                } else if (c == '[') {
                    int close = line.indexOf("](", i);
                    int end = close < 0 ? -1 : line.indexOf(')', close);
                    if (end > 0) {
                        out.add(new Highlighter.Token(i, end + 1, p.get(Kind.LINK)));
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
                    out.add(new Highlighter.Token(0, n, p.get(Kind.BLOCK_COMMENT)));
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
                            out.add(new Highlighter.Token(i, w, p.get(Kind.ATTRIBUTE)));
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

    static final int FAMILY_BLOCK = 5;

    /**
     * A catalog language as its family writes it ({@link LanguageCatalog.Lex}): line comments, a block comment across
     * lines, strings on one line, numbers, keywords (ignoring case when the family does), constants, Capitalised
     * types where case counts, and TeX's {@code \commands}.
     */
    static Highlighter family(LanguageCatalog.Lex lex, Set<String> keywords, Palette p) {
        var lowered = lex.noCase() ? keywords.stream().map(w -> w.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet()) : keywords;
        return (line, state) -> {
            var out = new ArrayList<Highlighter.Token>();
            int n = line.length();
            int i = 0;
            if (state == FAMILY_BLOCK) {
                int end = line.indexOf(lex.close());
                if (end < 0) {
                    out.add(new Highlighter.Token(0, n, p.get(Kind.BLOCK_COMMENT)));
                    return new Highlighter.Line(out, FAMILY_BLOCK);
                }
                i = end + lex.close().length();
                out.add(new Highlighter.Token(0, i, p.get(Kind.BLOCK_COMMENT)));
            }
            int lead = n - line.stripLeading().length();
            while (i < n) {
                char c = line.charAt(i);
                if (!lex.open().isEmpty() && line.startsWith(lex.open(), i)) {
                    int end = line.indexOf(lex.close(), i + lex.open().length());
                    if (end < 0) {
                        out.add(new Highlighter.Token(i, n, p.get(Kind.BLOCK_COMMENT)));
                        return new Highlighter.Line(out, FAMILY_BLOCK);
                    }
                    out.add(new Highlighter.Token(i, end + lex.close().length(), p.get(Kind.BLOCK_COMMENT)));
                    i = end + lex.close().length();
                } else if (lineComment(lex, line, i, lead)) {
                    out.add(new Highlighter.Token(i, n, p.comment()));
                    break;
                } else if (lex.quotes().indexOf(c) >= 0) {
                    int end = quoted(line, i, c);
                    out.add(new Highlighter.Token(i, end, p.string()));
                    i = end;
                } else if (Character.isDigit(c) && (i == 0 || !Character.isLetterOrDigit(line.charAt(i - 1)))) {
                    int end = number(line, i);
                    out.add(new Highlighter.Token(i, end, p.number()));
                    i = end;
                } else if (lex.commands() && c == '\\' && i + 1 < n && Character.isLetter(line.charAt(i + 1))) {
                    int end = i + 1;
                    while (end < n && Character.isLetter(line.charAt(end))) {
                        end++;
                    }
                    out.add(new Highlighter.Token(i, end, p.keyword()));
                    i = end;
                } else if (Character.isLetter(c) || c == '_' || c == '@' && i + 1 < n
                        && Character.isLetter(line.charAt(i + 1))) {
                    int end = word(line, i + 1);
                    var w = line.substring(i, end);
                    if (CONSTANTS.contains(w) || lex.noCase() && Set.of("true", "false", "null")
                            .contains(w.toLowerCase(Locale.ROOT))) {
                        out.add(new Highlighter.Token(i, end, p.get(Kind.CONSTANT)));
                    } else if (lowered.contains(lex.noCase() ? w.toLowerCase(Locale.ROOT) : w)) {
                        out.add(new Highlighter.Token(i, end, p.keyword()));
                    } else if (!lex.noCase() && Character.isUpperCase(c) && w.length() > 1
                            && !w.equals(w.toUpperCase(Locale.ROOT))) {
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

    /** Whether a line comment of {@code lex} starts at {@code i}; one spelled as a word only at the line's start. */
    private static boolean lineComment(LanguageCatalog.Lex lex, String line, int i, int lead) {
        for (var token : lex.lines()) {
            if (Character.isLetter(token.charAt(0))) {
                int end = i + token.length();
                if (i == lead && line.regionMatches(true, i, token, 0, token.length())
                        && (end == line.length() || line.charAt(end) == ' ')) {
                    return true;
                }
            } else if (line.startsWith(token, i)) {
                return true;
            }
        }
        return false;
    }

    /** A diff or patch: added lines, removed lines, hunk heads and file heads. */
    static Highlighter diff(Palette p) {
        return (line, state) -> {
            int n = line.length();
            var kind = line.startsWith("+++") || line.startsWith("---") || line.startsWith("@@") ? Kind.HEADING
                    : line.startsWith("+") || line.startsWith(">") ? Kind.INSERTED
                    : line.startsWith("-") || line.startsWith("<") ? Kind.DELETED
                    : line.startsWith("diff ") || line.startsWith("index ") ? Kind.COMMENT : null;
            return new Highlighter.Line(kind == null || n == 0 ? List.of()
                    : List.of(new Highlighter.Token(0, n, p.get(kind))), 0);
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
