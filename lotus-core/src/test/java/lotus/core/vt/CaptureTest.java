package lotus.core.vt;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * Real output, recorded from programs running in a 80x24 pty with TERM=xterm-256color (see
 * {@code src/test/resources/vt}): git log, zsh, vim, less, and tput.
 */
class CaptureTest {

    private static Terminal play(String name) {
        return Terminal.of(80, 24).feed(Vt.resource(name));
    }

    private static int indexOf(byte[] data, String needle) {
        return new String(data, StandardCharsets.ISO_8859_1).indexOf(needle.replace("\\e", "\u001b"));
    }

    @Test
    void gitLogKeepsItsColoursAndWrapsLongLines() {
        var s = play("gitlog.bin").screen();
        assertThat(s.line(0).text()).startsWith("* f0e509b (HEAD -> task/vt-parser, origin/main");
        assertThat(s.line(0).wrapped()).isTrue();
        assertThat(s.text().lines().count()).isEqualTo(6);
        assertThat(s.cell(0, 2).attrs().fg()).isEqualTo(new Color.Indexed(3));
        int head = s.line(0).text().indexOf("HEAD");
        assertThat(s.cell(0, head).attrs().bold()).isTrue();
        assertThat(s.cell(0, head).attrs().fg()).isEqualTo(new Color.Indexed(6));
        assertThat(s.cell(0, head + 4).attrs().bold()).isFalse();
        assertThat(s.text()).endsWith("* 47e688a Give buttons a pressed state");
    }

    @Test
    void zshPromptDrawsItsAutowrapTrickWithoutDamage() {
        var s = play("zsh.bin").screen();
        assertThat(s.text()).isEqualTo("lotus-devbox1% echo hi\nhi\nlotus-devbox1% exit");
        assertThat(s.cursor().row()).isEqualTo(3);
        assertThat(s.cell(0, 0).attrs().inverse()).isFalse();
    }

    @Test
    void tputUsesTheAlternateScreenAndComesBackToTheListing() {
        var data = Vt.resource("tput.bin");
        int back = indexOf(data, "\\e[?1049l");
        var inAlt = Terminal.of(80, 24).feed(data, 0, back).screen();
        assertThat(inAlt.altScreen()).isTrue();
        assertThat(inAlt.cell(5, 10).text()).isEqualTo("h");
        assertThat(inAlt.cell(5, 15).attrs().bold()).isTrue();
        assertThat(inAlt.cell(5, 15).attrs().fg()).isEqualTo(new Color.Indexed(1));
        var s = play("tput.bin").screen();
        assertThat(s.altScreen()).isFalse();
        assertThat(s.line(0).text()).startsWith("CLAUDE.md");
        assertThat(s.text()).doesNotContain("hello");
    }

    @Test
    void lessShowsAPageOnTheAlternateScreenAndLeavesTheShellScreenAlone() {
        var data = Vt.resource("less.bin");
        int keys = indexOf(data, "\\e[?1h\\e=") + 7;
        var set = Terminal.of(80, 24).feed(data, 0, keys).screen();
        assertThat(set.modes()).contains(Mode.APP_CURSOR_KEYS, Mode.APP_KEYPAD);
        int out = indexOf(data, "\\e[?1l");
        var page = Terminal.of(80, 24).feed(data, 0, out).screen();
        assertThat(page.altScreen()).isTrue();
        assertThat(page.line(0).text()).startsWith("led Auvyx faces");
        assertThat(page.line(4).text()).isEqualTo("```java");
        assertThat(page.scrollbackSize()).isZero();
        var done = play("less.bin").screen();
        assertThat(done.altScreen()).isFalse();
        assertThat(done.text()).isEmpty();
        assertThat(done.modes()).containsExactlyInAnyOrder(Mode.AUTOWRAP, Mode.CURSOR_VISIBLE);
    }

    @Test
    void lessDrawsItsStatusLineInReverseVideo() {
        var data = Vt.resource("less.bin");
        int status = indexOf(data, "\\e[7mREADME.md");
        var s = Terminal.of(80, 24).feed(data, 0, status + 20).screen();
        assertThat(s.line(23).text()).startsWith("README.md");
        assertThat(s.cell(23, 0).attrs().inverse()).isTrue();
    }

    @Test
    void vimAnswersCursorReportsAndDrawsTildeRows() {
        var data = Vt.resource("vim.bin");
        var all = Terminal.of(80, 24).feed(data);
        assertThat(all.reply()).isEqualTo("\u001b[2;2R\u001b[3;1R\u001b[>0;0;0c");
        int out = indexOf(data, "\\e[?1049l");
        var s = Terminal.of(80, 24).feed(data, 0, out).screen();
        assertThat(s.altScreen()).isTrue();
        assertThat(s.line(0).text()).isEqualTo("# lotus-ui");
        assertThat(s.line(4).text()).isEqualTo("[Đọc bằng tiếng Việt](README.vi.md)");
        assertThat(s.cell(4, 1).text()).isEqualTo("Đ");
        assertThat(s.line(22).text()).isEqualTo("@");
        assertThat(all.screen().altScreen()).isFalse();
        assertThat(all.screen().text()).isEmpty();
        assertThat(all.screen().mode(Mode.BRACKETED_PASTE)).isFalse();
        assertThat(all.screen().mode(Mode.FOCUS_EVENTS)).isFalse();
    }

    @Test
    void everyCaptureGivesTheSameScreenOneByteAtATime() {
        for (var name : new String[] {"gitlog.bin", "zsh.bin", "tput.bin", "less.bin", "vim.bin"}) {
            var data = Vt.resource(name);
            var whole = Terminal.of(80, 24).feed(data);
            var t = Terminal.of(80, 24);
            var replies = new StringBuilder();
            for (int i = 0; i < data.length; i++) {
                t = t.feed(data, i, 1);
                replies.append(t.reply());
            }
            assertThat(t.screen()).as(name).isEqualTo(whole.screen());
            assertThat(replies.toString()).as(name).isEqualTo(whole.reply());
        }
    }
}
