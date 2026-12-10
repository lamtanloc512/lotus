package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The trust question's laws: a file is asked about once, its newest text in its place; a text
 * answered Not now is never asked again; answering takes exactly the files answered away.
 */
class TrustingLawsTest {

  @Provide
  Arbitrary<Trust.Question> questions() {
    var file = Arbitraries.of("a", "b", "c").map(n -> Path.of("/p", n, ".lotuspad/servers.json"));
    var text = Arbitraries.of("{\"java\":{\"command\":[\"x\"]}}", "{\"go\":{\"command\":[\"y\"]}}");
    return Combinators.combine(file, text)
        .as((f, t) ->
            new Trust.Question(Trust.Source.of(f, t), List.of(new Trust.Program("java", t))));
  }

  @Provide
  Arbitrary<List<Trust.Question>> lists() {
    return questions().list().ofMaxSize(8);
  }

  private static Trusting asked(List<Trust.Question> qs) {
    var t = Trusting.NONE;
    for (var q : qs) {
      t = t.ask(q);
    }
    return t;
  }

  @Property
  void eachFileIsAskedOnceWithItsNewestText(@ForAll("lists") List<Trust.Question> qs) {
    var t = asked(qs);
    assertThat(t.asked().stream().map(q -> q.source().file()).distinct().count())
        .isEqualTo(t.asked().size());
    for (var q : t.asked()) {
      var last =
          qs.stream().filter(x -> x.source().file().equals(q.source().file())).toList().getLast();
      assertThat(q).isEqualTo(last);
    }
  }

  @Property
  void aTextAnsweredNotNowIsNeverAskedAgain(
      @ForAll("questions") Trust.Question q, @ForAll("lists") List<Trust.Question> more) {
    var t = Trusting.NONE.ask(q).decline(List.of(q));
    assertThat(t.open()).isFalse();
    for (var m : more) {
      t = t.ask(m);
    }
    assertThat(t.ask(q).asked()).doesNotContain(q);
  }

  @Property
  void answeringTakesExactlyTheFilesAnsweredAway(
      @ForAll("lists") List<Trust.Question> qs, @ForAll("questions") Trust.Question answer) {
    var t = asked(qs);
    var left = t.answered(List.of(answer));
    assertThat(left.asked())
        .noneMatch(q -> q.source().file().equals(answer.source().file()))
        .containsAll(
            t.asked().stream()
                .filter(q -> !q.source().file().equals(answer.source().file()))
                .toList());
  }
}
