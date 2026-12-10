package lotus.studio.application.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.References;
import lotus.studio.domain.lsp.ReferencesMessage;
import lotus.studio.domain.lsp.ResultsTabs;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The results tabs' handler: a short choice is a popup and more a tab, a new search replaces the
 * tab that is not pinned, the keyboard walks the places and Enter goes to one, Escape goes back,
 * and the Problems tab opens and is read again.
 */
class ReferencesHandlerTest {

  private static final Path FILE = Path.of("/p/A.java");
  private static final Path OTHER = Path.of("/p/B.java");

  private final ReferencesHandler handler = new ReferencesHandler();

  private static Studio withFile() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    return s.editors(
        EditorRules.opened(
            Editors.NONE, FILE, new Contents.Text(Rope.of("class A {}\n"), "\n", "UTF-8")));
  }

  private static References.Hit hit(Path file, int line) {
    return new References.Hit(file, new Lsp.Span(new Lsp.Pos(line, 0), new Lsp.Pos(line, 1)), "");
  }

  private static References.Query query(References.Kind kind) {
    return new References.Query(kind, "reference", "References", "A", FILE, new Lsp.Pos(0, 0));
  }

  private static References.Loaded loaded(int n) {
    var hits = new ArrayList<References.Hit>();
    for (int i = 0; i < n; i++) {
      hits.add(hit(OTHER, i));
    }
    return new References.Loaded(hits, Map.of(), n);
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send x) {
            out.accept(x.message());
          }
        })
        .toList();
  }

  private Studio found(Studio s, References.Kind kind, References.Where where, int n) {
    return handler
        .update(
            s,
            new ReferencesMessage.Found(
                query(kind), Optional.of(FILE), where, Result.ok(loaded(n))))
        .state();
  }

  @Example
  void aShortChoiceIsAPopupAndMoreAreATab() {
    var s = withFile();
    var few = found(s, References.Kind.PLACES, References.Where.CHOICE, References.POPUP_MAX);
    assertThat(CodeRules.choice(few.lsp())).isPresent();
    assertThat(few.editors().tabs()).hasSize(1);
    var many = found(s, References.Kind.PLACES, References.Where.CHOICE, References.POPUP_MAX + 1);
    assertThat(CodeRules.choice(many.lsp())).isEmpty();
    assertThat(many.editors().current()).get().isInstanceOf(Tab.Results.class);
    var none =
        handler.update(
            s,
            new ReferencesMessage.Found(
                query(References.Kind.REFERENCES),
                Optional.of(FILE),
                References.Where.TAB,
                Result.ok(loaded(0))));
    assertThat(none.state().toasts().shown())
        .singleElement()
        .satisfies(t -> assertThat(t.title()).isEqualTo("No references found for A"));
  }

  @Example
  void aNewSearchReplacesTheTabThatIsNotPinned() {
    var s = withFile();
    var one = found(s, References.Kind.INCOMING, References.Where.TAB, 2);
    var two = found(one, References.Kind.INCOMING, References.Where.TAB, 3);
    assertThat(two.editors().tabs()).hasSize(2);
    var tab = (Tab.Results) two.editors().current().orElseThrow();
    assertThat(tab.view().size()).isEqualTo(3);
    var pinned = handler.update(two, new ReferencesMessage.TogglePin(tab.file())).state();
    var three = found(pinned, References.Kind.INCOMING, References.Where.TAB, 4);
    assertThat(three.editors().tabs()).hasSize(3);
    assertThat(ResultsTabs.find(three.editors(), tab.file()).orElseThrow().view().size())
        .isEqualTo(3);
  }

  @Example
  void theKeyboardWalksThePlacesEnterGoesAndEscapeGoesBack() {
    var s = found(withFile(), References.Kind.REFERENCES, References.Where.TAB, 3);
    var tab = (Tab.Results) s.editors().current().orElseThrow();
    assertThat(tab.view().selected()).contains(hit(OTHER, 0));
    var moved = handler.update(s, new ReferencesMessage.Move(tab.file(), -1)).state();
    var now = ResultsTabs.find(moved.editors(), tab.file()).orElseThrow();
    assertThat(now.view().selected()).contains(hit(OTHER, 2));
    var entered = handler.update(moved, new ReferencesMessage.Enter(tab.file()));
    assertThat(sent(entered))
        .containsExactly(new LspMessage.GoTo(new Lsp.Location(OTHER, hit(OTHER, 2).span())));
    assertThat(entered.state().lsp().back()).hasSize(1);
    var back = handler.update(moved, new ReferencesMessage.Escape(tab.file())).state();
    assertThat(back.editors().shown()).contains(FILE);
  }

  @Example
  void theProblemsTabOpensOnceAndIsShownAgain() {
    var s = withFile();
    var read =
        handler
            .update(
                s,
                new ReferencesMessage.ProblemsRead(
                    true, Result.ok(new References.Loaded(List.of(), Map.of(), 0))))
            .state();
    var tab = ResultsTabs.problemsTab(read.editors()).orElseThrow();
    assertThat(tab.name()).isEqualTo("Problems");
    var away = read.editors(EditorRules.show(read.editors(), FILE));
    var again = handler.update(away, new ReferencesMessage.ShowProblems()).state();
    assertThat(again.editors().shown()).contains(tab.file());
    assertThat(again.editors().tabs()).hasSize(2);
  }
}
