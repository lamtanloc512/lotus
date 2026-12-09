package lotus.studio.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.settings.SaveSettings;
import lotus.studio.application.theme.ListThemes;
import lotus.studio.application.theme.ReadTheme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The dispatcher's laws (ADR 0110): one owner per message, reactions by priority, the empty
 * dispatcher changes nothing, every request bound to its one performer.
 */
class DispatcherLawsTest {

  private static Studio studio() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  @Provide
  Arbitrary<Message> messages() {
    return Arbitraries.of(
        new ThemeMessage.Show(),
        new ThemeMessage.Move(1),
        new ThemeMessage.Typed("dark"),
        new ThemeMessage.Close(),
        new ThemeMessage.Pick(ThemeChoice.AUTO),
        new ThemeMessage.Saved(Result.ok(Settings.DEFAULT)));
  }

  // ---- one owner per message ----------------------------------------------------------------

  /** Writes its family's name in the notice. */
  private record Marks<M extends Message>(Class<M> owns) implements Handler<M> {
    @Override
    public Set<Class<? extends Request<?>>> asks() {
      return Set.of();
    }

    @Override
    public Next<Studio, Message> update(Studio s, M msg) {
      return Next.of(s.notice(owns.getSimpleName()));
    }
  }

  @Provide
  Arbitrary<List<Handler<?>>> handlers() {
    return Arbitraries.<Handler<?>>of(
            new Marks<>(ThemeMessage.class),
            new Marks<>(ThemeMessage.Show.class),
            new Marks<>(ThemeMessage.Move.class),
            new Marks<>(ThemeMessage.Saved.class))
        .list()
        .ofMaxSize(3);
  }

  /**
   * Law: a dispatcher is made exactly when no two handlers own one message, and then a message goes
   * to the one handler owning it, or to none.
   */
  @Property
  void aMessageHasAtMostOneHandler(
      @ForAll("handlers") List<Handler<?>> handlers, @ForAll("messages") Message msg) {
    var seen = new HashSet<Class<?>>();
    boolean disjoint = true;
    for (var h : handlers) {
      for (var leaf : Dispatcher.leaves(h.owns())) {
        disjoint &= seen.add(leaf);
      }
    }
    if (!disjoint) {
      assertThatThrownBy(() -> Dispatcher.of(handlers, List.of(), List.of()))
          .hasMessageContaining("owned by two handlers");
      return;
    }
    var owners = handlers.stream().filter(h -> h.owns().isInstance(msg)).toList();
    var answered = Dispatcher.of(handlers, List.of(), List.of()).update(studio(), msg);
    assertThat(owners).hasSizeLessThanOrEqualTo(1);
    assertThat(answered.state().notice())
        .isEqualTo(owners.isEmpty() ? "" : owners.getFirst().owns().getSimpleName());
  }

  // ---- reactions by priority ----------------------------------------------------------------

