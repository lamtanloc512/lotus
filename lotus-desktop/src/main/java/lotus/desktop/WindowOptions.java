package lotus.desktop;

import java.util.Objects;
import lotus.api.Color;
import lotus.core.Size;

/**
 * How a window opens.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param title      the title bar text
 * @param size       the content size in logical pixels; the screen's scale turns it into device pixels
 * @param background the colour behind everything; also painted while the window resizes
 * @param text       the colour of text whose style sets none
 * @param accent     the focus ring and text selection colour (a theme's {@code ring} token)
 */
public record WindowOptions(String title, Size size, Color background, Color text, Color accent) {

    /**
     * @throws IllegalArgumentException if {@code size} is empty
     */
    public WindowOptions {
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(background, "background");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(accent, "accent");
        if (size.width() < 1 || size.height() < 1) {
            throw new IllegalArgumentException("a window needs at least 1x1 logical pixels, got " + size);
        }
    }

    /** A window titled {@code title} of {@code size}, dark text on white. */
    public static WindowOptions of(String title, Size size) {
        return new WindowOptions(title, size, Color.WHITE, Color.hex(0x111318), Color.hex(0x71717A));
    }

    /** These options with {@code background}, default text colour {@code text} and focus colour {@code accent}. */
    public WindowOptions colors(Color background, Color text, Color accent) {
        return new WindowOptions(title, size, background, text, accent);
    }
}
