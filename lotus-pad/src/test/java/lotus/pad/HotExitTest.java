package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.files.Disk;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessPort;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Hot exit and autosave: the backup's text, keeping unsaved files at quit and opening them again.
 */
class HotExitTest {

  @Provide
  Arbitrary<List<HotExit.Kept>> kept() {
    var piece =
        Arbitraries.of(
            "a",
            " ",
            "\n",
            "\r\n",
            "doc LF 1 2 3 4\n",
            "é",
            "😀",
            "\t",
            "-1",
            "lotuspad-unsaved 2");
    var text = piece.list().ofMaxSize(12).map(l -> String.join("", l));
    var path =
        Arbitraries.of("/p/a.txt", "/p/dir with space/b.md", "/p/ünï/c 1.py")
            .map(Path::of)
            .optional(0.7);
    var one =
        Combinators.combine(
                path,
                text,
                text,
                Arbitraries.of(Disk.Eol.class),
                Arbitraries.integers().between(-3, 40),
                Arbitraries.of("UTF-8", "UTF-16LE", "Shift_JIS"))
            .as(HotExit.Kept::new);
    return one.list().ofMaxSize(5);
  }

  /** Law: decoding a backup gives back what was encoded. */
  @Property
  void aBackupReadsBackAsWritten(@ForAll("kept") List<HotExit.Kept> docs) {
    assertThat(HotExit.decode(HotExit.encode(docs))).isEqualTo(Result.ok(docs));
  }

  /**
   * Law: a backup cut short reads as an error or as the documents it still holds whole, never an
   * exception.
   */
  @Property
  void aBackupCutShortIsAnErrorOrItsWholeDocuments(
      @ForAll("kept") List<HotExit.Kept> docs, @ForAll double cut) {
    var text = HotExit.encode(docs);
    var shorter = text.substring(0, (int) (Math.abs(cut) % 1 * text.length()));
    var read = HotExit.decode(shorter);
    if (read instanceof Result.Ok<List<HotExit.Kept>> ok) {
      assertThat(docs.subList(0, ok.value().size())).isEqualTo(ok.value());
    }
  }

  @Property
  void anyTextReadsWithoutThrowing(@ForAll String text) {
    HotExit.decode(text);
    HotExit.decode(HotExit.HEADER + "\n" + text);
  }

  /** Law: the caret at an index names that index, its line and its column. */
  @Property
  void aCaretKnowsItsLineAndColumn(@ForAll("kept") List<HotExit.Kept> docs, @ForAll int index) {
    for (var k : docs) {
      var p = HotExit.at(k.text(), index);
      assertThat(p.index()).isBetween(0, k.text().length());
      var before = k.text().substring(0, p.index());
      assertThat(p.line()).isEqualTo(before.split("\n", -1).length);
      assertThat(p.column()).isEqualTo(p.index() - (before.lastIndexOf('\n') + 1) + 1);
    }
  }

  // ---- in the app -------------------------------------------------------------------------------

  /** Backups in memory, failing when told to. */
  static final class Memory implements HotExit.Backups {
    final Map<Path, String> kept = new HashMap<>();
    boolean failing;

    @Override
    public Optional<String> read(Path root) {
      return Optional.ofNullable(kept.get(root));
    }

    @Override
    public void write(Path root, String text) throws IOException {
      if (failing) {
        throw new IOException("the disk is full");
      }
      kept.put(root, text);
    }

    @Override
    public void clear(Path root) {
      kept.remove(root);
    }
  }

