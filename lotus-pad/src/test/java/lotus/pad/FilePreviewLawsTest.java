package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Viewport;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Laws of the files open in the Agent view's panel: the list is bounded, holds a file once, shows one of its files or
 * the overview, keeps its order, and sends away the file shown least recently; the viewer's width stays in its bounds.
 */
class FilePreviewLawsTest {

    private static final List<String> PATHS = List.of("a.txt", "b.txt", "c.txt", "d.txt", "e.txt", "f.txt", "g.txt", "h.txt",
            "i.txt", "j.txt", "k.txt", "src/L.java");

    /** One thing done to the panel. */
    sealed interface Step {
        FilePreview apply(FilePreview p);
    }

    record Open(String path, FilePreview.Mode mode, int line) implements Step {
        public FilePreview apply(FilePreview p) {
            return p.open(path, mode, line);
        }
    }

    record Show(String path) implements Step {
        public FilePreview apply(FilePreview p) {
            return p.show(path);
        }
    }

    record Close(String path) implements Step {
        public FilePreview apply(FilePreview p) {
            return p.close(path);
        }
    }

    record Overview() implements Step {
        public FilePreview apply(FilePreview p) {
            return p.overview();
        }
    }

    record Read(String path) implements Step {
        public FilePreview apply(FilePreview p) {
            return p.read(path, new FilePreview.Missing());
        }
    }

    record Viewed(String path, int top) implements Step {
        public FilePreview apply(FilePreview p) {
            return p.viewed(path, new Viewport(top, List.of()));
        }
    }

    @Provide
    Arbitrary<String> paths() {
        return Arbitraries.of(PATHS);
    }

    @Provide
    Arbitrary<Step> steps() {
        return Arbitraries.oneOf(
                Combinators.combine(paths(), Arbitraries.of(FilePreview.Mode.class), Arbitraries.integers().between(0, 30))
                        .as(Open::new),
                paths().map(Show::new), paths().map(Close::new), Arbitraries.just(new Overview()), paths().map(Read::new),
                Combinators.combine(paths(), Arbitraries.integers().between(0, 500)).as(Viewed::new));
    }

    @Provide
    Arbitrary<List<Step>> history() {
        return steps().list().ofMaxSize(40);
    }

    private static FilePreview run(List<Step> steps) {
        var p = FilePreview.EMPTY;
        for (var s : steps) {
            p = s.apply(p);
        }
        return p;
    }

    private static List<String> paths(FilePreview p) {
        return p.tabs().stream().map(FilePreview.Tab::path).toList();
    }

    @Property
    void theListIsBoundedHoldsAFileOnceAndShowsOneOfItsFilesOrTheOverview(@ForAll("history") List<Step> steps) {
        var p = FilePreview.EMPTY;
        for (var s : steps) {
            p = s.apply(p);
            var open = paths(p);
            assertThat(open).hasSizeLessThanOrEqualTo(FilePreview.MAX).doesNotHaveDuplicates();
            p.shown().ifPresent(shown -> assertThat(open).contains(shown));
        }
    }

    @Property
    void openingShowsTheFileOnceAtTheLineAsked(@ForAll("history") List<Step> before, @ForAll("paths") String path,
                                               @ForAll @IntRange(min = 0, max = 30) int line) {
        var p = run(before).open(path, FilePreview.Mode.DIFF, line);
        assertThat(p.shown()).contains(path);
        assertThat(paths(p)).containsOnlyOnce(path);
        var tab = p.find(path).orElseThrow();
        assertThat(tab.mode()).isEqualTo(FilePreview.Mode.DIFF);
        assertThat(tab.line()).isEqualTo(line > 0 ? Optional.of(line) : Optional.empty());
    }

    @Property
    void openingAnOpenFileChangesNeitherTheCountNorTheOrder(@ForAll("history") List<Step> before, @ForAll("paths") String path) {
        var opened = run(before).open(path, FilePreview.Mode.FILE, 0);
        var again = opened.open(path, FilePreview.Mode.FILE, 0);
        assertThat(paths(again)).isEqualTo(paths(opened));
    }

    @Property
    void whatIsSentAwayIsTheFileShownLeastRecentlyNeverTheOneJustOpened(@ForAll("history") List<Step> before,
                                                                         @ForAll("paths") String path) {
        var was = run(before);
        var now = was.open(path, FilePreview.Mode.FILE, 0);
        var gone = new ArrayList<>(paths(was));
        gone.removeAll(paths(now));
        assertThat(gone).hasSizeLessThanOrEqualTo(1);
        for (var g : gone) {
            int used = was.find(g).orElseThrow().used();
            assertThat(was.tabs()).filteredOn(t -> !t.path().equals(path)).allSatisfy(t -> assertThat(t.used()).isGreaterThanOrEqualTo(used));
        }
        assertThat(paths(now)).contains(path);
    }

    @Property
    void theStripKeepsTheOrderThingsWereOpenedIn(@ForAll("history") List<Step> steps) {
        var order = new ArrayList<String>();
        var p = FilePreview.EMPTY;
        for (var s : steps) {
            var was = paths(p);
            p = s.apply(p);
            for (var path : paths(p)) {
                if (!was.contains(path)) {
                    order.remove(path); // opened again after it went: it comes last
                    order.add(path);
                }
            }
            var kept = order.stream().filter(paths(p)::contains).toList();
            assertThat(kept).as("the strip after %s", s).isEqualTo(paths(p).stream().filter(kept::contains).toList());
        }
    }

