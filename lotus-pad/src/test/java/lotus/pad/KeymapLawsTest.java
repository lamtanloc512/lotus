package lotus.pad;

import static lotus.pad.Keymap.bind;
import static lotus.pad.Keymap.unbind;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.StringJoiner;
import lotus.api.Platform;
import lotus.pad.Keymap.Context;
import lotus.pad.Keymap.Keys;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link Keymap}: overlay is a monoid whose right side wins, keys have one normal form, lookup. */
class KeymapLawsTest {

    private static final List<String> MODIFIERS = List.of("mod", "ctrl", "alt", "shift", "cmd");
    private static final Map<String, List<String>> MODIFIER_SPELLINGS = Map.of(
            "mod", List.of("mod"),
            "ctrl", List.of("ctrl", "control"),
            "alt", List.of("alt", "option", "opt"),
            "shift", List.of("shift"),
            "cmd", List.of("cmd", "command", "meta", "super", "win"));
    private static final Map<String, List<String>> KEY_SPELLINGS = Map.of(
            "a", List.of("a"),
            "k", List.of("k"),
            "escape", List.of("escape", "esc"),
            "enter", List.of("enter", "return"),
            "delete", List.of("delete", "del"),
            "f2", List.of("f2"),
            "minus", List.of("minus"));

    @Provide
    Arbitrary<Keymap> keymaps() {
        return CommandArbitraries.keymaps();
    }

    @Provide
    Arbitrary<Keys> keys() {
        return CommandArbitraries.keys();
    }

    @Provide
    Arbitrary<Context> contexts() {
        return CommandArbitraries.contexts();
    }

    @Provide
    Arbitrary<Command.Id> ids() {
        return CommandArbitraries.ids();
    }

    @Provide
    Arbitrary<List<Context>> twoContexts() {
        return Arbitraries.shuffle(CommandArbitraries.CONTEXTS).map(cs -> cs.subList(0, 2));
    }

    @Provide
    Arbitrary<List<String>> moreStrokes() {
        return Arbitraries.of(CommandArbitraries.STROKES).list().ofMinSize(1).ofMaxSize(2);
    }

    private record Stroke(Set<String> modifiers, String key) {
    }

    @Provide
    Arbitrary<List<Stroke>> strokes() {
        return Combinators.combine(Arbitraries.subsetOf(MODIFIERS), Arbitraries.of(KEY_SPELLINGS.keySet()))
                .as(Stroke::new).list().ofMinSize(1).ofMaxSize(3);
    }

    @Property(tries = 300)
    void emptyIsTheIdentityOfThen(@ForAll("keymaps") Keymap k) {
        assertThat(Keymap.empty().then(k)).isEqualTo(k);
        assertThat(k.then(Keymap.empty())).isEqualTo(k);
    }

    @Property(tries = 500)
    void thenIsAssociative(@ForAll("keymaps") Keymap a, @ForAll("keymaps") Keymap b, @ForAll("keymaps") Keymap c) {
        assertThat(a.then(b).then(c)).isEqualTo(a.then(b.then(c)));
    }

    /**
     * The command {@code t} runs comes from {@code b} when {@code b} has a rule for {@code t}, else from
     * {@code a}. Whether {@code t} is pending depends on every longer binding left in either, so the whole
     * answer is {@code b}'s or {@code a}'s only when neither binds a sequence that {@code t} starts.
     */
    @Property(tries = 500)
    void theOverlayWins(@ForAll("keymaps") Keymap a, @ForAll("keymaps") Keymap b, @ForAll("contexts") Context c,
                        @ForAll("keys") Keys t) {
        var typed = t.resolve(Platform.MAC);
        var owner = hasRule(b, c, t) ? b : a;
        var merged = a.then(b).match(Platform.MAC, List.of(c), typed);
        var expected = owner.match(Platform.MAC, List.of(c), typed);
        assertThat(runOrNone(merged)).isEqualTo(runOrNone(expected));
        if (!startsLonger(a, c, t) && !startsLonger(b, c, t)) {
            assertThat(merged).isEqualTo(expected);
        }
    }