  private Path root;
  private final Memory backups = new Memory();
  private final AtomicInteger quits = new AtomicInteger();

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("hot-exit").toAbsolutePath().normalize();
    Files.writeString(root.resolve("a.txt"), "alpha\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      for (var p : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(Prefs.Saving saving) {
    var env =
        new Pad.Env(
            quits::incrementAndGet,
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            GitPort.NONE,
            ProcessPort.NONE,
            backups);
    return Headless.start(
            Lotuspad.program(
                root,
                Theme.light(),
                Optional.empty(),
                env,
                PadView.Chrome.PLAIN,
                Prefs.DEFAULT.saving(saving)),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private static List<String> texts(Headless<Pad.Model, Pad.Msg> app) {
    var out = new ArrayList<String>();
    for (var d : app.state().texts()) {
      out.add(d.name() + "=" + d.text() + (d.dirty() ? "*" : ""));
    }
    return out;
  }

  @Example
  void quittingKeepsUnsavedFilesAndTheNextLaunchOpensThemAgain() throws IOException {
    var app = pad(Prefs.Saving.NONE);
    app.doubleClick("a.txt").settle();
    app.key("end").type("!").settle();
    app.key("mod-n").settle();
    app.type("draft").settle();
    app.key("mod-n").settle(); // an empty untitled tab is not kept
    app.send(new Pad.Quit()).settle();
    assertThat(quits).hasValue(1); // no question asked
    assertThat(backups.kept).containsKey(root);
    assertThat(Files.readString(root.resolve("a.txt")))
        .isEqualTo("alpha\n"); // nothing written to the file

    var again = pad(Prefs.Saving.NONE);
    assertThat(texts(again)).containsExactly("a.txt=alpha!\n*", "Untitled 1=draft*");
    assertThat(again.state().texts().getFirst().caret().index()).isEqualTo(6);
    assertThat(backups.kept).isEmpty(); // forgotten once open again
    assertThat(again.dump()).contains("2 unsaved files are open again");
    again.send(new Pad.Show(0)).key("mod-s").settle();
    assertThat(Files.readString(root.resolve("a.txt"))).isEqualTo("alpha!\n");
  }

  @Example
  void aFileChangedOnDiskSinceStaysUnsavedAgainstItsNewText() throws IOException {
    var app = pad(Prefs.Saving.NONE);
    app.doubleClick("a.txt").settle();
    app.type("x").settle();
    app.send(new Pad.Quit()).settle();
    Files.writeString(root.resolve("a.txt"), "changed\n");
    var again = pad(Prefs.Saving.NONE);
    var d = again.state().texts().getFirst();
    assertThat(d.text().toString()).isEqualTo("xalpha\n");
    assertThat(d.saved().toString()).isEqualTo("changed\n");
  }

  @Example
  void withHotExitOffOrNothingUnsavedQuittingIsAsBefore() {
    var app = pad(Prefs.Saving.NONE.hotExit(false));
    app.doubleClick("a.txt").settle();
    app.type("x").settle();
    app.send(new Pad.Quit()).settle();
    assertThat(quits).hasValue(0);
    assertThat(app.state().quitArmed()).isTrue();
    assertThat(backups.kept).isEmpty();
    var clean = pad(Prefs.Saving.NONE);
    clean.send(new Pad.Quit()).settle();
    assertThat(quits).hasValue(1);
    assertThat(backups.kept).isEmpty();
  }

  @Example
  void aBackupThatCannotBeWrittenStopsTheQuitAndSaysSo() {
    backups.failing = true;
    var app = pad(Prefs.Saving.NONE);
    app.doubleClick("a.txt").settle();
    app.type("x").settle();
    app.send(new Pad.Quit()).settle();
    assertThat(quits).hasValue(0);
    assertThat(app.dump()).contains("Could not keep the unsaved files", "the disk is full");
    app.send(new Pad.Quit()).settle(); // the second ⌘Q quits without them
    assertThat(quits).hasValue(1);
  }

  @Example
  void autosaveWritesTheFileOnceTypingRests() throws IOException {
    var app = pad(Prefs.Saving.NONE.autosave(true).trim(true));
    app.doubleClick("a.txt").settle();
    app.type("a ").settle();
    app.advance(Duration.ofMillis(500)).settle();
    app.type("b ").settle();
    app.advance(Duration.ofMillis(700)).settle();
    assertThat(Files.readString(root.resolve("a.txt")))
        .isEqualTo("alpha\n"); // typing has not rested yet
    app.advance(Duration.ofMillis(400)).settle();
    assertThat(Files.readString(root.resolve("a.txt")))
        .isEqualTo("a b alpha\n"); // as it is: no trimming
    assertThat(app.state().texts().getFirst().dirty()).isFalse();
    // off: nothing is written
    var off = pad(Prefs.Saving.NONE);
    off.doubleClick("a.txt").settle();
    off.type("z").settle();
    off.advance(Duration.ofSeconds(3)).settle();
    assertThat(Files.readString(root.resolve("a.txt"))).isEqualTo("a b alpha\n");
  }
}
