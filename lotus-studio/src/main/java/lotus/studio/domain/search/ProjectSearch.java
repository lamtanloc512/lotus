package lotus.studio.domain.search;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The sidebar's Search page: a query over the open folder's files, its replacement, and the matches
 * found so far, file by file, and the two fields that narrow the files read (ADR 0117): files to
 * include and files to exclude, each a list of comma-separated globs matched against the path
 * relative to the folder ({@link ProjectSearchRules#filtered}). Value type.
 *
 * <p>Laws: {@code count} is the number of hits in {@code results}; a new query, or new filters, has
 * a greater {@code generation} and no results.
 *
 * @param shown whether the sidebar shows the page instead of the folder's tree
 * @param query the text to find
 * @param replace what replaces it
 * @param options regex, match case, whole word
 * @param generation the query's number: matches for an older one are dropped
 * @param results the files with matches so far, in the order they were read
 * @param count how many matches {@code results} holds
 * @param phase where the search is
 * @param folded the files whose matches are hidden
 * @param include the globs of the files to read, comma-separated; empty, every file
 * @param exclude the globs of the files not to read, comma-separated
 */
public record ProjectSearch(
    boolean shown,
    String query,
    String replace,
    Search.Options options,
    int generation,
    List<FileHits> results,
    int count,
    Phase phase,
    Set<Path> folded,
    String include,
    String exclude) {

  /** At most this many matches in all. */
  public static final int LIMIT = 5_000;

  /** At most this many matches in one file. */
  public static final int PER_FILE = 1_000;

  /** A file over this many megabytes is not searched, unless {@code search.max_file_size} says. */
  public static final int MAX_MEGABYTES = 8;

  /** How long typing rests, in milliseconds, before the query runs. */
  public static final long REST_MS = 250;

  /** Hidden, nothing asked. */
  public static final ProjectSearch NONE =
      new ProjectSearch(
          false,
          "",
          "",
          Search.Options.DEFAULT,
          0,
          List.of(),
          0,
          new Phase.Idle(),
          Set.of(),
          "",
          "");

  public ProjectSearch {
    Objects.requireNonNull(query, "query");
    Objects.requireNonNull(replace, "replace");
    Objects.requireNonNull(options, "options");
    Objects.requireNonNull(phase, "phase");
    Objects.requireNonNull(include, "include");
    Objects.requireNonNull(exclude, "exclude");
    results = List.copyOf(results);
    folded = Set.copyOf(folded);
  }

  /** What the query finds. */
  public Search.Find find() {
    return new Search.Find(query, options);
  }

  public ProjectSearch shown(boolean s) {
    return new ProjectSearch(
        s, query, replace, options, generation, results, count, phase, folded, include, exclude);
  }

  public ProjectSearch replace(String r) {
    return new ProjectSearch(
        shown, query, r, options, generation, results, count, phase, folded, include, exclude);
  }

  public ProjectSearch phase(Phase p) {
    return new ProjectSearch(
        shown, query, replace, options, generation, results, count, p, folded, include, exclude);
  }

  public ProjectSearch folded(Set<Path> f) {
    return new ProjectSearch(
        shown, query, replace, options, generation, results, count, phase, f, include, exclude);
  }

  /** The filters typed: the next generation, no results yet, as for a new query. */
  public ProjectSearch filters(String in, String out) {
    return new ProjectSearch(
        shown,
        query,
        replace,
        options,
        generation + 1,
        List.of(),
        0,
        new Phase.Idle(),
        Set.of(),
        in,
        out);
  }

  /** The query and filters a workspace keeps: the next generation, nothing found yet. */
  public ProjectSearch kept(String q, String in, String out) {
    return new ProjectSearch(
        shown,
        q,
        replace,
        options,
        generation + 1,
        List.of(),
        0,
        new Phase.Idle(),
        Set.of(),
        in,
        out);
  }

  /** {@code more} found for this query, after the results so far. */
  public ProjectSearch found(List<FileHits> more) {
    var all = new ArrayList<FileHits>(results.size() + more.size());
    all.addAll(results);
    int n = count;
    for (var f : more) {
      all.add(f);
      n += f.hits().size();
    }
    return new ProjectSearch(
        shown, query, replace, options, generation, all, n, phase, folded, include, exclude);
  }

  /** A new query: the next generation, no results yet, nothing folded. */
  public ProjectSearch asked(String q, Search.Options o) {
    return new ProjectSearch(
        shown,
        q,
        replace,
        o,
        generation + 1,
        List.of(),
        0,
        new Phase.Idle(),
        Set.of(),
        include,
        exclude);
  }
}
