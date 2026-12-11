package lotus.studio.domain.search;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.quickopen.Globs;
import lotus.studio.domain.settings.Options;

/**
 * The project search's pure part: the matches in one text with their lines and previews, what each
 * message does to the page, and Replace All on the files open in tabs. Reading and writing the
 * other files is the infrastructure's.
 *
 * <p>Laws ({@code ProjectSearchRulesTest}): {@link #hits} gives {@link Search#all}'s ranges, each
 * on the line that holds its start, its preview holding the matched text when the match is on one
 * line; matches for an older generation change nothing; a new query drops what was found.
 */
public final class ProjectSearchRules {

  private ProjectSearchRules() {}

  /** At most this many characters of a line are shown around a match. */
  public static final int PREVIEW = 120;

  /** How many characters before a match its preview keeps. */
  static final int BEFORE = 30;

  /**
   * The matches of {@code find} in {@code text}, at most {@code limit}, each with its line and
   * preview. Lines are counted once, left to right, so the cost is the text's length and the
   * matches' previews.
   */
  public static Result<List<Hit>> hits(CharSequence text, Search.Find find, int limit) {
    return Search.all(text, find, limit)
        .map(ranges -> {
          var out = new ArrayList<Hit>(ranges.size());
          int line = 1;
          int lineStart = 0;
          int scanned = 0;
          for (var r : ranges) {
            for (; scanned < r.start(); scanned++) {
              if (text.charAt(scanned) == '\n') {
                line++;
                lineStart = scanned + 1;
              }
            }
            out.add(hit(text, r, line, lineStart));
          }
          return List.copyOf(out);
        });
  }

  private static Hit hit(CharSequence text, TextRange r, int line, int lineStart) {
    int lineEnd = r.start();
    while (lineEnd < text.length() && text.charAt(lineEnd) != '\n') {
      lineEnd++;
    }
    int from = r.start();
    int to = Math.min(r.end(), lineEnd);
    int indent = lineStart;
    while (indent < from && Character.isWhitespace(text.charAt(indent))) {
      indent++;
    }
    int a = Math.max(indent, from - BEFORE);
    int b = Math.min(lineEnd, Math.max(to, a + PREVIEW));
    var preview = (a > indent ? "…" : "") + text.subSequence(a, b);
    int shift = preview.length() - (b - a);
    return new Hit(r, line, preview, from - a + shift, to - a + shift);
  }

  /**
   * The page shown, its query what {@link FindRules#seed} gives from the shown file, as {@code
   * seed_search_query_from_cursor} says.
   */
  public static Studio show(Studio s) {
    var p = s.find().project().shown(true);
    var seed = FindRules.seed(s).filter(t -> !t.equals(p.query()));
    return s.find(s.find().project(seed.map(q -> p.asked(q, p.options())).orElse(p)));
  }

  /** The page hidden. */
  public static Studio hide(Studio s) {
    return s.find(s.find().project(s.find().project().shown(false)));
  }

  /** A new query {@code q} with {@code options}: the next generation, nothing found yet. */
  public static Studio asked(Studio s, String q, Search.Options options) {
    return s.find(s.find().project(s.find().project().asked(q, options)));
  }

  /** New filters {@code include} and {@code exclude}: the next generation, nothing found yet. */
  public static Studio filters(Studio s, String include, String exclude) {
    return s.find(s.find().project(s.find().project().filters(include, exclude)));
  }

  /**
   * {@code s} with the query and filters a workspace kept put back in the Search page's fields,
   * nothing found until the query runs; {@code s} itself when they are those it holds.
   */
  public static Studio kept(Studio s, String query, String include, String exclude) {
    var p = s.find().project();
    if (p.query().equals(query) && p.include().equals(include) && p.exclude().equals(exclude)) {
      return s;
    }
    return s.find(s.find().project(p.kept(query, include, exclude)));
  }

  /**
   * The search of the current query started: it is searching, or failed when the query is not a
   * pattern or a filter not a list of globs, naming the field.
   */
  public static Studio started(Studio s) {
    var p = s.find().project();
    var why =
        Search.pattern(p.find()) instanceof Result.Err<?>(var e)
            ? Optional.of(e)
            : globs(p.include()) instanceof Result.Err<Globs>(var e)
                ? Optional.of("Files to include: " + e)
                : globs(p.exclude()) instanceof Result.Err<Globs>(var e)
                    ? Optional.of("Files to exclude: " + e)
                    : Optional.<String>empty();
    var phase = why.<Phase>map(Phase.Failed::new).orElseGet(Phase.Searching::new);
    return s.find(s.find().project(p.phase(phase)));
  }

  /**
   * The globs a filter field holds, or why it does not read. Commas outside braces part the globs;
   * blank ones are dropped. Never throws.
   */
  public static Result<Globs> globs(String field) {
    try {
      return Result.ok(Globs.of(field));
    } catch (RuntimeException e) {
      return Result.err("Not a glob: " + field.strip());
    }
  }

