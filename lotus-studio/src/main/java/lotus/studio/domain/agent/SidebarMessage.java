package lotus.studio.domain.agent;

import java.util.List;
import java.util.Objects;
import lotus.studio.domain.Message;

/**
 * What the user does to the Agent view's sidebar (ADR 0124), and what it learns from elsewhere.
 * Sealed so the handler's {@code switch} is checked.
 */
public sealed interface SidebarMessage extends Message {

  /** Open the search field, or close it and forget what it held. */
  record Search(boolean open) implements SidebarMessage {}

  /** The search field holds {@code text}. */
  record Query(String text) implements SidebarMessage {
    public Query {
      Objects.requireNonNull(text, "text");
    }
  }

  /** List only the sessions {@code filter} keeps. */
  record SetFilter(SessionRows.Filter filter) implements SidebarMessage {
    public SetFilter {
      Objects.requireNonNull(filter, "filter");
    }
  }

  /** Pin session {@code id} first in its project, or unpin it. */
  record Pin(String id, boolean on) implements SidebarMessage {
    public Pin {
      Objects.requireNonNull(id, "id");
    }
  }

  /** Fold or unfold the sessions session {@code id} started. */
  record Fold(String id) implements SidebarMessage {
    public Fold {
      Objects.requireNonNull(id, "id");
    }
  }

  /** The pointer came onto row {@code key}, or left it. */
  record Hover(String key, boolean over) implements SidebarMessage {
    public Hover {
      Objects.requireNonNull(key, "key");
    }
  }

  /** Copy session {@code id}'s id: its backend's id for the conversation, else its own. */
  record CopyId(String id) implements SidebarMessage {
    public CopyId {
      Objects.requireNonNull(id, "id");
    }
  }

  /** Delete session {@code id}, kept on disk and not open: its file is forgotten. */
  record DeleteKept(String id) implements SidebarMessage {
    public DeleteKept {
      Objects.requireNonNull(id, "id");
    }
  }

  /** The folder that opened kept these pins, by session id. */
  record Pins(List<String> ids) implements SidebarMessage {
    public Pins {
      ids = List.copyOf(ids);
    }
  }

  /**
   * Session {@code child} was started by session {@code parent}'s agent (ADR 0076): the sidebar
   * lists it under its parent.
   */
  record Spawned(String child, String parent) implements SidebarMessage {
    public Spawned {
      Objects.requireNonNull(child, "child");
      Objects.requireNonNull(parent, "parent");
    }
  }
}
