package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lotus.a2ui.Json;
import lotus.a2ui.Signal;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of {@link Answers}: which UI blocks of a conversation still take input, read from the
 * transcript alone.
 */
class AnswersLawsTest {

  private static final List<String> SURFACES = List.of("a", "b", "c");

  private static String block(String surface) {
    return "```a2ui\n{\"surfaceId\":\""
        + surface
        + "\",\"components\":[{\"id\":\"root\",\"component\":\"Text\",\"text\":\"hi\"}]}\n```\n";
  }

  private static Session.Item reply(List<String> surfaces) {
    var text = new StringBuilder("Here:\n\n");
    for (var s : surfaces) {
      text.append(block(s)).append("\nAnd:\n\n");
    }
    return new Session.Reply("b", text.toString());
  }

  private static Session.Item action(String surface, String name) {
    return new Session.User(
        GenUi.request(
            new Signal.Acted(surface, "go", name, new Json.Obj(Map.of())), "2026-12-08T10:00:00Z"));
  }

  @Provide
  Arbitrary<List<Session.Item>> items() {
    var surface = Arbitraries.of(SURFACES);
    var name = Arbitraries.of("ok", "skip", "pick");
    Arbitrary<Session.Item> item =
        Arbitraries.oneOf(
            surface.list().ofMinSize(1).ofMaxSize(2).map(AnswersLawsTest::reply),
            Combinators.combine(surface, name).as(AnswersLawsTest::action),
            Arbitraries.of(
                new Session.User("Go on"),
                new Session.Reply("b", "Plain words."),
                new Session.Steer("s", "Also this", true),
                new Session.Thought("t", "Hmm")));
    return item.list().ofMaxSize(16);
  }

  /** The last action on {@code surface} after item {@code at}, by name, as the items say. */
  private static Optional<String> laterAction(List<Session.Item> items, int at, String surface) {
    Optional<String> out = Optional.empty();
    for (int i = at + 1; i < items.size(); i++) {
      Optional<GenUi.Action> a =
          items.get(i) instanceof Session.User(var text) ? GenUi.acted(text) : Optional.empty();
      if (a.isPresent() && a.get().surface().equals(surface)) {
        out = Optional.of(a.get().name());
      }
    }
    return out;
  }

  @Property
  void aBlockIsSentExactlyWhenALaterActionNamesItsSurface(
      @ForAll("items") List<Session.Item> items) {
    var answers = Answers.of(items);
    for (var b : answers.blocks()) {
      var later = laterAction(items, b.spot().at(), b.surface());
      if (later.isPresent()) {
        assertThat(answers.lock(b)).isEqualTo(new Answers.Lock.Sent(later.get()));
      } else {
        assertThat(answers.lock(b)).isNotInstanceOf(Answers.Lock.Sent.class);
      }
    }
  }

  @Property
  void anActionOnAnotherSurfaceChangesNoLock(
      @ForAll("items") List<Session.Item> items, @ForAll("names") String name) {
    var before = Answers.of(items);
    var more = new ArrayList<>(items);
    more.add(action("elsewhere", name));
    var after = Answers.of(more);
    for (var b : before.blocks()) {
      assertThat(after.lock(b)).isEqualTo(before.lock(b));
    }
  }

  @Property
  void appendingNeverUnlocksABlock(
      @ForAll("items") List<Session.Item> items, @ForAll("items") List<Session.Item> more) {
    var before = Answers.of(items);
    var all = new ArrayList<>(items);
    all.addAll(more);
    var after = Answers.of(all);
    for (var b : before.blocks()) {
      var was = before.lock(b);
      var is = after.lock(b);
      if (!(was instanceof Answers.Lock.Live)) {
        assertThat(is).isNotInstanceOf(Answers.Lock.Live.class);
      }
      if (was instanceof Answers.Lock.Sent) {
        assertThat(is).isInstanceOf(Answers.Lock.Sent.class);
      }
    }
  }

  @Property
  void onlyTheNewestUnansweredBlockOfASurfaceIsLive(@ForAll("items") List<Session.Item> items) {
    var answers = Answers.of(items);
    var newest = new HashMap<String, Answers.Block>();
    answers.blocks().forEach(b -> newest.put(b.surface(), b));
    for (var b : answers.blocks()) {
      if (answers.lock(b) instanceof Answers.Lock.Live) {
        assertThat(newest.get(b.surface())).isEqualTo(b);
      }
    }
  }

  /**
   * A session's answers as kept from frame to frame are the fold of its items, while items are
   * appended and the last one grows as a reply streams.
   */
  @Property
  void theKeptFoldIsTheFold(@ForAll("items") List<Session.Item> items) {
    var start = Session.start(UUID.randomUUID().toString(), Session.Mode.ASK);
    var grown = new ArrayList<Session.Item>();
    for (var item : items) {
      if (item instanceof Session.Reply r) {
        var cut = r.text().substring(0, r.text().length() / 2);
        grown.add(new Session.Reply("b", cut));
        check(start, grown);
        grown.removeLast();
      }
      grown.add(item);
      check(start, grown);
    }
  }

  private static void check(Session start, List<Session.Item> items) {
    var s =
        new Session(
            start.id(),
            start.title(),
            List.copyOf(items),
            start.phase(),
            start.reply(),
            start.changes(),
            start.mode(),
            start.usage(),
            start.backend());
    var kept = Answers.of(s);
    var fold = Answers.of(items);
    assertThat(kept.blocks()).isEqualTo(fold.blocks());
    assertThat(kept.locks(s.id(), 0, items.size())).isEqualTo(fold.locks(s.id(), 0, items.size()));
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings().ofMaxLength(24);
  }

  @Property
  void anActionRequestNamesItsActionAndSurface(
      @ForAll("names") String name, @ForAll("names") String surface) {
    var request =
        GenUi.request(
            new Signal.Acted(surface, "go", name, new Json.Obj(Map.of("x", new Json.Str(name)))),
            "2026-12-08T10:00:00Z");
    assertThat(GenUi.acted(request)).contains(new GenUi.Action(name, surface));
  }

  @Example
  void wordsThatAreNoActionNameNone() {
    assertThat(GenUi.acted("Go on")).isEmpty();
    assertThat(GenUi.acted("UI action \"x\" on surface y:\nno json")).isEmpty();
  }

  @Example
  void theLocksOfAPartAreThoseOfItsItems() {
    var items = List.of(reply(List.of("a")), action("a", "ok"), reply(List.of("a")));
    var answers = Answers.of(items);
    assertThat(answers.locks("s", 0, 0))
        .isEqualTo(Map.of(GenUi.prefix("s", 0) + 1, new Answers.Lock.Sent("ok")));
    assertThat(answers.locks("s", 1, 2)).isEmpty();
  }
}
