package lotus.render;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.FontVariation;
import io.github.humbleui.skija.FontMgr;
import io.github.humbleui.skija.FontSlant;
import io.github.humbleui.skija.FontStyle;
import io.github.humbleui.skija.paragraph.FontCollection;
import io.github.humbleui.skija.paragraph.Paragraph;
import io.github.humbleui.skija.paragraph.ParagraphBuilder;
import io.github.humbleui.skija.paragraph.ParagraphStyle;
import io.github.humbleui.skija.paragraph.RectHeightMode;
import io.github.humbleui.skija.paragraph.RectWidthMode;
import io.github.humbleui.skija.paragraph.TextStyle;
import io.github.humbleui.skija.paragraph.TypefaceFontProvider;
import io.github.humbleui.skija.Typeface;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import lotus.api.Highlighter;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.core.TextSpec;

/**
 * Measures and draws text with Skia's paragraph engine: shaping (HarfBuzz), font fallback, word wrapping,
 * line height, letter spacing, and an ellipsis when {@code maxLines} cuts the text. Layout and painting use
 * the same paragraphs, so text always breaks the way it was measured.
 *
 * <p>Narrower than its widest word, text breaks inside words. In that range Skia's line count is not
 * monotone in the width ("fa" in Inter 14 is one line at 5-7 px, two at 8-12 px), but measuring is still
 * consistent: laying out again at the returned width gives the same lines.
 *
 * <p>Resource (OOP): owns native fonts and a bounded cache of shaped paragraphs. Close it when done.
 * Measuring is pure (the same arguments give the same size), but the cache makes the object single-threaded.
 */
public final class SkiaText implements TextMeasurer, AutoCloseable {

    /** Families tried in order after the requested one. */
    private static final List<String> FALLBACKS = List.of("Inter", "Helvetica Neue", "Segoe UI", "DejaVu Sans",
            "Liberation Sans", "Arial");
    /** The most shaped paragraphs kept. */
    private static final int MAX_PARAGRAPHS = 512;
    /** Skia's paragraph engine wants a finite width; this is wider than any screen. */
    private static final float UNBOUNDED_LAYOUT = 1_000_000f;

    private final String[] families;
    private final FontCollection fonts;
    private final TypefaceFontProvider provider = new TypefaceFontProvider();
    private final List<Typeface> owned = new ArrayList<>();
    private final LinkedHashMap<Key, Paragraph> cache = new LinkedHashMap<>(64, 0.75f, true);
    private final java.util.HashMap<TextSpec, Float> leading = new java.util.HashMap<>();
    private boolean closed;

    private record Key(String text, TextSpec spec, int argb, List<Highlighter.Token> runs) {
    }

    private SkiaText(String family, List<FontFace> faces) {
        Objects.requireNonNull(family, "family");
        families = java.util.stream.Stream.concat(resolve(stack(family)).stream(), FALLBACKS.stream())
                .distinct().toArray(String[]::new);
        for (var face : faces) {
            register(face);
        }
        fonts = new FontCollection().setAssetFontManager(provider).setDefaultFontManager(FontMgr.getDefault());
    }

    /**
     * Text in {@code family} with {@code faces} available besides the system's fonts; a text whose style names
     * another family is drawn in that one.
     *
     * @throws IllegalArgumentException if a face's data is not a font Skia can read
     */
    public static SkiaText withFonts(String family, List<FontFace> faces) {
        return new SkiaText(family, List.copyOf(faces));
    }

    /** Registers a face; a variable font as one instance per hundred of weight its {@code wght} axis covers. */
    private void register(FontFace face) {
        var base = FontMgr.getDefault().makeFromData(Data.makeFromBytes(face.data()));
        if (base == null) {
            throw new IllegalArgumentException("not a font Skia can read: a face of " + face.family());
        }
        owned.add(base);
        var axes = base.getVariationAxes();
        var wght = axes == null ? null : java.util.Arrays.stream(axes)
                .filter(a -> a.getTag().equals("wght")).findFirst().orElse(null);
        if (wght == null) {
            provider.registerTypeface(base, face.family());
            return;
        }
        for (int w = 100; w <= 900; w += 100) {
            float value = Math.max(wght.getMinValue(), Math.min(wght.getMaxValue(), w));
            if (value != w) {
                continue; // outside the axis: leave that weight to the nearest instance
            }
            var instance = base.makeClone(new FontVariation("wght", value));
            owned.add(instance);
            provider.registerTypeface(instance, face.family());
        }
    }

    /** Text in {@code family}, falling back to Inter, DejaVu Sans, Liberation Sans or Arial. */
    public static SkiaText of(String family) {
        return new SkiaText(family, List.of());
    }

    /** Text in Inter, with the usual fallbacks. */
    public static SkiaText inter() {
        return new SkiaText("Inter", List.of());
    }

