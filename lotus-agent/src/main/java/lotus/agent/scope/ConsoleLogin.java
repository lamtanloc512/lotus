package lotus.agent.scope;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Signing in to an Anthropic Console account through the official {@code ant} command line: {@code ant auth
 * login} opens the browser and stores a profile under {@code ~/.config/anthropic/}; each model call then takes a
 * short-lived access token from {@code ant auth print-credentials --access-token}, which refreshes it when
 * needed. Usage is billed to that account's API usage, as with a key; it is not a Claude subscription login.
 * Engine (OOP): runs processes, caches the token for a few minutes; thread-safe.
 */
public final class ConsoleLogin implements Supplier<String> {

    /** How the command line is installed on this machine, for messages and to copy. */
    public static final String INSTALL = install(lotus.api.Platform.current());

    /**
     * The line that installs {@code ant} on {@code platform}: Homebrew on macOS and Linux; on Windows, which it has
     * no package for, from its sources with Go (1.22 or later), into {@code go env GOPATH}'s {@code bin}. Pure.
     */
    public static String install(lotus.api.Platform platform) {
        return switch (platform) {
            case MAC, LINUX -> "brew install anthropics/tap/ant";
            case WINDOWS -> "go install github.com/anthropics/anthropic-cli/v2/cmd/ant@latest";
        };
    }

    /** How long a fetched token is used before asking {@code ant} again. */
    static final Duration REUSE = Duration.ofMinutes(4);

    private final Path ant;
    private String token = "";
    private Instant fetched = Instant.EPOCH;

    /** Signing in with the {@code ant} program at {@code ant}. */
    public ConsoleLogin(Path ant) {
        this.ant = Objects.requireNonNull(ant, "ant");
    }

    /** The {@code ant} program in one of {@code dirs}, if it is installed. */
    public static Optional<Path> find(List<Path> dirs) {
        return lotus.process.Programs.find(dirs, "ant");
    }

    /** The program this signs in with. */
    public Path ant() {
        return ant;
    }

    /**
     * Signs in: opens the browser on Anthropic's sign-in page and waits, up to ten minutes, until the user
     * finishes there (choosing the organization and workspace).
     *
     * @throws IOException if {@code ant} fails or the sign-in is not finished in time
     */
    public void login() throws IOException {
        run(Duration.ofMinutes(10), "auth", "login");
        forget();
    }

    /** Signs out of the active profile. */
    public void logout() throws IOException {
        run(Duration.ofSeconds(20), "auth", "logout");
        forget();
    }

    /** Whether a profile is signed in: a token can be had. */
    public boolean signedIn() {
        try {
            return !get().isEmpty();
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /**
     * A current access token for {@code Authorization: Bearer}, refreshed by {@code ant} when it runs out.
     *
     * @throws IllegalStateException if no profile is signed in, or {@code ant} fails
     */
    @Override
    public synchronized String get() {
        var now = Instant.now();
        if (!token.isEmpty() && now.isBefore(fetched.plus(REUSE))) {
            return token;
        }
        try {
            var out = run(Duration.ofSeconds(30), "auth", "print-credentials", "--access-token").strip();
            if (out.isEmpty() || out.contains(" ") || out.startsWith("{")) {
                throw new IllegalStateException("Not signed in to an Anthropic Console account");
            }
            token = out;
            fetched = now;
            return token;
        } catch (IOException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private synchronized void forget() {
        token = "";
        fetched = Instant.EPOCH;
    }

    /** Runs {@code ant args}, without the key variables that would override the profile, and returns its output. */
    private String run(Duration limit, String... args) throws IOException {
        var command = new ArrayList<String>();
        command.add(ant.toString());
        command.addAll(List.of(args));
        var pb = new ProcessBuilder(command);
        pb.environment().remove("ANTHROPIC_API_KEY"); // a key or token in the environment wins over the profile
        pb.environment().remove("ANTHROPIC_AUTH_TOKEN");
        pb.redirectErrorStream(false);
        var p = pb.start();
        try {
            p.getOutputStream().close();
            var out = new java.io.ByteArrayOutputStream();
            var err = new java.io.ByteArrayOutputStream();
            var reader = Thread.ofVirtual().start(() -> copy(p.getInputStream(), out));
            var errors = Thread.ofVirtual().start(() -> copy(p.getErrorStream(), err));
            if (!p.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                p.destroy();
                throw new IOException("ant " + String.join(" ", args) + " did not finish");
            }
            reader.join();
            errors.join();
            if (p.exitValue() != 0) {
                var why = err.toString(StandardCharsets.UTF_8).strip();
                throw new IOException(why.isEmpty() ? "ant " + String.join(" ", args) + " failed" : last(why));
            }
            return out.toString(StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            p.destroy();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }

    private static void copy(java.io.InputStream in, java.io.ByteArrayOutputStream out) {
        try (in) {
            in.transferTo(out);
        } catch (IOException e) {
            // the process went away
        }
    }

    /** The last line of {@code text}: where command lines put the reason. */
    private static String last(String text) {
        var lines = text.lines().filter(l -> !l.isBlank()).toList();
        return lines.isEmpty() ? text : lines.getLast().strip();
    }
}
