package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Platform;
import lotus.studio.domain.Message;

/** What the panel's menus, name field, alert and project tree do to a {@link Folder}. Pure. */
public final class PanelRules {

  private PanelRules() {}

  /**
   * Whether {@code name} can name a new file or folder, or a rename: not blank, not absolute, and
   * every part between slashes a plain name (not {@code .} or {@code ..}, no backslash or colon).
   */
  public static boolean valid(String name) {
    var n = name.strip();
    if (n.isEmpty() || n.startsWith("/") || n.contains("\\") || n.contains(":")) {
      return false;
    }
    for (var part : n.split("/", -1)) {
      if (part.isEmpty() || part.equals(".") || part.equals("..")) {
        return false;
      }
    }
    return true;
  }

  /**
   * The path the name typed in {@code n} makes: in the folder for a new file or folder, beside the
   * path for a rename; empty when the name is not {@link #valid}.
   *
   * <p>Law: a path made is inside the folder a new entry goes in, or beside the path renamed.
   */
  public static Optional<Path> made(Panel.Naming n) {
    if (!valid(n.text())) {
      return Optional.empty();
    }
    var name = n.text().strip();
    return Optional.of(
        switch (n.kind()) {
          case NEW_FILE, NEW_FOLDER -> n.target().resolve(name).normalize();
          case RENAME -> n.target().resolveSibling(name).normalize();
        });
  }

  /**
   * {@code p} after {@code from} was renamed {@code to}: a path at or under {@code from} is at the
   * same place under {@code to}; any other path is as it was.
   *
   * <p>Laws: moving there and back gives {@code p} again when {@code to} held nothing of it; paths
   * outside {@code from} never move.
   */
  public static Path moved(Path p, Path from, Path to) {
    return p.startsWith(from) ? to.resolve(from.relativize(p).toString()).normalize() : p;
  }

  /** {@code p} asking {@code alert}, in the place of any open; the menu closes. */
  public static Panel ask(Panel p, Panel.Alert alert) {
    return p.menu(Optional.empty()).alert(Optional.of(alert));
  }

  /** What answering the alert gives: the panel, and the message to send, if any. */
  public record Answer(Panel panel, Optional<Message> send) {}

  /**
   * The alert's button pressed: it closes and its action is to be sent.
   *
   * <p>Laws: confirming closes the alert and sends its action once; with no alert open it does
   * nothing.
   */
  public static Answer confirm(Panel p) {
    return p.alert().isEmpty()
        ? new Answer(p, Optional.empty())
        : new Answer(p.alert(Optional.empty()), Optional.of(p.alert().get().action()));
  }

  /** Cancel: the alert closes and nothing is sent. Law: it never sends a message. */
  public static Answer cancel(Panel p) {
    return new Answer(p.alert(Optional.empty()), Optional.empty());
  }

  /**
   * {@code f} with the package row of {@code chain} opened, every folder of it, or closed, every
   * folder of it, when its last folder was open.
   *
   * <p>Law: toggling a chain twice gives {@code f} again when its folders were all open or all
   * closed.
   */
  public static Folder toggleChain(Folder f, List<Path> chain) {
    if (chain.isEmpty()) {
      return f;
    }
    var open = new HashSet<>(f.open());
    if (open.contains(chain.getLast())) {
      chain.forEach(open::remove);
    } else {
      open.addAll(chain);
    }
    return f.open(open);
  }

  /** {@code f} with every folder and every External Libraries row folded. */
  public static Folder collapsed(Folder f) {
    return f.open(Set.of()).facts(f.facts().shut());
  }

  /** The most folders one Expand Selected unfolds. */
  public static final int EXPAND = 200;

  /**
   * {@code f} with {@code folder}, the folders between the root and it, and the folders already
   * listed under it unfolded, at most {@link #EXPAND} of these; {@code f} itself when {@code
   * folder} is not inside the root. Laws: only unfolds, never folds; twice is once.
   */
  public static Folder expanded(Folder f, Path folder) {
    if (f.root().isEmpty() || !folder.startsWith(f.root().get())) {
      return f;
    }
    var open = new HashSet<>(f.open());
    for (var p = folder; p != null && !p.equals(f.root().get()); p = p.getParent()) {
      open.add(p);
    }
    var todo = new ArrayList<Path>(List.of(folder));
    int left = EXPAND;
    while (!todo.isEmpty() && left > 0) {
      var dir = todo.removeLast();
      var listing = f.listed().getOrDefault(dir, List.of());
      for (var e : f.panel().display().shown(listing, f.root().get())) {
        if (e.folder() && left > 0) {
          open.add(e.path());
          todo.add(e.path());
          left--;
        }
      }
    }
    return open.equals(f.open()) ? f : f.open(open);
  }

  /**
   * {@code f} with {@code path}'s row picked and the folders between the root and it unfolded;
   * {@code f} itself when {@code path} is not inside the root.
   */
  public static Folder revealed(Folder f, Path path) {
    var r = revealedIn(f, path);
    if (r == f) {
      return f;
    }
    var s = r.panel().sections();
    return s.working() && s.root()
        ? r
        : r.panel(r.panel().sections(new Panel.Sections(true, true, s.others())));
  }

