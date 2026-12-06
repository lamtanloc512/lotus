package lotus.kit;

import lotus.api.Offstage;
import lotus.motion.Spring;

/**
 * The kit's motion, tuned in one place: how long things take to come and go, how far they travel, and how fast
 * the signs of work turn, breathe and sweep. Short and quiet: entrances of
 * about 120 to 180 ms, no bounce, offsets of a few pixels, and nothing that delays input (the runtime moves only
 * the drawing; a box answers the pointer at its place from its first frame).
 *
 * <p>A {@link Spring}'s duration is its perceived period: a smooth spring of 0.16 s is 95% of the way after about
 * 120 ms. Values only; the runtime animates them.
 */
public final class Motion {

    private Motion() {
    }

    /** Menus, popovers, hover cards and completion lists coming in: about 120 ms. */
    public static final Spring QUICK = new Spring(0.16, 0);

    /** Transcript items, dialogs and notifications coming in: about 160 ms. */
    public static final Spring ENTER = new Spring(0.22, 0);

    /** Anything leaving: quicker than it came, about 90 ms. */
    public static final Spring LEAVE = new Spring(0.12, 0);

    /** How far a new transcript item rises into its place, in logical pixels. */
    public static final float RISE = 6;

    /** How far a menu or popover drops into its place from its anchor's side, in logical pixels. */
    public static final float DROP = 4;

    /** How far a notification slides in from the right edge, in logical pixels. */
    public static final float SLIDE = 16;

    /** The size a menu, popover or dialog starts from, as a multiple of its own. */
    public static final float POP_SCALE = 0.97f;

    /** The size a button that takes another's place (send to stop) starts from. */
    public static final float SWAP_SCALE = 0.8f;

    /** Seconds per turn of a spinner. */
    public static final double SPIN = 0.9;

    /** Seconds per quarter turn of the {@link Spinners.Kind#ORBIT orbit}'s four dots. */
    public static final double ORBIT = 0.7;

    /** Seconds per twinkle of the {@link Spinners.Kind#SPARKLE sparkle}. */
    public static final double SPARKLE = 1.4;

    /** Seconds per wave across the {@link Spinners.Kind#WAVE wave}'s three dots. */
    public static final double WAVE = 1.1;

    /** Seconds per round of the {@link Spinners.Kind#EQUALIZER equalizer}'s bars. */
    public static final double EQUALIZER = 1.2;

    /** Seconds per month of the {@link Spinners.Kind#MOON moon}. */
    public static final double MOON = 2.4;

    /** Seconds per lap of the {@link Spinners.Kind#BRAILLE braille} dots. */
    public static final double BRAILLE = 0.8;

    /** Seconds per change of the {@link Spinners.Kind#BLOB blob}'s shape. */
    public static final double BLOB = 2.0;

    /** Seconds per breath of a pulsing mark. */
    public static final double PULSE = 1.6;

    /** The faintest a pulsing mark gets; it is strongest at 1. */
    public static final float PULSE_LOW = 0.35f;

    /** Seconds per sweep of a shimmer across a label. */
    public static final double SHIMMER = 1.8;

    /** How wide a shimmer's band of light is, in logical pixels. */
    public static final float SHIMMER_BAND = 56;

    /** A transcript item: fades in and rises {@link #RISE} pixels into place. */
    public static Offstage rise() {
        return Offstage.fade(ENTER).shifted(0, RISE);
    }

    /** A menu or popover: fades in, a touch smaller and {@link #DROP} pixels above its place. */
    public static Offstage pop() {
        return Offstage.fade(QUICK).shifted(0, -DROP).scaled(POP_SCALE);
    }

    /**
     * A menu or popover of {@code width} by {@code height} that grows from where it was opened: fades in a touch
     * smaller about the point ({@code originX}, {@code originY}) of its box, each from 0 (the left, the top) to 1,
     * which stays where it is while the rest of the box comes out of it. Short, without bounce.
     */
    public static Offstage popFrom(float originX, float originY, float width, float height) {
        float s = POP_SCALE;
        // scaling about the box's centre, then moving by what puts the origin back where it was
        return Offstage.fade(QUICK).scaled(s).shifted((1 - s) * (originX - 0.5f) * width,
                (1 - s) * (originY - 0.5f) * height);
    }

    /** A bar opening at the top of a pane (find, go to file): fades in, {@link #DROP} pixels above its place. */
    public static Offstage drop() {
        return Offstage.fade(QUICK).shifted(0, -DROP);
    }

    /** A dialog: fades in from a touch smaller. */
    public static Offstage dialog() {
        return Offstage.fade(ENTER).scaled(POP_SCALE);
    }

    /** A notification: fades in from {@link #SLIDE} pixels to the right. */
    public static Offstage slide() {
        return Offstage.fade(ENTER).shifted(SLIDE, 0);
    }

    /** A button taking another's place: grows in from {@link #SWAP_SCALE} as it fades in. */
    public static Offstage swap() {
        return Offstage.fade(QUICK).scaled(SWAP_SCALE);
    }

    /** Leaving: fades out on {@link #LEAVE}, staying where it is. */
    public static Offstage fadeOut() {
        return Offstage.fade(LEAVE);
    }

    /** Leaving like {@code away}, on {@link #LEAVE}: the way it came, quicker. */
    public static Offstage leave(Offstage away) {
        return new Offstage(away.opacity(), away.dx(), away.dy(), away.scale(), LEAVE);
    }
}
