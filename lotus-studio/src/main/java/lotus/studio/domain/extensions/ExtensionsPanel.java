package lotus.studio.domain.extensions;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Result;

/**
 * The extensions picker while it is open: the colour themes Open VSX offers for what was typed
 * ({@link Mode#BROWSE}), or the extensions installed ({@link Mode#INSTALLED}). Value type.
 *
 * @param mode which list it shows
 * @param typed the field's text
 * @param selected the chosen row
 * @param attempt the number of the newest search asked; an answer to an older one is dropped
 * @param found the newest search's answer, empty until one comes
 * @param installed the extensions installed, as last listed
 * @param busy the extension being installed or removed, while one is
 */
public record ExtensionsPanel(
    Mode mode,
    String typed,
    int selected,
    int attempt,
    Optional<Result<List<Listing>>> found,
    List<Installed> installed,
    Optional<String> busy) {

  /** Which list the picker shows. */
  public enum Mode {
    /** Colour themes on Open VSX: Enter installs the chosen one. */
    BROWSE,
    /** The extensions installed: Enter removes the chosen one. */
    INSTALLED
  }

  public ExtensionsPanel {
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(typed, "typed");
    Objects.requireNonNull(found, "found");
    installed = List.copyOf(installed);
    Objects.requireNonNull(busy, "busy");
  }

  /** Just opened in {@code mode}, its first search numbered 1. */
  public static ExtensionsPanel opened(Mode mode) {
    return new ExtensionsPanel(mode, "", 0, 1, Optional.empty(), List.of(), Optional.empty());
  }

  /**
   * One row: an extension offered or installed.
   *
   * @param id its id
   * @param title its name for people
   * @param about a line about it: its publisher, version and downloads, or its themes
   * @param listing the listing it is, when offered
   */
  public record Row(String id, String title, String about, Optional<Listing> listing) {}

  /**
   * The rows shown: the search's listings, or the installed extensions that match what was typed.
   */
  public List<Row> rows() {
    return switch (mode) {
      case BROWSE ->
          found.flatMap(r -> r.fold(Optional::of, e -> Optional.<List<Listing>>empty())).stream()
              .flatMap(List::stream)
              .map(l ->
                  new Row(
                      l.id(),
                      l.title(),
                      l.namespace()
                          + " · "
                          + l.version()
                          + " · "
                          + Registry.count(l.downloads())
                          + " downloads"
                          + (l.description().isEmpty() ? "" : " · " + l.description()),
                      Optional.of(l)))
              .toList();
      case INSTALLED -> {
        var q = typed.strip().toLowerCase(Locale.ROOT);
        yield installed.stream()
            .filter(i ->
                q.isEmpty()
                    || i.id().contains(q)
                    || i.manifest().name().toLowerCase(Locale.ROOT).contains(q))
            .map(i ->
                new Row(
                    i.id(),
                    i.manifest().name(),
                    i.id()
                        + " · "
                        + i.manifest().version()
                        + " · "
                        + themes(i.manifest().themes().size()),
                    Optional.empty()))
            .toList();
      }
    };
  }

  private static String themes(int n) {
    return n == 1 ? "1 colour theme" : n + " colour themes";
  }

  public ExtensionsPanel typed(String t, int a) {
    return new ExtensionsPanel(mode, t, 0, a, found, installed, busy);
  }

  public ExtensionsPanel selected(int s) {
    return new ExtensionsPanel(mode, typed, s, attempt, found, installed, busy);
  }

  public ExtensionsPanel found(Result<List<Listing>> f) {
    return new ExtensionsPanel(mode, typed, 0, attempt, Optional.of(f), installed, busy);
  }

  public ExtensionsPanel installed(List<Installed> i) {
    return new ExtensionsPanel(mode, typed, selected, attempt, found, i, busy);
  }

  public ExtensionsPanel busy(Optional<String> b) {
    return new ExtensionsPanel(mode, typed, selected, attempt, found, installed, b);
  }
}
