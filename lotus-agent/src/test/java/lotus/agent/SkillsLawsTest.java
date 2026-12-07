package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Front matter reads back, templates keep every argument, and slash commands are told from prose. */
class SkillsLawsTest {

    @Provide
    Arbitrary<Skills.Doc> docs() {
        var key = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(8);
        var value = Arbitraries.strings().withCharRange('a', 'z').withChars(' ', '.', ',').ofMaxLength(20)
                .map(String::strip).filter(v -> !v.isEmpty());
        var body = Arbitraries.strings().ofMaxLength(80).filter(b -> !b.startsWith("---"));
        return Arbitraries.maps(key, value).ofMaxSize(3).flatMap(f -> body.map(b -> new Skills.Doc(new LinkedHashMap<>(f),
                f.isEmpty() ? b.replace("\r", "") : b.replace("\r", ""))));
    }

    @Property(tries = 400)
    void aDocReadsBackAsWritten(@ForAll("docs") Skills.Doc doc) {
        assertThat(Skills.read(Skills.render(doc))).isEqualTo(doc);
    }

    @Property(tries = 300)
    void argumentsAreNeverLost(@ForAll("words") String template, @ForAll("words") String arguments) {
        var out = Skills.expand(template, arguments);
        if (!template.contains("$ARGUMENTS") && !template.matches("(?s).*\\$[1-9].*")) {
            assertThat(out).contains(arguments.strip());
        }
    }

    @Provide
    Arbitrary<String> words() {
        return Arbitraries.strings().withCharRange('a', 'z').withChars(' ', '\n').ofMaxLength(30);
    }

    @Example
    void templatesAndCommands() {
        assertThat(Skills.expand("Review $ARGUMENTS for bugs.", "src/A.java")).isEqualTo("Review src/A.java for bugs.");
        assertThat(Skills.expand("Rename $1 to $2.", "foo bar")).isEqualTo("Rename foo to bar.");
        assertThat(Skills.expand("Write the changelog.", "for 2.0")).isEqualTo("Write the changelog.\n\nfor 2.0");
        assertThat(Skills.slash("/review src/A.java")).contains(Map.entry("review", "src/A.java"));
        assertThat(Skills.slash("/compact")).contains(Map.entry("compact", ""));
        assertThat(Skills.slash("/usr/bin is a folder")).isEmpty();
        assertThat(Skills.slash("a / b")).isEmpty();
        var skill = Skills.skill("pdf", "/s/pdf/SKILL.md", "---\nname: pdf-forms\ndescription: \"Fill PDF forms\"\n---\n# PDF\n");
        assertThat(skill).isEqualTo(new Skills.Skill("pdf-forms", "Fill PDF forms", "/s/pdf/SKILL.md"));
        assertThat(Skills.command("fix", "# Fix the failing test\nRun it, then fix it.").description())
                .isEqualTo("Fix the failing test");
    }

    /** An agent file's {@code model:} is the model its subagent runs on; none, or a blank one, is the session's. */
    @Property(tries = 300)
    void anAgentsModelReadsFromItsFrontMatter(@ForAll("models") String model, @ForAll("words") String body) {
        var named = Skills.agent("scout", "---\ndescription: Looks\nmodel: " + model + "\n---\n" + body);
        assertThat(named.model()).isEqualTo(model.strip());
        assertThat(Skills.agent("scout", "---\ndescription: Looks\n---\n" + body).model()).isEmpty();
        assertThat(Skills.agent("scout", body).model()).isEmpty();
        assertThat(named.prompt()).isEqualTo(body.strip());
    }

    @Provide
    Arbitrary<String> models() {
        return Arbitraries.strings().withCharRange('a', 'z').withChars('-', '.', '/', ' ').ofMaxLength(24);
    }

    @Provide
    Arbitrary<java.util.List<String>> names() {
        return Arbitraries.of("review", "tdd", "pstack:tdd", "deploy", "help", "fix").list().ofMaxSize(6);
    }

    @Property(tries = 300)
    void everyCommandLeadsAndEverySkillIsOfferedOnce(@ForAll("names") java.util.List<String> commandNames,
                                                     @ForAll("names") java.util.List<String> skillNames) {
        var commands = commandNames.stream().distinct().map(n -> new Skills.Command(n, "c", "do " + n)).toList();
        var skills = skillNames.stream().map(n -> new Skills.Skill(n, "s", n + "/SKILL.md")).toList();
        var offered = Skills.invocable(commands, skills);
        assertThat(offered.subList(0, commands.size())).isEqualTo(commands);
        assertThat(offered.stream().map(Skills.Command::name).distinct().count()).isEqualTo(offered.size());
        assertThat(offered.stream().map(Skills.Command::name)).containsAll(skillNames);
    }

    @Example
    void aSkillTypedAsACommandAsksToUseIt() {
        var offered = Skills.invocable(java.util.List.of(), java.util.List.of(new Skills.Skill("tdd", "Test first", "f")));
        assertThat(Skills.expand(offered.getFirst().template(), "the parser"))
                .isEqualTo("Use the `tdd` skill for this request.\n\nthe parser");
        assertThat(Skills.expand(offered.getFirst().template(), "")).isEqualTo("Use the `tdd` skill for this request.");
    }

    @Provide
    Arbitrary<java.util.List<String>> nativeNames() {
        return Arbitraries.of("tdd", "compact", "mcp__vercel__quick_status", "review", "pstack:tdd", "help")
                .list().ofMaxSize(6);
    }

    @Property(tries = 300)
    void aBackendsOwnCommandIsSentAsTypedAndNothingIsLost(@ForAll("nativeNames") java.util.List<String> natives,
                                                          @ForAll("names") java.util.List<String> ownNames) {
        var reserved = java.util.Set.of("compact", "help");
        var own = ownNames.stream().distinct().map(n -> new Skills.Command(n, "mine", "do " + n)).toList();
        var offered = Skills.withNative(natives, own, reserved);
        var names = offered.stream().map(Skills.Command::name).toList();
        assertThat(names).doesNotHaveDuplicates().containsAll(ownNames);
        for (var n : natives) {
            if (reserved.contains(n)) {
                assertThat(offered).noneMatch(c -> c.name().equals(n) && c.template().startsWith("/"));
            } else {
                var c = offered.stream().filter(x -> x.name().equals(n)).findFirst().orElseThrow();
                assertThat(Skills.expand(c.template(), "a b")).isEqualTo("/" + n + " a b");
            }
        }
    }

    @Example
    void anMcpPromptSaysWhoseItIs() {
        var offered = Skills.withNative(java.util.List.of("mcp__vercel__quick_status"), java.util.List.of(),
                java.util.Set.of());
        assertThat(offered.getFirst().description()).isEqualTo("MCP prompt of vercel");
        assertThat(Skills.expand(offered.getFirst().template(), "")).isEqualTo("/mcp__vercel__quick_status");
    }
}