    @Property
    void closingRemovesTheFileAndNeverLeavesTheShownOneDangling(@ForAll("history") List<Step> before, @ForAll("paths") String path) {
        var was = run(before);
        var now = was.close(path);
        assertThat(paths(now)).doesNotContain(path);
        assertThat(paths(now)).containsExactlyElementsOf(paths(was).stream().filter(x -> !x.equals(path)).toList());
        now.shown().ifPresent(s -> assertThat(paths(now)).contains(s));
        if (!was.shown().equals(Optional.of(path))) {
            assertThat(now.shown()).isEqualTo(was.shown());
        }
        if (paths(now).isEmpty()) {
            assertThat(now.shown()).isEmpty();
        }
    }

    @Property
    void readingAndScrollingChangeNoTabsAndNothingShown(@ForAll("history") List<Step> before, @ForAll("paths") String path) {
        var was = run(before);
        for (var after : List.of(was.read(path, new FilePreview.Failed("no")), was.viewed(path, new Viewport(3, List.of())),
                was.unmarked(path, 7), was.mode(path, FilePreview.Mode.DIFF))) {
            assertThat(paths(after)).isEqualTo(paths(was));
            assertThat(after.shown()).isEqualTo(was.shown());
        }
    }

    @Property
    void theMarkOnALineComesOffOnlyForTheRevealItWasPutOnFor(@ForAll("paths") String path,
                                                            @ForAll @IntRange(min = 1, max = 30) int line) {
        var p = FilePreview.EMPTY.open(path, FilePreview.Mode.FILE, line);
        int reveal = p.find(path).orElseThrow().reveal();
        assertThat(p.unmarked(path, reveal + 1).find(path).orElseThrow().line()).contains(line);
        assertThat(p.unmarked(path, reveal).find(path).orElseThrow().line()).isEmpty();
        var again = p.open(path, FilePreview.Mode.FILE, line + 1); // a newer ask: the old timer does not take its mark off
        assertThat(again.unmarked(path, reveal).find(path).orElseThrow().line()).contains(line + 1);
    }

    // ---- the key a file is open under ---------------------------------------------------------------

    @Example
    void aFileIsOpenUnderOneKeyHoweverItsPathIsWritten() {
        var root = Path.of("/work/project");
        for (var spelling : List.of("src/A.java", "./src/A.java", "src//A.java", "src/x/../A.java", "/work/project/src/A.java")) {
            assertThat(FilePreview.key(root, spelling)).as(spelling).isEqualTo("src/A.java");
        }
        assertThat(FilePreview.key(root, "/etc/hosts")).isEqualTo("/etc/hosts");
        assertThat(FilePreview.key(root, "../other/B.java")).isEqualTo("/work/other/B.java");
    }

    @Property
    void aKeyIsIdempotentAndRelativeInsideTheFolder(@ForAll("paths") String path) {
        var root = Path.of("/work/project");
        var key = FilePreview.key(root, path);
        assertThat(FilePreview.key(root, key)).isEqualTo(key);
        assertThat(key).doesNotStartWith("/");
    }

    // ---- links ----------------------------------------------------------------------------------------

    @Property
    void aLinkToAFileReadsBackItsPathAndItsLine(@ForAll("paths") String path, @ForAll @IntRange(min = 1, max = 5000) int line) {
        var root = Path.of("/work/project");
        var file = root.resolve(path).toString();
        assertThat(Previews.place(root, path + ":" + line)).contains(new Previews.Place(file, line));
        assertThat(Previews.place(root, path + "#L" + line)).contains(new Previews.Place(file, line));
        assertThat(Previews.place(root, path)).contains(new Previews.Place(file, 0));
    }

    @Example
    void aWebAddressIsNotAPlace() {
        assertThat(Previews.place(Path.of("/work"), "https://example.com/a.java")).isEmpty();
    }

    // ---- the panel's width ------------------------------------------------------------------------------

    @Property
    void theOverviewKeepsItsOwnWidthWhateverTheViewerWasGiven(@ForAll @IntRange(min = Prefs.PANEL_MIN, max = Prefs.PANEL_MAX) int overview,
                                                              @ForAll @IntRange(min = -50, max = 4000) int remembered) {
        assertThat(FilePreview.width(overview, remembered, false)).isEqualTo(overview);
    }

    @Property
    void aViewerWidthStaysBetweenThePanelsLeastAndTheViewersMost(@ForAll @IntRange(min = Prefs.PANEL_MIN, max = Prefs.PANEL_MAX) int overview,
                                                                 @ForAll @IntRange(min = -50, max = 4000) int remembered) {
        int width = FilePreview.width(overview, remembered, true);
        assertThat(width).isBetween(Prefs.PANEL_MIN, FilePreview.FILE_MAX);
        assertThat(FilePreview.width(overview, width, true)).isEqualTo(width);
        if (remembered >= Prefs.PANEL_MIN && remembered <= FilePreview.FILE_MAX) {
            assertThat(width).isEqualTo(remembered);
        }
    }

    @Property
    void aDragNeverAsksForMoreThanTheWindowLeavesAndTheViewerMayBeWider(@ForAll @IntRange(min = 600, max = 3000) int row) {
        float others = PadView.CONTENT_BASIS + Pad.SPLITTER;
        int overview = FilePreview.most(false, row, others);
        int viewer = FilePreview.most(true, row, others);
        assertThat(overview).isBetween(Prefs.PANEL_MIN, Prefs.PANEL_MAX);
        assertThat(viewer).isBetween(Prefs.PANEL_MIN, FilePreview.FILE_MAX).isGreaterThanOrEqualTo(overview);
        assertThat(Math.max(Prefs.PANEL_MIN, row - others)).isGreaterThanOrEqualTo(Math.min(viewer, row - others));
        assertThat((float) viewer).isLessThanOrEqualTo(Math.max(Prefs.PANEL_MIN, row - others));
    }
}
