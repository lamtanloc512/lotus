package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Allowed shell commands: exact patterns, prefix patterns, and no smuggling through chains. */
class CommandsLawsTest {

    @Provide
    Arbitrary<String> words() {
        return Arbitraries.strings().withCharRange('a', 'z').withChars('-', '.', '/').ofMinLength(1).ofMaxLength(6);
    }

    @Provide
    Arbitrary<String> commands() {
        return words().list().ofMinSize(1).ofMaxSize(4).map(l -> String.join(" ", l));
    }

    @Property
    void aCommandMatchesItself(@ForAll("commands") String command) {
        assertThat(Commands.allowed(List.of(command), command)).isTrue();
    }

    @Property
    void aStarPatternMatchesItsHeadAndWhatFollowsIt(@ForAll("commands") String head, @ForAll("commands") String rest) {
        assertThat(Commands.allowed(List.of(head + " *"), head)).isTrue();
        assertThat(Commands.allowed(List.of(head + " *"), head + " " + rest)).isTrue();
        assertThat(Commands.allowed(List.of(head + " *"), head + "x " + rest)).isFalse(); // another program
    }

    /** Whatever is allowed, chaining a command that is not allowed is never allowed. */
    @Property
    void aChainIsAllowedOnlyIfEveryPartIs(@ForAll("commands") String ok, @ForAll("commands") String other,
                                          @ForAll("joins") String join) {
        var patterns = List.of(ok + " *");
        boolean otherAllowed = Commands.allowed(patterns, other);
        assertThat(Commands.allowed(patterns, ok + join + other)).isEqualTo(otherAllowed);
    }

    @Provide
    Arbitrary<String> joins() {
        return Arbitraries.of(" && ", " || ", "; ", " | ", "&&", ";");
    }

    @Example
    void substitutionsAlwaysAsk() {
        var all = List.of("*");
        assertThat(Commands.allowed(all, "ls")).isTrue();
        assertThat(Commands.allowed(all, "echo $(rm -rf x)")).isFalse();
        assertThat(Commands.allowed(all, "echo `id`")).isFalse();
        assertThat(Commands.allowed(List.of("mvn test"), "mvn test")).isTrue();
        assertThat(Commands.allowed(List.of("mvn test"), "mvn test -Dx")).isFalse();
        assertThat(Commands.allowed(List.of("git *"), "git status && rm -rf /")).isFalse();
        assertThat(Commands.allowed(List.of(), "ls")).isFalse();
    }
}
