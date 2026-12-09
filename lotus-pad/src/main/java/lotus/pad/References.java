package lotus.pad;

import java.io.IOException;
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
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.api.TextRange;
import lotus.kit.Kit;
import lotus.pad.files.Disk;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Library;
import lotus.pad.lsp.Lsp;

/**
 * The places a language server answered with (every use of a symbol, the callers of a function, the
 * several definitions of a name), shown the way Zed's multibuffer and JetBrains' Find window show
 * them: a tab in the editor area, the places grouped by file, each with the lines around it.
 *
 * <p>Everything here is pure data and pure functions: the grouping, the order of the groups, the
 * excerpts, the filter, the walk from one reference to the next, the bounds. The view is {@link
 * ReferencesView}; the only effect is {@link #load}, which a command runs.
 */
final class References {

  private References() {}

  /** The most references a results tab draws. */
  static final int MAX_HITS = 2_000;

  /** The most files a results tab draws. */
  static final int MAX_FILES = 300;

  /** The most places kept from one answer; more are counted and dropped. */
  static final int MAX_LOADED = 20_000;

  /** The most files whose text is read for one answer. */
  static final int MAX_READ = 400;

  /** The lines of context an excerpt shows above and below a reference. */
  static final int CONTEXT = 2;

  /**
   * A list of at most this many places that are a choice (several definitions) opens as a popup at
   * the caret.
   */
  static final int POPUP_MAX = 8;

  /** The most places the usages popup draws; the header says how many more there are. */
  static final int USAGES_MAX = 100;

  /** Where an answer is shown. */
  enum Where {
    /** A results tab. */
    TAB,
    /** A popup at the caret when the places are a short choice, else a results tab. */
    CHOICE,
    /** The usages popup at the caret, whatever the count; its header opens the results tab. */
    USAGES
  }

  /** What was asked. */
  enum Kind {
    REFERENCES("References"),
    INCOMING("Incoming calls"),
    OUTGOING("Outgoing calls"),
    PLACES("Places"),
    PROBLEMS("Problems");

    private final String label;

    Kind(String label) {
      this.label = label;
    }

