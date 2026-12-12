package lotus.studio.application.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Change;
import lotus.api.Cmd;
import lotus.api.Delta;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.Viewport;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.workspace.Found;
import lotus.studio.domain.workspace.Unsaved;
import lotus.studio.domain.workspace.WorkspaceMessage;
import lotus.studio.domain.workspace.WorkspaceRules;
import net.jqwik.api.Example;

/**
 * Leaving and finding the window: quitting keeps the unsaved files and the window before it closes,
 * or asks first when they would be lost; a failure to keep them stops the quit; a folder opened
 * loads what was kept for it; typing that rests autosaves and remembers.
 */
class WorkspaceHandlerTest {

  private final WorkspaceHandler handler = new WorkspaceHandler();
  private final WorkspaceFollowsFolder folder = new WorkspaceFollowsFolder();
  private final WorkbenchFollowsEditor editor = new WorkbenchFollowsEditor();

  private static final Path ROOT = Path.of("/p");
  private static final Path FILE = Path.of("/p/a.txt");

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  private static Studio opened(Settings settings) {
    var s = Studio.initial(settings, false, Platform.MAC).folder(FolderRules.opened(ROOT));
    var e = EditorRules.opened(s.editors(), FILE, new Contents.Text(Rope.of("ab"), "\n", "UTF-8"));
    return s.editors(e);
  }

  private static Studio edited(Settings settings) {
    var s = opened(settings);
    return s.editors(EditorRules.edited(s.editors(), FILE, Rope.of("abc")));
  }

  @Example
  void quittingKeepsTheUnsavedFilesAndTheWindowThenCloses() {
    var s = edited(Settings.DEFAULT);
    var quit = handler.update(s, new WorkspaceMessage.Quit());
    var keep = (KeepWorkspace) asked(quit).getFirst();
    assertThat(keep.root()).contains(ROOT);
    assertThat(keep.unsaved()).extracting(Unsaved.Kept::file).containsExactly(FILE);
    assertThat(keep.snapshot().orElseThrow().tabs()).hasSize(1);
    var left = handler.update(quit.state(), new WorkspaceMessage.Left(Result.ok(true)));
    assertThat(asked(left)).containsExactly(new CloseWindow());
  }

  @Example
  void aFailureToKeepThemStopsTheQuitAndTheNextQuitGoesWithoutThem() {
    var s = edited(Settings.DEFAULT);
    var failed = handler.update(s, new WorkspaceMessage.Left(Result.err("disk full")));
    assertThat(asked(failed)).isEmpty();
    assertThat(failed.state().notice()).contains("disk full");
    var again = handler.update(failed.state(), new WorkspaceMessage.Quit());
    assertThat(((KeepWorkspace) asked(again).getFirst()).unsaved()).isEmpty();
  }

  @Example
  void withoutKeepingThemTheFirstQuitAsksAndAnEditTakesItBack() {
    var settings = Settings.DEFAULT.saving(Settings.DEFAULT.saving().hotExit(false));
    var s = edited(settings);
    var first = handler.update(s, new WorkspaceMessage.Quit());
    assertThat(asked(first)).isEmpty();
    assertThat(first.state().workbench().quitArmed()).isTrue();
    assertThat(first.state().notice()).contains("unsaved");

    var change = Change.of(Rope.of("abc"), Delta.replace(3, 3, 3, Rope.of("d")));
    var typed =
        editor.react(first.state(), new EditorMessage.Edit(FILE, change), Next.of(first.state()));
    assertThat(typed.state().workbench().quitArmed()).isFalse();

    var second = handler.update(first.state(), new WorkspaceMessage.Quit());
    var keep = (KeepWorkspace) asked(second).getFirst();
    assertThat(keep.unsaved()).isEmpty();
  }

  @Example
  void confirmBeforeQuittingAsksOnceWhenNothingIsUnsaved() {
    var settings = Settings.DEFAULT.closing(Settings.DEFAULT.closing().confirmQuit(true));
    var first = handler.update(opened(settings), new WorkspaceMessage.Quit());
    assertThat(asked(first)).isEmpty();
    assertThat(first.state().notice()).isEqualTo("⌘Q again to quit");
    var second = handler.update(first.state(), new WorkspaceMessage.Quit());
    assertThat(asked(second).getFirst()).isInstanceOf(KeepWorkspace.class);
    assertThat(asked(handler.update(opened(Settings.DEFAULT), new WorkspaceMessage.Quit())))
        .first()
        .isInstanceOf(KeepWorkspace.class);
  }

