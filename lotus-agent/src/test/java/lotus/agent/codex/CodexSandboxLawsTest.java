package lotus.agent.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What Codex's sandbox may write, read from and added to its {@code config.toml}, and carried by a turn. */
class CodexSandboxLawsTest {

    /** A config: lines of other settings, maybe a {@code writable_roots} entry, in one of the shapes TOML allows. */
    record Config(String text, List<String> roots, List<String> others) {
    }

    @Provide
    Arbitrary<String> paths() {
        return Arbitraries.strings().withCharRange(' ', '~').withChars('é', '\t', '\\', '"', '\'').ofMaxLength(24)
                .map(s -> "/" + s);
    }

    @Provide
    Arbitrary<Config> configs() {
        var other = Arbitraries.of("model = \"gpt-5\"", "approval_policy = \"never\"", "[mcp_servers.docs]",
                "command = \"npx\"", "args = [\"-y\", \"docs\"]", "# a comment", "", "[profiles.fast]",
                "model_reasoning_effort = \"low\"");
        var roots = paths().list().ofMaxSize(4).uniqueElements();
        var shape = Arbitraries.integers().between(0, 4);
        return Combinators.combine(other.list().ofMaxSize(6), other.list().ofMaxSize(6), roots, shape)
                .as((before, after, list, s) -> {
                    var lines = new ArrayList<>(before.stream().filter(l -> !l.startsWith("[")).toList());
                    var quoted = CodexSandbox.render(list);
                    switch (s) {
                        case 0 -> { }
                        case 1 -> {
                            lines.add("[" + CodexSandbox.TABLE + "]");
                            lines.add("network_access = true");
                            lines.add("writable_roots = " + quoted + " # mine");
                        }
                        case 2 -> {
                            lines.add("[ " + CodexSandbox.TABLE + " ]");
                            lines.add("writable_roots = [");
                            list.forEach(r -> lines.add("  " + CodexSandbox.render(List.of(r)).replaceAll("^\\[|]$", "")
                                    + ", # one"));
                            lines.add("]");
                        }
                        case 3 -> lines.addFirst(CodexSandbox.TABLE + ".writable_roots = " + quoted);
                        default -> lines.add("[" + CodexSandbox.TABLE + "]");
                    }
                    lines.addAll(after);
                    var others = lines.stream().filter(l -> !l.contains("writable_roots") && !l.startsWith("  ")
                            && !l.equals("]")).toList();
                    return new Config(String.join("\n", lines) + "\n", s == 0 || s == 4 ? List.of() : list, others);
                });
    }

    @Property
    void rootsReadBackWhatWasWritten(@ForAll("configs") Config c) {
        assertThat(CodexSandbox.roots(c.text())).isEqualTo(c.roots());
    }

    @Property
    void allowAddsTheRootAtTheEndAndKeepsTheOthers(@ForAll("configs") Config c, @ForAll("paths") String root) {
        var after = CodexSandbox.allow(c.text(), root).orElseThrow();
        var expected = new LinkedHashSet<>(c.roots());
        expected.add(root);
        assertThat(CodexSandbox.roots(after)).containsExactlyElementsOf(expected);
    }

    @Property
    void allowIsIdempotent(@ForAll("configs") Config c, @ForAll("paths") String root) {
        var once = CodexSandbox.allow(c.text(), root).orElseThrow();
        assertThat(CodexSandbox.allow(once, root)).contains(once);
    }

    @Property
    void allowKeepsEveryOtherLineInOrder(@ForAll("configs") Config c, @ForAll("paths") String root) {
        var after = CodexSandbox.allow(c.text(), root).orElseThrow();
        var kept = after.lines().filter(l -> !l.contains("writable_roots") && !l.startsWith("  ") && !l.equals("]")
                && !l.equals("[" + CodexSandbox.TABLE + "]")).toList();
        var others = c.others().stream().filter(l -> !l.equals("[" + CodexSandbox.TABLE + "]")).toList();
        assertThat(kept.stream().filter(l -> !l.isEmpty()).toList())
                .isEqualTo(others.stream().filter(l -> !l.isEmpty()).toList());
    }

    @Example
    void anEmptyConfigGetsTheTable() {
        assertThat(CodexSandbox.allow("", "/repo/.git"))
                .contains("[sandbox_workspace_write]\nwritable_roots = [\"/repo/.git\"]\n");
    }

    @Example
    void anInlineTableIsLeftToAPerson() {
        assertThat(CodexSandbox.allow("sandbox_workspace_write = { network_access = true }\n", "/repo/.git")).isEmpty();
    }

    @Example
    void literalStringsAndEscapesAreRead() {
        assertThat(CodexSandbox.roots("[sandbox_workspace_write]\nwritable_roots = ['C:\\x', \"/a\\u00e9\\\"b\"]\n"))
                .containsExactly("C:\\x", "/aé\"b");
    }

    @Example
    void aTurnThatWritesCarriesTheRootsAndAReadOnlyOneDoesNot() {
        var roots = List.of("/repo/.git");
        assertThat(CodexServer.sandboxPolicy(Session.Mode.AUTO, roots).toString())
                .isEqualTo("{\"type\":\"workspaceWrite\",\"networkAccess\":true,\"writableRoots\":[\"/repo/.git\"]}");
        assertThat(CodexServer.sandboxPolicy(Session.Mode.ACCEPT_EDITS, roots).path("writableRoots")).hasSize(1);
        assertThat(CodexServer.sandboxPolicy(Session.Mode.ASK, roots).has("writableRoots")).isFalse();
    }
}
