package lotus.core.vt;

import static lotus.core.vt.Vt.feed;
import static lotus.core.vt.Vt.screen;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.core.vt.Cursor.Shape;
import org.junit.jupiter.api.Test;

class ScreenTest {

    private static Cursor at(Screen s) {
        return s.cursor();
    }

    @Test
    void printsAndMovesTheCursor() {
        var s = screen(10, 3, "hi");
        assertThat(s.text()).isEqualTo("hi");
        assertThat(at(s).row()).isZero();
        assertThat(at(s).col()).isEqualTo(2);
    }

    @Test
    void carriageReturnAndLineFeed() {
        var s = screen(10, 3, "ab\r\ncd\nef");
        assertThat(s.text()).isEqualTo("ab\ncd\n  ef");
    }

    @Test
    void wrapsAtTheRightEdgeOnTheNextCharacter() {
        var s = screen(4, 3, "abcd");
        assertThat(at(s).col()).isEqualTo(3);
        assertThat(at(s).pendingWrap()).isTrue();
        assertThat(s.line(0).wrapped()).isFalse();
        s = Vt.feed(Terminal.of(s), "e").screen();
        assertThat(s.line(0).wrapped()).isTrue();
        assertThat(s.text()).isEqualTo("abcde");
        assertThat(at(s).row()).isEqualTo(1);
        assertThat(at(s).col()).isEqualTo(1);
    }

    @Test
    void withoutAutowrapTheLastCellIsOverwritten() {
        var s = screen(4, 2, "\\e[?7labcdef");
        assertThat(s.text()).isEqualTo("abcf");
        assertThat(at(s).row()).isZero();
    }

    @Test
    void scrollingPushesRowsToTheScrollback() {
        var s = screen(5, 2, "a\r\nb\r\nc\r\nd");
        assertThat(s.text()).isEqualTo("c\nd");
        assertThat(s.scrollbackSize()).isEqualTo(2);
        assertThat(s.scrollbackLine(0).text()).isEqualTo("a");
        assertThat(s.transcript()).isEqualTo("a\nb\nc\nd");
    }

    @Test
    void scrollbackIsBounded() {
        var t = Terminal.of(Screen.blank(5, 2, 3));
        t = Vt.feed(t, "1\r\n2\r\n3\r\n4\r\n5\r\n6\r\n7");
        assertThat(t.screen().scrollbackSize()).isEqualTo(3);
        assertThat(t.screen().transcript()).isEqualTo("3\n4\n5\n6\n7");
    }

    @Test
    void scrollRegionKeepsRowsOutsideAndSkipsTheScrollback() {
        var s = screen(5, 5, "1\r\n2\r\n3\r\n4\r\n5\\e[2;4r\\e[4;1H\n");
        assertThat(s.text()).isEqualTo("1\n3\n4\n\n5");
        assertThat(s.scrollbackSize()).isZero();
        assertThat(at(s).row()).isEqualTo(3);
    }

    @Test
    void reverseIndexScrollsDownAtTheTopMargin() {
        var s = screen(5, 3, "a\r\nb\r\nc\\e[H\\eM");
        assertThat(s.text()).isEqualTo("\na\nb");
    }

    @Test
    void cursorMovesStopAtTheEdges() {
        var s = screen(10, 5, "\\e[3;4H");
        assertThat(at(s).row()).isEqualTo(2);
        assertThat(at(s).col()).isEqualTo(3);
        s = Vt.feed(Terminal.of(s), "\\e[99A\\e[99D").screen();
        assertThat(at(s).row()).isZero();
        assertThat(at(s).col()).isZero();
        s = Vt.feed(Terminal.of(s), "\\e[99B\\e[99C").screen();
        assertThat(at(s).row()).isEqualTo(4);
        assertThat(at(s).col()).isEqualTo(9);
        s = Vt.feed(Terminal.of(s), "\\e[2;3H\\e[2E").screen();
        assertThat(at(s).row()).isEqualTo(3);
        assertThat(at(s).col()).isZero();
    }

