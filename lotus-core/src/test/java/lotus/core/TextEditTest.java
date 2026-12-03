package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.UnaryOperator;
import lotus.api.Keystroke;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of single-line text editing. */
class TextEditTest {

    /** Words of ASCII, Vietnamese letters, a combining accent, emoji and a flag. */
    @Provide
    Arbitrary<String> texts() {
        var piece = Arbitraries.of("a", "b", "z", " ", "  ", ".", "ệ", "ươ", "é", "😀", "👩‍💻", "🇻🇳", "Đ", "9", "_");
        return piece.list().ofMaxSize(12).map(ps -> String.join("", ps));
    }

    /** Text that does not start with a combining mark, so it never merges with what precedes it. */
    @Provide
    Arbitrary<String> typed() {
        var piece = Arbitraries.of("a", "b", " ", ".", "ệ", "ươ", "😀", "👩‍💻", "🇻🇳", "Đ", "9");
        return piece.list().ofMinSize(1).ofMaxSize(6).map(ps -> String.join("", ps));
    }

    @Provide
    Arbitrary<UnaryOperator<TextEdit>> operations() {
        var dir = Arbitraries.of(TextEdit.Direction.class);
        var unit = Arbitraries.of(TextEdit.Unit.class);
        return Arbitraries.oneOf(
                net.jqwik.api.Combinators.combine(dir, unit, Arbitraries.of(true, false))
                        .as((d, u, x) -> (UnaryOperator<TextEdit>) e -> e.move(d, u, x)),
                net.jqwik.api.Combinators.combine(dir, unit).as((d, u) -> (UnaryOperator<TextEdit>) e -> e.delete(d, u)),
                typed().map(t -> (UnaryOperator<TextEdit>) e -> e.insert(t)),
                Arbitraries.integers().between(-3, 40).map(i -> (UnaryOperator<TextEdit>) e -> e.placeCaret(i, false)),
                Arbitraries.integers().between(-3, 40).map(i -> (UnaryOperator<TextEdit>) e -> e.placeCaret(i, true)),
                Arbitraries.just(TextEdit::selectAll),
                typed().map(t -> (UnaryOperator<TextEdit>) e -> e.compose(t, t.length(), -1, -1)),
                typed().map(t -> (UnaryOperator<TextEdit>) e -> e.commit(t, -1, -1)));
    }

    @Provide
    Arbitrary<List<UnaryOperator<TextEdit>>> scripts() {
        return operations().list().ofMaxSize(15);
    }

    private static void assertValid(TextEdit e) {
        var t = e.text().toString();
        assertThat(Graphemes.isBoundary(t, e.anchor())).as("anchor %s in %s", e.anchor(), t).isTrue();
        assertThat(Graphemes.isBoundary(t, e.caret())).as("caret %s in %s", e.caret(), t).isTrue();
        assertThat(t).doesNotContain("\n", "\r", "\t");
    }

    @Property
    void theCaretAndAnchorAlwaysStandBetweenCharacters(@ForAll("texts") String text,
                                                       @ForAll("scripts") List<UnaryOperator<TextEdit>> ops) {
        var e = TextEdit.of(text);
        assertValid(e);
        for (var op : ops) {
            e = op.apply(e);
            assertValid(e);
        }
    }

    @Property
    void typingThenBackspacingAsManyCharactersRestoresTheText(@ForAll("texts") String text,
                                                             @ForAll("typed") String typed,
                                                             @ForAll int seed) {
        var start = TextEdit.of(text).placeCaret(Math.floorMod(seed, text.length() + 1), false);
        var e = start.insert(typed);
        for (int i = 0; i < Graphemes.boundaries(typed).length - 1; i++) {
            e = e.delete(TextEdit.Direction.BACKWARD, TextEdit.Unit.CHARACTER);
        }
        assertThat(e.text().toString()).isEqualTo(start.text().toString());
        assertThat(e.caret()).isEqualTo(start.caret());
    }

    @Property
    void movingNeverChangesTheText(@ForAll("texts") String text, @ForAll TextEdit.Direction d,
                                   @ForAll TextEdit.Unit u, @ForAll boolean extend) {
        assertThat(TextEdit.of(text).move(d, u, extend).text().toString()).isEqualTo(text);
    }

