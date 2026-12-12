package lotus.studio.infrastructure.bots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.studio.application.bots.BotsRequest;
import lotus.studio.domain.bots.Bots;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The bots on disk: none before a list is kept, Lotuspad's list read while Studio has none of its
 * own, what is kept read back, and a broken file refused rather than read as no bots.
 */
class BotFileTest {

  @TempDir Path dir;

  private static final Bots.Bot BOT =
      new Bots.Bot(
          "reviewer",
          "Reviewer",
          "Reads a diff",
          "Be brief.\nSay path:line.",
          AgentSettings.Provider.ANTHROPIC,
          "",
          "claude-opus-5-5",
          AgentSettings.Effort.HIGH,
          Session.Mode.PLAN,
          true);

  @SuppressWarnings("unchecked")
  private static Object run(BotFile f, BotsRequest<?> r) throws IOException {
    return f.perform((BotsRequest<Object>) r);
  }

  @Test
  void whatIsKeptReadsBackAndLotuspadsListIsReadUntilThen() throws IOException {
    var mine = dir.resolve("studio/bots.txt");
    var theirs = dir.resolve("lotuspad/bots.txt");
    var file = new BotFile(mine, theirs);
    assertThat(run(file, new BotsRequest.ReadBots())).isEqualTo(List.of());
    Files.createDirectories(theirs.getParent());
    Files.writeString(theirs, Bots.encode(List.of(BOT)));
    assertThat(run(file, new BotsRequest.ReadBots())).isEqualTo(List.of(BOT));
    run(file, new BotsRequest.KeepBots(List.of(BOT.named("Critic"))));
    assertThat(run(file, new BotsRequest.ReadBots())).isEqualTo(List.of(BOT.named("Critic")));
    assertThat(Files.readString(theirs)).isEqualTo(Bots.encode(List.of(BOT)));
  }

  @Test
  void aBrokenFileIsRefused() throws IOException {
    var mine = dir.resolve("bots.txt");
    Files.writeString(mine, "not bots\n");
    assertThatThrownBy(
            () -> run(new BotFile(mine, dir.resolve("none")), new BotsRequest.ReadBots()))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("not a list of bots");
  }
}
