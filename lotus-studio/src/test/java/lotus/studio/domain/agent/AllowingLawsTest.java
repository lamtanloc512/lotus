package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.Questions;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/**
 * Always Allow: the allowed list keeps its entries in order and gains each rule once, read back as
 * added; adding the same rules again changes nothing.
 */
class AllowingLawsTest {

  @Provide
  Arbitrary<List<String>> entries() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .withChars(' ', '*', ':', '/')
        .ofMinLength(1)
        .ofMaxLength(12)
        .map(String::strip)
        .filter(e -> !e.isEmpty())
        .list()
        .ofMaxSize(6);
  }

  @Property
  void theListKeepsItsEntriesAndGainsEachRuleOnce(
      @ForAll("entries") List<String> kept, @ForAll("entries") List<String> rules) {
    var list = String.join(", ", kept);
    var before = Working.list(list);
    var read = Working.list(Allowing.with(list, rules));
    assertThat(read.subList(0, before.size())).isEqualTo(before);
    var added = read.subList(before.size(), read.size());
    assertThat(added).doesNotHaveDuplicates().allMatch(r -> !before.contains(r));
    assertThat(read).containsAll(rules);
  }

  @Property
  void addingTheSameRulesAgainChangesNothing(
      @ForAll("entries") List<String> kept, @ForAll("entries") List<String> rules) {
    var once = Allowing.with(String.join(", ", kept), rules);
    assertThat(Working.list(Allowing.with(once, rules))).isEqualTo(Working.list(once));
  }

  private static Session.Tool tool(String call, String name, String input) {
    return new Session.Tool(call, name, input, "", Session.ToolState.ASKING, "");
  }

  @Test
  void aCommandIsAllowedAsItRunsAndAQuestionOrAChainWithACommaIsNot() {
    var rules =
        Allowing.rules(
            List.of(
                tool("c1", "execute", "{\"command\": \"mvn   test\"}"),
                tool("c2", Questions.TOOL, "{}"),
                tool("c3", "execute", "{\"command\": \"echo a, b\"}"),
                tool("c4", "execute", "{\"command\": \"mvn test\"}")));
    assertThat(rules).containsExactly("mvn test");
  }
}
