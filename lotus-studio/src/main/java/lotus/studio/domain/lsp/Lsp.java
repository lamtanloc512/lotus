package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;
import lotus.api.Rope;
import lotus.api.TextRange;

/**
 * What language servers tell the editor, as values: problems, completions, hover text, places and
 * edits, with positions as the Language Server Protocol counts them (a line, and a UTF-16 offset in
 * it, both from 0). Pure: the protocol itself lives in {@code LspClients}; this class never sees
 * its types.
 *
 * <p>Laws ({@code LspLawsTest}): {@link #index} and {@link #pos} are inverse on a text's indices;
 * {@link #apply} of no edits is the text; edits apply as if from the end, so their positions all
 * refer to the text before any of them.
 */
public final class Lsp {

  private Lsp() {}

  /** The token types Lotuspad tells servers it knows: the protocol's standard ones. */
  public static final List<String> TOKEN_TYPES =
      List.of(
          "namespace",
          "type",
          "class",
          "enum",
          "interface",
          "struct",
          "typeParameter",
          "parameter",
          "variable",
          "property",
          "enumMember",
          "event",
          "function",
          "method",
          "macro",
          "keyword",
          "modifier",
          "comment",
          "string",
          "number",
          "regexp",
          "operator",
          "decorator",
          "label");

  /** The token modifiers Lotuspad tells servers it knows: the protocol's standard ones. */
  public static final List<String> TOKEN_MODIFIERS =
      List.of(
          "declaration",
          "definition",
          "readonly",
          "static",
          "deprecated",
          "abstract",
          "async",
          "modification",
          "documentation",
          "defaultLibrary");

  /**
   * A place in a text.
   *
   * @param line the line, from 0
   * @param character the UTF-16 offset in the line, from 0
   */
  public record Pos(int line, int character) implements Comparable<Pos> {
    public Pos {
      if (line < 0 || character < 0) {
        throw new IllegalArgumentException(
            "a position is never negative: " + line + ":" + character);
      }
    }

    @Override
    public int compareTo(Pos o) {
      return line != o.line
          ? Integer.compare(line, o.line)
          : Integer.compare(character, o.character);
    }
  }

  /** From {@code start} to {@code end}, end excluded. */
  public record Span(Pos start, Pos end) {
    public Span {
      Objects.requireNonNull(start, "start");
      Objects.requireNonNull(end, "end");
    }
  }

  /** How bad a problem is. */
  public enum Severity {
    ERROR,
    WARNING,
    INFO,
    HINT
  }

  /**
   * A problem a server found.
   *
   * @param span where
   * @param severity how bad
   * @param message what
   * @param source which tool said so ({@code "Pyright"}), or {@code ""}
   */
  public record Diagnostic(Span span, Severity severity, String message, String source) {
    public Diagnostic {
      Objects.requireNonNull(span, "span");
      Objects.requireNonNull(severity, "severity");
      Objects.requireNonNull(message, "message");
      Objects.requireNonNull(source, "source");
    }
  }

  /** Text {@code text} in place of {@code span}. */
  public record Edit(Span span, String text) {
    public Edit {
      Objects.requireNonNull(span, "span");
      Objects.requireNonNull(text, "text");
    }
  }

  /** What kind of thing a completion is, for its icon. */
  public enum Kind {
    METHOD,
    FUNCTION,
    FIELD,
    VARIABLE,
    CLASS,
    INTERFACE,
    MODULE,
    PROPERTY,
    KEYWORD,
    SNIPPET,
    CONSTANT,
    OTHER
  }

