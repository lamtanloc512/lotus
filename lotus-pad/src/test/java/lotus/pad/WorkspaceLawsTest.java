package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.scope.AgentSettings;
import lotus.api.Axis;
import lotus.api.Result;
import lotus.api.Viewport;
import lotus.kit.Hue;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;
import org.assertj.core.api.Assertions;

/**
 * The window kept between launches: its text reads back as written, ignores what it does not know,
 * and never throws.
 */
class WorkspaceLawsTest {

  static final List<String> NAMES =
      List.of(
          "/p/a.txt",
          "/p/dir with space/b.md",
          "/p/ünï/c 1.py",
          "/p/x y  z.java",
          "/p/-",
          "/p/😀.txt");

  @Provide
  Arbitrary<Workspace.FileTab> fileTab() {
    return Combinators.combine(
            Arbitraries.of(NAMES).map(Path::of),
            Arbitraries.of(true, false),
            Arbitraries.of(true, false),
            Arbitraries.integers().between(0, 5000),
            Arbitraries.integers().between(0, 5000),
            Arbitraries.integers().between(0, 900),
            Arbitraries.integers().between(0, 900).list().ofMaxSize(4))
        .as((p, preview, pinned, anchor, caret, top, folds) ->
            new Workspace.FileTab(p, preview, pinned, anchor, caret, new Viewport(top, folds)));
  }

  /** A pane tree over {@code files} files, small. */
  Arbitrary<Workspace.Pane> pane(int files, int depth) {
    var leaf =
        Arbitraries.integers()
            .between(0, files - 1)
            .list()
            .ofMinSize(1)
            .ofMaxSize(3)
            .uniqueElements()
            .flatMap(tabs ->
                Arbitraries.integers()
                    .between(0, tabs.size() - 1)
                    .map(i -> (Workspace.Pane) new Workspace.Leaf(tabs, tabs.get(i), false)));
    if (depth == 0) {
      return leaf;
    }
    return Arbitraries.oneOf(
        leaf,
        Combinators.combine(
                Arbitraries.of(Axis.ROW, Axis.COLUMN),
                Arbitraries.floats().between(0.1f, 0.9f),
                pane(files, depth - 1),
                pane(files, depth - 1))
            .as((axis, ratio, a, b) -> (Workspace.Pane) new Workspace.Split(axis, ratio, a, b)));
  }

