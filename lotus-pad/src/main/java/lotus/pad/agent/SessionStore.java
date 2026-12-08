package lotus.pad.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.SessionCodec;
import lotus.api.Result;

/**
 * Where the agent's sessions are kept between launches: one file per session. The program never
 * calls it directly: it returns commands that do, on virtual threads, and turns the outcome into a
 * message. Engine (OOP shell): implementations are thread-safe.
 */
public interface SessionStore {

  /**
   * A stored session, as the History menu lists it: its file's name, what the file's head says or
   * why it cannot be read, and where it is on disk (to reveal it in the file manager).
   */
  record Entry(String file, Result<SessionCodec.Summary> summary, Path path) {}

  /** The file name for session {@code id} of this run of Lotuspad: no other run uses it. */
  String name(String id);

  /**
   * Writes {@code session}, working in {@code root}, to {@code file}: all of it or, if that fails,
   * none.
   */
  void save(String file, Session session, Path root) throws IOException;

  /**
   * Saves a snapshot at its logical revision so a store can reject an older write that arrives
   * late.
   */
  default void save(String file, Session session, Path root, long revision) throws IOException {
    save(file, session, root);
  }

  /** Every stored session, in no order. A file that cannot be read is listed with the reason. */
  List<Entry> list() throws IOException;

  /**
   * The session in {@code file}, or why it cannot be read (a damaged file, one from a newer
   * Lotuspad).
   */
  Result<SavedSession> load(String file) throws IOException;

  /** The time now, in milliseconds since 1970: what History's relative times count from. */
  default long now() {
    return System.currentTimeMillis();
  }

  /** Where {@code file} is on disk, when this store keeps sessions on disk. */
  default Optional<Path> where(String file) {
    return Optional.empty();
  }

  /** Removes {@code file}; nothing happens if it is not there. */
  void delete(String file) throws IOException;

  /** Keeps nothing. */
  SessionStore NONE =
      new SessionStore() {
        @Override
        public String name(String id) {
          return id;
        }

        @Override
        public void save(String file, Session session, Path root) {}

        @Override
        public List<Entry> list() {
          return List.of();
        }

        @Override
        public Result<SavedSession> load(String file) {
          return Result.err("Sessions are not kept here");
        }

        @Override
        public long now() {
          return 0; // no clock in a model that keeps nothing: relative times count from the newest
          // session
        }

        @Override
        public void delete(String file) {}
      };
}