    @Test
    void eraseInDisplayAndLine() {
        var base = "aaaaa\r\nbbbbb\r\nccccc\\e[2;3H";
        assertThat(screen(5, 3, base + "\\e[J").text()).isEqualTo("aaaaa\nbb");
        assertThat(screen(5, 3, base + "\\e[1J").text()).isEqualTo("\n   bb\nccccc");
        assertThat(screen(5, 3, base + "\\e[2J").text()).isEmpty();
        assertThat(screen(5, 3, base + "\\e[K").text()).isEqualTo("aaaaa\nbb\nccccc");
        assertThat(screen(5, 3, base + "\\e[1K").text()).isEqualTo("aaaaa\n   bb\nccccc");
        assertThat(screen(5, 3, base + "\\e[2K").text()).isEqualTo("aaaaa\n\nccccc");
        assertThat(screen(5, 3, base + "\\e[2X").text()).isEqualTo("aaaaa\nbb  b\nccccc");
        var kept = screen(5, 2, "a\r\nb\r\nc\\e[2J");
        assertThat(kept.scrollbackSize()).isEqualTo(1);
        assertThat(screen(5, 2, "a\r\nb\r\nc\\e[3J").scrollbackSize()).isZero();
    }

    @Test
    void insertAndDeleteLines() {
        var base = "1\r\n2\r\n3\r\n4\\e[2;1H";
        assertThat(screen(3, 4, base + "\\e[L").text()).isEqualTo("1\n\n2\n3");
        assertThat(screen(3, 4, base + "\\e[2L").text()).isEqualTo("1\n\n\n2");
        assertThat(screen(3, 4, base + "\\e[M").text()).isEqualTo("1\n3\n4");
        assertThat(screen(3, 4, base + "\\e[9M").text()).isEqualTo("1");
    }

    @Test
    void insertDeleteAndEraseCharacters() {
        assertThat(screen(6, 1, "abcdef\\e[1;3H\\e[2@").text()).isEqualTo("ab  cd");
        assertThat(screen(6, 1, "abcdef\\e[1;3H\\e[2P").text()).isEqualTo("abef");
        assertThat(screen(6, 1, "abcdef\\e[1;3H\\e[9P").text()).isEqualTo("ab");
    }

    @Test
    void insertMode() {
        assertThat(screen(6, 1, "abcd\\e[1;2H\\e[4hXY\\e[4lZ").text()).isEqualTo("aXYZcd");
    }

    @Test
    void tabs() {
        var s = screen(20, 1, "a\tb\tc");
        assertThat(s.cell(0, 8).text()).isEqualTo("b");
        assertThat(s.cell(0, 16).text()).isEqualTo("c");
        s = screen(20, 1, "\\e[3g\\e[1;5H\\eH\\e[1;1H\ta");
        assertThat(s.cell(0, 4).text()).isEqualTo("a");
        s = screen(20, 1, "\\e[3g\\e[1;5H\\eH\\e[1;1H\\e[I\\e[I");
        assertThat(at(s).col()).isEqualTo(19);
        s = screen(20, 1, "\\e[1;20H\\e[2Za");
        assertThat(s.cell(0, 8).text()).isEqualTo("a");
    }

    @Test
    void sixteenColoursAndFlags() {
        var s = screen(10, 1, "\\e[1;3;4;31;42mx\\e[0my");
        var a = s.cell(0, 0).attrs();
        assertThat(a.bold()).isTrue();
        assertThat(a.italic()).isTrue();
        assertThat(a.underline()).isTrue();
        assertThat(a.fg()).isEqualTo(new Color.Indexed(1));
        assertThat(a.bg()).isEqualTo(new Color.Indexed(2));
        assertThat(s.cell(0, 1).attrs()).isEqualTo(Attrs.PLAIN);
        s = screen(10, 1, "\\e[91;107;7;9;5;8;2mx\\e[22;23;24;25;27;28;29;39;49my");
        a = s.cell(0, 0).attrs();
        assertThat(a.fg()).isEqualTo(new Color.Indexed(9));
        assertThat(a.bg()).isEqualTo(new Color.Indexed(15));
        assertThat(a.inverse() && a.strike() && a.blink() && a.invisible() && a.faint()).isTrue();
        assertThat(s.cell(0, 1).attrs()).isEqualTo(Attrs.PLAIN);
    }