    @Property(tries = 300)
    void keysHaveOneNormalForm(@ForAll("strokes") List<Stroke> strokes, @ForAll Random one, @ForAll Random two) {
        var keys = Keys.parse(spell(strokes, one));
        assertThat(Keys.parse(keys.toString())).isEqualTo(keys);
        assertThat(Keys.parse(spell(strokes, two))).isEqualTo(keys);
        assertThat(keys.toString()).isEqualTo(normal(strokes));
    }

    @Property(tries = 300)
    void ofAllowsOneRulePerKeys(@ForAll("keymaps") Keymap k, @ForAll("contexts") Context c,
                                @ForAll("strokes") List<Stroke> strokes, @ForAll Random one, @ForAll Random two,
                                @ForAll("ids") Command.Id x, @ForAll boolean unbindFirst,
                                @ForAll boolean unbindSecond) {
        var first = spell(strokes, one);
        var second = spell(strokes, two);
        var rules = new ArrayList<>(k.rules());
        rules.add(unbindFirst ? unbind(c, first) : bind(c, first, x.value()));
        rules.add(unbindSecond ? unbind(c, second) : bind(c, second, x.value()));
        assertThatThrownBy(() -> Keymap.of(rules))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(normal(strokes));
    }

    @Property(tries = 500)
    void lookupMatchesBindings(@ForAll("keymaps") Keymap generated, @ForAll Platform p) {
        var k = withoutConflicts(generated, p);
        assertThat(k.conflicts(p)).isEmpty();
        for (var b : k.bindings()) {
            var typed = b.keys().resolve(p);
            assertThat(k.match(p, List.of(b.context()), typed)).isEqualTo(new Keymap.Run(b.command()));
            for (int n = 1; n < typed.size(); n++) {
                assertThat(k.match(p, List.of(b.context()), typed.subList(0, n))).isEqualTo(new Keymap.Pending());
            }
        }
    }

    @Property(tries = 300)
    void theInnerContextWins(@ForAll("keymaps") Keymap k, @ForAll("twoContexts") List<Context> contexts,
                             @ForAll("keys") Keys t, @ForAll("ids") Command.Id x, @ForAll("ids") Command.Id y) {
        var inner = contexts.get(0);
        var outer = contexts.get(1);
        var both = k.then(Keymap.of(List.of(new Keymap.Bind(inner, t, x), new Keymap.Bind(outer, t, y))));
        var typed = t.resolve(Platform.MAC);
        assertThat(both.match(Platform.MAC, List.of(inner, outer), typed)).isEqualTo(new Keymap.Run(x));
        assertThat(both.match(Platform.MAC, List.of(outer, inner), typed)).isEqualTo(new Keymap.Run(y));
    }

    @Property(tries = 300)
    void conflictsAreFound(@ForAll("keymaps") Keymap k, @ForAll("contexts") Context c, @ForAll("keys") Keys t,
                           @ForAll("moreStrokes") List<String> more, @ForAll("ids") Command.Id x,
                           @ForAll("ids") Command.Id y, @ForAll Platform p) {
        var longer = Keys.parse(t + " " + String.join(" ", more));
        var both = k.then(Keymap.of(List.of(new Keymap.Bind(c, t, x), new Keymap.Bind(c, longer, y))));
        assertThat(both.conflicts(p)).anySatisfy(line -> assertThat(line)
                .contains(c.name(), t + " (" + x.value() + ")", longer + " (" + y.value() + ")", p.name()));
    }