  /**
   * {@code files} less those the filters leave out, in order: a file stays when {@code include} is
   * empty or matches it (or a folder it is in) and {@code exclude} does not; each is matched by its
   * path relative to {@code root}, with {@code /} between names. A file outside {@code root} is
   * matched by its whole path.
   *
   * <p>Laws ({@code ProjectSearchRulesTest}): with no globs every file stays; a file excluded never
   * stays, whatever includes it; the files an include list keeps are those any one of its globs
   * keeps; filtering twice is filtering once.
   */
  public static List<Path> filtered(List<Path> files, Path root, Globs include, Globs exclude) {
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

  /** The largest file a search reads, in bytes, as {@code search.max_file_size} says. */
  public static long maxBytes(Options o) {
    float mb = o.number("search.max_file_size");
    return (long) (Float.isFinite(mb) && mb > 0 ? mb : ProjectSearch.MAX_MEGABYTES) * 1_000_000L;
  }

  /** {@code files} found for query {@code generation}: kept when it is still the query. */
  public static Studio found(Studio s, int generation, List<FileHits> files) {
    var p = s.find().project();
    return generation != p.generation() || files.isEmpty()
        ? s
        : s.find(s.find().project(p.found(files)));
  }

  /** Query {@code generation} ended as {@code done} says, when it is still the query. */
  public static Studio ended(Studio s, int generation, Result<Phase.Done> done) {
    var p = s.find().project();
    return generation != p.generation()
        ? s
        : s.find(s.find().project(p.phase(done.fold(d -> (Phase) d, Phase.Failed::new))));
  }

  /** {@code file}'s matches hidden, or shown again. */
  public static Studio fold(Studio s, Path file) {
    var p = s.find().project();
    var folded = new HashSet<>(p.folded());
    if (!folded.remove(file)) {
      folded.add(file);
    }
    return s.find(s.find().project(p.folded(folded)));
  }

  /** The text of each file open in a text tab, as edited: what a search reads instead of disk. */
  public static Map<Path, Rope> open(Editors e) {
    var out = new LinkedHashMap<Path, Rope>();
    for (var t : e.tabs()) {
      if (t instanceof Tab.Doc d) {
        out.put(d.file(), d.text());
      }
    }
    return out;
  }

  /**
   * Replace All on the files found that are open in text tabs: their text replaced in memory, so
   * the user's edits and undo stay theirs and nothing is written under them.
   *
   * @param editors the editors after
   * @param files how many open files changed
   * @param matches how many matches they held
   */
  public record InMemory(Editors editors, int files, int matches) {}

  /** {@link InMemory} for the files {@code found}, replacing {@code find} by {@code with}. */
  public static Result<InMemory> replaceOpen(
      Editors e, List<Path> found, Search.Find find, String with) {
    int files = 0;
    int matches = 0;
    for (var file : found) {
      if (!(e.tab(file).orElse(null) instanceof Tab.Doc d)) {
        continue;
      }
      var done = Search.replaceAll(d.text().toString(), find, with);
      if (done instanceof Result.Err<Search.Replaced>(var why)) {
        return Result.err(why);
      }
      var r = ((Result.Ok<Search.Replaced>) done).value();
      if (r.count() > 0) {
        e = EditorRules.edited(e, file, Rope.of(r.text()));
        files++;
        matches += r.count();
      }
    }
    return Result.ok(new InMemory(e, files, matches));
  }

  /** The files found that are not open in a text tab: those Replace All writes on disk. */
  public static List<Path> onDisk(Editors e, List<Path> found) {
    var out = new ArrayList<Path>();
    for (var file : found) {
      if (!(e.tab(file).orElse(null) instanceof Tab.Doc)) {
        out.add(file);
      }
    }
    return out;
  }

  /** The files found, in order. */
  public static List<Path> files(ProjectSearch p) {
    var out = new ArrayList<Path>(p.results().size());
    for (var f : p.results()) {
      out.add(f.file());
    }
    return out;
  }

  /** What the page says of how the search went, empty while idle. */
  public static String summary(ProjectSearch p) {
    int count = p.count();
    int files = p.results().size();
    return switch (p.phase()) {
      case Phase.Idle i -> "";
      case Phase.Searching x -> count == 0 ? "Searching…" : results(count, files) + "…";
      case Phase.Done d ->
          count == 0
              ? "No results"
              : results(count, files)
                  + (d.truncated() ? " (stopped at " + ProjectSearch.LIMIT + ")" : "");
      case Phase.Failed f -> f.why();
    };
  }

  private static String results(int count, int files) {
    return count
        + (count == 1 ? " result in " : " results in ")
        + files
        + (files == 1 ? " file" : " files");
  }
}
