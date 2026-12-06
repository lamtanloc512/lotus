package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A module jdtls began to import and never configured is found; any other is not. */
class JdtlsDataTest {

    private static final String JAVA = "<nature>org.eclipse.jdt.core.javanature</nature>";
    private static final String MAVEN = "<nature>org.eclipse.m2e.core.maven2Nature</nature>";
    private static final String GRADLE = "<nature>org.eclipse.buildship.core.gradleprojectnature</nature>";

    @Provide
    Arbitrary<java.util.List<String>> parts() {
        return Arbitraries.of(JAVA, MAVEN, GRADLE, "<arguments>" + JdtlsData.MARK + "</arguments>", "<name>x</name>")
                .list().ofMaxSize(6);
    }

    @Property(tries = 500)
    void halfImportedIsJdtlsBuildToolWithoutJava(@ForAll("parts") java.util.List<String> parts,
                                                 @ForAll boolean sources) {
        var text = "<projectDescription>" + String.join("", parts) + "</projectDescription>";
        boolean expected = sources && parts.stream().anyMatch(p -> p.contains(JdtlsData.MARK))
                && !parts.contains(JAVA) && (parts.contains(MAVEN) || parts.contains(GRADLE));
        assertThat(JdtlsData.halfImported(text, sources)).isEqualTo(expected);
    }

    @Example
    void findsTheHalfConfiguredModulesOfAProject() throws Exception {
        var root = Files.createTempDirectory("jdtls-data");
        try {
            module(root.resolve("core"), MAVEN, true);
            module(root.resolve("pad"), JAVA + MAVEN, true);
            module(root, MAVEN, false);
            module(root.resolve(".claude/worktrees/w/core"), MAVEN, true);
            assertThat(JdtlsData.halfImported(root)).containsExactly(root.resolve("core"));
        } finally {
            ManagedServers.delete(root);
        }
    }

    private static void module(Path dir, String natures, boolean sources) throws Exception {
        Files.createDirectories(dir);
        if (sources) {
            Files.createDirectories(dir.resolve("src/main/java"));
        }
        Files.writeString(dir.resolve(".project"), "<projectDescription><natures>" + natures + "</natures><filter>"
                + JdtlsData.MARK + "</filter></projectDescription>");
    }
}
