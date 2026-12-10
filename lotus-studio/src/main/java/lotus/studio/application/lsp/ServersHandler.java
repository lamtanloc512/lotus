package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.Installs;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.Managed;
import lotus.studio.domain.lsp.ServerInventory;
import lotus.studio.domain.lsp.ServerRows;
import lotus.studio.domain.lsp.ServersMessage;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.toasts.Toasts;

/**
 * The servers Lotus Studio fetches and keeps itself, and the Language servers page. Two ways in: a
 * file opens that no server serves and its language is built in (Java, Scala, Kotlin), and the
 * fetch starts by itself; or the user presses Install or Update on the page or on a notification.
 * Either way a pinned notification and the status bar show how far it is, and the files that waited
 * open with the server once it is ready ({@link LspMessage.Recheck}); an update starts the servers
 * again from the new files.
 *
 * <p>Laws ({@code ServersHandlerTest}): one fetch per language at a time; a failure keeps the
 * usable version and offers to try again; progress after the fetch ended changes nothing.
 */
@Singleton
public final class ServersHandler implements Handler<ServersMessage> {

  @Override
  public Class<ServersMessage> owns() {
    return ServersMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        ScanServers.class,
        LatestServer.class,
        InstallServer.class,
        RemoveServer.class,
        ChooseServer.class,
        SetAutoInstall.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, ServersMessage msg) {
    var i = s.lsp().installs();
    return switch (msg) {
      case ServersMessage.Scan() -> Next.of(s, scan());
      case ServersMessage.Scanned(var found) ->
          found.fold(inventory -> scanned(s, inventory), why -> Next.of(s));
      case ServersMessage.LatestFound(var language, var found) ->
          found.fold(
              v -> Next.of(with(s, i.step(language, new Managed.Latest(v)))), why -> Next.of(s));
      case ServersMessage.Install(var language) -> begin(s, language);
      case ServersMessage.Advanced(var language, var server, var progress) ->
          advanced(s, language, server, progress);
      case ServersMessage.Installed(var language, var made) ->
          made.fold(m -> finished(s, language, m), why -> failed(s, language, why));
      case ServersMessage.Remove(var language) ->
          Next.of(
              s,
              Requests.ask(
                  new RemoveServer(language), r -> new ServersMessage.Removed(language, r)));
      case ServersMessage.Removed(var language, var result) ->
          result.fold(
              ok -> {
                var gone = with(s, i.step(language, new Managed.Removed()));
                var told =
                    Notify.show(
                        gone,
                        Kit.Tone.INFO,
                        ServerRows.title(language) + " server removed",
                        i.inventory().entries().containsKey(language)
                                && i.inventory().entries().get(language).builtIn()
                            ? "It is fetched again when a file needs it, unless you turn that off"
                                + " in Settings."
                            : "");
                return Next.of(told.state(), told.cmd().combine(scan()));
              },
              why ->
                  Notify.show(
                      s,
                      Kit.Tone.ERROR,
                      "Could not remove the " + ServerRows.title(language) + " server",
                      why));
      case ServersMessage.Choose(var language, var source) ->
          Next.of(
              s,
              Requests.ask(
                  new ChooseServer(language, source), r -> new ServersMessage.Chose(language, r)));
      case ServersMessage.Chose(var language, var result) ->
          result.fold(
              ok -> Next.of(s, Requests.send(new LspMessage.Restart()).combine(scan())),
              why ->
                  Notify.show(
                      s,
                      Kit.Tone.ERROR,
                      "Could not save the choice for " + ServerRows.title(language),
                      why));
      case ServersMessage.SetAuto(var on) ->
          Next.of(s, Requests.ask(new SetAutoInstall(on), ServersMessage.AutoSet::new));
      case ServersMessage.AutoSet(var result) ->
          result.fold(
              ok -> Next.of(s, scan()),
              why -> Notify.show(s, Kit.Tone.ERROR, "Could not save the setting", why));
      case ServersMessage.InstallByHand(var language, var line) ->
          Next.of(
              s.lsp(s.lsp().status(put(s, language, "Installing a " + language + " server…"))),
              Requests.send(new TerminalMessage.Run("Install " + language + " server", line)));
    };
  }

  private static Cmd<Message> scan() {
    return Requests.ask(new ScanServers(), ServersMessage.Scanned::new);
  }

  private static Studio with(Studio s, Installs i) {
    return s.lsp(s.lsp().installs(i));
  }

  private static Map<String, String> put(Studio s, String language, String text) {
    var status = new HashMap<>(s.lsp().status());
    status.put(language, text);
    return status;
  }

