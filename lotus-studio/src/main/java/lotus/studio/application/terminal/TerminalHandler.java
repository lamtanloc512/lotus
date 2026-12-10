package lotus.studio.application.terminal;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.core.vt.Mode;
import lotus.core.vt.TermKeys;
import lotus.core.vt.Terminal;
import lotus.process.Exit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.files.CopyText;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.terminal.TermSize;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.terminal.TerminalRules;

/**
 * The terminal panel: its tabs, its height and each tab's screen ({@link TerminalRules}), and the
 * I/O it asks: a program run on a pseudo-terminal per tab, input written one batch at a time (what
 * comes meanwhile gathers into the next), a new size told once the grid rests, a program stopped
 * when its tab closes. A tab's output never passes through here as bytes: the program's screen
 * arrives parsed, as {@link TerminalMessage.Shown}.
 */
@Singleton
public final class TerminalHandler implements Handler<TerminalMessage> {

  @Override
  public Class<TerminalMessage> owns() {
    return TerminalMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        RunTerminal.class,
        WriteTerminal.class,
        ResizeTerminal.class,
        StopTerminal.class,
        ClearTerminal.class,
        CopyText.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, TerminalMessage msg) {
    var p = s.terminals();
    return switch (msg) {
      case TerminalMessage.Toggle() ->
          p.open()
              ? Next.of(s.terminals(p.open(false)))
              : p.tabs().isEmpty()
                  ? start(s, "Terminal", Optional.empty())
                  : Next.of(s.terminals(TerminalRules.picked(p, p.active())));
      case TerminalMessage.NewShell() -> start(s, "Terminal", Optional.empty());
      case TerminalMessage.Restore(var folders, var shown, var open) -> {
        if (!p.tabs().isEmpty() || folders.isEmpty()) {
          yield Next.of(s);
        }
        var next = s;
        Cmd<Message> cmd = Cmd.none();
        int first = p.nextId();
        for (var folder : folders) {
          var started = start(next, "Terminal", Optional.empty(), folder);
          next = started.state();
          cmd = cmd.combine(started.cmd());
        }
        var t = next.terminals();
        var picked = TerminalRules.picked(t, first + Math.clamp(shown, 0, folders.size() - 1));
        yield Next.of(next.terminals(picked.open(open)), cmd);
      }
      case TerminalMessage.Run(var title, var line) -> start(s, title, Optional.of(line));
      case TerminalMessage.Pick(var id) -> Next.of(s.terminals(TerminalRules.picked(p, id)));
      case TerminalMessage.Close(var id) ->
          p.tab(id)
              .map(t ->
                  Next.of(
                      s.terminals(TerminalRules.without(p, id)),
                      t.running() ? stop(id) : Cmd.<Message>none()))
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Stop(var id) ->
          p.tab(id)
              .filter(TermTab::running)
              .map(t -> Next.of(s, stop(id)))
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Clear(var id) ->
          p.tab(id)
              .map(t -> {
                var cleared =
                    t.term(
                            new Terminal(
                                t.term().parser(), t.term().screen().cleared(), "", List.of()))
                        .scrolled(0, 0);
                var next = s.terminals(p.with(cleared));
                return t.running()
                    ? Next.of(next, Requests.ask(new ClearTerminal(id), TerminalMessage.Done::new))
                    : Next.<Studio, Message>of(next);
              })
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Started(var id, var program) ->
          p.tab(id)
              .map(t -> {
                var named = t.shell() ? t.title(TerminalRules.name(program)) : t;
                return Next.of(s.terminals(p.with(named)), resize(id, t.asked()));
              })
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Shown(var id, var term, var replies) ->
          p.tab(id)
              .map(t -> {
                boolean seen = p.open() && p.active() == id;
                var shown = s.terminals(p.with(TerminalRules.shown(t, term, seen)));
                var next =
                    replies.isEmpty()
                        ? Next.<Studio, Message>of(shown)
                        : send(shown, id, replies, false);
                if (s.inUse().options().bool("terminal.osc52_clipboard")
                    && term.screen().clipboardWrites() > t.term().screen().clipboardWrites()) {
                  return Next.of(
                      next.state(),
                      next.cmd()
                          .combine(
                              Requests.ask(
                                  new CopyText(term.screen().clipboard()),
                                  TerminalMessage.Done::new)));
                }
                return next;
              })
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Ended(var id, var result) ->
          p.tab(id)
              .filter(TermTab::running)
              .map(t ->
                  Next.<Studio, Message>of(
                      s.terminals(
                          TerminalRules.ended(
                              p, t, result.fold(e -> e, why -> new Exit.NotStarted(why))))))
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Input(var id, var text) -> send(s, id, text, true);
      case TerminalMessage.Typed(var id, var text) ->
          send(p.tab(id).map(t -> s.terminals(p.with(t.preedit("")))).orElse(s), id, text, true);
      case TerminalMessage.Pasted(var id, var text) ->
          p.tab(id)
              .map(t -> send(s, id, TermKeys.paste(text, t.term().screen().modes()), true))
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Composed(var id, var text) ->
          p.tab(id)
              .map(t -> Next.<Studio, Message>of(s.terminals(p.with(t.preedit(text)))))
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Focused(var id, var focused) -> {
        var tab = p.tab(id);
        if (tab.isEmpty() || tab.get().focused() == focused) {
          yield Next.of(s);
        }
        var next = s.terminals(p.with(tab.get().focused(focused)));
        yield tab.get().term().screen().mode(Mode.FOCUS_EVENTS)
            ? send(next, id, focused ? "\u001b[I" : "\u001b[O", false)
            : Next.of(next);
      }
      case TerminalMessage.Sized(var id, var columns, var rows) -> {
        var tab = p.tab(id);
        var size = new TermSize(Math.max(1, columns), Math.max(1, rows));
        if (tab.isEmpty() || tab.get().asked().equals(size)) {
          yield Next.of(s);
        }
        var asked = tab.get().asked(size);
        if (!asked.running()) {
          asked = asked.term(asked.term().resize(size.columns(), size.rows()));
        }
        var tell =
            asked.running()
                ? Cmd.<Message>after(
                    TerminalRules.SIZE_REST,
                    new TerminalMessage.SizeRested(id, size.columns(), size.rows()))
                : Cmd.<Message>none();
        yield Next.of(s.terminals(p.with(asked.scrolled(asked.scroll(), 0))), tell);
      }
      case TerminalMessage.SizeRested(var id, var columns, var rows) ->
          p.tab(id)
              .filter(t -> t.running() && t.asked().equals(new TermSize(columns, rows)))
              .map(t -> Next.of(s, resize(id, t.asked())))
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Mouse(var id, var mouse) ->
          p.tab(id)
              .map(t -> {
                var moused = TerminalRules.mouse(t, mouse);
                var next = s.terminals(p.with(moused.tab()));
                return moused
                    .send()
                    .map(text -> send(next, id, text, false))
                    .orElseGet(() -> Next.of(next));
              })
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Scroll(var id, var rows) ->
          p.tab(id)
              .map(t ->
                  Next.<Studio, Message>of(s.terminals(p.with(t.scrolled(t.scroll() + rows, 0)))))
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Wrote(var id, var result) ->
          p.tab(id)
              .filter(TermTab::writing)
              .map(t -> flush(s, t.outbox(t.outbox(), false)))
              .orElseGet(() -> Next.of(s));
      case TerminalMessage.Done(var result) ->
          Next.of(result.fold(ok -> s, e -> s.notice("The terminal could not do that: " + e)));
      case TerminalMessage.Resize(var drag) -> Next.of(s.terminals(TerminalRules.dragged(p, drag)));
    };
  }

