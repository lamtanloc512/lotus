package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What the composer's popup offers after an {@code @}: the project's files and folders, and its state. */
class SuggestionsTest {

    private static final Path ROOT = Path.of("/work/project");

    private static List<Path> index(String... paths) {
        var out = new ArrayList<Path>();
        for (var p : paths) {
            out.add(ROOT.resolve(p));
        }
        return List.copyOf(out);
    }

    private static final List<Path> PROJECT = index("README.md", "pom.xml", "src/main/App.java",
            "src/main/Greeting.java", "src/test/GreetingTest.java", "docs/my notes/Plan b.md");

    @Example
    void foldersComeFromTheFilesInThem() {
        var all = Suggestions.find(ROOT, PROJECT, List.of(), "", 20);
        assertThat(all).contains(new Suggestions.Pick("src", true), new Suggestions.Pick("src/main", true),
                new Suggestions.Pick("docs/my notes", true), new Suggestions.Pick("README.md", false));
        assertThat(new Suggestions.Pick("src/main", true).label()).isEqualTo("main/");
        assertThat(new Suggestions.Pick("src/main", true).parent()).isEqualTo("src");
    }

    @Example
    void theOpenFilesComeFirstWhenNothingIsTyped() {
        var found = Suggestions.find(ROOT, PROJECT, List.of("src/test/GreetingTest.java", "pom.xml"), "", 4);
        assertThat(found).hasSize(4);
        assertThat(found.subList(0, 2)).extracting(Suggestions.Pick::path)
                .containsExactly("src/test/GreetingTest.java", "pom.xml");
        assertThat(found.subList(2, 4)).extracting(Suggestions.Pick::path).doesNotContain("pom.xml");
    }

    @Example
    void aNameThatStartsWithTheQueryComesBeforeOneThatHoldsIt() {
        var found = Suggestions.find(ROOT, PROJECT, List.of(), "gree", 10);
        assertThat(found).extracting(Suggestions.Pick::path)
                .containsExactly("src/main/Greeting.java", "src/test/GreetingTest.java");
    }

    @Example
    void aFolderTypedWithItsSlashOffersWhatIsInIt() {
        var found = Suggestions.find(ROOT, PROJECT, List.of(), "src/main/", 10);
        assertThat(found).extracting(Suggestions.Pick::path)
                .startsWith("src/main/App.java", "src/main/Greeting.java").doesNotContain("src/main");
    }

    @Provide
    Arbitrary<String> queries() {
        return Arbitraries.strings().withChars("srcmaingtGREAD./ ").ofMaxLength(6);
    }

    /** Every pick holds the query's characters in order, ignoring case, and there are never more than asked. */
    @Property
    void everyPickMatchesAndTheyAreBounded(@ForAll("queries") String query) {
        var found = Suggestions.find(ROOT, PROJECT, List.of(), query, 3);
        assertThat(found).hasSizeLessThanOrEqualTo(3).doesNotHaveDuplicates();
        var q = query.toLowerCase(Locale.ROOT);
        for (var pick : found) {
            var shown = (pick.folder() ? pick.path() + "/" : pick.path()).toLowerCase(Locale.ROOT);
            assertThat(Search.subsequence(shown, q)).as(shown).isTrue();
        }
    }

    /** Reading the same text at the same caret gives the same state back, so a frame draws nothing new. */
    @Property
    void readingAgainChangesNothing(@ForAll("queries") String text) {
        var once = Suggestions.State.NONE.read("@" + text, text.length() + 1);
        assertThat(once.read("@" + text, text.length() + 1)).isSameAs(once);
    }

    @Example
    void escapeClosesUntilTheCaretLeavesWhatIsTyped() {
        var picks = List.of(new Suggestions.Pick("README.md", false));
        var s = Suggestions.State.NONE.read("see @RE", 7).found("RE", picks);
        assertThat(s.offersFiles("see @RE")).isTrue();
        var closed = s.close();
        assertThat(closed.offersFiles("see @RE")).isFalse();
        assertThat(closed.read("see @RE", 3).read("see @RE", 7).offersFiles("see @RE")).isTrue();
        assertThat(s.offersFiles("another draft")).isFalse();
    }

    @Example
    void aFileTypedWholeIsNotOfferedAgain() {
        var s = Suggestions.State.NONE.read("@README.md", 10).found("README.md",
                List.of(new Suggestions.Pick("README.md", false)));
        assertThat(s.offersFiles("@README.md")).isFalse();
    }

    @Example
    void anAnswerToAnOlderSearchIsDropped() {
        var picks = List.of(new Suggestions.Pick("README.md", false));
        var first = Suggestions.State.NONE.read("@R", 2).asking("R");
        var second = first.read("@RE", 3).asking("RE");
        assertThat(second.answered(first.asked(), "R", picks)).isSameAs(second);
        assertThat(second.answered(second.asked(), "RE", picks).picks()).isEqualTo(picks);
    }

    @Example
    void theCommandsAreOfferedForASlashAndANameUntilEscape() {
        var s = Suggestions.State.NONE.read("/re", 3);
        assertThat(s.offersCommands("/re")).isTrue();
        assertThat(s.offersCommands("/re view")).isFalse();
        assertThat(s.close().offersCommands("/re")).isFalse();
        assertThat(s.close().read("", 0).read("/", 1).offersCommands("/")).isTrue();
    }

    @Example
    void movingGoesRound() {
        var s = Suggestions.State.NONE;
        assertThat(s.move(-1, 3).chosen()).isEqualTo(2);
        assertThat(s.move(1, 3).move(1, 3).move(1, 3).chosen()).isZero();
        assertThat(s.move(1, 0)).isSameAs(s);
    }
}
