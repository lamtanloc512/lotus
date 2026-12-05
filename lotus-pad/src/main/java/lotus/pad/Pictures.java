package lotus.pad;

import java.util.HashMap;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Image;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * A picture that zooms: fitted to its room (never past its own size), or drawn at a scale of its own size in a box
 * that scrolls both ways, with a bar above it to step the scale, fit it or show it at its own size; a double press
 * goes between fitted and its own size. The scale is kept by the picture's path ({@link Workspace.Live#zooms}), so
 * the editor's picture tab and the agent's file viewer show the same picture alike. A trackpad pinch, or the wheel
 * with the command key held, zooms it smoothly ({@link Magnify}); zoomed out past fitted, it fits again.
 *
 * <p>The scales are {@link #STEPS}; from fitted a step goes to the picture's own size. Pure. Laws
 * ({@code PicturesLawsTest}): a step in is larger and a step out smaller, but at the ends; a step lands on a scale of
 * {@link #STEPS}; a step out undoes a step in.
 */
final class Pictures {

    private Pictures() {
    }

    /** Fitted to its room: the scale of a picture with none kept. */
    static final float FIT = 0;

    /** The scales a step goes through, smallest first. */
    static final float[] STEPS = {0.1f, 0.25f, 0.33f, 0.5f, 0.67f, 0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f,
        2.5f, 3f, 4f, 5f, 8f};

    /** Messages of zoomed pictures. */
    sealed interface Msg extends Pad.Msg permits Zoom, Scale, Magnify {
    }

    /** Step picture {@code key}'s scale up ({@code 1}) or down ({@code -1}). */
    record Zoom(String key, int step) implements Msg {
    }

    /** Set picture {@code key}'s scale: {@link #FIT}, or a scale of its own size. */
    record Scale(String key, float scale) implements Msg {
    }

    /**
     * A zoom gesture over picture {@code key} (a pinch, or the wheel with the command key): its scale, fitted
     * meaning {@code fitted}, grows by {@code factor}. Going below {@code fitted}, the scale that fits its room,
     * fits it again.
     */
    record Magnify(String key, float factor, float fitted) implements Msg {
    }

    /** Picture {@code key}'s scale in {@code m}. */
    static float scale(Pad.Model m, String key) {
        return m.live().zooms().getOrDefault(key, FIT);
    }

    /** The scale a step from {@code scale} goes to: up for a positive {@code step}, else down. */
    static float next(float scale, int step) {
        if (scale == FIT) {
            return 1;
        }
        if (step > 0) {
            for (var s : STEPS) {
                if (s > scale + 0.001f) {
                    return s;
                }
            }
            return STEPS[STEPS.length - 1];
        }
        for (int i = STEPS.length - 1; i >= 0; i--) {
            if (STEPS[i] < scale - 0.001f) {
                return STEPS[i];
            }
        }
        return STEPS[0];
    }

    /**
     * The scale a gesture growing by {@code factor} from {@code from} goes to: {@link #FIT} at or below
     * {@code fitted}, else at most the last of {@link #STEPS}.
     */
    static float magnified(float from, float factor, float fitted) {
        float to = Math.min(from * factor, STEPS[STEPS.length - 1]);
        return to <= fitted ? FIT : to;
    }

    /** The scale that fits a {@code width} by {@code height} picture in a {@code room} it may not grow past. */
    static float fitted(float width, float height, float roomWidth, float roomHeight) {
        return Math.max(STEPS[0], Math.min(1, Math.min(roomWidth / width, roomHeight / height)));
    }

    /** The key of the picture the editor shows, if its active tab is one: what the zoom commands act on. */
    static Optional<String> shown(Pad.Model m) {
        return m.harness().view() == Harness.View.EDITOR && m.tab().orElse(null) instanceof Pad.Picture p
                ? Optional.of(p.file().toString()) : Optional.empty();
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg) {
        var key = switch (msg) {
            case Zoom z -> z.key();
            case Scale s -> s.key();
            case Magnify g -> g.key();
        };
        float to = switch (msg) {
            case Zoom(var k, var step) -> next(scale(m, k), step);
            case Scale(var k, var s) -> s;
            case Magnify(var k, var factor, var fitted) -> {
                float from = scale(m, k);
                yield magnified(from == FIT ? fitted : from, factor, fitted);
            }
        };
        var zooms = new HashMap<>(m.live().zooms());
        if (to == FIT) {
            zooms.remove(key);
        } else {
            zooms.put(key, to);
        }
        return Next.of(m.live(m.live().zooms(zooms)));
    }

    /** How {@code scale} is written on the bar: {@code Fit}, or a percentage. */
    static String label(float scale) {
        return scale == FIT ? "Fit" : String.format(Locale.ROOT, "%d%%", Math.round(scale * 100));
    }

    /** Picture {@code image}, kept as {@code key}, under its bar, on {@code ground}. */
    static Node<Pad.Msg> view(Pad.Model m, String key, Image image, lotus.api.Color ground, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        float scale = scale(m, key);
        var fit = k.button("Fit", new Scale(key, FIT), scale == FIT ? Kit.Variant.SECONDARY : Kit.Variant.GHOST,
                Kit.Size.XS);
        var own = k.button("100%", new Scale(key, 1), scale == 1 ? Kit.Variant.SECONDARY : Kit.Variant.GHOST,
                Kit.Size.XS);
        var bar = ui.row(k.text(image.width() + " × " + image.height(), Type.XS).color(t.mutedForeground()),
                        ui.spacer(),
                        k.iconButton(Icons.MINUS, new Zoom(key, -1), Kit.Size.XS, "Zoom Out"),
                        k.text(label(scale), Type.XS).color(t.foreground()).width(t.space(10)),
                        k.iconButton(Icons.PLUS, new Zoom(key, 1), Kit.Size.XS, "Zoom In"),
                        fit, own)
                .gap(t.space(1)).align(Align.CENTER).padding(Insets.symmetric(t.space(1), t.space(3)));
        Msg toggle = new Scale(key, scale == 1 ? FIT : 1);
        float pad = t.space(6);
        Node.Box<Pad.Msg> body;
        if (scale == FIT) {
            body = ui.column(ui.picture(image).fit(Node.Picture.Fit.SCALE_DOWN).grow(1).background(ground))
                    .padding(pad).grow(1);
        } else {
            var picture = ui.row(ui.picture(image).size(image.width() * scale, image.height() * scale)
                    .background(ground));
            body = ui.column(ui.spacer(), ui.row(ui.spacer(), picture, ui.spacer()), ui.spacer())
                    .padding(pad).grow(1).scrollY().scrollX().pans();
        }
        body = body.onZoom(p -> new Magnify(key, p.factor(),
                fitted(image.width(), image.height(), p.width() - 2 * pad, p.height() - 2 * pad)));
        return ui.column(bar, k.separator(), body.onDoublePress(toggle).key("zoom-" + key + (scale == FIT ? "-fit" : "-scaled")))
                .grow(1);
    }
}
