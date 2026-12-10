package lotus.studio.application.extensions;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.extensions.ExtensionsMessage;
import lotus.studio.domain.extensions.ExtensionsPanel;
import lotus.studio.domain.extensions.ExtensionsRules;
import lotus.studio.domain.theme.ThemeMessage;

/**
 * Extensions: the picker that searches Open VSX for colour themes and lists those installed ({@link
 * ExtensionsRules}), and installing from the registry, a package file or a folder. Once an
 * extension giving a theme is installed, Select Color Theme opens on it, so its themes are tried on
 * at once.
 */
@Singleton
public final class ExtensionsHandler implements Handler<ExtensionsMessage> {

  @Override
  public Class<ExtensionsMessage> owns() {
    return ExtensionsMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        SearchGallery.class,
        InstallListing.class,
        InstallExtension.class,
        ListExtensions.class,
        UninstallExtension.class,
        ChooseExtension.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, ExtensionsMessage msg) {
    return switch (msg) {
      case ExtensionsMessage.Browse() -> {
        var opened = ExtensionsRules.open(s, ExtensionsPanel.Mode.BROWSE);
        yield opened == s ? Next.of(s) : Next.of(opened, search(opened).combine(list()));
      }
      case ExtensionsMessage.Manage() -> {
        var opened = ExtensionsRules.open(s, ExtensionsPanel.Mode.INSTALLED);
        yield opened == s ? Next.of(s) : Next.of(opened, list());
      }
      case ExtensionsMessage.Typed(var text) -> {
        var next = ExtensionsRules.typed(s, text);
        boolean searches =
            next.extensions()
                .filter(p -> p.mode() == ExtensionsPanel.Mode.BROWSE)
                .filter(p -> s.extensions().map(o -> o.attempt() != p.attempt()).orElse(false))
                .isPresent();
        yield searches ? Next.of(next, search(next)) : Next.of(next);
      }
      case ExtensionsMessage.Move(var delta) -> Next.of(ExtensionsRules.move(s, delta));
      case ExtensionsMessage.Confirm() -> act(s, ExtensionsRules.chosen(s));
      case ExtensionsMessage.Pick(var index) -> act(s, ExtensionsRules.row(s, index));
      case ExtensionsMessage.Close() -> Next.of(ExtensionsRules.close(s));
      case ExtensionsMessage.Searched(var attempt, var found) ->
          Next.of(ExtensionsRules.searched(s, attempt, found));
      case ExtensionsMessage.Listed(var installed) ->
          Next.of(
              installed.fold(
                  list -> ExtensionsRules.listed(s, list),
                  e -> s.notice("Could not list the extensions: " + e)));
      case ExtensionsMessage.InstallFile() ->
          Next.of(s, Requests.ask(new ChooseExtension(false), ExtensionsMessage.Chosen::new));
      case ExtensionsMessage.InstallFolder() ->
          Next.of(s, Requests.ask(new ChooseExtension(true), ExtensionsMessage.Chosen::new));
      case ExtensionsMessage.Chosen(var chosen) ->
          chosen.fold(
              source ->
                  source
                      .map(p ->
                          Next.<Studio, Message>of(
                              s.notice("Installing " + p.getFileName() + "…"),
                              Requests.ask(new InstallExtension(p), ExtensionsMessage.Done::new)))
                      .orElseGet(() -> Next.of(s)),
              e -> Next.of(s.notice("Could not choose an extension: " + e)));
      case ExtensionsMessage.Done(var installed) ->
          installed.fold(
              i -> {
                var told = ExtensionsRules.close(s).notice(ExtensionsRules.installedNotice(i));
                return i.manifest().themes().isEmpty()
                    ? Next.<Studio, Message>of(told)
                    : Next.<Studio, Message>of(told, Requests.send(new ThemeMessage.Show()));
              },
              e ->
                  Next.of(
                      ExtensionsRules.busy(s, Optional.empty())
                          .notice("Could not install the extension: " + e)));
      case ExtensionsMessage.Removed(var id, var removed) ->
          removed.fold(
              ok ->
                  Next.<Studio, Message>of(
                      ExtensionsRules.busy(s, Optional.empty()).notice("Removed " + id + "."),
                      list()),
              e ->
                  Next.of(
                      ExtensionsRules.busy(s, Optional.empty())
                          .notice("Could not remove " + id + ": " + e)));
    };
  }

  private static Next<Studio, Message> act(Studio s, Optional<ExtensionsPanel.Row> row) {
    if (row.isEmpty() || s.extensions().flatMap(ExtensionsPanel::busy).isPresent()) {
      return Next.of(s);
    }
    var r = row.get();
    var busy = ExtensionsRules.busy(s, Optional.of(r.id()));
    return r.listing()
        .map(l ->
            Next.<Studio, Message>of(
                busy.notice("Installing " + l.title() + " from Open VSX…"),
                Requests.ask(new InstallListing(l), ExtensionsMessage.Done::new)))
        .orElseGet(() ->
            Next.of(
                busy.notice("Removing " + r.title() + "…"),
                Requests.ask(
                    new UninstallExtension(r.id()),
                    done -> new ExtensionsMessage.Removed(r.id(), done))));
  }

  private static Cmd<Message> search(Studio s) {
    var p = s.extensions().orElseThrow();
    int attempt = p.attempt();
    return Requests.ask(
        new SearchGallery(p.typed()), r -> new ExtensionsMessage.Searched(attempt, r));
  }

  private static Cmd<Message> list() {
    return Requests.ask(new ListExtensions(), ExtensionsMessage.Listed::new);
  }
}
