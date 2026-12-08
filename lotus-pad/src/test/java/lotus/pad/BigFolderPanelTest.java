package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.files.Disk;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * A folder of any size costs the panel a bounded number of rows, so the window stays responsive on
 * a folder of tens of thousands of files (an expanded 5,000-file folder was 63 ms a frame before
 * the cap).
 */
class BigFolderPanelTest {

  private static final Path ROOT = Path.of("/proj");

  private static List<Disk.Entry> files(Path folder, int n) {
    var out = new ArrayList<Disk.Entry>();
    for (int i = 0; i < n; i++) {
      out.add(new Disk.Entry(folder.resolve("f" + i + ".txt"), false));
    }
    return out;
  }

  @Property
  void aFolderShowsAtMostTheCapAndSaysHowManyAreLeft(
      @ForAll @IntRange(min = 0, max = 3_000) int n) {
    var model = Pad.initial(ROOT).tree(Map.of(ROOT, files(ROOT, n)), Set.of(ROOT));
    var rows = PadView.rows(model);
    int shown = (int) rows.stream().filter(r -> r.hidden() == 0 && !r.project()).count();
    assertThat(shown).isEqualTo(Math.min(n, PadView.FOLDER_ROWS));
    var notes = rows.stream().filter(r -> r.hidden() > 0).toList();
    assertThat(notes).hasSize(n > PadView.FOLDER_ROWS ? 1 : 0);
    notes.forEach(note -> assertThat(note.hidden()).isEqualTo(n - PadView.FOLDER_ROWS));
    assertThat(rows.size()).isLessThanOrEqualTo(PadView.FOLDER_ROWS + 2);
  }

  @Example
  void everyOpenFolderHasItsOwnCap() {
    var sub = ROOT.resolve("sub");
    var listings = new HashMap<Path, List<Disk.Entry>>();
    var top = new ArrayList<>(List.of(new Disk.Entry(sub, true)));
    top.addAll(files(ROOT, 1_500));
    listings.put(ROOT, top);
    listings.put(sub, files(sub, 2_000));
    var model = Pad.initial(ROOT).tree(listings, new HashSet<>(List.of(ROOT, sub)));
    var rows = PadView.rows(model);
    assertThat(rows).hasSize(2 * PadView.FOLDER_ROWS + 3);
    assertThat(rows.stream().filter(r -> r.hidden() > 0).map(PadView.Row::hidden))
        .containsExactly(1_000, 501);
    assertThat(rows.stream().filter(r -> r.hidden() > 0).map(PadView.Row::depth))
        .containsExactly(2, 1);
  }

  @Example
  void theWindowBuildsTheCappedRowsAndNotesTheRest() throws IOException {
    var root = Files.createTempDirectory("bigfolder");
    try {
      for (int i = 0; i < PadView.FOLDER_ROWS + 300; i++) {
        Files.writeString(root.resolve(String.format("file%05d.txt", i)), "");
      }
      var app =
          Headless.start(
                  Lotuspad.program(root, Theme.light()),
                  Size.of(1200, 800),
                  TextMeasurer.monospace(),
                  Platform.MAC)
              .send(new Harness.ShowView(Harness.View.EDITOR))
              .settle();
      assertThat(app.dump()).contains("text \"file00000.txt\"").doesNotContain("file01299.txt");
      app.scroll(100, 400, 1_000_000).idle();
      assertThat(app.dump())
          .contains("300 more, find them with quick open")
          .doesNotContain("file01299.txt");
    } finally {
      try (var walk = Files.walk(root)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }
}