    @Property(tries = 300)
    void bindingsInDifferentContextsNeverConflict(@ForAll("keymaps") Keymap k, @ForAll Platform p) {
        var rules = new ArrayList<Keymap.Rule>();
        for (var b : k.bindings()) {
            rules.add(new Keymap.Bind(new Context("c" + rules.size()), b.keys(), b.command()));
        }
        assertThat(Keymap.of(rules).conflicts(p)).isEmpty();
    }

    @Example
    void modAndCtrlCollideOffMacOnly() {
        var k = Keymap.of(List.of(bind(Context.APP, "mod-g", "find.next"),
                bind(Context.APP, "ctrl-g", "find.go-to-line")));
        assertThat(k.conflicts(Platform.MAC)).isEmpty();
        for (var p : List.of(Platform.LINUX, Platform.WINDOWS)) {
            assertThat(k.conflicts(p)).singleElement().asString()
                    .contains("app", "mod-g (find.next)", "ctrl-g (find.go-to-line)", p.name());
        }
    }

    @Example
    void modifierOrderDoesNotMatter() {
        assertThat(Keys.parse("shift-mod-k")).isEqualTo(Keys.parse("mod-shift-k"));
        assertThat(Keys.parse("Shift-Option-Command-K").toString()).isEqualTo("alt-shift-cmd-k");
    }

    @Example
    void ofRejectsTwoRulesForOneKeys() {
        assertThatThrownBy(() -> Keymap.of(List.of(bind(Context.APP, "mod-s", "file.save"),
                unbind(Context.APP, "MOD-S"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mod-s");
        assertThat(Keymap.of(List.of(bind(Context.APP, "mod-s", "file.save"),
                bind(new Context("composer"), "mod-s", "file.save"))).rules()).hasSize(2);
    }

    private static boolean hasRule(Keymap k, Context c, Keys t) {
        return k.rules().stream().anyMatch(r -> r.context().equals(c) && r.keys().equals(t));
    }

    private static boolean startsLonger(Keymap k, Context c, Keys t) {
        return k.bindings().stream().anyMatch(b -> b.context().equals(c)
                && b.keys().strokes().size() > t.strokes().size()
                && b.keys().strokes().subList(0, t.strokes().size()).equals(t.strokes()));
    }

    private static Keymap.Match runOrNone(Keymap.Match match) {
        return switch (match) {
            case Keymap.Run r -> r;
            case Keymap.Pending _, Keymap.None _ -> new Keymap.None();
        };
    }

    private static Keymap withoutConflicts(Keymap k, Platform p) {
        var kept = new ArrayList<Keymap.Rule>();
        for (var rule : k.rules()) {
            kept.add(rule);
            if (!Keymap.of(kept).conflicts(p).isEmpty()) {
                kept.removeLast();
            }
        }
        return Keymap.of(kept);
    }

    private static String spell(List<Stroke> strokes, Random random) {
        var out = new StringJoiner(pick(random, List.of(" ", "  ", "\t")), pick(random, List.of("", " ")), "");
        for (var stroke : strokes) {
            var parts = new ArrayList<String>();
            for (var m : stroke.modifiers()) {
                parts.add(cased(random, pick(random, MODIFIER_SPELLINGS.get(m))));
            }
            Collections.shuffle(parts, random);
            parts.add(cased(random, pick(random, KEY_SPELLINGS.get(stroke.key()))));
            out.add(String.join("-", parts));
        }
        return out.toString();
    }

    private static String normal(List<Stroke> strokes) {
        var out = new StringJoiner(" ");
        for (var stroke : strokes) {
            var parts = new StringJoiner("-");
            for (var m : MODIFIERS) {
                if (stroke.modifiers().contains(m)) {
                    parts.add(m);
                }
            }
            out.add(parts.add(stroke.key()).toString());
        }
        return out.toString();
    }

    private static String pick(Random random, List<String> choices) {
        return choices.get(random.nextInt(choices.size()));
    }

    private static String cased(Random random, String token) {
        return random.nextInt(4) == 0 ? token.toUpperCase(Locale.ROOT) : token;
    }
}
