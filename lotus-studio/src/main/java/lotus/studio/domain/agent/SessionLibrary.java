package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What the open folder keeps of its sessions, as the Agent view's sidebar lists them (ADR 0114):
 * the files that can be read, newest first, when each session was last written, and the clock as
 * last read, which the sidebar's ages count from. Value type; every change is pure.
 *
 * @param kept the folder's readable session files, newest first, as last listed
 * @param written when each session was last written, by its id (milliseconds since 1970): as
 *     listed, then at each save of this run
 * @param now the clock as last read (milliseconds since 1970), {@code 0} before any reading
 * @param readBack how many items each session read back from disk had, by its id: what they left
 *     running ended with the app that ran them
 */
public record SessionLibrary(
    List<SessionFile> kept, Map<String, Long> written, long now, Map<String, Integer> readBack) {

  /** Nothing kept, the clock never read. */
  public static final SessionLibrary EMPTY = new SessionLibrary(List.of(), Map.of(), 0, Map.of());

  public SessionLibrary {
    kept = List.copyOf(kept);
    written = Map.copyOf(written);
    readBack = Map.copyOf(readBack);
    for (var file : kept) {
      if (!file.summary().isOk()) {
        throw new IllegalArgumentException("a kept file that cannot be read: " + file.id());
      }
    }
  }

  /**
   * With {@code files} as what the folder keeps: those that can be read, newest first; a save of
   * this run newer than the listing keeps its time.
   */
  public SessionLibrary listed(List<SessionFile> files) {
    var readable = new ArrayList<SessionFile>(files.size());
    var times = new HashMap<>(written);
    for (var file : SessionFile.newestFirst(files)) {
      if (file.summary().isOk()) {
        readable.add(file);
        times.merge(file.id(), file.saved(), Math::max);
      }
    }
    return new SessionLibrary(readable, times, now, readBack);
  }

  /**
   * With session {@code id} written at {@code at}, which is now too; a time not after 1970 changes
   * nothing.
   */
  public SessionLibrary written(String id, long at) {
    if (at <= 0) {
      return this;
    }
    var times = new HashMap<>(written);
    times.put(id, at);
    return new SessionLibrary(kept, times, Math.max(now, at), readBack);
  }

  /** With the clock read at {@code t}; the same library when it says what it said or nothing. */
  public SessionLibrary now(long t) {
    return t <= 0 || t == now ? this : new SessionLibrary(kept, written, t, readBack);
  }

  /** Without session {@code id}: its file was forgotten. */
  public SessionLibrary forgotten(String id) {
    if (!written.containsKey(id) && kept.stream().noneMatch(f -> f.id().equals(id))) {
      return this;
    }
    var files = new ArrayList<SessionFile>(kept.size());
    for (var file : kept) {
      if (!file.id().equals(id)) {
        files.add(file);
      }
    }
    var times = new HashMap<>(written);
    times.remove(id);
    return new SessionLibrary(files, times, now, readBack);
  }

  /**
   * With {@code file} among what the folder keeps, in its place newest first, as a session put away
   * stays on disk; a file of the same id is replaced, and one that cannot be read changes nothing.
   */
  public SessionLibrary keep(SessionFile file) {
    if (!file.summary().isOk()) {
      return this;
    }
    var files = new ArrayList<SessionFile>(kept.size() + 1);
    for (var f : kept) {
      if (!f.id().equals(file.id())) {
        files.add(f);
      }
    }
    files.add(file);
    var times = new HashMap<>(written);
    times.merge(file.id(), file.saved(), Math::max);
    return new SessionLibrary(SessionFile.newestFirst(files), times, now, readBack);
  }

  /** When session {@code id} was last written, if it ever was. */
  public Optional<Long> at(String id) {
    return Optional.ofNullable(written.get(Objects.requireNonNull(id, "id")));
  }

  /** With session {@code id} read back from disk holding {@code items} items. */
  public SessionLibrary readBack(String id, int items) {
    var next = new HashMap<>(readBack);
    next.put(id, items);
    return new SessionLibrary(kept, written, now, next);
  }

  /** How many items session {@code id} had when it was read back from disk; 0 for one made here. */
  public int readBack(String id) {
    return readBack.getOrDefault(id, 0);
  }
}
