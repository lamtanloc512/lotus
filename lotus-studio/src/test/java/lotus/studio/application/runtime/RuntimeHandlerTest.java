package lotus.studio.application.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Requests;
import lotus.studio.application.settings.WriteProjectSetting;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.files.Runtimes;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.runtime.Readiness;
import lotus.studio.domain.runtime.RuntimeMessage;
import lotus.studio.domain.settings.Layer;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsJson;
import lotus.studio.domain.terminal.TerminalMessage;
import net.jqwik.api.Example;

/**
 * The runtime's handler and reaction: a read is kept for the open folder only, a choice is written
 * to the project's settings and restarts the servers, a fix runs in the project's folder, and the
 * runtime is read again when the folder, its modules, a build or its {@code java.home} change.
 */
class RuntimeHandlerTest {

  private static final Path ROOT = Path.of("/p");
  private static final Runtimes READ =
      new Runtimes(
          true,
          List.of(new Runtimes.Installed(Path.of("/jdk/21"), "21.0.4")),
          Optional.of(Path.of("/jdk/21")),
          Map.of(ROOT, 21),
          Runtimes.Chosen.NONE);

  private final RuntimeHandler handler = new RuntimeHandler();
  private final RuntimesFollowFolder follow = new RuntimesFollowFolder();

  private static Studio blank() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  private static Studio opened() {
    return blank().folder(FolderRules.opened(ROOT));
  }

  private static List<Object> works(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p) {
            switch (p.work()) {
              case Requests.Ask<?> a -> out.accept(a.request());
              case Requests.Send s -> out.accept(s.message());
              default -> {}
            }
          }
        })
        .toList();
  }

  @Example
  void aReadIsKeptForTheOpenFolderOnly() {
    var kept = handler.update(opened(), new RuntimeMessage.Read(ROOT, Result.ok(READ))).state();
    assertThat(kept.folder().facts().runtimes()).isEqualTo(READ);
    var stale = handler.update(opened(), new RuntimeMessage.Read(Path.of("/q"), Result.ok(READ)));
    assertThat(stale.state()).isEqualTo(opened());
    var failed = handler.update(kept, new RuntimeMessage.Read(ROOT, Result.err("no")));
    assertThat(failed.state().folder().facts().runtimes()).isEqualTo(READ);
  }

  @Example
  void aChoiceIsWrittenToTheProjectAndRestartsTheServers() {
    var next = handler.update(opened(), new RuntimeMessage.Choose(" /jdk/21 "));
    assertThat(works(next))
        .containsExactly(new WriteProjectSetting(ROOT, Readiness.JAVA_HOME, "/jdk/21"));
    var written =
        handler.update(
            opened(), new RuntimeMessage.Chosen("/jdk/21", Result.ok(ROOT.resolve("x"))));
    assertThat(works(written)).containsExactly(new LspMessage.Restart());
    assertThat(works(handler.update(blank(), new RuntimeMessage.Choose("/jdk/21")))).isEmpty();
  }

  @Example
  void aFixRunsInItsProjectsFolder() {
    var need =
        new Readiness.Need(
            ROOT.resolve("web"),
            Readiness.Kind.DEPENDENCIES,
            "web: 3 libraries not installed",
            Optional.of("npm install"));
    assertThat(works(handler.update(opened(), new RuntimeMessage.Fix(need))))
        .containsExactly(
            new TerminalMessage.Run(
                "npm install", "npm install", Optional.of(ROOT.resolve("web"))));
  }

  @Example
  void theRuntimeIsReadAgainWhenTheFolderOrItsJavaHomeChanges() {
    var opening = follow.react(blank(), new PanelMessage.CloseMenu(), Next.of(opened()));
    assertThat(works(opening)).containsExactly(new ReadRuntimes(ROOT, java.util.Set.of(ROOT), ""));
    var quiet = follow.react(opened(), new PanelMessage.CloseMenu(), Next.of(opened()));
    assertThat(works(quiet)).isEmpty();
    var chosen =
        opened().project(Layer.project(SettingsJson.read("{\"java\": {\"home\": \"/jdk/21\"}}")));
    assertThat(Readiness.javaHome(chosen)).isEqualTo("/jdk/21");
    assertThat(works(follow.react(opened(), new PanelMessage.CloseMenu(), Next.of(chosen))))
        .containsExactly(new ReadRuntimes(ROOT, java.util.Set.of(ROOT), "/jdk/21"));
  }
}
