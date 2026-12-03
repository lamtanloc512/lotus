package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import lotus.api.Platform;

/**
 * Whether the desktop asks for a dark look, read once at launch from the platform's own setting, so a packaged
 * Lotuspad opens in the system's appearance without a launcher script that passes {@code --dark}. The readers of what
 * each setting prints are pure; {@link #dark(Platform)} runs the one command that prints it and is light whenever
 * that command is missing, fails or is slow.
 */
final class Appearance {

    private Appearance() {
    }

    /** The command that prints the platform's appearance setting. */
    static List<String> command(Platform platform) {
        return switch (platform) {
            case MAC -> List.of("defaults", "read", "-g", "AppleInterfaceStyle");
            case WINDOWS -> List.of("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                    "/v", "AppsUseLightTheme");
            case LINUX -> List.of("gsettings", "get", "org.gnome.desktop.interface", "color-scheme");
        };
    }

    /** Whether {@code output}, what {@link #command(Platform)} printed, asks for dark. Pure; never throws. */
    static boolean dark(Platform platform, String output) {
        var text = output.strip().toLowerCase(Locale.ROOT);
        return switch (platform) {
            // "Dark" when the Mac is dark; the key is missing (an error, no output) when it is light
            case MAC -> text.equals("dark");
            // "AppsUseLightTheme    REG_DWORD    0x0" when apps are dark
            case WINDOWS -> text.contains("appsuselighttheme") && text.matches("(?s).*\\breg_dword\\s+0x0+\\s*$");
            // 'prefer-dark' on GNOME 42 and later, and on desktops that follow its setting
            case LINUX -> text.equals("'prefer-dark'");
        };
    }

    /** Whether the desktop this runs on asks for dark: false when its setting cannot be read within a second. */
    static boolean dark(Platform platform) {
        try {
            var process = new ProcessBuilder(command(platform))
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            process.getOutputStream().close();
            if (!process.waitFor(1, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            var out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return process.exitValue() == 0 && dark(platform, out);
        } catch (IOException | RuntimeException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
