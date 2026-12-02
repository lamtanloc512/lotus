package lotus.render;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Font;
import io.github.humbleui.skija.FontEdging;
import io.github.humbleui.skija.FontHinting;
import io.github.humbleui.skija.FontMgr;
import io.github.humbleui.skija.FontSlant;
import io.github.humbleui.skija.FontStyle;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.TextLine;
import io.github.humbleui.skija.Typeface;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.api.FontWeight;
import lotus.core.Size;
import lotus.core.TextMeasurer;

/**
 * Measures and draws text with Skia, shaped by HarfBuzz through {@link TextLine}. Layout and painting use
 * the same fonts, so text always fits the box layout gave it.
 *
 * <p>A line is as tall as the font's ascent plus descent; text is drawn from the top of its box.
 *
 * <p>Resource (OOP): owns native typefaces and fonts. Close it when done. Measuring is pure (the same
 * arguments give the same size) but the object caches fonts, so use it from one thread.
 */
public final class SkiaText implements TextMeasurer, AutoCloseable {

    /** Families tried in order when the requested one is missing. */
    private static final List<String> FALLBACKS = List.of("Inter", "DejaVu Sans", "Liberation Sans", "Arial");
    /** The most fonts (family, weight, size) kept open. */
    private static final int MAX_FONTS = 64;

    private final String family;
    private final Map<FontWeight, Typeface> typefaces = new EnumMap<>(FontWeight.class);
    private final LinkedHashMap<FontKey, Font> fonts = new LinkedHashMap<>(16, 0.75f, true);
    private boolean closed;

    private record FontKey(FontWeight weight, float size) {
    }

    private SkiaText(String family) {
        this.family = Objects.requireNonNull(family, "family");
    }

    /** Text in {@code family}, falling back to Inter, DejaVu Sans, Liberation Sans or Arial. */
    public static SkiaText of(String family) {
        return new SkiaText(family);
    }

    /** Text in Inter, with the usual fallbacks. */
    public static SkiaText inter() {
        return new SkiaText("Inter");
    }

    @Override
    public Size measure(String text, float fontSize, FontWeight weight) {
        var font = font(weight, fontSize);
        var metrics = font.getMetrics();
        float height = metrics.getDescent() - metrics.getAscent();
        if (text.isEmpty()) {
            return new Size(0, height);
        }
        try (var line = TextLine.make(text, font)) {
            return new Size(line.getWidth(), height);
        }
    }

    /** Draws {@code text} with its top-left corner at ({@code x}, {@code top}). */
    void draw(Canvas canvas, String text, float x, float top, float fontSize, FontWeight weight, int argb) {
        if (text.isEmpty()) {
            return;
        }
        var font = font(weight, fontSize);
        try (var line = TextLine.make(text, font); var paint = new Paint().setColor(argb).setAntiAlias(true)) {
            canvas.drawTextLine(line, x, top - font.getMetrics().getAscent(), paint);
        }
    }

    /** The family actually used for {@code weight}, after fallbacks. */
    public String familyFor(FontWeight weight) {
        return typeface(weight).getFamilyName();
    }

    private Font font(FontWeight weight, float size) {
        if (closed) {
            throw new IllegalStateException("SkiaText is closed");
        }
        var key = new FontKey(weight, size);
        var font = fonts.get(key);
        if (font == null) {
            font = new Font(typeface(weight), size);
            font.setEdging(FontEdging.SUBPIXEL_ANTI_ALIAS);
            font.setHinting(FontHinting.SLIGHT);
            font.setSubpixel(true);
            fonts.put(key, font);
            if (fonts.size() > MAX_FONTS) {
                var eldest = fonts.entrySet().iterator().next();
                eldest.getValue().close();
                fonts.remove(eldest.getKey());
            }
        }
        return font;
    }

    private Typeface typeface(FontWeight weight) {
        return typefaces.computeIfAbsent(weight, w -> {
            var style = new FontStyle(w.value(), 5, FontSlant.UPRIGHT);
            var names = new String[FALLBACKS.size() + 1];
            names[0] = family;
            for (int i = 0; i < FALLBACKS.size(); i++) {
                names[i + 1] = FALLBACKS.get(i);
            }
            var face = FontMgr.getDefault().matchFamiliesStyle(names, style);
            if (face == null) {
                throw new IllegalStateException("no font found for " + family + " or " + FALLBACKS + " at weight "
                        + w.value() + "; install one of them");
            }
            return face;
        });
    }

    /** Closes every font and typeface. Safe to call more than once. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        fonts.values().forEach(Font::close);
        fonts.clear();
        typefaces.values().forEach(Typeface::close);
        typefaces.clear();
    }
}