  private static Folder revealedIn(Folder f, Path path) {
    var jdk = jdkHolding(f, path);
    if (jdk.isPresent()) {
      var open = new HashSet<>(f.open());
      for (var p = path.getParent(); p != null; p = p.getParent()) {
        open.add(p);
        if (p.equals(jdk.get())) {
          break;
        }
      }
      var heading = new Shelf.Heading(f.root().get()).id();
      var revealed = f.open(open).selected(Optional.of(path));
      return f.facts().shelves().contains(heading)
          ? revealed
          : revealed.facts(revealed.facts().toggled(heading));
    }
    if (f.root().isEmpty() || !path.startsWith(f.root().get()) || path.equals(f.root().get())) {
      return f;
    }
    var open = new HashSet<>(f.open());
    for (var p = path.getParent(); p != null && !p.equals(f.root().get()); p = p.getParent()) {
      open.add(p);
    }
    return f.open(open).selected(Optional.of(path));
  }

  /**
   * {@code f} with the folders between the root and {@code path} unfolded, the row picked left as
   * it was; {@code f} itself when {@code path} is not inside the root or they all are unfolded.
   * Laws: only unfolds, never folds; twice is once.
   */
  public static Folder unfolded(Folder f, Path path) {
    if (f.root().isEmpty() || !path.startsWith(f.root().get()) || path.equals(f.root().get())) {
      return f;
    }
    var open = new HashSet<>(f.open());
    for (var p = path.getParent(); p != null && !p.equals(f.root().get()); p = p.getParent()) {
      open.add(p);
    }
    return open.size() == f.open().size() ? f : f.open(open);
  }

  /** The folders {@link #revealed} unfolds to show {@code path} that are not listed yet. */
  public static List<Path> unlisted(Folder f, Path path) {
    var out = new ArrayList<Path>();
    var jdk = jdkHolding(f, path);
    if (jdk.isPresent()) {
      for (var p = path.getParent(); p != null; p = p.getParent()) {
        if (!f.listed().containsKey(p)) {
          out.add(p);
        }
        if (p.equals(jdk.get())) {
          break;
        }
      }
      return out;
    }
    if (f.root().isEmpty() || !path.startsWith(f.root().get())) {
      return out;
    }
    for (var p = path.getParent(); p != null && p.startsWith(f.root().get()); p = p.getParent()) {
      if (!f.listed().containsKey(p)) {
        out.add(p);
      }
    }
    return out;
  }

  /**
   * {@code f} after a look into {@code folder} found {@code p}: what it says of the build learnt,
   * and the listings of the chains below it kept, those inside the root or a library only.
   *
   * <p>Law: peeking twice is peeking once.
   */
  public static Folder peeked(Folder f, Path folder, Peek p) {
    if (f.root().isEmpty()) {
      return f;
    }
    var root = f.root().get();
    var listed = new HashMap<>(f.listed());
    p.chains()
        .forEach((dir, entries) -> {
          if (dir.startsWith(root) || f.facts().shelved(dir)) {
            listed.put(dir, entries);
          }
        });
    return f.listed(listed).facts(f.facts().peeked(folder, p));
  }

  /** What showing a file in the file manager is called on {@code platform}. */
  public static String finder(Platform platform) {
    return platform == Platform.MAC ? "Reveal in Finder" : "Show in Folder";
  }

  /** {@code path} as the root writes it: {@code .} for the root, else relative to it. */
  public static String relative(Folder f, Path path) {
    return f.root()
        .filter(path::startsWith)
        .map(r -> r.relativize(path).toString())
        .map(r -> r.isEmpty() ? "." : r)
        .orElse(path.toString());
  }

  /**
   * The root of the JDK's sources when {@code path} lies inside them, below their root, with a
   * folder open: where {@link #revealed} shows it under External Libraries.
   */
  private static Optional<Path> jdkHolding(Folder f, Path path) {
    return f.root().isPresent()
        ? f.facts()
            .jdk()
            .found()
            .map(Jdk::zip)
            .filter(z -> z.getFileSystem() == path.getFileSystem() && path.startsWith(z))
            .filter(z -> !path.equals(z))
        : Optional.empty();
  }

  /**
   * The projects of {@code projects} besides the one the open folder {@code root} belongs to
   * ({@code owner} when git named it), in their order: what Other Projects lists.
   *
   * <p>Laws: the list keeps the projects' order and holds neither the open folder's project nor a
   * repeat; with no folder open it is every project.
   */
  public static List<Path> others(List<Path> projects, Optional<Path> owner, Optional<Path> root) {
    var mine = root.map(r -> lotus.studio.domain.agent.ProjectSessions.project(projects, owner, r));
    return projects.stream()
        .filter(p -> mine.isEmpty() || !p.equals(mine.get()))
        .filter(p -> root.isEmpty() || !p.equals(root.get()))
        .distinct()
        .toList();
  }
}
