package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The places a language server answered with (every use of a symbol, the callers of a function, the
 * several definitions of a name, the problems found), shown as a results tab in the editor area:
 * the places grouped by file, each with the lines around it.
 *
 * <p>Pure data and pure functions: the grouping, the order of the groups, the excerpts, the filter,
 * the walk from one place to the next, the bounds. Reading the files' lines is a performer's, which
 * hands {@link #loaded} a reader.
 */
public final class References {

  private References() {}

  /** The most references a results tab draws. */
  public static final int MAX_HITS = 2_000;

  /** The most files a results tab draws. */
  public static final int MAX_FILES = 300;

  /** The most places kept from one answer; more are counted and dropped. */
  public static final int MAX_LOADED = 20_000;

  /** The most files whose text is read for one answer. */
  public static final int MAX_READ = 400;

  /** The lines of context an excerpt shows above and below a reference. */
  public static final int CONTEXT = 2;

  /**
   * A list of at most this many places that are a choice (several definitions) opens as a popup at
   * the caret.
   */
  public static final int POPUP_MAX = 8;

  /** The most places the usages popup draws; the header says how many more there are. */
  public static final int USAGES_MAX = 100;

  /** Where an answer is shown. */
  public enum Where {
    /** A results tab. */
    TAB,
    /** A popup at the caret when the places are a short choice, else a results tab. */
    CHOICE,
    /** The usages popup at the caret, whatever the count; its header opens the results tab. */
    USAGES
  }

  /** What was asked. */
  public enum Kind {
    REFERENCES("References"),
    INCOMING("Incoming calls"),
    OUTGOING("Outgoing calls"),
    PLACES("Places"),
    PROBLEMS("Problems");

    private final String label;

    Kind(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  /**
   * The question a results tab answers, kept so it can be asked again.
   *
   * @param kind what kind of places
   * @param noun one of them, in the singular ({@code reference}, {@code incoming call}, {@code
   *     definition})
   * @param title what the tab is called before the symbol ({@code References}, {@code Definitions})
   * @param symbol the name asked about, or ""
   * @param file the file the question was asked in
   * @param at where in it
   */
  public record Query(Kind kind, String noun, String title, String symbol, Path file, Lsp.Pos at) {
    public Query {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(noun, "noun");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(symbol, "symbol");
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(at, "at");
    }

    /** What the tab says: {@code References: EzyPacket}. */
    public String tab() {
      return symbol.isEmpty() ? title : title + ": " + symbol;
    }

    /** Whether the server can be asked again. */
    public boolean refreshable() {
      return kind != Kind.PLACES && kind != Kind.PROBLEMS;
    }

    /** {@code n} of them as a count: {@code 1 reference}, {@code 12 incoming calls}. */
    public String count(int n) {
      return n + " " + (n == 1 ? noun : plural(noun));
    }
  }

  /** {@code noun} in the plural. */
  public static String plural(String noun) {
    return noun.endsWith("y") ? noun.substring(0, noun.length() - 1) + "ies" : noun + "s";
  }

  /**
   * One place: where in a file, and for a call the name of the function.
   *
   * @param file the file
   * @param span the range
   * @param name the function's name for a call, else ""
   * @param problem the problem a server found there, in a list of problems
   */
  public record Hit(Path file, Lsp.Span span, String name, Optional<Lsp.Diagnostic> problem) {
    public Hit {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(span, "span");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(problem, "problem");
    }

    /** A place that is not a problem. */
    public Hit(Path file, Lsp.Span span, String name) {
      this(file, span, name, Optional.empty());
    }

    /** The place of {@code problem} in {@code file}. */
    public static Hit of(Path file, Lsp.Diagnostic problem) {
      return new Hit(file, problem.span(), "", Optional.of(problem));
    }

    /** The first line, from 0. */
    public int line() {
      return span.start().line();
    }

    /** The last line, from 0. */
    public int endLine() {
      return Math.max(line(), span.end().line());
    }

    /** A hit of a place. */
    public static Hit of(Lsp.Location at) {
      return new Hit(at.file(), at.span(), "");
    }
  }

  /** The places of one file, in the order they are in it. */
  public record Group(Path file, List<Hit> hits) {
    public Group {
      hits = List.copyOf(hits);
    }
  }

  /**
   * Lines {@code from} (included) to {@code to} (excluded) of a file, shown together, with the
   * references in them.
   */
  public record Chunk(int from, int to, List<Hit> hits) {
    public Chunk {
      hits = List.copyOf(hits);
    }

    public int lines() {
      return to - from;
    }
  }

  /** What a command read: the places and the lines of their files. */
  public record Loaded(List<Hit> hits, Map<Path, List<String>> texts, int found) {
    public Loaded {
      hits = List.copyOf(hits);
      texts = Map.copyOf(texts);
    }
  }

  /**
   * The severity choices of the Problems tab, with informational diagnostics and hints grouped as
   * notes.
   */
  public enum SeverityFilter {
    ALL,
    ERRORS,
    WARNINGS,
    NOTES;

    /** Whether a problem of {@code severity} is shown. */
    public boolean matches(Lsp.Severity severity) {
      return switch (this) {
        case ALL -> true;
        case ERRORS -> severity == Lsp.Severity.ERROR;
        case WARNINGS -> severity == Lsp.Severity.WARNING;
        case NOTES -> severity == Lsp.Severity.INFO || severity == Lsp.Severity.HINT;
      };
    }
  }

  /** The text and severity criteria applied together to a results tab. */
  public record Narrowing(String text, SeverityFilter severity) {
    public Narrowing {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(severity, "severity");
    }

    /** Nothing narrowed. */
    public static final Narrowing NONE = new Narrowing("", SeverityFilter.ALL);

    public boolean active() {
      return !text.isBlank() || severity != SeverityFilter.ALL;
    }
  }

  /**
   * A results tab's state.
   *
   * @param query what was asked
   * @param groups the places by file, in the order they are shown, every one found (up to {@link
   *     #MAX_LOADED})
   * @param found how many places the server named, before the cap
   * @param texts the lines of each file with places
   * @param root the folder paths are shown relative to
   * @param origin the tab the question was asked in, which Escape goes back to
   * @param folded the files whose group is closed
   * @param narrowing the text and severity filters
   * @param context the lines of context above and below each place: 0 is the compact list
   * @param selected the place the keyboard is on
   * @param loading the server is being asked again
   * @param ask counts requests to focus the filter field
   */
  public record View(
      Query query,
      List<Group> groups,
      int found,
      Map<Path, List<String>> texts,
      Path root,
      Optional<Path> origin,
      Set<Path> folded,
      Narrowing narrowing,
      int context,
      Optional<Hit> selected,
      boolean loading,
      int ask) {
    public View {
      Objects.requireNonNull(query, "query");
      groups = List.copyOf(groups);
      texts = Map.copyOf(texts);
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(origin, "origin");
      folded = Set.copyOf(folded);
      Objects.requireNonNull(narrowing, "narrowing");
      Objects.requireNonNull(selected, "selected");
    }

    /** The tab for {@code loaded}: every group open, the first place selected. */
    public static View of(Query query, Loaded loaded, Path root, Optional<Path> origin) {
      var groups = group(loaded.hits(), query.file(), root);
      var first = groups.stream().flatMap(g -> g.hits().stream()).findFirst();
      return new View(
          query,
          groups,
          loaded.found(),
          loaded.texts(),
          root,
          origin,
          Set.of(),
          Narrowing.NONE,
          CONTEXT,
          first,
          false,
          0);
    }

    /**
     * This tab with the answer {@code loaded} to the same question, keeping the folds, the filter
     * and the place.
     */
    public View reloaded(Loaded loaded) {
      return reloaded(query, loaded, origin);
    }

    /** The same results from another place, with its source editor and fresh excerpts. */
    public View reloaded(Query asked, Loaded loaded, Optional<Path> from) {
      var fresh = group(loaded.hits(), asked.file(), root);
      var files = fresh.stream().map(Group::file).collect(Collectors.toSet());
      var still = new HashSet<>(folded);
      still.retainAll(files);
      var next =
          new View(
              asked,
              fresh,
              loaded.found(),
              loaded.texts(),
              root,
              from,
              still,
              narrowing,
              context,
              selected,
              false,
              ask);
      return next.selected(current(next));
    }

    public View folded(Set<Path> f) {
      return new View(
          query, groups, found, texts, root, origin, f, narrowing, context, selected, loading, ask);
    }

    public String filter() {
      return narrowing.text();
    }

    public View filter(String text) {
      return narrowed(new Narrowing(text, narrowing.severity()));
    }

    public View narrowed(Narrowing criteria) {
      var next =
          new View(
              query, groups, found, texts, root, origin, folded, criteria, context, selected,
              loading, ask);
      return next.selected(current(next));
    }

    public View context(int c) {
      return new View(
          query, groups, found, texts, root, origin, folded, narrowing, c, selected, loading, ask);
    }

    public View selected(Optional<Hit> s) {
      return new View(
          query, groups, found, texts, root, origin, folded, narrowing, context, s, loading, ask);
    }

    public View loading(boolean l) {
      return new View(
          query, groups, found, texts, root, origin, folded, narrowing, context, selected, l, ask);
    }

    public View asking() {
      return new View(
          query, groups, found, texts, root, origin, folded, narrowing, context, selected, loading,
          ask + 1);
    }

    /** Every place found, in order. */
    public int size() {
      int n = 0;
      for (var g : groups) {
        n += g.hits().size();
      }
      return n;
    }
  }

  // ---- ordering and grouping
  // ----------------------------------------------------------------------

  /** Whether {@code file} is a test: below a {@code test} folder or named like one. */
  public static boolean isTest(Path file) {
    var name =
        file.getFileName() == null ? "" : file.getFileName().toString().toLowerCase(Locale.ROOT);
    for (var part : file) {
      var p = part.toString().toLowerCase(Locale.ROOT);
      if (p.equals("test")
          || p.equals("tests")
          || p.equals("__tests__")
          || p.equals("spec")
          || p.equals("specs")) {
        return true;
      }
    }
    return name.contains("test")
        && (name.endsWith("test.java")
            || name.endsWith("tests.java")
            || name.endsWith("_test.go")
            || name.endsWith(".test.ts")
            || name.endsWith(".spec.ts")
            || name.endsWith(".test.js")
            || name.startsWith("test_")
            || name.endsWith("_test.py")
            || name.endsWith("test.kt")
            || name.endsWith("test.scala")
            || name.endsWith("_test.rs"));
  }

  /**
   * How {@code file} is written in a list: relative to {@code root} when it is inside, a library
   * file by its label.
   */
  public static String shown(Path root, Path file) {
    if (LibraryPaths.holds(file)) {
      return LibraryPaths.label(file);
    }
    var abs = file.toAbsolutePath().normalize();
    return abs.startsWith(root.toAbsolutePath().normalize())
        ? root.toAbsolutePath().normalize().relativize(abs).toString()
        : abs.toString();
  }

  /**
   * {@code hits} by file, in the order they are shown: the file the question came from first, then
   * the code before the tests, then by path; in a file by position, each place once.
   */
  public static List<Group> group(List<Hit> hits, Path current, Path root) {
    var byFile = new LinkedHashMap<Path, List<Hit>>();
    for (var h : hits) {
      byFile.computeIfAbsent(h.file(), _ -> new ArrayList<>()).add(h);
    }
    var order =
        Comparator.<Path>comparingInt(f -> f.equals(current) ? 0 : 1)
            .thenComparingInt(f -> isTest(f) ? 1 : 0)
            .thenComparing(f -> shown(root, f))
            .thenComparing(Path::toString);
    var position =
        Comparator.<Hit>comparingInt(Hit::line)
            .thenComparingInt(h -> h.span().start().character())
            .thenComparingInt(h -> h.span().end().line())
            .thenComparingInt(h -> h.span().end().character());
    var out = new ArrayList<Group>();
    for (var file : byFile.keySet().stream().sorted(order).toList()) {
      out.add(new Group(file, byFile.get(file).stream().distinct().sorted(position).toList()));
    }
    return out;
  }

  /**
   * Every problem of {@code problems} as a place, the files in path order and each file's in the
   * order the server gave them; {@link #group} orders them by position.
   */
  public static List<Hit> problems(Map<Path, List<Lsp.Diagnostic>> problems) {
    var out = new ArrayList<Hit>();
    for (var file : problems.keySet().stream().sorted().toList()) {
      for (var p : problems.get(file)) {
        out.add(Hit.of(file, p));
      }
    }
    return out;
  }

  // ---- excerpts
  // -----------------------------------------------------------------------------------

  /**
   * The chunks of lines that show {@code hits} (in line order) of a file of {@code lineCount} lines
   * with {@code context} lines around each: a chunk that touches or overlaps the one before it
   * joins it. With no context every line with a place is a chunk of its own, so a compact list is
   * one row a line.
   */
  public static List<Chunk> chunks(List<Hit> hits, int lineCount, int context) {
    var out = new ArrayList<Chunk>();
    int last = Math.max(1, lineCount);
    for (var h : hits) {
      int from = Math.max(0, h.line() - context);
      int to = Math.min(last, h.endLine() + context + 1);
      if (to <= from) { // a place past the end of the text the file has now
        from = Math.max(0, last - 1);
        to = last;
      }
      if (!out.isEmpty()) {
        var before = out.getLast();
        boolean joins = context == 0 ? from < before.to() : from <= before.to();
        if (joins) {
          var all = new ArrayList<>(before.hits());
          all.add(h);
          out.set(out.size() - 1, new Chunk(before.from(), Math.max(before.to(), to), all));
          continue;
        }
      }
      out.add(new Chunk(from, to, List.of(h)));
    }
    return out;
  }

  /**
   * {@code chunks} with those that touch or overlap joined: what {@link #chunks} makes is already
   * joined.
   */
  public static List<Chunk> merged(List<Chunk> chunks, boolean touching) {
    var out = new ArrayList<Chunk>();
    for (var c : chunks) {
      if (!out.isEmpty()
          && (touching ? c.from() <= out.getLast().to() : c.from() < out.getLast().to())) {
        var before = out.getLast();
        var all = new ArrayList<>(before.hits());
        all.addAll(c.hits());
        out.set(out.size() - 1, new Chunk(before.from(), Math.max(before.to(), c.to()), all));
      } else {
        out.add(c);
      }
    }
    return out;
  }

  /**
   * The number of lines of {@code file}'s text in {@code v}, or what its places need when it is not
   * known.
   */
  public static int lineCount(View v, Group g) {
    var lines = v.texts().get(g.file());
    if (lines != null) {
      return lines.size();
    }
    int most = 0;
    for (var h : g.hits()) {
      most = Math.max(most, h.endLine() + 1);
    }
    return most;
  }

  // ---- what is shown
  // -----------------------------------------------------------------------------

  /**
   * The groups a results tab draws.
   *
   * @param groups the groups that match the filter, cut to the bounds
   * @param hits the places in them
   * @param matching the places that match the filter, cut or not
   * @param matchingFiles the files that match, cut or not
   */
  public record Shown(List<Group> groups, int hits, int matching, int matchingFiles) {
    public Shown {
      groups = List.copyOf(groups);
    }

    public int files() {
      return groups.size();
    }

    /** More places match than are drawn. */
    public boolean more() {
      return hits < matching || groups.size() < matchingFiles;
    }
  }

  /** The words of {@code filter}, lower case. */
  public static List<String> words(String filter) {
    var out = new ArrayList<String>();
    for (var w : filter.strip().toLowerCase(Locale.ROOT).split("\\s+")) {
      if (!w.isEmpty()) {
        out.add(w);
      }
    }
    return out;
  }

  /**
   * Whether a place's path or its line holds every one of {@code words}, the line being {@code
   * line}.
   */
  public static boolean matches(List<String> words, String path, String line) {
    if (words.isEmpty()) {
      return true;
    }
    var hay = (path + "\n" + line).toLowerCase(Locale.ROOT);
    for (var w : words) {
      if (!hay.contains(w)) {
        return false;
      }
    }
    return true;
  }

  /**
   * The groups of {@code v} narrowed by its filter and cut to {@link #MAX_FILES} files and {@link
   * #MAX_HITS} places.
   */
  public static Shown shown(View v) {
    var words = words(v.filter());
    var severity = v.narrowing().severity();
    boolean active = v.narrowing().active();
    var out = new ArrayList<Group>();
    int matching = 0;
    int files = 0;
    int drawn = 0;
    for (var g : v.groups()) {
      var path = shown(v.root(), g.file());
      var lines = v.texts().get(g.file());
      var keep =
          !active
              ? g.hits()
              : g.hits().stream()
                  .filter(h ->
                      severity == SeverityFilter.ALL
                          || h.problem().filter(p -> severity.matches(p.severity())).isPresent())
                  .filter(h ->
                      words.isEmpty()
                          || matches(
                              words,
                              path,
                              (lines != null && h.line() < lines.size() ? lines.get(h.line()) : "")
                                  + h.problem().map(p -> "\n" + p.message()).orElse("")))
                  .toList();
      if (keep.isEmpty()) {
        continue;
      }
      matching += keep.size();
      files++;
      if (out.size() < MAX_FILES && drawn < MAX_HITS) {
        var take = keep.size() <= MAX_HITS - drawn ? keep : keep.subList(0, MAX_HITS - drawn);
        out.add(
            take == g.hits()
                ? g
                : new Group(g.file(), take)); // the group itself while nothing is left out
        drawn += take.size();
      }
    }
    return new Shown(out, drawn, matching, files);
  }

  /**
   * The places the keyboard walks through: those drawn, and of a closed group its first place
   * alone, standing for the group's header (so ← and → can open it again, and ↑ and ↓ pass it).
   */
  public static List<Hit> navigable(Shown s, Set<Path> folded) {
    var out = new ArrayList<Hit>();
    for (var g : s.groups()) {
      if (folded.contains(g.file())) {
        out.add(g.hits().getFirst());
      } else {
        out.addAll(g.hits());
      }
    }
    return out;
  }

  /** {@link #navigable(Shown, Set)} of {@code v}. */
  public static List<Hit> navigable(View v) {
    return navigable(shown(v), v.folded());
  }

  /**
   * The place {@code delta} steps after {@code from} in {@code walk}, wrapping round; with none
   * selected, forward starts at the first and back at the last.
   */
  public static Optional<Hit> step(List<Hit> walk, Optional<Hit> from, int delta) {
    if (walk.isEmpty()) {
      return Optional.empty();
    }
    int at = from.map(walk::indexOf).orElse(-1);
    if (at < 0) {
      return Optional.of(delta >= 0 ? walk.getFirst() : walk.getLast());
    }
    return Optional.of(walk.get(Math.floorMod(at + delta, walk.size())));
  }

  /** The place the keyboard is on if it is still there, else the first. */
  public static Optional<Hit> current(View v) {
    var walk = navigable(v);
    return v.selected().filter(walk::contains).or(() -> walk.stream().findFirst());
  }

  // ---- the popup of a short choice
  // ------------------------------------------------------------------

  /**
   * A list of places to choose from, over the caret: several definitions, or every use of a symbol
   * ({@code usages}).
   *
   * @param query what was asked
   * @param hits the places, grouped as {@link #group} orders them
   * @param texts the lines of their files
   * @param root what paths are shown relative to
   * @param typed the filter typed in the popup
   * @param selected the chosen row of {@link #drawn}
   * @param usages whether it is the usages popup: at most {@link #USAGES_MAX} rows, grouped by
   *     file, and a way to the results tab
   * @param origin the document the question was asked in
   * @param found how many places the server answered with, more than {@code hits} when some were
   *     dropped
   */
  public record Choice(
      Query query,
      List<Hit> hits,
      Map<Path, List<String>> texts,
      Path root,
      String typed,
      int selected,
      boolean usages,
      Optional<Path> origin,
      int found) {
    public Choice {
      hits = List.copyOf(hits);
      texts = Map.copyOf(texts);
    }

    /** A short choice of {@code hits}. */
    public Choice(
        Query query,
        List<Hit> hits,
        Map<Path, List<String>> texts,
        Path root,
        String typed,
        int selected) {
      this(query, hits, texts, root, typed, selected, false, Optional.empty(), hits.size());
    }

    /** The places that hold every word typed, in the order given. */
    public List<Hit> rows() {
      var words = words(typed);
      return hits.stream()
          .filter(h -> matches(words, shown(root, h.file()), lineOf(texts, h)))
          .toList();
    }

    /** The rows drawn: every one of a short choice, the first {@link #USAGES_MAX} of usages. */
    public Bounded drawn() {
      return bounded(rows(), usages ? USAGES_MAX : Integer.MAX_VALUE);
    }

    public Choice typed(String t) {
      return new Choice(query, hits, texts, root, t, 0, usages, origin, found);
    }

    public Choice moved(int delta) {
      int n = drawn().hits().size();
      return new Choice(
          query,
          hits,
          texts,
          root,
          typed,
          n == 0 ? 0 : Math.floorMod(selected + delta, n),
          usages,
          origin,
          found);
    }

    /** What the results tab of the same answer shows. */
    public Loaded loaded() {
      return new Loaded(hits, texts, found);
    }
  }

  /**
   * The first places of a list, cut into runs of one file each.
   *
   * @param groups the runs, in the list's order
   * @param more how many places were left out
   */
  public record Bounded(List<Group> groups, int more) {
    public Bounded {
      groups = List.copyOf(groups);
    }

    /** The places kept, in order. */
    public List<Hit> hits() {
      var out = new ArrayList<Hit>();
      for (var g : groups) {
        out.addAll(g.hits());
      }
      return out;
    }
  }

  /**
   * The first {@code max} of {@code rows}, each run of places in one file a group, and how many
   * were left out. Pure. Laws ({@code ReferencesLawsTest}): the groups' places are the first {@code
   * min(n, max)} rows in order; the kept and the left out make {@code n}; neighbouring groups are
   * of different files; rows grouped by {@link #group} give each file one group.
   */
  public static Bounded bounded(List<Hit> rows, int max) {
    int kept = Math.min(rows.size(), Math.max(0, max));
    var groups = new ArrayList<Group>();
    int start = 0;
    for (int i = 1; i <= kept; i++) {
      if (i == kept || !rows.get(i).file().equals(rows.get(start).file())) {
        groups.add(new Group(rows.get(start).file(), rows.subList(start, i)));
        start = i;
      }
    }
    return new Bounded(groups, rows.size() - kept);
  }

  /**
   * A line cut around a place: the text before it, the place's own text and the text after.
   *
   * @param before what comes before, its start cut behind an ellipsis when long
   * @param name the place's text on its first line
   * @param after what follows it on that line
   */
  public record Marked(String before, String name, String after) {
    public Marked {
      Objects.requireNonNull(before, "before");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(after, "after");
    }
  }

  /**
   * {@code line}, the line of {@code h}, without its white space at both ends, cut at the place: at
   * most {@code context} characters of what comes before it, after an ellipsis. Pure. Laws ({@code
   * ReferencesLawsTest}): when nothing before is cut the three parts make the stripped line; the
   * name is the span's text on its first line, clipped to the line.
   */
  public static Marked marked(String line, Hit h, int context) {
    int lead = line.length() - line.stripLeading().length();
    var text = line.strip();
    int n = text.length();
    int from = Math.clamp(h.span().start().character() - lead, 0, n);
    int to =
        h.span().end().line() == h.line()
            ? Math.clamp(h.span().end().character() - lead, from, n)
            : n;
    var before = text.substring(0, from);
    if (before.length() > context) {
      before = "\u2026" + before.substring(before.length() - Math.max(0, context));
    }
    return new Marked(before, text.substring(from, to), text.substring(to));
  }

  /** The text of the line of {@code h}, or "". */
  public static String lineOf(Map<Path, List<String>> texts, Hit h) {
    var lines = texts.get(h.file());
    return lines != null && h.line() < lines.size() ? lines.get(h.line()) : "";
  }

  // ---- messages
  // -----------------------------------------------------------------------------------
  /**
   * The places as hits, each file's lines as {@code read} gives them (an open file as it is edited,
   * else from disk, else none): in the order the groups come, at most {@link #MAX_READ} files, at
   * most {@link #MAX_LOADED} places kept. Pure in {@code read}.
   */
  public static Loaded loaded(
      List<Hit> places, Query query, Path root, Function<Path, Optional<String>> read) {
    var distinct = places.stream().distinct().toList();
    var kept = distinct.size() <= MAX_LOADED ? distinct : distinct.subList(0, MAX_LOADED);
    var texts = new HashMap<Path, List<String>>();
    int count = 0;
    for (var g : group(kept, query.file(), root)) {
      if (count >= MAX_READ) {
        break;
      }
      count++;
      read.apply(g.file()).ifPresent(text -> texts.put(g.file(), text.lines().toList()));
    }
    return new Loaded(kept, texts, distinct.size());
  }

  /** The hits of {@code places}. */
  public static List<Hit> hits(List<Lsp.Location> places) {
    return places.stream().map(Hit::of).toList();
  }

  /** The hits of {@code calls}: each place is the function, named. */
  public static List<Hit> calls(List<Lsp.Call> calls) {
    return calls.stream().map(c -> new Hit(c.at().file(), c.at().span(), c.name())).toList();
  }

  /** {@code noun} in the plural, its first letter upper case: {@code Definitions}. */
  public static String title(String noun) {
    var plural = plural(noun);
    return Character.toUpperCase(plural.charAt(0)) + plural.substring(1);
  }
}
