package lotus.studio.domain.lsp;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * What the Language servers page lists and how a fetch is said, as pure functions of {@link
 * Installs}.
 *
 * <p>Laws ({@code ServerRowsLawsTest}): a row offers Install only when nothing managed is usable,
 * and Update or Remove only when something is; no row offers a button while its fetch runs; the
 * line to copy is offered only for a server Lotus Studio cannot fetch and the search path lacks.
 */
public final class ServerRows {

  private ServerRows() {}

  /** What a row's buttons do. */
  public enum Action {
    INSTALL,
    UPDATE,
    REMOVE,
    COPY
  }

  /**
   * One language's row on the page. Value type.
   *
   * @param id the language id
   * @param title its name
   * @param server the server's name
   * @param status what is the case: what is used, installing, failed
   * @param detail more (the other source, the licence, the install command), or {@code ""}
   * @param actions the buttons
   * @param choice whether to offer the choice between the search path and the managed server
   * @param source the choice made
   * @param command the line that installs the server by hand, for what cannot be fetched
   * @param ok whether a server is in use (the status is good news)
   * @param busy whether a fetch is under way
   */
  public record Row(
      String id,
      String title,
      String server,
      String status,
      String detail,
      List<Action> actions,
      boolean choice,
      ServerConfig.Source source,
      Optional<String> command,
      boolean ok,
      boolean busy) {
    public Row {
      actions = List.copyOf(actions);
    }
  }

  /** The name a language is shown with. */
  public static String title(String id) {
    return switch (id) {
      case "java" -> "Java";
      case "scala" -> "Scala";
      case "kotlin" -> "Kotlin";
      case "rust" -> "Rust";
      case "c" -> "C and C++";
      case "python" -> "Python";
      case "typescript" -> "TypeScript and JavaScript";
      case "go" -> "Go";
      case "swift" -> "Swift";
      case "shellscript" -> "Shell";
      case "css" -> "CSS";
      case "html" -> "HTML";
      case "json" -> "JSON";
      case "yaml" -> "YAML";
      case "php" -> "PHP";
      case "toml" -> "TOML";
      case "sql" -> "SQL";
      case "csharp" -> "C#";
      case "ocaml" -> "OCaml";
      case "gradle" -> "Gradle";
      default -> id.isEmpty() ? id : id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1);
    };
  }

  /** The words for a stage of a fetch, with its percent when it has one. */
  public static String phase(Managed.Progress p) {
    var pct = p.percent() < 0 ? "" : " " + p.percent() + "%";
    return switch (p.phase()) {
      case LOOKING -> "Looking up the newest version…";
      case DOWNLOADING -> "Downloading" + pct;
      case VERIFYING -> "Checking the download…";
      case UNPACKING -> "Unpacking" + pct;
      case FINISHING -> "Setting up…";
    };
  }

  /** What the status bar says of {@code server}'s fetch at {@code p}. */
  public static String installing(String server, Managed.Progress p) {
    return "Installing " + server + ": " + phase(p);
  }

  /** The rows of the page, in the inventory's order. */
  public static List<Row> rows(Installs s) {
    var out = new ArrayList<Row>();
    for (var e : s.inventory().entries().entrySet()) {
      out.add(row(e.getKey(), e.getValue(), s.of(e.getKey())));
    }
    return out;
  }

  /** {@code id}'s row from what was found ({@code e}) and its fetch's state ({@code status}). */
  public static Row row(String id, ServerInventory.Entry e, Managed.Status status) {
    var managed = status.usable().or(e::managed);
    boolean usePath = e.source() != ServerConfig.Source.MANAGED && e.onPath().isPresent();
    boolean useManaged = !usePath && e.source() != ServerConfig.Source.PATH && managed.isPresent();
    var detail = new ArrayList<String>();
    if (e.builtIn()) {
      detail.add("Built in.");
    }
    String text;
    boolean ok = usePath || useManaged;
    switch (status) {
      case Managed.Fetching f -> text = phase(f.progress());
      case Managed.Failed f -> {
        text = "Could not install: " + f.reason();
        ok = false;
      }
      default -> {
        if (usePath) {
          text = "Using the one on PATH, " + e.onPath().get();
        } else if (useManaged) {
          text = "Using the managed server, version " + managed.get();
        } else if (e.source() == ServerConfig.Source.PATH) {
          text = "Not on the PATH";
        } else if (e.source() == ServerConfig.Source.MANAGED) {
          text = "Managed server not installed";
        } else {
          text = "Not installed";
        }
      }
    }
    if (status instanceof Managed.UpdateAvailable u) {
      detail.add("Update available: " + u.installed() + " to " + u.latest() + ".");
    }
    if (!usePath && e.onPath().isPresent()) {
      detail.add("Also on the PATH at " + e.onPath().get() + ".");
    }
    if (!useManaged && managed.isPresent()) {
      detail.add("Managed version " + managed.get() + " is installed.");
    }
    if (!e.about().isEmpty()) {
      detail.add(e.about());
    }
    var actions = new ArrayList<Action>();
    if (e.can() && !status.busy()) {
      if (managed.isEmpty()) {
        actions.add(Action.INSTALL);
      } else {
        if (status instanceof Managed.UpdateAvailable) {
          actions.add(Action.UPDATE);
        }
        actions.add(Action.REMOVE);
      }
    }
    Optional<String> command = Optional.empty();
    if (!e.can() && e.onPath().isEmpty()) {
      command = e.install();
      if (command.isPresent()) {
        actions.add(Action.COPY);
      }
    }
    boolean choice =
        e.can()
            && (e.source() != ServerConfig.Source.AUTO
                || e.onPath().isPresent() && managed.isPresent());
    return new Row(
        id,
        title(id),
        e.server(),
        text,
        String.join(" ", detail),
        actions,
        choice,
        e.source(),
        command,
        ok,
        status.busy());
  }
}
