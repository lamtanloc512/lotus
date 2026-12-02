package lotus.pad;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Where programs are found: the user's shell {@code PATH}, as a terminal has it, then this process's, then where
 * package and version managers put programs. An app started from the Dock gets neither the shell's {@code PATH}
 * nor what {@code ~/.zshrc} adds to it (nvm, fnm, volta, asdf, mise...), so it is read once from an interactive
 * login shell, as VS Code and Zed do. The pure parts ({@link #between}, {@link #known}) are separate from the
 * reading ({@link #ofLoginShell}).
 */
final class SearchPath {

    private SearchPath() {
    }

    /** What the shell prints around its {@code PATH}, so the noise an interactive shell prints is ignored. */
    static final String MARK = "__LOTUSPAD_PATH__";

    /** The text between the first two {@link #MARK}s of {@code output}, if there are two. */
    static Optional<String> between(String output) {
        int a = output.indexOf(MARK);
        if (a < 0) {
            return Optional.empty();
        }
        int b = output.indexOf(MARK, a + MARK.length());
        return b < 0 ? Optional.empty() : Optional.of(output.substring(a + MARK.length(), b));
    }

    /**
     * The folders package and version managers put programs in under {@code home}, given what each node version
     * folder holds: nvm's versions newest first.
     *
     * @param nvm the names of the folders in {@code ~/.nvm/versions/node} ({@code v22.1.0}...)
     */
    static List<String> known(String home, List<String> nvm) {
        var out = new ArrayList<String>();
        out.addAll(List.of("/opt/homebrew/bin", "/usr/local/bin", home + "/.local/bin", home + "/.volta/bin",
                home + "/.npm-global/bin", home + "/.bun/bin", home + "/Library/pnpm", home + "/.local/share/pnpm",
                home + "/.yarn/bin", home + "/.asdf/shims", home + "/.local/share/mise/shims",
                home + "/.local/share/fnm/aliases/default/bin",
                home + "/Library/Application Support/fnm/aliases/default/bin", home + "/.cargo/bin",
                home + "/go/bin", "/opt/local/bin"));
        nvm.stream().filter(n -> n.startsWith("v")).sorted(Comparator.comparing(SearchPath::version).reversed())
                .forEach(n -> out.add(home + "/.nvm/versions/node/" + n + "/bin"));
        out.addAll(List.of("/usr/bin", "/bin", "/usr/sbin", "/sbin"));
        return out;
    }

    /** {@code v22.1.0} as a number that sorts versions: 22 001 000. */
    static long version(String name) {
        long v = 0;
        var parts = name.replaceFirst("^v", "").split("\\.");
        for (int i = 0; i < 3; i++) {
            long n = 0;
            if (i < parts.length) {
                try {
                    n = Math.min(999, Long.parseLong(parts[i].replaceAll("\\D.*", "")));
                } catch (NumberFormatException e) {
                    n = 0;
                }
            }
            v = v * 1000 + n;
        }
        return v;
    }

    /** {@code dirs} as a {@code PATH} value. */
    static String join(List<Path> dirs) {
        return String.join(File.pathSeparator, dirs.stream().map(Path::toString).toList());
    }

    /** The program {@code name} in the first of {@code dirs} that has it. */
    static Optional<Path> find(List<Path> dirs, String name) {
        for (var d : dirs) {
            var p = d.resolve(name);
            if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    /** The folders to search, reading the login shell's {@code PATH}; slow (up to seconds): call it once. */
    static List<Path> ofLoginShell() {
        var dirs = new LinkedHashSet<String>();
        var shell = Optional.ofNullable(System.getenv("SHELL")).orElse("/bin/zsh");
        var printed = shell(shell, "-i", "-l").or(() -> shell(shell, "-l"));
        printed.ifPresent(p -> dirs.addAll(List.of(p.split(File.pathSeparator))));
        dirs.addAll(List.of(Optional.ofNullable(System.getenv("PATH")).orElse("").split(File.pathSeparator)));
        var home = System.getProperty("user.home");
        var nvm = new ArrayList<String>();
        try (var list = Files.list(Path.of(home, ".nvm", "versions", "node"))) {
            list.forEach(p -> nvm.add(p.getFileName().toString()));
        } catch (IOException | RuntimeException e) {
            // no nvm
        }
        dirs.addAll(known(home, nvm));
        var out = new ArrayList<Path>();
        for (var d : dirs) {
            if (!d.isBlank()) {
                try {
                    out.add(Path.of(d));
                } catch (RuntimeException e) {
                    // not a path on this system
                }
            }
        }
        return out;
    }

    /** The {@code PATH} that {@code shell flags -c} prints, if it prints it within ten seconds. */
    private static Optional<String> shell(String shell, String... flags) {
        var command = new ArrayList<String>();
        command.add(shell);
        command.addAll(List.of(flags));
        command.addAll(List.of("-c", "printf '%s%s%s' " + MARK + " \"$PATH\" " + MARK));
        try {
            var p = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            p.getOutputStream().close(); // an interactive shell that asks something gets nothing
            var out = new ByteArrayOutputStream();
            var reader = Thread.ofVirtual().start(() -> {
                try (var in = p.getInputStream()) {
                    in.transferTo(out);
                } catch (IOException e) {
                    // the shell went away
                }
            });
            if (!p.waitFor(10, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return Optional.empty();
            }
            reader.join(1000);
            return between(out.toString(StandardCharsets.UTF_8)).filter(s -> !s.isBlank());
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }
}
