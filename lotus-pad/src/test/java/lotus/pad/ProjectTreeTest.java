package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.core.Headless;
import lotus.kit.Theme;
import lotus.render.SkiaText;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The folder panel read as a project (ADR 0091), headless. */
class ProjectTreeTest {

  private Path root;
  private Path module;
  private Path pkg;
  private SkiaText text;

  @BeforeTry
  void project() throws IOException {
    root = ProjectTreeShots.project();
    module = root.resolve("lotus-pad");
    pkg = module.resolve("src/main/java/lotus/pad");
    text = SkiaText.of(Theme.light().fonts().sans());
  }

  @AfterTry
  void close() {
    text.close();
  }

  private Headless<Pad.Model, Pad.Msg> app() {
    return ProjectTreeShots.opened(root, Theme.light(), text, ProjectTreeShots.env());
  }

  private static Optional<PadView.Row> row(Headless<Pad.Model, Pad.Msg> app, Path path) {
    return PadView.rows(app.state()).stream().filter(r -> r.path().equals(path)).findFirst();
  }

  private static Tree.Shape shape(Headless<Pad.Model, Pad.Msg> app, Path path) {
    return row(app, path).orElseThrow().shape();
  }

  @Example
  void theRootRowNamesTheFolderTheBuildAndThePath() {
    var app = app();
    var first = PadView.rows(app.state()).getFirst();
    assertThat(first.path()).isEqualTo(root);
    assertThat(first.shape()).isEqualTo(Tree.Shape.MODULE);
    assertThat(app.dump())
        .contains("text \"lotus-ui\"")
        .contains("text \"[lotus-parent]\"")
        .containsPattern("text \"\u2026[^\"]*\" .* keepEnd");
  }

  @Example
  void modulesRootsAndPackagesHaveTheirShapes() {
    var app = app();
    assertThat(shape(app, module)).isEqualTo(Tree.Shape.MODULE);
    assertThat(shape(app, module.resolve("src/main/java"))).isEqualTo(Tree.Shape.SOURCE_ROOT);
    assertThat(shape(app, module.resolve("src/test/java"))).isEqualTo(Tree.Shape.TEST_ROOT);
    assertThat(shape(app, module.resolve("src/main/resources")))
        .isEqualTo(Tree.Shape.RESOURCES_ROOT);
    assertThat(shape(app, root.resolve("docs"))).isEqualTo(Tree.Shape.PLAIN);
    assertThat(shape(app, pkg.resolve("files"))).isEqualTo(Tree.Shape.PACKAGE);
    assertThat(app.dump())
        .as("a module reads in the usual weight")
        .contains("text \"lotus-pad\"")
        .doesNotContain("weight=700");
  }

  @Example
  void aChainOfSingleFoldersIsOnePackageRow() {
    var app = app();
    var compact = row(app, pkg).orElseThrow();
    assertThat(compact.compact()).contains("lotus.pad");
    assertThat(row(app, pkg.getParent())).isEmpty();
    assertThat(app.dump()).contains("text \"lotus.pad\"");
    app.send(new Settings.Set("project_panel.compact_packages", "false")).settle();
    assertThat(row(app, pkg.getParent())).isPresent();
    assertThat(row(app, pkg).orElseThrow().compact()).isEmpty();
  }

  @Example
  void javaAndKotlinFilesShowTheirLanguagesPictureNotTheirKind() {
    var app = app();
    assertThat(shape(app, pkg.resolve("Pad.java"))).isEqualTo(Tree.Shape.PLAIN);
    assertThat(shape(app, pkg.resolve("Main.kt"))).isEqualTo(Tree.Shape.PLAIN);
    assertThat(app.dump()).doesNotContain("icon type-");
  }

  @Example
  void collapseAllLeavesTheProjectOpenAndExpandSelectedOpensWhatIsUnder() {
    var app = app();
    app.send(new Tree.CollapseAll()).settle();
    assertThat(app.state().expanded()).containsExactly(root);
    assertThat(PadView.rows(app.state())).extracting(PadView.Row::depth).containsOnly(0, 1);
    app.send(new Menus.PickOne(module, new Pad.Remembered()))
        .send(new Tree.ExpandSelected())
        .settle();
    assertThat(app.state().expanded())
        .contains(module, module.resolve("src/main/java"), pkg, module.resolve("src/test/java"));
    assertThat(row(app, pkg.resolve("Pad.java"))).isPresent();
  }

  @Example
  void theOptionsMenuTogglesHiddenFilesAndCompactPackages() throws IOException {
    Files.writeString(root.resolve(".env"), "A=1\n");
    var app = app();
    ProjectTreeShots.options(app);
    assertThat(app.dump()).contains("Show Hidden Files").contains("Compact Packages");
    app.press("Show Hidden Files").settle();
    assertThat(app.dump()).contains("text \".env\"");
  }
}
