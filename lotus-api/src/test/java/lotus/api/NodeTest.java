package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.UniqueElements;

class NodeTest {

    private final Ui<String> ui = Ui.of();

    @Property
    void eachKeepsOrderAndKeys(@ForAll @Size(max = 20) @UniqueElements List<@IntRange(max = 1000) Integer> ids) {
        var box = ui.column(ui.each(ids, id -> id, id -> ui.text("row " + id)));
        assertThat(box.children()).hasSize(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            var keyed = (Node.Keyed<String>) box.children().get(i);
            assertThat(keyed.key()).isEqualTo(Key.of(ids.get(i)));
            assertThat(keyed.node()).isEqualTo(ui.text("row " + ids.get(i)));
        }
    }

    @Property
    void duplicateSiblingKeysAreRejected(@ForAll @Size(min = 1, max = 20) @UniqueElements
                                         List<@IntRange(max = 1000) Integer> ids,
                                         @ForAll @IntRange(max = 19) int pick) {
        var withDuplicate = new ArrayList<>(ids);
        withDuplicate.add(ids.get(pick % ids.size()));
        assertThatThrownBy(() -> ui.row(ui.each(withDuplicate, id -> id, id -> ui.spacer())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate key")
                .hasMessageContaining(String.valueOf(ids.get(pick % ids.size())));
    }

    @Property
    void sameStateGivesEqualTrees(@ForAll int count) {
        assertThat(Counter.PROGRAM.render(new Counter.Model(count)))
                .isEqualTo(Counter.PROGRAM.render(new Counter.Model(count)));
    }

    @Example
    void childrenAreDefensivelyCopiedAndUnmodifiable() {
        var source = new ArrayList<Node.Keyed<String>>(List.of(ui.text("a").key(1)));
        var box = ui.row(source);
        source.add(ui.text("b").key(2));
        assertThat(box.children()).hasSize(1);
        assertThatThrownBy(() -> box.children().add(ui.spacer())).isInstanceOf(UnsupportedOperationException.class);
    }

    @Example
    void staticChildrenNeedNoKeys() {
        var box = ui.column(ui.text("same"), ui.text("same"), ui.spacer());
        assertThat(box.children()).hasSize(3);
        assertThat(box.axis()).isEqualTo(Axis.COLUMN);
    }

    @Example
    void nullChildIsRejectedWithItsName() {
        assertThatThrownBy(() -> ui.row(ui.text("a"), null)).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("child");
    }

    @Example
    void keyedCannotWrapKeyedButCanBeRekeyed() {
        var keyed = ui.text("a").key("x");
        assertThatThrownBy(() -> new Node.Keyed<>(Key.of("y"), keyed))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("already keyed with x");
        assertThat(keyed.key("y")).isEqualTo(ui.text("a").key("y"));
    }

    @Example
    void styleSettersCombine() {
        var box = ui.row().gap(8).padding(16).background(Color.WHITE).radius(6).align(Align.CENTER);
        assertThat(box.style()).isEqualTo(Style.empty().gap(8).padding(Insets.all(16))
                .background(Color.WHITE).radius(6).align(Align.CENTER));
        assertThat(ui.row().size(10, 20).grow(1).style())
                .isEqualTo(Style.empty().width(10).height(20).grow(1));
        assertThat(ui.text("w").width(5).grow(2).style()).isEqualTo(Style.empty().width(5).grow(2));
        var text = ui.text("t").fontSize(24).fontWeight(FontWeight.BOLD).color(Color.BLACK);
        assertThat(text.style().fontSize().getAsDouble()).isEqualTo(24.0);
        assertThat(text.style().fontWeight()).contains(FontWeight.BOLD);
    }

    @Example
    void buttonSendsItsMessage() {
        var button = ui.button("+", "inc");
        assertThat(button.handlers()).containsExactly(new Handler.OnPress<>("inc"));
        assertThat(button.children()).containsExactly(ui.text("+"));
    }

    @Example
    void switchOverNodesIsExhaustive() {
        Set<Node<String>> nodes = Set.of(ui.row(), ui.text("t"), ui.input("v", "p", v -> v), ui.editor("a\nb", v -> v),
                ui.icon(Icon.lucide("dot", "M12 12h.01")), ui.grid(Cells.blank(80, 24)), ui.spacer(2),
                ui.spacer().key(1), ui.bind(3, n -> ui.text("n" + n)));
        for (var node : nodes) {
            String kind = switch (node) {
                case Node.Box<String> b -> "box " + b.axis();
                case Node.Text<String> t -> "text " + t.content();
                case Node.Input<String> i -> "input " + i.value();
                case Node.Editor<String> e -> "editor " + e.text().length();
                case Node.Graphic<String> g -> "icon " + g.icon().name();
                case Node.Picture<String> p -> "picture " + p.image();
                case Node.Drawing<String> d -> "drawing " + d.drawing().shapes().size();
                case Node.Grid<String> g -> "grid " + g.cells().columns();
                case Node.Spacer<String>(var grow) -> "spacer " + grow;
                case Node.Keyed<String>(var key, var _) -> "keyed " + key.value();
                case Node.Bind<String>(var value, var _) -> "bind " + value;
                case Node.Split<String> sp -> "split " + sp.items().size();
            };
            assertThat(kind).isNotBlank();
        }
        assertThatThrownBy(() -> ui.spacer(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Example
    void howABracketMatchLooksIsAStyleOnTheEditorAndNotPartOfItsLanguage() {
        var language = Syntax.of("()", "\"").comment(new Syntax.Comment.Line("//"));
        var plain = ui.editor("f()", v -> v).syntax(language);
        var themed = plain.matchStyle(Style.empty().background(Color.hex(0xFFAA00)));
        var other = plain.matchStyle(Style.empty().background(Color.hex(0x2200FF)));
        assertThat(plain.matchStyle().background()).as("nothing set: the renderer's neutral tint").isEmpty();
        assertThat(themed.matchStyle().background()).contains(Color.hex(0xFFAA00));
        assertThat(themed.syntax()).isSameAs(language).isEqualTo(other.syntax());
        assertThat(Syntax.class.getRecordComponents()).extracting(c -> c.getType().getSimpleName())
                .as("a language has no colours").doesNotContain("Color", "Optional", "Style");
        assertThat(themed.lineNumbers(false).minimap(true).lists(true).autofocus(true).matchStyle())
                .as("other settings keep it").isEqualTo(themed.matchStyle());
        assertThat(themed.matchStyle(Style.empty().color(Color.hex(1))).matchStyle().background())
                .as("combined over, like the marks' look").contains(Color.hex(0xFFAA00));
    }

    @Example
    void anEditorAsksForCommandClicksOneCallbackAtATimeAndAsksForNothingByDefault() {
        var plain = ui.editor("f()", v -> v);
        assertThat(plain.assist().links().asked()).isFalse();
        var asked = plain.onCommandClick((i, a) -> "click" + i).onCommandOver((i, a) -> "over" + i)
                .link(java.util.Optional.of(new TextRange(0, 1)), Style.empty().color(Color.hex(0x2255FF)))
                .minimap(true).onHover((i, a) -> "hover");
        var links = asked.assist().links();
        assertThat(links.asked()).isTrue();
        assertThat(links.onClick().orElseThrow().apply(3, null)).isEqualTo("click3");
        assertThat(links.onOver().orElseThrow().apply(Node.Editor.Links.LINK_OFF, null)).isEqualTo("over-1");
        assertThat(links.shown()).contains(new TextRange(0, 1));
        assertThat(links.look().color()).contains(Color.hex(0x2255FF));
        assertThat(asked.link(java.util.Optional.empty(), Style.empty()).assist().links().look().color())
                .as("the look stays when the link goes").contains(Color.hex(0x2255FF));
        assertThat(asked.assist().onHover()).as("other assists are kept").isPresent();
        assertThat(plain.onHover((i, a) -> "h").assist().links()).isEqualTo(plain.assist().links());
    }

    @Example
    void switchingAutoCloseToItsCurrentValueGivesTheSameSyntax() {
        var syntax = Syntax.of("()", "\"");
        assertThat(syntax.autoClose(true)).isSameAs(syntax);
        assertThat(syntax.autoClose(false).autoClose()).isFalse();
    }
}
