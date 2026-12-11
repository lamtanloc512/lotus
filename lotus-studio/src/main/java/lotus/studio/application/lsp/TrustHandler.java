package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.ProjectFiles;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.Trust;
import lotus.studio.domain.lsp.TrustMessage;
import lotus.studio.domain.toasts.Toasts;

/**
 * The question asked when a project's {@code .lotuspad/servers.json} names programs to run: a
 * dialog naming each file and what it would run, with Trust and Not now. Trust keeps the file's
 * text as trusted in the app's folder and starts the servers again with it whole; Not now keeps the
 * safe parts in use and asks nothing more about that text in this run. A question that comes while
 * another dialog is open waits behind a notification.
 */
@Singleton
public final class TrustHandler implements Handler<TrustMessage> {

  @Override
  public Class<TrustMessage> owns() {
    return TrustMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(GrantTrust.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, TrustMessage msg) {
    var t = s.lsp().trust();
    return switch (msg) {
      case TrustMessage.Show(var questions) -> {
        var out = Next.<Studio, Message>of(s);
        for (var q : questions) {
          var next = ask(out.state(), q, true);
          out = Next.of(next.state(), out.cmd().combine(next.cmd()));
        }
        yield out;
      }
      case TrustMessage.Ask(var questions) -> {
        var out = Next.<Studio, Message>of(s);
        for (var q : questions) {
          var next = ask(out.state(), q, false);
          out = Next.of(next.state(), out.cmd().combine(next.cmd()));
        }
        yield out;
      }
      case TrustMessage.NotNow(var questions) ->
          Next.of(s.lsp(s.lsp().trust(t.decline(questions))));
      case TrustMessage.Grant(var questions) ->
          Next.of(
              s.lsp(s.lsp().trust(t.answered(questions))),
              Requests.ask(
                  new GrantTrust(questions.stream().map(Trust.Question::source).toList()),
                  r -> new TrustMessage.Granted(questions, r)));
      case TrustMessage.Granted(var questions, var written) ->
          written.fold(
              ok ->
                  questions.stream().allMatch(q -> ProjectFiles.agents(q.source().file()))
                      ? Next.of(s)
                      : Next.of(s, Requests.send(new LspMessage.Restart())),
              why -> Notify.show(s, Kit.Tone.ERROR, "Could not trust the project's settings", why));
    };
  }

  /**
   * {@code s} asking {@code q}, unless the user answered Not now about this very text in this run:
   * in the dialog, beside any question it already asks, or behind a notification while another
   * dialog is open (unless {@code now}, a press on that notification).
   */
  public static Next<Studio, Message> ask(Studio s, Trust.Question q, boolean now) {
    var t = s.lsp().trust();
    if (t.declined().contains(q.source())) {
      return Next.of(s);
    }
    if (now || t.open() || !otherDialog(s)) {
      return Next.of(s.lsp(s.lsp().trust(t.ask(q))));
    }
    return Notify.show(
        s,
        Kit.Tone.WARNING,
        "This project's settings run programs",
        q.source().file()
            + " names programs to run. Lotus Studio uses its other settings until you trust it.",
        Optional.of(new Toasts.Action("Review", new TrustMessage.Show(List.of(q)))));
  }

  private static boolean otherDialog(Studio s) {
    return s.settingsPage().isPresent() || s.folder().panel().alert().isPresent();
  }
}
