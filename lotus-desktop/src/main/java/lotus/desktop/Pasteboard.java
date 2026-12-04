package lotus.desktop;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * What the clipboard holds besides text, for a paste that takes files: the files copied in the Finder, or a picture (a
 * screenshot, an image copied from a page) written to a PNG file of its own in the temporary folder. macOS only;
 * elsewhere it holds nothing. Engine (OOP): reads the system pasteboard, from the AppKit main thread.
 */
@SuppressWarnings("restricted") // reading AppKit's bytes is the point; hosts run with --enable-native-access
final class Pasteboard {

    private Pasteboard() {
    }

    /** Where pictures from the clipboard are written. */
    static Path folder() {
        return Path.of(System.getProperty("java.io.tmpdir"), "lotus-paste");
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT);

    /** The files on the clipboard, else its picture as a new PNG file, else nothing. Never throws. */
    static List<Path> files() {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")) {
            return List.of();
        }
        try {
            var copied = copiedFiles();
            if (!copied.isEmpty()) {
                return copied;
            }
            return picture().map(List::of).orElse(List.of());
        } catch (RuntimeException | IOException | LinkageError e) {
            System.err.println("lotus: could not read the clipboard's files: " + e);
            return List.of();
        }
    }

    /** The paths of the {@code public.file-url} items of the general pasteboard, in order. */
    private static List<Path> copiedFiles() {
        var out = new ArrayList<Path>();
        var board = Objc.send(Objc.cls("NSPasteboard"), "generalPasteboard");
        var items = Objc.send(board, "pasteboardItems");
        if (items.equals(MemorySegment.NULL)) {
            return out;
        }
        long n = Objc.sendForLong(items, "count");
        var type = Objc.string("public.file-url");
        for (long i = 0; i < n; i++) {
            var item = Objc.send(items, "objectAtIndex:", i);
            var url = Objc.send(item, "stringForType:", type);
            if (url.equals(MemorySegment.NULL)) {
                continue;
            }
            // the Finder writes file reference URLs (file:///.file/id=…): the file path URL resolves them
            var nsurl = Objc.send(Objc.cls("NSURL"), "URLWithString:", url);
            var path = nsurl.equals(MemorySegment.NULL) ? MemorySegment.NULL : Objc.send(Objc.send(nsurl, "filePathURL"), "path");
            var text = Objc.text(path);
            if (!text.isEmpty()) {
                out.add(Path.of(text));
            }
        }
        return out;
    }

    /**
     * The clipboard's picture written to a new PNG file: PNG as it is, TIFF (what a screenshot or an image copied in
     * an app often is) converted by {@code sips}. Read through AppKit itself ({@code dataForType:}): JWM's clipboard
     * reads strings only.
     */
    private static Optional<Path> picture() throws IOException {
        var board = Objc.send(Objc.cls("NSPasteboard"), "generalPasteboard");
        var png = data(board, "public.png");
        var stamp = "Pasted " + STAMP.format(LocalDateTime.now());
        if (png.isPresent()) {
            Files.createDirectories(folder());
            return Optional.of(Files.write(folder().resolve(stamp + ".png"), png.get()));
        }
        var tiff = data(board, "public.tiff");
        if (tiff.isEmpty()) {
            return Optional.empty();
        }
        Files.createDirectories(folder());
        var from = Files.write(folder().resolve(stamp + ".tiff"), tiff.get());
        var to = folder().resolve(stamp + ".png");
        try {
            var p = new ProcessBuilder("sips", "-s", "format", "png", from.toString(), "--out", to.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (p.waitFor() == 0 && Files.isRegularFile(to)) {
                Files.deleteIfExists(from);
                return Optional.of(to);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return Optional.empty();
    }

    /** The bytes the pasteboard {@code board} holds as {@code type}, if any. */
    private static Optional<byte[]> data(MemorySegment board, String type) {
        var data = Objc.send(board, "dataForType:", Objc.string(type));
        if (data.equals(MemorySegment.NULL)) {
            return Optional.empty();
        }
        long length = Objc.sendForLong(data, "length");
        if (length <= 0) {
            return Optional.empty();
        }
        var bytes = Objc.send(data, "bytes").reinterpret(length);
        return Optional.of(bytes.toArray(java.lang.foreign.ValueLayout.JAVA_BYTE));
    }
}
