package lotus.studio.domain.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.scope.AgentSettings;
import lotus.api.Axis;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.Viewport;
import lotus.studio.domain.Studio;
import lotus.studio.domain.bots.Bots;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.search.Phase;
import lotus.studio.domain.search.ProjectSearchRules;
import lotus.studio.domain.search.Search;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.terminal.TerminalMessage;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The workspace's laws: its files read back what was written, and restoring gives the window. */
class WorkspaceLawsTest {

  @Provide
  Arbitrary<Path> paths() {
    return Arbitraries.strings()
        .withChars("ab c\\\n\r/é中")
        .ofMinLength(1)
        .ofMaxLength(12)
        .map(s -> Path.of("/p/" + s))
        .filter(p -> p.getFileName() != null && p.startsWith("/p"));
  }

  @Provide
  Arbitrary<Snapshot> snapshots() {
    var view =
        Combinators.combine(
                Arbitraries.integers().between(0, 500),
                Arbitraries.integers().between(0, 99).list().ofMaxSize(3))
            .as(Viewport::new);
    var tab =
        Combinators.combine(
                paths(),
                Arbitraries.integers().between(0, 1000),
                Arbitraries.integers().between(0, 1000),
                view)
            .as(Snapshot.FileTab::new);
    var plain =
        Combinators.combine(
                tab.list().ofMaxSize(4).uniqueElements(Snapshot.FileTab::file),
                paths().optional(),
                paths().set().ofMaxSize(3),
                Arbitraries.of(true, false),
                Arbitraries.floats().between(0, 2000),
                Arbitraries.of(true, false))
            .as(Snapshot::new);
    return plain
        .flatMap(w ->
            Combinators.combine(
                    Arbitraries.of(true, false),
                    Arbitraries.of(Axis.ROW, Axis.COLUMN),
                    Arbitraries.floats().between(0.1f, 0.9f),
                    Arbitraries.integers().between(1, 2))
                .as((split, axis, ratio, focus) -> split ? split(w, axis, ratio, focus) : w))
        .flatMap(w ->
            Combinators.combine(
                    paths().optional().list().ofMaxSize(3),
                    Arbitraries.integers().between(-1, 3),
                    Arbitraries.integers().between(0, 600))
                .as((shells, shell, sidebar) -> shells(w, shells, shell, sidebar)))
        .flatMap(w ->
            Combinators.combine(
                    ids().list().ofMaxSize(4).uniqueElements(),
                    Arbitraries.integers().between(-1, 3),
                    Arbitraries.strings()
                        .withChars("ab \\\n\ré")
                        .ofMaxLength(20)
                        .list()
                        .ofMaxSize(4))
                .as((sessions, shown, drafts) -> sessions(w, sessions, shown, drafts)))
        .flatMap(w ->
            Combinators.combine(asked(), asked(), asked())
                .as((q, in, out) -> searched(w, new Snapshot.Searched(q, in, out))))
        .flatMap(w -> overrides().list().ofMaxSize(4).map(o -> botted(w, o)));
  }

  /** A bot as a session may have it: off or on, with or without its own model and effort. */
  private static Arbitrary<Bots.Override> overrides() {
    return Combinators.combine(
            Arbitraries.of(true, false),
            Arbitraries.of("", "gpt-5", "a b\\c").optional(),
            Arbitraries.of(AgentSettings.Effort.class).optional())
        .as(Bots.Override::new);
  }

