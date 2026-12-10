package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import lotus.studio.domain.markdown.Memo;
import lotus.studio.domain.quickopen.Globs;

/**
 * Which entries of a folder the panel shows and in what order, as the settings {@code
 * project_panel.hide_hidden}, {@code project_panel.sort_mode} and {@code file_scan_exclusions} say.
 * Value type.
 *
 * <p>Laws ({@code DisplayLawsTest}): {@link #shown} keeps a subset of the listing, every entry kept
 * once; with nothing hidden and no exclusions it keeps all; with {@code hideHidden} no kept name
 * starts with a dot; no kept entry under {@code root} is excluded; the order is {@link #sort}'s,
 * whatever the listing's.
 *
 * @param hideHidden names starting with a dot are left out
 * @param sort how the entries are ordered
 * @param exclusions the globs of files and folders left out, as the setting holds them
 */
public record Display(boolean hideHidden, Sort sort, String exclusions) {

  /** How a folder's entries are ordered. */
  public enum Sort {
    DIRECTORIES_FIRST,
    MIXED,
    FILES_FIRST;

    /** The order named by a setting's value, folders first when unknown. */
    public static Sort of(String value) {
      return switch (value) {
        case "mixed" -> MIXED;
        case "files_first" -> FILES_FIRST;
        default -> DIRECTORIES_FIRST;
      };
    }
  }

  /** The globs {@code file_scan_exclusions} starts with. */
  public static final String EXCLUSIONS =
      "**/.git, **/.svn, **/.hg, **/.jj, **/CVS, **/.DS_Store, **/Thumbs.db,"
          + " **/.classpath, **/.settings";

  /** The settings' defaults: hidden files left out, folders first, the default exclusions. */
  public static final Display DEFAULT = new Display(true, Sort.DIRECTORIES_FIRST, EXCLUSIONS);

  public Display {
    Objects.requireNonNull(sort, "sort");
    Objects.requireNonNull(exclusions, "exclusions");
  }

  private record Compiled(String list, Globs globs) {}

  private static final AtomicReference<Compiled> GLOBS =
      new AtomicReference<>(new Compiled("", Globs.NONE));

  /** The globs of {@link #exclusions}, compiled once while the setting stays the same. */
  public Globs globs() {
    var last = GLOBS.get();
    if (last.list().equals(exclusions)) {
      return last.globs();
    }
    var globs = Globs.of(exclusions);
    GLOBS.set(new Compiled(exclusions, globs));
    return globs;
  }

  /** Whether {@code path}, inside {@code root}, is left out by the exclusions. */
  public boolean excluded(Path root, Path path) {
    return path.startsWith(root)
        && !path.equals(root)
        && globs().excludes(root.relativize(path).toString());
  }

  /**
   * What answers {@link #shown}: the listing by identity, which stays the same object while the
   * folder does not change, the rest by value.
   */
  private record Key(List<Entry> entries, Display display, Path root) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Key k
          && k.entries == entries
          && k.display.equals(display)
          && Objects.equals(k.root, root);
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(entries) * 31 + display.hashCode();
    }
  }

  /** The open folders' shown entries, at most 2,048 folders and 400,000 entries kept. */
  private static final Memo<Key, List<Entry>> SHOWN =
      new Memo<>(2048, 400_000, k -> k.entries().size());

  /**
   * The entries of {@code listing} the panel shows, in order: hidden ones left out when {@link
   * #hideHidden}, those inside {@code root} the exclusions match left out; {@code root} may be null
   * for a folder outside the project.
   */
  public List<Entry> shown(List<Entry> listing, Path root) {
    return SHOWN.get(new Key(listing, this, root), k -> filtered(listing, root));
  }

  private List<Entry> filtered(List<Entry> listing, Path root) {
    var out = new ArrayList<Entry>(listing.size());
    for (var e : listing) {
      if (hideHidden && e.name().startsWith(".") || root != null && excluded(root, e.path())) {
        continue;
      }
      out.add(e);
    }
    Comparator<Entry> byName =
        Comparator.comparing((Entry e) -> e.name().toLowerCase(Locale.ROOT))
            .thenComparing(Entry::name);
    var order =
        switch (sort) {
          case DIRECTORIES_FIRST ->
              Comparator.comparing((Entry e) -> !e.folder()).thenComparing(byName);
          case FILES_FIRST -> Comparator.comparing(Entry::folder).thenComparing(byName);
          case MIXED -> byName;
        };
    out.sort(order);
    return List.copyOf(out);
  }
}