    @Test
    void paletteAndTrueColour() {
        var s = screen(10, 1, "\\e[38;5;208mx\\e[48;2;1;2;3my\\e[38:2::255:128:0mz\\e[38:2:9:8:7mw\\e[48:5:17mv");
        assertThat(s.cell(0, 0).attrs().fg()).isEqualTo(new Color.Indexed(208));
        assertThat(s.cell(0, 1).attrs().fg()).isEqualTo(new Color.Indexed(208));
        assertThat(s.cell(0, 1).attrs().bg()).isEqualTo(new Color.Rgb(0x010203));
        assertThat(s.cell(0, 2).attrs().fg()).isEqualTo(new Color.Rgb(0xFF8000));
        assertThat(s.cell(0, 3).attrs().fg()).isEqualTo(new Color.Rgb(0x090807));
        assertThat(s.cell(0, 4).attrs().bg()).isEqualTo(new Color.Indexed(17));
    }

    @Test
    void sgrAfterAnExtendedColourStillApplies() {
        var s = screen(5, 1, "\\e[38;5;1;1;4:0mx");
        var a = s.cell(0, 0).attrs();
        assertThat(a.fg()).isEqualTo(new Color.Indexed(1));
        assertThat(a.bold()).isTrue();
        assertThat(a.underline()).isFalse();
        var cut = screen(5, 1, "\\e[38;2;1;2mx\\e[38mx\\e[48;5mx");
        assertThat(cut.cell(0, 0).attrs()).isEqualTo(Attrs.PLAIN);
    }

    @Test
    void eraseUsesTheCurrentBackground() {
        var s = screen(4, 1, "\\e[44m\\e[K");
        assertThat(s.cell(0, 3).attrs().bg()).isEqualTo(new Color.Indexed(4));
        assertThat(s.cell(0, 3).attrs().fg()).isEqualTo(Color.DEFAULT);
        assertThat(s.cell(0, 3).text()).isEqualTo(" ");
    }

    @Test
    void wideCharactersTakeTwoCells() {
        var s = screen(6, 1, "a日b");
        assertThat(s.cell(0, 1)).isEqualTo(new Cell("日", Attrs.PLAIN, 2));
        assertThat(s.cell(0, 2).width()).isZero();
        assertThat(s.cell(0, 3).text()).isEqualTo("b");
        assertThat(s.text()).isEqualTo("a日b");
        assertThat(at(s).col()).isEqualTo(4);
        assertThat(screen(6, 1, "😀").cell(0, 0).width()).isEqualTo(2);
    }

    @Test
    void aWideCharacterThatDoesNotFitWraps() {
        var s = screen(3, 2, "ab日");
        assertThat(s.line(0).wrapped()).isTrue();
        assertThat(s.cell(1, 0).text()).isEqualTo("日");
        assertThat(screen(1, 2, "日a").text()).isEqualTo("a");
    }

    @Test
    void overwritingHalfAWideCharacterBlanksTheOtherHalf() {
        assertThat(screen(6, 1, "日\\e[1;2Hx").text()).isEqualTo(" x");
        assertThat(screen(6, 1, "日\\e[1;1Hx").text()).isEqualTo("x");
        assertThat(screen(6, 1, "日日\\e[1;2H\\e[K").text()).isEmpty();
        assertThat(screen(6, 1, "a日b\\e[1;3H\\e[P").text()).isEqualTo("a b");
        assertThat(screen(6, 1, "a日b\\e[1;3H\\e[@").text()).isEqualTo("a   b");
    }

    @Test
    void combiningMarksJoinThePreviousCell() {
        var s = screen(6, 1, "e\u0301x");
        assertThat(s.cell(0, 0).text()).isEqualTo("e\u0301");
        assertThat(s.cell(0, 1).text()).isEqualTo("x");
        assertThat(at(screen(2, 1, "ab\u0301")).col()).isEqualTo(1);
        assertThat(screen(2, 1, "ab\u0301").cell(0, 1).text()).isEqualTo("b\u0301");
        assertThat(screen(4, 1, "\u0301").text()).isEmpty();
    }

    @Test
    void titleFromOsc() {
        assertThat(screen(5, 1, "\\e]0;one\u0007").title()).isEqualTo("one");
        assertThat(screen(5, 1, "\\e]2;two\\e\\").title()).isEqualTo("two");
        assertThat(screen(5, 1, "\\e]1;icon\u0007").title()).isEmpty();
    }