  /**
   * {@code w} with its sessions, in turn, given bots {@code r1}, {@code r2}… by the list's order.
   */
  private static Snapshot botted(Snapshot w, List<Bots.Override> list) {
    var bots = new HashMap<String, Map<String, Bots.Override>>();
    var spawned = new HashMap<String, Bots.Spawned>();
    var trees = new HashMap<String, Path>();
    for (int i = 0; i < list.size() && i < w.sessions().size(); i++) {
      var id = w.sessions().get(i);
      bots.put(id, Map.of("r" + i, list.get(i), "critic", Bots.Override.NONE));
      if (i % 2 == 1) {
        spawned.put(id, new Bots.Spawned(w.sessions().getFirst() + " x\\", "r" + i));
      }
      if (i == 1) {
        trees.put(id, Path.of("/work/tree " + i));
      }
    }
    return new Snapshot(
        w.tabs(),
        w.shown(),
        w.unfolded(),
        w.terminal(),
        w.height(),
        w.search(),
        w.panes(),
        w.shells(),
        w.shell(),
        w.sidebar(),
        w.agent(),
        w.sessions(),
        w.session(),
        w.drafts(),
        w.pins(),
        w.asked(),
        bots,
        spawned,
        trees);
  }

  /**
   * A workspace file of version 7, written before the sessions bots run were kept, still reads,
   * with none; their lines are not read in it.
   */
  @Example
  void aFileOfVersionSevenStillReadsAndKnowsNoSessionsBotsRun() {
    var head = "\nsession s1\nsession s2\nsession-shown 0\n";
    var w = Snapshot.decode(Snapshot.HEADER_7 + head);
    assertThat(w.fold(Snapshot::spawned, e -> Map.of("x", new Bots.Spawned("y", "z")))).isEmpty();
    assertThat(Snapshot.decode(Snapshot.HEADER_7 + head + "session-by 1 r s1\n").isOk()).isFalse();
    assertThat(Snapshot.decode(Snapshot.HEADER_7 + head + "session-tree 1 /t\n").isOk()).isFalse();
    var kept =
        Snapshot.decode(Snapshot.HEADER + head + "session-by 1 r s1\nsession-tree 1 /t\n")
            .fold(w2 -> w2, e -> null);
    assertThat(kept.spawned()).isEqualTo(Map.of("s2", new Bots.Spawned("s1", "r")));
    assertThat(kept.trees()).isEqualTo(Map.of("s2", Path.of("/t")));
  }

  /**
   * A workspace file of version 6, written before each session's bots were kept, still reads, with
   * none; a bot's line is not read in it.
   */
  @Example
  void aFileOfVersionSixStillReadsAndKnowsNoSessionsBots() {
    var w = Snapshot.decode(Snapshot.HEADER_6 + "\nsession s1\nsession-shown 0\n");
    assertThat(
            w.fold(Snapshot::bots, e -> Map.<String, Map<String, Bots.Override>>of("x", Map.of())))
        .isEmpty();
    assertThat(
            Snapshot.decode(
                    Snapshot.HEADER_6 + "\nsession s1\nsession-shown 0\nsession-bot 0 r 1 - -\n")
                .isOk())
        .isFalse();
    var kept =
        Snapshot.decode(
                Snapshot.HEADER + "\nsession s1\nsession-shown 0\nsession-bot 0 r 1 HIGH -\n")
            .fold(Snapshot::bots, e -> Map.<String, Map<String, Bots.Override>>of());
    assertThat(kept)
        .isEqualTo(
            Map.of(
                "s1",
                Map.of(
                    "r",
                    new Bots.Override(
                        true, Optional.empty(), Optional.of(AgentSettings.Effort.HIGH)))));
  }

  /** What a search field may hold: globs, spaces at either end, backslashes, line breaks. */
  private static Arbitrary<String> asked() {
    return Arbitraries.of(
        "", "alpha", " src/**/*.java, *.md ", "{a,b}/**", "a\\b", "two\nlines", "\r", "ünï");
  }

  /** {@code w} with the Search page asked {@code asked}. */
  private static Snapshot searched(Snapshot w, Snapshot.Searched asked) {
    return new Snapshot(
        w.tabs(),
        w.shown(),
        w.unfolded(),
        w.terminal(),
        w.height(),
        w.search(),
        w.panes(),
        w.shells(),
        w.shell(),
        w.sidebar(),
        w.agent(),
        w.sessions(),
        w.session(),
        w.drafts(),
        w.pins(),
        asked);
  }

