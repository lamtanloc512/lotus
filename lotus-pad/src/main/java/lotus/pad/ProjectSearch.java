package lotus.pad;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.TextRange;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.files.Globs;
import lotus.pad.lsp.Lsp;
import lotus.pad.text.Search;

/**
 * Find and replace across the project (task 2.2): a page of the sidebar beside the files and git.
 * The query runs over the folder's files as the folder panel indexes them, less what {@code
 * .gitignore} leaves out, and over the text of open files as they are in the editor; matches arrive
 * file by file. Replace All changes open files in memory and the others on disk, through the same
 * path as a language server's edit ({@link Code#applyEdit}).
 *
 * <p>Two fields narrow the files (ADR 0117): files to include and files to exclude, each a list of
 * comma-separated globs ({@link Globs}) matched against the path relative to the folder; a file is
 * read when the includes are empty or one matches it or a folder it is in, and no exclude does. A
 * file larger than {@code search.max_file_size} megabytes is not read. The query and both fields
 * are kept in the folder's workspace.
 *
 * <p>Finding matches in a text, their lines and previews, and the edits a replacement makes are
 * pure; reading the files is a command.
 */
final class ProjectSearch {

  private ProjectSearch() {}

  /** At most this many matches in all, and in one file. */
  static final int LIMIT = 5_000;

  static final int PER_FILE = 1_000;

  /** A file over this many megabytes is not searched, unless {@code search.max_file_size} says. */
  static final int MAX_MEGABYTES = 8;

  /**
   * The largest file a search in {@code m} reads, in bytes, as {@code search.max_file_size} says.
   */
  static long maxBytes(Pad.Model m) {
    float mb = m.prefs().options().number("search.max_file_size");
    return (long) (Float.isFinite(mb) && mb > 0 ? mb : MAX_MEGABYTES) * 1_000_000L;
  }

  /** How long typing rests before the query runs. */
  static final long REST_MS = 250;

  /** At most this many characters of a line are shown around a match. */
  static final int PREVIEW = 120;

  // ---- the pure part ----------------------------------------------------------------------------

  /**
   * A match.
   *
   * @param range where it is in the text searched
   * @param start its start as the protocol counts lines and columns ({@link Lsp#pos})
   * @param end its end
   * @param preview the line it starts on, trimmed and cut around it
   * @param from where it starts in {@code preview}
   * @param to where it ends in {@code preview} (at the most, the end of the preview: a match over
   *     several lines is shown up to its line's end)
   */
  record Hit(TextRange range, Lsp.Pos start, Lsp.Pos end, String preview, int from, int to) {
    Hit {
      Objects.requireNonNull(range, "range");
      Objects.requireNonNull(start, "start");
      Objects.requireNonNull(end, "end");
      Objects.requireNonNull(preview, "preview");
    }
  }

  /** The matches in one file, in order. */
  record FileHits(Path file, List<Hit> hits) {
    FileHits {
      Objects.requireNonNull(file, "file");
      hits = List.copyOf(hits);
    }
  }

  /**
   * The matches of {@code find} in {@code text}, at most {@code limit}, each with its line and
   * preview.
   */
  static Result<List<Hit>> hits(String text, Search.Find find, int limit) {
    return Search.all(text, find, limit)
        .map(ranges -> {
          var out = new ArrayList<Hit>(ranges.size());
          for (var r : ranges) {
            out.add(hit(text, r));
          }
          return List.copyOf(out);
        });
  }

  private static Hit hit(String text, TextRange r) {
    var start = Lsp.pos(text, r.start());
    int lineStart = r.start();
    while (lineStart > 0
        && text.charAt(lineStart - 1) != '\n'
        && text.charAt(lineStart - 1) != '\r') {
      lineStart--;
    }
    int lineEnd = lineStart;
    while (lineEnd < text.length()
        && text.charAt(lineEnd) != '\n'
        && text.charAt(lineEnd) != '\r') {
      lineEnd++;
    }
    int from = r.start();
    int to = Math.min(r.end(), lineEnd);
    // trim the line's indent, and cut it so the match shows with a little of what comes before it
    int indent = lineStart;
    while (indent < from && Character.isWhitespace(text.charAt(indent))) {
      indent++;
    }
    int a = Math.max(indent, from - 30);
    int b = Math.min(lineEnd, Math.max(to, a + PREVIEW));
    var preview = (a > indent ? "…" : "") + text.substring(a, b);
    int shift = preview.length() - (b - a);
    return new Hit(r, start, Lsp.pos(text, r.end()), preview, from - a + shift, to - a + shift);
  }

