package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import lotus.agent.Skills;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Assume;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** {@link NewParts}: a new part reads back as made, in its folder. */
class NewPartsLawsTest {

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings()
        .withChars("abcxyz019-_.")
        .ofMinLength(1)
        .ofMaxLength(12)
        .map(s -> "a" + s)
        .filter(s -> !s.contains(".."));
  }

  @Property
  void aNewPartReadsBackWithItsNameAndDescription(
      @ForAll("names") String name, @ForAll NewParts.Kind kind, @ForAll String description) {
    var text = NewParts.text(kind, name, description);
    var about = description.strip().replaceAll("\\s+", " ");
    var expected = about.isEmpty() ? "What " + name + " is for" : about;
    switch (kind) {
      case SKILL -> {
        var s = Skills.skill(name, "SKILL.md", text);
        assertThat(s.name()).isEqualTo(name);
        assertThat(s.description()).isEqualTo(expected);
      }
      case COMMAND -> assertThat(Skills.command(name, text).description()).isEqualTo(expected);
      case AGENT -> {
        var a = Skills.agent(name, text);
        assertThat(a.name()).isEqualTo(name);
        assertThat(a.description()).isEqualTo(expected);
      }
    }
  }

  @Property
  void aPartsFileStaysInItsFolder(@ForAll("names") String name, @ForAll NewParts.Kind kind) {
    var base = Path.of("/home/me/.lotuspad");
    var file = NewParts.file(kind, base, name);
    assertThat(file.normalize()).isEqualTo(file);
    assertThat(file.startsWith(base.resolve(kind.folder))).isTrue();
  }

  @Property
  void aDraftsPromptNamesItsFileAndHoldsTheWishVerbatim(
      @ForAll("names") String name, @ForAll NewParts.Kind kind, @ForAll String wish) {
    var file = NewParts.file(kind, Path.of("/home/me/project/.claude"), name);
    var prompt = NewParts.prompt(kind, name, file, wish);
    assertThat(prompt).contains(file.toString()).contains(wish).contains("one file only");
  }

  @Property
  void aDraftsPromptGivesTheRulesOfItsKind(
      @ForAll("names") String name, @ForAll NewParts.Kind kind, @ForAll String wish) {
    Assume.that(!wish.contains("$ARGUMENTS") && !wish.contains("tools:"));
    var prompt = NewParts.prompt(kind, name, NewParts.file(kind, Path.of("/b"), name), wish);
    switch (kind) {
      case SKILL ->
          assertThat(prompt)
              .contains("SKILL.md", "name: " + name, "description:", "when to use it")
              .doesNotContain("$ARGUMENTS", "tools:");
      case COMMAND ->
          assertThat(prompt).contains("/" + name, "$ARGUMENTS").doesNotContain("tools:");
      case AGENT ->
          assertThat(prompt)
              .contains("name: " + name, "description:", "tools:", "model:")
              .doesNotContain("$ARGUMENTS");
    }
  }
}
