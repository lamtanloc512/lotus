package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Indent;
import lotus.api.Position;
import lotus.pad.files.Disk;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * {@link Workbench}'s laws: the folder panel shows some of a folder's entries, each once, hidden
 * ones only when asked, in an order that sorting again keeps; the tab after a close is one that is
 * open; limiting the tabs closes only saved, unpinned tabs that are not shown, and stops at the
 * limit.
 */
class WorkbenchLawsTest {

  private static final Path ROOT = Path.of("/project");

  @Provide
  Arbitrary<List<Disk.Entry>> entries() {
    var name =
        Arbitraries.of(
            "src", ".git", "b.txt", ".env", "A.md", "zeta", "x.log", "Docs", "node_modules");
    return name.set()
        .ofMaxSize(9)
        .flatMap(names ->
            Arbitraries.of(true, false)
                .list()
                .ofSize(names.size())
                .map(folders -> {
                  var out = new ArrayList<Disk.Entry>();
                  int i = 0;
                  for (var n : names) {
                    out.add(new Disk.Entry(ROOT.resolve(n), folders.get(i++)));
                  }
                  return out;
                }));
  }

  @Provide
  Arbitrary<Prefs> prefs() {
    return Arbitraries.of("directories_first", "mixed", "files_first")
        .flatMap(sort ->
            Arbitraries.of(true, false)
                .flatMap(hide ->
                    Arbitraries.of("", "*.log", WorkbenchSettings.EXCLUSIONS)
                        .map(globs ->
                            Prefs.DEFAULT
                                .option("project_panel.sort_mode", sort)
                                .option("project_panel.hide_hidden", String.valueOf(hide))
                                .option("file_scan_exclusions", globs))));
  }

  @Property(tries = 400)
  void thePanelShowsSomeEntriesOnceInAStableOrder(
      @ForAll("entries") List<Disk.Entry> entries, @ForAll("prefs") Prefs prefs) {
    var m = Pad.initial(ROOT).prefs(prefs);
    var shown = Workbench.shown(m, entries);
    assertThat(entries).containsAll(shown);
    assertThat(shown).doesNotHaveDuplicates();
    assertThat(Workbench.shown(m, shown)).isEqualTo(shown);
    if (Workbench.on(m, "project_panel.hide_hidden")) {
      assertThat(shown).noneMatch(e -> e.name().startsWith("."));
    }
    assertThat(shown).noneMatch(e -> Workbench.excluded(m, e.path()));
  }

  @Property(tries = 300)
  void theEntriesKeptForAFolderFollowEverySettingChange(
      @ForAll("entries") List<Disk.Entry> entries,
      @ForAll("prefs") Prefs first,
      @ForAll("prefs") Prefs then) {
    for (var prefs : List.of(first, then, first)) {
      var m = Pad.initial(ROOT).prefs(prefs);
      var kept = Workbench.shown(m, entries);
      assertThat(kept).isEqualTo(Workbench.shown(m, new ArrayList<>(entries)));
      assertThat(Workbench.shown(m, entries)).isSameAs(kept);
    }
  }

  private static Pad.Model tabs(
      int count, List<Boolean> dirty, List<Boolean> pinned, int active, String max) {
    var m = Pad.initial(ROOT).prefs(Prefs.DEFAULT.option("max_tabs", max));
    var list = new ArrayList<Pad.Tab>();
    for (int i = 0; i < count; i++) {
      var text = "t" + i;
      list.add(
          new Pad.Doc(
              i + 1,
              Optional.of(ROOT.resolve(text)),
              text,
              dirty.get(i) ? "edited" : text,
              text,
              Disk.Eol.LF,
              new Position(1, 1, 0, 0),
              Indent.spaces(4),
              false,
              pinned.get(i)));
    }
    return m.docs(list, Math.min(active, count - 1));
  }

  @Property(tries = 400)
  void limitingClosesOnlySavedHiddenUnpinnedTabs(
      @ForAll @IntRange(min = 1, max = 8) int count,
      @ForAll("flags") List<Boolean> dirty,
      @ForAll("flags") List<Boolean> pinned,
      @ForAll @IntRange(min = 0, max = 7) int active,
      @ForAll @IntRange(min = 0, max = 6) int max) {
    var m = tabs(count, dirty, pinned, active, String.valueOf(max));
    var after = Workbench.limited(m);
    assertThat(m.docs()).containsAll(after.docs());
    assertThat(after.tab()).isEqualTo(m.tab());
    for (var closed : m.docs()) {
      if (!after.docs().contains(closed)) {
        assertThat(closed.dirty() || closed.pinned()).isFalse();
      }
    }
    if (max == 0) {
      assertThat(after.docs()).isEqualTo(m.docs());
    } else if (after.docs().size() > max) {
      assertThat(after.docs())
          .allMatch(t -> t.dirty() || t.pinned() || after.tab().filter(t::equals).isPresent());
    } else {
      assertThat(after.docs().size()).isEqualTo(Math.min(max, m.docs().size()));
    }
  }

  @Provide
  Arbitrary<List<Boolean>> flags() {
    return Arbitraries.of(true, false).list().ofSize(8);
  }

  @Property(tries = 200)
  void theTabAfterACloseIsOpen(
      @ForAll @IntRange(min = 1, max = 9) int left,
      @ForAll @IntRange(min = 0, max = 9) int closed,
      @ForAll boolean leftNeighbour) {
    var m =
        Pad.initial(ROOT)
            .prefs(
                Prefs.DEFAULT.option(
                    "tabs.activate_on_close", leftNeighbour ? "left_neighbour" : "neighbour"));
    int at = Math.min(closed, left);
    assertThat(Workbench.afterClose(m, at, left)).isBetween(0, left - 1);
  }
}