  /** A new tab running {@code line} (a shell when empty) in the open folder, shown. */
  private static Next<Studio, Message> start(Studio s, String title, Optional<String> line) {
    return start(s, title, line, s.folder().root());
  }

  private static Next<Studio, Message> start(
      Studio s, String title, Optional<String> line, Optional<Path> folder) {
    var p = s.terminals();
    int id = p.nextId();
    var size = TermSize.FIRST;
    return Next.of(
        s.terminals(TerminalRules.started(p, title, folder, line)),
        Requests.ask(
            new RunTerminal(
                id,
                folder,
                line,
                size.columns(),
                size.rows(),
                s.inUse().options().integer("terminal.max_scroll_history_lines")),
            r -> new TerminalMessage.Ended(id, r)));
  }

  /** {@code text} for tab {@code id}'s program, after what waits. */
  private static Next<Studio, Message> send(Studio s, int id, String text, boolean user) {
    var tab = s.terminals().tab(id);
    if (tab.isEmpty() || !tab.get().running() || text.isEmpty()) {
      return Next.of(s);
    }
    var next = TerminalRules.queued(tab.get(), text, user);
    return flush(s.terminals(s.terminals().with(next)), next);
  }

  /** Starts writing what waits for {@code tab}, unless a write is under way (its end writes on). */
  private static Next<Studio, Message> flush(Studio s, TermTab tab) {
    if (tab.writing() || tab.outbox().isEmpty() || !tab.running()) {
      return Next.of(s.terminals(s.terminals().with(tab)));
    }
    int id = tab.id();
    return Next.of(
        s.terminals(s.terminals().with(tab.outbox("", true))),
        Requests.ask(new WriteTerminal(id, tab.outbox()), r -> new TerminalMessage.Wrote(id, r)));
  }

  private static Cmd<Message> resize(int id, TermSize size) {
    return Requests.ask(
        new ResizeTerminal(id, size.columns(), size.rows()), TerminalMessage.Done::new);
  }

  private static Cmd<Message> stop(int id) {
    return Requests.ask(new StopTerminal(id), TerminalMessage.Done::new);
  }
}
