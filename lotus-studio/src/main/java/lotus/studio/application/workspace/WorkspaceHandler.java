package lotus.studio.application.workspace;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.commands.Keymap;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.workspace.Found;
import lotus.studio.domain.workspace.Snapshot;
import lotus.studio.domain.workspace.WorkspaceMessage;
import lotus.studio.domain.workspace.WorkspaceRules;

/**
 * Leaving the window and finding it again. Quitting keeps the window ({@link Snapshot}, when
 * Restore on startup is on) and, when Keep unsaved files on quit is on, the files with unsaved
 * edits, then closes the window; only once both are on disk. With unsaved files not kept, the first
 * quit says so and the second quits without them; when keeping them fails, nothing quits and the
 * second quit goes without them. With Confirm before quitting on and nothing unsaved, the first
 * quit only asks to be pressed again. A folder opened brings back what was kept for it. Typing that
 * rests autosaves the file when Auto save is on, and has the unsaved files remembered in case the
 * app ends without quitting.
 */
@Singleton
public final class WorkspaceHandler implements Handler<WorkspaceMessage> {

  @Override
  public Class<WorkspaceMessage> owns() {
    return WorkspaceMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        KeepWorkspace.class,
        LoadWorkspace.class,
        ForgetUnsaved.class,
        RememberWorkspace.class,
        CloseWindow.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, WorkspaceMessage msg) {
    var w = s.workbench();
    return switch (msg) {
      case WorkspaceMessage.Quit() -> {
        var unsaved = WorkspaceRules.unsaved(s);
        if (!w.quitArmed() && s.inUse().closing().confirmQuit() && unsaved.isEmpty()) {
          yield Next.of(
              s.workbench(w.quitArmed(true))
                  .notice(
                      Keymap.Keys.parse("mod-q").label(s.commands().platform())
                          + " again to quit"));
        }
        boolean keep = s.settings().saving().hotExit() && !w.quitArmed();
        if (!unsaved.isEmpty() && !keep && !w.quitArmed()) {
          int n = unsaved.size();
          yield Next.of(
              s.workbench(w.quitArmed(true))
                  .notice(
                      (n == 1 ? "1 file has" : n + " files have")
                          + " unsaved changes: save them, or quit again to quit without them"));
        }
        yield Next.of(
            s.notice(keep && !unsaved.isEmpty() ? "Keeping the unsaved files…" : ""),
            Requests.ask(
                new KeepWorkspace(s.folder().root(), snapshot(s), keep ? unsaved : List.of()),
                WorkspaceMessage.Left::new));
      }
      case WorkspaceMessage.Left(var written) ->
          written.fold(
              ok -> close(s),
              err ->
                  !w.quitArmed()
                          && s.settings().saving().hotExit()
                          && !WorkspaceRules.unsaved(s).isEmpty()
                      ? Next.of(
                          s.workbench(w.quitArmed(true))
                              .notice(
                                  "Could not keep the unsaved files: "
                                      + err
                                      + ". Quit again to quit without them."))
                      : close(s));
      case WorkspaceMessage.Closed(var done) -> Next.of(s);
      case WorkspaceMessage.Load(var root) ->
          Next.of(
              s,
              Requests.ask(
                  new LoadWorkspace(root, s.settings().saving().restore()),
                  r -> new WorkspaceMessage.Loaded(root, r)));
      case WorkspaceMessage.Loaded(var root, var found) -> {
        if (!root.equals(s.folder().root())) {
          yield Next.of(s);
        }
        yield found.fold(
            f -> {
              var state = s;
              var then = sessions(s, root, f);
              if (f.empty()) {
                if (s.terminals().tabs().isEmpty()
                    && s.inUse().options().bool("terminal.starts_open")) {
                  then = then.combine(Requests.send(new TerminalMessage.NewShell()));
                }
                return Next.of(state, then);
              }
              var restored = WorkspaceRules.restored(s, f);
              for (var m : restored.then()) {
                then = then.combine(Requests.send(m));
              }
              state = restored.state();
              int n = f.unsaved().size();
              if (n > 0) {
                state =
                    state.notice(
                        n == 1
                            ? "1 unsaved file is open again"
                            : n + " unsaved files are open again");
                then =
                    then.combine(
                        Requests.ask(new ForgetUnsaved(root), WorkspaceMessage.Forgotten::new));
              }
              return Next.of(state, then);
            },
            err -> Next.of(s.notice("Could not open the window as it was left: " + err)));
      }
      case WorkspaceMessage.Forgotten(var done) ->
          Next.of(
              done.fold(ok -> s, err -> s.notice("Could not forget the unsaved files: " + err)));
      case WorkspaceMessage.Stored(var done) ->
          Next.of(done.fold(ok -> s, err -> s.notice("Could not keep the window: " + err)));
      case WorkspaceMessage.Remembered(var done) -> Next.of(s);
      case WorkspaceMessage.Viewed(var file, var view) ->
          Next.of(s.workbench(w.viewed(file, view)));
      case WorkspaceMessage.Rested(var file, var text) -> {
        Cmd<Message> cmd = Cmd.none();
        if (s.settings().saving().autosave()) {
          cmd = cmd.combine(Requests.send(new EditorMessage.Autosave(file, text)));
        }
        yield Next.of(s, cmd.combine(remember(s)));
      }
    };
  }

  /**
   * The unsaved files and the window of {@code s} held to be written if the app ends without
   * quitting, when Keep unsaved files on quit is on; nothing otherwise.
   */
  public static Cmd<Message> remember(Studio s) {
    return s.settings().saving().hotExit()
        ? Requests.ask(
            new RememberWorkspace(s.folder().root(), snapshot(s), WorkspaceRules.unsaved(s)),
            WorkspaceMessage.Remembered::new)
        : Cmd.none();
  }

  /** The window of {@code s} to keep: its snapshot when Restore on startup is on. */
  public static Optional<Snapshot> snapshot(Studio s) {
    return s.settings().saving().restore()
        ? Optional.of(WorkspaceRules.snapshot(s))
        : Optional.empty();
  }

  /**
   * The message that has the agent bring back the sessions {@code found} kept for {@code root}: the
   * panel's tabs, the one shown and what is typed in each, from their own files. Nothing when
   * Restore on startup is off, which brings no window back.
   */
  private static Cmd<Message> sessions(Studio s, Optional<Path> root, Found found) {
    if (!s.settings().saving().restore()) {
      return Cmd.none();
    }
    var kept = found.snapshot();
    return Requests.send(
            new AgentMessage.Restore(
                root,
                kept.map(Snapshot::sessions).orElse(List.of()),
                kept.map(Snapshot::session).orElse(-1),
                kept.map(Snapshot::drafts).orElse(Map.of())))
        .combine(Requests.send(new SidebarMessage.Pins(kept.map(Snapshot::pins).orElse(List.of()))))
        .combine(
            Requests.send(new BotsMessage.Overrides(kept.map(Snapshot::bots).orElse(Map.of()))))
        .combine(
            Requests.send(
                new BotsMessage.Spawns(
                    kept.map(Snapshot::spawned).orElse(Map.of()),
                    kept.map(Snapshot::trees).orElse(Map.of()))));
  }

  private static Next<Studio, Message> close(Studio s) {
    return Next.of(s, Requests.ask(new CloseWindow(), WorkspaceMessage.Closed::new));
  }
}
