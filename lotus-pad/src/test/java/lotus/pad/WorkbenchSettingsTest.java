package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import lotus.api.Axis;
import lotus.api.Indent;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.TextRange;
import lotus.api.Ui;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.Git;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.commands.Command;
import lotus.pad.files.Disk;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.text.Search;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * What the settings of the General, Search \& Files, Window \& Layout and Panels pages do, each on
 * its own.
 */
class WorkbenchSettingsTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("workbench").toRealPath();
    Files.createDirectories(root.resolve("src/deep"));
    Files.createDirectories(root.resolve("docs"));
    Files.createDirectories(root.resolve(".git"));
    Files.writeString(root.resolve("src/deep/Inner.java"), "class Inner {}\n");
    Files.writeString(root.resolve("notes.txt"), "alpha\nbeta\nAlpha again\n");
    Files.writeString(root.resolve("b.txt"), "b\n");
    Files.writeString(root.resolve("c.txt"), "c\n");
    Files.writeString(root.resolve(".env"), "SECRET=1\n");
    Files.writeString(root.resolve("debug.log"), "log\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private static Prefs prefs(String... keyValues) {
    var p = Prefs.DEFAULT;
    for (int i = 0; i < keyValues.length; i += 2) {
      p = p.option(keyValues[i], keyValues[i + 1]);
    }
    return p;
  }

  private Headless<Pad.Model, Pad.Msg> pad(Runnable quit, Pad.Env env, String... keyValues) {
    return Headless.start(
            Lotuspad.program(
                root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN, prefs(keyValues)),
            Size.of(1300, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private Headless<Pad.Model, Pad.Msg> pad(String... keyValues) {
    return pad(() -> {}, Pad.Env.quitting(() -> {}), keyValues);
  }

  private Pad.Model model(String text, Position caret, String... keyValues) {
    var file = root.resolve("notes.txt");
    return Pad.initial(root)
        .prefs(prefs(keyValues))
        .added(
            new Pad.Doc(
                1,
                Optional.of(file),
                "notes.txt",
                text,
                text,
                Disk.Eol.LF,
                caret,
                Indent.spaces(4)));
  }

  // ---- General
  // ------------------------------------------------------------------------------------

  @Example
  void confirmQuitAsksForASecondPressEvenWithEverythingSaved() {
    var quits = new AtomicInteger();
    var plain = pad(quits::incrementAndGet, Pad.Env.quitting(quits::incrementAndGet));
    plain.send(new Pad.Quit()).settle();
    assertThat(quits).hasValue(1);

    quits.set(0);
    var asking =
        pad(
            quits::incrementAndGet,
            Pad.Env.quitting(quits::incrementAndGet),
            "confirm_quit",
            "true");
    asking.send(new Pad.Quit()).settle();
    assertThat(quits).hasValue(0);
    assertThat(asking.state().notice()).contains("again to quit");
    asking.send(new Pad.Quit()).settle();
    assertThat(quits).hasValue(1);
  }

  @Example
  void closingWithNoTabsClosesTheWindowOnlyWhenTheSettingSays() {
    var quits = new AtomicInteger();
    var mac = pad(quits::incrementAndGet, Pad.Env.quitting(quits::incrementAndGet));
    mac.send(new Pad.CloseActive()).settle();
    assertThat(quits).as("a Mac keeps its window by default").hasValue(0);

    var closing =
        pad(
            quits::incrementAndGet,
            Pad.Env.quitting(quits::incrementAndGet),
            "when_closing_with_no_tabs",
            "close_window");
    closing.send(new Pad.Open(root.resolve("b.txt"))).settle().send(new Pad.CloseActive()).settle();
    assertThat(quits).as("the first close takes the tab").hasValue(0);
    closing.send(new Pad.CloseActive()).settle();
    assertThat(quits).hasValue(1);

    var m = Pad.initial(root);
    assertThat(Workbench.closesWindow(m, Platform.LINUX)).isTrue();
    assertThat(Workbench.closesWindow(m, Platform.MAC)).isFalse();
    assertThat(
            Workbench.closesWindow(
                m.prefs(prefs("when_closing_with_no_tabs", "keep_window_open")), Platform.WINDOWS))
        .isFalse();
  }

  @Example
  void aDeletedFileClosesItsSavedTabWhenTheSettingIsOn() throws IOException {
    var keep = pad();
    keep.send(new Pad.Open(root.resolve("b.txt"))).settle();
    Files.delete(root.resolve("b.txt"));
    keep.send(new Pad.Changed(Set.of(root))).settle();
    assertThat(keep.state().docs()).hasSize(1);

    Files.writeString(root.resolve("b.txt"), "b\n");
    var close = pad("close_on_file_delete", "true");
    close
        .send(new Pad.Open(root.resolve("b.txt")))
        .settle()
        .send(Pad.Edit.of("xb\n"))
        .send(new Pad.Open(root.resolve("c.txt")))
        .settle();
    Files.delete(root.resolve("b.txt"));
    Files.delete(root.resolve("c.txt"));
    close.send(new Pad.Changed(Set.of(root))).settle();
    assertThat(close.state().docs())
        .extracting(Pad.Tab::name)
        .containsExactly("b.txt"); // edited: it stays
  }

  // ---- Search & Files
  // ---------------------------------------------------------------------------------

  @Example
  void findStartsWithTheOptionsTheSettingsSay() {
    var m =
        model(
            "alpha",
            new Position(1, 1, 0, 0),
            "search.case_sensitive",
            "true",
            "search.regex",
            "true");
    var open = Pad.update(m, new Pad.FindShow()).state();
    assertThat(open.find().options().matchCase()).isTrue();
    assertThat(open.find().options().regex()).isTrue();
    assertThat(open.find().options().wholeWord()).isFalse();
    var plain = Pad.update(model("alpha", new Position(1, 1, 0, 0)), new Pad.FindShow()).state();
    assertThat(plain.find().options()).isEqualTo(Search.Options.DEFAULT);
  }

  @Example
  void smartCaseMatchesCaseOnlyForAQueryWithACapital() {
    var m = model("alpha\nAlpha\n", new Position(1, 1, 0, 0), "use_smartcase_search", "true");
    var lower = Workbench.effective(m, new Search.Find("alpha", Search.Options.DEFAULT));
    var upper = Workbench.effective(m, new Search.Find("Alpha", Search.Options.DEFAULT));
    assertThat(lower.options().matchCase()).isFalse();
    assertThat(upper.options().matchCase()).isTrue();
    var off = model("", new Position(1, 1, 0, 0));
    assertThat(
            Workbench.effective(off, new Search.Find("Alpha", Search.Options.DEFAULT))
                .options()
                .matchCase())
        .isFalse();
  }

  @Example
  void withoutWrapNextStopsAtTheLastMatch() {
    var text = "ab ab\n";
    var at = new Position(1, 4, 3, 0); // after the first ab
    var wrapping =
        Pad.update(Pad.update(model(text, at), new Pad.FindShow()).state(), new Pad.FindText("ab"))
            .state();
    var last = wrapping.doc(wrapping.doc().orElseThrow().caret(new Position(1, 6, 5, 2)));
    assertThat(FindBar.next(last).found()).contains(new TextRange(0, 2));
    var stopping = last.prefs(prefs("search_wrap", "false"));
    var after = FindBar.next(stopping);
    assertThat(after.found()).isEqualTo(stopping.found());
    assertThat(after.notice()).isEqualTo("No match");
  }

  @Example
  void withoutSearchOnTypeTypingSelectsNothingUntilEnter() {
    var m =
        Pad.update(
                model("alpha beta\n", new Position(1, 1, 0, 0), "search.search_on_type", "false"),
                new Pad.FindShow())
            .state();
    var typed = Pad.update(m, new Pad.FindText("beta")).state();
    assertThat(typed.find().text()).isEqualTo("beta");
    assertThat(typed.found()).isEmpty();
    assertThat(Pad.update(typed, new Pad.FindNext()).state().found())
        .contains(new TextRange(6, 10));
    var typing =
        Pad.update(
                Pad.update(model("alpha beta\n", new Position(1, 1, 0, 0)), new Pad.FindShow())
                    .state(),
                new Pad.FindText("beta"))
            .state();
    assertThat(typing.found()).contains(new TextRange(6, 10));
  }

  @Example
  void findTakesTheSelectionOrTheWordAtTheCaretAsTheSettingSays() {
    var word = new Position(1, 9, 8, 0); // in beta
    var selected = new Position(1, 4, 3, 3); // "alp"
    assertThat(Pad.update(model("alpha beta\n", word), new Pad.FindShow()).state().find().text())
        .isEmpty();
    assertThat(
            Pad.update(model("alpha beta\n", selected), new Pad.FindShow()).state().find().text())
        .isEqualTo("alp");
    assertThat(
            Pad.update(
                    model("alpha beta\n", word, "seed_search_query_from_cursor", "always"),
                    new Pad.FindShow())
                .state()
                .find()
                .text())
        .isEqualTo("beta");
    assertThat(
            Pad.update(
                    model("alpha beta\n", selected, "seed_search_query_from_cursor", "never"),
                    new Pad.FindShow())
                .state()
                .find()
                .text())
        .isEmpty();
  }

  @Example
  void projectSearchReadsIgnoredFilesOnlyWhenAsked() {
    var repo =
        Changes.Repo.of(
            root,
            new Git.Status(
                new Git.Head("abc", "main", "", 0, 0), List.of(new Git.Ignored("debug.log"))),
            List.of(),
            Optional.empty());
    var index =
        List.of(root.resolve("notes.txt"), root.resolve("debug.log"), root.resolve(".git/config"));
    var m = Pad.initial(root).index(index);
    assertThat(ProjectSearch.searched(m, Optional.of(repo)))
        .containsExactly(root.resolve("notes.txt"));
    assertThat(
            ProjectSearch.searched(
                m.prefs(prefs("search.include_ignored", "true")), Optional.of(repo)))
        .containsExactly(root.resolve("notes.txt"), root.resolve("debug.log"));
  }

  @Example
  void theCommandHistoryComesFirstOnlyWhenTheSettingIsOn() {
    var app = pad();
    app.send(new Palette.Show())
        .send(new Palette.Pick(Command.Id.of("view.folder-panel")))
        .settle();
    app.send(new Palette.Show()).settle();
    assertThat(Palette.rows(app.state()).getFirst().id())
        .isEqualTo(Command.Id.of("view.folder-panel"));
    app.send(new Palette.Close())
        .send(new Settings.Set("command_palette.use_command_history", "false"))
        .send(new Palette.Show())
        .settle();
    assertThat(Palette.rows(app.state()).getFirst().id())
        .isNotEqualTo(Command.Id.of("view.folder-panel"));
  }

  @Example
  void excludedFilesLeaveThePanelAndGoToFile() {
    var app = pad("project_panel.hide_hidden", "false");
    assertThat(app.dump()).contains("text \".env\"").doesNotContain("text \".git\"");
    app.send(new Settings.Set("file_scan_exclusions", "**/.git, *.log")).settle();
    assertThat(app.dump()).doesNotContain("text \"debug.log\"");
    app.send(new Pad.QuickShow()).settle();
    assertThat(QuickOpen.hits(app.state()))
        .isNotEmpty()
        .noneMatch(p -> p.toString().endsWith(".log"));
    app.send(new Pad.PanelClose()).send(new Settings.Set("file_scan_exclusions", "")).settle();
    assertThat(app.dump()).contains("text \".git\"").contains("text \"debug.log\"");
  }

  // ---- Window & Layout
  // -------------------------------------------------------------------------------

  @Example
  void statusBarItemsComeAndGo() {
    var app = pad().send(new Pad.Open(root.resolve("notes.txt"))).settle();
    assertThat(app.dump())
        .contains("text \"1:1\"")
        .contains("text \"Plain Text\"")
        .doesNotContain("text \"UTF-8\"")
        .doesNotContain("text \"LF\"");
    app.send(new Settings.Set("status_bar.cursor_position_button", "false"))
        .send(new Settings.Set("status_bar.active_language_button", "false"))
        .send(new Settings.Set("status_bar.active_encoding_button", "always"))
        .send(new Settings.Set("status_bar.line_endings_button", "true"))
        .settle();
    assertThat(app.dump())
        .doesNotContain("text \"1:1\"")
        .doesNotContain("text \"Plain Text\"")
        .contains("text \"UTF-8\"")
        .contains("text \"LF\"");
    var keys = List.of("key=terminal", "key=problems");
    app.send(new Settings.Set("terminal.button", "false")).settle();
    assertThat(app.dump()).doesNotContain(keys.getFirst());
  }

  @Example
  void theShortFormatCountsASelectionWithNumbersOnly() {
    var d = model("alpha\nbeta\n", new Position(2, 3, 8, 8)).doc().orElseThrow();
    var longer = model("", new Position(1, 1, 0, 0));
    assertThat(StatusBar.selection(longer, d)).isEqualTo("2 lines, 8 chars");
    assertThat(StatusBar.selection(longer.prefs(prefs("line_indicator_format", "short")), d))
        .isEqualTo("2, 8");
  }

  @Example
  void tabsFollowTheirSettings() {
    var app = pad().send(new Pad.Open(root.resolve("notes.txt"))).settle();
    assertThat(app.dump()).contains("text \"notes.txt\"");
    app.send(new Settings.Set("tab_bar.show", "false")).settle();
    assertThat(tabStrip(app)).doesNotContain("notes.txt");
    app.send(new Settings.Set("tab_bar.show", "true"))
        .send(new Settings.Set("tabs.show_close_button", "hidden"))
        .settle();
    assertThat(tabStrip(app)).contains("notes.txt").doesNotContain("Close[index=0]");
    app.send(new Settings.Set("tabs.show_close_button", "always"))
        .send(new Settings.Set("tabs.close_position", "left"))
        .settle();
    var strip = tabStrip(app);
    assertThat(strip.indexOf("Close[index=0]")).isLessThan(strip.indexOf("notes.txt"));
  }

  /** The title bar's dump: the tabs as pills. */
  private static String tabStrip(Headless<Pad.Model, Pad.Msg> app) {
    var dump = app.dump();
    int at = dump.indexOf("dragWindow");
    int end = dump.indexOf("\n    row", at + 1);
    return dump.substring(at, end < 0 ? dump.length() : end);
  }

  @Example
  void closingTheShownTabShowsTheNeighbourTheSettingNames() {
    var app = pad();
    for (var f : List.of("notes.txt", "b.txt", "c.txt")) {
      app.send(new Pad.Open(root.resolve(f)));
    }
    app.settle().send(new Pad.Show(1)).send(new Pad.CloseActive()).settle();
    assertThat(app.state().tab().orElseThrow().name()).isEqualTo("c.txt");
    app.send(new Pad.Open(root.resolve("b.txt")))
        .settle()
        .send(new Settings.Set("tabs.activate_on_close", "left_neighbour"))
        .send(new Pad.CloseActive())
        .settle();
    assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("notes.txt", "c.txt");
    assertThat(app.state().tab().orElseThrow().name()).isEqualTo("c.txt");
    app.send(new Pad.Show(1)).send(new Pad.CloseActive()).settle();
    assertThat(app.state().tab().orElseThrow().name()).isEqualTo("notes.txt");
  }

  @Example
  void maxTabsClosesTheLeftmostSavedTab() {
    var app = pad("max_tabs", "2");
    app.send(new Pad.Open(root.resolve("notes.txt")))
        .send(new Pad.Open(root.resolve("b.txt")))
        .settle();
    app.send(new Pad.Show(0)).send(Pad.Edit.of("x")).settle();
    app.send(new Pad.Open(root.resolve("c.txt"))).settle();
    assertThat(app.state().docs())
        .extracting(Pad.Tab::name)
        .containsExactly("notes.txt", "c.txt"); // the edited one stays
    app.send(new Settings.Set("max_tabs", "0")).send(new Pad.Open(root.resolve("b.txt"))).settle();
    assertThat(app.state().docs()).hasSize(3);
  }

  @Example
  void previewTabsCanBeTurnedOffAndTakenFromGoToFile() {
    var m = Pad.initial(root);
    assertThat(Workbench.keeps(m, false)).isFalse();
    assertThat(Workbench.keeps(m.prefs(prefs("preview_tabs.enabled", "false")), false)).isTrue();
    assertThat(Workbench.keepsFromFinder(m)).isTrue();
    assertThat(
            Workbench.keepsFromFinder(
                m.prefs(prefs("preview_tabs.enable_preview_from_file_finder", "true"))))
        .isFalse();
    var app =
        pad("preview_tabs.enabled", "false")
            .send(new Pad.Open(root.resolve("b.txt"), false))
            .settle();
    assertThat(app.state().tab().orElseThrow().preview()).isFalse();
    var finder =
        pad("preview_tabs.enable_preview_from_file_finder", "true")
            .send(new Pad.QuickPick(root.resolve("b.txt")))
            .settle();
    assertThat(finder.state().tab().orElseThrow().preview()).isTrue();
  }

  @Example
  void panesWithoutTheFocusFadeAndTheFocusedOneHasABorder() {
    var app =
        pad(
            "active_pane_modifiers.inactive_opacity",
            "0.5",
            "active_pane_modifiers.border_size",
            "2");
    app.send(new Pad.Open(root.resolve("notes.txt")))
        .settle()
        .send(new Panes.SplitPane(Axis.ROW))
        .settle();
    var dump = app.dump();
    assertThat(dump).contains("opacity=0.5").contains("border=2");
  }

  // ---- Panels
  // -----------------------------------------------------------------------------------------

  @Example
  void theFolderPanelHidesSortsAndDrawsAsItsSettingsSay() {
    var app = pad();
    var dump = app.dump();
    assertThat(dump).doesNotContain("text \".env\"");
    assertThat(dump.indexOf("text \"src\"")).isLessThan(dump.indexOf("text \"b.txt\""));
    app.send(new Settings.Set("project_panel.sort_mode", "files_first")).settle();
    dump = app.dump();
    assertThat(dump.indexOf("text \"b.txt\"")).isLessThan(dump.indexOf("text \"src\""));
    app.send(new Settings.Set("project_panel.sort_mode", "mixed")).settle();
    dump = app.dump();
    assertThat(dump.indexOf("text \"docs\"")).isLessThan(dump.indexOf("text \"notes.txt\""));
    assertThat(dump.indexOf("text \"notes.txt\"")).isLessThan(dump.indexOf("text \"src\""));
    app.send(new Settings.Set("project_panel.hide_hidden", "false")).settle();
    assertThat(app.dump()).contains("text \".env\"");
    app.send(new Settings.Set("project_panel.bold_folder_labels", "true")).settle();
    assertThat(line(app.dump(), "text \"docs\"")).contains("weight=700");
    assertThat(line(app.dump(), "text \"b.txt\"")).doesNotContain("weight=700");
  }

  /**
   * Several projects show as rows of their own: the working one first and open, the others below,
   * opened in place.
   */
  @Example
  void theFolderPanelShowsEveryProject() throws IOException {
    var other = Files.createTempDirectory("other").toRealPath();
    Files.writeString(other.resolve("far.txt"), "far\n");
    Files.writeString(other.resolve(".hidden"), "x\n");
    try {
      var app =
          Headless.start(
                  Lotuspad.program(
                      root,
                      Theme.light(),
                      Optional.empty(),
                      Pad.Env.quitting(() -> {}),
                      PadView.Chrome.PLAIN,
                      Prefs.DEFAULT.projects(List.of(root, other))),
                  Size.of(1300, 800),
                  TextMeasurer.monospace(),
                  Platform.MAC)
              .send(new Harness.ShowView(Harness.View.EDITOR))
              .settle();
      var rows = PadView.rows(app.state());
      assertThat(rows)
          .filteredOn(PadView.Row::project)
          .extracting(PadView.Row::path)
          .containsExactly(root, other);
      assertThat(rows)
          .filteredOn(r -> r.path().equals(root.resolve("notes.txt")))
          .extracting(PadView.Row::depth)
          .containsExactly(1);
      assertThat(app.dump())
          .contains("text \"PROJECTS\"")
          .contains("text \"WORKING PROJECT\"")
          .contains("text \"OTHER PROJECTS\"")
          .doesNotContain("text \"far.txt\"");
      var line =
          app.dump()
              .lines()
              .filter(l -> l.contains("PickOne[path=" + other + ","))
              .findFirst()
              .orElseThrow();
      var nums = line.substring(line.indexOf('[') + 1, line.indexOf(']')).split("[ ,x]+");
      app.rightClick(Float.parseFloat(nums[0]) + 20, Float.parseFloat(nums[1]) + 5).settle();
      assertThat(app.dump())
          .contains("text \"Set as Working Project\"")
          .doesNotContain("text \"Move to Trash\"");
      app.key("escape").settle();
      app.send(new Pad.Toggle(other)).settle();
      assertThat(app.dump()).contains("text \"far.txt\"").doesNotContain("text \".hidden\"");
      app.send(new Pad.Toggle(root)).settle();
      assertThat(app.dump()).doesNotContain("text \"notes.txt\"");
      app.send(new Settings.Set("project_panel.hide_hidden", "false")).settle();
      assertThat(app.dump()).contains("text \".hidden\"");
      app.send(new Projects.Open(other)).settle();
      assertThat(app.state().root()).isEqualTo(other);
      assertThat(PadView.rows(app.state()))
          .filteredOn(PadView.Row::project)
          .extracting(PadView.Row::path)
          .as("the working project comes first")
          .containsExactly(other, root);
    } finally {
      try (var walk = Files.walk(other)) {
        walk.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
      }
    }
  }

  /** The panel's eye button shows the hidden files, and hides them again. */
  @Example
  void theOptionsMenuShowsHiddenFiles() {
    var app = pad();
    assertThat(app.dump()).doesNotContain("text \".env\"");
    assertThat(PadView.rows(app.state())).filteredOn(PadView.Row::project).hasSize(1);
    ProjectTreeShots.options(app);
    app.press("Show Hidden Files").settle();
    assertThat(app.dump()).contains("text \".env\"");
    ProjectTreeShots.options(app);
    app.press("Show Hidden Files").settle();
    assertThat(app.dump()).doesNotContain("text \".env\"");
  }

  private static void click(Headless<Pad.Model, Pad.Msg> app, String sends) {
    var line =
        app.dump().lines().filter(l -> l.contains("onPress=" + sends)).findFirst().orElseThrow();
    var nums = line.substring(line.indexOf('[') + 1, line.indexOf(']')).split("[ ,x]+");
    app.click(Float.parseFloat(nums[0]) + 4, Float.parseFloat(nums[1]) + 4).settle();
  }

  @Example
  void indentAndGuidesFollowTheirSettings() {
    var app = pad().send(new Pad.Toggle(root.resolve("src"))).settle();
    assertThat(PadView.rows(app.state())).extracting(PadView.Row::depth).contains(1);
    var k = new Kit<Pad.Msg>(Ui.of(), Theme.light());
    assertThat(PadView.guides(k, 2, 20, true).children()).hasSize(2);
    var lined =
        box(box(PadView.guides(k, 1, 20, true).children().getFirst()).children().getFirst());
    assertThat(lined.style().background()).isPresent();
    var bare =
        box(box(PadView.guides(k, 1, 20, false).children().getFirst()).children().getFirst());
    assertThat(bare.style().background()).isEmpty();
    app.send(new Settings.Set("project_panel.indent_size", "30")).settle();
    assertThat(app.dump()).contains("width=30");
  }

  @Example
  void theShownFileIsRevealedInThePanelWhenTheSettingIsOn() {
    var app = pad().send(new Pad.Open(root.resolve("src/deep/Inner.java"))).settle();
    assertThat(app.state().expanded()).doesNotContain(root.resolve("src/deep"));
    var revealing =
        pad("project_panel.auto_reveal_entries", "true")
            .send(new Pad.Open(root.resolve("src/deep/Inner.java")))
            .settle();
    assertThat(revealing.state().expanded())
        .contains(root.resolve("src"), root.resolve("src/deep"));
    assertThat(revealing.dump()).contains("text \"Inner.java\"");
  }

  @Example
  void gitColoursLeaveThePanelAndComeToTabsAsTheSettingsSay() throws IOException {
    var git = new ScriptedGit(root).entries(new Git.Untracked("b.txt"));
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            git);
    var app = pad(() -> {}, env);
    var tinted = colour(line(app.dump(), "text \"b.txt\""));
    assertThat(tinted).isNotEmpty();
    app.send(new Settings.Set("project_panel.git_status", "false")).settle();
    assertThat(colour(line(app.dump(), "text \"b.txt\""))).isNotEqualTo(tinted);
    app.send(new Settings.Set("tabs.git_status", "true"))
        .send(new Pad.Open(root.resolve("b.txt")))
        .settle();
    assertThat(colour(line(tabStrip(app), "text \"b.txt\""))).isEqualTo(tinted);
  }

  private static Node.Box<Pad.Msg> box(Node<Pad.Msg> n) {
    return (Node.Box<Pad.Msg>) (n instanceof Node.Keyed<Pad.Msg> k ? k.node() : n);
  }

  private static String line(String dump, String what) {
    int at = dump.indexOf(what);
    assertThat(at).as(what).isGreaterThanOrEqualTo(0);
    int end = dump.indexOf('\n', at);
    return dump.substring(at, end < 0 ? dump.length() : end);
  }

  private static String colour(String line) {
    var m = Pattern.compile("color=(#[0-9A-F]{8})").matcher(line);
    return m.find() ? m.group(1) : "";
  }
}
