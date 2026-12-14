package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.agent.Session;
import lotus.agent.SessionCodec;
import lotus.api.Result;

/**
 * What the sessions are kept as, and what a folder brings back of them. Pure functions.
 *
 * <p>Laws ({@code AgentRestoreLawsTest}): a session nothing was asked in is not written, and one
 * asked in is; the restored agent holds exactly the sessions given, in the order given, the one
 * shown, with the drafts of those sessions and of no other; a session made after a restore takes an
 * id no restored session has; a session put away leaves the open ones and, once written, is among
 * the kept ones with its title, while one at work or the last one stays.
 */
public final class AgentRules {

  private AgentRules() {}

  /** Whether {@code s} is worth a file of its own: the user asked it something at least once. */
  public static boolean worthKeeping(Session s) {
    for (var item : s.items()) {
      if (item instanceof Session.User) {
        return true;
      }
    }
    return false;
  }

  /**
   * {@code a} with the sessions {@code kept} in their order, the one shown, and the drafts of those
   * sessions only; {@code a} itself when there is nothing to restore. A new session made after it
   * never takes a restored session's id, and the mode the next request runs in is the shown
   * session's.
   */
  public static Agent restored(Agent a, List<Session> kept, int shown, Map<String, String> drafts) {
    if (kept.isEmpty()) {
      return a;
    }
    var list = List.copyOf(kept);
    int current = Math.clamp(shown, 0, list.size() - 1);
    var byId = new HashMap<String, String>();
    for (var session : list) {
      var typed = drafts.get(session.id());
      if (typed != null && !typed.isEmpty()) {
        byId.put(session.id(), typed);
      }
    }
    return new Agent(
        list,
        current,
        byId,
        list.get(current).mode(),
        a.model(),
        a.effort(),
        a.ready(),
        madeAfter(list, a.made()),
        a.beside(),
        a.cards(),
        a.flipped(),
        a.library(),
        a.view(),
        a.sidebar(),
        a.right(),
        a.renaming(),
        a.header(),
        a.inspect(),
        Waiting.EMPTY,
        a.panels(),
        a.previews());
  }

  /**
   * The sessions of {@code ids} as they are until their files are read: one empty session each, in
   * the folder's mode.
   */
  public static List<Session> empty(List<String> ids, Session.Mode mode) {
    var out = new ArrayList<Session>(ids.size());
    for (var id : ids) {
      out.add(Session.start(id, mode));
    }
    return List.copyOf(out);
  }

  /**
   * {@code a} with session {@code id}'s tab closed and its file kept, the folder {@code root}: it
   * leaves the open sessions and, if it was ever written, joins the kept ones with its title, when
   * it was written, its items and its changes, so History and the sidebar list it. One at work, the
   * last one, or one not open gives {@code a} back.
   */
  public static Agent putAway(Agent a, String id, String root) {
    var found = a.find(id);
    if (found.isEmpty() || found.get().busy() || a.sessions().size() == 1) {
      return a;
    }
    var s = found.get();
    var closed = a.close(id);
    var at = a.library().at(id);
    if (at.isEmpty()) {
      return closed;
    }
    var summary =
        new SessionCodec.Summary(
            id, s.title(), root, at.get(), s.items().size(), s.changes().size());
    return closed.library(closed.library().keep(new SessionFile(id, Result.ok(summary))));
  }

  /**
   * The number that names the next session, past every session {@code kept} that is named as the
   * agent names its own ({@code s} and a number), and never below {@code made}.
   */
  static int madeAfter(List<Session> kept, int made) {
    var ids = new ArrayList<String>(kept.size());
    for (var session : kept) {
      ids.add(session.id());
    }
    return madePast(ids, made);
  }

  /**
   * The number that names the next session, past every id of {@code ids} that is named as the agent
   * names its own ({@code s} and a number), and never below {@code made}.
   */
  static int madePast(List<String> ids, int made) {
    int next = made;
    for (var id : ids) {
      if (id.length() > 1 && id.charAt(0) == 's') {
        try {
          next = Math.max(next, Integer.parseInt(id.substring(1)) + 1);
        } catch (NumberFormatException e) {
          continue;
        }
      }
    }
    return next;
  }
}