  @Example
  void withoutRestoringTheWindowIsNotKept() {
    var settings = Settings.DEFAULT.saving(Settings.DEFAULT.saving().restore(false));
    var keep =
        (KeepWorkspace)
            asked(handler.update(opened(settings), new WorkspaceMessage.Quit())).getFirst();
    assertThat(keep.snapshot()).isEmpty();
  }

  /** Without Restore on startup, a folder opened brings none of its sessions back either. */
  @Example
  void withoutRestoringTheWindowTheSessionsDoNotComeBack() {
    var settings = Settings.DEFAULT.saving(Settings.DEFAULT.saving().restore(false));
    var s = opened(settings);
    var loaded =
        handler.update(s, new WorkspaceMessage.Loaded(Optional.of(ROOT), Result.ok(Found.NOTHING)));
    assertThat(sent(loaded)).isEmpty();
    assertThat(asked(loaded)).isEmpty();
    assertThat(
            sent(
                handler.update(
                    opened(Settings.DEFAULT),
                    new WorkspaceMessage.Loaded(Optional.of(ROOT), Result.ok(Found.NOTHING)))))
        .containsExactly(
            new AgentMessage.Restore(Optional.of(ROOT), List.of(), -1, Map.of()),
            new SidebarMessage.Pins(List.of()),
            new BotsMessage.Overrides(Map.of()),
            new BotsMessage.Spawns(Map.of(), Map.of()));
  }

  @Example
  void aFolderOpenedLoadsWhatWasKeptAndTheOneLeftIsKept() {
    var before = opened(Settings.DEFAULT);
    var other = Path.of("/q");
    var after = before.folder(FolderRules.opened(other));
    var next = folder.react(before, new FilesMessage.Open(other), Next.of(after));
    assertThat(sent(next)).containsExactly(new WorkspaceMessage.Load(Optional.of(other)));
    var keep = (KeepWorkspace) asked(next).getFirst();
    assertThat(keep.root()).contains(ROOT);
    assertThat(keep.unsaved()).isEmpty();

    var load = handler.update(after, new WorkspaceMessage.Load(Optional.of(other)));
    assertThat(asked(load)).containsExactly(new LoadWorkspace(Optional.of(other), true));
  }

  @Example
  void whatWasKeptOpensAgainAndTheUnsavedFilesAreForgotten() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(ROOT));
    var kept = new Unsaved.Kept(FILE, Rope.of("mine"), "\n", 2, "UTF-8");
    var found =
        new Found(
            Optional.empty(),
            Map.of(),
            List.of(
                new Unsaved.KeptOnDisk(
                    kept, Optional.of(new Contents.Text(Rope.of("disk"), "\n", "UTF-8")))));
    var loaded =
        handler.update(s, new WorkspaceMessage.Loaded(Optional.of(ROOT), Result.ok(found)));
    assertThat(loaded.state().editors().current().orElseThrow().dirty()).isTrue();
    assertThat(asked(loaded)).containsExactly(new ForgetUnsaved(Optional.of(ROOT)));
    assertThat(
            handler
                .update(
                    s, new WorkspaceMessage.Loaded(Optional.of(Path.of("/q")), Result.ok(found)))
                .state())
        .isEqualTo(s);
  }

  @Example
  void typingThatRestsAutosavesAndRemembers() {
    var settings = Settings.DEFAULT.saving(Settings.DEFAULT.saving().autosave(true));
    var s = edited(settings);
    var rested = handler.update(s, new WorkspaceMessage.Rested(FILE, Rope.of("abc")));
    assertThat(sent(rested)).containsExactly(new EditorMessage.Autosave(FILE, Rope.of("abc")));
    assertThat(asked(rested)).singleElement().isInstanceOf(RememberWorkspace.class);

    var change = Change.of(Rope.of("ab"), Delta.replace(2, 2, 2, Rope.of("c")));
    var typed = editor.react(s, new EditorMessage.Edit(FILE, change), Next.of(s));
    assertThat(typed.cmd().leaves()).singleElement().isInstanceOf(Cmd.After.class);
  }

  @Example
  void anEditorsViewIsKeptForTheSnapshot() {
    var s = opened(Settings.DEFAULT);
    var view = new Viewport(40, List.of(3));
    var seen = handler.update(s, new WorkspaceMessage.Viewed(FILE, view)).state();
    assertThat(WorkspaceRules.snapshot(seen).tabs().getFirst().view()).isEqualTo(view);
  }
}
