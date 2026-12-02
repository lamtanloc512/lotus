package lotus.git;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Scratch repositories for the engine's tests, built by running git directly (the engine only reads). Nothing here
 * depends on the machine's git configuration: the author, the committer, the dates, the default branch and the
 * configuration files come from the environment, and the home folder is an empty folder.
 */
final class Repos {

    static final long DATE = 1_700_000_000L;

    private static final Path HOME = home();

    private Repos() {
    }

    private static Path home() {
        try {
            var dir = Files.createTempDirectory("lotus-git-home");
            dir.toFile().deleteOnExit();
            return dir;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The environment of every git here, with {@code config} as {@code -c} options would give it. */
    static Map<String, String> env(Map<String, String> config) {
        var all = new HashMap<String, String>();
        all.put("GIT_CONFIG_GLOBAL", HOME.resolve("none").toString());
        all.put("GIT_CONFIG_NOSYSTEM", "1");
        all.put("HOME", HOME.toString());
        all.put("XDG_CONFIG_HOME", HOME.resolve("xdg").toString());
        all.put("GIT_AUTHOR_NAME", "Lotus Test");
        all.put("GIT_AUTHOR_EMAIL", "lotus@example.com");
        all.put("GIT_COMMITTER_NAME", "Lotus Test");
        all.put("GIT_COMMITTER_EMAIL", "lotus@example.com");
        all.put("GIT_AUTHOR_DATE", "@" + DATE + " +0000");
        all.put("GIT_COMMITTER_DATE", "@" + DATE + " +0000");
        var settings = new HashMap<String, String>();
        settings.put("init.defaultBranch", "main");
        settings.put("commit.gpgsign", "false");
        settings.put("core.autocrlf", "false");
        settings.put("protocol.file.allow", "always");
        settings.putAll(config);
        int k = 0;
        for (var e : settings.entrySet()) {
            all.put("GIT_CONFIG_KEY_" + k, e.getKey());
            all.put("GIT_CONFIG_VALUE_" + k, e.getValue());
            k++;
        }
        all.put("GIT_CONFIG_COUNT", String.valueOf(k));
        return all;
    }

    static Map<String, String> env() {
        return env(Map.of());
    }

    /** The engine under test, on the git found on the path, in this environment. */
    static GitCli engine() {
        return GitCli.onPath().withEnvironment(env());
    }

    static GitCli engine(Map<String, String> config) {
        return GitCli.onPath().withEnvironment(env(config));
    }

    record Run(int exit, byte[] out, String err) {
        String text() {
            return new String(out, UTF_8);
        }
    }

    static Run run(Path dir, byte[] stdin, List<String> args, Map<String, String> env) {
        var command = new ArrayList<String>();
        command.add(GitCli.onPath().program().toString());
        command.addAll(args);
        var builder = new ProcessBuilder(command).directory(dir.toFile());
        builder.environment().putAll(env);
        try {
            var process = builder.start();
            var out = CompletableFuture.supplyAsync(() -> bytes(process.getInputStream()));
            var err = CompletableFuture.supplyAsync(() -> bytes(process.getErrorStream()));
            try (var in = process.getOutputStream()) {
                in.write(stdin);
            }
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("git " + args + " ran for more than 30 s");
            }
            return new Run(process.exitValue(), out.join(), new String(err.join(), UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static byte[] bytes(java.io.InputStream in) {
        try (in) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static boolean gitRuns() {
        try {
            var dir = Files.createTempDirectory("lotus-git-probe");
            try {
                return run(dir, new byte[0], List.of("--version"), env()).exit() == 0;
            } finally {
                Files.deleteIfExists(dir);
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** Runs git here and returns what it printed; its exit must be zero. */
    static String git(Path dir, String... args) {
        return git(dir, env(), args);
    }

    static String git(Path dir, Map<String, String> env, String... args) {
        var run = run(dir, new byte[0], List.of(args), env);
        assertThat(run.exit()).as("git %s: %s", List.of(args), run.err()).isZero();
        return run.text();
    }

    /** The version of the git these tests ran against. */
    static String version() {
        return git(Path.of("").toAbsolutePath(), "--version").strip();
    }

    static Path init(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        git(dir, "init", "-q");
        return dir;
    }

    static void write(Path file, String text) {
        write(file, text.getBytes(UTF_8));
    }

    static void write(Path file, byte[] bytes) {
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes {@code text} to {@code name} and commits everything. */
    static void commit(Path repo, String name, String text) {
        write(repo.resolve(name), text);
        commitAll(repo, "edit " + name);
    }

    static void commitAll(Path repo, String message) {
        git(repo, "add", "-A");
        git(repo, "commit", "-q", "--allow-empty", "-m", message);
    }

    static String head(Path repo) {
        return git(repo, "rev-parse", "HEAD").strip();
    }

    static void delete(Path dir) {
        try (Stream<Path> files = Files.walk(dir)) {
            for (var p : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