  /**
   * Something the server offers to type.
   *
   * @param label what the list shows
   * @param detail more about it (a signature, a type), or {@code ""}
   * @param insert what goes in: for a snippet, its text without its marks ({@link Snippet#text})
   * @param kind what it is
   * @param edit the exact edit to make, when the server gave one ({@code insert} then is its text)
   * @param sort the key the server sorts by
   * @param also edits elsewhere in the file that go with it, as the server's positions name them in
   *     the text it was asked about (an import at the top); one that overlaps the word being
   *     replaced is left out
   * @param doc what it is, as the server's Markdown (or plain text), or {@code ""}
   * @param ref names the server's item for {@code completionItem/resolve}, which fills in what a
   *     listing leaves out; {@code 0} when there is nothing to ask (the server does not resolve, or
   *     it was resolved)
   * @param stops where Tab goes in {@code insert} once it is typed, when it is a snippet ({@link
   *     Snippet#stops}, the final stop last); empty for plain text
   * @param command what the editor does once it is typed, as the server names it ({@code
   *     editor.action.triggerParameterHints}), or {@code ""}
   */
  public record Completion(
      String label,
      String detail,
      String insert,
      Kind kind,
      Optional<Edit> edit,
      String sort,
      List<Edit> also,
      String doc,
      long ref,
      List<Snippet.Stop> stops,
      String command) {
    public Completion {
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(detail, "detail");
      Objects.requireNonNull(insert, "insert");
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(edit, "edit");
      Objects.requireNonNull(sort, "sort");
      also = List.copyOf(also);
      Objects.requireNonNull(doc, "doc");
      stops = List.copyOf(stops);
      Objects.requireNonNull(command, "command");
    }

    /** One whose typing is all there is to do. */
    public Completion(
        String label,
        String detail,
        String insert,
        Kind kind,
        Optional<Edit> edit,
        String sort,
        List<Edit> also,
        String doc,
        long ref,
        List<Snippet.Stop> stops) {
      this(label, detail, insert, kind, edit, sort, also, doc, ref, stops, "");
    }

    /** Whether typing it should show the signature of the call it opened. */
    public boolean asksSignature() {
      return command.endsWith("triggerParameterHints");
    }

    /** Whether typing it should list completions again (a module path, then its members). */
    public boolean asksCompletions() {
      return command.equals("editor.action.triggerSuggest");
    }

    /** One with plain text to type. */
    public Completion(
        String label,
        String detail,
        String insert,
        Kind kind,
        Optional<Edit> edit,
        String sort,
        List<Edit> also,
        String doc,
        long ref) {
      this(label, detail, insert, kind, edit, sort, also, doc, ref, List.of(), "");
    }

    /** One that changes nothing but the word it completes, with nothing more to ask. */
    public Completion(
        String label, String detail, String insert, Kind kind, Optional<Edit> edit, String sort) {
      this(label, detail, insert, kind, edit, sort, List.of(), "", 0);
    }

    /** Whether the server can fill in more of it. */
    public boolean unresolved() {
      return ref != 0;
    }
  }

  /**
   * {@code listed} with what the server filled in when asked ({@code answer}): its detail (fuller
   * than a listing's, a whole signature or type) when it gave one, its documentation, and its edits
   * when the listing had none. What goes in and where stays the listing's, since the list was
   * filtered and is accepted by it. Laws: the result has nothing more to ask; resolving it again
   * with the same answer gives it back.
   */
  public static Completion resolved(Completion listed, Completion answer) {
    return new Completion(
        listed.label(),
        answer.detail().isBlank() ? listed.detail() : answer.detail(),
        listed.insert(),
        listed.kind(),
        listed.edit(),
        listed.sort(),
        listed.also().isEmpty() ? answer.also() : listed.also(),
        answer.doc().isBlank() ? listed.doc() : answer.doc(),
        0,
        listed.stops(),
        listed.command().isEmpty() ? answer.command() : listed.command());
  }

  /**
   * A way to call what is called at a place, as a server writes it.
   *
   * @param label the signature, as typed: {@code join(a: str, b: str) -> str}
   * @param doc what it does (Markdown or plain), or {@code ""}
   */
  public record Signature(String label, String doc) {
    public Signature {
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(doc, "doc");
    }
  }

  /**
   * A span of a document that links to {@code target}, an address the server gave ({@code
   * https://pkg.go.dev/fmt}): {@code textDocument/documentLink}.
   */
  public record DocLink(Span span, String target) {
    public DocLink {
      Objects.requireNonNull(span, "span");
      Objects.requireNonNull(target, "target");
    }

    /** Whether {@code at} is in it, its end excluded. */
    public boolean holds(Pos at) {
      return at.compareTo(span.start()) >= 0 && at.compareTo(span.end()) < 0;
    }
  }

  /** A place in a file. */
  public record Location(Path file, Span span) {
    public Location {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(span, "span");
    }
  }

  /**
   * A function a call hierarchy names: one that calls the thing asked about, or one it calls.
   *
   * @param name what the server calls it
   * @param at where it is declared (the span of its name)
   */
  public record Call(String name, Location at) {
    public Call {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(at, "at");
    }
  }

  /** What a server reports on its own. */
  public sealed interface Event
      permits Diagnostics, Status, ApplyEdit, Notice, Untrusted, Refresh {}

  /**
   * The server for {@code language} says its inlay hints or semantic tokens changed ({@code
   * workspace/inlayHint/refresh}, {@code workspace/semanticTokens/refresh}): what was asked of it
   * is asked again.
   */
  public record Refresh(String language) implements Event {
    public Refresh {
      Objects.requireNonNull(language, "language");
    }
  }

  /** The problems in {@code file} now (an empty list clears them). */
  public record Diagnostics(Path file, List<Diagnostic> diagnostics) implements Event {
    public Diagnostics {
      Objects.requireNonNull(file, "file");
      diagnostics = List.copyOf(diagnostics);
    }
  }

  /**
   * A project's {@code servers.json} names programs to run and the user has not trusted it as it
   * is: its commands are left out until the user trusts it ({@link Trust}). Said once per file and
   * text while the servers run.
   */
  public record Untrusted(Trust.Question question) implements Event {
    public Untrusted {
      Objects.requireNonNull(question, "question");
    }
  }

