package lotus.studio.application.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.editor.EditorHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.Entry;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.Jdk;
import lotus.studio.domain.files.Libraries.Lib;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.files.Peek;
import lotus.studio.domain.files.Shelf;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The panel's handler with {@link TreeFollowsListing}: a menu opens and any command closes it; a
 * new file is asked for by name, made, listed and opened; a rename moves the tabs; the Trash and a
 * delete ask first and the removed file's tab is read again; a listing is looked into and the
 * project's folder reads its libraries.
 */
class PanelHandlerTest {

  private final FilesHandler files = new FilesHandler();
  private final PanelHandler panel = new PanelHandler();
  private final TreeFollowsListing tree = new TreeFollowsListing();

  private static final Path ROOT = Path.of("/p").toAbsolutePath();
  private static final Path SRC = ROOT.resolve("src");
  private static final Path NOTES = SRC.resolve("notes.txt");
  private static final Anchor AT = new Anchor(10, 10, 0, 0, 0, 0);

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send m) {
            out.accept(m.message());
          }
        })
        .toList();
  }

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private Next<Studio, Message> send(Studio s, Message msg) {
    var next =
        switch (msg) {
          case PanelMessage m -> panel.update(s, m);
          case FilesMessage m -> files.update(s, m);
          case EditorMessage m -> new EditorHandler().update(s, m);
          default -> throw new IllegalArgumentException(msg.toString());
        };
    return tree.react(s, msg, next);
  }

  private Studio opened() {
    var s =
        send(Studio.initial(Settings.DEFAULT, false, Platform.MAC), new FilesMessage.Open(ROOT))
            .state();
    s = send(s, new FilesMessage.Listed(ROOT, Result.ok(List.of(new Entry(SRC, true))))).state();
    s = send(s, new FilesMessage.Toggle(SRC)).state();
    return send(s, new FilesMessage.Listed(SRC, Result.ok(List.of(new Entry(NOTES, false)))))
        .state();
  }

  @Example
  void aListingIsLookedIntoAndTheProjectsFolderReadsItsLibraries() {
    var s =
        send(Studio.initial(Settings.DEFAULT, false, Platform.MAC), new FilesMessage.Open(ROOT))
            .state();
    var entries = List.of(new Entry(SRC, true));
    var listed = send(s, new FilesMessage.Listed(ROOT, Result.ok(entries)));
    assertThat(sent(listed)).contains(new PanelMessage.Listed(ROOT, entries));
    var looked = send(listed.state(), new PanelMessage.Listed(ROOT, entries));
    assertThat(asked(looked))
        .containsExactly(new PeekFolder(ROOT, entries, false), new ReadLibraries(ROOT));
    var lib =
        new Lib(
            "left-pad",
            "1.0.0",
            ROOT.resolve("node_modules/left-pad"),
            "dependencies",
            true,
            true,
            "",
            "npm");
    var read =
        send(looked.state(), new PanelMessage.LibrariesRead(ROOT, Result.ok(List.of(lib)))).state();
    assertThat(read.folder().facts().libraries()).containsEntry(ROOT, List.of(lib));
    assertThat(read.folder().rows().getLast().shelf()).isInstanceOf(Shelf.Heading.class);
    var peeked =
        send(
                read,
                new PanelMessage.Peeked(
                    ROOT,
                    Result.ok(new Peek(true, Optional.of("app"), Map.of(), Set.of(), Map.of()))))
            .state();
    assertThat(peeked.folder().facts().names()).containsEntry(ROOT, "app");
  }

  @Example
  void aMenuOpensAndAnyCommandClosesIt() {
    var s = opened();
    var menu = send(s, new PanelMessage.ShowMenu(new Panel.OnFile(NOTES), AT)).state();
    assertThat(menu.folder().panel().menu()).isPresent();
    var copied = send(menu, new PanelMessage.Copy(NOTES.toString()));
    assertThat(copied.state().folder().panel().menu()).isEmpty();
    assertThat(Copies.texts(copied.cmd())).containsExactly(NOTES.toString());
  }

  @Example
  void openInTerminalClosesTheMenuAndAsksForATerminalInTheFolder() {
    var menu = send(opened(), new PanelMessage.ShowMenu(new Panel.OnFile(NOTES), AT)).state();
    var next = send(menu, new PanelMessage.OpenTerminal(NOTES.getParent()));
    assertThat(next.state().folder().panel().menu()).isEmpty();
    assertThat(asked(next)).containsExactly(new OpenTerminal(NOTES.getParent()));
    var failed =
        send(next.state(), new PanelMessage.Done("Open a terminal", Result.err("no terminal")));
    assertThat(failed.state().notice()).isEqualTo("Open a terminal failed: no terminal");
  }

  @Example
  void aNewFileIsNamedMadeListedAndOpened() {
    var s = send(opened(), new PanelMessage.NewFile(SRC)).state();
    s = send(s, new PanelMessage.Typed("todo.md")).state();
    var confirm = send(s, new PanelMessage.NameConfirm());
    var made = SRC.resolve("todo.md");
    assertThat(confirm.state().folder().panel().naming()).isEmpty();
    assertThat(asked(confirm)).containsExactly(new MakeFile(made));
    var done =
        send(confirm.state(), new PanelMessage.Made(Panel.Kind.NEW_FILE, SRC, Result.ok(made)));
    assertThat(asked(done)).containsExactly(new ListFolder(SRC));
    assertThat(sent(done)).containsExactly(new EditorMessage.Open(made));
    assertThat(done.state().folder().selected()).contains(made);
  }

  @Example
  void aNameThatCannotBeUsedKeepsTheFieldAndSaysSo() {
    var s = send(opened(), new PanelMessage.NewFolder(SRC)).state();
    s = send(s, new PanelMessage.Typed("../x")).state();
    var confirm = send(s, new PanelMessage.NameConfirm());
    assertThat(asked(confirm)).isEmpty();
    assertThat(confirm.state().folder().panel().naming()).isPresent();
    assertThat(confirm.state().notice()).contains("cannot name");
  }

  @Example
  void aRenamedFilesTabFollowsIt() {
    var s = opened();
    s =
        send(
                s,
                new EditorMessage.Read(
                    NOTES, Result.ok(new Contents.Text(Rope.of("hi"), "\n", "UTF-8"))))
            .state();
    s = send(s, new PanelMessage.Rename(NOTES)).state();
    assertThat(s.folder().panel().naming().orElseThrow().text()).isEqualTo("notes.txt");
    s = send(s, new PanelMessage.Typed("ideas.txt")).state();
    var to = SRC.resolve("ideas.txt");
    var confirm = send(s, new PanelMessage.NameConfirm());
    assertThat(asked(confirm)).containsExactly(new RenamePath(NOTES, to));
    var done =
        send(confirm.state(), new PanelMessage.Made(Panel.Kind.RENAME, NOTES, Result.ok(to)));
    assertThat(sent(done)).containsExactly(new EditorMessage.Moved(NOTES, to));
    var moved = send(done.state(), new EditorMessage.Moved(NOTES, to));
    assertThat(moved.state().editors().tab(to)).isPresent();
    assertThat(moved.state().editors().tab(NOTES)).isEmpty();
    assertThat(sent(moved)).containsExactly(new EditorMessage.DiskChanged(Set.of(to)));
  }

  @Example
  void theTrashAsksFirstAndTheRemovedFilesTabIsReadAgain() {
    var s = opened();
    s =
        send(
                s,
                new EditorMessage.Read(
                    NOTES, Result.ok(new Contents.Text(Rope.of("hi"), "\n", "UTF-8"))))
            .state();
    var ask = send(s, new PanelMessage.AskTrash(NOTES));
    assertThat(asked(ask)).isEmpty();
    assertThat(ask.state().folder().panel().alert()).isPresent();
    var cancel = send(ask.state(), new PanelMessage.AlertCancel());
    assertThat(cancel.state().folder().panel().alert()).isEmpty();
    assertThat(sent(cancel)).isEmpty();
    var confirm = send(ask.state(), new PanelMessage.AlertConfirm());
    assertThat(sent(confirm)).containsExactly(new PanelMessage.Trash(NOTES));
    var trash = send(confirm.state(), new PanelMessage.Trash(NOTES));
    assertThat(asked(trash)).containsExactly(new TrashPath(NOTES));
    var removed = send(trash.state(), new PanelMessage.Removed(NOTES, true, Result.ok(NOTES)));
    assertThat(asked(removed)).containsExactly(new ListFolder(SRC));
    assertThat(sent(removed)).containsExactly(new EditorMessage.DiskChanged(Set.of(NOTES)));
  }

  @Example
  void deletingForGoodAsksFirstToo() {
    var ask = send(opened(), new PanelMessage.AskDelete(SRC));
    assertThat(ask.state().folder().panel().alert().orElseThrow().action())
        .isEqualTo(new PanelMessage.Delete(SRC));
    var delete = send(ask.state(), new PanelMessage.Delete(SRC));
    assertThat(asked(delete)).containsExactly(new DeletePath(SRC));
  }

  @Example
  void revealingInThePanelUnfoldsAndListsTheFoldersAboveTheFile() {
    var s =
        send(Studio.initial(Settings.DEFAULT, false, Platform.MAC), new FilesMessage.Open(ROOT))
            .state();
    var deep = SRC.resolve("a/B.java");
    var next = send(s, new PanelMessage.RevealInPanel(deep));
    assertThat(next.state().folder().open()).contains(SRC, SRC.resolve("a"));
    assertThat(next.state().folder().selected()).contains(deep);
    assertThat(asked(next))
        .containsExactlyInAnyOrder(
            new ListFolder(ROOT), new ListFolder(SRC), new ListFolder(SRC.resolve("a")));
  }

  @Example
  void expandSelectedUnfoldsTheShownFilesFolderAndListsIt() {
    var s =
        send(Studio.initial(Settings.DEFAULT, false, Platform.MAC), new FilesMessage.Open(ROOT))
            .state();
    var file = SRC.resolve("a/B.java");
    s = s.folder(s.folder().selected(Optional.of(file)));
    var next = send(s, new PanelMessage.ExpandSelected());
    assertThat(next.state().folder().open()).contains(SRC, SRC.resolve("a"));
    assertThat(asked(next))
        .containsExactlyInAnyOrder(new ListFolder(SRC), new ListFolder(SRC.resolve("a")));
  }

  @Example
  void theJavaServerReadyAsksItsJdkOnceAndReadsTheLibrariesAgain() {
    var s = opened();
    var follows = new LibrariesFollowJava();
    var ready = new LspMessage.Event(Lsp.Status.ready("java", "jdtls"));
    assertThat(sent(follows.react(s, ready, Next.of(s))))
        .containsExactly(new PanelMessage.JavaReady());
    var other = new LspMessage.Event(Lsp.Status.ready("go", "gopls"));
    assertThat(sent(follows.react(s, other, Next.of(s)))).isEmpty();
    var starting = new LspMessage.Event(Lsp.Status.starting("java", "jdtls"));
    assertThat(sent(follows.react(s, starting, Next.of(s)))).isEmpty();

    var asking = send(s, new PanelMessage.JavaReady());
    assertThat(asked(asking)).containsExactly(new FindJdk(ROOT), new ReadLibraries(ROOT));
    assertThat(asking.state().folder().facts().jdk()).isInstanceOf(Jdk.Known.Asking.class);
    assertThat(sent(follows.react(asking.state(), ready, Next.of(asking.state())))).isEmpty();
    assertThat(asked(send(asking.state(), new PanelMessage.JavaReady()))).isEmpty();

    var jdk = new Jdk(Path.of("/jdk-src"), "JDK 25");
    var found =
        send(asking.state(), new PanelMessage.JdkFound(Result.ok(Optional.of(jdk)))).state();
    assertThat(found.folder().facts().jdk().found()).contains(jdk);
    var heading = new Shelf.Heading(ROOT);
    assertThat(found.folder().rows().getLast().shelf()).isEqualTo(heading);
    var open = send(found, new PanelMessage.ToggleShelf(heading.id())).state();
    assertThat(open.folder().rows().getLast().entry().path()).isEqualTo(jdk.zip());

    var failed = send(asking.state(), new PanelMessage.JdkFound(Result.err("no server"))).state();
    assertThat(failed.folder().facts().jdk()).isEqualTo(Jdk.UNKNOWN);
  }

  @Example
  void aPackageInTheJdksSourcesIsRevealedUnderExternalLibraries() {
    var jdk = new Jdk(Path.of("/jdk-src").toAbsolutePath(), "JDK 25");
    var asking = send(opened(), new PanelMessage.JavaReady()).state();
    var s = send(asking, new PanelMessage.JdkFound(Result.ok(Optional.of(jdk)))).state();
    var util = jdk.zip().resolve("java.base/java/util");
    var revealed = send(s, new PanelMessage.RevealInPanel(util)).state().folder();
    assertThat(revealed.facts().shelves()).contains(new Shelf.Heading(ROOT).id());
    assertThat(revealed.open())
        .contains(jdk.zip(), jdk.zip().resolve("java.base"), jdk.zip().resolve("java.base/java"));
    assertThat(revealed.selected()).contains(util);
    var outside = send(s, new PanelMessage.RevealInPanel(Path.of("/elsewhere/x").toAbsolutePath()));
    assertThat(outside.state().folder()).isEqualTo(s.folder());
  }

  @Example
  void aFolderHoldingABuildFileReadsTheLibrariesAgain() {
    var s = opened();
    var module = SRC.resolve("app");
    var entries = List.of(new Entry(module.resolve("pom.xml"), false));
    var looked = send(s, new PanelMessage.Listed(module, entries));
    assertThat(asked(looked)).contains(new ReadLibraries(ROOT));
    var plain = List.of(new Entry(module.resolve("Notes.md"), false));
    assertThat(asked(send(s, new PanelMessage.Listed(module, plain))))
        .doesNotContain(new ReadLibraries(ROOT));
  }

  @Example
  void anArchivesFileIsKeptOnTheDiskThenOpenedAndItsFoldersAreNotLookedInto() throws Exception {
    var dir = Files.createTempDirectory("panel-jar");
    var jar = dir.resolve("lib-1.0.jar");
    try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
      zip.putNextEntry(new ZipEntry("com/x/A.java"));
      zip.closeEntry();
    }
    try (var fs = FileSystems.newFileSystem(jar)) {
      var root = fs.getRootDirectories().iterator().next();
      var entry = root.resolve("com/x/A.java");
      var s = opened();
      assertThat(asked(send(s, new PanelMessage.Listed(root.resolve("com"), List.of())))).isEmpty();
      var picked = send(s, new FilesMessage.Select(entry));
      assertThat(asked(picked)).containsExactly(new KeepEntry(ROOT, entry, false));
      assertThat(sent(picked)).isEmpty();
      var copy = dir.resolve("A.java");
      var kept = send(picked.state(), new FilesMessage.EntryKept(entry, Result.ok(copy)));
      assertThat(sent(kept)).containsExactly(new EditorMessage.Open(copy));
    }
  }
}
