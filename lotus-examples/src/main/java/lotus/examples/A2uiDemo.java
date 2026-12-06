package lotus.examples;

import lotus.a2ui.Signal;
import lotus.a2ui.Surface;
import lotus.a2ui.SurfaceView;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Program;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.kit.Theme;

/**
 * A generated surface outside any chat: a booking form written as A2UI messages, drawn by {@link SurfaceView}, its
 * inputs folded into the surface's model as the user changes them. Shows that lotus.a2ui needs nothing but the kit.
 */
public final class A2uiDemo {

    private A2uiDemo() {
    }

    /** The booking form's messages. */
    static final String FORM = """
            {"version":"v0.9","createSurface":{"surfaceId":"booking","catalogId":"lotus","theme":{"primaryColor":"#0E7C66"}}}
            {"version":"v0.9","updateComponents":{"surfaceId":"booking","components":[
             {"id":"root","component":"Card","child":"col"},
             {"id":"col","component":"Column","children":["h","sub","name","row","seat","guests","note","actions"]},
             {"id":"h","component":"Text","text":"Book a table","variant":"h3"},
             {"id":"sub","component":"Text","text":{"call":"formatString","args":{"value":"Table for ${/guests} on ${/date}"}},"variant":"caption"},
             {"id":"name","component":"TextField","label":"Name","value":{"path":"/name"},
              "checks":[{"condition":{"call":"required","args":{"value":{"path":"/name"}}},"message":"Who is the table for?"}]},
             {"id":"row","component":"Row","children":["date","time"]},
             {"id":"date","component":"DateTimeInput","label":"Date","value":{"path":"/date"},"enableDate":true,"min":"2026-01-01","weight":1},
             {"id":"time","component":"ChoicePicker","label":"Time","options":[{"label":"18:00","value":"18"},{"label":"19:00","value":"19"},{"label":"20:00","value":"20"}],"value":{"path":"/time"},"weight":1},
             {"id":"seat","component":"ChoicePicker","label":"Seating","displayStyle":"checkbox","variant":"multipleSelection","options":[{"label":"Terrace","value":"out"},{"label":"Quiet corner","value":"quiet"}],"value":{"path":"/seat"}},
             {"id":"guests","component":"Slider","label":"Guests","min":1,"max":12,"value":{"path":"/guests"}},
             {"id":"note","component":"TextField","label":"Notes","variant":"longText","value":{"path":"/notes"}},
             {"id":"actions","component":"Row","children":["ok"],"justify":"end"},
             {"id":"ok","component":"Button","child":"okL","variant":"primary","action":{"event":{"name":"book","context":{"name":{"path":"/name"}}}}},
             {"id":"okL","component":"Text","text":"Reserve"}]}}
            {"version":"v0.9","updateDataModel":{"surfaceId":"booking","path":"/","value":{"name":"","date":"2026-12-24","time":["19"],"seat":["out"],"guests":4,"notes":"A birthday: a cake at 20:00, please."}}}
            """;

    /** The form in {@code theme}, every change the user makes kept in its model. */
    public static Program<Surface, Signal> program(Theme theme) {
        var surface = ((Result.Ok<Surface>) Surface.read(FORM)).value();
        return Program.of(surface, (m, ui) -> ui.column(SurfaceView.view(m, new Kit<>(ui, theme), s -> s))
                        .padding(Insets.all(24)).background(theme.background()),
                (m, signal) -> Next.of(signal instanceof Signal.Changed c ? m.put(c.path(), c.value()) : m));
    }
}
