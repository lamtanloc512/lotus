package lotus.pad;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * The log file of a packaged run on Windows, where no launcher script redirects the app's output: at startup the
 * app rotates the file and appends standard output and error to it. macOS and Linux launchers do the same in shell
 * ({@code build-app.sh}, {@code AppRun}).
 *
 * <p>Only the packaged launcher is redirected: jpackage sets {@code jpackage.app-path}, a development run, a test
 * or a terminal run does not have it. Called once, at the start of {@code main}, on the main thread.
 */
final class LogFile {

    /** Over this size the log is kept as {@code .1} when the app starts. */
    static final long LIMIT = 5L << 20;

    private LogFile() {
    }

    /** Whether this process is a packaged Windows launcher whose output goes nowhere. */
    static boolean packagedOnWindows(lotus.api.Platform platform, String appPath) {
        return platform == lotus.api.Platform.WINDOWS && appPath != null && !appPath.isBlank();
    }

    /** Sends standard output and error to {@link Diagnostics#log()} when {@link #packagedOnWindows} says so; never throws. */
    static void attachIfPackaged() {
        if (!packagedOnWindows(lotus.api.Platform.current(), System.getProperty("jpackage.app-path"))) {
            return;
        }
        try {
            var file = Diagnostics.log();
            Files.createDirectories(file.getParent());
            rotate(file, LIMIT);
            var out = new PrintStream(new FileOutputStream(file.toFile(), true), true, java.nio.charset.StandardCharsets.UTF_8);
            System.setOut(out);
            System.setErr(out);
        } catch (IOException | RuntimeException e) {
            return;
        }
    }

    /**
     * If {@code file} is larger than {@code limit} bytes, keeps it as {@code file.1} and the old {@code .1} as
     * {@code .2}, dropping the old {@code .2}; the log then starts empty. Otherwise changes nothing.
     */
    static void rotate(Path file, long limit) throws IOException {
        if (!Files.isRegularFile(file) || Files.size(file) <= limit) {
            return;
        }
        var one = file.resolveSibling(file.getFileName() + ".1");
        var two = file.resolveSibling(file.getFileName() + ".2");
        if (Files.exists(one)) {
            Files.move(one, two, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(file, one, StandardCopyOption.REPLACE_EXISTING);
    }
}
