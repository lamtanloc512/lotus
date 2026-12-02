package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.scope.TextEdits.Applied;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link TextEdits#apply}: one edit is edit_file's logic, order matters, failures change nothing. */
class TextEditsLawsTest {

    /** Short texts over a tiny alphabet, so that snippets repeat and the uniqueness check is exercised. */
    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("abc\n").ofMinLength(0).ofMaxLength(30);
    }

    @Provide
    Arbitrary<String> snippets() {
        return Arbitraries.strings().withChars("ab").ofMinLength(1).ofMaxLength(3);
    }

    /** The replacement edit_file makes for one edit, copied from its logic: all occurrences or the first. */
    static String editFile(String before, String oldString, String newString, boolean replaceAll) {
        return replaceAll ? before.replace(oldString, newString)
                : before.substring(0, before.indexOf(oldString)) + newString
                        + before.substring(before.indexOf(oldString) + oldString.length());
    }

    @Property
    void oneEditIsWhatEditFileGives(@ForAll("texts") String text, @ForAll("snippets") String from,
                                    @ForAll("texts") String to, @ForAll boolean replaceAll) {
        var edit = new ProjectTools.Edit(from, to, replaceAll);
        int count = TextEdits.occurrences(text, from);
        var applied = TextEdits.apply(text, List.of(edit));
        boolean editFileWouldFail = from.equals(to) || count == 0 || (count > 1 && !replaceAll);
        if (editFileWouldFail) {
            assertThat(applied).isInstanceOf(Applied.Failed.class);
        } else {
            assertThat(applied).isEqualTo(new Applied.Done(editFile(text, from, to, replaceAll),
                    replaceAll ? count : 1));
        }
    }

    @Property
    void aFailingEditAnywhereFailsTheWhole(@ForAll("texts") String text, @ForAll("snippets") String missing,
                                           @ForAll("texts") String to) {
        // "a" + text always has an "a", so edit 1 applies; "x" never occurs in a text over "abc\n", so edit 2 fails
        var edits = List.of(new ProjectTools.Edit("a", "b", true),
                new ProjectTools.Edit("x" + missing, to, false));
        assertThat(TextEdits.apply("a" + text, edits)).isEqualTo(new Applied.Failed(2, "old_string not found"));
    }

    @Property
    void theFailingEditIsNumberedFromOne(@ForAll("texts") String text, @ForAll("snippets") String to) {
        var edits = new ArrayList<ProjectTools.Edit>();
        edits.add(new ProjectTools.Edit("a", "a", false));
        assertThat(TextEdits.apply(text, edits)).isEqualTo(new Applied.Failed(1,
                "old_string equals new_string, so the edit changes nothing"));
        assertThat(TextEdits.apply(text, List.of(new ProjectTools.Edit("q", to, false)))).isInstanceOf(
                Applied.Failed.class);
    }

    @Property
    void editsRunInOrder(@ForAll("texts") String text) {
        // edit 1 turns every "a" into "bb"; edit 2 needs "bb", which exists only because edit 1 ran first
        var edits = List.of(new ProjectTools.Edit("a", "bb", true), new ProjectTools.Edit("bb", "c", true));
        var applied = TextEdits.apply(text, edits);
        if (text.contains("a")) {
            assertThat(applied).isInstanceOf(Applied.Done.class);
            assertThat(((Applied.Done) applied).text()).isEqualTo(text.replace("a", "bb").replace("bb", "c"));
        } else {
            assertThat(applied).isEqualTo(new Applied.Failed(1, "old_string not found"));
        }
        // the same two edits reversed: edit 1 needs "bb" in the original text, which only some texts have
        var reversed = TextEdits.apply(text, List.of(edits.get(1), edits.get(0)));
        if (!text.contains("bb")) {
            assertThat(reversed).isEqualTo(new Applied.Failed(1, "old_string not found"));
        }
    }

    @Property
    void emptyListIsAnError(@ForAll("texts") String text) {
        assertThat(TextEdits.apply(text, List.of())).isInstanceOf(Applied.Failed.class);
    }

}