  /**
   * The edits that replace every match of {@code find} in {@code text} by {@code with} (expanded as
   * {@link Search#replaceAll} expands it), as positions in that text. Law: applying them ({@link
   * Lsp#apply}) gives {@link Search#replaceAll}'s text, whatever the line ends or a byte order
   * mark.
   */
  static Result<List<Lsp.Edit>> edits(String text, Search.Find find, String with) {
    boolean bom = text.startsWith("﻿");
    return Search.replacements(text, find, with)
        .flatMap(list -> {
          record Piece(int from, int to, String put, boolean addedLf) {}
          var pieces = new ArrayList<Piece>(list.size());
          for (var r : list) {
            int from = r.range().start();
            int to = r.range().end();
            if (bom && from == 0) {
              return Result.err("A match takes in the byte order mark");
            }
            var put = r.text();
            // a position cannot fall between CR and LF: such an edit takes the whole break and puts
            // back its half
            boolean addedCr = inBreak(text, from);
            if (addedCr) {
              from--;
              put = "\r" + put;
            }
            boolean addedLf = inBreak(text, to);
            if (addedLf) {
              to++;
              put = put + "\n";
            }
            var last = pieces.isEmpty() ? null : pieces.getLast();
            if (last != null
                && from < last.to()) { // both took the same break: one edit, its halves dropped
              var head = last.put().substring(0, last.put().length() - (last.addedLf() ? 1 : 0));
              var tail = addedCr ? put.substring(1) : put;
              pieces.set(pieces.size() - 1, new Piece(last.from(), to, head + tail, addedLf));
            } else {
              pieces.add(new Piece(from, to, put, addedLf));
            }
          }
          return Result.ok(
              pieces.stream()
                  .map(p ->
                      new Lsp.Edit(
                          new Lsp.Span(Lsp.pos(text, p.from()), Lsp.pos(text, p.to())), p.put()))
                  .toList());
        });
  }

  /** Whether {@code i} is between the CR and the LF of a line break. */
  private static boolean inBreak(String text, int i) {
    return i > 0 && i < text.length() && text.charAt(i - 1) == '\r' && text.charAt(i) == '\n';
  }

  /**
   * The files to search: those indexed, less those git ignores ({@code repo}'s ignored files and
   * folders), in the index's order. Pure.
   */
  static List<Path> files(List<Path> index, Optional<Changes.Repo> repo) {
    if (repo.isEmpty()) {
      return index;
    }
    var r = repo.get();
    return index.stream()
        .filter(p -> r.relative(p).map(rel -> r.tintOfFile(rel) != Git.Tint.IGNORED).orElse(true))
        .toList();
  }

  /**
   * The files a search in {@code m} reads: the index less what {@code file_scan_exclusions} leaves
   * out, and less what {@code repo} ignores unless {@code search.include_ignored} is on. Pure.
   */
  static List<Path> searched(Pad.Model m, Optional<Changes.Repo> repo) {
    return Workbench.on(m, "search.include_ignored")
        ? Workbench.index(m)
        : files(Workbench.index(m), repo);
  }

  /**
   * The globs a filter field holds, or why it does not read. Commas outside braces part the globs;
   * blank ones are dropped.
   */
  static Result<Globs> globs(String field) {
    try {
      return Result.ok(Globs.of(field));
    } catch (RuntimeException e) { // a character class that is not one, say [z-a]
      return Result.err("Not a glob: " + field.strip());
    }
  }

