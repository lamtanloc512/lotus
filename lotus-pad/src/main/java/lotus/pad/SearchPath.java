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
 * login shell, as VS Code does. The pure parts ({@link #between}, {@link #known}) are separate from the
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
     * The folders package managers and installers put programs in on {@code platform}, under {@code home}, given what
     * each node version folder holds: nvm's versions newest first. On Windows, where an installer adds its folder
     * only to the user's saved {@code PATH}, which a running app does not see: Claude Code's
     * ({@code %USERPROFILE%\.local\bin}), Codex's ({@code %LOCALAPPDATA%\Programs\OpenAI\Codex\bin}), npm's
     * global one ({@code %APPDATA%\npm}), Cargo's, Go's and Bun's; a variable {@code env} lacks names no folder. Pure.
     *
     * @param env the environment, read for {@code LOCALAPPDATA} and {@code APPDATA} on Windows
     * @param nvm the names of the folders in {@code ~/.nvm/versions/node} ({@code v22.1.0}...)
     */
    static List<String> known(lotus.api.Platform platform, java.util.Map<String, String> env, String home,
                              List<String> nvm) {
        if (platform == lotus.api.Platform.WINDOWS) {
            var out = new ArrayList<String>();
            out.add(home + "\\.local\\bin");
            Optional.ofNullable(env.get("LOCALAPPDATA")).filter(v -> !v.isBlank())
                    .ifPresent(v -> out.add(v + "\\Programs\\OpenAI\\Codex\\bin"));
            Optional.ofNullable(env.get("APPDATA")).filter(v -> !v.isBlank()).ifPresent(v -> out.add(v + "\\npm"));
            out.addAll(List.of(home + "\\.cargo\\bin", home + "\\go\\bin", home + "\\.bun\\bin"));
            return out;
        }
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
        return merged(printedByLoginShell());
    }

    /** What an interactive login shell prints as its {@code PATH}, if it prints it. Slow: it runs the user's shell setup. */
    static Optional<String> printedByLoginShell() {
        var shell = Optional.ofNullable(System.getenv("SHELL")).orElse("/bin/zsh");
        return shell(shell, "-i", "-l").or(() -> shell(shell, "-l"));
    }

    /**
     * The folders to search without waiting for a shell: this process's {@code PATH} and where package and version
     * managers put programs. Reads a few folders; never runs a program.
     */
    static List<Path> immediate() {
        return merged(Optional.empty());
    }

    /** {@code printed} (a shell's {@code PATH}), then this process's {@code PATH}, then {@link #known} places. */
    private static List<Path> merged(Optional<String> printed) {
        var dirs = new LinkedHashSet<String>();
        printed.ifPresent(p -> dirs.addAll(List.of(p.split(File.pathSeparator))));
        dirs.addAll(List.of(Optional.ofNullable(System.getenv("PATH")).orElse("").split(File.pathSeparator)));
        var home = System.getProperty("user.home");
        var nvm = new ArrayList<String>();
        try (var list = Files.list(Path.of(home, ".nvm", "versions", "node"))) {
            list.forEach(p -> nvm.add(p.getFileName().toString()));
        } catch (IOException | RuntimeException e) {
            // no nvm
        }
        dirs.addAll(known(lotus.api.Platform.current(), System.getenv(), home, nvm));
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

    /** {@code dirs} as the lines of the file that keeps them between launches. */
    static String print(List<Path> dirs) {
        return dirs.stream().map(Path::toString).filter(d -> !d.contains("\n"))
                .collect(java.util.stream.Collectors.joining("\n", "", "\n"));
    }

    /** The folders {@code text} lists, one a line; lines that are blank or not a path are left out. */
    static List<Path> parse(String text) {
        var out = new ArrayList<Path>();
        for (var line : text.split("\n")) {
            if (!line.isBlank()) {
                try {
                    out.add(Path.of(line));
                } catch (RuntimeException e) {
                    // not a path on this system
                }
            }
        }
        return out;
    }

    /**
     * The folders to search at launch: what the last launch kept in {@code cache}, at once; with nothing kept, what
     * the login shell prints if it prints it within {@code wait}, else {@link #immediate}. The shell took 1.3 s here
     * and can take 20 s when its setup hangs, and the window waited for it. The shell is still asked every launch,
     * and its answer is kept for the next one, so a changed {@code PATH} is seen one launch late.
     *
     * @param cache  where the last answer is kept
     * @param asking asks the login shell for its {@code PATH}; runs on another thread
     * @param wait   how long the caller waits for the shell
     */
    static List<Path> startup(Path cache, java.util.function.Supplier<Optional<String>> asking, java.time.Duration wait) {
        var kept = Optional.<List<Path>>empty();
        try {
            kept = Optional.of(parse(Files.readString(cache))).filter(l -> !l.isEmpty());
        } catch (IOException | RuntimeException e) {
            // none kept yet
        }
        var before = kept;
        var answer = new java.util.concurrent.CompletableFuture<Optional<List<Path>>>();
        Thread.ofPlatform().daemon().name("lotuspad-login-path").start(() -> {
            var printed = asking.get();
            var fresh = printed.map(p -> merged(Optional.of(p))); // a shell that said nothing must not replace what was kept
            fresh.filter(f -> !before.equals(Optional.of(f))).ifPresent(f -> keep(cache, f));
            answer.complete(fresh);
        });
        if (kept.isPresent()) {
            return kept.get();
        }
        try {
            var fresh = answer.get(wait.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
            if (fresh.isPresent()) {
                return fresh.get();
            }
        } catch (java.util.concurrent.TimeoutException e) {
            lotus.core.Report.line("the login shell did not print its PATH within " + wait.toMillis()
                    + " ms; starting with the usual places");
        } catch (java.util.concurrent.ExecutionException e) {
            lotus.core.Report.line("could not read the login shell's PATH: " + e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return kept.orElseGet(SearchPath::immediate);
    }

    private static void keep(Path cache, List<Path> dirs) {
        try {
            Files.createDirectories(cache.getParent());
            var part = cache.resolveSibling(cache.getFileName() + ".part");
            Files.writeString(part, print(dirs));
            Files.move(part, cache, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            lotus.core.Report.line("could not keep the search path in " + cache + ": " + e.getMessage());
        }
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
