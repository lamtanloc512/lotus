package lotus.studio.domain.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The sessions under a project in the Agent view's sidebar (ADR 0114): those open in this run and
 * those the folder keeps on disk and are not open, newest first, each with its title and when it
 * was last written. A project shows its latest {@link #SHOWN}, and up to {@link #MORE} when the
 * user asks. Pure functions.
 *
 * <p>Laws ({@code ProjectSessionsLawsTest}): every open session is listed once and every kept file
 * not open once, nothing else; newest first, an open session never written before any written one;
 * the latest {@code n} are the first {@code n} of all of them, and how many there are does not
 * depend on {@code n}; a project shows at most what it has, {@link #SHOWN} or {@link #MORE}; the
 * folder's sessions go under the project it belongs to, never under one that does not hold it.
 */
public final class ProjectSessions {

  private ProjectSessions() {}

  /** How many sessions a project shows until the user asks for more. */
  public static final int SHOWN = 8;

  /** The most sessions a project shows. */
  public static final int MORE = 40;

  /**
   * One session of a project.
   *
   * @param id the session's id, which names its file
   * @param title its title
   * @param at when it was last written (milliseconds since 1970); {@link Long#MAX_VALUE} for one of
   *     this run not written yet, which is the newest
   * @param live whether it is open in this run; one that is not is kept on disk only
   */
  public record Entry(String id, String title, long at, boolean live) {
    public Entry {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(title, "title");
    }
  }

  /**
   * The latest sessions of a project and how many it has in all.
   *
   * @param entries the latest, newest first
   * @param total how many sessions the project has
   */
  public record Page(List<Entry> entries, int total) {
    public Page {
      entries = List.copyOf(entries);
    }
  }

  /**
   * The latest {@code limit} sessions of {@code a}'s folder, newest first: those open, each at the
   * time it was last written (the newest when it never was), with those its library keeps and are
   * not open.
   */
  public static Page latest(Agent a, int limit) {
    var lib = a.library();
    var live = new ArrayList<Entry>(a.sessions().size());
    var open = new HashSet<String>();
    for (var s : a.sessions()) {
      open.add(s.id());
      live.add(new Entry(s.id(), s.title(), lib.at(s.id()).orElse(Long.MAX_VALUE), true));
    }
    live.sort(Comparator.comparingLong(Entry::at).reversed());
    var earlier = new ArrayList<Entry>();
    for (var file : lib.kept()) {
      if (!open.contains(file.id())) {
        earlier.add(new Entry(file.id(), title(file), file.saved(), false));
      }
    }
    var out = new ArrayList<Entry>(Math.min(limit, live.size() + earlier.size()));
    int i = 0;
    int j = 0;
    while (out.size() < limit && (i < live.size() || j < earlier.size())) {
      if (j >= earlier.size() || i < live.size() && live.get(i).at() >= earlier.get(j).at()) {
        out.add(live.get(i++));
      } else {
        out.add(earlier.get(j++));
      }
    }
    return new Page(out, live.size() + earlier.size());
  }

  private static String title(SessionFile file) {
    return file.summary().fold(s -> s.title(), why -> file.id());
  }

  /** How many of {@code all} sessions a project shows, {@code more} when the user asked. */
  public static int shown(int all, boolean more) {
    return Math.max(0, Math.min(all, more ? MORE : SHOWN));
  }

  /**
   * The project of {@code projects} the sessions of the folder {@code root} are listed under: its
   * {@code owner} when git said which it is, else the innermost project that holds it, else the
   * folder itself.
   */
  public static Path project(List<Path> projects, Optional<Path> owner, Path root) {
    if (owner.isPresent()) {
      return owner.get();
    }
    Path best = null;
    for (var p : projects) {
      if (root.startsWith(p) && (best == null || p.getNameCount() > best.getNameCount())) {
        best = p;
      }
    }
    return best == null ? root : best;
  }
}
