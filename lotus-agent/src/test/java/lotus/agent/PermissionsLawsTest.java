package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Rules by tool and path: "always allow" allows that call, and no rule reaches past its kind or the
 * folder.
 */
class PermissionsLawsTest {

  @Provide
  Arbitrary<Permissions.Call> calls() {
    var segment =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withChars('.', '-', '_', '*', '?')
            .ofMinLength(1)
            .ofMaxLength(8)
            .filter(s -> !s.equals(".") && !s.equals(".."));
    var path = segment.list().ofMinSize(1).ofMaxSize(4).map(l -> String.join("/", l));
    var host =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .ofMinLength(1)
            .ofMaxLength(8)
            .list()
            .ofMinSize(1)
            .ofMaxSize(3)
            .map(l -> String.join(".", l));
    var command = Arbitraries.of("mvn test", "git status", "npm run build", "ls -la src");
    return Arbitraries.oneOf(
        command.map(c -> new Permissions.Call("execute", c, "", "")),
        Combinators.combine(Arbitraries.of(Permissions.EDITS), path)
            .as((t, p) -> new Permissions.Call(t, "", p, "")),
        host.map(h -> new Permissions.Call("web_fetch", "", "", "https://" + h + "/page")));
  }

  @Property(tries = 500)
  void alwaysAllowAllowsThatCall(@ForAll("calls") Permissions.Call call) {
    var rule = Permissions.ruleFor(call);
    assertThat(rule).isPresent();
    assertThat(Permissions.allowed(List.of(rule.get()), call)).isTrue();
  }

  @Property(tries = 300)
  void noRuleRunsACommandOutsideTheSandbox(
      @ForAll("calls") Permissions.Call other,
      @ForAll("anyRules") List<String> rules,
      @ForAll("commandLines") String command) {
    var outside = new Permissions.Call(Permissions.OUTSIDE_SANDBOX, command, "", "");
    var all = new ArrayList<>(rules);
    Permissions.ruleFor(other).ifPresent(all::add);
    all.addAll(List.of("*", "tool:*", command));
    assertThat(Permissions.allowed(all, outside)).isFalse();
    assertThat(Permissions.ruleFor(outside)).isEmpty();
  }

  @Provide
  Arbitrary<List<String>> anyRules() {
    return Arbitraries.of("*", "tool:*", "tool:execute_outside_sandbox", "touch *", "edit:**")
        .list()
        .ofMaxSize(4);
  }

  @Provide
  Arbitrary<String> commandLines() {
    return Arbitraries.of("touch ~/x", "mvn test", "rm -rf build", "git push");
  }

  @Property(tries = 500)
  void aRuleNeverReachesAnotherKind(
      @ForAll("calls") Permissions.Call a, @ForAll("calls") Permissions.Call b) {
    var rule = Permissions.ruleFor(a).orElseThrow();
    boolean sameKind =
        a.tool().equals(b.tool())
            || Permissions.EDITS.contains(a.tool()) && Permissions.EDITS.contains(b.tool());
    if (!sameKind) {
      assertThat(Permissions.allowed(List.of(rule), b)).isFalse();
    }
  }

  @Example
  void globsAndTheFolder() {
    var rules = List.of("edit:src/**", "edit:*.md", "fetch:*.python.org", "git *");
    assertThat(
            Permissions.allowed(rules, new Permissions.Call("edit_file", "", "src/a/B.java", "")))
        .isTrue();
    assertThat(Permissions.allowed(rules, new Permissions.Call("write_file", "", "README.md", "")))
        .isTrue();
    assertThat(
            Permissions.allowed(
                rules, new Permissions.Call("write_file", "", "docs/README.md", "")))
        .isFalse();
    assertThat(
            Permissions.allowed(
                rules, new Permissions.Call("edit_file", "", "src/../../etc/passwd", "")))
        .isFalse();
    assertThat(Permissions.allowed(rules, new Permissions.Call("edit_file", "", "/etc/passwd", "")))
        .isFalse();
    assertThat(
            Permissions.allowed(
                rules, new Permissions.Call("web_fetch", "", "", "https://docs.python.org/3/")))
        .isTrue();
    assertThat(
            Permissions.allowed(
                rules, new Permissions.Call("web_fetch", "", "", "https://python.org/")))
        .isFalse();
    assertThat(Permissions.allowed(rules, new Permissions.Call("execute", "git log", "", "")))
        .isTrue();
    assertThat(
            Permissions.allowed(
                List.of("*"), new Permissions.Call("web_fetch", "", "", "https://x.org/")))
        .isFalse();
    assertThat(Permissions.allowed(List.of("*"), new Permissions.Call("edit_file", "", "a", "")))
        .isFalse();
    assertThat(Permissions.ruleFor(new Permissions.Call("execute", "echo $(id)", "", "")))
        .isEmpty();
    assertThat(Permissions.Call.of("edit_file", "{\"path\":\"a.txt\",\"old_string\":\"x\"}").path())
        .isEqualTo("a.txt");
  }
}