    @Override
    public Size measure(String text, TextSpec spec, float maxWidth) {
        var p = paragraph(text, spec, 0xFF000000);
        p.layout(Float.isFinite(maxWidth) ? maxWidth : UNBOUNDED_LAYOUT);
        // an empty paragraph reports -Float.MAX_VALUE as its longest line
        float longest = Math.max(0, p.getLongestLine());
        // whole pixels, never past the limit: Skia breaks words that do not fit, so laying out again at the
        // returned width always breaks the same lines
        float width = Math.min((float) Math.ceil(longest), maxWidth);
        return new Size(width, Math.max(0, p.getHeight()));
    }

    /** The paragraph's min intrinsic width (its longest unbreakable run), or 0 when {@code maxLines} cuts it. */
    @Override
    public float minWidth(String text, TextSpec spec) {
        if (spec.maxLines() > 0 || text.isEmpty()) {
            return 0;
        }
        var p = paragraph(text, spec, 0xFF000000);
        p.layout(UNBOUNDED_LAYOUT);
        return (float) Math.ceil(Math.max(0, p.getMinIntrinsicWidth()));
    }

    /** The caret position from Skia's shaped glyphs: exact with kerning, ligatures and fallback fonts. */
    @Override
    public float caretX(String text, TextSpec spec, int index) {
        java.util.Objects.checkIndex(index, text.length() + 1);
        if (index == 0 || text.isEmpty()) {
            return 0;
        }
        var p = paragraph(text, spec.singleLine(), 0xFF000000);
        p.layout(UNBOUNDED_LAYOUT);
        float right = 0;
        for (var box : p.getRectsForRange(0, index, RectHeightMode.TIGHT, RectWidthMode.TIGHT)) {
            right = Math.max(right, box.getRect().getRight());
        }
        return right;
    }

    /** Draws {@code text} wrapped to {@code width}, its top-left corner at ({@code x}, {@code y}). */
    void draw(Canvas canvas, String text, TextSpec spec, int argb, float x, float y, float width) {
        if (text.isEmpty()) {
            return;
        }
        var p = paragraph(text, spec, argb);
        p.layout(width);
        p.paint(canvas, x, y + halfLeading(spec));
    }

    /**
     * How far to move lines down so the space around the text is split evenly above and below it, as CSS
     * does ("half-leading"). Skia, like Flutter, stretches the font's ascent and descent in proportion
     * instead, and rounds the line box to whole pixels, which sets labels up to a pixel low in their
     * buttons. With half-leading inside the box Skia really uses, the middle of the capitals of common UI
     * fonts sits on the middle of the line. The same for every line, so heights do not change.
     */
    float halfLeading(TextSpec spec) {
        return leading.computeIfAbsent(spec, s -> {
            // the font's own ascent and descent, unstretched
            var natural = paragraph("Hx", new TextSpec(s.fontSize(), s.weight(), 0, s.letterSpacing(), 1, s.family()),
                    0xFF000000);
            natural.layout(UNBOUNDED_LAYOUT);
            var metrics = natural.getLineMetrics()[0];
            double a = metrics.getAscent();
            double d = metrics.getDescent();
            // the line box and baseline Skia actually uses (it rounds line heights to whole pixels)
            var actual = paragraph("Hx", new TextSpec(s.fontSize(), s.weight(), s.lineHeight(), s.letterSpacing(), 1,
                    s.family()), 0xFF000000);
            actual.layout(UNBOUNDED_LAYOUT);
            double box = actual.getLineMetrics()[0].getHeight();
            double baseline = actual.getAlphabeticBaseline();
            if (a + d <= 0 || box <= 0) {
                return 0f;
            }
            return (float) ((box - (a + d)) / 2 + a - baseline);
        });
    }

    /** The family text with {@code spec} is drawn in, after fallbacks (for characters the family has). */
    public String familyFor(TextSpec spec) {
        var style = new FontStyle(spec.weight().value(), 5, FontSlant.UPRIGHT);
        for (var family : familiesFor(spec)) {
            var bundled = provider.matchFamilyStyle(family, style);
            if (bundled != null) {
                return family;
            }
        }
        try (var face = FontMgr.getDefault().matchFamiliesStyle(familiesFor(spec), style)) {
            if (face == null) {
                throw new IllegalStateException("no font found among " + List.of(familiesFor(spec)));
            }
            return face.getFamilyName();
        }
    }

    private String[] familiesFor(TextSpec spec) {
        if (spec.family().isEmpty()) {
            return families;
        }
        return java.util.stream.Stream.concat(resolve(stack(spec.family())).stream(), java.util.Arrays.stream(families))
                .distinct().toArray(String[]::new);
    }

    /** Generic family names the system resolves (fontconfig on Linux): {@link #resolve} turns them into faces. */
    private static final java.util.Set<String> GENERIC = java.util.Set.of("monospace", "sans-serif", "serif",
            "system-ui", "ui-monospace", "ui-sans-serif", "ui-serif");

