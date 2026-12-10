package lotus.studio.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;

/**
 * Where every message goes: to the one {@link Handler} that owns it, then through every {@link
 * Reaction} by priority; then each {@link Requests.Ask} is given to its {@link Performer} before
 * {@code Loop} runs the command. This is the update Lotus Studio's {@code Program} runs.
 *
 * <p>Laws: a message has at most one handler; reactions run in priority order whatever order they
 * are given in; with no handlers and no reactions a message changes nothing and asks nothing;
 * binding changes no state, and every request a handler asks has exactly one performer, or {@link
 * #of} fails.
 *
 * <p>Engine (OOP shell): made once at start, immutable after; its performers hold the ports.
 */
public final class Dispatcher {

  private final Map<Class<?>, Handler<?>> owners;
  private final List<Reaction> reactions;
  private final Map<Class<?>, Performer<?>> performers;

  private Dispatcher(
      Map<Class<?>, Handler<?>> owners,
      List<Reaction> reactions,
      Map<Class<?>, Performer<?>> performers) {
    this.owners = Map.copyOf(owners);
    this.reactions = List.copyOf(reactions);
    this.performers = Map.copyOf(performers);
  }

  /**
   * The dispatcher of these parts.
   *
   * @throws IllegalArgumentException when two handlers own one message, two reactions share a
   *     priority, a request a handler asks has no performer, or one has two
   */
  public static Dispatcher of(
      Collection<? extends Handler<?>> handlers,
      Collection<? extends Reaction> reactions,
      Collection<? extends Performer<?>> performers) {
    var owners = new HashMap<Class<?>, Handler<?>>();
    for (var h : handlers) {
      for (var leaf : leaves(h.owns())) {
        var other = owners.putIfAbsent(leaf, h);
        if (other != null) {
          throw new IllegalArgumentException(
              leaf.getName() + " is owned by two handlers: " + name(other) + " and " + name(h));
        }
      }
    }
    var sorted = new ArrayList<Reaction>(reactions);
    sorted.sort(Comparator.comparingInt(Reaction::priority));
    for (int i = 1; i < sorted.size(); i++) {
      if (sorted.get(i).priority() == sorted.get(i - 1).priority()) {
        throw new IllegalArgumentException(
            name(sorted.get(i - 1))
                + " and "
                + name(sorted.get(i))
                + " share priority "
                + sorted.get(i).priority());
      }
    }
    var bound = new HashMap<Class<?>, Performer<?>>();
    for (var p : performers) {
      for (var leaf : leaves(p.performs())) {
        var other = bound.putIfAbsent(leaf, p);
        if (other != null) {
          throw new IllegalArgumentException(
              leaf.getName() + " has two performers: " + name(other) + " and " + name(p));
        }
      }
    }
    for (var h : handlers) {
      for (var kind : h.asks()) {
        for (var leaf : leaves(kind)) {
          if (!bound.containsKey(leaf)) {
            throw new IllegalArgumentException(
                name(h) + " asks " + leaf.getName() + ", which has no performer");
          }
        }
      }
    }
    return new Dispatcher(owners, sorted, bound);
  }

  /**
   * The answer to {@code msg} in {@code s}, its requests not bound yet: its owner's, then every
   * reaction's. Pure.
   */
  @SuppressWarnings("unchecked")
  public Next<Studio, Message> update(Studio s, Message msg) {
    var owner = (Handler<Message>) owners.get(msg.getClass());
    var next = owner != null ? owner.update(s, msg) : Next.<Studio, Message>of(s);
    for (var r : reactions) {
      next = r.react(s, msg, next);
    }
    return next;
  }

  /** {@link #update} with its requests bound to their performers, as {@code Loop} runs it. */
  public Next<Studio, Message> run(Studio s, Message msg) {
    var next = update(s, msg);
    var cmd = bind(next.cmd());
    return cmd == next.cmd() ? next : Next.of(next.state(), cmd);
  }

  /** {@code cmd} with each request given to its performer; the same command when it asks none. */
  public Cmd<Message> bind(Cmd<Message> cmd) {
    return switch (cmd) {
      case Cmd.None<Message> n -> n;
      case Cmd.Leaf<Message> leaf -> bound(leaf);
      case Cmd.Batch<Message>(var leaves) -> {
        List<Cmd.Leaf<Message>> out = null;
        for (int i = 0; i < leaves.size(); i++) {
          var b = bound(leaves.get(i));
          if (b != leaves.get(i) && out == null) {
            out = new ArrayList<>(leaves.subList(0, i));
          }
          if (out != null) {
            out.add(b);
          }
        }
        yield out == null ? cmd : new Cmd.Batch<>(out);
      }
    };
  }

  private Cmd.Leaf<Message> bound(Cmd.Leaf<Message> leaf) {
    return leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a
        ? performed(p, a.request())
        : leaf;
  }

  @SuppressWarnings("unchecked")
  private <T> Cmd.Leaf<Message> performed(Cmd.Perform<T, Message> p, Request<?> request) {
    var performer = (Performer<Request<?>>) performers.get(request.getClass());
    if (performer == null) {
      throw new IllegalStateException(
          request.getClass().getName() + " was asked but no handler declared it in asks()");
    }
    return new Cmd.Perform<T, Message>(() -> (T) performer.perform(request), p.toMessage());
  }

  /** The records under {@code type}: itself when it is one, else those its permits reach. */
  public static Set<Class<?>> leaves(Class<?> type) {
    var out = new LinkedHashSet<Class<?>>();
    if (type.isSealed()) {
      for (var p : type.getPermittedSubclasses()) {
        out.addAll(leaves(p));
      }
    } else if (type.isRecord()) {
      out.add(type);
    } else {
      throw new IllegalArgumentException(
          type.getName() + " is neither sealed nor a record, so what it holds is not known");
    }
    return out;
  }

  private static String name(Object part) {
    return part.getClass().getName();
  }
}
