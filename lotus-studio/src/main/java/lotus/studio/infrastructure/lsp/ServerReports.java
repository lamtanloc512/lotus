package lotus.studio.infrastructure.lsp;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Startup;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.domain.Message;
import lotus.studio.domain.lsp.LspMessage;

/**
 * What the language servers report on their own (problems, their state, notices): from the
 * container's {@link Startup}, read on a virtual thread of its own and fired as {@link
 * LspMessage.Event}s, which the {@code Inbox} hands to the program. The reading ends when the port
 * is closed with the container.
 *
 * <p>Engine (OOP shell).
 */
@Singleton
public final class ServerReports {

  private final LanguagePort port;
  private final Event<Message> events;

  @Inject
  public ServerReports(LanguagePort port, Event<Message> events) {
    this.port = port;
    this.events = events;
  }

  void start(@Observes Startup startup) {
    Thread.ofVirtual().name("studio-lsp-reports").start(this::read);
  }

  private void read() {
    try {
      port.events(e -> events.fire(new LspMessage.Event(e)));
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    } catch (Exception ended) {
      return;
    }
  }
}
