package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.Optional;
import java.util.function.Predicate;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.FilePreview;
import lotus.studio.domain.agent.FilePreviewMessage;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.ui.agent.FilePreviewView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A file opened beside the chat in the Agent view (ADR 0140): pressing a changed file's chip opens
 * the panel on its diff, its tab switches to the file's text read from disk, and Close File Preview
 * or Close Tab closes it, the panel showing its Overview again.
 */
@QuarkusTest
class StudioFilePreviewTest {

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path root;

  @BeforeEach
  void folder() throws IOException {
    wipe(home.root());
    root = Files.createTempDirectory("preview").toRealPath();
    Files.createDirectories(root.resolve("src"));
    Files.writeString(root.resolve("src/Shop.java"), "class Shop {\n  int total;\n}\n");
  }

  @AfterEach
  void clean() throws IOException {
    wipe(root);
    wipe(home.root());
  }

  private static void wipe(Path dir) throws IOException {
    if (!Files.exists(dir)) {
      return;
    }
    try (var walk = Files.walk(dir)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** Studio on the folder in the Agent view, its session having changed src/Shop.java. */
  static Headless<Studio, Message> start(Program<Studio, Message> program, Path root) {
    return start(program, root, TextMeasurer.monospace(), Size.of(1500, 900));
  }

  private static Headless<Studio, Message> start(
      Program<Studio, Message> program, Path root, TextMeasurer text, Size size) {
    var app =
        Headless.start(program, size, text, Platform.MAC)
            .settle()
            .send(new FilesMessage.Open(root))
            .settle()
            .send(new WindowMessage.ShowAgent())
            .settle();
    var s = app.state().agent().session().ask("Add a total");
    s =
        Session.apply(
            s,
            new AgentEvent.FileChanged(
                "src/Shop.java", "class Shop {\n}\n", "class Shop {\n  int total;\n}\n"));
    s = Session.apply(s, new AgentEvent.Text("t1", "Added the total."));
    s = Session.apply(s, new AgentEvent.Finished("", false));
    var saved = new SavedSession(s, root.toString(), 0);
    return app.send(new AgentMessage.Loaded(Optional.of(root), s.id(), Result.ok(saved))).settle();
  }

  private static <S> Headless<S, Message> pressing(
      Headless<S, Message> app, Predicate<Message> test) {
    var box =
        find(app.measured().root(), test)
            .orElseThrow(() -> new AssertionError("nothing to press\n" + app.dump()));
    var at = box.bounds().center();
    return app.click(at.x(), at.y()).settle();
  }

  private static Optional<LayoutBox<Message>> find(
      LayoutBox<Message> box, Predicate<Message> test) {
    if (box.content() instanceof Node.Box<Message> b
        && b.handlers().stream()
            .anyMatch(h -> h instanceof Handler.OnPress<Message> p && test.test(p.message()))) {
      return Optional.of(box);
    }
    for (var c : box.children()) {
      var found = find(c, test);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  private static FilePreview preview(Headless<Studio, Message> app) {
    return app.state().agent().preview();
  }

  private static Headless<Studio, Message> opened(Headless<Studio, Message> app) {
    pressing(app, m -> m instanceof FilePreviewMessage.Open);
    assertThat(app.state().agent().right()).isTrue();
    assertThat(preview(app).shown()).contains("src/Shop.java");
    return app;
  }

  @Test
  void theChipOpensTheDiffAndTheTabShowsTheFilesText() {
    var app = opened(start(programs.get(), root));
    assertThat(app.dump()).contains("key=diff editor lines=4").contains("text \"+1\"");
    pressing(
        app, m -> m.equals(new FilePreviewMessage.Mode("src/Shop.java", FilePreview.Mode.FILE)));
    var read = (FilePreview.Read) preview(app).current().orElseThrow().body();
    var text = (Contents.Text) read.contents();
    assertThat(text.text().toString()).isEqualTo("class Shop {\n  int total;\n}\n");
    assertThat(read.marks()).hasSize(1);
    assertThat(app.dump()).contains("key=viewer-src/Shop.java editor lines=4");
  }

  @Test
  void theDiffShowsEachLinesOldAndNewNumbers() {
    var app = opened(start(programs.get(), root));
    var editor = editor(app.measured().root(), "@@").orElseThrow();
    assertThat(editor.text().toString())
        .isEqualTo("@@ −1 +1 @@\n1 1   class Shop {\n  2 +   int total;\n2 3   }");
  }

  @Test
  void aFileTheSessionDeletedIsShownAsDeleted() {
    var app = start(programs.get(), root);
    var id = app.state().agent().session().id();
    app.send(
            new AgentMessage.Event(
                id, new AgentEvent.FileChanged("src/Gone.java", "class Gone {}\n", "")))
        .settle();
    app.send(new FilePreviewMessage.Open("src/Gone.java", FilePreview.Mode.FILE)).settle();
    assertThat(preview(app).current().orElseThrow().body()).isEqualTo(new FilePreview.Missing());
    assertThat(app.dump()).contains("Deleted by the session").doesNotContain("could not be read");
  }

  private static Optional<Node.Editor<Message>> editor(LayoutBox<Message> box, String start) {
    if (box.content() instanceof Node.Editor<Message> e && e.text().toString().startsWith(start)) {
      return Optional.of(e);
    }
    for (var c : box.children()) {
      var found = editor(c, start);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  @Test
  void aStreamedWordReusesThePanelWhileItsFileIsTheSame() {
    var app = opened(start(programs.get(), root));
    app.frame().settle();
    var editButton = (Predicate<Message>) m -> m instanceof FilePreviewMessage.Edit;
    var before = find(app.measured().root(), editButton).orElseThrow().content();
    int built = FilePreviewView.built;
    var id = app.state().agent().session().id();
    app.send(new AgentMessage.Event(id, new AgentEvent.Text("live", "more words "))).settle();
    app.frame().settle();
    assertThat(FilePreviewView.built).as("no panel built again").isEqualTo(built);
    assertThat(find(app.measured().root(), editButton).orElseThrow().content()).isSameAs(before);
  }

  @Test
  void closeFilePreviewClosesItAndThePanelShowsItsOverview() {
    var app = opened(start(programs.get(), root));
    app.send(new CommandsMessage.Show()).settle();
    app.send(new CommandsMessage.Typed("Close File Preview")).settle();
    app.send(new CommandsMessage.Confirm()).settle();
    assertThat(preview(app).viewing()).isFalse();
    assertThat(preview(app).tabs()).isEmpty();
    assertThat(app.dump()).doesNotContain("key=viewer-").doesNotContain("key=diff editor");
  }

  @Test
  void closeTabClosesTheShownFileWhileOneIsShown() {
    var app = opened(start(programs.get(), root));
    int sessions = app.state().agent().sessions().size();
    app.key("mod-w").settle();
    assertThat(preview(app).viewing()).isFalse();
    assertThat(app.state().agent().sessions()).hasSize(sessions);
  }

  @Test
  void eachSessionKeepsItsOwnFiles() {
    var app = opened(start(programs.get(), root));
    var first = app.state().agent().session().id();
    app.send(new AgentMessage.NewSession()).settle();
    assertThat(preview(app).tabs()).isEmpty();
    assertThat(app.dump()).doesNotContain("key=diff editor");
    app.send(new AgentMessage.Select(first)).settle();
    assertThat(preview(app).shown()).contains("src/Shop.java");
  }

  /** With {@code -Dlotus.shots=dir}, the Agent view with a file beside the chat, light and dark. */
  @Test
  void shots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      for (var look : new String[] {"light-modern", "dark-modern"}) {
        var app = opened(start(program, root, text, Size.of(1600, 1000)));
        app.send(new ThemeMessage.Show()).settle();
        app.send(new ThemeMessage.Pick(new ThemeChoice.Bundled(look))).settle();
        app.send(new ThemeMessage.Confirm()).settle();
        app.advance(Duration.ofSeconds(1)).frame().settle();
        write(out, "studio-file-preview-diff-" + look, app, text);
        app.send(new FilePreviewMessage.Mode("src/Shop.java", FilePreview.Mode.FILE)).settle();
        app.advance(Duration.ofSeconds(1)).frame().settle();
        write(out, "studio-file-preview-file-" + look, app, text);
      }
    }
  }

  private static void write(Path dir, String name, Headless<Studio, Message> app, SkiaText text)
      throws IOException {
    var t = app.state().look().theme();
    var options = new RenderOptions(t.background(), t.foreground(), t.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
  }
}
