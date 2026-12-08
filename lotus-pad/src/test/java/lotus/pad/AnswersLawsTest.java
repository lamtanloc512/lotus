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
import net.jqwik.api.Tuple;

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

  private static String request(String surface, String name) {
    return GenUi.request(
        new Signal.Acted(surface, "go", name, new Json.Obj(Map.of())), "2026-12-08T10:00:00Z");
  }

  private static Session.Item action(String surface, String name) {
    return new Session.User(request(surface, name));
  }

  private static Session.Item steered(String surface, String name) {
    return new Session.Steer("s", request(surface, name), false);
  }

  private static Session.Item plain(String kind) {
    return switch (kind) {
      case "user" -> new Session.User("Go on");
      case "reply" -> new Session.Reply("b", "Plain words.");
      case "steer" -> new Session.Steer("s", "Also this", true);
      default -> new Session.Thought("t", "Hmm");
    };
  }

  /** One item; each a new instance, as a session makes them. */
  @Provide
  Arbitrary<Session.Item> item() {
    var surface = Arbitraries.of(SURFACES);
    var name = Arbitraries.of("ok", "skip", "pick");
    return Arbitraries.oneOf(
        surface.list().ofMinSize(1).ofMaxSize(2).map(AnswersLawsTest::reply),
        Combinators.combine(surface, name).as(AnswersLawsTest::action),
        Combinators.combine(surface, name).as(AnswersLawsTest::steered),
        Arbitraries.of("user", "reply", "steer", "thought").map(AnswersLawsTest::plain));
  }

  @Provide
  Arbitrary<List<Session.Item>> items() {
    return item().list().ofMaxSize(16);
  }

  @Provide
  Arbitrary<List<String>> waiting() {
    var surface = Arbitraries.of(SURFACES);
    var name = Arbitraries.of("ok", "skip", "pick");
    return Arbitraries.oneOf(
            Combinators.combine(surface, name).as(AnswersLawsTest::request),
            Arbitraries.just("Plain words"))
        .list()
        .ofMaxSize(2);
  }

  /** The action on item {@code text} when it is a user message or a steer that is one. */
  private static Optional<GenUi.Action> actionOf(Session.Item item) {
    return switch (item) {
      case Session.User(var text) -> GenUi.acted(text);
      case Session.Steer st -> GenUi.acted(st.text());
      default -> Optional.empty();
    };
  }

  /**
   * What block {@code b} takes as the items say, read the long way: the first action on its surface
   * after it answers it, unless another block of its surface stands between.
   */
  private static Answers.Lock expected(
      List<Session.Item> items, List<String> waiting, List<Answers.Block> blocks, Answers.Block b) {
    var next =
        blocks.stream()
            .filter(o -> o.surface().equals(b.surface()) && o.spot().compareTo(b.spot()) > 0)
            .findFirst();
    var acts = new ArrayList<Map.Entry<Integer, GenUi.Action>>();
    for (int i = b.spot().at() + 1; i < items.size(); i++) {
      int at = i;
      actionOf(items.get(i)).ifPresent(a -> acts.add(Map.entry(at, a)));
    }
    for (var w : waiting) {
      GenUi.acted(w).ifPresent(a -> acts.add(Map.entry(Integer.MAX_VALUE, a)));
    }
    var first = acts.stream().filter(e -> e.getValue().surface().equals(b.surface())).findFirst();
    if (first.isPresent()) {
      return next.isEmpty() || next.get().spot().at() > first.get().getKey()
          ? new Answers.Lock.Sent(first.get().getValue().name())
          : new Answers.Lock.Stale();
    }
    return next.isPresent() ? new Answers.Lock.Stale() : new Answers.Lock.Live();
  }

  @Property
  void aBlockIsSentByTheFirstActionOnItsSurfaceWithNoBlockOfItBetween(
      @ForAll("items") List<Session.Item> items, @ForAll("waiting") List<String> waiting) {
    var answers = Answers.of(items, waiting);
    var blocks = answers.blocks();
    for (var b : blocks) {
      assertThat(answers.lock(b)).isEqualTo(expected(items, waiting, blocks, b));
    }
  }

  @Property
  void aRequestWaitingCountsAsSentAfterTheLastItem(
      @ForAll("items") List<Session.Item> items, @ForAll("waiting") List<String> waiting) {
    var sent = new ArrayList<>(items);
    waiting.forEach(w -> sent.add(new Session.User(w)));
    var after = Answers.of(sent);
    var before = Answers.of(items, waiting);
    for (var b : before.blocks()) {
      assertThat(before.lock(b)).isEqualTo(after.lock(b));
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
        assertThat(is).isEqualTo(was);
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

  /** A change between two frames of a session, as a session makes them. */
  sealed interface Edit {
    /** An item added at the end. */
    record Append(Session.Item item) implements Edit {}

    /** The reply that may still grow (last, or before the steers at the end) given more text. */
    record Grow(String more) implements Edit {}

    /** An item that is no user message, steer or reply, at {@code at}, made anew. */
    record Touch(int at) implements Edit {}

    /** A summary put in at {@code at}. */
    record Summarize(int at) implements Edit {}

    /** The steers at the end read by the model. */
    record Deliver() implements Edit {}

    /** The steer at the end taken back. */
    record TakeBack() implements Edit {}

    /** The requests waiting to be sent, now {@code waiting}. */
    record Wait(List<String> waiting) implements Edit {}
  }

  @Provide
  Arbitrary<List<Edit>> edits() {
    var surface = Arbitraries.of(SURFACES);
    var cut = block("a");
    Arbitrary<Edit> edit =
        Arbitraries.frequencyOf(
            Tuple.of(4, item().map(Edit.Append::new)),
            Tuple.of(
                3,
                Arbitraries.oneOf(
                        surface.map(AnswersLawsTest::block),
                        Arbitraries.just(" more words"),
                        Arbitraries.integers()
                            .between(8, cut.length() - 1)
                            .map(n -> "\n\n" + cut.substring(0, n)))
                    .map(Edit.Grow::new)),
            Tuple.of(2, Arbitraries.integers().between(0, 30).map(Edit.Touch::new)),
            Tuple.of(1, Arbitraries.integers().between(0, 30).map(Edit.Summarize::new)),
            Tuple.of(1, Arbitraries.just(new Edit.Deliver())),
            Tuple.of(1, Arbitraries.just(new Edit.TakeBack())),
            Tuple.of(1, waiting().map(Edit.Wait::new)));
    return edit.list().ofMaxSize(30);
  }

  private static int growing(List<Session.Item> items) {
    int at = items.size();
    while (at > 0 && items.get(at - 1) instanceof Session.Steer) {
      at--;
    }
    return at > 0 && items.get(at - 1) instanceof Session.Reply ? at - 1 : -1;
  }

  private static List<String> apply(Edit e, List<Session.Item> items, List<String> waiting) {
    switch (e) {
      case Edit.Append(var item) -> items.add(item);
      case Edit.Grow(var more) -> {
        int at = growing(items);
        if (at >= 0) {
          var r = (Session.Reply) items.get(at);
          items.set(at, new Session.Reply(r.block(), r.text() + more));
        }
      }
      case Edit.Touch(var at) -> {
        if (at < items.size()
            && !(items.get(at) instanceof Session.User
                || items.get(at) instanceof Session.Steer
                || items.get(at) instanceof Session.Reply)) {
          items.set(at, new Session.Thought("t", "Hmm, " + at));
        }
      }
      case Edit.Summarize(var at) ->
          items.add(Math.min(at, items.size()), new Session.Summary("s"));
      case Edit.Deliver() -> {
        for (int i = items.size() - 1; i >= 0 && items.get(i) instanceof Session.Steer st; i--) {
          items.set(i, new Session.Steer(st.id(), st.text(), true));
        }
      }
      case Edit.TakeBack() -> {
        if (!items.isEmpty() && items.getLast() instanceof Session.Steer) {
          items.removeLast();
        }
      }
      case Edit.Wait(var next) -> {
        return next;
      }
    }
    return waiting;
  }

  /**
   * A session's answers as kept from frame to frame are the fold of its items and waiting requests,
   * whatever edits a session makes between frames: items appended, the last reply growing (also
   * while steers wait after it), other items changed anywhere, summaries put in anywhere, steers
   * read or taken back, requests waiting. Two calls whose answers have equal keys lock alike.
   */
  @Property
  void theKeptFoldIsTheFold(
      @ForAll("items") List<Session.Item> start, @ForAll("edits") List<Edit> edits) {
    var id = UUID.randomUUID().toString();
    var items = new ArrayList<>(start);
    List<String> waiting = List.of();
    var was = check(id, items, waiting);
    for (var e : edits) {
      waiting = apply(e, items, waiting);
      var is = check(id, items, waiting);
      if (is.key().equals(was.key())) {
        assertThat(is.locks(id, 0, items.size())).isEqualTo(was.locks(id, 0, items.size()));
        assertThat(is.blocks()).isEqualTo(was.blocks());
      }
      was = is;
    }
  }

  private static Answers check(String id, List<Session.Item> items, List<String> waiting) {
    var start = Session.start(id, Session.Mode.ASK);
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
    var kept = Answers.of(s, waiting);
    var fold = Answers.of(items, waiting);
    assertThat(kept.blocks()).isEqualTo(fold.blocks());
    for (var b : fold.blocks()) {
      assertThat(kept.lock(b)).as("%s", b).isEqualTo(fold.lock(b));
    }
    assertThat(kept.locks(s.id(), 0, items.size())).isEqualTo(fold.locks(s.id(), 0, items.size()));
    return kept;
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

  @Example
  void eachQuestionOnOneSurfaceKeepsItsOwnAnswer() {
    var items =
        List.of(
            reply(List.of("main")),
            action("main", "yes"),
            reply(List.of("main")),
            action("main", "no"));
    var answers = Answers.of(items);
    var blocks = answers.blocks();
    assertThat(answers.lock(blocks.get(0))).isEqualTo(new Answers.Lock.Sent("yes"));
    assertThat(answers.lock(blocks.get(1))).isEqualTo(new Answers.Lock.Sent("no"));
  }

  @Example
  void aBlockDrawnAgainBeforeTheAnswerIsStale() {
    var items = List.of(reply(List.of("main")), reply(List.of("main")), action("main", "ok"));
    var answers = Answers.of(items);
    var blocks = answers.blocks();
    assertThat(answers.lock(blocks.get(0))).isEqualTo(new Answers.Lock.Stale());
    assertThat(answers.lock(blocks.get(1))).isEqualTo(new Answers.Lock.Sent("ok"));
  }

  @Example
  void anActionSteeredInOrWaitingAnswersItsBlock() {
    var items = List.<Session.Item>of(reply(List.of("main")), steered("main", "ok"));
    var answers = Answers.of(items);
    assertThat(answers.lock(answers.blocks().getFirst())).isEqualTo(new Answers.Lock.Sent("ok"));

    var waiting = Answers.of(List.of(reply(List.of("main"))), List.of(request("main", "ok")));
    assertThat(waiting.lock(waiting.blocks().getFirst())).isEqualTo(new Answers.Lock.Sent("ok"));
  }

  @Example
  void aBlockCutShortIsAnsweredToo() {
    var whole = block("main");
    var cut = whole.substring(0, whole.indexOf("}]}") + 2);
    var items =
        List.<Session.Item>of(new Session.Reply("b", "Here:\n\n" + cut), action("main", "ok"));
    var answers = Answers.of(items);
    assertThat(answers.blocks()).hasSize(1);
    assertThat(answers.lock(answers.blocks().getFirst())).isEqualTo(new Answers.Lock.Sent("ok"));
  }
}