    @Test
    void saveAndRestoreCursor() {
        var s = screen(10, 3, "\\e[2;4H\\e[31m\\e7\\e[1;1H\\e[0m\\e8x");
        assertThat(s.cell(1, 3).text()).isEqualTo("x");
        assertThat(s.cell(1, 3).attrs().fg()).isEqualTo(new Color.Indexed(1));
        s = screen(10, 3, "\\e[2;4H\\e[s\\e[1;1H\\e[u");
        assertThat(at(s).row()).isEqualTo(1);
        assertThat(at(s).col()).isEqualTo(3);
    }

    @Test
    void originModeIsRelativeToTheRegion() {
        var s = screen(5, 6, "\\e[3;5r\\e[?6h\\e[1;1Hx\\e[9;1Hy");
        assertThat(s.cell(2, 0).text()).isEqualTo("x");
        assertThat(s.cell(4, 0).text()).isEqualTo("y");
        assertThat(Vt.feed(Terminal.of(s), "\\e[6n").reply()).isEqualTo("\u001b[3;2R");
    }

    @Test
    void repeatsTheLastCharacter() {
        assertThat(screen(10, 1, "ab\\e[3b").text()).isEqualTo("abbbb");
    }

    @Test
    void decLineDrawing() {
        assertThat(screen(10, 1, "\\e(0lqk\\e(Bx").text()).isEqualTo("┌─┐x");
        assertThat(screen(10, 1, "\\e)0\u000elqk\u000fx").text()).isEqualTo("┌─┐x");
    }

    @Test
    void alignmentTest() {
        assertThat(screen(3, 2, "\\e#8").text()).isEqualTo("EEE\nEEE");
    }

    @Test
    void alternateScreenIsBlankAndRestoresThePrimary() {
        var t = feed(10, 3, "one\r\ntwo\\e[2;2H");
        var primary = t.screen();
        t = Vt.feed(t, "\\e[?1049hxyz");
        assertThat(t.screen().altScreen()).isTrue();
        assertThat(t.screen().text()).isEqualTo("\n xyz");
        assertThat(t.screen().scrollbackSize()).isZero();
        t = Vt.feed(t, "\\e[?1049l");
        assertThat(t.screen().altScreen()).isFalse();
        assertThat(t.screen().lines()).isEqualTo(primary.lines());
        assertThat(t.screen().cursor()).isEqualTo(primary.cursor());
    }

    @Test
    void alternateScreenNeverScrollsIntoTheScrollback() {
        var s = screen(5, 2, "\\e[?1049ha\r\nb\r\nc\r\nd");
        assertThat(s.scrollbackSize()).isZero();
        assertThat(s.text()).isEqualTo("c\nd");
    }

    @Test
    void modeFortySevenKeepsTheCursorOnTheWayOut() {
        var s = screen(10, 3, "ab\\e[?47h\\e[3;5Hxy\\e[?47l");
        assertThat(s.altScreen()).isFalse();
        assertThat(s.text()).isEqualTo("ab");
        assertThat(at(s).row()).isEqualTo(2);
        assertThat(at(s).col()).isEqualTo(6);
    }

    @Test
    void modesAreReadable() {
        var s = screen(10, 3, "\\e[?1h\\e[?25l\\e[?2004h\\e[?1000h\\e[?1006h\\e=");
        assertThat(s.modes()).contains(Mode.APP_CURSOR_KEYS, Mode.BRACKETED_PASTE, Mode.MOUSE_PRESS, Mode.MOUSE_SGR,
                Mode.APP_KEYPAD, Mode.AUTOWRAP).doesNotContain(Mode.CURSOR_VISIBLE);
        assertThat(s.cursor().visible()).isFalse();
        s = Vt.feed(Terminal.of(s), "\\e[?1l\\e[?25h\\e[?2004l\\e>").screen();
        assertThat(s.modes()).containsExactlyInAnyOrder(Mode.AUTOWRAP, Mode.CURSOR_VISIBLE, Mode.MOUSE_PRESS,
                Mode.MOUSE_SGR);
    }

    @Test
    void cursorShape() {
        assertThat(screen(5, 1, "\\e[6 q").cursor()).satisfies(c -> {
            assertThat(c.shape()).isEqualTo(Shape.BAR);
            assertThat(c.blink()).isFalse();
        });
        assertThat(screen(5, 1, "\\e[3 q").cursor().shape()).isEqualTo(Shape.UNDERLINE);
    }

