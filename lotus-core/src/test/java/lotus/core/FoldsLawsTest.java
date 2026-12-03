package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Delta;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link Folds} (task 1.9): folding by indentation, and closed folds through edits. */
class FoldsLawsTest {

    @Provide
    Arbitrary<String> code() {
        var line = Arbitraries.of("", "  ", "a", " b", "  c", "   d", "\te", "    f");
        return line.list().ofMinSize(1).ofMaxSize(14).map(l -> String.join("\n", l));
    }

    @Property
    void everyFoldIsTheOneItsHeaderGivesAndHidesOnlyDeeperOrBlankLines(@ForAll("code") String text) {
        var lines = Lines.of(Rope.of(text));
        var all = Folds.all(lines);
        for (var f : all) {
            assertThat(Folds.at(lines, f.header())).contains(f);
            int own = Folds.indent(lines.line(f.header()));
            for (int l = f.header() + 1; l <= f.last(); l++) {
                int d = Folds.indent(lines.line(l));
                assertThat(d < 0 || d > own).as("line %d of %s", l, f).isTrue();
            }
            assertThat(Folds.indent(lines.line(f.last()))).as("ends on a line that is not blank").isGreaterThan(own);
        }
        for (int l = 0; l < lines.count(); l++) { // and nothing else folds
            int line = l;
            assertThat(Folds.at(lines, l).isPresent()).isEqualTo(all.stream().anyMatch(f -> f.header() == line));
        }
    }

    @Property
    void anEditAboveAFoldMovesItByTheLinesItAdds(@ForAll("code") String text,
                                                  @ForAll("inserts") String insert) {
        var before = Rope.of(text);
        var folds = Folds.all(Lines.of(before));
        if (folds.isEmpty()) {
            return;
        }
        var delta = Delta.replace(before.length(), 0, 0, Rope.of(insert));
        var after = delta.apply(before);
        int added = (int) insert.chars().filter(c -> c == '\n').count();
        assertThat(Folds.map(folds, before, delta, after)).isEqualTo(folds.stream()
                .map(f -> new DisplayMap.Fold(f.header() + added, f.last() + added)).toList());
    }

    @Provide
    Arbitrary<String> inserts() {
        return Arbitraries.strings().withChars("x\n ").ofMaxLength(6);
    }

    @Property
    void anEditInsideWhatAFoldHidesOpensIt(@ForAll("code") String text) {
        var before = Rope.of(text);
        var lines = Lines.of(before);
        for (var f : Folds.all(lines)) {
            int at = lines.start(f.last()); // the start of its last hidden line
            var delta = Delta.replace(before.length(), at, at, Rope.of("z"));
            var mapped = Folds.map(List.of(f), before, delta, delta.apply(before));
            assertThat(mapped).isEmpty();
        }
    }

    @Example
    void aBlockFoldsUpToItsLastLineNotItsTrailingBlanks() {
        var lines = Lines.of(Rope.of("if x:\n  a\n\n  b\n\nc"));
        assertThat(Folds.at(lines, 0)).contains(new DisplayMap.Fold(0, 3));
        assertThat(Folds.at(lines, 1)).isEmpty();
        assertThat(Folds.around(lines, 3)).contains(new DisplayMap.Fold(0, 3));
        assertThat(Folds.open(List.of(new DisplayMap.Fold(0, 3)), 0)).isEmpty();
        assertThat(Folds.reveal(List.of(new DisplayMap.Fold(0, 3)), 0)).hasSize(1);
    }
}