  /**
   * What the look found: each managed server's state follows the disk, and an installed one is
   * asked about updates.
   */
  private static Next<Studio, Message> scanned(Studio s, ServerInventory inventory) {
    var i = s.lsp().installs().inventory(inventory);
    Cmd<Message> ask = Cmd.none();
    for (var e : inventory.entries().entrySet()) {
      if (!e.getValue().can()) {
        continue;
      }
      var id = e.getKey();
      i = i.step(id, new Managed.Scanned(e.getValue().managed()));
      if (i.of(id) instanceof Managed.Installed) {
        ask =
            ask.combine(
                Requests.ask(new LatestServer(id), v -> new ServersMessage.LatestFound(id, v)));
      }
    }
    return Next.of(with(s, i), ask);
  }

  /**
   * {@code language}'s server as the last look named it, else as the language's name says, until
   * the fetch names it.
   */
  private static String name(Studio s, String language) {
    var e = s.lsp().installs().inventory().entries().get(language);
    return e == null ? ServerRows.title(language) + " language server" : e.server();
  }

  /** Starts fetching {@code language}'s server, unless one is under way. */
  static Next<Studio, Message> begin(Studio s, String language) {
    var i = s.lsp().installs();
    if (i.of(language).busy()) {
      return Next.of(s);
    }
    var starting = i.step(language, new Managed.Begin());
    var name = name(s, language);
    var looking = new Managed.Progress(Managed.Phase.LOOKING, 0, 0);
    int pinned = s.toasts().next();
    var shown =
        Notify.pin(
            with(s, starting),
            Kit.Tone.INFO,
            "Installing the " + ServerRows.title(language) + " language server",
            name + ". " + ServerRows.phase(looking));
    var kept = shown.state();
    kept =
        kept.lsp(
            kept.lsp()
                .installs(starting.toast(language, Optional.of(pinned)))
                .status(put(kept, language, ServerRows.installing(name, looking))));
    return Next.of(
        kept,
        shown
            .cmd()
            .combine(
                Requests.ask(
                    new InstallServer(language), r -> new ServersMessage.Installed(language, r))));
  }

  private static Next<Studio, Message> advanced(
      Studio s, String language, String name, Managed.Progress p) {
    var i = s.lsp().installs();
    if (!i.of(language).busy()) {
      return Next.of(s);
    }
    var next =
        s.lsp(
            s.lsp()
                .installs(i.step(language, new Managed.Advance(p)))
                .status(put(s, language, ServerRows.installing(name, p))));
    var id = i.toasts().get(language);
    return id == null
        ? Next.of(next)
        : Notify.replace(
            next,
            id,
            Kit.Tone.INFO,
            "Installing the " + ServerRows.title(language) + " language server",
            name + ". " + ServerRows.phase(p),
            Optional.empty(),
            true);
  }

  private static Next<Studio, Message> finished(
      Studio s, String language, ServersMessage.Made made) {
    var i = s.lsp().installs();
    if (!i.of(language).busy()) {
      return Next.of(s);
    }
    boolean update = i.of(language) instanceof Managed.Fetching f && f.previous().isPresent();
    var id = i.toasts().get(language);
    var done =
        i.step(language, new Managed.Finished(made.version())).toast(language, Optional.empty());
    var status = new HashMap<>(s.lsp().status());
    if (status.getOrDefault(language, "").startsWith("Installing ")) {
      status.remove(language);
    }
    var next = s.lsp(s.lsp().installs(done).status(status));
    var title = ServerRows.title(language) + " server ready";
    var text = made.server() + " " + made.version();
    var told =
        id == null
            ? Notify.show(next, Kit.Tone.SUCCESS, title, text)
            : Notify.replace(next, id, Kit.Tone.SUCCESS, title, text, Optional.empty(), false);
    Message again = update ? new LspMessage.Restart() : new LspMessage.Recheck();
    return Next.of(told.state(), told.cmd().combine(Requests.send(again)).combine(scan()));
  }

  private static Next<Studio, Message> failed(Studio s, String language, String reason) {
    var i = s.lsp().installs();
    if (!i.of(language).busy()) {
      return Next.of(s);
    }
    var id = i.toasts().get(language);
    var next =
        s.lsp(
            s.lsp()
                .installs(
                    i.step(language, new Managed.Broke(reason)).toast(language, Optional.empty()))
                .status(put(s, language, Lsp.Status.failed(language, reason).text())));
    var title = "Could not install the " + ServerRows.title(language) + " language server";
    var retry = Optional.of(new Toasts.Action("Try again", new ServersMessage.Install(language)));
    return id == null
        ? Notify.show(next, Kit.Tone.ERROR, title, reason, retry)
        : Notify.replace(next, id, Kit.Tone.ERROR, title, reason, retry, false);
  }
}
