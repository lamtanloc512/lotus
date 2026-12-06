package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.Optional;
import lotus.agent.Diff;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Chars;
import net.jqwik.api.constraints.StringLength;

/**
 * Drawing a transcript again works out no diff, reads no tool input and searches no output again: a session that wrote a file of
 * 20,000 lines, edited others and ran commands with 20,000 lines of output costs its diffs once.
 */
class TranscriptCostTest {

    @Example
    void drawingTheTranscriptAgainDiffsAndParsesNothing() throws Exception {
        var root = Files.createTempDirectory("transcript-cost");
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new FrameBench.ReadyAgent());
        var program = Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.MAC);
        var app = Headless.start(program, Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC).settle();
        var state = app.state().harness(app.state().harness().put(FrameBench.heavy(300)));
        var binds = lotus.core.Binds.resolve(program.render(state), lotus.core.Binds.Table.EMPTY).table();
        int diffs = Diffs.computed;
        int parses = Diffs.parsed;
        int searches = AgentFiles.searched;
        for (int frame = 0; frame < 3; frame++) {
            binds = lotus.core.Binds.resolve(program.render(state), binds).table();
        }
        assertThat(Diffs.computed - diffs).as("diffs worked out again").isZero();
        assertThat(Diffs.parsed - parses).as("inputs read again").isZero();
        assertThat(AgentFiles.searched - searches).as("outputs searched again for the files they name").isZero();
    }

    /** The remembered diff is the diff, a text written whole too. */
    @Property
    void aDiffIsTheDiff(@ForAll @Chars({'a', 'b', '\n'}) @StringLength(max = 40) String before,
                        @ForAll @Chars({'a', 'b', '\n'}) @StringLength(max = 40) String after) {
        assertThat(Diffs.lines(before, after)).isEqualTo(Diff.lines(before, after));
        assertThat(Diffs.lines("", after)).isEqualTo(Diff.lines("", after));
    }
}
