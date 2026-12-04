package lotus.render;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.Font;
import io.github.humbleui.skija.FontEdging;
import io.github.humbleui.skija.FontHinting;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.TextBlob;
import io.github.humbleui.skija.shaper.RunHandler;
import io.github.humbleui.skija.shaper.RunInfo;
import io.github.humbleui.skija.shaper.Shaper;
import io.github.humbleui.skija.shaper.ShapingOptions;
import io.github.humbleui.types.Point;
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
import java.util.Optional;
import lotus.api.Highlighter;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.core.TextSpec;

/**
 * Measures and draws text with Skia's paragraph engine: shaping (HarfBuzz), font fallback, word wrapping,
 * line height, letter spacing, and an ellipsis when {@code maxLines} cuts the text. Layout and painting use
 * the same paragraphs, so text always breaks the way it was measured.
 *
 * <p>Glyphs are drawn without hinting, at sub-pixel positions, as macOS draws them: outlines keep their
 * designed shapes instead of being snapped to the pixel grid. Skia's paragraph engine always hints
 * (its {@code disableHinting} changes nothing), so each line it broke is shaped again with an unhinted font
 * and drawn as glyph runs; with the paragraph's own hinting this draws exactly the paragraph's pixels
 * ({@code SkiaTextTest}), so only the hinting differs.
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
    /** The most shaped paragraphs kept, and of glyph runs to draw. */
    private static final int MAX_PARAGRAPHS = 512;
    /**
     * The most characters the kept paragraphs may hold between them, and the kept glyph runs: a paragraph's native
     * memory grows with its text, and one tool output shown whole is hundreds of thousands of characters.
     */
    private static final long MAX_PARAGRAPH_CHARS = 4_000_000;
    /** The most measured sizes kept: layout measures every text of the tree each frame, so it needs them all. */
    private static final int MAX_SIZES = 65_536;
    /** The most characters of text the kept sizes may hold between them. */
    private static final long MAX_SIZE_CHARS = 8_000_000;
    /** Skia's paragraph engine wants a finite width; this is wider than any screen. */
    private static final float UNBOUNDED_LAYOUT = 1_000_000f;

    private final String[] families;
    private final FontCollection fonts;
    private final TypefaceFontProvider provider = new TypefaceFontProvider();
    private final List<Typeface> owned = new ArrayList<>();
    private final LinkedHashMap<Key, Paragraph> cache = new LinkedHashMap<>(64, 0.75f, true);
    private final java.util.HashMap<TextSpec, Float> leading = new java.util.HashMap<>();
    private final Sizes sizes = new Sizes();
    private int shaped;
    private int inked;
    private long shapes;
    private long paragraphChars;
    private long inkChars;
    private final LinkedHashMap<InkKey, List<Ink>> inks = new LinkedHashMap<>(64, 0.75f, true);
    private final java.util.HashMap<Face, Typeface> typefaces = new java.util.HashMap<>();
    private final Shaper shaper = Shaper.make(FontMgr.getDefault());
    private final FontHinting hinting;
    private boolean closed;

    private record Key(String text, TextSpec spec, int argb, List<Highlighter.Token> runs) {
    }

    /** Laid out lines of {@code key} at {@code width}, shaped into glyph runs. */
    private record InkKey(Key key, float width) {
    }

    /** One run of glyphs in one font and colour, placed relative to the paragraph's top-left corner. */
    private record Ink(TextBlob blob, int argb) {
    }

    private record Face(List<String> families, int weight, boolean italic) {
    }

    /** A stretch of text in one colour and weight. */
    private record Segment(int from, int to, int argb, lotus.api.FontWeight weight, boolean italic) {
    }

    private SkiaText(String family, List<FontFace> faces) {
        this(family, faces, DRAWN);
    }

    /**
     * The hinting of drawn glyphs. On macOS Core Text rasterises them, and asks for no hinting by turning its font
     * smoothing off, which leaves strokes a third lighter and soft beside native text; with slight hinting it
     * smooths them as every Mac app does, and the glyphs keep their places and advances (sub-pixel positions do
     * not change). Elsewhere the outlines are left as drawn.
     */
    static final FontHinting DRAWN = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("mac")
            ? FontHinting.SLIGHT : FontHinting.NONE;

    /** With {@code hinting} for drawn glyphs: tests compare {@link FontHinting#SLIGHT} with the paragraph. */
    SkiaText(String family, List<FontFace> faces, FontHinting hinting) {
        Objects.requireNonNull(family, "family");
        this.hinting = Objects.requireNonNull(hinting, "hinting");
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

    /**
     * The font families installed on this machine, sorted without regard to case, without the system's hidden ones
     * (names starting with a dot). Asks the system each time; call it off the UI thread.
     */
    public static List<String> families() {
        var mgr = FontMgr.getDefault();
        var out = new java.util.TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < mgr.getFamiliesCount(); i++) {
            var name = mgr.getFamilyName(i);
            if (name != null && !name.isBlank() && !name.startsWith(".")) {
                out.add(name);
            }
        }
        return List.copyOf(out);
    }

    /** Text in Inter, with the usual fallbacks. */
    public static SkiaText inter() {
        return new SkiaText("Inter", List.of());
    }

    @Override
    public Size measure(String text, TextSpec spec, float maxWidth) {
        var key = new SizeKey(text, spec, maxWidth);
        var known = sizes.get(key);
        if (known != null) {
            return known;
        }
        if (Float.isFinite(maxWidth)) {
            // as wide as its lines or wider, a text breaks as it does with no limit: laid out again at the width it
            // returns, it breaks the same lines (see measureParagraph)
            var natural = sizes.get(new SizeKey(text, spec, Float.POSITIVE_INFINITY));
            if (natural != null && natural.width() <= maxWidth) {
                sizes.put(key, natural);
                return natural;
            }
        }
        var size = measureParagraph(text, spec, maxWidth);
        sizes.put(key, size);
        return size;
    }

    private Size measureParagraph(String text, TextSpec spec, float maxWidth) {
        var p = paragraph(text, spec, 0xFF000000);
        p.layout(Float.isFinite(maxWidth) ? maxWidth : UNBOUNDED_LAYOUT);
        // an empty paragraph reports -Float.MAX_VALUE as its longest line
        float longest = Math.max(0, p.getLongestLine());
        if (text.endsWith(" ") && p.getLineNumber() == 1) {
            // Skia leaves a line's trailing spaces out of its width; on a line of its own a text keeps them, as the
            // monospace measurer does, so a row of words that carry their spaces keeps the spaces between them
            for (var box : p.getRectsForRange(0, text.length(), RectHeightMode.TIGHT, RectWidthMode.TIGHT)) {
                longest = Math.max(longest, box.getRect().getRight());
            }
        }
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
        var key = new SizeKey(text, spec, MIN_CONTENT);
        var known = sizes.get(key);
        if (known != null) {
            return known.width();
        }
        var p = paragraph(text, spec, 0xFF000000);
        p.layout(UNBOUNDED_LAYOUT);
        float min = (float) Math.ceil(Math.max(0, p.getMinIntrinsicWidth()));
        sizes.put(key, new Size(min, 0));
        return min;
    }

    /** Paragraphs shaped so far: a measure of the work the caches save. For tests. */
    int shaped() {
        return shaped;
    }

    /**
     * What this object has shaped since it was made: a frame that shapes nothing new leaves it unchanged.
     *
     * @param paragraphs paragraphs built (each shapes its whole text)
     * @param inks       paragraphs broken into glyph runs to draw
     * @param shapes     calls to the shaper (one per run of one colour on one line, or per width asked of one)
     */
    public record Work(long paragraphs, long inks, long shapes) {

        /** The work done since {@code before}. */
        public Work since(Work before) {
            return new Work(paragraphs - before.paragraphs, inks - before.inks, shapes - before.shapes);
        }
    }

    /** The work done so far. */
    public Work work() {
        return new Work(shaped, inked, shapes);
    }

    /** What the caches hold: paragraphs and their characters, glyph runs and theirs, sizes. For tests. */
    long[] held() {
        return new long[] {cache.size(), paragraphChars, inks.size(), inkChars, sizes.map.size()};
    }

    /** Paragraphs shaped into glyph runs to draw so far. For tests. */
    int inked() {
        return inked;
    }

    /** The width a {@link SizeKey} names for a text's min-content width rather than its size within a width. */
    private static final float MIN_CONTENT = -1;

    /** A size measured, or with {@link #MIN_CONTENT} a min-content width. */
    private record SizeKey(String text, TextSpec spec, float maxWidth) {
    }

    /**
     * Measured sizes, least recently used first, bounded in entries and in the characters their keys hold. Unlike
     * paragraphs they are small, so there is room for every text of a long transcript.
     */
    private static final class Sizes {
        private final LinkedHashMap<SizeKey, Size> map = new LinkedHashMap<>(256, 0.75f, true);
        private long chars;

        Size get(SizeKey key) {
            return map.get(key);
        }

        void put(SizeKey key, Size size) {
            if (map.put(key, size) == null) {
                chars += key.text().length();
            }
            var it = map.entrySet().iterator();
            while (map.size() > MAX_SIZES || chars > MAX_SIZE_CHARS) {
                chars -= it.next().getKey().text().length();
                it.remove();
            }
        }

        void clear() {
            map.clear();
            chars = 0;
        }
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

    /**
     * The lines the paragraph breaks, laid out as {@link #draw} lays it out (half a pixel wider than the box): their
     * starts from Skia's line metrics. Asked only for text being selected, so it is not cached beyond the paragraph.
     */
    @Override
    public List<Integer> lineStarts(String text, TextSpec spec, float maxWidth) {
        if (text.isEmpty()) {
            return List.of(0);
        }
        var p = paragraph(text, spec, 0xFF000000);
        p.layout(Float.isFinite(maxWidth) ? maxWidth + WIDTH_SLACK : UNBOUNDED_LAYOUT);
        var lines = p.getLineMetrics();
        var starts = new ArrayList<Integer>(Math.max(1, lines.length));
        starts.add(0);
        for (var line : lines) {
            int start = Math.min((int) line.getStartIndex(), text.length());
            if (start > starts.getLast()) {
                starts.add(start);
            }
        }
        return List.copyOf(starts);
    }

    /** Draws {@code text} wrapped to {@code width}, its top-left corner at ({@code x}, {@code y}). */
    void draw(Canvas canvas, String text, TextSpec spec, int argb, float x, float y, float width) {
        if (text.isEmpty() || outside(canvas, text, spec, x, y, width + WIDTH_SLACK)) {
            return;
        }
        // a box is exactly as wide as its text measured, in whole pixels; laid out a hair narrower (the float
        // error of its place in the row) the last word would wrap or end in "…", so allow half a pixel
        paint(canvas, new Key(text, spec, argb, List.of()), width + WIDTH_SLACK, x, y + halfLeading(spec));
    }

    /**
     * Whether none of {@code text}, laid out in {@code width} from ({@code x}, {@code y}), can show through the
     * canvas's clip: its lines, with a font size of room around them for the half-leading and for glyphs that reach
     * past the line box, lie outside it. A long transcript draws only the texts on screen, and shapes only those.
     */
    private boolean outside(Canvas canvas, String text, TextSpec spec, float x, float y, float width) {
        float reach = spec.fontSize();
        float height = measure(text, spec, width).height();
        return canvas.quickReject(io.github.humbleui.types.Rect.makeXYWH(x - reach, y - reach,
                Math.min(width, UNBOUNDED_LAYOUT) + 2 * reach, height + 2 * reach));
    }

    /** How much wider than its box a text may be laid out when it is drawn. */
    private static final float WIDTH_SLACK = 0.5f;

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
        var style = new FontStyle(spec.weight().value(), 5, spec.italic() ? FontSlant.ITALIC : FontSlant.UPRIGHT);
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
     * Monospaced faces tried, in order, for {@code monospace} and {@code ui-monospace} where the system has no such
     * alias (Core Text has none, so on macOS the name fell through to a proportional face).
     */
    private static final List<String> MONOSPACED = List.of(".AppleSystemUIFontMonospaced", "SF Mono", "Menlo",
            "Monaco", "Cascadia Mono", "Consolas", "DejaVu Sans Mono", "Liberation Mono", "Noto Sans Mono",
            "Courier New");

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
                        if (tf != null) {
                            return tf.getFamilyName();
                        }
                    }
                    return g.endsWith("monospace") ? installedMonospace().orElse(g) : g;
                });
                out.add(face);
            } else {
                out.add(f);
            }
        }
        return out;
    }

    /** The first of {@link #MONOSPACED} the system has. */
    private static Optional<String> installedMonospace() {
        for (var family : MONOSPACED) {
            try (var tf = FontMgr.getDefault().matchFamilyStyle(family, FontStyle.NORMAL)) {
                if (tf != null && tf.isFixedPitch()) {
                    return Optional.of(tf.getFamilyName());
                }
            }
        }
        return Optional.empty();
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
        paint(canvas, new Key(text, spec, argb, List.copyOf(runs)), UNBOUNDED_LAYOUT, x, y + halfLeading(spec));
    }

    /** Draws the paragraph of {@code key}, laid out in {@code width}, its top-left corner at ({@code x}, {@code y}). */
    private void paint(Canvas canvas, Key key, float width, float x, float y) {
        var ink = inks.get(new InkKey(key, width));
        if (ink == null) {
            var p = paragraph(key.text(), key.spec(), key.argb(), key.runs());
            p.layout(width);
            ink = shapeLines(p, key, width);
            inked++;
            inks.put(new InkKey(key, width), ink);
            inkChars += key.text().length();
            var it = inks.entrySet().iterator();
            while ((inks.size() > MAX_PARAGRAPHS || inkChars > MAX_PARAGRAPH_CHARS) && inks.size() > 1) {
                var eldest = it.next();
                eldest.getValue().forEach(i -> i.blob().close());
                inkChars -= eldest.getKey().key().text().length();
                it.remove();
            }
        }
        float onPixel = snapY(canvas, y);
        try (var paint = new Paint()) {
            for (var i : ink) {
                paint.setColor(i.argb());
                canvas.drawTextBlob(i.blob(), x, onPixel, paint);
            }
        }
    }

    /**
     * {@code y} moved to the nearest whole pixel of the device, when the canvas only scales and moves: baselines
     * between two pixel rows are drawn soft, smeared over both (a line height of 1.6 puts most of an editor's lines
     * there). Across a line the glyphs keep their sub-pixel places, as macOS draws them.
     */
    static float snapY(Canvas canvas, float y) {
        var m = canvas.getLocalToDeviceAsMatrix33().getMat();
        // [scaleX skewX transX; skewY scaleY transY; persp0 persp1 persp2]
        if (m[1] != 0 || m[3] != 0 || m[6] != 0 || m[7] != 0 || m[4] == 0) {
            return y; // turned or skewed: no pixel row to snap to
        }
        double device = m[4] * y + m[5];
        return (Math.round(device) - m[5]) / m[4];
    }

    /** Draws the paragraph itself, hinted: what {@link #paint} must match but for the hinting. */
    void paintParagraph(Canvas canvas, String text, TextSpec spec, int argb, List<Highlighter.Token> runs, float x,
                        float y, float width) {
        var p = paragraph(text, spec, argb, runs);
        p.layout(width);
        p.paint(canvas, x, y + halfLeading(spec));
    }

    /** Each line the paragraph broke, shaped again in fonts hinted as this object says. */
    private List<Ink> shapeLines(Paragraph p, Key key, float width) {
        var text = key.text();
        var segments = segments(key);
        var lines = p.getLineMetrics();
        var out = new ArrayList<Ink>();
        double top = 0;
        for (int i = 0; i < lines.length; i++) {
            var line = lines[i];
            int start = (int) line.getStartIndex();
            int end = (int) line.getEndExcludingWhitespaces();
            // where Skia draws the glyphs: the line's ascent below its top, on a whole pixel of the paragraph
            // (not the baseline it reports)
            float baseline = Math.round(top + line.getAscent());
            top += line.getHeight();
            float left = (float) line.getLeft();
            boolean last = i == lines.length - 1;
            if (last && p.didExceedMaxLines()) {
                int stop = text.indexOf('\n', start);
                end = ellipsize(text, start, stop < 0 ? text.length() : stop, key, segments, width - left);
                float after = shapeRange(text, start, end, key, segments, left, baseline, out);
                shape("…", segmentAt(segments, Math.max(start, end - 1)), key.spec(), after, baseline, out);
            } else {
                shapeRange(text, start, end, key, segments, left, baseline, out);
            }
        }
        return List.copyOf(out);
    }

    /**
     * The end of the longest grapheme-whole prefix of {@code [start, stop)} that fits in {@code room} with "…".
     * Prefixes twice as long each time until one does not fit, then halving between the last two: the shaping
     * grows with what fits, not with the line, so a line of 300,000 characters cut to a label costs what the label
     * costs.
     */
    private int ellipsize(String text, int start, int stop, Key key, List<Segment> segments, float room) {
        float ellipsis = advance("…", segmentAt(segments, start), key.spec());
        var graphemes = java.text.BreakIterator.getCharacterInstance();
        graphemes.setText(new java.text.StringCharacterIterator(text, start, stop, start));
        java.util.function.IntPredicate fits = end -> rangeAdvance(text, start, end, key, segments) + ellipsis <= room;
        int fit = start;
        int over = -1;
        for (int step = ELLIPSIS_STEP; over < 0 && fit < stop; step *= 2) {
            int probe = atOrAfter(graphemes, Math.min(stop, fit + step), stop);
            if (fits.test(probe)) {
                fit = probe;
            } else {
                over = probe;
            }
        }
        while (over > fit) {
            int mid = atOrAfter(graphemes, fit + Math.max(1, (over - fit) / 2), stop);
            if (mid >= over) {
                mid = graphemes.preceding(over);
            }
            if (mid <= fit) {
                break; // no boundary between them
            }
            if (fits.test(mid)) {
                fit = mid;
            } else {
                over = mid;
            }
        }
        while (fit > start && Character.isWhitespace(text.charAt(fit - 1))) {
            fit--;
        }
        return fit;
    }

    /** Where a line of {@code text} in {@code spec} is cut to fit {@code room} with "…". For tests. */
    int cut(String text, TextSpec spec, float room) {
        var key = new Key(text, spec, 0xFF000000, List.of());
        return ellipsize(text, 0, text.length(), key, segments(key), room);
    }

    /** The width of {@code text} shaped in one line in {@code spec}, without "…". For tests. */
    float advance(String text, TextSpec spec) {
        var key = new Key(text, spec, 0xFF000000, List.of());
        return rangeAdvance(text, 0, text.length(), key, segments(key));
    }

    /** The characters of the first prefix {@link #ellipsize} tries. */
    private static final int ELLIPSIS_STEP = 32;

    /** The first grapheme boundary at or after {@code i}, at most {@code stop}. */
    private static int atOrAfter(java.text.BreakIterator graphemes, int i, int stop) {
        if (i >= stop) {
            return stop;
        }
        return graphemes.isBoundary(i) ? i : graphemes.following(i);
    }

    private float rangeAdvance(String text, int start, int end, Key key, List<Segment> segments) {
        float x = 0;
        for (var seg : segments) {
            int from = Math.max(seg.from(), start);
            int to = Math.min(seg.to(), end);
            if (to > from) {
                x += advance(text.substring(from, to), seg, key.spec());
            }
        }
        return x;
    }

    /** Shapes {@code [start, end)} segment by segment from {@code x}; returns where it ends. */
    private float shapeRange(String text, int start, int end, Key key, List<Segment> segments, float x,
                             float baseline, List<Ink> out) {
        for (var seg : segments) {
            int from = Math.max(seg.from(), start);
            int to = Math.min(seg.to(), end);
            if (to > from) {
                x = shape(text.substring(from, to), seg, key.spec(), x, baseline, out);
            }
        }
        return x;
    }

    private static Segment segmentAt(List<Segment> segments, int index) {
        for (var seg : segments) {
            if (index >= seg.from() && index < seg.to()) {
                return seg;
            }
        }
        return segments.getFirst();
    }

    /** The text of {@code key} cut where its colour or weight changes; covers all of it, in order. */
    private static List<Segment> segments(Key key) {
        var text = key.text();
        var spec = key.spec();
        var out = new ArrayList<Segment>();
        int at = 0;
        for (var run : key.runs()) {
            int from = Math.clamp(run.start(), at, text.length());
            int to = Math.clamp(run.end(), from, text.length());
            if (from > at) {
                out.add(new Segment(at, from, key.argb(), spec.weight(), spec.italic()));
            }
            if (to > from) {
                out.add(new Segment(from, to, run.style().color().map(lotus.api.Color::argb).orElse(key.argb()),
                        run.style().fontWeight().orElse(spec.weight()), run.style().italic().orElse(spec.italic())));
            }
            at = to;
        }
        if (at < text.length() || out.isEmpty()) {
            out.add(new Segment(at, text.length(), key.argb(), spec.weight(), spec.italic()));
        }
        return out;
    }

    private float advance(String s, Segment seg, TextSpec spec) {
        var scratch = new ArrayList<Ink>();
        float x = shape(s, seg, spec, 0, 0, scratch);
        scratch.forEach(i -> i.blob().close());
        return x;
    }

    /**
     * Shapes {@code s} in the segment's font (falling back per character as the paragraph does), adds the
     * letter spacing after each cluster as the paragraph does, and appends its glyph runs placed from
     * ({@code x}, {@code baseline}). Returns where the text ends.
     */
    private float shape(String s, Segment seg, TextSpec spec, float x, float baseline, List<Ink> out) {
        if (s.isEmpty()) {
            return x;
        }
        shapes++;
        float spacing = spec.letterSpacing();
        float[] pen = {x};
        try (var font = new Font(typeface(spec, seg.weight(), seg.italic()), spec.fontSize())) {
            font.setHinting(hinting);
            font.setSubpixel(true);
            font.setEdging(FontEdging.ANTI_ALIAS);
            shaper.shape(s, font, ShapingOptions.DEFAULT, Float.POSITIVE_INFINITY, new RunHandler() {
                @Override
                public void beginLine() {
                }

                @Override
                public void runInfo(RunInfo info) {
                }

                @Override
                public void commitRunInfo() {
                }

                @Override
                public Point runOffset(RunInfo info) {
                    return new Point(0, 0);
                }

                @Override
                public void commitRun(RunInfo info, short[] glyphs, Point[] positions, int[] clusters) {
                    var placed = new Point[glyphs.length];
                    float base = positions.length > 0 ? positions[0].getX() : 0;
                    float extra = 0;
                    for (int g = 0; g < glyphs.length; g++) {
                        placed[g] = new Point(pen[0] + positions[g].getX() - base + extra,
                                baseline + positions[g].getY());
                        extra += spacing;
                    }
                    try (var runFont = info.getFont()) {
                        if (glyphs.length > 0) {
                            out.add(new Ink(TextBlob.makeFromPos(glyphs, placed, runFont), seg.argb()));
                        }
                    }
                    pen[0] += info.getAdvanceX() + extra;
                }

                @Override
                public void commitLine() {
                }
            });
        }
        return pen[0];
    }

    /** The first face of the text's families that has the weight, as the paragraph picks it. */
    private Typeface typeface(TextSpec spec, lotus.api.FontWeight weight, boolean italic) {
        var families = familiesFor(spec);
        return typefaces.computeIfAbsent(new Face(List.of(families), weight.value(), italic), f -> {
            var found = fonts.findTypefaces(families, fontStyle(weight, italic));
            for (int i = 1; i < found.length; i++) {
                found[i].close();
            }
            return found.length > 0 ? found[0] : fonts.defaultFallback();
        });
    }

    private static FontStyle fontStyle(lotus.api.FontWeight weight, boolean italic) {
        return new FontStyle(weight.value(), 5, italic ? FontSlant.ITALIC : FontSlant.UPRIGHT);
    }

    private TextStyle style(TextSpec spec, int argb, lotus.api.FontWeight weight, boolean italic) {
        var style = new TextStyle()
                .setFontFamilies(familiesFor(spec))
                .setFontSize(spec.fontSize())
                .setFontStyle(fontStyle(weight, italic))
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
                .setFontStyle(new FontStyle(spec.weight().value(), 5, spec.italic() ? FontSlant.ITALIC : FontSlant.UPRIGHT))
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
                        try (var own = style(spec, run.style().color().map(lotus.api.Color::argb).orElse(argb), w,
                                run.style().italic().orElse(spec.italic()))) {
                            builder.pushStyle(own).addText(text.substring(from, to)).popStyle();
                        }
                    }
                    at = to;
                }
                if (at < text.length()) {
                    builder.addText(text.substring(at));
                }
                var p = builder.build();
                shaped++;
                cache.put(key, p);
                paragraphChars += text.length();
                var it = cache.entrySet().iterator();
                while ((cache.size() > MAX_PARAGRAPHS || paragraphChars > MAX_PARAGRAPH_CHARS) && cache.size() > 1) {
                    var eldest = it.next();
                    if (eldest.getValue() == p) {
                        break; // the one just made, which the caller is about to lay out
                    }
                    eldest.getValue().close();
                    paragraphChars -= eldest.getKey().text().length();
                    it.remove();
                }
                return p;
            }
        }
    }

    // ---- grid cells -----------------------------------------------------------------------------

    /** A run of grid cells as drawn: its text, the cells it covers, its spec and the cell's size. */
    private record CellsKey(String text, int cells, TextSpec spec, float cellWidth, float cellHeight) {
    }

    /** The most runs of cells kept shaped, and the characters they may hold between them. */
    private static final int MAX_CELL_RUNS = 8192;
    private static final long MAX_CELL_CHARS = 1_000_000;

    private final LinkedHashMap<CellsKey, List<TextBlob>> cellInks = new LinkedHashMap<>(256, 0.75f, true);
    private long cellChars;
    private int cellsShaped;
    private final java.util.HashMap<Long, Typeface> cellFallbacks = new java.util.HashMap<>();
    private final Paint cellPaint = new Paint().setAntiAlias(true);

    /** How many runs of cells were shaped since this object was made, for tests and benchmarks: a cache miss each. */
    int cellsShaped() {
        return cellsShaped;
    }

    /**
     * Draws a run of grid cells from its top-left corner ({@code x}, {@code y}): one code point per cell, or per
     * two cells when {@code cells} is twice the code points (wide characters, centred in their two cells). Each glyph
     * sits at its column, never at the font's advance, so columns line up whatever the font; a character the font
     * lacks is taken from the system's fallback for it. Spaces draw nothing. The glyph runs are kept by text, cells,
     * spec and cell size (bounded), so a row drawn before costs one draw call per font.
     */
    void drawCells(Canvas canvas, String text, int cells, TextSpec spec, int argb, float x, float y, float cellWidth,
                   float cellHeight) {
        var key = new CellsKey(text, cells, spec, cellWidth, cellHeight);
        var blobs = cellInks.get(key);
        if (blobs == null) {
            blobs = shapeCells(key);
            cellsShaped++;
            cellInks.put(key, blobs);
            cellChars += text.length();
            var it = cellInks.entrySet().iterator();
            while ((cellInks.size() > MAX_CELL_RUNS || cellChars > MAX_CELL_CHARS) && it.hasNext()) {
                var eldest = it.next();
                if (eldest.getKey().equals(key)) {
                    break;
                }
                eldest.getValue().forEach(TextBlob::close);
                cellChars -= eldest.getKey().text().length();
                it.remove();
            }
        }
        cellPaint.setColor(argb);
        for (var blob : blobs) {
            canvas.drawTextBlob(blob, x, y, cellPaint);
        }
    }

    private List<TextBlob> shapeCells(CellsKey key) {
        var spec = key.spec();
        int[] cps = key.text().codePoints().toArray();
        int per = Math.max(1, key.cells() / Math.max(1, cps.length));
        var out = new ArrayList<TextBlob>(1);
        var primary = typeface(spec, spec.weight(), spec.italic());
        try (var font = cellFont(primary, spec)) {
            var metrics = font.getMetrics();
            float ascent = -metrics.getAscent();
            float baseline = (key.cellHeight() - (ascent + metrics.getDescent())) / 2 + ascent;
            short[] glyphs = font.getUTF32Glyphs(cps);
            int i = 0;
            while (i < cps.length) {
                if (cps[i] == ' ') {
                    i++;
                    continue;
                }
                var face = glyphs[i] != 0 ? primary : fallback(cps[i], spec);
                int j = i + 1;
                while (j < cps.length && cps[j] != ' '
                        && (glyphs[j] != 0 ? primary : fallback(cps[j], spec)) == face) {
                    j++;
                }
                try (var runFont = face == primary ? null : cellFont(face, spec)) {
                    var f = runFont == null ? font : runFont;
                    var ids = new short[j - i];
                    for (int k = i; k < j; k++) {
                        ids[k - i] = face == primary ? glyphs[k] : f.getUTF32Glyph(cps[k]);
                    }
                    float[] widths = f.getWidths(ids);
                    var xs = new float[ids.length];
                    for (int k = 0; k < ids.length; k++) {
                        float room = per * key.cellWidth();
                        xs[k] = (i + k) * per * key.cellWidth() + Math.max(0, (room - widths[k]) / 2);
                    }
                    out.add(TextBlob.makeFromPosH(ids, xs, baseline, f));
                }
                i = j;
            }
        }
        return List.copyOf(out);
    }

    private Font cellFont(Typeface face, TextSpec spec) {
        var font = new Font(face, spec.fontSize());
        font.setHinting(hinting);
        font.setSubpixel(true);
        font.setEdging(FontEdging.ANTI_ALIAS);
        return font;
    }

    /** The system's face for {@code cp} in the spec's weight and slant (kept); the primary face if none has it. */
    private Typeface fallback(int cp, TextSpec spec) {
        long key = (long) cp << 16 | spec.weight().value() << 1 | (spec.italic() ? 1 : 0);
        var known = cellFallbacks.get(key);
        if (known != null) {
            return known;
        }
        var found = FontMgr.getDefault().matchFamilyStyleCharacter(null, fontStyle(spec.weight(), spec.italic()),
                null, cp);
        var face = found != null ? found : typeface(spec, spec.weight(), spec.italic());
        if (cellFallbacks.size() > 4096) {
            cellFallbacks.clear();
        }
        cellFallbacks.put(key, face);
        return face;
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
        paragraphChars = 0;
        inkChars = 0;
        sizes.clear();
        inks.values().forEach(list -> list.forEach(i -> i.blob().close()));
        inks.clear();
        cellInks.values().forEach(list -> list.forEach(TextBlob::close));
        cellInks.clear();
        cellPaint.close();
        typefaces.values().forEach(Typeface::close);
        typefaces.clear();
        shaper.close();
        fonts.close();
        provider.close();
        owned.forEach(Typeface::close);
        owned.clear();
    }
}