    private final java.util.Map<String, String> concrete = new java.util.HashMap<>();

    /**
     * {@code families} with generic names replaced by the face the system picks for them, as {@code fc-match}
     * would. Skia's paragraph shaper does not follow those aliases reliably: on Linux it took
     * {@code monospace} to a Japanese face with half-width Latin letters.
     */
    private List<String> resolve(List<String> families) {
        var out = new ArrayList<String>(families.size());
        for (var f : families) {
            if (GENERIC.contains(f)) {
                var face = concrete.computeIfAbsent(f, g -> {
                    try (var tf = FontMgr.getDefault().matchFamilyStyle(g, FontStyle.NORMAL)) {
                        return tf == null ? g : tf.getFamilyName();
                    }
                });
                out.add(face);
            } else {
                out.add(f);
            }
        }
        return out;
    }

    /**
     * A family name or a stack of them, as in CSS {@code font-family}: {@code "Cascadia Mono, Consolas"} is
     * tried in order, before the general fallbacks, so a code font falls back to another monospaced font
     * rather than to a proportional one.
     */
    static List<String> stack(String families) {
        return java.util.Arrays.stream(families.split(",")).map(String::strip).filter(f -> !f.isEmpty()).toList();
    }

    private Paragraph paragraph(String text, TextSpec spec, int argb) {
        return paragraph(text, spec, argb, List.of());
    }

    /**
     * Draws one line of {@code text} with syntax colours: each run's colour and weight over {@code argb}
     * and {@code spec}; text outside the runs keeps them. Runs are sorted, not overlapping, in UTF-16 indices.
     */
    void drawRuns(Canvas canvas, String text, TextSpec spec, int argb, List<Highlighter.Token> runs, float x, float y) {
        if (text.isEmpty()) {
            return;
        }
        var p = paragraph(text, spec, argb, runs);
        p.layout(UNBOUNDED_LAYOUT);
        p.paint(canvas, x, y + halfLeading(spec));
    }

    private TextStyle style(TextSpec spec, int argb, lotus.api.FontWeight weight) {
        var style = new TextStyle()
                .setFontFamilies(familiesFor(spec))
                .setFontSize(spec.fontSize())
                .setFontStyle(new FontStyle(weight.value(), 5, FontSlant.UPRIGHT))
                .setColor(argb)
                .setLetterSpacing(spec.letterSpacing());
        if (spec.lineHeight() > 0) {
            style.setHeight(spec.lineHeight());
        }
        return style;
    }

    private Paragraph paragraph(String text, TextSpec spec, int argb, List<Highlighter.Token> runs) {
        if (closed) {
            throw new IllegalStateException("SkiaText is closed");
        }
        var key = new Key(text, spec, argb, runs);
        var cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        var style = new TextStyle()
                .setFontFamilies(familiesFor(spec))
                .setFontSize(spec.fontSize())
                .setFontStyle(new FontStyle(spec.weight().value(), 5, FontSlant.UPRIGHT))
                .setColor(argb)
                .setLetterSpacing(spec.letterSpacing());
        if (spec.lineHeight() > 0) {
            style.setHeight(spec.lineHeight());
        }
        try (style; var paragraphStyle = new ParagraphStyle()) {
            paragraphStyle.setTextStyle(style);
            if (spec.maxLines() > 0) {
                paragraphStyle.setMaxLinesCount(spec.maxLines());
                paragraphStyle.setEllipsis("…");
            }
            try (var builder = new ParagraphBuilder(paragraphStyle, fonts)) {
                builder.pushStyle(style);
                int at = 0;
                for (var run : runs) {
                    int from = Math.clamp(run.start(), at, text.length());
                    int to = Math.clamp(run.end(), from, text.length());
                    if (from > at) {
                        builder.addText(text.substring(at, from));
                    }
                    if (to > from) {
                        var w = run.style().fontWeight().orElse(spec.weight());
                        try (var own = style(spec, run.style().color().map(lotus.api.Color::argb).orElse(argb), w)) {
                            builder.pushStyle(own).addText(text.substring(from, to)).popStyle();
                        }
                    }
                    at = to;
                }
                if (at < text.length()) {
                    builder.addText(text.substring(at));
                }
                var p = builder.build();
                cache.put(key, p);
                if (cache.size() > MAX_PARAGRAPHS) {
                    var eldest = cache.entrySet().iterator().next();
                    eldest.getValue().close();
                    cache.remove(eldest.getKey());
                }
                return p;
            }
        }
    }

    /** Closes every cached paragraph and the font collection. Safe to call more than once. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        cache.values().forEach(Paragraph::close);
        cache.clear();
        fonts.close();
        provider.close();
        owned.forEach(Typeface::close);
        owned.clear();
    }
}
