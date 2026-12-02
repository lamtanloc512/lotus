package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Ui;
import net.jqwik.api.Example;

class TreeDumpTest {

    /** Computed by hand from the layout rules, not copied from the output. */
    @Example
    void counterInA400By300Window() {
        var measured = Layout.measure(Counter.PROGRAM.render(new Counter.Model(0)), Size.of(400, 300), Trees.TEXT);
        assertThat(TreeDump.of(measured)).isEqualTo("""
                column [0,0 400x300] padding=16 gap=8
                  text "Count: 0" [16,16 368x30] size=24
                  row [16,54 368x17.5] gap=8
                    row [16,54 7x17.5] onPress=Dec[]
                      text "-" [16,54 7x17.5]
                    row [31,54 7x17.5] onPress=Inc[]
                      text "+" [31,54 7x17.5]
                """);
    }

    @Example
    void keysSpacersAndStyles() {
        Ui<String> ui = Ui.of();
        var tree = ui.row(ui.text("a \"q\"").fontWeight(FontWeight.BOLD).color(Color.hex(0x112233)),
                        ui.spacer(2),
                        ui.column(ui.each(java.util.List.of("x"), s -> s, ui::text)))
                .padding(Insets.of(1, 2, 3, 4)).background(Color.WHITE).radius(4.5f).align(Align.CENTER);
        var dump = TreeDump.of(Layout.measure(tree, Size.of(100, 40), Trees.TEXT));
        assertThat(dump).isEqualTo("""
                row [0,0 100x40] padding=1,2,3,4 align=CENTER background=#FFFFFFFF radius=4.5
                  text "a \\"q\\"" [4,10.25 35x17.5] weight=700 color=#FF112233
                  spacer [39,19 52x0] grow=2
                  column [91,10.25 7x17.5]
                    key=x text "x" [91,10.25 7x17.5]
                """);
    }

    @Example
    void numbersPrintWithAtMostTwoDecimals() {
        assertThat(TreeDump.num(0f)).isEqualTo("0");
        assertThat(TreeDump.num(1.5f)).isEqualTo("1.5");
        assertThat(TreeDump.num(1f / 3)).isEqualTo("0.33");
        assertThat(TreeDump.num(120f)).isEqualTo("120");
    }
}
