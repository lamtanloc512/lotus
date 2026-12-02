package lotus.desktop;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The GPU API Skia draws the window with. Each operating system has a native one; OpenGL is the fallback
 * everywhere, and {@link #RASTER} draws on the CPU.
 */
public enum Backend {
    /** Apple's Metal: macOS. */
    METAL,
    /** Direct3D 12: Windows. */
    DIRECT3D,
    /** OpenGL: Linux, and anywhere else. */
    OPENGL,
    /** The CPU: no GPU needed, slowest. */
    RASTER;

    /** The system property that overrides the choice: {@code metal}, {@code direct3d}, {@code opengl} or {@code raster}. */
    public static final String PROPERTY = "lotus.backend";

    /**
     * The backend for the operating system named {@code osName} (as in the {@code os.name} property), unless
     * {@code override} names one. Pure.
     *
     * @throws IllegalArgumentException if {@code override} names no backend
     */
    public static Backend choose(String osName, Optional<String> override) {
        Objects.requireNonNull(osName, "osName");
        Objects.requireNonNull(override, "override");
        if (override.isPresent() && !override.get().isBlank()) {
            var name = override.get().strip().toUpperCase(Locale.ROOT);
            for (var b : values()) {
                if (b.name().equals(name)) {
                    return b;
                }
            }
            throw new IllegalArgumentException(PROPERTY + " must be metal, direct3d, opengl or raster, got \""
                    + override.get() + "\"");
        }
        var os = osName.toLowerCase(Locale.ROOT);
        if (os.startsWith("mac")) {
            return METAL;
        }
        if (os.startsWith("windows")) {
            return DIRECT3D;
        }
        return OPENGL;
    }

    /** The backend for this machine and its {@value #PROPERTY} property. */
    public static Backend current() {
        return choose(System.getProperty("os.name", ""), Optional.ofNullable(System.getProperty(PROPERTY)));
    }
}