    @Test
    void repliesToStatusReports() {
        assertThat(feed(10, 5, "\\e[3;4H\\e[6n").reply()).isEqualTo("\u001b[3;4R");
        assertThat(feed(10, 5, "\\e[5n").reply()).isEqualTo("\u001b[0n");
        assertThat(feed(10, 5, "\\e[c").reply()).startsWith("\u001b[?");
        assertThat(feed(10, 5, "\\e[>c").reply()).startsWith("\u001b[>");
        assertThat(feed(10, 5, "x").reply()).isEmpty();
    }

    @Test
    void unknownSequencesAreIgnored() {
        var s = screen(10, 2, "a\\e[99zb\\e[?9999hc\\e]777;x\u0007d\\eP1;2|zz\\e\\f\\e[>1;2;3;4;5Te");
        assertThat(s.text()).isEqualTo("abcdfe");
    }

    @Test
    void resetClearsEverything() {
        var s = screen(10, 3, "abc\\e[1m\\e]0;t\u0007\\e[?1049h\\ec");
        assertThat(s).isEqualTo(Screen.blank(10, 3));
    }

    @Test
    void softResetKeepsTheScreen() {
        var s = screen(10, 3, "abc\\e[1m\\e[?6h\\e[!p");
        assertThat(s.text()).isEqualTo("abc");
        assertThat(s.mode(Mode.ORIGIN)).isFalse();
    }

    @Test
    void resizeWrapsLinesAgainAndKeepsTheCursorOnItsCharacter() {
        var s = screen(6, 3, "abcdef\r\nghijkl").resize(3, 3);
        assertThat(s.cols()).isEqualTo(3);
        assertThat(s.text()).isEqualTo("def\nghijkl");
        assertThat(s.transcript()).isEqualTo("abcdef\nghijkl");
        assertThat(s.cursor().row()).isEqualTo(2);
        assertThat(s.cursor().pendingWrap()).isTrue();
        s = s.resize(8, 2);
        assertThat(s.rows()).isEqualTo(2);
        assertThat(s.text()).isEqualTo("abcdef\nghijkl"); // the scrollback's row came back
        assertThat(s.scrollbackSize()).isZero();
        assertThat(List.of(s.cursor().row(), s.cursor().col())).isEqualTo(List.of(1, 6));
    }

    @Test
    void theCursorPastTheTextKeepsItsPlaceAndThePromptStaysAtTheBottom() {
        var s = screen(10, 4, "one\r\ntwo\r\n$ ").resize(4, 4);
        assertThat(s.text()).isEqualTo("one\ntwo\n$");
        assertThat(List.of(s.cursor().row(), s.cursor().col())).isEqualTo(List.of(2, 2));
        s = screen(10, 2, "a\r\nb\r\nc\r\n$ ").resize(10, 4);
        assertThat(s.text()).isEqualTo("a\nb\nc\n$");
        assertThat(s.cursor().row()).isEqualTo(3);
    }

    @Test
    void shrinkingRowsDropsBlankRowsBelowTheCursorFirst() {
        var s = screen(5, 5, "a\r\nb").resize(5, 2);
        assertThat(s.text()).isEqualTo("a\nb");
        assertThat(s.scrollbackSize()).isZero();
        s = screen(5, 3, "a\r\nb\r\nc").resize(5, 2);
        assertThat(s.text()).isEqualTo("b\nc");
        assertThat(s.scrollbackLine(0).text()).isEqualTo("a");
        assertThat(s.cursor().row()).isEqualTo(1);
    }

    @Test
    void resizeMovesAWideCharacterThatNoLongerFitsToTheNextRowWhole() {
        var s = screen(4, 1, "ab日").resize(3, 1);
        assertThat(s.text()).isEqualTo("日");
        assertThat(s.transcript()).isEqualTo("ab日");
    }

    @Test
    void resizeOnTheAlternateScreenResizesThePrimaryToo() {
        var s = screen(6, 3, "abc\\e[?1049h\\e[Hxyz").resize(4, 2);
        assertThat(s.text()).isEqualTo("xyz");
        s = Vt.feed(Terminal.of(s), "\\e[?1049l").screen();
        assertThat(s.cols()).isEqualTo(4);
        assertThat(s.rows()).isEqualTo(2);
        assertThat(s.text()).isEqualTo("abc");
    }

