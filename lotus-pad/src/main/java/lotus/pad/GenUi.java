package lotus.pad;

import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import lotus.a2ui.Json;
import lotus.a2ui.Signal;
import lotus.a2ui.Surface;
import lotus.a2ui.SurfaceView;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * Generative UI in the conversation (ADR 0075): a reply's {@code ```a2ui} block is an A2UI surface drawn in place
 * ({@link SurfaceView}); what the user enters stays in {@link Chat#form} under the block's key, and a pressed button
 * sends its action to the agent as the next request ({@link #request}). Pure.
 */
final class GenUi {

    private GenUi() {
    }

    /** The fence language of a UI block. */
    static final String FENCE = "a2ui";

    /** Whether {@code f} is a UI block. */
    static boolean is(Markdown.Fence f) {
        return FENCE.equalsIgnoreCase(f.language().strip());
    }

    /** Whether {@code text} may hold a UI block, so a reply without one never looks at the forms. */
    static boolean mayHold(String text) {
        return text.contains("```" + FENCE);
    }

    /**
     * What the keys of item {@code at}'s UI blocks in session {@code session} start with; a block's key is this and
     * its place among the reply's blocks.
     */
    static String prefix(String session, int at) {
        return session + "#" + at + "#";
    }

    /**
     * The forms of {@code forms} on the blocks of items {@code first} to {@code last} of session {@code session}: what
     * a part of the conversation shows, so it is drawn again when they change and only then.
     */
    static Map<String, Json> within(Map<String, Json> forms, String session, int first, int last) {
        if (forms.isEmpty()) {
            return Map.of();
        }
        var out = new java.util.HashMap<String, Json>();
        for (int at = first; at <= last; at++) {
            out.putAll(of(forms, prefix(session, at)));
        }
        return Map.copyOf(out);
    }

    /** The forms of {@code forms} whose keys start with {@code prefix}: what one reply's blocks show. */
    static Map<String, Json> of(Map<String, Json> forms, String prefix) {
        var out = new java.util.HashMap<String, Json>();
        forms.forEach((k, v) -> {
            if (k.startsWith(prefix)) {
                out.put(k, v);
            }
        });
        return Map.copyOf(out);
    }

    /**
     * Block {@code f} drawn as its surface, with what the user entered ({@code form}) as its model; a block that does
     * not read (still being written, or wrong) is {@code code} under a line saying why.
     */
    static Node<Pad.Msg> block(Markdown.Fence f, String key, Optional<Json> form, Kit<Pad.Msg> k,
                               Supplier<Node<Pad.Msg>> code) {
        var t = k.theme();
        return switch (Surface.read(f.text())) {
            case Result.Ok<Surface>(var s) -> {
                var shown = form.map(d -> new Surface(s.id(), s.components(), d)).orElse(s);
                yield k.ui().column(SurfaceView.view(shown, k, signal -> new Harness.UiSignal(key, signal, s.data())))
                        .padding(Insets.symmetric(t.space(1), 0));
            }
            case Result.Err<Surface>(var why) -> k.ui().column(k.text(why, Type.XS).color(t.mutedForeground()),
                    code.get()).gap(t.space(1.5f));
        };
    }

    /** The request action {@code a} sends to the agent at {@code timestamp}: its A2UI client message. */
    static String request(Signal.Acted a, String timestamp) {
        return "UI action \"" + a.name() + "\" on surface " + a.surface() + ":\n```json\n"
                + a.message(timestamp).render() + "\n```";
    }
}