    @Property
    void selectAllThenTypingReplacesEverything(@ForAll("texts") String text, @ForAll("typed") String typed) {
        var e = TextEdit.of(text).selectAll().insert(typed);
        assertThat(e.text().toString()).isEqualTo(typed);
        assertThat(e.caret()).isEqualTo(typed.length());
    }

    @Property
    void leftThenRightComesBack(@ForAll("texts") String text, @ForAll int seed) {
        var bounds = Graphemes.boundaries(text);
        int at = bounds[Math.floorMod(seed, bounds.length)];
        var e = TextEdit.of(text).placeCaret(at, false);
        if (at > 0) {
            var back = e.move(TextEdit.Direction.BACKWARD, TextEdit.Unit.CHARACTER, false)
                    .move(TextEdit.Direction.FORWARD, TextEdit.Unit.CHARACTER, false);
            assertThat(back.caret()).isEqualTo(at);
        }
    }

    @Property
    void composingThenCommittingIsTyping(@ForAll("texts") String text, @ForAll("typed") String draft,
                                         @ForAll("typed") String committed) {
        var e = TextEdit.of(text);
        var composed = e.compose(draft, draft.length(), -1, -1);
        assertThat(composed.text().toString()).isEqualTo(text); // uncommitted text is not the program's
        assertThat(composed.shown().toString()).isEqualTo(text + draft);
        assertThat(composed.commit(committed, -1, -1)).isEqualTo(e.insert(committed));
        assertThat(composed.compose("", 0, -1, -1)).isEqualTo(e);
    }

    @Property
    void adoptingTheSameValueChangesNothing(@ForAll("texts") String text,
                                            @ForAll("scripts") List<UnaryOperator<TextEdit>> ops) {
        var e = TextEdit.of(text);
        for (var op : ops) {
            e = op.apply(e);
        }
        assertThat(e.adopt(e.text().toString())).isSameAs(e);
        assertValid(e.adopt(text + "x"));
    }

    @Example
    void wordsAndLines() {
        var e = TextEdit.of("xin chào, thế giới");
        e = e.move(TextEdit.Direction.BACKWARD, TextEdit.Unit.WORD, false);
        assertThat(e.caret()).isEqualTo("xin chào, thế ".length());
        e = e.move(TextEdit.Direction.BACKWARD, TextEdit.Unit.WORD, false)
                .move(TextEdit.Direction.BACKWARD, TextEdit.Unit.WORD, false);
        assertThat(e.caret()).isEqualTo("xin ".length());
        assertThat(e.delete(TextEdit.Direction.FORWARD, TextEdit.Unit.WORD).text().toString()).isEqualTo("xin , thế giới");
        assertThat(e.move(TextEdit.Direction.FORWARD, TextEdit.Unit.LINE, true).selected()).isEqualTo("chào, thế giới");
        assertThat(TextEdit.of("a😀").delete(TextEdit.Direction.BACKWARD, TextEdit.Unit.CHARACTER).text().toString())
                .isEqualTo("a");
        assertThat(TextEdit.of("line\none\ttab\u0007").text().toString()).isEqualTo("line one tab");
    }

    @Example
    void inputMethodsMayRewriteLettersAlreadyTyped() {
        // a Telex-style input method replaces "tieengs" letters it already committed
        var e = TextEdit.of("tieng").commit("tiếng", 0, 5);
        assertThat(e.text().toString()).isEqualTo("tiếng");
        assertThat(e.caret()).isEqualTo(5);
        assertThat(TextEdit.of("ab").commit("c", 9, 12).text().toString()).isEqualTo("abc"); // bad range: at the caret
    }

    /** Deleting what stood before a combining mark joins the mark to the character before: the caret steps past it. */
    @Example
    void anEditNeverLeavesTheCaretInsideACharacter() {
        var joined = new TextEdit("aaa\n\u0301b", 4, 4, java.util.Optional.empty(), true).backspace(lotus.api.Indent.TABS);
        assertThat(joined.text().toString()).isEqualTo("aaa\u0301b");
        assertThat(joined.caret()).isEqualTo(4);
        assertThat(Graphemes.isBoundary(joined.text().toString(), joined.caret())).isTrue();
        var cut = new TextEdit("ab\u0301", 0, 1, java.util.Optional.empty(), true).insert("x"); // plain text is untouched
        assertThat(cut.text().toString()).isEqualTo("xb\u0301");
        assertThat(cut.caret()).isEqualTo(1);
    }

