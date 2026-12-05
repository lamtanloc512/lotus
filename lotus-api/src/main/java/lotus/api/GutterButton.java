package lotus.api;

import java.util.Objects;
import java.util.Optional;

/**
 * A small button in an editor's line-number gutter on one line, as editors put a run button beside a program's entry
 * point or a test: its icon, in its colour or the numbers', drawn where the line's number is, so the text never moves
 * when buttons come and go. A press on it sends {@code onPress}; the pointer over it is the pointing hand. Lines count
 * from 0; a button past the last line, on a line a fold hides, or in an editor without line numbers is not drawn.
 * Value type.
 *
 * @param line    the line it stands on, from 0
 * @param icon    what it shows
 * @param color   its icon's colour; the line numbers' colour when empty
 * @param onPress what a press on it sends
 * @param <M>     the message type
 */
public record GutterButton<M>(int line, Icon icon, Optional<Color> color, M onPress) {
    public GutterButton {
        Objects.requireNonNull(icon, "icon");
        Objects.requireNonNull(color, "color");
        Objects.requireNonNull(onPress, "onPress");
        if (line < 0) {
            throw new IllegalArgumentException("line " + line);
        }
    }
}
