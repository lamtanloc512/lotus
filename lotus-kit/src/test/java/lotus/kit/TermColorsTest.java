package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import lotus.api.Color;
import lotus.api.Result;
import net.jqwik.api.Example;

/** A look's terminal colours: VS Code's terminal keys, else the look's own colours and VS Code's defaults. */
class TermColorsTest {

    @Example
    void everyBundledLookHasSixteenAnsiColoursAndItsOwnPage() {
        for (var look : Look.bundled()) {
            var c = look.terminal();
            assertThat(c.ansi()).as(look.name()).hasSize(16);
            assertThat(c.background().alpha()).isEqualTo(255);
        }
        assertThat(Look.modern(true).terminal().foreground()).isEqualTo(Color.hex(0xCCCCCC)); // terminal.foreground
        assertThat(Look.modern(false).terminal().ansi()).isEqualTo(TermColors.defaultAnsi(false));
    }

    @Example
    void aThemesTerminalKeysWin() {
        var file = """
                {"name": "Mine", "type": "dark", "colors": {"editor.background": "#101010",
                 "terminal.ansiRed": "#ff0000", "terminal.background": "#202020", "terminalCursor.foreground": "#00ff00"}}
                """;
        var theme = ((Result.Ok<VsTheme>) VsTheme.parse(file, "mine.json", n -> Optional.empty())).value();
        var c = theme.look().terminal();
        assertThat(c.ansi().get(1)).isEqualTo(Color.hex(0xFF0000));
        assertThat(c.ansi().get(2)).isEqualTo(TermColors.defaultAnsi(true).get(2));
        assertThat(c.background()).isEqualTo(Color.hex(0x202020));
        assertThat(c.cursor()).isEqualTo(Color.hex(0x00FF00));
    }
}