    /** The line commands have keys on every platform; joining lines only on macOS, where Control-J is free. */
    @Example
    void lineCommandsHaveKeysOnEveryPlatform() {
        for (var p : Platform.values()) {
            assertThat(EditKeys.of(Keystroke.parse("alt-up", p), p, true)).contains(new EditKeys.MoveLine(false));
            assertThat(EditKeys.of(Keystroke.parse("alt-down", p), p, true)).contains(new EditKeys.MoveLine(true));
            assertThat(EditKeys.of(Keystroke.parse(p == Platform.LINUX ? "ctrl-alt-shift-down" : "shift-alt-down", p), p,
                    true)).contains(new EditKeys.DuplicateLines(true)); // Zed's: Ctrl+Alt+Shift+↓ on Linux
            assertThat(EditKeys.of(Keystroke.parse("shift-mod-k", p), p, true)).contains(new EditKeys.DeleteLines());
            assertThat(EditKeys.of(Keystroke.parse("alt-up", p), p, false)).isEmpty(); // not in a one-line field
        }
        assertThat(EditKeys.of(Keystroke.parse("ctrl-j", Platform.MAC), Platform.MAC, true))
                .contains(new EditKeys.JoinLines());
        assertThat(EditKeys.of(Keystroke.parse("ctrl-j", Platform.WINDOWS), Platform.WINDOWS, true)).isEmpty();
        for (var p : new Platform[] {Platform.WINDOWS, Platform.LINUX}) {
            assertThat(EditKeys.of(Keystroke.parse("ctrl-shift-j", p), p, true)).contains(new EditKeys.JoinLines());
        }
    }

    /** Zed's keys for the new line commands, platform by platform. */
    @Example
    void selectLineIndentAndTheNewLinesFollowZed() {
        for (var p : Platform.values()) {
            assertThat(EditKeys.of(Keystroke.parse("mod-l", p), p, true)).contains(new EditKeys.SelectLine());
            assertThat(EditKeys.of(Keystroke.parse("mod-l", p), p, false)).isEmpty();
            assertThat(EditKeys.of(Keystroke.parse("mod-bracketright", p), p, true))
                    .contains(new EditKeys.IndentLines());
            assertThat(EditKeys.of(Keystroke.parse("mod-bracketleft", p), p, true)).contains(new EditKeys.Outdent());
            assertThat(EditKeys.of(Keystroke.parse("mod-shift-enter", p), p, true))
                    .contains(new EditKeys.NewlineAbove());
        }
        assertThat(EditKeys.of(Keystroke.parse("cmd-enter", Platform.MAC), Platform.MAC, true))
                .contains(new EditKeys.NewlineBelow());
        for (var p : new Platform[] {Platform.WINDOWS, Platform.LINUX}) { // Ctrl+Enter is the inline assist's there
            assertThat(EditKeys.of(Keystroke.parse("ctrl-enter", p), p, true)).isEmpty();
        }
        var mac = Platform.MAC;
        assertThat(EditKeys.of(Keystroke.parse("ctrl-w", mac), mac, false)).contains(
                new EditKeys.Delete(TextEdit.Direction.BACKWARD, TextEdit.Unit.WORD));
        assertThat(EditKeys.of(Keystroke.parse("cmd-ctrl-n", mac), mac, true)).contains(new EditKeys.AddCaret(true));
        assertThat(EditKeys.of(Keystroke.parse("cmd-ctrl-p", mac), mac, true)).contains(new EditKeys.AddCaret(false));
        for (var p : Platform.values()) { // add a caret: ⌥⌘↑ on macOS, Alt+Shift+↑ on Linux, Ctrl+Alt+↑ on Windows
            var key = switch (p) {
                case MAC -> "cmd-alt-up";
                case LINUX -> "alt-shift-up";
                case WINDOWS -> "ctrl-alt-up";
            };
            assertThat(EditKeys.of(Keystroke.parse(key, p), p, true)).as("%s", p).contains(new EditKeys.AddCaret(false));
        }
    }