  /**
   * A workspace file of version 5, written before the Search page's query was kept, still reads,
   * with nothing asked; its search lines are not read in it.
   */
  @Example
  void aFileOfVersionFiveStillReadsAndKnowsNoSearchAsked() {
    var text =
        Snapshot.HEADER_5
            + "\ntab 0 3 0 - /p/a.txt\nshown /p/a.txt\nterminal true 300.0\nsearch true\n"
            + "sidebar 320\nagent\nsession s1\nsession-shown 0\n";
    var w = Snapshot.decode(text).fold(x -> x, err -> null);
    assertThat(w.tabs()).hasSize(1);
    assertThat(w.search()).isTrue();
    assertThat(w.sessions()).containsExactly("s1");
    assertThat(w.asked()).isEqualTo(Snapshot.Searched.NONE);
    assertThat(Snapshot.decode(Snapshot.HEADER_5 + "\nsearch-query alpha\n").isOk()).isFalse();
    assertThat(Snapshot.decode(Snapshot.HEADER + "\nsearch-query alpha\n"))
        .isEqualTo(
            Snapshot.decode(Snapshot.HEADER + "\n")
                .map(x -> searched(x, new Snapshot.Searched("alpha", "", ""))));
  }

  /**
   * The Search page's query and file filters come back with the folder, in its fields, nothing
   * found yet; a folder that kept none finds them empty, and no workspace found changes nothing.
   */
  @Example
  void theSearchQueryAndFiltersComeBack() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var left =
        ProjectSearchRules.filters(
            ProjectSearchRules.asked(s, "alpha", Search.Options.DEFAULT),
            "src/**, *.md",
            "**/generated");
    var kept = WorkspaceRules.snapshot(left);
    assertThat(kept.asked())
        .isEqualTo(new Snapshot.Searched("alpha", "src/**, *.md", "**/generated"));
    var read = Snapshot.decode(Snapshot.encode(kept)).fold(x -> x, err -> null);
    var back =
        WorkspaceRules.restored(s, new Found(Optional.of(read), Map.of(), List.of()))
            .state()
            .find()
            .project();
    assertThat(back.query()).isEqualTo("alpha");
    assertThat(back.include()).isEqualTo("src/**, *.md");
    assertThat(back.exclude()).isEqualTo("**/generated");
    assertThat(back.results()).isEmpty();
    assertThat(back.phase()).isEqualTo(new Phase.Idle());
    var none = new Found(Optional.of(WorkspaceRules.snapshot(s)), Map.of(), List.of());
    var emptied = WorkspaceRules.restored(left, none).state().find().project();
    assertThat(List.of(emptied.query(), emptied.include(), emptied.exclude())).containsOnly("");
    assertThat(WorkspaceRules.restored(left, Found.NOTHING).state().find()).isEqualTo(left.find());
  }

  @Provide
  Arbitrary<String> ids() {
    return Arbitraries.strings().withChars("ab \\\n\ré").ofMinLength(1).ofMaxLength(8);
  }

  /** {@code w} with the agent's sessions {@code ids}, the one shown, and a draft in each. */
  private static Snapshot sessions(Snapshot w, List<String> ids, int shown, List<String> drafts) {
    var typed = new HashMap<String, String>();
    for (int i = 0; i < ids.size() && i < drafts.size(); i++) {
      typed.put(ids.get(i), drafts.get(i));
    }
    return new Snapshot(
        w.tabs(),
        w.shown(),
        w.unfolded(),
        w.terminal(),
        w.height(),
        w.search(),
        w.panes(),
        w.shells(),
        w.shell(),
        w.sidebar(),
        true,
        ids,
        shown,
        typed);
  }

  private static Snapshot shells(Snapshot w, List<Optional<Path>> shells, int shell, int sidebar) {
    return new Snapshot(
        w.tabs(),
        w.shown(),
        w.unfolded(),
        w.terminal(),
        w.height(),
        w.search(),
        w.panes(),
        shells,
        shell,
        sidebar);
  }

  /** A workspace file of version 3, written before the sidebar's width was kept, still reads. */
  @Example
  void aFileOfVersionThreeStillReadsAndKeepsNoSidebarWidth() {
    var text = Snapshot.HEADER_3 + "\ntab 0 3 0 - /p/a.txt\nshell /p\nshell-shown 0\n";
    var w = Snapshot.decode(text).fold(x -> x, err -> null);
    assertThat(w.shells()).hasSize(1);
    assertThat(w.sidebar()).isZero();
    assertThat(Snapshot.decode(Snapshot.HEADER_3 + "\nsidebar 300\n").isOk()).isFalse();
  }

  /** A workspace file of version 2, written before shells were kept, still reads, with none. */
  @Example
  void aFileOfVersionTwoStillReadsAndKnowsNoShells() {
    var text =
        Snapshot.HEADER_2
            + "\ntab 0 3 0 - /p/a.txt\nshown /p/a.txt\nterminal true 300.0\nsearch false\n";
    var w = Snapshot.decode(text).fold(x -> x, err -> null);
    assertThat(w.tabs()).hasSize(1);
    assertThat(w.shells()).isEmpty();
    assertThat(w.terminal()).isTrue();
    assertThat(Snapshot.decode(Snapshot.HEADER_2 + "\nshell /p\n").isOk()).isFalse();
  }

  /**
   * Law: {@code shellsIn} keeps exactly the shells whose folder is there (and the home folder's),
   * in order, and the one shown when it stays.
   */
  @Property
  void shellsInKeepsTheFoldersThatAreThere(@ForAll("snapshots") Snapshot w) {
    var kept = w.shellsIn(p -> p.toString().contains("a"));
    assertThat(kept.shells())
        .containsExactlyElementsOf(
            w.shells().stream()
                .filter(f -> f.isEmpty() || f.get().toString().contains("a"))
                .toList());
    if (!w.shells().isEmpty() && kept.shells().contains(w.shells().get(w.shell()))) {
      assertThat(kept.shells().get(kept.shell())).isEqualTo(w.shells().get(w.shell()));
    }
    assertThat(w.shellsIn(p -> true)).isEqualTo(w);
  }

  /** The window's shells are started again in their folders, the one shown shown. */
  @Example
  void restoringAWindowStartsItsShellsAgain() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var shells = List.of(Optional.of(Path.of("/p")), Optional.<Path>empty());
    var w =
        new Snapshot(
            List.of(), Optional.empty(), Set.of(), true, 300, false, Optional.empty(), shells, 1);
    var then = WorkspaceRules.restored(s, new Found(Optional.of(w), Map.of(), List.of())).then();
    assertThat(then).containsExactly(new TerminalMessage.Restore(shells, 1, true));
  }

  /**
   * Law: an untitled document kept is open again in its place among the tabs with its text, with
   * nothing on disk behind it; one whose name is taken by a tab open now is renumbered, and that
   * tab is left as it is.
   */
  @Property
  void untitledDocumentsComeBackInTheirPlace(
      @ForAll("texts") List<String> texts, @ForAll boolean taken) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var e = s.editors();
    var file = Path.of("/p/f.txt");
    var contents = new Contents.Text(Rope.of("f"), "\n", "UTF-8");
    e = EditorRules.opened(e, file, contents);
    for (var t : texts) {
      e = EditorRules.untitled(e);
      e = EditorRules.edited(e, e.shown().orElseThrow(), Rope.of(t + "!"));
    }
    var left = s.editors(e);
    var unsaved =
        WorkspaceRules.unsaved(left).stream()
            .map(k -> new Unsaved.KeptOnDisk(k, Optional.empty()))
            .toList();
    var found =
        new Found(Optional.of(WorkspaceRules.snapshot(left)), Map.of(file, contents), unsaved);
    var start = taken ? s.editors(EditorRules.untitled(s.editors())) : s;
    var back = WorkspaceRules.restored(start, found).state();
    var docs = back.editors().tabs().stream().map(Tab.Doc.class::cast).toList();
    var untitled = docs.stream().filter(Tab::untitled).toList();
    assertThat(untitled).hasSize(texts.size() + (taken ? 1 : 0));
    assertThat(back.editors().tabs().stream().map(Tab::file).distinct().count())
        .isEqualTo(back.editors().tabs().size());
    var restored = taken ? untitled.subList(1, untitled.size()) : untitled;
    var said = texts.stream().map(t -> t + "!").toList();
    if (taken) {
      assertThat(restored)
          .extracting(d -> d.text().toString())
          .containsExactlyInAnyOrderElementsOf(said);
    } else {
      assertThat(restored).extracting(d -> d.text().toString()).containsExactlyElementsOf(said);
    }
    for (var d : restored) {
      assertThat(d.saved()).isEqualTo(Rope.empty());
      assertThat(d.onDisk()).isEqualTo(OnDisk.SAME);
      assertThat(d.dirty()).isTrue();
    }
    if (taken) {
      assertThat(untitled.getFirst().text()).isEqualTo(Rope.empty());
    } else {
      assertThat(back.editors().tabs())
          .extracting(Tab::file)
          .containsExactlyElementsOf(left.editors().tabs().stream().map(Tab::file).toList());
    }
  }

  /** {@code w} with its tabs in two panes: the first holds them all, the second the last. */
  private static Snapshot split(Snapshot w, Axis axis, float ratio, int focus) {
    if (w.tabs().isEmpty()) {
      return w;
    }
    var files = w.tabs().stream().map(Snapshot.FileTab::file).toList();
    var first = new Panes.Leaf(1, files, Optional.of(files.getFirst()));
    var second = new Panes.Leaf(2, List.of(files.getLast()), Optional.of(files.getLast()));
    var panes = new Panes(new Panes.Split(3, axis, ratio, first, second), focus);
    return new Snapshot(
        w.tabs(),
        w.shown(),
        w.unfolded(),
        w.terminal(),
        w.height(),
        w.search(),
        Optional.of(panes));
  }

  /** A workspace file of version 1, written before panes were kept, still reads, with none. */
  @Example
  void aFileOfVersionOneStillReads() {
    var text =
        Snapshot.HEADER_1
            + "\ntab 0 3 0 - /p/a.txt\nshown /p/a.txt\nterminal false 0.0\nsearch false\n";
    var read = Snapshot.decode(text);
    assertThat(read.isOk()).isTrue();
    var w = read.fold(x -> x, err -> null);
    assertThat(w.tabs()).hasSize(1);
    assertThat(w.panes()).isEmpty();
  }

  /**
   * A workspace file of version 4, written before the agent's sessions were kept, still reads: its
   * tabs, its shown file and its sidebar are there, and it holds no sessions.
   */
  @Example
  void aFileOfVersionFourStillReadsAndKnowsNoSessions() {
    var text =
        Snapshot.HEADER_4
            + "\ntab 0 3 0 - /p/a.txt\nshown /p/a.txt\nterminal true 300.0\nsearch false\n"
            + "sidebar 320\n";
    var w = Snapshot.decode(text).fold(x -> x, err -> null);
    assertThat(w.tabs()).hasSize(1);
    assertThat(w.shown()).contains(Path.of("/p/a.txt"));
    assertThat(w.sidebar()).isEqualTo(320);
    assertThat(w.sessions()).isEmpty();
    assertThat(w.session()).isEqualTo(-1);
    assertThat(w.drafts()).isEmpty();
    assertThat(w.agent()).isFalse();
    assertThat(Snapshot.decode(Snapshot.HEADER_4 + "\nsession s1\n").isOk()).isFalse();
    assertThat(Snapshot.decode(Snapshot.HEADER_4 + "\nsession-draft 0 x\n").isOk()).isFalse();
  }

  /** The agent's panel is open again when the window had it open. */
  @Example
  void theAgentsPanelComesBackAsItWasLeft() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var open = s.agent(s.agent().beside(true));
    var found = new Found(Optional.of(WorkspaceRules.snapshot(open)), Map.of(), List.of());
    assertThat(WorkspaceRules.snapshot(open).agent()).isTrue();
    assertThat(WorkspaceRules.restored(s, found).state().agent().beside()).isTrue();
    assertThat(
            WorkspaceRules.restored(
                    s, new Found(Optional.of(WorkspaceRules.snapshot(s)), Map.of(), List.of()))
                .state()
                .agent()
                .beside())
        .isFalse();
  }

  /** The session shown is one of the sessions kept, as a place among them. */
  @Example
  void theSessionShownIsOneOfThem() {
    var w =
        new Snapshot(
            List.of(),
            Optional.empty(),
            Set.of(),
            false,
            0,
            false,
            Optional.empty(),
            List.of(),
            -1,
            0,
            false,
            List.of("s1", "s2"),
            7,
            Map.of());
    assertThat(w.session()).isEqualTo(1);
    assertThat(
            new Snapshot(
                    List.of(),
                    Optional.empty(),
                    Set.of(),
                    false,
                    0,
                    false,
                    Optional.empty(),
                    List.of(),
                    -1,
                    0,
                    false,
                    List.of(),
                    3,
                    Map.of())
                .session())
        .isEqualTo(-1);
  }

  /** A draft is kept for a session the window names, and dropped for any other. */
  @Example
  void aDraftBelongsToASessionTheWindowNames() {
    var w =
        new Snapshot(
            List.of(),
            Optional.empty(),
            Set.of(),
            false,
            0,
            false,
            Optional.empty(),
            List.of(),
            -1,
            0,
            true,
            List.of("s1"),
            0,
            Map.of("s1", "mine", "s9", "not a session", "s1x", ""));
    assertThat(w.drafts()).containsExactly(Map.entry("s1", "mine"));
    assertThat(Snapshot.decode(Snapshot.encode(w))).isEqualTo(Result.ok(w));
  }

  @Provide
  Arbitrary<List<Unsaved.Kept>> kept() {
    var one =
        Combinators.combine(
                paths(),
                Arbitraries.strings().ofMaxLength(30).map(Rope::of),
                Arbitraries.of("\n", "\r\n", "\r"),
                Arbitraries.integers().between(0, 40),
                Arbitraries.of("UTF-8", "UTF-16LE", "windows-1252"))
            .as(Unsaved.Kept::new);
    return one.list().ofMaxSize(4);
  }

  /** Law: {@code decode(encode(w))} is {@code w}. */
  @Property
  void aSnapshotReadsBack(@ForAll("snapshots") Snapshot w) {
    assertThat(Snapshot.decode(Snapshot.encode(w))).isEqualTo(Result.ok(w));
  }

  /** Law: decoding any text gives a snapshot or an error, never an exception. */
  @Property
  void aSnapshotNeverThrows(@ForAll String tail) {
    assertThat(Snapshot.decode(Snapshot.HEADER + "\n" + tail)).isNotNull();
    assertThat(Snapshot.decode(tail)).isNotNull();
  }

  /** Law: {@code decode(encode(docs))} is {@code docs}. */
  @Property
  void unsavedFilesReadBack(@ForAll("kept") List<Unsaved.Kept> docs) {
    assertThat(Unsaved.decode(Unsaved.encode(docs))).isEqualTo(Result.ok(docs));
  }

  /** Law: decoding any text gives the files or an error, never an exception. */
  @Property
  void unsavedNeverThrows(@ForAll String tail) {
    assertThat(Unsaved.decode(Unsaved.HEADER + "\n" + tail)).isNotNull();
    assertThat(Unsaved.decode(Unsaved.HEADER + "\ndoc LF 0 3 1 UTF-8\n" + tail)).isNotNull();
  }

  /**
   * Law: restoring a window's snapshot, its files as they are, opens the same tabs in the same
   * order with the same carets and the same file shown; an unsaved file is open again with its
   * text, unsaved against the disk.
   */
  @Property
  void restoringGivesTheWindowBack(
      @ForAll("texts") List<String> texts, @ForAll("carets") int caret, @ForAll boolean dirty) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var e = s.editors();
    var files = new HashMap<Path, Contents>();
    for (int i = 0; i < texts.size(); i++) {
      var file = Path.of("/p/f" + i + ".txt");
      var text = Rope.of(texts.get(i));
      files.put(file, new Contents.Text(text, "\n", "UTF-8"));
      e = EditorRules.opened(e, file, files.get(file));
      e = EditorRules.caret(e, file, WorkspaceRules.at(text, caret / 2, caret));
    }
    var first = Path.of("/p/f0.txt");
    if (dirty) {
      e = EditorRules.edited(e, first, Rope.of(texts.getFirst() + "!"));
    }
    var left = s.editors(e);
    var unsaved =
        WorkspaceRules.unsaved(left).stream()
            .map(k -> new Unsaved.KeptOnDisk(k, Optional.of((Contents.Text) files.get(k.file()))))
            .toList();
    var found = new Found(Optional.of(WorkspaceRules.snapshot(left)), files, unsaved);
    var back = WorkspaceRules.restored(s, found).state();
    assertThat(back.editors().tabs())
        .extracting(Tab::file)
        .containsExactlyElementsOf(left.editors().tabs().stream().map(Tab::file).toList());
    assertThat(back.editors().shown()).isEqualTo(left.editors().shown());
    for (int i = 0; i < texts.size(); i++) {
      var was = (Tab.Doc) left.editors().tabs().get(i);
      var now = (Tab.Doc) back.editors().tabs().get(i);
      assertThat(now.text()).isEqualTo(was.text());
      assertThat(now.saved()).isEqualTo(was.saved());
      assertThat(now.dirty()).isEqualTo(was.dirty());
      assertThat(now.caret().index()).isEqualTo(was.caret().index());
      assertThat(now.caret().anchor()).isEqualTo(was.caret().anchor());
      assertThat(back.workbench().restoring()).containsKey(was.file());
    }
  }

  @Provide
  Arbitrary<List<String>> texts() {
    return Arbitraries.strings().withChars("ab\n").ofMaxLength(20).list().ofMinSize(1).ofMaxSize(4);
  }

  @Provide
  Arbitrary<Integer> carets() {
    return Arbitraries.integers().between(0, 30);
  }

  @Example
  void anUnsavedFileGoneFromDiskIsOpenAsGoneAndATabOpenKeepsItsPlace() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var open = Path.of("/p/open.txt");
    var e = EditorRules.opened(s.editors(), open, new Contents.Text(Rope.of("x"), "\n", "UTF-8"));
    s = s.editors(e);
    var gone = Path.of("/p/gone.txt");
    var found =
        new Found(
            Optional.empty(),
            Map.of(),
            List.of(
                new Unsaved.KeptOnDisk(
                    new Unsaved.Kept(open, Rope.of("mine"), "\n", 2, "UTF-8"), Optional.empty()),
                new Unsaved.KeptOnDisk(
                    new Unsaved.Kept(gone, Rope.of("lost"), "\n", 0, "UTF-8"), Optional.empty())));
    var back = WorkspaceRules.restored(s, found).state();
    assertThat(back.editors().tabs()).extracting(Tab::file).containsExactly(open, gone);
    var mine = (Tab.Doc) back.editors().tabs().get(0);
    assertThat(mine.text()).isEqualTo(Rope.of("mine"));
    assertThat(mine.saved()).isEqualTo(Rope.of("x"));
    var lost = (Tab.Doc) back.editors().tabs().get(1);
    assertThat(lost.onDisk()).isInstanceOf(OnDisk.Gone.class);
    assertThat(lost.dirty()).isTrue();
    assertThat(back.editors().shown()).contains(open);
    assertThat(WorkspaceRules.restored(s, Found.NOTHING).then()).isEmpty();
  }
}
