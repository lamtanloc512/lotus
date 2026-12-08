package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.scope.AgentSettings;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;

/**
 * Pictures of the Version Control, AI and Agent pages of Settings (the Agent page again with a
 * keyed search engine, and the Safety group with a folder added), and of a turn with its edits and
 * commands open, its time under it and a tall composer, written only when {@code
 * -Dlotus.shots=<dir>} is given.
 */
class GitAiShotsTest {

  @Example
  void pictures() throws IOException {
    var dir = System.getProperty("lotus.shots");
    Assume.that(dir != null);
    var out = Path.of(dir);
    Files.createDirectories(out);
    var theme = Theme.light();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var root = Files.createTempDirectory("gitai-shots").toRealPath();
      var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
      var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, ModelMenuTest.multi());
      var app =
          Headless.start(
                  Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                  Size.of(1280, 1000),
                  text,
                  Platform.MAC,
                  true)
              .settle();
      for (var section :
          new Settings.Section[] {
            Settings.Section.GIT, Settings.Section.MODEL, Settings.Section.AGENT
          }) {
        app.send(new Settings.Show(section)).settle();
        var name = "settings-" + section.name().toLowerCase(Locale.ROOT) + ".png";
        Files.write(out.resolve(name), Snapshot.png(app.overlay(), text, options));
      }
      app.send(new Settings.SetSearch(AgentSettings.Search.BRAVE)).settle();
      Files.write(
          out.resolve("settings-agent-brave.png"), Snapshot.png(app.overlay(), text, options));
      app.send(new Settings.Set(GitAiSettings.SANDBOX_FOLDERS, "~/.local/bin, /opt/work")).settle();
      for (var query : new String[] {"predict", "conversation", "fetch", "sandbox"}) {
        app.send(new Settings.Search(query)).settle();
        Files.write(
            out.resolve("search-" + query + ".png"), Snapshot.png(app.overlay(), text, options));
      }

      var turn =
          StepsFixtures.start(theme, text, Size.of(1100, 1250), root, "make the README better", 0);
      for (var key :
          new String[] {
            GitAiSettings.EXPAND_EDITS, GitAiSettings.EXPAND_COMMANDS, GitAiSettings.TURN_STATS
          }) {
        turn.send(new Settings.Set(key, "true"));
      }
      turn.send(new Settings.Set(GitAiSettings.MIN_LINES, "4")).settle();
      StepsFixtures.run(turn, "c1", "ls", "README.md\nLICENSE.txt");
      StepsFixtures.edit(turn, "c2", "README.md", "# lotus-ui", "# Lotus");
      StepsFixtures.emit(
          turn,
          new AgentEvent.Text("b", "The README now opens with what Lotus is."),
          new AgentEvent.Finished("", false));
      turn.advance(Harness.SECOND).settle().idle();
      Files.write(out.resolve("chat-settings.png"), Snapshot.png(turn.overlay(), text, options));
    }
  }
}
