package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Reading the shell's {@code PATH} out of what an interactive shell prints, and where managers put programs. */
class SearchPathTest {

    /** Whatever an interactive shell prints around it, the marked {@code PATH} comes back as it was (when the marks are the first two). */
    @Property
    void theMarkedPathSurvivesAnyNoise(@ForAll String before, @ForAll String path, @ForAll String after) {
        var m = SearchPath.MARK;
        var marked = before + m + path + m;
        int first = before.length();
        net.jqwik.api.Assume.that(marked.indexOf(m) == first
                && marked.indexOf(m, first + m.length()) == first + m.length() + path.length());
        assertThat(SearchPath.between(before + m + path + m + after)).contains(path);
    }

    @Example
    void noMarksMeanNoPath() {
        assertThat(SearchPath.between("Welcome to zsh\n")).isEmpty();
        assertThat(SearchPath.between(SearchPath.MARK + "/usr/bin")).isEmpty();
    }

    /** nvm's node versions come newest first, by number, not by name. */
    @Example
    void nvmVersionsComeNewestFirst() {
        var dirs = SearchPath.known("/Users/me", List.of("v9.11.2", "v22.1.0", "v18.20.4", ".cache"));
        var nvm = dirs.stream().filter(d -> d.contains("/.nvm/")).toList();
        assertThat(nvm).containsExactly("/Users/me/.nvm/versions/node/v22.1.0/bin",
                "/Users/me/.nvm/versions/node/v18.20.4/bin", "/Users/me/.nvm/versions/node/v9.11.2/bin");
        assertThat(dirs).contains("/Users/me/.volta/bin", "/opt/homebrew/bin", "/Users/me/.npm-global/bin");
        assertThat(dirs.getLast()).isEqualTo("/sbin");
    }

    /** A higher version always sorts higher. */
    @Property
    void versionsOrderByNumber(@ForAll @net.jqwik.api.constraints.IntRange(max = 998) int a,
                               @ForAll @net.jqwik.api.constraints.IntRange(max = 999) int b,
                               @ForAll @net.jqwik.api.constraints.IntRange(max = 999) int c) {
        assertThat(SearchPath.version("v" + (a + 1) + ".0.0")).isGreaterThan(SearchPath.version("v" + a + "." + b + "." + c));
        assertThat(SearchPath.version("v" + a + "." + b + "." + c)).isEqualTo(a * 1_000_000L + b * 1000L + c);
    }
}
