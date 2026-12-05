package lotus.render;

import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The paints the painter draws boxes' borders, shadows and icons with, kept per thread and set again for each
 * draw, and the blurs of shadows kept by their strength, so a frame of many bordered or shadowed boxes makes no
 * native object per box. A canvas copies a paint when it draws or records with it, so setting it again for the
 * next draw changes nothing drawn.
 *
 * <p>Resource holder, confined to its thread: each paint is handed out for one draw call at a time and is never
 * closed (it lives as long as its thread).
 */
final class Pens {

    /** How many shadow blurs one thread keeps. */
    static final int BLURS = 32;

    private static final ThreadLocal<Pens> MINE = ThreadLocal.withInitial(Pens::new);

    private final Paint stroke = new Paint();
    private final Paint icon = new Paint();
    private final Paint shadow = new Paint();
    private final Map<Float, MaskFilter> blurs = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Float, MaskFilter> eldest) {
            if (size() > BLURS) {
                eldest.getValue().close();
                return true;
            }
            return false;
        }
    };

    private Pens() {
    }

    /** This thread's paints. */
    static Pens mine() {
        return MINE.get();
    }

    /** An anti-aliased line {@code width} wide in {@code argb}. */
    Paint stroke(float width, int argb) {
        return stroke.reset().setAntiAlias(true).setMode(PaintMode.STROKE).setStrokeWidth(width).setColor(argb);
    }

    /** An icon's paint: round lines {@code width} wide, or a fill, in {@code argb}. */
    Paint icon(boolean filled, float width, int argb) {
        return icon.reset().setAntiAlias(true).setMode(filled ? PaintMode.FILL : PaintMode.STROKE).setStrokeWidth(width)
                .setStrokeCap(PaintStrokeCap.ROUND).setStrokeJoin(PaintStrokeJoin.ROUND).setColor(argb);
    }

    /** A fill in {@code argb}, blurred by a Gaussian of {@code sigma} when it is above 0. */
    Paint shadow(int argb, float sigma) {
        shadow.reset().setAntiAlias(true).setColor(argb);
        if (sigma > 0) {
            shadow.setMaskFilter(blurs.computeIfAbsent(sigma, s -> MaskFilter.makeBlur(FilterBlurMode.NORMAL, s)));
        }
        return shadow;
    }

    /** How many blurs this thread keeps. For tests. */
    int blurs() {
        return blurs.size();
    }
}
