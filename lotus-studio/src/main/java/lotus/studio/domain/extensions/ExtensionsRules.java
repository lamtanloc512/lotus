package lotus.studio.domain.extensions;

import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.api.Result;
import lotus.studio.domain.Studio;

/**
 * The extensions picker's rules, as pure functions of the state.
 *
 * <p>Laws ({@code ExtensionsRulesTest}): an answer to any search but the newest leaves the state as
 * it was; typing in {@link ExtensionsPanel.Mode#BROWSE} numbers a new search; the chosen row is
 * always one of the rows (or 0 when there are none) after any move; the installed rows that match
 * what was typed are among those that match nothing typed; every rule leaves a closed picker
 * closed.
 */
public final class ExtensionsRules {

  private ExtensionsRules() {}

  /** {@code s} with the picker open in {@code mode}; the same picker when it is open already. */
  public static Studio open(Studio s, ExtensionsPanel.Mode mode) {
    if (s.extensions().filter(p -> p.mode() == mode).isPresent()) {
      return s;
    }
    return s.extensions(Optional.of(ExtensionsPanel.opened(mode)));
  }

  /** {@code s} with {@code text} typed; in Browse a new search is numbered, its answer awaited. */
  public static Studio typed(Studio s, String text) {
    var clean = text.replace("\n", "").replace("\r", "");
    return with(
        s,
        p ->
            p.typed().equals(clean)
                ? p
                : p.typed(
                    clean,
                    p.mode() == ExtensionsPanel.Mode.BROWSE ? p.attempt() + 1 : p.attempt()));
  }

  /** {@code s} with the answer to search {@code attempt}, when it is the newest asked. */
  public static Studio searched(Studio s, int attempt, Result<List<Listing>> found) {
    return with(s, p -> p.attempt() == attempt ? p.found(found) : p);
  }

  /** {@code s} with the installed extensions listed. */
  public static Studio listed(Studio s, List<Installed> installed) {
    return with(
        s,
        p -> {
          var next = p.installed(installed);
          return next.selected(Math.min(p.selected(), Math.max(0, next.rows().size() - 1)));
        });
  }

  /** {@code s} with the chosen row moved by {@code delta}, wrapping round. */
  public static Studio move(Studio s, int delta) {
    return with(
        s,
        p -> {
          int n = p.rows().size();
          return n == 0 ? p.selected(0) : p.selected(Math.floorMod(p.selected() + delta, n));
        });
  }

  /** The row at {@code index}, while the picker is open and has it. */
  public static Optional<ExtensionsPanel.Row> row(Studio s, int index) {
    return s.extensions()
        .flatMap(p -> {
          var rows = p.rows();
          return index >= 0 && index < rows.size()
              ? Optional.of(rows.get(index))
              : Optional.empty();
        });
  }

  /** The chosen row, while the picker is open and has one. */
  public static Optional<ExtensionsPanel.Row> chosen(Studio s) {
    return s.extensions().flatMap(p -> row(s, p.selected()));
  }

  /** {@code s} with {@code id} being installed or removed, or none when empty. */
  public static Studio busy(Studio s, Optional<String> id) {
    return with(s, p -> p.busy(id));
  }

  /** {@code s} with the picker closed. */
  public static Studio close(Studio s) {
    return s.extensions(Optional.empty());
  }

  /**
   * The line told when {@code installed} is installed: its name and how many colour themes it
   * gives, which Select Color Theme now offers.
   */
  public static String installedNotice(Installed installed) {
    int n = installed.manifest().themes().size();
    var name = installed.manifest().name();
    return n == 0
        ? "Installed " + name + ". It gives no colour theme."
        : "Installed "
            + name
            + ": "
            + (n == 1 ? "its colour theme is" : "its " + n + " colour themes are")
            + " in Select Color Theme.";
  }

  private static Studio with(Studio s, UnaryOperator<ExtensionsPanel> change) {
    return s.extensions().map(p -> s.extensions(Optional.of(change.apply(p)))).orElse(s);
  }
}
