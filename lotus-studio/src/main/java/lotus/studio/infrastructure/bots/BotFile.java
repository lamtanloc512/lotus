package lotus.studio.infrastructure.bots;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import lotus.api.Result;
import lotus.studio.application.Performer;
import lotus.studio.application.bots.BotsRequest;
import lotus.studio.domain.bots.Bots;
import lotus.studio.infrastructure.StudioHome;

/**
 * Performs every {@link BotsRequest}: the bots kept in {@code ~/.lotus-studio/bots.txt} ({@link
 * Bots#encode}), read whole and written to a new file moved over the old one. With no list of its
 * own yet, the one Lotuspad kept in {@code ~/.lotuspad/bots.txt} is read instead, once, as the two
 * share a format.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class BotFile implements Performer<BotsRequest<Object>> {

  private final Path file;
  private final Path lotuspad;

  @Inject
  public BotFile(StudioHome home) {
    this(
        home.root().resolve("bots.txt"),
        Path.of(System.getProperty("user.home"), ".lotuspad", "bots.txt"));
  }

  /** Keeps the list in {@code file}, reading {@code lotuspad} while {@code file} is missing. */
  public BotFile(Path file, Path lotuspad) {
    this.file = file;
    this.lotuspad = lotuspad;
  }

  @Override
  @SuppressWarnings("unchecked")
  public Class<BotsRequest<Object>> performs() {
    return (Class<BotsRequest<Object>>) (Class<?>) BotsRequest.class;
  }

  @Override
  public Object perform(BotsRequest<Object> request) throws IOException {
    BotsRequest<?> asked = request;
    return switch (asked) {
      case BotsRequest.ReadBots() -> read();
      case BotsRequest.KeepBots(var bots) -> {
        keep(bots);
        yield true;
      }
    };
  }

  private List<Bots.Bot> read() throws IOException {
    var from = Files.exists(file) ? file : lotuspad;
    if (!Files.exists(from)) {
      return List.of();
    }
    return switch (Bots.decode(Files.readString(from, StandardCharsets.UTF_8))) {
      case Result.Ok<List<Bots.Bot>>(var bots) -> bots;
      case Result.Err<List<Bots.Bot>>(var why) -> throw new IOException(from + ": " + why);
    };
  }

  private void keep(List<Bots.Bot> bots) throws IOException {
    Files.createDirectories(file.getParent());
    var part = file.resolveSibling(file.getFileName() + ".part");
    Files.writeString(part, Bots.encode(bots), StandardCharsets.UTF_8);
    Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }
}
