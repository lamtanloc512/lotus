package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The folder panel's parts fold one at a time, and Other Projects lists the projects but this. */
class PanelSectionsLawsTest {

  @Property
  void foldingAPartTwiceLeavesEveryPartAsItWas(
      @ForAll boolean working,
      @ForAll boolean root,
      @ForAll boolean others,
      @ForAll Panel.Section which) {
    var s = new Panel.Sections(working, root, others);
    assertThat(s.folded(which).folded(which)).isEqualTo(s);
  }

  @Property
  void foldingOnePartLeavesTheOthers(
      @ForAll boolean working,
      @ForAll boolean root,
      @ForAll boolean others,
      @ForAll Panel.Section which) {
    var s = new Panel.Sections(working, root, others);
    var after = s.folded(which);
    for (var other : Panel.Section.values()) {
      assertThat(after.open(other)).isEqualTo(other == which ? !s.open(other) : s.open(other));
    }
  }

  @Property
  void otherProjectsKeepTheOrderAndLeaveOutTheOpenOne(
      @ForAll("projects") List<Path> projects, @ForAll("index") int at) {
    var open =
        projects.isEmpty()
            ? Optional.<Path>empty()
            : Optional.of(projects.get(at % projects.size()));
    var others = PanelRules.others(projects, Optional.empty(), open);
    assertThat(others).doesNotHaveDuplicates();
    open.ifPresent(o -> assertThat(others).doesNotContain(o));
    var expected =
        projects.stream().filter(p -> open.map(o -> !o.equals(p)).orElse(true)).distinct().toList();
    assertThat(others).isEqualTo(expected);
  }

  @Property
  void withNoFolderOpenEveryProjectIsOther(@ForAll("projects") List<Path> projects) {
    assertThat(PanelRules.others(projects, Optional.empty(), Optional.empty()))
        .isEqualTo(projects.stream().distinct().toList());
  }

  @Property
  void aWorktreeLeavesOutTheProjectGitNamesItsOwner(@ForAll("projects") List<Path> projects) {
    if (projects.isEmpty()) {
      return;
    }
    var owner = projects.getFirst();
    var worktree = Path.of("/elsewhere/worktree").toAbsolutePath();
    assertThat(PanelRules.others(projects, Optional.of(owner), Optional.of(worktree)))
        .doesNotContain(owner);
  }

  @Provide
  Arbitrary<List<Path>> projects() {
    return Arbitraries.of("a", "b", "c", "d", "e")
        .map(n -> Path.of("/p", n).toAbsolutePath())
        .list()
        .ofMaxSize(6);
  }

  @Provide
  Arbitrary<Integer> index() {
    return Arbitraries.integers().between(0, 100);
  }
}