    @Test
    void applyLeavesTheScreenItWasGivenAlone() {
        var before = screen(5, 3, "a\r\nb\r\nc\r\nd");
        var snapshot = before.apply(List.of()).screen();
        Vt.feed(Terminal.of(before), "x\r\ny\r\nz\\e[2J\\e[?1049hq");
        assertThat(before).isEqualTo(snapshot);
        assertThat(before.text()).isEqualTo("b\nc\nd");
    }

    @Test
    void sharedRowsStayTheSameObjectWhenUntouched() {
        var s = screen(5, 3, "a\r\nb\r\nc");
        var next = Vt.feed(Terminal.of(s), "\\e[3;1Hz").screen();
        assertThat(next.line(0)).isSameAs(s.line(0));
        assertThat(next.line(1)).isSameAs(s.line(1));
        assertThat(next.line(2)).isNotSameAs(s.line(2));
    }

    @Test
    void badSizesAreRefused() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Screen.blank(0, 5));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Screen.blank(5, 0));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> Screen.blank(5, 5).resize(0, 1));
    }

    @Test
    void decrqmAnswersWhetherAModeIsSet() {
        assertThat(feed(10, 2, "\\e[?2004h\\e[?2004$p").reply()).isEqualTo("\u001b[?2004;1$y");
        assertThat(feed(10, 2, "\\e[?2026$p").reply()).isEqualTo("\u001b[?2026;2$y");
        assertThat(feed(10, 2, "\\e[?1049h\\e[?1049$p").reply()).isEqualTo("\u001b[?1049;1$y");
        assertThat(feed(10, 2, "\\e[?9999$p").reply()).isEqualTo("\u001b[?9999;0$y");
        assertThat(feed(10, 2, "\\e[4h\\e[4$p").reply()).isEqualTo("\u001b[4;1$y");
    }

    @Test
    void theHostLearnsTheFolderTheBellAndClipboardWrites() {
        var s = screen(10, 2, "\\e]7;file://host/Users/me/src\u0007\u0007\u0007\\e]52;c;aGVsbG8=\u0007");
        assertThat(s.cwd()).isEqualTo("file://host/Users/me/src");
        assertThat(s.bells()).isEqualTo(2);
        assertThat(s.clipboardWrites()).isEqualTo(1);
        assertThat(s.clipboard()).isEqualTo("hello");
        assertThat(screen(10, 2, "\\e]52;c;?\u0007").clipboardWrites()).isZero(); // a read is never answered
    }

    @Test
    void hyperlinksBelongToTheirCellsAndSurviveTheScrollbackAndAResize() {
        var s = screen(12, 2, "see \\e]8;;https://lotus.dev\\e\\docs\\e]8;;\\e\\ now\r\nx\r\ny");
        var row = s.scrollbackLine(0);
        assertThat(row.link(3)).isEmpty();
        assertThat(row.link(4)).contains("https://lotus.dev");
        assertThat(row.link(7)).contains("https://lotus.dev");
        assertThat(row.link(8)).isEmpty();
        var wider = s.resize(20, 3);
        assertThat(wider.line(0).link(5)).contains("https://lotus.dev");
    }

    @Test
    void emojiSequencesTakeOneWideCell() {
        var family = screen(10, 1, "a👩\u200d👩\u200d👧b");
        assertThat(family.cursor().col()).isEqualTo(4);
        assertThat(family.line(0).cell(1).text()).isEqualTo("👩\u200d👩\u200d👧");
        assertThat(family.line(0).cell(1).width()).isEqualTo(2);
        var flag = screen(10, 1, "🇻🇳x");
        assertThat(flag.cursor().col()).isEqualTo(3);
        assertThat(flag.line(0).cell(0).text()).isEqualTo("🇻🇳");
        var heart = screen(10, 1, "❤\uFE0Fx"); // narrow by default, wide with the emoji selector
        assertThat(heart.cursor().col()).isEqualTo(3);
        assertThat(heart.line(0).cell(0).width()).isEqualTo(2);
        assertThat(screen(10, 1, "❤x").cursor().col()).isEqualTo(2);
    }
}