    String label() {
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
  record Query(Kind kind, String noun, String title, String symbol, Path file, Lsp.Pos at) {
    Query {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(noun, "noun");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(symbol, "symbol");
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(at, "at");
    }

    /** What the tab says: {@code References: EzyPacket}. */
    String tab() {
      return symbol.isEmpty() ? title : title + ": " + symbol;
    }

    /** Whether the server can be asked again. */
    boolean refreshable() {
      return kind != Kind.PLACES && kind != Kind.PROBLEMS;
    }

    /** {@code n} of them as a count: {@code 1 reference}, {@code 12 incoming calls}. */
    String count(int n) {
      return n + " " + (n == 1 ? noun : plural(noun));
    }
  }

  /** {@code noun} in the plural. */
  static String plural(String noun) {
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
  record Hit(Path file, Lsp.Span span, String name, Optional<Lsp.Diagnostic> problem) {
    Hit {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(span, "span");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(problem, "problem");
    }

    /** A place that is not a problem. */
    Hit(Path file, Lsp.Span span, String name) {
      this(file, span, name, Optional.empty());
    }

    /** The place of {@code problem} in {@code file}. */
    static Hit of(Path file, Lsp.Diagnostic problem) {
      return new Hit(file, problem.span(), "", Optional.of(problem));
    }

    /** The first line, from 0. */
    int line() {
      return span.start().line();
    }

    /** The last line, from 0. */
    int endLine() {
      return Math.max(line(), span.end().line());
    }

    /** A hit of a place. */
    static Hit of(Lsp.Location at) {
      return new Hit(at.file(), at.span(), "");
    }
  }

  /** The places of one file, in the order they are in it. */
  record Group(Path file, List<Hit> hits) {
    Group {
      hits = List.copyOf(hits);
    }
  }

  /**
   * Lines {@code from} (included) to {@code to} (excluded) of a file, shown together, with the
   * references in them.
   */
  record Chunk(int from, int to, List<Hit> hits) {
    Chunk {
      hits = List.copyOf(hits);
    }

    int lines() {
      return to - from;
    }
  }

  /** What a command read: the places and the lines of their files. */
  record Loaded(List<Hit> hits, Map<Path, List<String>> texts, int found) {
    Loaded {
      hits = List.copyOf(hits);
      texts = Map.copyOf(texts);
    }
  }

  /**
   * The file and tab to show once a file that was asked to open arrives: it goes beside the
   * results.
   */
  record Pending(Path file, int leaf) {}

  /** The place the file beside the results should show, and which time it was asked for. */
  record Peek(Hit hit, int seq) {}

  /** The text and severity criteria applied together to a results tab. */
  record Narrowing(String text, Problems.SeverityFilter severity) {
    Narrowing {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(severity, "severity");
    }

    boolean active() {
      return !text.isBlank() || severity != Problems.SeverityFilter.ALL;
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
   * @param origin the tab the question was asked in, which Escape goes back to; -1 for none
   * @param folded the files whose group is closed
   * @param narrowing the text and severity filters
   * @param context the lines of context above and below each place: 0 is the compact list
   * @param selected the place the keyboard is on
   * @param pending a file asked to open beside the results
   * @param peek the place the file beside the results shows
   * @param seq counts the peeks, so each moves the file beside the results
   * @param loading the server is being asked again
   * @param ask counts requests to focus the filter field
   */
  record View(
      Query query,
      List<Group> groups,
      int found,
      Map<Path, List<String>> texts,
      Path root,
      int origin,
      Set<Path> folded,
      Narrowing narrowing,
      int context,
      Optional<Hit> selected,
      Optional<Pending> pending,
      Optional<Peek> peek,
      int seq,
      boolean loading,
      int ask) {
    View {
      Objects.requireNonNull(query, "query");
      groups = List.copyOf(groups);
      texts = Map.copyOf(texts);
      Objects.requireNonNull(root, "root");
      folded = Set.copyOf(folded);
      Objects.requireNonNull(narrowing, "narrowing");
      Objects.requireNonNull(selected, "selected");
      Objects.requireNonNull(pending, "pending");
      Objects.requireNonNull(peek, "peek");
    }

    /** The tab for {@code loaded}: every group open, the first place selected. */
    static View of(Query query, Loaded loaded, Path root, int origin) {
      var groups = group(loaded.hits(), query.file(), root);
      var first = groups.stream().flatMap(g -> g.hits().stream()).findFirst();
      var narrowing = new Narrowing("", Problems.SeverityFilter.ALL);
      return new View(
          query,
          groups,
          loaded.found(),
          loaded.texts(),
          root,
          origin,
          Set.of(),
          narrowing,
          CONTEXT,
          first,
          Optional.empty(),
          Optional.empty(),
          0,
          false,
          0);
    }

    /**
     * This tab with the answer {@code loaded} to the same question, keeping the folds, the filter
     * and the place.
     */
    View reloaded(Loaded loaded) {
      return reloaded(query, loaded, origin);
    }

    /** The same results from another place, with its source editor and fresh excerpts. */
    View reloaded(Query asked, Loaded loaded, int from) {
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
              pending,
              peek,
              seq,
              false,
              ask);
      return next.selected(current(next));
    }

    View folded(Set<Path> f) {
      return new View(
          query, groups, found, texts, root, origin, f, narrowing, context, selected, pending, peek,
          seq, loading, ask);
    }

    String filter() {
      return narrowing.text();
    }

    View filter(String text) {
      return narrowed(new Narrowing(text, narrowing.severity()));
    }

    View narrowed(Narrowing criteria) {
      var next =
          new View(
              query, groups, found, texts, root, origin, folded, criteria, context, selected,
              pending, peek, seq, loading, ask);
      return next.selected(current(next));
    }

    View context(int c) {
      return new View(
          query, groups, found, texts, root, origin, folded, narrowing, c, selected, pending, peek,
          seq, loading, ask);
    }

    View selected(Optional<Hit> s) {
      return new View(
          query, groups, found, texts, root, origin, folded, narrowing, context, s, pending, peek,
          seq, loading, ask);
    }

    View pending(Optional<Pending> p) {
      return new View(
          query, groups, found, texts, root, origin, folded, narrowing, context, selected, p, peek,
          seq, loading, ask);
    }

    /** Looking at {@code hit} beside the results: the next peek. */
    View peeked(Hit hit) {
      return new View(
          query,
          groups,
          found,
          texts,
          root,
          origin,
          folded,
          narrowing,
          context,
          Optional.of(hit),
          pending,
          Optional.of(new Peek(hit, seq + 1)),
          seq + 1,
          loading,
          ask);
    }

    View loading(boolean l) {
      return new View(
          query, groups, found, texts, root, origin, folded, narrowing, context, selected, pending,
          peek, seq, l, ask);
    }

    View asking() {
      return new View(
          query, groups, found, texts, root, origin, folded, narrowing, context, selected, pending,
          peek, seq, loading, ask + 1);
    }

    /** Every place found, in order. */
    int size() {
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
  static boolean isTest(Path file) {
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
  static String shown(Path root, Path file) {
    if (Library.holds(file)) {
      return Library.label(file);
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
  static List<Group> group(List<Hit> hits, Path current, Path root) {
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
  static List<Hit> problems(Map<Path, List<Lsp.Diagnostic>> problems) {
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
  static List<Chunk> chunks(List<Hit> hits, int lineCount, int context) {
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
  static List<Chunk> merged(List<Chunk> chunks, boolean touching) {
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
  static int lineCount(View v, Group g) {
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
  record Shown(List<Group> groups, int hits, int matching, int matchingFiles) {
    Shown {
      groups = List.copyOf(groups);
    }

    int files() {
      return groups.size();
    }

    /** More places match than are drawn. */
    boolean more() {
      return hits < matching || groups.size() < matchingFiles;
    }
  }

  /** The words of {@code filter}, lower case. */
  static List<String> words(String filter) {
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
  static boolean matches(List<String> words, String path, String line) {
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
  static Shown shown(View v) {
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
                      severity == Problems.SeverityFilter.ALL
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
  static List<Hit> navigable(Shown s, Set<Path> folded) {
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
  static List<Hit> navigable(View v) {
    return navigable(shown(v), v.folded());
  }

  /**
   * The place {@code delta} steps after {@code from} in {@code walk}, wrapping round; with none
   * selected, forward starts at the first and back at the last.
   */
  static Optional<Hit> step(List<Hit> walk, Optional<Hit> from, int delta) {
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
  static Optional<Hit> current(View v) {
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
  record Choice(
      Query query,
      List<Hit> hits,
      Map<Path, List<String>> texts,
      Path root,
      String typed,
      int selected,
      boolean usages,
      int origin,
      int found) {
    Choice {
      hits = List.copyOf(hits);
      texts = Map.copyOf(texts);
    }

    /** A short choice of {@code hits}. */
    Choice(
        Query query,
        List<Hit> hits,
        Map<Path, List<String>> texts,
        Path root,
        String typed,
        int selected) {
      this(query, hits, texts, root, typed, selected, false, -1, hits.size());
    }

    /** The places that hold every word typed, in the order given. */
    List<Hit> rows() {
      var words = words(typed);
      return hits.stream()
          .filter(h -> matches(words, shown(root, h.file()), lineOf(texts, h)))
          .toList();
    }

    /** The rows drawn: every one of a short choice, the first {@link #USAGES_MAX} of usages. */
    Bounded drawn() {
      return bounded(rows(), usages ? USAGES_MAX : Integer.MAX_VALUE);
    }

    Choice typed(String t) {
      return new Choice(query, hits, texts, root, t, 0, usages, origin, found);
    }

    Choice moved(int delta) {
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
    Loaded loaded() {
      return new Loaded(hits, texts, found);
    }
  }

  /**
   * The first places of a list, cut into runs of one file each.
   *
   * @param groups the runs, in the list's order
   * @param more how many places were left out
   */
  record Bounded(List<Group> groups, int more) {
    Bounded {
      groups = List.copyOf(groups);
    }

    /** The places kept, in order. */
    List<Hit> hits() {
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
  static Bounded bounded(List<Hit> rows, int max) {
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
  record Marked(String before, String name, String after) {
    Marked {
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
  static Marked marked(String line, Hit h, int context) {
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
  static String lineOf(Map<Path, List<String>> texts, Hit h) {
    var lines = texts.get(h.file());
    return lines != null && h.line() < lines.size() ? lines.get(h.line()) : "";
  }

  // ---- messages
  // -----------------------------------------------------------------------------------

  /** How a place is followed. */
  enum How {
    /**
     * The arrows on the list: shown beside the results in the preview tab, the keyboard stays on
     * the list.
     */
    PEEK,
    /**
     * A click or Enter: opened in a tab of the results' own pane, the editor takes the keyboard.
     */
    OPEN,
    /**
     * A click with the command key, ⌘Enter or the menu: opened in the pane beside, the editor takes
     * the keyboard.
     */
    SIDE
  }

  /** Messages of the results tabs and the choice popup. */
  sealed interface Msg extends Pad.Msg
      permits Found,
          Refresh,
          Refreshed,
          Fold,
          FoldAll,
          FoldSelected,
          Filter,
          FilterSeverity,
          Context,
          TogglePin,
          Select,
          Enter,
          Read,
          Move,
          Go,
          Escape,
          FocusFilter,
          ChoiceText,
          ChoiceMove,
          ChoiceEnter,
          ChoicePick,
          ChoiceTab {}

  /** The server answered, and the files were read; {@code where} says where they go. */
  record Found(Query query, int origin, Where where, Result<Loaded> result) implements Msg {}

  /** Ask the server the tab's question again. */
  record Refresh(int tab) implements Msg {}

  /** The answer to {@link Refresh}. */
  record Refreshed(int tab, Result<Loaded> result) implements Msg {}

  /** Close or open the group of {@code file}. */
  record Fold(int tab, Path file) implements Msg {}

  /** Close every group ({@code fold}) or open them all. */
  record FoldAll(int tab, boolean fold) implements Msg {}

  /** Close or open the group of the place the keyboard is on. */
  record FoldSelected(int tab, boolean fold) implements Msg {}

  /** The filter changed. */
  record Filter(int tab, String text) implements Msg {}

  /** Show only problems of the chosen severity. */
  record FilterSeverity(int tab, Problems.SeverityFilter severity) implements Msg {}

  /** Show {@code lines} lines of context. */
  record Context(int tab, int lines) implements Msg {}

  /** Pin the tab, or let the next search replace it. */
  record TogglePin(int tab) implements Msg {}

  /** Follow {@code hit} of tab {@code tab} as {@code how} says. */
  record Select(int tab, Hit hit, How how) implements Msg {}

  /**
   * The file of peek number {@code seq} was read. Only the newest peek is shown: an older answer is
   * dropped, so a key held down never leaves the file of an earlier place beside the results.
   */
  record Read(int tab, int seq, Path file, Result<Disk.Contents> contents) implements Msg {}

  /** Follow the place the keyboard is on. */
  record Enter(int tab, How how) implements Msg {}

  /**
   * Move the keyboard {@code delta} places along the list (and show the place beside the results).
   */
  record Move(int tab, int delta) implements Msg {}

  /**
   * Go to the next ({@code delta} 1) or previous reference of the newest results, from anywhere:
   * beside them when they are shown, else in the shown editor.
   */
  record Go(int delta) implements Msg {}

  /** Back to the editor the results were asked from. */
  record Escape(int tab) implements Msg {}

  /** Put the keyboard in the filter field. */
  record FocusFilter(int tab) implements Msg {}

  /** The filter typed in the choice popup. */
  record ChoiceText(String text) implements Msg {}

  /** The chosen row of the choice popup moved. */
  record ChoiceMove(int delta) implements Msg {}

  /** Follow the chosen row of the choice popup. */
  record ChoiceEnter() implements Msg {}

  /** Follow {@code hit}, a row of the choice popup. */
  record ChoicePick(Hit hit) implements Msg {}

  /** Show the choice popup's places in a results tab instead. */
  record ChoiceTab() implements Msg {}

  /** Messages that keep a popup open. */
  static boolean background(Msg msg) {
    return switch (msg) {
      case Found _, Refreshed _, Read _, ChoiceText _, ChoiceMove _, ChoiceEnter _, ChoiceTab _ ->
          true;
      default -> false;
    };
  }

  // ---- the one effect
  // -----------------------------------------------------------------------------

  /**
   * The places as hits, each file's lines read (an open file as it is edited, else from disk): in
   * order of how the groups come, at most {@link #MAX_READ} files. Runs in a command.
   */
  static Loaded load(List<Hit> places, Query query, Path root, Map<Path, String> open)
      throws IOException {
    var distinct = places.stream().distinct().toList();
    var kept = distinct.size() <= MAX_LOADED ? distinct : distinct.subList(0, MAX_LOADED);
    var texts = new HashMap<Path, List<String>>();
    int read = 0;
    for (var g : group(kept, query.file(), root)) {
      if (read >= MAX_READ) {
        break;
      }
      read++;
      var text = open.get(g.file());
      if (text == null) {
        try {
          if (!(Disk.read(g.file()) instanceof Disk.Text t)) {
            continue;
          }
          text = t.text().toString();
        } catch (IOException e) {
          continue; // a file that cannot be read shows its places with no lines
        }
      }
      texts.put(g.file(), text.lines().toList());
    }
    return new Loaded(kept, texts, distinct.size());
  }

  /** {@link #load} of locations. */
  static Loaded loadPlaces(
      List<Lsp.Location> places, Query query, Path root, Map<Path, String> open)
      throws IOException {
    return load(places.stream().map(Hit::of).toList(), query, root, open);
  }

  /** {@link #load} of calls: each place is the function, named. */
  static Loaded loadCalls(List<Lsp.Call> calls, Query query, Path root, Map<Path, String> open)
      throws IOException {
    return load(
        calls.stream().map(c -> new Hit(c.at().file(), c.at().span(), c.name())).toList(),
        query,
        root,
        open);
  }

  /** What the open files hold, as they are edited. */
  static Map<Path, String> openTexts(Pad.Model m) {
    var open = new HashMap<Path, String>();
    for (var x : m.texts()) {
      x.path().ifPresent(p -> open.put(p, x.text().toString()));
    }
    return open;
  }

  // ---- update
  // -------------------------------------------------------------------------------------

  /** The results tab {@code id}, if open. */
  static Optional<Pad.Results> find(Pad.Model m, int id) {
    for (var t : m.docs()) {
      if (t instanceof Pad.Results r && r.id() == id) {
        return Optional.of(r);
      }
    }
    return Optional.empty();
  }

  /** The results tab the keys without a tab mean: the shown one, else the last open. */
  static Optional<Pad.Results> newest(Pad.Model m) {
    if (m.tab().orElse(null) instanceof Pad.Results r) {
      return Optional.of(r);
    }
    Pad.Results last = null;
    for (var t : m.docs()) {
      if (t instanceof Pad.Results r) {
        last = r;
      }
    }
    return Optional.ofNullable(last);
  }

  private static Pad.Model with(Pad.Model m, Pad.Results r) {
    return m.with(r);
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Found(var query, var origin, var where, var result) ->
          result.fold(
              loaded -> found(m, query, origin, where, loaded),
              e -> Code.failed(m, "Could not list the " + plural(query.noun()), e));
      case Refresh(var tab) ->
          find(m, tab)
              .filter(r -> r.view().query().refreshable())
              .map(r -> {
                var q = r.view().query();
                var root = m.root();
                var open = openTexts(m);
                var port = env.languages();
                return Next.<Pad.Model, Pad.Msg>of(
                    with(m, r.view(r.view().loading(true))),
                    Cmd.perform(() -> ask(port, q, root, open), res -> new Refreshed(tab, res)));
              })
              .orElse(Next.of(m));
      case Refreshed(var tab, var result) ->
          find(m, tab)
              .map(r ->
                  result.fold(
                      loaded ->
                          Next.<Pad.Model, Pad.Msg>of(with(m, r.view(r.view().reloaded(loaded)))),
                      e ->
                          Toasts.show(
                              with(m, r.view(r.view().loading(false))),
                              Kit.Tone.ERROR,
                              "Could not ask the server again",
                              e)))
              .orElse(Next.of(m));
      case Fold(var tab, var file) ->
          edit(
              m,
              tab,
              v -> {
                var f = new HashSet<>(v.folded());
                if (!f.remove(file)) {
                  f.add(file);
                }
                return v.folded(f);
              });
      case FoldAll(var tab, var fold) ->
          edit(
              m,
              tab,
              v ->
                  v.folded(
                      fold
                          ? v.groups().stream().map(Group::file).collect(Collectors.toSet())
                          : Set.of()));
      case FoldSelected(var tab, var fold) ->
          edit(
              m,
              tab,
              v -> {
                var at = current(v);
                if (at.isEmpty()) {
                  return v;
                }
                var f = new HashSet<>(v.folded());
                if (fold) {
                  f.add(at.get().file());
                } else {
                  f.remove(at.get().file());
                }
                return v.folded(f);
              });
      case Filter(var tab, var text) -> edit(m, tab, v -> v.filter(text));
      case FilterSeverity(var tab, var severity) ->
          edit(
              m,
              tab,
              v ->
                  v.query().kind() == Kind.PROBLEMS
                      ? v.narrowed(new Narrowing(v.filter(), severity))
                      : v);
      case Context(var tab, var lines) -> edit(m, tab, v -> v.context(lines));
      case TogglePin(var tab) ->
          find(m, tab)
              .map(r -> Next.<Pad.Model, Pad.Msg>of(with(m, r.pinned(!r.pinned()))))
              .orElse(Next.of(m));
      case FocusFilter(var tab) -> edit(m, tab, View::asking);
      case Select(var tab, var hit, var how) -> follow(m, tab, hit, how, env);
      case Read(var tab, var seq, var file, var contents) ->
          find(m, tab)
              .filter(r ->
                  r.view().peek().filter(p -> p.seq() == seq).isPresent()
                      && r.view().pending().isPresent())
              .map(_ ->
                  contents.fold(
                      c -> Pad.update(m, new Pad.Opened(file, Result.ok(c), false), env),
                      e ->
                          Toasts.show(
                              m, Kit.Tone.ERROR, "Could not open " + file.getFileName(), e)))
              .orElse(Next.of(m));
      case Enter(var tab, var how) ->
          find(m, tab)
              .flatMap(r -> current(r.view()))
              .map(h -> follow(m, tab, h, how, env))
              .orElse(Next.of(m));
      case Move(var tab, var delta) ->
          find(m, tab)
              .map(r -> {
                var to = step(navigable(r.view()), current(r.view()), delta);
                return to.map(h -> follow(m, tab, h, How.PEEK, env)).orElse(Next.of(m));
              })
              .orElse(Next.of(m));
      case Go(var delta) ->
          newest(m)
              .map(r -> {
                var to = step(navigable(r.view()), current(r.view()), delta);
                if (to.isEmpty()) {
                  return Next.<Pad.Model, Pad.Msg>of(m);
                }
                boolean here = m.tab().filter(t -> t.id() == r.id()).isPresent();
                return follow(m, r.id(), to.get(), here ? How.PEEK : How.OPEN, env);
              })
              .orElse(Next.of(m));
      case Escape(var tab) -> find(m, tab).map(r -> escape(m, r)).orElse(Next.of(m));
      case ChoiceText(var text) -> choosing(m, c -> c.typed(text));
      case ChoiceMove(var delta) -> choosing(m, c -> c.moved(delta));
      case ChoiceEnter() ->
          m.menu()
              .map(Menus.Menu::target)
              .filter(t -> t instanceof Menus.Choose)
              .map(t -> (Menus.Choose) t)
              .map(Menus.Choose::choice)
              .map(c -> {
                var rows = c.drawn().hits();
                var closed = m.menu(Optional.empty());
                return c.selected() < rows.size()
                    ? Code.update(
                        closed,
                        new Code.GoTo(rows.get(c.selected()).file(), rows.get(c.selected()).span()),
                        env)
                    : Next.<Pad.Model, Pad.Msg>of(closed);
              })
              .orElse(Next.of(m));
      case ChoicePick(var hit) -> Code.update(m, new Code.GoTo(hit.file(), hit.span()), env);
      case ChoiceTab() ->
          m.menu()
              .map(Menus.Menu::target)
              .filter(t -> t instanceof Menus.Choose)
              .map(t -> ((Menus.Choose) t).choice())
              .map(c ->
                  found(m.menu(Optional.empty()), c.query(), c.origin(), Where.TAB, c.loaded()))
              .orElse(Next.of(m));
    };
  }

  /** The server asked again: the places of {@code q}. Runs in a command. */
  private static Loaded ask(LanguagePort port, Query q, Path root, Map<Path, String> open)
      throws Exception {
    return switch (q.kind()) {
      case REFERENCES -> loadPlaces(port.references(q.file(), q.at()), q, root, open);
      case INCOMING -> loadCalls(port.incomingCalls(q.file(), q.at()), q, root, open);
      case OUTGOING -> loadCalls(port.outgoingCalls(q.file(), q.at()), q, root, open);
      case PLACES, PROBLEMS -> new Loaded(List.of(), Map.of(), 0);
    };
  }

  private static Next<Pad.Model, Pad.Msg> edit(Pad.Model m, int tab, UnaryOperator<View> f) {
    return find(m, tab)
        .map(r -> Next.<Pad.Model, Pad.Msg>of(with(m, r.view(f.apply(r.view())))))
        .orElse(Next.of(m));
  }

  private static Next<Pad.Model, Pad.Msg> choosing(Pad.Model m, UnaryOperator<Choice> f) {
    return m.menu()
        .filter(x -> x.target() instanceof Menus.Choose)
        .map(x -> {
          var c = ((Menus.Choose) x.target()).choice();
          return Next.<Pad.Model, Pad.Msg>of(
              m.menu(Optional.of(new Menus.Menu(x.at(), new Menus.Choose(f.apply(c))))));
        })
        .orElse(Next.of(m));
  }

  /**
   * The answer arrived: a popup for a short choice, else an existing tab for the same references, a
   * replaced preview, or a new tab.
   */
  private static Next<Pad.Model, Pad.Msg> found(
      Pad.Model m, Query query, int origin, Where where, Loaded loaded) {
    var distinct = loaded.hits();
    if (distinct.isEmpty()) {
      return Toasts.show(
          m.notice(""),
          Kit.Tone.INFO,
          "No "
              + plural(query.noun())
              + " found"
              + (query.symbol().isEmpty() ? "" : " for " + query.symbol()),
          "");
    }
    boolean popup =
        switch (where) {
          case TAB -> false;
          case CHOICE -> distinct.size() <= POPUP_MAX;
          case USAGES -> true;
        };
    if (popup) {
      var at =
          m.code()
              .caretAt()
              .map(a -> new Anchor(a.x(), a.y(), a.width(), a.height(), 0, a.spanY()))
              .orElse(new Anchor(320, 200, 1200, 800, 0, 20));
      var group = group(distinct, query.file(), m.root());
      var ordered = group.stream().flatMap(g -> g.hits().stream()).toList();
      return Next.of(
          m.notice("")
              .menu(
                  Optional.of(
                      new Menus.Menu(
                          at,
                          new Menus.Choose(
                              new Choice(
                                  query,
                                  ordered,
                                  loaded.texts(),
                                  m.root(),
                                  "",
                                  0,
                                  where == Where.USAGES,
                                  origin,
                                  loaded.found()))))));
    }
    if (query.kind() == Kind.REFERENCES) {
      var reused = reuseReferences(m, query, origin, loaded);
      if (reused.isPresent()) {
        return Next.of(reused.get());
      }
    }
    var view = View.of(query, loaded, m.root(), origin);
    var tab = new Pad.Results(m.nextId(), view, true, false);
    // the tab that is not pinned and not kept is replaced, in its place: the next search reuses it
    int replaced = -1;
    Pad.Model next = null;
    for (int i = 0; i < m.docs().size() && next == null; i++) {
      if (m.docs().get(i) instanceof Pad.Results old && !old.pinned() && old.preview()) {
        replaced = old.id();
        next = m.notice("").replaced(i, tab);
      }
    }
    next = next == null ? m.notice("").added(tab) : next;
    var pane = resultsPane(m, replaced);
    return Next.of(
        pane.isEmpty()
            ? next
            : next.panes(next.panes().show(pane.get(), tab.id()).focus(pane.get())));
  }

  /** Reopen a tab for the same symbol and full set of locations, wherever the search started. */
  private static Optional<Pad.Model> reuseReferences(
      Pad.Model m, Query query, int origin, Loaded loaded) {
    if (loaded.found() != loaded.hits().size()) {
      return Optional.empty();
    }
    var hits = Set.copyOf(loaded.hits());
    for (var t : m.docs().reversed()) {
      if (!(t instanceof Pad.Results r)) {
        continue;
      }
      var v = r.view();
      if (v.query().kind() != Kind.REFERENCES
          || !v.query().symbol().equals(query.symbol())
          || v.found() != hits.size()
          || v.size() != hits.size()
          || !v.groups().stream().allMatch(g -> hits.containsAll(g.hits()))) {
        continue;
      }
      var tab = v.loading() ? r : r.view(v.reloaded(query, loaded, origin));
      int leaf = leafOf(m, tab.id());
      return Optional.of(
          Panes.focused(with(m.notice(""), tab), m.panes().show(leaf, tab.id()).focus(leaf)));
    }
    return Optional.empty();
  }

  /** The leaf the results tab {@code tab} is in: the focused one when it holds it. */
  static int leafOf(Pad.Model m, int tab) {
    var p = m.panes();
    if (p.focusedLeaf().tabs().contains(tab)) {
      return p.focusedLeaf().id();
    }
    return p.holding(tab).stream().findFirst().map(Panes.Leaf::id).orElse(p.focusedLeaf().id());
  }

  private static Next<Pad.Model, Pad.Msg> follow(
      Pad.Model m, int tab, Hit hit, How how, Pad.Env env) {
    var found = find(m, tab);
    if (found.isEmpty()) {
      return Next.of(m);
    }
    var r = found.get();
    var results = leafOf(m, tab);
    var place = new Lsp.Location(hit.file(), hit.span());
    switch (how) {
      case OPEN, SIDE -> {
        var selected = r.view(r.view().selected(Optional.of(hit)).pending(Optional.empty()));
        if (r.view().query().kind() != Kind.REFERENCES) {
          selected = selected.kept();
        }
        var next = remembering(with(m, selected), r);
        var go = new Code.GoTo(hit.file(), hit.span());
        if (how == How.SIDE) {
          var beside = beside(next, results, tab, hit.file());
          return Panes.update(next.panes(beside.panes()), new Panes.In(beside.leaf(), go), env);
        }
        var into = home(next, results, hit.file()).or(() -> codePane(next, results, hit.file()));
        return into.isPresent()
            ? Panes.update(next, new Panes.In(into.get(), go), env)
            : Code.update(next, go, env);
      }
      case PEEK -> {
        var beside = beside(m, results, tab, hit.file());
        var view =
            r.view().peeked(hit).pending(Optional.of(new Pending(hit.file(), beside.leaf())));
        var next = with(m, r.view(view)).panes(beside.panes());
        for (var t :
            next.docs()) { // the peek wins over a restore still waiting for that file's editor
          if (t.path().filter(place.file()::equals).isPresent()) {
            next = next.live(next.live().done(t.id()));
          }
        }
        boolean open =
            next.docs().stream().anyMatch(t -> t.path().filter(place.file()::equals).isPresent());
        int seq = view.seq();
        return open
            ? Pad.update(
                next, new Pad.Open(place.file(), false), env) // shown at once, read already
            : Next.of(
                next.notice(""),
                Cmd.perform(
                    () -> Disk.read(place.file()), c -> new Read(tab, seq, place.file(), c)));
      }
    }
    return Next.of(m);
  }

  /**
   * The pane other than the results' leaf {@code results} where {@code file} already has a tab
   * ({@link Panes#holder}): a place in it goes there, not to a second tab of the same file.
   */
  static Optional<Integer> home(Pad.Model m, int results, Path file) {
    return m.panes().holder(docsOf(m, file), results).map(Panes.Leaf::id);
  }

  /**
   * The pane to show {@code file} in beside the results tab {@code tab} in leaf {@code results},
   * and the panes with the focus on the results: the file's {@link #home}; else, when the results
   * share their pane with other tabs and the file is one of them or there is no other pane, the
   * results move out (to the first other pane, or a new one split off to the right) and the file
   * shows where they were, so a file is never open in a second pane for a peek; else {@link
   * Panes#beside}.
   */
  static Panes.Beside beside(Pad.Model m, int results, int tab, Path file) {
    var p = m.panes();
    var home = home(m, results, file);
    if (home.isPresent()) {
      return new Panes.Beside(p.focus(results), home.get());
    }
    var leaf = p.leaf(results);
    var other = p.leaves().stream().filter(l -> l.id() != results).findFirst();
    boolean shared = leaf.filter(l -> l.tabs().size() > 1 && l.tabs().contains(tab)).isPresent();
    boolean here =
        leaf.filter(l -> l.tabs().stream().anyMatch(docsOf(m, file)::contains)).isPresent();
    if (!shared || (other.isPresent() && !here)) {
      return p.beside(results);
    }
    if (other.isPresent()) {
      int to = other.get().id();
      return new Panes.Beside(p.show(to, tab).dropFrom(results, tab).focus(to), results);
    }
    var split = p.splitAt(results, Panes.Zone.RIGHT, tab);
    int to = split.focusedLeaf().id();
    return new Panes.Beside(split.dropFrom(results, tab).focus(to), results);
  }

  /**
   * Where a place opens when no other pane holds its file and the results have a pane of their own
   * (it holds results only, and there are others): the first other pane, so the results' pane stays
   * theirs. Empty otherwise.
   */
  static Optional<Integer> codePane(Pad.Model m, int results, Path file) {
    var p = m.panes();
    var leaf = p.leaf(results);
    if (leaf.isEmpty()
        || !resultsOnly(m, leaf.get())
        || leaf.get().tabs().stream().anyMatch(docsOf(m, file)::contains)) {
      return Optional.empty();
    }
    return p.leaves().stream().filter(l -> l.id() != results).findFirst().map(Panes.Leaf::id);
  }

  /** The ids of the tabs of {@code file}. */
  private static List<Integer> docsOf(Pad.Model m, Path file) {
    return m.docs().stream()
        .filter(t -> t.path().filter(file::equals).isPresent())
        .map(Pad.Tab::id)
        .toList();
  }

  /** Whether leaf {@code l} holds results tabs and nothing else. */
  private static boolean resultsOnly(Pad.Model m, Panes.Leaf l) {
    return !l.tabs().isEmpty()
        && l.tabs().stream()
            .allMatch(
                id -> m.docs().stream().anyMatch(t -> t.id() == id && t instanceof Pad.Results));
  }

  /**
   * The pane a new results tab goes to: one of several that holds results and nothing else, the one
   * with the tab {@code replaced} first; so results asked for from a file go to the pane the
   * earlier ones were shown in. Empty when there is none, and the tab joins the focused pane as any
   * new tab does.
   */
  static Optional<Integer> resultsPane(Pad.Model m, int replaced) {
    var p = m.panes();
    if (!p.split()) {
      return Optional.empty();
    }
    var own = p.leaves().stream().filter(l -> resultsOnly(m, l)).toList();
    return own.stream()
        .filter(l -> l.tabs().contains(replaced))
        .findFirst()
        .or(() -> own.stream().findFirst())
        .map(Panes.Leaf::id);
  }

  /**
   * {@code m} with the place the search began at among those Go Back returns to, when the results
   * are what is shown (so what follows leaves from them, not from an editor): Go Back then comes
   * back to where the question was asked.
   */
  private static Pad.Model remembering(Pad.Model m, Pad.Results r) {
    if (m.tab().filter(t -> t.id() == r.id()).isEmpty()) {
      return m;
    }
    var origin =
        m.docs().stream()
            .filter(t -> t.id() == r.view().origin())
            .flatMap(t -> t.asText().stream())
            .findFirst();
    if (origin.isEmpty() || origin.get().path().isEmpty()) {
      return m;
    }
    var d = origin.get();
    var pos = Lsp.pos(d.text(), d.caret().index());
    var back = new ArrayList<>(m.code().back());
    back.add(new Lsp.Location(d.path().get(), new Lsp.Span(pos, pos)));
    while (back.size() > Code.HISTORY) {
      back.removeFirst();
    }
    return m.code(m.code().history(back, List.of()));
  }

  /**
   * Back to the editor the search began in: its leaf takes the focus, or this pane shows it again.
   */
  private static Next<Pad.Model, Pad.Msg> escape(Pad.Model m, Pad.Results r) {
    int origin = r.view().origin();
    var held = m.panes().holding(origin).stream().filter(l -> l.shown() == origin).findFirst();
    if (held.isPresent() && held.get().id() != m.panes().focusedLeaf().id()) {
      return Next.of(Panes.focused(m, m.panes().focus(held.get().id())));
    }
    for (int i = 0; i < m.docs().size(); i++) {
      if (m.docs().get(i).id() == origin) {
        return Next.of(m.docs(m.docs(), i));
      }
    }
    return Next.of(m);
  }

  /**
   * A file the results asked to open arrived and is the shown tab: it goes to the pane beside them,
   * and the results stay the shown tab of their own, so the keyboard stays on the list. Pure;
   * {@link Panes#settle} calls it.
   */
  static Pad.Model route(Pad.Model m) {
    var shown = m.tab();
    if (shown.isEmpty()) {
      return m;
    }
    for (var t : m.docs()) {
      if (!(t instanceof Pad.Results r)
          || r.view().pending().isEmpty()
          || t.id() == shown.get().id()) {
        continue;
      }
      var pending = r.view().pending().get();
      if (shown.get().path().filter(pending.file()::equals).isEmpty()) {
        continue;
      }
      var clear = r.view(r.view().pending(Optional.empty()));
      if (m.panes().leaf(pending.leaf()).isEmpty()) {
        return m.with(clear);
      }
      var shown_ = m.panes().show(pending.leaf(), shown.get().id());
      // a pane split off for this holds the results too, until the file is there: it is the file's
      // now
      var panes =
          shown_.leaf(pending.leaf()).filter(l -> l.tabs().size() > 1).isPresent()
                  && shown_.leaf(pending.leaf()).get().tabs().contains(r.id())
              ? shown_.dropFrom(pending.leaf(), r.id())
              : shown_;
      int index = -1;
      for (int i = 0; i < m.docs().size(); i++) {
        if (m.docs().get(i).id() == r.id()) {
          index = i;
        }
      }
      return m.with(clear)
          .panes(panes)
          .docs(m.docs().stream().map(x -> x.id() == clear.id() ? clear : x).toList(), index);
    }
    return m;
  }

  /** A place for the file beside the results to select: where, and which peek asked. */
  record Reveal(TextRange range, int seq) {}

  /**
   * What the document {@code d}, shown beside a results tab, should select: the place of the newest
   * peek into it.
   */
  static Optional<Reveal> peeked(Pad.Model m, Pad.Doc d) {
    Reveal best = null;
    for (var t : m.docs()) {
      if (t instanceof Pad.Results r
          && r.view().peek().isPresent()
          && d.path().filter(r.view().peek().get().hit().file()::equals).isPresent()
          && (best == null || r.view().peek().get().seq() > best.seq())) {
        var span = r.view().peek().get().hit().span();
        int from = Lsp.index(d.text(), span.start());
        int to = Math.max(from, Lsp.index(d.text(), span.end()));
        best = new Reveal(new TextRange(from, to), r.view().peek().get().seq());
      }
    }
    return Optional.ofNullable(best);
  }

  /** A message from the user that is not about a results tab drops every file still waited for. */
  static Pad.Model dropPending(Pad.Model m) {
    boolean any =
        m.docs().stream()
            .anyMatch(t -> t instanceof Pad.Results r && r.view().pending().isPresent());
    if (!any) {
      return m;
    }
    var docs = new ArrayList<Pad.Tab>();
    for (var t : m.docs()) {
      docs.add(
          t instanceof Pad.Results r && r.view().pending().isPresent()
              ? r.view(r.view().pending(Optional.empty()))
              : t);
    }
    return m.docs(docs, m.active());
  }
}
