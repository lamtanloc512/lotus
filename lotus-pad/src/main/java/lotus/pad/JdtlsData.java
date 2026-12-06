package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Whether jdtls's data folder for a project was left by an import that stopped halfway. jdtls writes a module's
 * {@code .project} with its build tool's nature first and the Java nature once the module is configured; when
 * configuring fails, the next start finds the project imported and never configures it again, so every hover and
 * definition in it comes back empty. Such a folder is thrown away and the project imported anew.
 *
 * <p>Law ({@code JdtlsDataTest}): a {@code .project} is half imported exactly when jdtls wrote it, it names Maven's or
 * Gradle's nature and not Java's, and its module has Java sources.
 */
final class JdtlsData {

    /** The filter jdtls writes into every {@code .project} it makes. */
    static final String MARK = "__CREATED_BY_JAVA_LANGUAGE_SERVER__";

    private static final Set<String> SKIPPED = Set.of("target", "build", "node_modules", "out", "bin");

    private JdtlsData() {
    }

    /** Whether {@code projectFile}'s text, of a module that {@code hasSources}, is one jdtls left half configured. */
    static boolean halfImported(String projectFile, boolean hasSources) {
        return hasSources && projectFile.contains(MARK) && !projectFile.contains("org.eclipse.jdt.core.javanature")
                && (projectFile.contains("org.eclipse.m2e.core.maven2Nature")
                || projectFile.contains("org.eclipse.buildship.core.gradleprojectnature"));
    }

    /** The modules under {@code root}, three folders deep, whose {@code .project} jdtls left half configured. */
    static List<Path> halfImported(Path root) {
        var out = new ArrayList<Path>();
        visit(root, 0, out);
        return out;
    }

    private static void visit(Path dir, int depth, List<Path> out) {
        var file = dir.resolve(".project");
        if (Files.isRegularFile(file)) {
            try {
                boolean sources = Files.isDirectory(dir.resolve("src/main/java"))
                        || Files.isDirectory(dir.resolve("src/test/java"));
                if (halfImported(Files.readString(file), sources)) {
                    out.add(dir);
                }
            } catch (IOException | RuntimeException e) {
                // unreadable: not counted
            }
        }
        if (depth == 3) {
            return;
        }
        try (var list = Files.list(dir)) {
            for (var child : list.filter(Files::isDirectory).toList()) {
                var name = child.getFileName().toString();
                if (!name.startsWith(".") && !SKIPPED.contains(name)) {
                    visit(child, depth + 1, out);
                }
            }
        } catch (IOException e) {
            // unreadable: nothing below it
        }
    }
}