  /**
   * Something the user should read about the servers' setup: a {@code servers.json} that could not
   * be read.
   */
  public record Notice(String title, String text) implements Event {
    public Notice {
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(text, "text");
    }
  }

  /** How the server for {@code language} is: starting, ready, missing, or failed. */
  public record Status(String language, String text) implements Event {
    public Status {
      Objects.requireNonNull(language, "language");
      Objects.requireNonNull(text, "text");
    }

    /**
     * The state this text says: made by the factories below, so it reads back as the one it was
     * made for.
     */
    public ServerState state() {
      return stateOf(text);
    }

    /** The server {@code name} for {@code language} is starting. */
    public static Status starting(String language, String name) {
      return new Status(language, "Starting " + name + "…");
    }

    /** The server {@code name} for {@code language} is ready. */
    public static Status ready(String language, String name) {
      return new Status(language, name + " ready");
    }

    /** No server is installed for {@code language}; {@code install} says how to get one. */
    public static Status missing(String language, String install) {
      return new Status(language, "No " + language + " server (" + install + ")");
    }

    /** The server for {@code language} could not start or stopped, for {@code reason}. */
    public static Status failed(String language, String reason) {
      return new Status(language, language + " server failed: " + reason);
    }

    /**
     * The server {@code name} for {@code language} is loading its project, and says {@code what} it
     * does now.
     */
    public static Status loading(String language, String name, String what) {
      return new Status(language, name + ": " + what);
    }

    /**
     * The server {@code name} stopped by itself and is being started again, the {@code n}th time in
     * a row.
     */
    public static Status restarting(String language, String name, int n) {
      return new Status(language, "Restarting " + name + " (" + n + ")…");
    }

    /**
     * The server {@code name} stopped {@code n} times in a row and is left stopped until the
     * servers are restarted.
     */
    public static Status stopped(String language, String name, int n) {
      return new Status(
          language, name + " stopped " + n + " times: restart the language servers to try again");
    }

    /** The state a status text says. */
    public static ServerState stateOf(String text) {
      return text.startsWith("Starting ")
              || text.startsWith("Installing ")
              || text.startsWith("Restarting ")
          ? ServerState.STARTING
          : text.startsWith("No ")
              ? ServerState.MISSING
              : text.contains(" server failed: ") || STOPPED.matcher(text).matches()
                  ? ServerState.FAILED
                  : text.endsWith(" ready")
                      ? ServerState.READY
                      : LOADING.matcher(text).matches() ? ServerState.LOADING : ServerState.READY;
    }

    private static final Pattern STOPPED =
        Pattern.compile("\\S+ stopped \\d+ times: .*", Pattern.DOTALL);
    private static final Pattern LOADING = Pattern.compile("[^\\s:]+: .*", Pattern.DOTALL);
  }

  /**
   * What a server is doing, as its {@link Status} says: {@code LOADING} is a running server still
   * loading its project.
   */
  public enum ServerState {
    STARTING,
    LOADING,
    READY,
    MISSING,
    FAILED
  }

  // ---- positions and indices -------------------------------------------------------------------

  /**
   * The index in {@code text} of {@code p}, clamped into the text (past a line's end: its end).
   * Lines are counted as the protocol counts them: a line ends at LF, CRLF or a lone CR, and its
   * columns never include its end. A leading U+FEFF (a byte order mark) is not counted: servers
   * drop it when they read a file, and Lotuspad does not send it, so column 0 of the first line is
   * the index after it.
   *
   * <p>A {@link Rope} answers through its line index (so in O(log n), where counting is linear in
   * the text before {@code p}): a rope in Lotuspad holds a document's text, whose lines end with
   * {@code \n} alone as {@code Disk} reads them, where counting characters and the line index
   * agree.
   */
  public static int index(CharSequence text, Pos p) {
    if (text instanceof Rope rope) {
      return indexInLines(rope, p);
    }
    int at = bomLength(text);
    for (int line = 0; line < p.line(); line++) {
      int end = lineEnd(text, at);
      if (end >= text.length()) {
        return text.length();
      }
      at = end + terminatorLength(text, end);
    }
    return Math.min(at + p.character(), lineEnd(text, at));
  }

  /**
   * The position of index {@code i} in {@code text}, counted as {@link #index} counts. An index
   * inside a CRLF has no position of its own: it is the end of its line. An index inside the byte
   * order mark is the line's start.
   */
  public static Pos pos(CharSequence text, int i) {
    if (text instanceof Rope rope) {
      return posInLines(rope, i);
    }
    int at = Math.clamp(i, 0, text.length());
    int line = 0;
    int start = bomLength(text);
    if (at < start) {
      return new Pos(0, 0);
    }
    while (true) {
      int end = lineEnd(text, start);
      if (end >= text.length()) {
        return new Pos(line, at - start);
      }
      int next = end + terminatorLength(text, end);
      if (at < next) {
        return new Pos(line, Math.min(at, end) - start);
      }
      line++;
      start = next;
    }
  }

