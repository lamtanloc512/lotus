package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of {@link Multi}, editing at several selections (task 1.6): with one selection it is the edit itself;
 * typing at several is {@link Selections#type}; the selections after any edit are in normal form and inside the
 * text; the change {@link Multi#located} finds turns the text before into the text after.
 */
class MultiLawsTest {

    static final String TEXT = "aab cd\n  aab\nxyz aab\n";

    @Provide
    Arbitrary<List<Selections.Range>> ranges() {
        var range = Combinators.combine(Arbitraries.integers().between(0, TEXT.length()),
                Arbitraries.integers().between(0, TEXT.length())).as(Selections.Range::new);
        return range.list().ofMinSize(1).ofMaxSize(6);
    }

    @Provide
    Arbitrary<String> typed() {
        return Arbitraries.strings().withChars("ab \n").ofMaxLength(3);
    }

    /** An edit for one selection, of those {@link TextEdit} has. */
    @Provide
    Arbitrary<String> ops() {
        return Arbitraries.of("left", "right", "word-left", "backspace", "delete", "newline", "indent", "outdent",
                "type", "down", "up");
    }

    static TextEdit op(String name, TextEdit e) {
        var indent = lotus.api.Indent.TABS;
        return switch (name) {
            case "left" -> e.move(TextEdit.Direction.BACKWARD, TextEdit.Unit.CHARACTER, false);
            case "right" -> e.move(TextEdit.Direction.FORWARD, TextEdit.Unit.CHARACTER, false);
            case "word-left" -> e.move(TextEdit.Direction.BACKWARD, TextEdit.Unit.WORD, true);
            case "backspace" -> e.backspace(indent, lotus.api.Syntax.NONE);
            case "delete" -> e.delete(TextEdit.Direction.FORWARD, TextEdit.Unit.CHARACTER);
            case "newline" -> e.newline(indent);
            case "indent" -> e.indent(indent);
            case "outdent" -> e.outdent(indent);
            case "type" -> e.insert("q");
            case "down" -> e.moveVertically(1, Lines.of(e.text()).column(e.caret()), false);
            case "up" -> e.moveVertically(-1, Lines.of(e.text()).column(e.caret()), false);
            default -> throw new IllegalArgumentException(name);
        };
    }

    static TextEdit edit(Selections.Range main) {
        return new TextEdit(Rope.of(TEXT), main.anchor(), main.head(), Optional.empty(), true);
    }

    @Property
    void withOneSelectionItIsTheEditItself(@ForAll("ops") String name, @ForAll("ranges") List<Selections.Range> r) {
        var e = edit(r.getFirst());
        var result = Multi.apply(e, List.of(), x -> op(name, x));
        assertThat(result.extra()).isEmpty();
        var alone = op(name, e);
        assertThat(result.primary().text().toString()).isEqualTo(alone.text().toString());
        assertThat(result.primary().caret()).isEqualTo(alone.caret());
        assertThat(result.primary().anchor()).isEqualTo(alone.anchor());
    }

    @Property
    void typingAtSeveralIsTypingAtEverySelection(@ForAll("ranges") List<Selections.Range> r,
                                                 @ForAll("typed") String typed) {
        var e = edit(r.getLast());
        var extra = r.subList(0, r.size() - 1);
        var all = Multi.selections(e, extra);
        var expected = all.type(TEXT.length(), typed);
        var result = Multi.apply(e, extra, x -> x.insert(typed));
        assertThat(result.primary().text().toString()).isEqualTo(expected.delta().apply(Rope.of(TEXT)).toString());
        var after = Multi.selections(result.primary(), result.extra());
        if (!typed.isEmpty()) { // with nothing typed, carets that meet are one
            assertThat(after.ranges()).isEqualTo(expected.after().ranges());
        }
    }

    @Property
    void theSelectionsAfterAnyEditAreInNormalFormAndInsideTheText(@ForAll("ops") String name,
                                                                  @ForAll("ranges") List<Selections.Range> r) {
        var e = edit(r.getLast());
        var result = Multi.apply(e, r.subList(0, r.size() - 1), x -> op(name, x));
        var all = Multi.selections(result.primary(), result.extra());
        assertThat(Selections.of(all.ranges(), all.primary())).isEqualTo(all);
        assertThat(all.ranges()).allMatch(x -> x.end() <= result.primary().text().length());
        assertThat(result.extra()).doesNotContain(new Selections.Range(result.primary().anchor(),
                result.primary().caret()));
    }

    @Property
    void theLocatedChangeTurnsTheTextBeforeIntoTheTextAfter(@ForAll("typed") String a, @ForAll("typed") String b,
                                                           @ForAll("typed") String c, @ForAll int near) {
        var before = Rope.of(a + c);
        var after = Rope.of(a + b + c);
        var change = Multi.located(before, after, Math.floorMod(near, after.length() + 1));
        var made = before.replace(change.from(), change.to(), change.text());
        assertThat(made.toString()).isEqualTo(after.toString());
        assertThat(change.text().length() + before.length() - after.length()).isEqualTo(change.to() - change.from());
    }

    @Example
    void twoCaretsInARunOfOneCharacterDeleteTheirOwn() {
        var e = new TextEdit(Rope.of("aab"), 2, 2, Optional.empty(), true);
        var result = Multi.apply(e, List.of(Selections.Range.caret(1)),
                x -> x.backspace(lotus.api.Indent.TABS, lotus.api.Syntax.NONE));
        assertThat(result.primary().text().toString()).isEqualTo("b");
        assertThat(Multi.selections(result.primary(), result.extra()).ranges())
                .containsExactly(Selections.Range.caret(0));
    }

    @Example
    void twoSelectionsOnOneLineOutdentItOnce() {
        var e = new TextEdit(Rope.of("\tabcd\n"), 3, 4, Optional.empty(), true);
        var result = Multi.apply(e, List.of(new Selections.Range(1, 2)), x -> x.outdent(lotus.api.Indent.TABS));
        assertThat(result.primary().text().toString()).isEqualTo("abcd\n");
        assertThat(Multi.selections(result.primary(), result.extra()).ranges())
                .containsExactly(new Selections.Range(0, 4)); // each selects its whole line, as alone
    }

    @Example
    void theNextMatchWrapsAroundAndSkipsWhatIsHeld() {
        var e = new TextEdit(Rope.of(TEXT), 9, 12, Optional.empty(), true); // the second "aab"
        var next = Multi.nextMatch(e, List.of()).orElseThrow();
        assertThat(next).isEqualTo(new Selections.Range(17, 20));
        var wrapped = Multi.nextMatch(e, List.of(next)).orElseThrow();
        assertThat(wrapped).isEqualTo(new Selections.Range(0, 3));
        assertThat(Multi.nextMatch(e, List.of(next, wrapped))).isEmpty();
        var word = Multi.nextMatch(new TextEdit(Rope.of(TEXT), 4, 4, Optional.empty(), true), List.of());
        assertThat(word).contains(new Selections.Range(4, 6)); // nothing selected: the word at the caret
    }

    @Example
    void aColumnSelectionTakesTheSameColumnsOnEachLine() {
        var text = Rope.of("abcdef\nab\nabcdef\n");
        var s = Multi.column(text, 1, 14); // line 1 column 1 to line 3 column 4
        assertThat(s.ranges()).containsExactly(new Selections.Range(1, 4), new Selections.Range(8, 9),
                new Selections.Range(11, 14));
        assertThat(s.primary()).isEqualTo(2);
    }
}
