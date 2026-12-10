package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lotus.api.Next;
import lotus.api.Result;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.LspRules;
import lotus.studio.domain.lsp.MissingServer;

/**
 * The language servers' reports and their lifecycle: problems and states as they come ({@link
 * LspRules#event}), a missing server said once per language, a notice shown, Restart Language
 * Servers.
 */
@Singleton
public final class LspHandler implements Handler<LspMessage> {

  @Override
  public Class<LspMessage> owns() {
    return LspMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(SyncDocs.class, RestartServers.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, LspMessage msg) {
    return switch (msg) {
      case LspMessage.Event(Lsp.Notice(var title, var text)) ->
          Next.of(s.notice(title + ": " + text));
      case LspMessage.Event(Lsp.Status(var language, var text))
          when Lsp.Status.stateOf(text) == Lsp.ServerState.FAILED ->
          Next.of(s.lsp(LspRules.event(s.lsp(), new Lsp.Status(language, text))).notice(text));
      case LspMessage.Event(var e) -> Next.of(s.lsp(LspRules.event(s.lsp(), e)));
      case LspMessage.Synced(var missing) -> told(s, missing);
      case LspMessage.Restart() -> {
        var reopen = LspRules.reopen(s.editors().tabs(), s.lsp().seq());
        yield Next.of(
            s.lsp(s.lsp().problems(Map.of()).status(Map.of()).seq(reopen.seq()))
                .notice("Restarting the language servers…"),
            Requests.ask(
                new RestartServers(s.folder().root(), reopen.updates()),
                LspMessage.Restarted::new));
      }
      case LspMessage.Restarted(var missing) ->
          missing.fold(
              found -> told(s.notice("Language servers restarted"), missing),
              why -> Next.of(s.notice("Language servers did not restart: " + why)));
    };
  }

  private static Next<Studio, Message> told(Studio s, Result<List<MissingServer>> missing) {
    return missing.fold(
        found -> {
          var noted = LspRules.missing(s.lsp(), found);
          if (noted == s.lsp()) {
            return Next.of(s);
          }
          var first =
              found.stream()
                  .filter(m -> !s.lsp().told().contains(m.language()))
                  .findFirst()
                  .map(LspRules::notice)
                  .orElse(s.notice());
          return Next.of(s.lsp(noted).notice(first));
        },
        why -> Next.of(s));
  }
}
