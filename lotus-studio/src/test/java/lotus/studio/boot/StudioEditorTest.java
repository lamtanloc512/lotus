package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The editor end to end, headless, on a real folder: picking a file in the panel opens it in a tab,
 * typing edits it, ⌘S writes it, ⌘W on unsaved edits asks before closing, and a Java file is
 * coloured in the worn look, recoloured when another is worn.
 */
@QuarkusTest
class StudioEditorTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path project;
  private Path notes;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    project = Files.createTempDirectory("studio-editor").toRealPath();
    notes = project.resolve("notes.txt");
    Files.writeString(notes, "hello\n");
  }

  @AfterEach
  void clean() throws IOException {
    delete(project);
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> opened() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new FilesMessage.Select(notes))
        .settle();
  }

  @Test
  void pickingAFileOpensItAndTypingThenSavingWritesIt() throws IOException {
    var app = opened();
    assertThat(app.state().editors().shown()).contains(notes);
    assertThat(app.dump()).contains("hello");
    app.type("Hi ").settle();
    assertThat(app.state().editors().current().orElseThrow().dirty()).isTrue();
    app.key("mod-s").settle();
    assertThat(Files.readString(notes)).isEqualTo("Hi hello\n");
    assertThat(app.state().editors().current().orElseThrow().dirty()).isFalse();
  }

  @Test
  void closingUnsavedEditsAsksFirst() throws IOException {
    var app = opened();
    app.type("x").settle().key("mod-w").settle();
    assertThat(app.state().editors().asking()).contains(notes);
    assertThat(app.dump()).contains("Save the changes you made to notes.txt?");
    app.key("escape").settle();
    assertThat(app.state().editors().tabs()).hasSize(1);
    assertThat(app.state().editors().asking()).isEmpty();
    assertThat(Files.readString(notes)).isEqualTo("hello\n");
    app.key("mod-w").settle().clickOn("Don't Save").settle();
    assertThat(app.state().editors().tabs()).isEmpty();
    assertThat(Files.readString(notes)).isEqualTo("hello\n");
  }

  @Test
  void aJavaFileIsColouredInTheWornLookAndRecolouredByAnother() throws IOException {
    var main = project.resolve("Main.java");
    Files.writeString(main, "public class Main {\n\tint x;\n}\n");
    var app = opened().send(new FilesMessage.Select(main)).settle();
    app.send(new ThemeMessage.Show())
        .settle()
        .send(new ThemeMessage.Pick(new ThemeChoice.Bundled("light-modern")))
        .settle();
    assertThat(app.state().editors().current().orElseThrow().language().name()).isEqualTo("Java");
    var light = editor(app);
    assertThat(light.highlighter()).isNotSameAs(Highlighter.NONE);
    assertThat(light.indent().tabs()).isTrue();
    assertThat(light.syntax().quotes()).contains("\"");
    var lightKeyword = colourOf(light, "class");
    assertThat(lightKeyword)
        .isPresent()
        .isNotEqualTo(Optional.of(app.state().look().theme().foreground()));

    app.send(new ThemeMessage.Show())
        .settle()
        .send(new ThemeMessage.Pick(new ThemeChoice.Bundled("dark-modern")))
        .settle();
    var dark = editor(app);
    assertThat(dark.highlighter()).isNotSameAs(light.highlighter());
    assertThat(colourOf(dark, "class")).isPresent().isNotEqualTo(lightKeyword);
    assertThat(dark.style().background()).isEqualTo(app.state().look().syntax().background());
  }

  private static Node.Editor<?> editor(Headless<Studio, Message> app) {
    return app.overlay().editors().values().stream()
        .map(v -> v.box().content())
        .filter(n -> n instanceof Node.Editor<?>)
        .map(n -> (Node.Editor<?>) n)
        .filter(Node.Editor::lineNumbers)
        .findFirst()
        .orElseThrow();
  }

  /** The colour the editor's highlighter gives {@code word} in its first line, if any. */
  private static Optional<Color> colourOf(Node.Editor<?> editor, String word) {
    var line = editor.text().toString().lines().findFirst().orElseThrow();
    int at = line.indexOf(word);
    return editor.highlighter().line(line, Highlighter.START).tokens().stream()
        .filter(t -> t.start() <= at && at < t.end())
        .findFirst()
        .flatMap(t -> t.style().color());
  }
}
