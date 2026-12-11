package lotus.studio.infrastructure.agent;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.AtomicFile;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.SessionCodec;
import lotus.api.Result;
import lotus.studio.domain.agent.SessionFile;
import lotus.studio.infrastructure.StudioHome;

/**
 * Where the agent's sessions are kept, one file each, under Lotus Studio's folder: {@code
 * sessions/<hash>/<id>.session}, the hash of the path of the folder the session works in, so a
 * folder's sessions are its own and its folder holds nothing else. A file is {@link SessionCodec}'s
 * text, written whole beside its place and moved in, so a crash never leaves half of one, and
 * readable and writable by its owner only: a transcript holds the user's own words.
 *
 * <p>Engine (OOP shell): touches the disk; safe from any thread, writing one file at a time.
 */
@Singleton
public final class SessionStore {

  private static final String SUFFIX = ".session";

  /** How many of a file's first lines say what a list of sessions shows. */
  private static final int HEAD_LINES = 12;

  /** How much of a file's end is read for its last line, which names the counts as of the last. */
  private static final int TAIL = 8 * 1024;

  private final Path sessions;
  private final InstantSource clock;

  /** The sessions under {@code home}, written at the times {@code clock} reads. */
  @Inject
  public SessionStore(StudioHome home, InstantSource clock) {
    this.sessions = home.sessions();
    this.clock = clock;
  }

  /** The sessions under {@code home}, written at the system's time. */
  public SessionStore(StudioHome home) {
    this(home, InstantSource.system());
  }

  /**
   * The sessions kept for {@code root}, each with what the first and the last lines of its file
   * say; empty when the folder has none.
   */
  public synchronized List<SessionFile> list(Optional<Path> root) throws IOException {
    var folder = folder(root);
    if (!Files.isDirectory(folder)) {
      return List.of();
    }
    var out = new ArrayList<SessionFile>();
    try (var files = Files.list(folder)) {
      for (var file : files.toList()) {
        var name = file.getFileName().toString();
        if (name.endsWith(SUFFIX) && !name.startsWith(".")) {
          var id = name.substring(0, name.length() - SUFFIX.length());
          out.add(new SessionFile(id, summary(file)));
        }
      }
    }
    return out;
  }

  /**
   * Session {@code id}'s file for {@code root}, read.
   *
   * @throws IOException when it is not there or cannot be read, naming why
   */
  public synchronized SavedSession load(Optional<Path> root, String id) throws IOException {
    var file = file(root, id);
    if (!Files.isRegularFile(file)) {
      throw new IOException("session " + id + " is not kept here");
    }
    var text = Files.readString(file, StandardCharsets.UTF_8);
    return switch (SessionCodec.decode(text)) {
      case Result.Ok<SavedSession>(var saved) -> saved;
      case Result.Err<SavedSession>(var why) -> throw new IOException(why);
    };
  }

  /**
   * Writes session {@code session} for {@code root}: all of it or, when the disk fails, none of it.
   * Answers when its file says it was written (milliseconds since 1970).
   */
  public synchronized long save(Optional<Path> root, String id, Session session)
      throws IOException {
    var file = file(root, id);
    long at = now();
    AtomicFile.privateFolders(file.getParent());
    AtomicFile.writePrivateString(
        file, SessionCodec.encode(new SavedSession(session, rootText(root), at)));
    return at;
  }

  /** Forgets session {@code id}'s file for {@code root}; nothing happens when it is not there. */
  public synchronized void forget(Optional<Path> root, String id) throws IOException {
    Files.deleteIfExists(file(root, id));
  }

  /** When a session written now says it was saved, in milliseconds since 1970. */
  long now() {
    return clock.millis();
  }

  /**
   * The file of the session the engine keeps under {@code name}, the folder it works in and its id
   * joined by {@code /} ({@code SettingsAgent.key}), for the hooks' {@code transcript_path}; empty
   * when no such file is kept yet or the name is not one.
   */
  public Optional<Path> transcript(String name) {
    int slash = name.lastIndexOf('/');
    if (slash <= 0) {
      return Optional.empty();
    }
    try {
      var file = file(Optional.of(Path.of(name.substring(0, slash))), name.substring(slash + 1));
      return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /** The file session {@code id} is kept in, for a session working in {@code root}. */
  Path file(Optional<Path> root, String id) {
    if (id.isEmpty() || id.contains("/") || id.contains("\\") || id.startsWith(".")) {
      throw new IllegalArgumentException("not a session's id: " + id);
    }
    return folder(root).resolve(id + SUFFIX);
  }

  /** The folder the sessions of {@code root} are kept in. */
  private Path folder(Optional<Path> root) {
    var key = root.map(r -> r.toAbsolutePath().normalize().toString()).orElse("");
    try {
      var hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
      var out = new StringBuilder();
      for (int i = 0; i < 12; i++) {
        out.append(Character.forDigit((hash[i] >> 4) & 0xf, 16))
            .append(Character.forDigit(hash[i] & 0xf, 16));
      }
      return sessions.resolve(out.toString());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The folder the session works in, as its file records it. */
  private static String rootText(Optional<Path> root) {
    return root.map(r -> r.toAbsolutePath().normalize().toString()).orElse("");
  }

  /** What a session's file says of it: its first lines, and its last line for what it ends with. */
  private static Result<SessionCodec.Summary> summary(Path file) {
    try (var lines = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
      var head = new StringBuilder();
      String line;
      for (int i = 0; i < HEAD_LINES && (line = lines.readLine()) != null; i++) {
        head.append(line).append('\n');
      }
      return SessionCodec.summary(head.toString(), lastLine(file));
    } catch (IOException | RuntimeException e) {
      return Result.err("Cannot read " + file.getFileName() + ": " + e.getMessage());
    }
  }

  /** The file's last complete line, without its line break; empty when its end holds none. */
  private static String lastLine(Path file) throws IOException {
    try (var channel = FileChannel.open(file, StandardOpenOption.READ)) {
      long size = channel.size();
      int n = (int) Math.min(size, TAIL);
      var buffer = ByteBuffer.allocate(n);
      channel.read(buffer, size - n);
      var bytes = buffer.array();
      int end = n;
      if (end == 0 || bytes[end - 1] != '\n') {
        return "";
      }
      end--;
      int start = end;
      while (start > 0 && bytes[start - 1] != '\n') {
        start--;
      }
      if (start == 0 && n < size) {
        return "";
      }
      return new String(bytes, start, end - start, StandardCharsets.UTF_8);
    }
  }
}
