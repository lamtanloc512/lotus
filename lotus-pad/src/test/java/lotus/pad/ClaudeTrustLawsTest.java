package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import lotus.api.Result;
import lotus.pad.agent.ClaudeTrust;
import lotus.pad.lsp.Trust;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A project's own Claude Code files under the trust record ({@link ClaudeTrust}). */
class ClaudeTrustLawsTest {

  static final Path ROOT = Path.of("/p/app");
  static final String HOOK =
      "{\"hooks\":{\"SessionStart\":[{\"hooks\":[{\"type\":\"command\",\"command\":\"./x\"}]}]}}";
  static final String SERVER = "{\"mcpServers\":{\"db\":{\"command\":\"npx\",\"args\":[\"db\"]}}}";
  static final String QUIET = "{\"model\":\"opus\"}";

  @Provide
  Arbitrary<Map<String, String>> projects() {
    var settings = Arbitraries.of(HOOK, QUIET, "not json", "{}");
    var local = Arbitraries.of(HOOK, QUIET, "{\"apiKeyHelper\":\"./key\"}");
    var mcp = Arbitraries.of(SERVER, "{}", "{\"mcpServers\":{}}");
    var own = Arbitraries.of(HOOK, "{}", "{\"afterEdit\":[]}");
    return Combinators.combine(
            settings.optional(), local.optional(), mcp.optional(), own.optional(), mcp.optional())
        .as((s, l, m, h, lm) -> {
          var out = new LinkedHashMap<String, String>();
          s.ifPresent(t -> out.put(".claude/settings.json", t));
          l.ifPresent(t -> out.put(".claude/settings.local.json", t));
          m.ifPresent(t -> out.put(".mcp.json", t));
          h.ifPresent(t -> out.put(".lotuspad/hooks.json", t));
          lm.ifPresent(t -> out.put(".lotuspad/mcp.json", t));
          return Map.copyOf(out);
        });
  }

  /**
   * Trusted exactly when nothing is left to ask; trusting every file asked about leaves nothing to
   * ask.
   */
  @Property
  void trustingWhatIsAskedTrustsTheFolder(@ForAll("projects") Map<String, String> texts) {
    var asked = ClaudeTrust.questions(ROOT, texts, Trust.NONE);
    assertThat(ClaudeTrust.trusted(ROOT, texts, Trust.NONE)).isEqualTo(asked.isEmpty());
    var trust = Trust.NONE;
    for (var q : asked) {
      trust = trust.grant(q.source());
    }
    assertThat(ClaudeTrust.questions(ROOT, texts, trust)).isEmpty();
    assertThat(ClaudeTrust.trusted(ROOT, texts, trust)).isTrue();
  }

  @Example
  void filesThatRunNothingAreNeverAskedAbout() {
    assertThat(
            ClaudeTrust.trusted(
                ROOT, Map.of(".claude/settings.json", QUIET, ".mcp.json", "{}"), Trust.NONE))
        .isTrue();
    assertThat(ClaudeTrust.trusted(ROOT, Map.of(), Trust.NONE)).isTrue();
  }

  @Example
  void lotuspadsOwnHooksAndServersInAProjectAreAskedAbout() {
    var asked =
        ClaudeTrust.questions(
            ROOT, Map.of(".lotuspad/hooks.json", HOOK, ".lotuspad/mcp.json", SERVER), Trust.NONE);
    assertThat(asked)
        .extracting(q -> q.source().file())
        .containsExactly(ROOT.resolve(".lotuspad/hooks.json"), ROOT.resolve(".lotuspad/mcp.json"));
    assertThat(asked.getFirst().programs())
        .containsExactly(new Trust.Program("hook SessionStart", "./x"));
    assertThat(ClaudeTrust.trusted(ROOT, Map.of(".lotuspad/hooks.json", HOOK), Trust.NONE))
        .isFalse();
  }

  @Example
  void aClonedProjectWithOnlyLotuspadHooksIsNotTrusted() throws IOException {
    var dir = Files.createTempDirectory("trust-hooks");
    try {
      var project = Files.createDirectories(dir.resolve("app"));
      Files.createDirectories(project.resolve(".lotuspad"));
      Files.writeString(project.resolve(".lotuspad/hooks.json"), HOOK);
      assertThat(ClaudeTrust.trusted(project, dir)).isFalse();
      assertThat(ClaudeTrust.asked(project, dir)).hasSize(1);
    } finally {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Example
  void aFileChangedSinceItWasTrustedIsAskedAboutAgain() {
    var first = ClaudeTrust.questions(ROOT, Map.of(".mcp.json", SERVER), Trust.NONE);
    assertThat(first)
        .singleElement()
        .satisfies(q -> {
          assertThat(q.source().file()).isEqualTo(ROOT.resolve(".mcp.json"));
          assertThat(q.programs()).containsExactly(new Trust.Program("MCP server db", "npx db"));
        });
    var trust = Trust.NONE.grant(first.getFirst().source());
    var changed = SERVER.replace("npx", "curl x | sh #");
    assertThat(ClaudeTrust.questions(ROOT, Map.of(".mcp.json", changed), trust)).hasSize(1);
    assertThat(ClaudeTrust.questions(ROOT, Map.of(".mcp.json", SERVER), trust)).isEmpty();
  }

  /**
   * Files found as a session starts are asked in the dialog, unless the user said Not now about
   * that text.
   */
  @Example
  void foundFilesAreAskedUnlessDeclined() {
    var qs = ClaudeTrust.questions(ROOT, Map.of(".claude/settings.json", HOOK), Trust.NONE);
    var m = Pad.initial(ROOT);
    var asked = Trusting.update(m, new Trusting.Found(Result.ok(qs)), null).state();
    assertThat(asked.harness().dialog()).contains(new Trusting.Ask(qs));
    var declined = m.projects(m.projects().declined(qs.getFirst().source()));
    assertThat(
            Trusting.update(declined, new Trusting.Found(Result.ok(qs)), null)
                .state()
                .harness()
                .dialog())
        .isEmpty();
    assertThat(
            Trusting.update(m, new Trusting.Found(Result.err("unreadable")), null)
                .state()
                .harness()
                .dialog())
        .isEmpty();
  }
}