  /**
   * {@code files} less those the filters leave out, in order: a file stays when {@code include} is
   * empty or matches it (or a folder it is in) and {@code exclude} does not; each is matched by its
   * path relative to {@code root}, with {@code /} between names. A file outside {@code root} is
   * matched by its whole path. Pure.
   *
   * <p>Laws ({@code ProjectSearchTest}): with no globs every file stays; a file excluded never
   * stays, whatever includes it; the files an include list keeps are those any one of its globs
   * keeps; filtering twice is filtering once.
   */
  static List<Path> filtered(List<Path> files, Path root, Globs include, Globs exclude) {
    if (include.patterns().isEmpty() && exclude.patterns().isEmpty()) {
      return files;
    }
    var out = new ArrayList<Path>(files.size());
    for (var f : files) {
      var rel = (f.startsWith(root) ? root.relativize(f) : f).toString().replace('\\', '/');
      if ((include.patterns().isEmpty() || include.excludes(rel)) && !exclude.excludes(rel)) {
        out.add(f);
      }
    }
    return List.copyOf(out);
  }

  // ---- state ------------------------------------------------------------------------------------

  /** Where a search is. */
  sealed interface Phase permits Idle, Searching, Done, Failed {}

  /** No query has run, or the query is empty. */
  record Idle() implements Phase {}

  /** Matches are arriving. */
  record Searching() implements Phase {}

  /** Every file was read; {@code truncated} when it stopped at {@link #LIMIT}. */
  record Done(int searched, boolean truncated) implements Phase {}

  /** The query is not a pattern (or takes too long). */
  record Failed(String why) implements Phase {
    Failed {
      Objects.requireNonNull(why, "why");
    }
  }

  /**
   * The page.
   *
   * @param shown whether the sidebar shows it
   * @param query the text to find
   * @param replace what replaces it
   * @param options regex, match case, whole word (never within a selection)
   * @param generation the query's number: matches from an older one are dropped
   * @param results the files with matches so far, in the order they were read
   * @param phase where the search is
   * @param folded the files whose matches are hidden
   * @param include the globs of the files to read, comma-separated; empty, every file
   * @param exclude the globs of the files not to read, comma-separated
   */
  record State(
      boolean shown,
      String query,
      String replace,
      Search.Options options,
      int generation,
      List<FileHits> results,
      Phase phase,
      Set<Path> folded,
      String include,
      String exclude) {
    static final State EMPTY =
        new State(
            false, "", "", Search.Options.DEFAULT, 0, List.of(), new Idle(), Set.of(), "", "");

    State {
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(replace, "replace");
      Objects.requireNonNull(options, "options");
      Objects.requireNonNull(phase, "phase");
      Objects.requireNonNull(include, "include");
      Objects.requireNonNull(exclude, "exclude");
      results = List.copyOf(results);
      folded = Set.copyOf(folded);
    }

    State shown(boolean s) {
      return new State(
          s, query, replace, options, generation, results, phase, folded, include, exclude);
    }

    State replace(String r) {
      return new State(
          shown, query, r, options, generation, results, phase, folded, include, exclude);
    }

    /** Query {@code gen}'s results so far and where it is. */
    State results(int gen, List<FileHits> found, Phase p) {
      return new State(shown, query, replace, options, gen, found, p, folded, include, exclude);
    }

    State folded(Set<Path> f) {
      return new State(
          shown, query, replace, options, generation, results, phase, f, include, exclude);
    }

    /** The filters typed: no results yet, as for a new query. */
    State filters(String in, String out) {
      return new State(
          shown, query, replace, options, generation + 1, List.of(), new Idle(), Set.of(), in, out);
    }

    /** The query and filters a workspace keeps, nothing found yet. */
    State kept(String q, String in, String out) {
      return new State(
          shown, q, replace, options, generation + 1, List.of(), new Idle(), Set.of(), in, out);
    }

    Search.Find find() {
      return new Search.Find(query, options);
    }

    /** How many matches it found. */
    int count() {
      return results.stream().mapToInt(f -> f.hits().size()).sum();
    }

    /** A new query: no results yet. */
    State asked(String q, Search.Options o) {
      return new State(
          shown, q, replace, o, generation + 1, List.of(), new Idle(), Set.of(), include, exclude);
    }
  }

