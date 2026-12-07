package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import lotus.api.Platform;
import net.jqwik.api.Example;

/** The servers Lotuspad knows: one language per extension, a command each, and how to install it somewhere. */
class LspSpecsTest {

    @Example
    void everyExtensionNamesOneLanguageAndEveryLanguageHasACommandAndAnInstall() {
        var ids = new HashSet<String>();
        var extensions = new HashSet<String>();
        for (var spec : LspClients.SPECS) {
            assertThat(ids.add(spec.id())).as("one spec for " + spec.id()).isTrue();
            assertThat(spec.commands()).as(spec.id()).isNotEmpty().allSatisfy(c -> assertThat(c).isNotEmpty());
            assertThat(!spec.install().isEmpty() || ServerSources.of(spec.id()).isPresent())
                    .as(spec.id() + " says how to install it, or Lotuspad fetches it").isTrue();
            for (var ext : spec.extensions()) {
                assertThat(extensions.add(ext)).as("." + ext + " names one language").isTrue();
                assertThat(LspClients.spec(Path.of("a." + ext)).map(LspClients.Spec::id)).contains(spec.id());
            }
        }
    }

    @Example
    void aWindowsInstallLineRunsInCommandPrompt() {
        for (var spec : LspClients.SPECS) {
            spec.install(Platform.WINDOWS).ifPresent(line -> assertThat(List.of("brew ", "curl ", "| bash", "| sh",
                    "apt", "xcode-select", "~/", "$HOME", "export ", "&&", "sudo ", "'"))
                    .as(spec.id() + ": " + line).noneMatch(line::contains));
        }
    }

    @Example
    void commonLanguagesBeyondTheFirstOnesAreKnown() {
        for (var file : List.of("a.lua", "a.php", "a.rb", "a.zig", "a.toml", "a.md", "a.sql", "a.dart", "a.ex",
                "a.cs", "a.hs", "a.tf", "a.vue", "a.svelte", "a.ml")) {
            assertThat(LspClients.spec(Path.of(file))).as(file).isPresent();
        }
    }
}
