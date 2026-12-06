package lotus.process;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Finding a program in a list of folders. Pure functions of the
 * platform's {@link Rules}, the folders and the files they hold; the same lookup serves every caller that starts a
 * program by name (agents, language servers, git).
 *
 * <p>Laws: with {@link Rules#POSIX} the program is the bare name, the first folder that holds an executable regular
 * file of it wins. With {@link Rules#WINDOWS} a name without a listed extension is tried with each extension of
 * {@code PATHEXT} in turn, in each folder in turn; a name that already ends in a listed extension is taken as it is.
 * A {@code .cmd} or {@code .bat} program found this way is started as it is: {@link ProcessBuilder} quotes its
 * arguments for {@code cmd.exe} itself, which a hand-made {@code cmd.exe /c} line would not.
 *
 * <p>Why here: the module has no dependency but {@code java.base} and every module that starts a process reads it.
 */
public final class Programs {

    private Programs() {
    }

    /** How programs are named and started on a platform. */
    public enum Rules {
        POSIX, WINDOWS;

        /** The rules of the machine this runs on. */
        public static Rules current() {
            return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? WINDOWS : POSIX;
        }
    }

    /** What Windows uses when {@code PATHEXT} is not set. */
    public static final String DEFAULT_PATHEXT = ".COM;.EXE;.BAT;.CMD";

    /** The extensions in a {@code PATHEXT} value, in order; the default when it is null or blank. */
    public static List<String> extensions(String pathext) {
        var value = pathext == null || pathext.isBlank() ? DEFAULT_PATHEXT : pathext;
        var out = new LinkedHashSet<String>();
        for (var part : value.split(";")) {
            var e = part.strip();
            if (!e.isEmpty()) {
                out.add(e.startsWith(".") ? e : "." + e);
            }
        }
        return List.copyOf(out);
    }

    /** {@link #find(Rules, List, String, String)} on this machine's rules and its {@code PATHEXT}. */
    public static Optional<Path> find(List<Path> dirs, String name) {
        return find(Rules.current(), dirs, name, System.getenv("PATHEXT"));
    }

    /**
     * The program {@code name} in the first of {@code dirs} that holds it.
     *
     * @param pathext the {@code PATHEXT} value, used with {@link Rules#WINDOWS} only; null for the default
     */
    public static Optional<Path> find(Rules rules, List<Path> dirs, String name, String pathext) {
        Objects.requireNonNull(rules, "rules");
        Objects.requireNonNull(name, "name");
        if (name.isEmpty()) {
            return Optional.empty();
        }
        var names = candidates(rules, name, pathext);
        for (var dir : dirs) {
            for (var n : names) {
                var p = dir.resolve(n);
                if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                    return Optional.of(p);
                }
            }
        }
        return Optional.empty();
    }

    private static List<String> candidates(Rules rules, String name, String pathext) {
        if (rules == Rules.POSIX) {
            return List.of(name);
        }
        var exts = extensions(pathext);
        var lower = name.toLowerCase(Locale.ROOT);
        for (var e : exts) {
            if (lower.endsWith(e.toLowerCase(Locale.ROOT))) {
                return List.of(name);
            }
        }
        var out = new ArrayList<String>();
        for (var e : exts) {
            out.add(name + e);
            var l = e.toLowerCase(Locale.ROOT);
            if (!l.equals(e)) {
                out.add(name + l);
            }
        }
        return out;
    }
}
