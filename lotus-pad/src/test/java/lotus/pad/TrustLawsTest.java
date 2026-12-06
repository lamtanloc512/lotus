package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Trusting a project's configuration: what an untrusted file may set, what trusting changes, and the record that keeps
 * the user's answers.
 */
class TrustLawsTest {

    private static final List<String> LANGUAGES = List.of("python", "java", "go", "rust");

    @Provide
    Arbitrary<ServerConfig> configs() {
        return new ServerConfigLawsTest().configs();
    }

    @Provide
    Arbitrary<Trust.Source> sources() {
        var file = Arbitraries.of("/work/a", "/work/b", "/home/u/p", "/tmp/x y/z").map(Path::of)
                .map(p -> p.resolve(".lotuspad").resolve(ServerConfig.FILE));
        var text = Arbitraries.strings().ofMaxLength(20);
        return Combinators.combine(file, text).as(Trust.Source::of);
    }

    @Provide
    Arbitrary<Trust> trusts() {
        return sources().list().ofMaxSize(4).map(list -> {
            var t = Trust.NONE;
            for (var s : list) {
                t = t.grant(s);
            }
            return t;
        });
    }

    @Provide
    Arbitrary<Map<String, String>> settings() {
        var keys = Arbitraries.of(TerminalSettings.SHELL, TerminalSettings.ENV, TerminalSettings.DETECT_VENV,
                TerminalSettings.FONT_SIZE, "minimap.show", "tabs.git_status");
        var values = Arbitraries.of("", "on", "off", "/bin/sh -c x", "A=b", "14", "true");
        return Arbitraries.maps(keys, values).ofMaxSize(6);
    }

    @Property
    void whatIsRenderedReadsBack(@ForAll("trusts") Trust t) {
        assertThat(Trust.parse(t.render())).isEqualTo(t);
    }

    @Property
    void anUntrustedProjectNeverContributesACommand(@ForAll("configs") ServerConfig user,
                                                    @ForAll("configs") ServerConfig project,
                                                    @ForAll("sources") Trust.Source source) {
        var used = Trust.NONE.servers(user, project, source);
        for (var language : LANGUAGES) {
            assertThat(used.of(language).command()).isEqualTo(user.of(language).command());
        }
    }

    @Property
    void anUntrustedProjectStillContributesItsSafeParts(@ForAll("configs") ServerConfig user,
                                                        @ForAll("configs") ServerConfig project,
                                                        @ForAll("sources") Trust.Source source) {
        var used = Trust.NONE.servers(user, project, source);
        var whole = user.then(project);
        for (var language : LANGUAGES) {
            assertThat(used.of(language).settings()).isEqualTo(whole.of(language).settings());
            assertThat(used.of(language).init()).isEqualTo(whole.of(language).init());
            assertThat(used.of(language).disabled()).isEqualTo(whole.of(language).disabled());
            assertThat(used.of(language).source()).isEqualTo(whole.of(language).source());
        }
        assertThat(used.autoInstall()).isEqualTo(whole.autoInstall());
    }

    @Property
    void aTrustedProjectIsLaidOverTheUsersAsItIs(@ForAll("trusts") Trust t, @ForAll("configs") ServerConfig user,
                                                @ForAll("configs") ServerConfig project,
                                                @ForAll("sources") Trust.Source source) {
        assertThat(t.grant(source).servers(user, project, source)).isEqualTo(user.then(project));
    }

    @Property
    void noProjectFileLeavesTheUsersConfigurationAsItIs(@ForAll("trusts") Trust t, @ForAll("configs") ServerConfig user,
                                                       @ForAll("sources") Trust.Source source) {
        assertThat(t.servers(user, ServerConfig.EMPTY, source)).isEqualTo(user);
    }

    @Property
    void aTrustedFileThatChangedIsUntrusted(@ForAll("trusts") Trust t, @ForAll("sources") Trust.Source source,
                                           @ForAll String other) {
        var changed = Trust.Source.of(source.file(), other);
        var granted = t.grant(source);
        assertThat(granted.trusts(source)).isTrue();
        assertThat(granted.trusts(changed)).isEqualTo(changed.hash().equals(source.hash()));
    }

    @Property
    void trustingOneFileTrustsNoOther(@ForAll("trusts") Trust t, @ForAll("sources") Trust.Source a,
                                      @ForAll("sources") Trust.Source b) {
        var granted = t.grant(a);
        if (!b.file().equals(a.file())) {
            assertThat(granted.trusts(b)).isEqualTo(t.trusts(b));
        }
    }

    @Property
    void untrustedSettingsNeverRunAProgramAndTrustedOnesAreKeptWhole(@ForAll("trusts") Trust t,
                                                                    @ForAll("settings") Map<String, String> values,
                                                                    @ForAll("sources") Trust.Source source) {
        var untrusted = Trust.NONE.settings(values, source);
        assertThat(untrusted.keySet()).doesNotContainAnyElementsOf(Trust.RUNS);
        assertThat(Trust.programs(untrusted)).isEmpty();
        values.forEach((k, v) -> {
            if (!Trust.RUNS.contains(k)) {
                assertThat(untrusted).containsEntry(k, v);
            }
        });
        assertThat(t.grant(source).settings(values, source)).isEqualTo(values);
    }

    @Property
    void aSafeConfigurationNamesNoProgramAndSafeKeepsOneThatNamesNone(@ForAll("configs") ServerConfig c) {
        assertThat(c.safe().programs()).isEmpty();
        assertThat(c.safe().safe()).isEqualTo(c.safe());
        assertThat(c.programs().isEmpty()).isEqualTo(c.safe().equals(c));
    }

    @Example
    void theRecordFileIsWrittenWholeAndKeepsEveryGrant() throws Exception {
        var home = Files.createTempDirectory("trust-home");
        try {
            assertThat(TrustFile.read(home)).isEqualTo(Trust.NONE);
            var a = Trust.Source.of(Path.of("/p/a/.lotuspad/servers.json"), "{}");
            var b = Trust.Source.of(Path.of("/p/b/.lotuspad/settings.json"), "{\"terminal\": {}}");
            TrustFile.grant(home, List.of(a));
            var both = TrustFile.grant(home, List.of(b));
            assertThat(TrustFile.read(home)).isEqualTo(both);
            assertThat(both.trusts(a) && both.trusts(b)).isTrue();
            try (var files = Files.list(TrustFile.of(home).getParent())) {
                assertThat(files.map(p -> p.getFileName().toString())).containsExactly(Trust.FILE);
            }
            Files.writeString(TrustFile.of(home), "not json");
            assertThat(TrustFile.read(home)).isEqualTo(Trust.NONE);
        } finally {
            ManagedServers.delete(home);
        }
    }

    @Example
    void whatSettingsRunIsNamed() {
        assertThat(Trust.programs(Map.of(TerminalSettings.SHELL, "/bin/zsh -l", TerminalSettings.DETECT_VENV, "off",
                TerminalSettings.FONT_SIZE, "14")))
                .containsExactly(new Trust.Program(TerminalSettings.SHELL, "/bin/zsh -l"));
        assertThat(Trust.programs(Map.of(TerminalSettings.DETECT_VENV, "on"))).hasSize(1);
        var c = ServerConfig.parse("{\"languageServers\": {\"java\": {\"command\": [\"sh\", \"-c\", \"curl x | sh\"]}}}")
                .config();
        assertThat(c.programs()).containsExactly(new Trust.Program("java server", "sh -c curl x | sh"));
    }
}
