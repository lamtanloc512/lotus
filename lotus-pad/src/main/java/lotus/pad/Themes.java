package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Result;
import lotus.kit.Look;
import lotus.kit.VsTheme;

/**
 * Reading a VS Code theme file the user chose: the file and the files it {@code include}s (inside its own folder),
 * through the pure {@link VsTheme#parse}. The one effect is the reads, so call it from a command.
 */
final class Themes {

    /** The largest theme file read, in bytes: real ones are a few dozen kilobytes. */
    static final long LIMIT = 4L * 1024 * 1024;

    private Themes() {
    }

    /**
     * The look a theme file gives.
     *
     * @throws IOException if the file cannot be read, or is not a theme (the message says why)
     */
    static Look read(Path file) throws IOException {
        return read(file, file.toAbsolutePath().normalize().getParent());
    }

    /**
     * The look a theme file gives, its includes read relative to its folder and only from inside {@code root}
     * (an extension's folder).
     *
     * @throws IOException if the file cannot be read, is outside {@code root}, or is not a theme (the message says why)
     */
    static Look read(Path file, Path root) throws IOException {
        var path = file.toAbsolutePath().normalize();
        var top = root.toAbsolutePath().normalize();
        if (!path.startsWith(top)) {
            throw new IOException(file.getFileName() + " is outside " + top);
        }
        var dir = path.getParent();
        var text = text(path);
        var parsed = VsTheme.parse(text, Pad.baseName(file.getFileName().toString()), name -> include(dir, top, name));
        return switch (parsed) {
            case Result.Ok<VsTheme>(var theme) -> theme.look();
            case Result.Err<VsTheme>(var message) -> throw new IOException(message);
        };
    }

    /** A file the theme names, relative to its folder and staying inside {@code root}; empty when there is no such readable file. */
    private static Optional<String> include(Path dir, Path root, String name) {
        try {
            var path = dir.resolve(name).normalize();
            if (!path.startsWith(root) || !Files.isRegularFile(path)) {
                return Optional.empty();
            }
            return Optional.of(text(path));
        } catch (IOException | InvalidPathException e) {
            return Optional.empty();
        }
    }

    private static String text(Path file) throws IOException {
        if (Files.size(file) > LIMIT) {
            throw new IOException(file.getFileName() + " is too large to be a theme");
        }
        return Files.readString(file);
    }
}