  // ---- messages -------------------------------------------------------------------------------

  sealed interface Msg extends Pad.Msg
      permits Show,
          Query,
          Replace,
          Include,
          Exclude,
          Toggle,
          Due,
          Run,
          Found,
          Ended,
          Fold,
          ReplaceAll,
          Replacing,
          Read {}

  /** Show the page, its field focused. */
  record Show() implements Msg {}

  /** The query was typed. */
  record Query(String text) implements Msg {}

  /** The replacement was typed. */
  record Replace(String text) implements Msg {}

  /** The globs of the files to include were typed. */
  record Include(String text) implements Msg {}

  /** The globs of the files to exclude were typed. */
  record Exclude(String text) implements Msg {}

  /** An option was switched. */
  record Toggle(FindBar.Option option) implements Msg {}

  /** Typing rested: run query {@code generation} if it is still the last. */
  record Due(int generation) implements Msg {}

  /** Run the query now (Enter). */
  record Run() implements Msg {}

  /** Matches in one more file. */
  record Found(int generation, FileHits hits) implements Msg {}

  /** The files were all read. */
  record Ended(int generation, Result<Done> done) implements Msg {}

  /** The reading command ended: it had already said how, unless it failed. */
  record Read(int generation, Result<Void> result) implements Msg {}

  /** Hide or show a file's matches. */
  record Fold(Path file) implements Msg {}

  /** Replace every match in every file. */
  record ReplaceAll() implements Msg {}

  /** The edit Replace All makes, worked out from the files as they are now. */
  record Replacing(Map<Path, String> asked, Result<Lsp.WorkspaceEdit> edit) implements Msg {}

  static boolean background(Msg msg) {
    return switch (msg) {
      case Due _, Found _, Ended _, Replacing _, Read _ -> true;
      case Show _,
          Query _,
          Replace _,
          Include _,
          Exclude _,
          Toggle _,
          Run _,
          Fold _,
          ReplaceAll _ ->
          false;
    };
  }

  // ---- update -----------------------------------------------------------------------------------

  /** The query the reading command runs for: an older one stops reading when a newer one starts. */
  private static final AtomicInteger LATEST = new AtomicInteger();

  static State state(Pad.Model m) {
    return m.projects().search();
  }