  /** Appends its name to the notice. */
  private record Appends(String name, int priority) implements Reaction {
    @Override
    public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
      return Next.of(next.state().notice(next.state().notice() + name));
    }
  }

  @Provide
  Arbitrary<List<Reaction>> reactions() {
    return Arbitraries.integers()
        .between(-50, 50)
        .list()
        .uniqueElements()
        .ofMaxSize(6)
        .map(ps -> ps.stream().<Reaction>map(p -> new Appends("[" + p + "]", p)).toList());
  }

  /** Law: reactions run lowest priority first, whatever order they are given in. */
  @Property
  void reactionsRunInPriorityOrder(
      @ForAll("reactions") List<Reaction> reactions,
      @ForAll("messages") Message msg,
      @ForAll long seed) {
    var shuffled = new ArrayList<>(reactions);
    Collections.shuffle(shuffled, new Random(seed));
    var expected = new StringBuilder();
    reactions.stream()
        .sorted(Comparator.comparingInt(Reaction::priority))
        .forEach(r -> expected.append(((Appends) r).name()));
    var answered = Dispatcher.of(List.of(), shuffled, List.of()).update(studio(), msg);
    assertThat(answered.state().notice()).isEqualTo(expected.toString());
  }

  @Example
  void twoReactionsWithOnePriorityAreRefused() {
    assertThatThrownBy(() ->
            Dispatcher.of(List.of(), List.of(new Appends("a", 3), new Appends("b", 3)), List.of()))
        .hasMessageContaining("share priority 3");
  }

  // ---- the empty dispatcher -----------------------------------------------------------------

  /** Law: with no handlers and no reactions, a message changes nothing and asks nothing. */
  @Property
  void anEmptyDispatcherChangesNothing(@ForAll("messages") Message msg) {
    var s = studio();
    var next = Dispatcher.of(List.of(), List.of(), List.of()).run(s, msg);
    assertThat(next.state()).isSameAs(s);
    assertThat(next.cmd()).isEqualTo(Cmd.none());
  }

  // ---- every request bound to its one performer ---------------------------------------------

  /** Answers what it was asked, so a test sees which performer did it. */
  private record Echo<R extends Request<?>>(Class<R> performs) implements Performer<R> {
    @Override
    public Object perform(R request) {
      return request;
    }
  }

  private static List<Performer<?>> echoes() {
    return List.of(
        new Echo<>(ListThemes.class), new Echo<>(ReadTheme.class), new Echo<>(SaveSettings.class));
  }

  @Provide
  Arbitrary<List<Request<?>>> asked() {
    return Arbitraries.<Request<?>>of(
            new ListThemes(),
            new ReadTheme(Path.of("/t/a.json")),
            new SaveSettings(Settings.DEFAULT),
            new SaveSettings(Settings.DEFAULT.theme(new ThemeChoice.Imported(Path.of("/x")))))
        .list()
        .ofMaxSize(4);
  }

  /** Asks every request of a list when shown. */
  private record Asks(List<Request<?>> requests) implements Handler<ThemeMessage.Show> {
    @Override
    public Class<ThemeMessage.Show> owns() {
      return ThemeMessage.Show.class;
    }

    @Override
    public Set<Class<? extends Request<?>>> asks() {
      return Set.of(ListThemes.class, ReadTheme.class, SaveSettings.class);
    }

    @Override
    public Next<Studio, Message> update(Studio s, ThemeMessage.Show msg) {
      Cmd<Message> cmd = Cmd.none();
      for (var r : requests) {
        cmd = cmd.combine(Requests.ask(r, x -> new ThemeMessage.Typed(String.valueOf(x))));
      }
      return Next.of(s.notice("asked"), cmd);
    }
  }

  /**
   * Law: binding changes no state, and each request asked is done by the performer of its kind,
   * whose answer reaches the asker's message.
   */
  @Property
  void bindingGivesEachRequestToItsPerformer(@ForAll("asked") List<Request<?>> asked) {
    var d = Dispatcher.of(List.of(new Asks(asked)), List.of(), echoes());
    var unbound = d.update(studio(), new ThemeMessage.Show());
    var bound = d.run(studio(), new ThemeMessage.Show());
    assertThat(bound.state()).isEqualTo(unbound.state());
    assertThat(requests(unbound.cmd())).containsExactlyElementsOf(asked);
    assertThat(requests(bound.cmd())).isEmpty();
    var answers = new ArrayList<String>();
    for (var leaf : bound.cmd().leaves()) {
      answers.add(((ThemeMessage.Typed) run((Cmd.Perform<?, Message>) leaf)).text());
    }
    assertThat(answers)
        .containsExactlyElementsOf(asked.stream().map(r -> String.valueOf(Result.ok(r))).toList());
  }

  @Example
  void aRequestWithNoPerformerOrTwoIsRefusedWhenMade() {
    var handler = new Asks(List.of());
    assertThatThrownBy(() -> Dispatcher.of(List.of(handler), List.of(), echoes().subList(0, 2)))
        .hasMessageContaining("SaveSettings, which has no performer");
    var twice = new ArrayList<>(echoes());
    twice.add(new Echo<>(ListThemes.class));
    assertThatThrownBy(() -> Dispatcher.of(List.of(), List.of(), twice))
        .hasMessageContaining("ListThemes has two performers");
  }

  @Example
  void aRequestRunUnboundFails() {
    assertThatThrownBy(() -> new Requests.Ask<>(new ListThemes()).call())
        .hasMessageContaining("never bound");
  }

  static List<Request<?>> requests(Cmd<Message> cmd) {
    var out = new ArrayList<Request<?>>();
    for (var leaf : cmd.leaves()) {
      if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
        out.add(a.request());
      }
    }
    return out;
  }

  static <T> Message run(Cmd.Perform<T, Message> p) {
    Result<T> r;
    try {
      r = Result.ok(((Callable<? extends T>) p.work()).call());
    } catch (Exception e) {
      r = Result.err(String.valueOf(e));
    }
    return p.toMessage().apply(r);
  }
}
