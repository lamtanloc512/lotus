package lotus.api;

import java.util.Locale;
import java.util.Objects;

/**
 * The desktop family a program runs on, where conventions differ: which modifier is the command key, how
 * shortcuts are labelled. Value type.
 */
public enum Platform {
    /** macOS: Command is the command key, Option moves by word. */
    MAC,
    /** Windows: Control is the command key. */
    WINDOWS,
    /** Linux and other Unix desktops: Control is the command key. */
    LINUX;

    private static final Platform CURRENT = of(System.getProperty("lotus.platform", System.getProperty("os.name", "")));

    /** The platform for an {@code os.name} value. Pure. */
    public static Platform of(String osName) {
        var os = Objects.requireNonNull(osName, "osName").toLowerCase(Locale.ROOT);
        if (os.startsWith("mac") || os.startsWith("darwin")) {
            return MAC;
        }
        return os.startsWith("windows") ? WINDOWS : LINUX;
    }

    /**
     * The platform this JVM runs on (fixed for the life of the process): the system property {@code lotus.platform}
     * ({@code mac}, {@code windows} or {@code linux}) when set, so tests can hold one platform's conventions on any
     * machine, else {@code os.name}.
     */
    public static Platform current() {
        return CURRENT;
    }

    /** The modifier shortcuts are written with: Command on macOS, Control elsewhere. {@code mod} in a keystroke. */
    public Modifier command() {
        return this == MAC ? Modifier.META : Modifier.CONTROL;
    }
}