  static Pad.Model with(Pad.Model m, State s) {
    return m.projects(m.projects().search(s));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var s = state(m);
    return switch (msg) {
      case Show() -> {
        // the sidebar shows this page and not git's; the text at the caret is the query, as the
        // settings say
        var p = m.projects().panel().shown(false);
        var picked = Workbench.seed(m);
        var shown =
            Outline.with(
                m.sidebar(true).projects(m.projects().panel(p)), Outline.state(m).shown(false));
        var options =
            s.query().isEmpty()
                ? Workbench.searchDefaults(m)
                : s.options(); // a fresh search starts as the settings say
        if (picked.isPresent() && !picked.get().equals(s.query())) {
          yield ask(with(shown, s.shown(true)), picked.get(), options, 0);
        }
        var fresh = options.equals(s.options()) ? s : s.asked("", options);
        yield Next.of(with(shown, fresh.shown(true)));
      }
      case Query(var text) ->
          Workbench.on(m, "search.search_on_type")
              ? ask(m, text, s.options(), REST_MS)
              : Next.of(with(m, s.asked(text, s.options())));
      case Replace(var text) -> Next.of(with(m, s.replace(text)));
      case Include(var text) -> filters(m, text, s.exclude());
      case Exclude(var text) -> filters(m, s.include(), text);
      case Toggle(var option) -> {
        var o = s.options();
        var next =
            switch (option) {
              case MATCH_CASE ->
                  new Search.Options(o.regex(), !o.matchCase(), o.wholeWord(), Optional.empty());
              case WHOLE_WORD ->
                  new Search.Options(o.regex(), o.matchCase(), !o.wholeWord(), Optional.empty());
              case REGEX ->
                  new Search.Options(!o.regex(), o.matchCase(), o.wholeWord(), Optional.empty());
              case IN_SELECTION -> o;
            };
        yield ask(m, s.query(), next, 0);
      }
      case Run() -> ask(m, s.query(), s.options(), 0);
      case Due(var gen) -> gen != s.generation() || s.query().isEmpty() ? Next.of(m) : start(m, s);
      case Found(var gen, var hits) -> {
        if (gen != s.generation()) {
          yield Next.of(m);
        }
        var results = new ArrayList<>(s.results());
        results.add(hits);
        yield Next.of(with(m, s.results(gen, results, s.phase())));
      }
      case Ended(var gen, var done) ->
          gen != s.generation()
              ? Next.of(m)
              : Next.of(
                  with(m, s.results(gen, s.results(), done.fold(d -> (Phase) d, Failed::new))));
      case Read(var gen, var result) ->
          result instanceof Result.Err<Void>(var why) && gen == s.generation()
              ? update(m, new Ended(gen, Result.err(why)), env)
              : Next.of(m);
      case Fold(var file) -> {
        var folded = new HashSet<>(s.folded());
        if (!folded.remove(file)) {
          folded.add(file);
        }
        yield Next.of(with(m, s.folded(folded)));
      }
      case ReplaceAll() -> {
        if (s.results().isEmpty() || !(s.phase() instanceof Done)) {
          yield Next.of(m);
        }
        var asked = Code.snapshot(m);
        var files = s.results().stream().map(FileHits::file).toList();
        var find = Workbench.effective(m, s.find());
        var with = s.replace();
        long most = maxBytes(m);
        yield Next.of(
            m,
            Cmd.perform(
                () -> replaceAll(files, asked, find, with, most),
                r -> new Replacing(asked, r.flatMap(x -> x))));
      }
      case Replacing(var asked, var edit) ->
          edit.fold(
              e -> {
                var applied = Code.applyEdit(m, "Replace All", asked, e, Optional.empty(), env);
                var after = state(applied.state());
                // what was found is out of date: the page shows nothing until the query runs again
                return Next.of(
                    with(applied.state(), after.asked(after.query(), after.options())),
                    applied.cmd());
              },
              err -> Toasts.show(m, Kit.Tone.ERROR, "Replace All failed", err));
    };
  }

  /**
   * New filters: the query runs again as typing it would, after a rest when the settings search as
   * one types.
   */
  private static Next<Pad.Model, Pad.Msg> filters(Pad.Model m, String include, String exclude) {
    var s = state(m).filters(include, exclude);
    if (!Workbench.on(m, "search.search_on_type")) {
      return Next.of(with(m, s));
    }
    return ask(with(m, s), s.query(), s.options(), REST_MS);
  }

  /** A new query, run after {@code wait} milliseconds unless another follows. */
  private static Next<Pad.Model, Pad.Msg> ask(
      Pad.Model m, String query, Search.Options options, long wait) {
    var s = state(m).asked(query, options);
    var next = with(m, s);
    if (query.isEmpty()) {
      LATEST.set(s.generation());
      return Next.of(next);
    }
    if (wait <= 0) {
      return start(next, s);
    }
    int gen = s.generation();
    return Next.of(
        next,
        Cmd.perform(
            () -> {
              Thread.sleep(wait);
              return gen;
            },
            r -> new Due(gen)));
  }

  private static Next<Pad.Model, Pad.Msg> start(Pad.Model m, State s) {
    var find = Workbench.effective(m, s.find());
    var bad = Search.pattern(find);
    var include = globs(s.include());
    var exclude = globs(s.exclude());
    var why =
        bad instanceof Result.Err<?>(var e)
            ? Optional.of(e)
            : include instanceof Result.Err<Globs>(var e)
                ? Optional.of("Files to include: " + e)
                : exclude instanceof Result.Err<Globs>(var e)
                    ? Optional.of("Files to exclude: " + e)
                    : Optional.<String>empty();
    if (why.isPresent()) {
      return Next.of(with(m, s.results(s.generation(), List.of(), new Failed(why.get()))));
    }
    int gen = s.generation();
    LATEST.set(gen);
    var files =
        filtered(
            searched(m, m.projects().changes().repo()),
            m.root(),
            ((Result.Ok<Globs>) include).value(),
            ((Result.Ok<Globs>) exclude).value());
    var open = Code.snapshot(m);
    long most = maxBytes(m);
    var searching = with(m, s.results(gen, List.of(), new Searching()));
    return Next.of(
        searching,
        Cmd.stream(
            emit -> emit.accept(new Ended(gen, search(gen, files, open, find, most, emit))),
            r -> new Read(gen, r)));
  }