  /**
   * The position of index {@code i} in a document's text, whose lines end with {@code \n} alone
   * (Lotuspad's documents): found through the rope's line index, without reading the text before
   * it. For such a text it is {@link #pos}.
   */
  public static Pos posInLines(Rope text, int i) {
    int at = Math.clamp(i, 0, text.length());
    int bom = bomLength(text);
    if (at < bom) {
      return new Pos(0, 0);
    }
    int line = text.lineOf(at);
    return new Pos(line, at - (line == 0 ? bom : text.lineStart(line)));
  }

  /**
   * The index of {@code p} in a document's text whose lines end with {@code \n} alone, found
   * through the rope's line index, without reading the text before it. For such a text it is {@link
   * #index}.
   */
  public static int indexInLines(Rope text, Pos p) {
    if (p.line() >= text.lineCount()) {
      return text.length();
    }
    int start = text.lineStart(p.line()) + (p.line() == 0 ? bomLength(text) : 0);
    return Math.min(start + p.character(), text.lineEnd(p.line()));
  }

  /**
   * What a server that syncs documents incrementally (task 5.5) is sent when a document's text goes
   * from {@code before} to {@code after}, lines ending with {@code \n} alone: one edit, in {@code
   * before}'s positions, between the two texts' common start and common end (found without reading
   * what the ropes share). Empty when the whole text must be sent: a byte order mark came or went
   * (it is never sent, so positions would shift under the server). Law ({@code LspSyncLawsTest}):
   * applied to {@code before}, the edit gives {@code after}.
   */
  public static Optional<Edit> sync(Rope before, Rope after) {
    if (bomLength(before) != bomLength(after)) {
      return Optional.empty();
    }
    int max = Math.min(before.length(), after.length());
    int prefix = Math.min(before.commonPrefix(after), max);
    int suffix = Math.min(before.commonSuffix(after), max - prefix);
    var span = new Span(posInLines(before, prefix), posInLines(before, before.length() - suffix));
    return Optional.of(new Edit(span, after.slice(prefix, after.length() - suffix).toString()));
  }

  /**
   * 1 when {@code text} starts with a byte order mark, which the protocol does not count; else 0.
   */
  private static int bomLength(CharSequence text) {
    return !text.isEmpty() && text.charAt(0) == '\uFEFF' ? 1 : 0;
  }

