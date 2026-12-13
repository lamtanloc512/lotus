package lotus.studio.application.outline;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.Outline;
import lotus.studio.domain.outline.OutlineMessage;
import lotus.studio.domain.panes.PanesRules;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The Outline page: showing it takes the sidebar from Git and Search and shows the sidebar; another
 * page shown takes it back; a press goes to the symbol; Collapse All folds every symbol that holds
 * others and Expand All unfolds them.
 */
class OutlineHandlerTest {

  private static final Path FILE = Path.of("/p/A.java");

  private final OutlineHandler handler = new OutlineHandler();
  private final OutlineYields yields = new OutlineYields();

  private static Lsp.Symbol symbol(String name, int depth, int line) {
    var span = new Lsp.Span(new Lsp.Pos(line, 0), new Lsp.Pos(line, 4));
    return new Lsp.Symbol(
        name, Lsp.SymbolKind.CLASS, "", new Lsp.Location(FILE, span), depth, span);
  }

  private static final List<Lsp.Symbol> SYMBOLS =
      List.of(symbol("A", 0, 0), symbol("b", 1, 1), symbol("C", 0, 2), symbol("d", 1, 3));

  private static Studio open() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var text = Rope.of("a\nb\nc\nd\n");
    var e = EditorRules.opened(s.editors(), FILE, new Contents.Text(text, "\n", "UTF-8"));
    s = s.editors(PanesRules.settle(e));
    return s.lsp(s.lsp().outline(new Outline.Ready(FILE, text, SYMBOLS)));
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send m) {
            out.accept(m.message());
          }
        })
        .toList();
  }

  @Example
  void showingItTakesTheSidebarAndAnotherPageTakesItBack() {
    var s = open().sidebar(false);
    var g = s.git();
    s = s.git(g.page(g.page().shown(true)));
    var shown = handler.update(s, new OutlineMessage.Show()).state();
    assertThat(shown.outlinePage().shown()).isTrue();
    assertThat(shown.sidebar()).isTrue();
    assertThat(shown.git().page().shown()).isFalse();
    Message git = new GitPageMessage.Show(true);
    assertThat(yields.react(shown, git, Next.of(shown)).state().outlinePage().shown()).isFalse();
    Message search = new ProjectSearchMessage.Show();
    assertThat(yields.react(shown, search, Next.of(shown)).state().outlinePage().shown()).isFalse();
    Message other = new OutlineMessage.FoldAll(false);
    assertThat(yields.react(shown, other, Next.of(shown)).state()).isSameAs(shown);
  }

  @Example
  void aPressGoesToTheSymbol() {
    var next = handler.update(open(), new OutlineMessage.Go(SYMBOLS.get(1)));
    assertThat(sent(next)).containsExactly(new LspMessage.GoTo(SYMBOLS.get(1).at()));
  }

  @Example
  void searchingSetsTheQueryAndLeavingItShowsEverythingAgain() {
    var s = open();
    var searching = handler.update(s, new OutlineMessage.Search("b"));
    assertThat(searching.state().outlinePage().query()).isEqualTo("b");
    assertThat(searching.state().outlinePage().shown()).isEqualTo(s.outlinePage().shown());
    assertThat(searching.state().outlinePage().collapsed()).isEqualTo(s.outlinePage().collapsed());
    assertThat(searching.cmd()).isInstanceOf(Cmd.None.class);
    var cleared = handler.update(searching.state(), new OutlineMessage.Search(""));
    assertThat(cleared.state().outlinePage().query()).isEmpty();
  }

  @Example
  void collapseAllFoldsTheHoldersAndExpandAllUnfolds() {
    var folded = handler.update(open(), new OutlineMessage.FoldAll(true)).state();
    assertThat(folded.outlinePage().collapsed()).containsExactlyInAnyOrder("A", "C");
    var one = handler.update(folded, new OutlineMessage.Fold("A")).state();
    assertThat(one.outlinePage().collapsed()).containsExactly("C");
    var open = handler.update(one, new OutlineMessage.FoldAll(false)).state();
    assertThat(open.outlinePage().collapsed()).isEmpty();
  }
}