    /** Going to the partner bracket: Control-M on macOS, Control-Shift-\\ on Windows and Linux, in editors only. */
    @Example
    void goToBracketHasItsOwnKeyOnEachPlatform() {
        var mac = Platform.MAC;
        assertThat(EditKeys.of(Keystroke.parse("ctrl-m", mac), mac, true)).contains(new EditKeys.GoToBracket());
        assertThat(EditKeys.of(Keystroke.parse("ctrl-m", mac), mac, false)).isEmpty();
        assertThat(EditKeys.of(Keystroke.parse("ctrl-shift-backslash", mac), mac, true)).isEmpty();
        assertThat(EditKeys.of(Keystroke.parse("cmd-shift-backslash", mac), mac, true)).contains(new EditKeys.GoToBracket());
        assertThat(EditKeys.of(Keystroke.parse("cmd-m", mac), mac, true)).isEmpty();
        for (var p : new Platform[] {Platform.WINDOWS, Platform.LINUX}) {
            assertThat(EditKeys.of(Keystroke.parse("ctrl-shift-backslash", p), p, true))
                    .contains(new EditKeys.GoToBracket());
            assertThat(EditKeys.of(Keystroke.parse("ctrl-shift-backslash", p), p, false)).isEmpty();
            assertThat(EditKeys.of(Keystroke.parse("ctrl-backslash", p), p, true)).isEmpty();
        }
        assertThat(EditKeys.of(Keystroke.parse("ctrl-m", Platform.LINUX), Platform.LINUX, true))
                .contains(new EditKeys.GoToBracket()); // Zed's Linux has Ctrl+M too
        assertThat(EditKeys.of(Keystroke.parse("ctrl-m", Platform.WINDOWS), Platform.WINDOWS, true)).isEmpty();
    }

    /** Toggle comment: the command key and the slash, in editors only. */
    @Example
    void toggleCommentIsTheCommandSlashOnEveryPlatform() {
        for (var p : Platform.values()) {
            assertThat(EditKeys.of(Keystroke.parse("mod-slash", p), p, true)).contains(new EditKeys.ToggleComment());
            assertThat(EditKeys.of(Keystroke.parse("mod-slash", p), p, false)).isEmpty();
            assertThat(EditKeys.of(Keystroke.parse("shift-mod-slash", p), p, true)).isEmpty();
            assertThat(EditKeys.of(Keystroke.parse("alt-slash", p), p, true)).isEmpty();
            assertThat(EditKeys.of(Keystroke.parse("slash", p), p, true)).isEmpty();
        }
    }

    @Example
    void editingShortcutsFollowThePlatform() {
        assertThat(EditKeys.of(Keystroke.parse("alt-left", Platform.MAC), Platform.MAC))
                .contains(new EditKeys.Move(TextEdit.Direction.BACKWARD, TextEdit.Unit.WORD, false));
        assertThat(EditKeys.of(Keystroke.parse("ctrl-left", Platform.WINDOWS), Platform.WINDOWS))
                .contains(new EditKeys.Move(TextEdit.Direction.BACKWARD, TextEdit.Unit.WORD, false));
        assertThat(EditKeys.of(Keystroke.parse("cmd-shift-right", Platform.MAC), Platform.MAC))
                .contains(new EditKeys.Move(TextEdit.Direction.FORWARD, TextEdit.Unit.LINE, true));
        assertThat(EditKeys.of(Keystroke.parse("mod-a", Platform.MAC), Platform.MAC)).contains(new EditKeys.SelectAll());
        assertThat(EditKeys.of(Keystroke.parse("mod-a", Platform.LINUX), Platform.LINUX)).contains(new EditKeys.SelectAll());
        assertThat(EditKeys.of(Keystroke.parse("ctrl-a", Platform.MAC), Platform.MAC))
                .contains(new EditKeys.Move(TextEdit.Direction.BACKWARD, TextEdit.Unit.LINE, false));
        assertThat(EditKeys.of(Keystroke.parse("cmd-backspace", Platform.MAC), Platform.MAC))
                .contains(new EditKeys.Delete(TextEdit.Direction.BACKWARD, TextEdit.Unit.LINE));
        assertThat(EditKeys.of(Keystroke.parse("mod-v", Platform.WINDOWS), Platform.WINDOWS)).contains(new EditKeys.Paste());
        assertThat(EditKeys.of(Keystroke.parse("mod-s", Platform.MAC), Platform.MAC)).isEmpty();
        assertThat(EditKeys.of(Keystroke.parse("enter", Platform.MAC), Platform.MAC)).isEmpty();
        assertThat(EditKeys.of(Keystroke.parse("tab", Platform.MAC), Platform.MAC)).isEmpty();
    }
}