  /**
   * The index of the first line end at or after {@code from}, or the text's length when there is
   * none.
   */
  private static int lineEnd(CharSequence text, int from) {
    int at = Math.clamp(from, 0, text.length());
    if (text instanceof Rope rope) {
      return rope.lineEnd(rope.lineOf(at));
    }
    for (int i = at; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '\n' || c == '\r') {
        return i;
      }
    }
    return text.length();
  }

  /** How long the line end at {@code end} is: 2 for CRLF, else 1. */
  private static int terminatorLength(CharSequence text, int end) {
    return text.charAt(end) == '\r' && end + 1 < text.length() && text.charAt(end + 1) == '\n'
        ? 2
        : 1;
  }

  /**
   * {@code edits} for a document open in the editor, whose text has LF line ends only (and whose
   * servers were sent that text): the CRLF and the lone CR in each new text are one LF, so the
   * document stays plain.
   */
  public static List<Edit> forDocument(List<Edit> edits) {
    var out = new ArrayList<Edit>();
    for (var e : edits) {
      out.add(new Edit(e.span(), e.text().replace("\r\n", "\n").replace('\r', '\n')));
    }
    return List.copyOf(out);
  }

  /**
   * {@code text} with {@code edits}, whose positions all refer to {@code text} as it is. The result
   * does not depend on the order the edits are listed in, except that inserts at one place keep
   * their listed order, as the protocol says. An edit that starts inside the one before it is
   * skipped: use {@link #overlap} to refuse such a list first.
   */
  public static String apply(String text, List<Edit> edits) {
    var out = new StringBuilder();
    int at = 0;
    for (var e : ordered(edits)) {
      int from = index(text, e.span().start());
      int to = Math.max(from, index(text, e.span().end()));
      if (from < at) {
        continue; // inside the edit before it: the protocol forbids it, skip rather than corrupt
      }
      out.append(text, at, from).append(e.text());
      at = to;
    }
    return out.append(text, at, text.length()).toString();
  }

  /**
   * The signature a server marked active: the one at {@code index}, or the nearest one that exists.
   * None when the server offered none.
   */
  public static Optional<Signature> active(List<Signature> all, int index) {
    if (all.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(all.get(Math.clamp((long) index, 0, all.size() - 1)));
  }

  /**
   * The non-empty ranges of {@code text} that {@code spans} cover, in their order, clamped into the
   * text.
   */
  public static List<TextRange> ranges(CharSequence text, List<Span> spans) {
    var out = new ArrayList<TextRange>();
    for (var s : spans) {
      int from = index(text, s.start());
      int to = Math.max(from, index(text, s.end()));
      if (to > from) {
        out.add(new TextRange(from, to));
      }
    }
    return List.copyOf(out);
  }

  // ---- symbols
  // -----------------------------------------------------------------------------------

  /** What kind of thing a symbol is: the kinds worth telling apart in a list. */
  public enum SymbolKind {
    MODULE,
    CLASS,
    INTERFACE,
    ENUM,
    FUNCTION,
    CONSTRUCTOR,
    FIELD,
    VARIABLE,
    CONSTANT,
    OTHER
  }

  /**
   * A named thing in code, as the Go to Symbol lists show it.
   *
   * @param name what it is called
   * @param kind what it is
   * @param container the name of what holds it (a class, a module), or {@code ""}
   * @param at where it is: the file, and the span of its name to select
   * @param depth how deep it is in its document's tree (0 for a top-level symbol, and for any that
   *     came flat)
   * @param range all of it, its body with its name, in the same file: what the caret is in when it
   *     is inside
   */
  public record Symbol(
      String name, SymbolKind kind, String container, Location at, int depth, Span range) {
    public Symbol {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(container, "container");
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(range, "range");
      if (depth < 0) {
        throw new IllegalArgumentException("a depth is never negative: " + depth);
      }
    }

    /** A symbol whose whole is its name, as far as anyone said. */
    public Symbol(String name, SymbolKind kind, String container, Location at, int depth) {
      this(name, kind, container, at, depth, at.span());
    }
  }

  /**
   * A document symbol with the symbols inside it, as a server answers in its tree shape.
   *
   * @param name what it is called
   * @param kind what it is
   * @param selection the span of its name
   * @param children what it holds, in document order
   * @param range all of it, its body with its name
   */
  public record Outline(
      String name, SymbolKind kind, Span selection, List<Outline> children, Span range) {
    public Outline {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(selection, "selection");
      Objects.requireNonNull(range, "range");
      children = List.copyOf(children);
    }

    /** A document symbol whose whole is its name. */
    public Outline(String name, SymbolKind kind, Span selection, List<Outline> children) {
      this(name, kind, selection, children, selection);
    }
  }

  /**
   * The symbols of {@code roots} and everything inside them as one list of {@code file}'s symbols:
   * each exactly once, parents before their children, in the order given. A child's container is
   * its parent's name, and its depth is its parent's plus one.
   */
  public static List<Symbol> flattenOutline(Path file, List<Outline> roots) {
    var out = new ArrayList<Symbol>();
    walk(file, roots, "", 0, out);
    return List.copyOf(out);
  }

  private static void walk(
      Path file, List<Outline> level, String container, int depth, List<Symbol> out) {
    for (var o : level) {
      out.add(
          new Symbol(
              o.name(), o.kind(), container, new Location(file, o.selection()), depth, o.range()));
      walk(file, o.children(), o.name(), depth + 1, out);
    }
  }

  /**
   * The span to select for a symbol a server gave only a {@code range} of: that range when it is on
   * one line (a name), else its start, since a whole body is not what a jump should select.
   */
  public static Span nameSpan(Span range) {
    return range.start().line() == range.end().line()
        ? range
        : new Span(range.start(), range.start());
  }

  // ---- completion ------------------------------------------------------------------------------

  /** Where the word before {@code caret} starts: what a completion replaces. */
  public static int wordStart(CharSequence text, int caret) {
    int i = Math.clamp(caret, 0, text.length());
    while (i > 0 && isWord(text.charAt(i - 1))) {
      i--;
    }
    return i;
  }

  public static boolean isWord(char c) {
    return Character.isLetterOrDigit(c) || c == '_' || c == '$';
  }

  /** Whether typing {@code c} should ask for completions: a word character, or a member access. */
  public static boolean triggers(char c) {
    return isWord(c) || c == '.';
  }

  /**
   * The items that match {@code typed}, best first: those that start with it as typed, then those
   * that start with it in another case, then those that contain it; each group in the server's
   * order.
   */
  public static List<Completion> filter(List<Completion> items, String typed, int limit) {
    var lower = typed.toLowerCase(Locale.ROOT);
    var exact = new ArrayList<Completion>();
    var starts = new ArrayList<Completion>();
    var contains = new ArrayList<Completion>();
    for (var c : items) {
      var label = c.label();
      if (label.startsWith(typed)) {
        exact.add(c);
      } else if (label.toLowerCase(Locale.ROOT).startsWith(lower)) {
        starts.add(c);
      } else if (!lower.isEmpty() && label.toLowerCase(Locale.ROOT).contains(lower)) {
        contains.add(c);
      }
    }
    var bySort = Comparator.comparing(Completion::sort);
    exact.sort(bySort);
    starts.sort(bySort);
    contains.sort(bySort);
    exact.addAll(starts);
    exact.addAll(contains);
    return List.copyOf(exact.subList(0, Math.min(limit, exact.size())));
  }

  /**
   * The text after accepting {@code c} at {@code caret}, where the word being completed starts at
   * {@code from}, and where the caret goes: after what was inserted.
   *
   * <p>Laws: the result is {@link #apply} of the word's replacement and {@code c.also()}'s edits
   * that do not overlap it; the caret ends just after the inserted text, moved by what the edits
   * before it added or removed.
   *
   * @return the new text and the caret index
   */
  public static Accepted accept(String text, int from, int caret, Completion c) {
    int start = Math.min(from, caret);
    int end = caret;
    if (c.edit()
        .isPresent()) { // the server's range starts where it wants; it ends where the caret is now
      start = Math.min(index(text, c.edit().get().span().start()), caret);
    }
    var edits = new ArrayList<Edit>();
    int shift = 0;
    for (var e : c.also()) {
      int a = index(text, e.span().start());
      int b = Math.max(a, index(text, e.span().end()));
      if (b <= start) {
        edits.add(e);
        shift += e.text().length() - (b - a);
      } else if (a >= end) {
        edits.add(e);
      }
    }
    edits.add(new Edit(new Span(pos(text, start), pos(text, end)), c.insert()));
    return new Accepted(apply(text, edits), start + shift + c.insert().length());
  }

  /**
   * The edits that go with a completion accepted before the server gave them ({@code also}), made
   * once they arrive: only those that end at or before {@code start}, where the accepted word
   * began, since only the text before it is known to be as the server saw it. The caret, at {@code
   * caret} past {@code start}, moves by what they changed.
   *
   * <p>Laws: the text from {@code start} on is the same after; with no edit before {@code start},
   * nothing changes.
   */
  public static Accepted late(String text, int start, int caret, List<Edit> also) {
    var before = new ArrayList<Edit>();
    int shift = 0;
    for (var e : also) {
      int a = index(text, e.span().start());
      int b = Math.max(a, index(text, e.span().end()));
      if (b <= start) {
        before.add(e);
        shift += e.text().length() - (b - a);
      }
    }
    return before.isEmpty()
        ? new Accepted(text, caret)
        : new Accepted(apply(text, before), caret + shift);
  }

  /** A text and where its caret goes. */
  public record Accepted(String text, int caret) {}

  // ---- edits across files: rename, code actions ------------------------------------------------

  /**
   * A change to several files, as a server sends it: text edits by file. Edits of one file refer to
   * that file's text as it is before any of them.
   *
   * @param files the edits of each file that has any, files in path order
   * @param unsupported what the server also asks for that Lotuspad does not do (create, rename or
   *     delete a file), or what makes no sense (one file at two versions): an edit with any is
   *     refused whole
   * @param versions the version of a file's text the server made its edits for, when it said (only
   *     for files that have edits); a file the server did not number is not here
   */
  public record WorkspaceEdit(
      Map<Path, List<Edit>> files, List<String> unsupported, Map<Path, Integer> versions) {
    public WorkspaceEdit {
      var sorted = new TreeMap<Path, List<Edit>>();
      files.forEach((file, edits) -> {
        if (!edits.isEmpty()) {
          sorted.put(file, List.copyOf(edits));
        }
      });
      files = Collections.unmodifiableMap(sorted);
      unsupported = List.copyOf(unsupported);
      var numbered = new TreeMap<Path, Integer>();
      versions.forEach((file, version) -> {
        if (sorted.containsKey(file)) {
          numbered.put(file, Objects.requireNonNull(version, "version"));
        }
      });
      versions = Collections.unmodifiableMap(numbered);
    }

    /** An edit whose files the server did not number. */
    public WorkspaceEdit(Map<Path, List<Edit>> files, List<String> unsupported) {
      this(files, unsupported, Map.of());
    }

    /** Changes nothing and asks for nothing. */
    public static final WorkspaceEdit EMPTY = new WorkspaceEdit(Map.of(), List.of());

    /** An edit of one file. */
    public static WorkspaceEdit of(Path file, List<Edit> edits) {
      return new WorkspaceEdit(Map.of(file, edits), List.of());
    }

    public boolean isEmpty() {
      return files.isEmpty() && unsupported.isEmpty();
    }

    /** How many places change. */
    public int places() {
      return files.values().stream().mapToInt(List::size).sum();
    }

    /** The new text of each of {@code texts} this edit touches; the others are left out. */
    public Map<Path, String> applyTo(Map<Path, String> texts) {
      var out = new TreeMap<Path, String>();
      files.forEach((file, edits) -> {
        if (texts.containsKey(file)) {
          out.put(file, apply(texts.get(file), edits));
        }
      });
      return out;
    }
  }

  /** The end of {@code e}'s span, never before its start. */
  private static Pos end(Edit e) {
    return e.span().end().compareTo(e.span().start()) < 0 ? e.span().start() : e.span().end();
  }

  /** {@code edits} from the first place to the last; those at one place keep their listed order. */
  private static List<Edit> ordered(List<Edit> edits) {
    var sorted = new ArrayList<>(edits);
    sorted.sort(Comparator.comparing((Edit e) -> e.span().start()).thenComparing(Lsp::end));
    return sorted;
  }

  /**
   * Whether two of {@code edits} change the same text. Inserts at one place do not (their listed
   * order says which comes first), nor does an insert at the start or end of a replaced span.
   */
  public static boolean overlap(List<Edit> edits) {
    Pos last = null;
    for (var e : ordered(edits)) {
      if (last != null && e.span().start().compareTo(last) < 0) {
        return true;
      }
      last = end(e);
    }
    return false;
  }

  /**
   * Why {@code edit} must not be applied, if it must not: it asks for file operations, or overlaps
   * itself.
   */
  public static Optional<String> refusal(WorkspaceEdit edit) {
    if (!edit.unsupported().isEmpty()) {
      return Optional.of(
          "The edit also asks to "
              + String.join(", ", edit.unsupported())
              + ". Lotuspad does not create, rename or delete files from an edit, so nothing was"
              + " changed.");
    }
    for (var entry : edit.files().entrySet()) {
      if (overlap(entry.getValue())) {
        return Optional.of(
            "The edit changes the same text of "
                + entry.getKey().getFileName()
                + " twice, so nothing was changed.");
      }
    }
    return Optional.empty();
  }

  /**
   * Where the caret at {@code caret} goes when {@code edits} are applied to {@code text}: shifted
   * by the edits before it, kept at the same distance into a span replaced under it, at the end of
   * a span it was at the end of.
   */
  public static int mapIndex(CharSequence text, List<Edit> edits, int caret) {
    int shift = 0;
    for (var e : ordered(edits)) {
      int from = index(text, e.span().start());
      int to = Math.max(from, index(text, e.span().end()));
      if (to < caret || from < to && to == caret) {
        shift += e.text().length() - (to - from);
      } else if (from < caret && caret < to) {
        return from + shift + Math.min(caret - from, e.text().length());
      } else if (from >= caret) {
        break;
      }
    }
    return Math.max(0, caret + shift);
  }

  /**
   * The word that character {@code index} is part of; none when it is not a word character or is
   * outside the text.
   */
  public static Optional<TextRange> wordAt(CharSequence text, int index) {
    if (index < 0 || index >= text.length() || !isWord(text.charAt(index))) {
      return Optional.empty();
    }
    return Optional.of(new TextRange(wordStart(text, index + 1), wordEnd(text, index)));
  }

  /** Where the word at {@code caret} ends: the end of the word the caret is in or at the end of. */
  public static int wordEnd(CharSequence text, int caret) {
    int i = Math.clamp(caret, 0, text.length());
    while (i < text.length() && isWord(text.charAt(i))) {
      i++;
    }
    return i;
  }

  /** What a server says of renaming at a place, before the new name is asked for. */
  public sealed interface Preparation permits Unprepared, Unrenamable, Renamable {}

  /** The server does not check places before a rename: the word at the caret is the name. */
  public record Unprepared() implements Preparation {}

  /** The server says nothing can be renamed there. */
  public record Unrenamable() implements Preparation {}

  /**
   * The server says the thing there can be renamed.
   *
   * @param span where the name is
   * @param name the name now
   */
  public record Renamable(Span span, String name) implements Preparation {
    public Renamable {
      Objects.requireNonNull(span, "span");
      Objects.requireNonNull(name, "name");
    }
  }

  /**
   * Something a server offers to do about a place: a quick fix, a refactoring.
   *
   * @param title what the list shows
   * @param kind the protocol's kind ({@code "quickfix"}, {@code "refactor.extract"}), or {@code ""}
   * @param edit the change it makes, when the server gave it
   * @param command whether it also asks the server to run a command
   * @param ref names the action to the port, which keeps what the protocol needs to run it again
   */
  public record Action(
      String title, String kind, Optional<WorkspaceEdit> edit, boolean command, long ref) {
    public Action {
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(edit, "edit");
    }

    public boolean quickFix() {
      return kind.equals("quickfix") || kind.startsWith("quickfix.");
    }
  }

  /** {@code actions} with the quick fixes first; each group in the server's order. */
  public static List<Action> quickFixesFirst(List<Action> actions) {
    var out = new ArrayList<Action>();
    actions.stream().filter(Action::quickFix).forEach(out::add);
    actions.stream().filter(a -> !a.quickFix()).forEach(out::add);
    return List.copyOf(out);
  }

  /**
   * The problems of {@code all} that touch {@code span}: the caret inside, or the selection over
   * them.
   */
  public static List<Diagnostic> touching(List<Diagnostic> all, Span span) {
    var out = new ArrayList<Diagnostic>();
    for (var d : all) {
      if (d.span().start().compareTo(span.end()) <= 0
          && span.start().compareTo(d.span().end()) <= 0) {
        out.add(d);
      }
    }
    return List.copyOf(out);
  }

  /** What an inlay hint names. */
  public enum HintKind {
    /** An inferred type, after a name. */
    TYPE,
    /** A parameter's name, before an argument. */
    PARAMETER,
    /** Anything else. */
    OTHER
  }

  /**
   * Lines a server says fold together ({@code textDocument/foldingRange}): line {@code start} stays
   * shown, the lines after it to {@code end} fold away.
   *
   * @param start the first line, from 0
   * @param end the last line
   */
  public record Folding(int start, int end) {}

  /**
   * Text a server asks the editor to show inside a line ({@code textDocument/inlayHint}), not part
   * of the text.
   *
   * @param at where it stands: before the character there
   * @param label its text, its parts joined, on one line (tabs and line breaks become spaces)
   * @param kind what it names
   * @param padLeft whether a space is kept before it
   * @param padRight whether a space is kept after it
   */
  public record Hint(Pos at, String label, HintKind kind, boolean padLeft, boolean padRight) {
    public Hint {
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(kind, "kind");
      label = label.replaceAll("[\\t\\r\\n]+", " ");
    }
  }

  /**
   * A stretch of a line a server classed ({@code textDocument/semanticTokens}): what the name there
   * is.
   *
   * @param line its line
   * @param character where it starts in the line
   * @param length how many characters it covers, on that line
   * @param type its type, as the server's legend names it ({@code "parameter"})
   * @param modifiers its modifiers, as the legend names them, in the legend's order
   */
  public record Token(int line, int character, int length, String type, List<String> modifiers) {
    public Token {
      Objects.requireNonNull(type, "type");
      modifiers = List.copyOf(modifiers);
      if (line < 0 || character < 0 || length < 0) {
        throw new IllegalArgumentException("bad token " + line + ":" + character + "+" + length);
      }
    }
  }

  /**
   * The tokens of a server's answer: {@code data} is five numbers a token, relative to the token
   * before (lines apart; then, on the same line, characters apart, else the start), its length, its
   * type and its modifiers as bits, both indices in the server's legend ({@code types}, {@code
   * modifiers}). A token whose type the legend lacks is left out, a modifier bit past the legend is
   * ignored, and numbers short of a whole token at the end are. Laws ({@code LspTokensLawsTest}):
   * {@link #encodeTokens} then this gives back sorted tokens of the legend; this then {@code
   * encodeTokens} gives back data whose types and modifiers are in the legend.
   */
  public static List<Token> tokens(int[] data, List<String> types, List<String> modifiers) {
    var out = new ArrayList<Token>(data.length / 5);
    var sets = new HashMap<Integer, List<String>>();
    int line = 0;
    int character = 0;
    for (int i = 0; i + 4 < data.length; i += 5) {
      if (data[i] != 0) {
        line += data[i];
        character = data[i + 1];
      } else {
        character += data[i + 1];
      }
      int type = data[i + 3];
      if (type < 0 || type >= types.size() || data[i + 2] < 0 || line < 0 || character < 0) {
        continue;
      }
      int bits = data[i + 4];
      var mods =
          sets.computeIfAbsent(
              bits,
              b -> {
                var named = new ArrayList<String>();
                for (int k = 0; k < modifiers.size() && k < 32; k++) {
                  if ((b & (1 << k)) != 0) {
                    named.add(modifiers.get(k));
                  }
                }
                return List.copyOf(named);
              });
      out.add(new Token(line, character, data[i + 2], types.get(type), mods));
    }
    return out;
  }

  /**
   * The protocol's data for {@code tokens}, sorted by place, with types and modifiers of the
   * legend.
   */
  public static int[] encodeTokens(List<Token> tokens, List<String> types, List<String> modifiers) {
    var out = new int[tokens.size() * 5];
    int line = 0;
    int character = 0;
    for (int i = 0; i < tokens.size(); i++) {
      var t = tokens.get(i);
      out[i * 5] = t.line() - line;
      out[i * 5 + 1] = t.line() == line ? t.character() - character : t.character();
      out[i * 5 + 2] = t.length();
      out[i * 5 + 3] = types.indexOf(t.type());
      int bits = 0;
      for (var m : t.modifiers()) {
        bits |= 1 << modifiers.indexOf(m);
      }
      out[i * 5 + 4] = bits;
      line = t.line();
      character = t.character();
    }
    return out;
  }

  /**
   * A server asks the editor to change files (while it runs a command, say). {@code sent} is the
   * text of each open document as the server last had it: the edit is for those texts.
   */
  public record ApplyEdit(String label, WorkspaceEdit edit, Map<Path, String> sent)
      implements Event {
    public ApplyEdit {
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(edit, "edit");
      sent = Map.copyOf(sent);
    }

    /** An edit of which texts the server had is not known: the texts now are what it is for. */
    public ApplyEdit(String label, WorkspaceEdit edit) {
      this(label, edit, Map.of());
    }
  }
}
