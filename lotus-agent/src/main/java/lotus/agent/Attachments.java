package lotus.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The files a request mentions ({@code @path}, {@code @"a path"}, {@code @path:12-20}) and which of them are
 * pictures, which go to the model as images rather than as paths to read. Pure.
 *
 * <p>Laws ({@code AttachmentsLawsTest}): a mention written by the composer (with or without lines, quoted when the
 * path has a space) reads back as its path; each picture is named once, in the order first mentioned.
 */
public final class Attachments {

    private Attachments() {
    }

    /** The pictures the model can see, by extension, with their media types. */
    public static Optional<String> mediaType(String path) {
        var name = path.toLowerCase(Locale.ROOT);
        if (name.endsWith(".png")) {
            return Optional.of("image/png");
        }
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
            return Optional.of("image/jpeg");
        }
        if (name.endsWith(".gif")) {
            return Optional.of("image/gif");
        }
        if (name.endsWith(".webp")) {
            return Optional.of("image/webp");
        }
        return Optional.empty();
    }

    /** The paths {@code request} mentions, in order, each once. */
    public static List<String> mentions(String request) {
        var out = new LinkedHashSet<String>();
        int i = 0;
        while ((i = request.indexOf('@', i)) >= 0) {
            boolean start = i == 0 || Character.isWhitespace(request.charAt(i - 1));
            i++;
            if (!start || i >= request.length()) {
                continue;
            }
            String path;
            if (request.charAt(i) == '"') {
                int end = request.indexOf('"', i + 1);
                if (end < 0) {
                    continue;
                }
                path = request.substring(i + 1, end);
                i = end + 1;
            } else {
                int end = i;
                while (end < request.length() && !Character.isWhitespace(request.charAt(end))) {
                    end++;
                }
                path = request.substring(i, end);
                i = end;
                path = path.replaceAll("[.,;:!?)]+$", ""); // the end of the sentence
                path = path.replaceFirst(":\\d+(-\\d+)?$", ""); // the lines a mention may name
            }
            if (!path.isBlank()) {
                out.add(path);
            }
        }
        return new ArrayList<>(out);
    }

    /** Where pictures pasted into a request are kept, outside any project: they may be sent from there too. */
    public static Path pasted() {
        return Path.of(System.getProperty("user.home"), ".lotuspad", "pasted");
    }

    /** Where pictures a tool's result carried are kept, one file per call: see {@link #shown(String)}. */
    public static Path shown() {
        return Path.of(System.getProperty("user.home"), ".lotuspad", "shown");
    }

    /** The file that keeps the picture call {@code call}'s result carried, its name the call's id made safe. */
    public static Path shown(String call) {
        return shown().resolve(call.replaceAll("[^A-Za-z0-9_-]", "_"));
    }

    /** The file a picture's mention names, when it may go to the model: see {@link #picture(Path, Path, String)}. */
    public static Optional<Path> picture(Path root, String mention) {
        return picture(root, pasted(), mention);
    }

    /**
     * The file {@code mention} names (relative to {@code root}, or absolute) when it may go to the model as a picture:
     * a picture by its name that is a file inside {@code root} or inside {@code pasted}. A mention that leaves both
     * ({@code ../}, another folder) names nothing.
     */
    public static Optional<Path> picture(Path root, Path pasted, String mention) {
        if (mediaType(mention).isEmpty()) {
            return Optional.empty();
        }
        var dir = root.toAbsolutePath().normalize();
        var file = dir.resolve(mention).normalize();
        var kept = pasted.toAbsolutePath().normalize();
        return (file.startsWith(dir) || file.startsWith(kept)) && Files.isRegularFile(file) ? Optional.of(file)
                : Optional.empty();
    }

    /** The pictures among the paths {@code request} mentions. */
    public static List<String> images(String request) {
        return mentions(request).stream().filter(p -> mediaType(p).isPresent()).toList();
    }
}