  @Provide
  Arbitrary<Workspace> workspaces() {
    var model =
        Combinators.combine(
                Arbitraries.of(AgentSettings.Provider.values()),
                Arbitraries.of("", "http://localhost:11434/v1", "https://opencode.ai/zen/v1"),
                Arbitraries.of("claude-opus-4-5", "gpt-6.1 terra", "qwen/qwen3:8b"),
                Arbitraries.of(AgentSettings.Effort.values()))
            .as(Workspace.Model::new)
            .optional(0.5);
    var draft =
        Arbitraries.oneOf(
            Arbitraries.of(
                "", "", "fix it", "two\nlines\r\n", " lead and trail ", "a \\n b\\", "ünï 😀"),
            Arbitraries.strings().ofMaxLength(12));
    var session =
        Combinators.combine(
                Arbitraries.of("20261203-103111-d3ba-s1", "x-s2", "a b").optional(0.6),
                model,
                draft,
                Arbitraries.of(true, false, false),
                Arbitraries.of(true, false, false),
                Arbitraries.of("Refactor", "two  words", "ünï 😀", "a \\n b\\", "x").optional(0.4),
                Arbitraries.of(Hue.values()).optional(0.4))
            .as((file, m, d, collapsed, apart, name, hue) ->
                new Workspace.SessionTab(
                    file, m, Map.of(), Optional.empty(), d, collapsed, apart, name, hue));
    var folder = Arbitraries.of("/p", "/p/with space", "/q/ünï").map(Path::of);
    var git =
        Combinators.combine(
                Arbitraries.of(GitPanel.Listing.values()),
                Arbitraries.of(GitPanel.Grouping.values()))
            .as(Workspace.GitLook::new);
    var shells =
        Combinators.combine(
                Arbitraries.of(true, false),
                folder.list().ofMaxSize(3),
                Arbitraries.integers().between(-1, 3),
                git)
            .as(Tuple::of);
    var flags =
        Combinators.combine(
                Arbitraries.of(true, false),
                Arbitraries.of(true, false),
                Arbitraries.of(Workspace.Page.values()),
                Arbitraries.of(true, false))
            .as(Tuple::of);
    return fileTab()
        .list()
        .ofMaxSize(5)
        .flatMap(files ->
            Combinators.combine(
                    flags,
                    shells,
                    session.list().ofMaxSize(4),
                    Arbitraries.integers().between(-1, 4),
                    Arbitraries.integers().between(-1, 5),
                    files.isEmpty()
                        ? Arbitraries.just(Optional.<Workspace.Pane>empty())
                        : pane(files.size(), 2).optional(0.5))
                .as((f, sh, sessions, shown, active, panes) ->
                    new Workspace(
                        f.get1(),
                        f.get2(),
                        f.get3(),
                        f.get4(),
                        sessions,
                        shown,
                        files,
                        active,
                        panes,
                        sh.get1(),
                        sh.get2(),
                        sh.get3(),
                        sh.get4(),
                        files.isEmpty() ? List.of() : List.of(files.size() - 1),
                        files.size() > 1 ? files.size() - 1 : -1,
                        f.get4() != (shown % 2 == 0))))
        .flatMap(w ->
            w.shells().isEmpty()
                ? Arbitraries.just(w)
                : Combinators.combine(
                        Arbitraries.integers().between(0, w.shells().size() - 1),
                            Arbitraries.integers().between(0, 6),
                        Arbitraries.of(true, false),
                            Arbitraries.of("zsh", "npm run dev", "", "ünï x"))
                    .as(Workspace.TermTab::new)
                    .list()
                    .ofMaxSize(2)
                    .map(terms ->
                        new Workspace(
                            w.agent(),
                            w.sidebar(),
                            w.page(),
                            w.right(),
                            w.sessions(),
                            w.session(),
                            w.files(),
                            w.active(),
                            w.panes(),
                            w.terminal(),
                            w.shells(),
                            w.shell(),
                            w.git(),
                            w.docked(),
                            w.dockShown(),
                            w.otherRight(),
                            terms,
                            terms.size() * 160.25f)))
        .flatMap(w ->
            Combinators.combine(asked(), asked(), asked())
                .as((q, in, out) ->
                    new Workspace(
                        w.agent(),
                        w.sidebar(),
                        w.page(),
                        w.right(),
                        w.sessions(),
                        w.session(),
                        w.files(),
                        w.active(),
                        w.panes(),
                        w.terminal(),
                        w.shells(),
                        w.shell(),
                        w.git(),
                        w.docked(),
                        w.dockShown(),
                        w.otherRight(),
                        w.terms(),
                        w.terminalHeight(),
                        w.pins(),
                        new Workspace.Searched(q, in, out))));
  }

  /** What a search field may hold: globs, spaces at either end, backslashes, line breaks. */
  private static Arbitrary<String> asked() {
    return Arbitraries.of(
        "", "alpha", " src/**/*.java, *.md ", "{a,b}/**", "a\\b", "two\nlines", "ünï");
  }

  /** Law: decoding a workspace gives back what was encoded. */
  @Property
  void aWorkspaceReadsBackAsWritten(@ForAll("workspaces") Workspace w) {
    assertThat(Workspace.decode(Workspace.encode(w))).isEqualTo(Result.ok(w));
  }

