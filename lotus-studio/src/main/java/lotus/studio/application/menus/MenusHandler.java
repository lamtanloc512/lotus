package lotus.studio.application.menus;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.search.FindRules;

/**
 * The right-click menus: one open at a time, over everything; picking a row closes it and sends
 * what the row does to its feature. The editor's menu opens at the caret too, where the caret is
 * drawn, when a text file is shown. Asks no I/O.
 */
@Singleton
public final class MenusHandler implements Handler<MenuMessage> {

  @Override
  public Class<MenuMessage> owns() {
    return MenuMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, MenuMessage msg) {
    return switch (msg) {
      case MenuMessage.Show(var target, var at) ->
          Next.of(s.menu(Optional.of(new ContextMenu(at, target))));
      case MenuMessage.AtCaret() ->
          Next.of(
              FindRules.doc(s)
                  .flatMap(d -> s.lsp().caretAt())
                  .map(at -> s.menu(Optional.of(new ContextMenu(at, new ContextMenu.Text()))))
                  .orElse(s));
      case MenuMessage.Close() -> Next.of(s.menu(Optional.empty()));
      case MenuMessage.Pick(var then) -> Next.of(s.menu(Optional.empty()), Requests.send(then));
    };
  }
}