  // ---- the shell: reading files
  // -------------------------------------------------------------------

  /**
   * The text of {@code file}, or nothing when it is over {@code most} bytes, binary or not UTF-8.
   */
  static Optional<String> text(Path file, long most) {
    try {
      if (Files.size(file) > most) {
        return Optional.empty();
      }
      var bytes = Files.readAllBytes(file);
      for (int i = 0; i < Math.min(bytes.length, 8000); i++) {
        if (bytes[i] == 0) {
          return Optional.empty();
        }
      }
      return Optional.of(
          StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
    } catch (CharacterCodingException e) {
      return Optional.empty();
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  /**
   * Reads each file (an open one as the editor has it) and emits its matches; stops at a newer
   * query.
   */
  private static Result<Done> search(
      int gen,
      List<Path> files,
      Map<Path, String> open,
      Search.Find find,
      long most,
      Consumer<? super Pad.Msg> emit) {
    int total = 0;
    int searched = 0;
    for (var file : files) {
      if (LATEST.get() != gen) {
        return Result.ok(new Done(searched, false));
      }
      var text = Optional.ofNullable(open.get(file)).or(() -> text(file, most));
      if (text.isEmpty()) {
        continue;
      }
      searched++;
      var found = hits(text.get(), find, Math.min(PER_FILE, LIMIT - total));
      if (found instanceof Result.Err<List<Hit>>(var why)) {
        return Result.err(why);
      }
      var list = ((Result.Ok<List<Hit>>) found).value();
      if (!list.isEmpty()) {
        total += list.size();
        emit.accept(new Found(gen, new FileHits(file, list)));
        if (total >= LIMIT) {
          return Result.ok(new Done(searched, true));
        }
      }
    }
    return Result.ok(new Done(searched, false));
  }

  /** The edit that replaces every match in {@code files}, worked out from their text now. */
  private static Result<Lsp.WorkspaceEdit> replaceAll(
      List<Path> files, Map<Path, String> open, Search.Find find, String with, long most) {
    var edits = new HashMap<Path, List<Lsp.Edit>>();
    for (var file : files) {
      var text = Optional.ofNullable(open.get(file)).or(() -> text(file, most));
      if (text.isEmpty()) {
        continue;
      }
      var e = edits(text.get(), find, with);
      if (e instanceof Result.Err<List<Lsp.Edit>>(var why)) {
        return Result.err(why);
      }
      var list = ((Result.Ok<List<Lsp.Edit>>) e).value();
      if (!list.isEmpty()) {
        edits.put(file, list);
      }
    }
    return Result.ok(new Lsp.WorkspaceEdit(edits, List.of(), Map.of()));
  }

  // ---- view -------------------------------------------------------------------------------------

  /**
   * The page: the query and its options, the replacement, a line on how it went, and the matches by
   * file.
   */
  static Node<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var s = state(m);
    var o = s.options();
    var query = k.input(s.query(), "Search", Query::new, true, Kit.Size.SM).width(0).grow(1);
    if (s.phase() instanceof Failed) {
      query = query.border(1, t.destructive());
    }
    var options =
        k.segmented(
            k.segment("Aa", o.matchCase(), new Toggle(FindBar.Option.MATCH_CASE)),
            k.segment("Word", o.wholeWord(), new Toggle(FindBar.Option.WHOLE_WORD)),
            k.segment(".*", o.regex(), new Toggle(FindBar.Option.REGEX)));
    var replace =
        ui.row(
                k.input(s.replace(), "Replace", Replace::new, Kit.Size.SM).width(0).grow(1),
                k.button("Replace All", new ReplaceAll(), Kit.Variant.SECONDARY, Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER);
    int count = s.count();
    var line =
        switch (s.phase()) {
          case Idle _ -> "";
          case Searching _ -> count == 0 ? "Searching…" : summary(count, s.results().size()) + "…";
          case Done d ->
              count == 0
                  ? "No results"
                  : summary(count, s.results().size())
                      + (d.truncated() ? " (stopped at " + LIMIT + ")" : "");
          case Failed f -> f.why();
        };
    var include =
        k.input(s.include(), "Files to include", Include::new, Kit.Size.SM).width(0).grow(1);
    var exclude =
        k.input(s.exclude(), "Files to exclude", Exclude::new, Kit.Size.SM).width(0).grow(1);
    var head =
        ui.column(
                ui.row(query).onKey("enter", new Run()),
                ui.row(options),
                replace,
                ui.column(
                        k.text("files to include", Type.XS).color(t.mutedForeground()),
                        ui.row(include).onKey("enter", new Run()))
                    .gap(t.space(1)),
                ui.column(
                        k.text("files to exclude", Type.XS).color(t.mutedForeground()),
                        ui.row(exclude).onKey("enter", new Run()))
                    .gap(t.space(1)),
                k.text(line, Type.XS)
                    .color(s.phase() instanceof Failed ? t.destructive() : t.mutedForeground())
                    .maxLines(1))
            .gap(t.space(2))
            .padding(Insets.symmetric(t.space(1), t.space(3)));
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var f : s.results()) {
      boolean folded = s.folded().contains(f.file());
      var name =
          f.file().getFileName() == null ? f.file().toString() : f.file().getFileName().toString();
      var parent = f.file().getParent();
      var folder =
          parent == null || !parent.startsWith(m.root())
              ? ""
              : m.root().relativize(parent).toString();
      rows.add(
          k.item(
                  Kit.Size.SM,
                  false,
                  List.of(
                      k.icon(folded ? Icons.CHEVRON_RIGHT : Icons.CHEVRON_DOWN, 12)
                          .color(t.mutedForeground()),
                      k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1),
                      k.text(folder, Type.XS)
                          .color(t.mutedForeground())
                          .maxLines(1)
                          .keepEnd()
                          .giveUp(1)
                          .grow(1),
                      k.badge(String.valueOf(f.hits().size()), Kit.Variant.SECONDARY)))
              .onPress(new Fold(f.file()))
              .key(f.file().toString()));
      if (folded) {
        continue;
      }
      for (var h : f.hits()) {
        var p = h.preview();
        var shown =
            ui.row(
                    // the line after the match goes first, then what comes before it, the match
                    // last
                    k.text(p.substring(0, h.from()), Type.SM)
                        .color(t.mutedForeground())
                        .maxLines(1)
                        .keepEnd()
                        .giveUp(1),
                    ui.row(
                            k.text(p.substring(h.from(), h.to()), Type.SM)
                                .color(t.foreground())
                                .maxLines(1))
                        .background(t.primary().withAlpha(0.25))
                        .radius(t.radiusSm()),
                    k.text(p.substring(h.to()), Type.SM)
                        .color(t.mutedForeground())
                        .maxLines(1)
                        .giveUp(2)
                        .grow(1))
                .align(Align.CENTER);
        rows.add(
            k.item(Kit.Size.SM, false, List.of(ui.row().width(t.space(3)), shown.grow(1)))
                .onPress(new Code.GoTo(f.file(), new Lsp.Span(h.start(), h.end())))
                .key(f.file() + ":" + h.range().start()));
      }
    }
    return ui.column(
            head,
            k.separator(),
            ui.column(rows).padding(Insets.symmetric(t.space(1), t.space(2))).grow(1).scrollY())
        .grow(1);
  }

  private static String summary(int count, int files) {
    return count
        + (count == 1 ? " result in " : " results in ")
        + files
        + (files == 1 ? " file" : " files");
  }
}
