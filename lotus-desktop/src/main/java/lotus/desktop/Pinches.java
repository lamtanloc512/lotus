package lotus.desktop;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Tells a pinch from the trackpad's touches, which JWM reports one finger at a time and no gesture of. With exactly
 * two fingers down, the gap between them is followed: once it has changed by more than {@link #START} since they
 * came down the fingers pinch, and each move after says by how much the gap grew. Two fingers that keep their gap
 * (a scroll) never pinch. A finger coming or going starts over.
 *
 * <p>Positions are kept in the trackpad's own units (a share of the pad times the pad's size), so a gap is a
 * distance whatever the pad's shape. Not thread-safe: the window's thread owns it.
 */
final class Pinches {

    /** How much the gap must change before two fingers pinch rather than scroll. */
    static final float START = 0.06f;

    private final Map<Integer, float[]> down = new HashMap<>();
    private final Map<Integer, float[]> pads = new HashMap<>();
    private float first = Float.NaN;
    private float last = Float.NaN;
    private boolean pinching;

    /** A finger came down at ({@code x}, {@code y}), shares of a pad {@code width} by {@code height}. */
    void start(int id, float x, float y, float width, float height) {
        pads.put(id, new float[] {width, height});
        down.put(id, new float[] {x * width, y * height});
        reset();
    }

    /** A finger left the pad, or the touch was cancelled. */
    void end(int id) {
        down.remove(id);
        pads.remove(id);
        reset();
    }

    /**
     * A finger moved to ({@code x}, {@code y}), shares of its pad: how much the pinch grew since the last move, when
     * it is one.
     */
    Optional<Float> move(int id, float x, float y) {
        var pad = pads.get(id);
        if (pad == null) {
            return Optional.empty();
        }
        down.put(id, new float[] {x * pad[0], y * pad[1]});
        if (down.size() != 2) {
            return Optional.empty();
        }
        var it = down.values().iterator();
        var a = it.next();
        var b = it.next();
        float gap = (float) Math.hypot(a[0] - b[0], a[1] - b[1]);
        if (!(gap > 0)) {
            return Optional.empty();
        }
        if (Float.isNaN(first)) {
            first = gap;
            last = gap;
            return Optional.empty();
        }
        if (!pinching) {
            if (Math.abs(gap / first - 1) <= START) {
                return Optional.empty();
            }
            pinching = true;
        }
        float factor = gap / last;
        last = gap;
        return factor == 1 ? Optional.empty() : Optional.of(factor);
    }

    private void reset() {
        first = Float.NaN;
        last = Float.NaN;
        pinching = false;
    }
}
