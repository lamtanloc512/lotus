package lotus.studio.domain.search;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;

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

  /** The search of the current query started: it is searching, or failed when not a pattern. */
  public static Studio started(Studio s) {
    var p = s.find().project();
    var phase =
        Search.pattern(p.find())
            .fold(ok -> (Phase) new Phase.Searching(), why -> (Phase) new Phase.Failed(why));
    return s.find(s.find().project(p.phase(phase)));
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
