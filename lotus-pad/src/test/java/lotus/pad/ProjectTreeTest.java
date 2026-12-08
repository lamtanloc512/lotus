package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Optional;
import lotus.api.Result;
import lotus.api.Rope;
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
  void filesShowTheKindTheyDeclare() {
    var app = app();
    assertThat(shape(app, pkg.resolve("Pad.java"))).isEqualTo(Tree.Shape.CLASS);
    assertThat(shape(app, pkg.resolve("Msg.java"))).isEqualTo(Tree.Shape.INTERFACE);
    assertThat(shape(app, pkg.resolve("Row.java"))).isEqualTo(Tree.Shape.RECORD);
    assertThat(shape(app, pkg.resolve("Shape.java"))).isEqualTo(Tree.Shape.ENUM);
    assertThat(shape(app, pkg.resolve("Shown.java"))).isEqualTo(Tree.Shape.ANNOTATION);
    assertThat(shape(app, pkg.resolve("Base.java"))).isEqualTo(Tree.Shape.ABSTRACT_CLASS);
    assertThat(shape(app, pkg.resolve("Main.kt"))).isEqualTo(Tree.Shape.OBJECT);
    assertThat(shape(app, module.resolve("src/test/java/lotus/pad/PadTest.java")))
        .isEqualTo(Tree.Shape.TEST);
    assertThat(shape(app, root.resolve("README.md"))).isEqualTo(Tree.Shape.PLAIN);
  }

  @Example
  void aFileThatChangesItsKindIsReadAgainWhenSaved() throws IOException {
    var app = app();
    var file = pkg.resolve("Pad.java");
    Files.writeString(file, "package lotus.pad;\n\ninterface Pad {}\n");
    Files.setLastModifiedTime(
        file, FileTime.fromMillis(Files.getLastModifiedTime(file).toMillis() + 5_000));
    app.send(new Pad.Saved(0, file, Rope.of(""), Result.ok(file))).settle();
    assertThat(shape(app, file)).isEqualTo(Tree.Shape.INTERFACE);
  }

  @Example
  void tabsShowTheirFilesPictureNotTheKind() {
    var dump = app().dump();
    int tabs = dump.indexOf("text \"Row.java\"");
    assertThat(dump.substring(0, tabs)).doesNotContain("icon type-");
    assertThat(dump).as("the folder panel keeps the kinds").contains("icon type-class");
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
