package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Rope;
import lotus.studio.domain.editor.Tab;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What the language servers are told when the tabs change ({@link LspRules#sync}). */
class LspRulesLawsTest {

  private static final List<Path> FILES =
      List.of(Path.of("/p/A.java"), Path.of("/p/B.java"), Path.of("/p/C.java"), Path.of("/p/D"));

  /** A tab per file chosen, each with a text of a few letters, saved or not. */
  @Provide
  Arbitrary<List<Tab>> tabs() {
    var one =
        Combinators.combine(
                Arbitraries.of(FILES),
                Arbitraries.strings().withChars("ab").ofMaxLength(3),
                Arbitraries.of(true, false))
            .as((file, text, saved) -> {
              var d = Tab.Doc.read(file, Rope.of("x"), "\n", "UTF-8");
              var edited = d.text(Rope.of(text));
              return (Tab) (saved ? edited.saved(edited.text()) : edited);
            });
    return one.list()
        .ofMaxSize(4)
        .map(list -> {
          var byFile = new HashMap<Path, Tab>();
          list.forEach(t -> byFile.putIfAbsent(t.file(), t));
          return List.copyOf(byFile.values());
        });
  }

  /** Law: the same tabs tell nothing, and use no number. */
  @Property
  void theSameTabsTellNothing(@ForAll("tabs") List<Tab> tabs, @ForAll long seq) {
    var sync = LspRules.sync(tabs, tabs, seq);
    assertThat(sync.updates()).isEmpty();
    assertThat(sync.seq()).isEqualTo(seq);
  }

  /** Law: the updates are numbered one after another from the one after {@code seq}. */
  @Property
  void eachUpdateHasTheNextNumber(
      @ForAll("tabs") List<Tab> before, @ForAll("tabs") List<Tab> after) {
    var sync = LspRules.sync(before, after, 10);
    for (int i = 0; i < sync.updates().size(); i++) {
      assertThat(sync.updates().get(i).seq()).isEqualTo(11 + i);
    }
    assertThat(sync.seq()).isEqualTo(10 + sync.updates().size());
  }

  /**
   * Law: the documents the servers hold, folded over the updates from those of {@code before}, are
   * the text tabs of {@code after}, with their texts.
   */
  @Property
  void foldingTheUpdatesGivesTheTabs(
      @ForAll("tabs") List<Tab> before, @ForAll("tabs") List<Tab> after) {
    var held = texts(before);
    for (var u : LspRules.sync(before, after, 0).updates()) {
      switch (u) {
        case DocSync.Open(var f, var text, var n) -> {
          assertThat(held).doesNotContainKey(f);
          held.put(f, text.toString());
        }
        case DocSync.Change(var f, var text, var n) -> {
          assertThat(held).containsKey(f);
          held.put(f, text.toString());
        }
        case DocSync.Save(var f, var n) -> assertThat(held).containsKey(f);
        case DocSync.Close(var f, var n) -> assertThat(held.remove(f)).isNotNull();
      }
    }
    assertThat(held).isEqualTo(texts(after));
  }

  /** Law: from no tabs, every text tab opens and nothing else is said. */
  @Property
  void reopeningOpensEveryTab(@ForAll("tabs") List<Tab> tabs) {
    var sync = LspRules.reopen(tabs, 0);
    assertThat(sync.updates()).allMatch(u -> u instanceof DocSync.Open);
    assertThat(sync.updates()).hasSize(tabs.size());
  }

  /** Law: a missing server is noted once; saying it again changes nothing. */
  @Property
  void aMissingServerIsNotedOnce(@ForAll("languages") List<String> languages) {
    var missing = new ArrayList<MissingServer>();
    for (var l : languages) {
      missing.add(new MissingServer(l, l + "-ls", Optional.empty(), false, false));
    }
    var once = LspRules.missing(LspState.NONE, missing);
    assertThat(LspRules.missing(once, missing)).isSameAs(once);
    assertThat(once.told()).containsExactlyInAnyOrderElementsOf(Set.copyOf(languages));
    for (var l : languages) {
      assertThat(Lsp.Status.stateOf(once.status().get(l))).isEqualTo(Lsp.ServerState.MISSING);
    }
  }

  @Provide
  Arbitrary<List<String>> languages() {
    return Arbitraries.of("go", "rust", "kotlin", "python").list().ofMaxSize(5);
  }

  /** Law: an empty list of problems clears the file's; a later report replaces an earlier. */
  @Property
  void theLastReportOfAFileWins(@ForAll boolean clearAtEnd) {
    var file = FILES.getFirst();
    var one =
        new Lsp.Diagnostic(
            new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 1)), Lsp.Severity.ERROR, "e", "s");
    var s = LspRules.event(LspState.NONE, new Lsp.Diagnostics(file, List.of(one, one)));
    s = LspRules.event(s, new Lsp.Diagnostics(file, clearAtEnd ? List.of() : List.of(one)));
    assertThat(s.of(file)).hasSize(clearAtEnd ? 0 : 1);
    assertThat(s.problems().containsKey(file)).isEqualTo(!clearAtEnd);
  }

  private static Map<Path, String> texts(List<Tab> tabs) {
    var out = new HashMap<Path, String>();
    for (var t : tabs) {
      if (t instanceof Tab.Doc d) {
        out.put(d.file(), d.text().toString());
      }
    }
    return out;
  }
}
