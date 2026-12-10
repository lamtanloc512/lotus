package lotus.studio.application.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.settings.Layer;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsMessage;
import net.jqwik.api.Example;

/**
 * A project's settings: read over the user's when its folder opens and again when its file changes,
 * dropped when another folder opens, and its file made and opened by the Project button.
 */
class ProjectSettingsHandlerTest {

  private final SettingsHandler handler = new SettingsHandler();
  private final ProjectFollowsFolder follows = new ProjectFollowsFolder();
  private final PanelFollowsSettings panel = new PanelFollowsSettings();
  private final Path root = Path.of("/p");
  private final Studio start = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  private final Studio opened = start.folder(FolderRules.opened(root));

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  @Example
  void aProjectsFileSetsTheSettingsItKeepsOverTheUsers() {
    var read =
        handler.update(
            opened,
            new SettingsMessage.ProjectRead(
                Optional.of(root),
                "{\"project_panel.compact_packages\": false, \"autosave\": \"after_delay\"}",
                false));
    var s = read.state();
    assertThat(s.settings()).isEqualTo(Settings.DEFAULT);
    assertThat(s.inUse().compactPackages()).isFalse();
    assertThat(s.inUse().saving().autosave()).isFalse();
    assertThat(asked(read)).isEmpty();
    assertThat(s.notice()).isEmpty();
    var shown = panel.react(opened, new SettingsMessage.Close(), Next.of(s)).state();
    assertThat(shown.folder().panel().compact()).isFalse();
  }

  @Example
  void aChangedFileSaysSoAndAFileOfAnotherFolderChangesNothing() {
    var edited =
        handler
            .update(
                opened,
                new SettingsMessage.ProjectRead(
                    Optional.of(root), "{\"confirm_quit\": true}", true))
            .state();
    assertThat(edited.inUse().closing().confirmQuit()).isTrue();
    assertThat(edited.notice()).isEqualTo("This project's settings are in use");
    var other =
        handler.update(
            opened,
            new SettingsMessage.ProjectRead(
                Optional.of(Path.of("/q")), "{\"confirm_quit\": true}", false));
    assertThat(other.state()).isEqualTo(opened);
  }

  @Example
  void anotherFolderDropsTheProjectsSettingsAndFollowsItsOwn() {
    var layered = opened.project(new Layer(Map.of("confirm_quit", "true")));
    var q = Optional.of(Path.of("/q"));
    var moved = layered.folder(FolderRules.opened(q.get()));
    var next = follows.react(layered, new FilesMessage.Choose(), Next.of(moved));
    assertThat(next.state().project()).isEqualTo(Layer.EMPTY);
    assertThat(asked(next)).containsExactly(new FollowProject(q));
    var same = Next.<Studio, Message>of(layered);
    assertThat(follows.react(layered, new FilesMessage.Choose(), same)).isSameAs(same);
  }

  @Example
  void theProjectButtonOpensTheFoldersFileOrSaysToOpenAFolder() {
    var asked = handler.update(opened, new SettingsMessage.EditProject());
    assertThat(asked(asked)).containsExactly(new OpenProjectSettings(root));
    var none = handler.update(start, new SettingsMessage.EditProject());
    assertThat(asked(none)).isEmpty();
    assertThat(none.state().notice()).startsWith("Open a folder first");
  }
}