  /** Law: a draft's text kept on one line reads back as it was, and holds no line break. */
  @Property
  void aDraftKeptOnOneLineReadsBack(@ForAll String text) {
    var line = Workspace.escaped(text);
    assertThat(line).doesNotContain("\n", "\r");
    assertThat(Workspace.unescaped(line)).isEqualTo(text);
  }

  /** Law: encoding what was decoded gives the same text (the text is canonical). */
  @Property
  void theTextIsTheSameOnTheWayBack(@ForAll("workspaces") Workspace w) {
    var text = Workspace.encode(w);
    assertThat(Workspace.decode(text).map(Workspace::encode)).isEqualTo(Result.ok(text));
  }

  /** Law: lines a newer Lotuspad adds, anywhere, and a newer version, change nothing. */
  @Property
  void linesItDoesNotKnowAreIgnored(
      @ForAll("workspaces") Workspace w,
      @ForAll("strangers") List<String> extra,
      @ForAll boolean newer) {
    var lines = new ArrayList<>(Workspace.encode(w).lines().toList());
    int at = 1;
    for (var line : extra) {
      lines.add(Math.min(at, lines.size()), line);
      at += 2;
    }
    if (newer) {
      lines.set(0, Workspace.HEADER + " 7");
    }
    assertThat(Workspace.decode(String.join("\n", lines) + "\n")).isEqualTo(Result.ok(w));
  }

  @Provide
  Arbitrary<List<String>> strangers() {
    return Arbitraries.of(
            "zoom 1.5", "future-key a b c", "split-view on", "x", "", "  ", "minimap-width 90")
        .list()
        .ofMaxSize(4);
  }

  /** Law: any text reads without throwing: a window or a reason. */
  @Property
  void anyTextReadsWithoutThrowing(@ForAll String text) {
    Workspace.decode(text);
    Workspace.decode(Workspace.HEADER + " 1\n" + text);
  }

  /** Law: a saved window cut anywhere is a window or an error, never an exception. */
  @Property
  void aWorkspaceCutShortNeverThrows(@ForAll("workspaces") Workspace w, @ForAll double cut) {
    var text = Workspace.encode(w);
    Workspace.decode(text.substring(0, (int) (Math.abs(cut) % 1 * text.length())));
  }

  /**
   * Law: a workspace holds no place outside its tabs (files, then terminals), whatever the numbers
   * it was made with.
   */
  @Property
  void placesStayInsideWhatIsThere(@ForAll("workspaces") Workspace w) {
    int tabs = w.files().size() + w.terms().size();
    assertThat(w.active()).isBetween(tabs == 0 ? -1 : 0, Math.max(-1, tabs - 1));
    assertThat(w.terms())
        .allSatisfy(t -> assertThat(t.shell()).isBetween(0, w.shells().size() - 1));
    assertThat(w.session())
        .isBetween(w.sessions().isEmpty() ? -1 : 0, Math.max(-1, w.sessions().size() - 1));
    assertThat(w.shell())
        .isBetween(w.shells().isEmpty() ? -1 : 0, Math.max(-1, w.shells().size() - 1));
  }

  @Example
  void aTextThatIsNotOneIsRefused() {
    assertThat(Workspace.decode("hello")).isInstanceOf(Result.Err.class);
    assertThat(Workspace.decode("")).isInstanceOf(Result.Err.class);
    assertThat(Workspace.decode("lotuspad-workspace x\n")).isInstanceOf(Result.Err.class);
    assertThat(Workspace.decode("lotuspad-workspace 1\nfile 0 0 a b c d /x\n"))
        .isInstanceOf(Result.Err.class);
    assertThat(Workspace.decode("lotuspad-workspace 1\n")).isEqualTo(Result.ok(Workspace.EMPTY));
  }

  @Example
  void aPathWithALineBreakIsNotAFile() {
    Assertions.assertThatThrownBy(
            () -> new Workspace.FileTab(Path.of("/p/a\nb"), false, false, 0, 0, Viewport.START))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
