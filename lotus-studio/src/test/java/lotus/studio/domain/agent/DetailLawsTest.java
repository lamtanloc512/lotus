package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneOffset;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/**
 * The detail of a Trajectory row: its key finds the item it was derived from at any depth, the Raw
 * pane holds the whole text a row cuts, and the Source pane names every field.
 */
class DetailLawsTest {

  private static Session session(List<Session.Item> items) {
    var s = Session.start("t", Session.Mode.AUTO);
    return new Session(s.id(), "", items, s.phase(), "", s.changes(), s.mode(), s.usage());
  }

  @Property(tries = 300)
  void everyRowsKeyFindsTheItemItWasDerivedFrom(@ForAll("transcripts") List<Session.Item> items) {
    var s = session(items);
    for (var row : Trajectory.fresh(items)) {
      var found = Detail.find(s, row.key());
      assertThat(found).isPresent();
      var parts = row.key().split("/");
      Session.Item expected = items.get(Integer.parseInt(parts[0]));
      for (int n = 1; n < parts.length; n++) {
        expected = ((Session.SubAgent) expected).session().items().get(Integer.parseInt(parts[n]));
      }
      assertThat(found.get().item()).isSameAs(expected);
    }
  }

  @net.jqwik.api.Provide
  net.jqwik.api.Arbitrary<List<Session.Item>> transcripts() {
    return TrajectoryFixtures.transcripts();
  }

  @Example
  void aKeyNoRowHasFindsNothing() {
    var s = session(List.of(new Session.User("hi")));
    assertThat(Detail.find(s, "1")).isEmpty();
    assertThat(Detail.find(s, "0/0")).isEmpty();
    assertThat(Detail.find(s, "x")).isEmpty();
    assertThat(Detail.find(s, "-1")).isEmpty();
  }

  @Property
  void rawHoldsTheWholeTextARowCuts(@ForAll("long") String text) {
    var reply = new Session.Reply("b", text);
    assertThat(Detail.raw(reply)).isEqualTo(text);
    var tool = new Session.Tool("c", "execute", text, "", Session.ToolState.DONE, "out");
    assertThat(Detail.raw(tool)).startsWith(text).endsWith("out");
  }

  @net.jqwik.api.Provide("long")
  net.jqwik.api.Arbitrary<String> longText() {
    return net.jqwik.api.Arbitraries.strings().ofMaxLength(900);
  }

  @Example
  void sourceNamesEveryField() {
    var tool =
        new Session.Tool(
            "c1", "execute", "{\"a\":1}", "src/A.java", Session.ToolState.FAILED, "boom\n");
    assertThat(Detail.source(tool))
        .contains("kind: \"tool\"", "call: \"c1\"", "name: \"execute\"", "input: \"{\\\"a\\\":1}\"")
        .contains("path: \"src/A.java\"", "state: \"failed\"", "output: \"boom\\n\"");
  }

  @Example
  void aModelCallsSummaryHasItsTimingsAndThroughput() {
    var call = new Session.Call(new AgentEvent.Call("r4", 10_600, 0, 58, 1_000, 3_330, 3_759));
    var facts =
        Detail.facts(new Detail.Found(call, new Session.Stamp(1_000, 3_760)), ZoneOffset.UTC);
    assertThat(facts)
        .extracting(Detail.Fact::label)
        .contains(
            "Request", "Tokens", "TTFT", "Generation", "Throughput", "Started", "Total duration");
    assertThat(facts)
        .contains(new Detail.Fact("TTFT", "2.33 s"), new Detail.Fact("Generation", "429 ms"));
    assertThat(facts).contains(new Detail.Fact("Started", "1970-01-01 00:00:01.000"));
  }
}
