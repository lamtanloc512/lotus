package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.scope.McpProbe;
import lotus.agent.setup.McpScope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The add dialog's machine: answers count only for their attempt, and secrets do not linger. */
class McpFormLawsTest {

  @Provide
  Arbitrary<McpForm.Msg> edit() {
    return Arbitraries.oneOf(
        Arbitraries.strings().alpha().ofMaxLength(6).map(McpForm.Name::new),
        Arbitraries.strings().alpha().ofMaxLength(6).map(McpForm.Command::new),
        Arbitraries.strings().alpha().ofMaxLength(6).map(McpForm.Args::new),
        Arbitraries.of(McpDraft.Transport.values()).map(McpForm.Transport::new),
        Arbitraries.of(McpScope.values()).map(McpForm.Scope::new),
        Arbitraries.just(new McpForm.AddRow()),
        Arbitraries.integers().between(0, 2).map(McpForm.RemoveRow::new));
  }

  @Provide
  Arbitrary<McpProbe.Outcome> outcome() {
    return Arbitraries.oneOf(
        Arbitraries.strings().alpha().list().ofMaxSize(3).map(McpProbe.Outcome.Connected::new),
        Arbitraries.strings()
            .alpha()
            .ofMinLength(1)
            .map(e -> new McpProbe.Outcome.Failed(e, List.of())));
  }

  private static McpForm.Open testing(int attempt) {
    return McpForm.Open.EMPTY
        .edited(McpDraft.EMPTY.name("gh").command("npx"), "")
        .phase(new McpForm.Phase.Testing(attempt));
  }

  @Property
  void anAnswerForAnotherAttemptChangesNothing(
      @ForAll("outcome") McpProbe.Outcome outcome, @ForAll int other) {
    var o = testing(1);
    var answered =
        McpForm.step(
            new McpForm.Open(o.draft(), "", o.phase(), 1, "k", "", false),
            new McpForm.Probed(other == 1 ? 2 : other, outcome));
    assertThat(answered.phase()).isEqualTo(o.phase());
  }

  @Property
  void anEditWhileTestingDropsTheAnswer(
      @ForAll("edit") McpForm.Msg edit, @ForAll("outcome") McpProbe.Outcome outcome) {
    var o =
        new McpForm.Open(testing(3).draft(), "", new McpForm.Phase.Testing(3), 3, "k", "", false);
    var edited = McpForm.step(o, edit);
    assertThat(edited.testing()).isFalse();
    assertThat(McpForm.step(edited, new McpForm.Probed(3, outcome))).isEqualTo(edited);
  }

  @Property
  void aPastedSecretIsNeverLeftInThePasteField(
      @ForAll("secret") String secret, @ForAll("key") String key) {
    var line = key + "_TOKEN=" + secret + " npx -y some-mcp";
    var o = McpForm.step(McpForm.Open.EMPTY, new McpForm.Paste(line));
    assertThat(o.paste()).doesNotContain(secret);
    assertThat(o.draft().rows()).anySatisfy(r -> assertThat(r.secret()).isTrue());
  }

  @Provide
  Arbitrary<String> secret() {
    return Arbitraries.strings().withChars("abcdef0123456789").ofMinLength(8).ofMaxLength(30);
  }

  @Provide
  Arbitrary<String> key() {
    return Arbitraries.strings().withChars("ABCXYZ").ofMinLength(1).ofMaxLength(6);
  }
}
