package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.api.EditorOptions;
import lotus.api.FontWeight;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.BeforeTry;

/** The Editor settings reach the code editor: its font, options, highlighter, wheel, Enter and files. */
class EditorSettingsTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("editor-settings").toRealPath();
        Files.writeString(root.resolve("Main.java"), "class Main {\n    void run() {\n        go(a, b);\n    }\n}\n"
                + "// one\n".repeat(80));
        Files.writeString(root.resolve("notes.md"), "# Notes\n\n- one\n");
    }

    private Headless<Pad.Model, Pad.Msg> app() {
        return Headless.start(Lotuspad.program(root, Theme.light()), Size.of(1200, 700), TextMeasurer.monospace(),
                Platform.MAC).send(new Harness.ShowView(Harness.View.EDITOR))
                .send(new Pad.Open(root.resolve("Main.java"), true)).settle();
    }

    private static Interaction.EditorView view(Headless<Pad.Model, Pad.Msg> app) {
        return app.overlay().editors().values().stream()
                .filter(v -> v.box().content() instanceof Node.Editor<?> e && e.lineNumbers())
                .max(java.util.Comparator.comparingDouble(v -> v.box().bounds().width() * v.box().bounds().height()))
                .orElseThrow();
    }

    private static Node.Editor<?> editor(Headless<Pad.Model, Pad.Msg> app) {
        return (Node.Editor<?>) view(app).box().content();
    }

    private static EditorOptions options(Headless<Pad.Model, Pad.Msg> app) {
        return editor(app).assist().options();
    }

    private static Headless<Pad.Model, Pad.Msg> set(Headless<Pad.Model, Pad.Msg> app, String key, String value) {
        return app.send(new Settings.Set(key, value)).settle();
    }

    @Example
    void theDefaultsAreZeds() {
        var o = options(app());
        assertThat(o.caret()).isEqualTo(EditorOptions.Caret.BAR);
        assertThat(o.blink()).isTrue();
        assertThat(o.currentLine()).isEqualTo(EditorOptions.LineHighlight.ALL);
        assertThat(o.whitespace()).isEqualTo(EditorOptions.Whitespace.SELECTION);
        assertThat(o.numbers()).isEqualTo(EditorOptions.Numbers.ABSOLUTE);
        assertThat(o.minDigits()).isEqualTo(4);
        assertThat(o.beyond()).isEqualTo(EditorOptions.Beyond.ONE_PAGE);
        assertThat(o.verticalMargin()).isEqualTo(3);
        assertThat(o.horizontalMargin()).isEqualTo(5);
        assertThat(o.fastScrollSpeed()).isEqualTo(4);
        assertThat(o.roundedSelection()).isTrue();
        assertThat(o.extendComments()).isTrue();
        assertThat(o.indentPaste()).isTrue();
        assertThat(o.hideMouse()).isEqualTo(EditorOptions.HideMouse.ON_TYPING_AND_ACTION);
        assertThat(o.rulers()).isEmpty();
    }

    @Example
    void theCursorAndTheCurrentLineFollowTheSettings() {
        var app = app();
        assertThat(view(app).decorations().line()).isPresent();
        set(app, "cursor_shape", "block");
        assertThat(view(app).caret().orElseThrow().width()).isGreaterThan(Interaction.CARET_WIDTH);
        set(app, "cursor_blink", "false");
        assertThat(options(app).blink()).isFalse();
        set(app, "current_line_highlight", "none");
        assertThat(view(app).decorations().line()).isEmpty();
        set(app, "multi_cursor_modifier", "cmd_or_ctrl");
        assertThat(options(app).multiCursor()).isEqualTo(EditorOptions.MultiCursor.COMMAND);
        set(app, "hide_mouse", "never");
        assertThat(options(app).hideMouse()).isEqualTo(EditorOptions.HideMouse.NEVER);
    }

    @Example
    void guidesStandAtTheirColumnsAndAtTheWrapLength() {
        var app = app();
        set(app, "wrap_guides", "20, 60");
        assertThat(view(app).decorations().rulers()).hasSize(2);
        set(app, "soft_wrap", "bounded");
        set(app, "preferred_line_length", "40");
        assertThat(options(app).rulers()).containsExactly(20, 40, 60);
        assertThat(options(app).wrapColumn()).isEqualTo(40);
        assertThat(options(app).bounded()).isTrue();
        assertThat(editor(app).assist().wrap()).isTrue();
        set(app, "show_wrap_guides", "false");
        assertThat(view(app).decorations().rulers()).isEmpty();
    }

    @Example
    void softWrapKeepsItsModeAcrossTheViewMenusToggle() {
        var app = app();
        set(app, "soft_wrap", "preferred_line_length");
        var wrap = SettingsCatalog.find("soft_wrap").orElseThrow();
        assertThat(wrap.value(app.state().prefs())).isEqualTo("preferred_line_length");
        assertThat(options(app).bounded()).isFalse();
        app.send(new Settings.ToggleWrap()).settle();
        assertThat(wrap.value(app.state().prefs())).isEqualTo("none");
        assertThat(editor(app).assist().wrap()).isFalse();
        app.send(new Settings.ToggleWrap()).settle();
        assertThat(wrap.value(app.state().prefs())).isEqualTo("preferred_line_length");
        set(app, "soft_wrap", "none");
        app.send(new Settings.ToggleWrap()).settle();
        assertThat(wrap.value(app.state().prefs())).isEqualTo("editor_width");
    }

    @Example
    void theGutterAndScrollingFollowTheSettings() {
        var app = app();
        set(app, "relative_line_numbers", "enabled");
        app.key("down").key("down").settle();
        assertThat(view(app).decorations().labels().subList(0, 4)).containsExactly("2", "1", "3", "1");
        float with = view(app).gutter();
        set(app, "gutter.folds", "false");
        assertThat(view(app).gutter()).isLessThan(with);
        set(app, "gutter.min_line_number_digits", "6");
        assertThat(options(app).minDigits()).isEqualTo(6);
        set(app, "scroll_beyond_last_line", "off");
        set(app, "vertical_scroll_margin", "5");
        set(app, "horizontal_scroll_margin", "2");
        set(app, "scroll_sensitivity", "2.5");
        set(app, "fast_scroll_sensitivity", "8");
        var o = options(app);
        assertThat(o.beyond()).isEqualTo(EditorOptions.Beyond.OFF);
        assertThat(List.of(o.verticalMargin(), (int) o.horizontalMargin())).containsExactly(5, 2);
        assertThat(List.of(o.scrollSpeed(), o.fastScrollSpeed())).containsExactly(2.5f, 8f);
    }

    @Example
    void whitespaceShowsWhereTheSettingSays() {
        var app = app();
        assertThat(view(app).decorations().spaces()).isEmpty();
        set(app, "show_whitespaces", "all");
        assertThat(view(app).decorations().spaces()).isNotEmpty();
        set(app, "show_whitespaces", "none");
        assertThat(view(app).decorations().spaces()).isEmpty();
    }

    @Example
    void theCodeFontFollowsTheSettings() {
        var app = app();
        assertThat(editor(app).style().lineHeight().getAsDouble()).isCloseTo(1.6, org.assertj.core.data.Offset.offset(1e-6));
        set(app, "buffer_font_family", "Menlo");
        set(app, "buffer_font_weight", "700");
        set(app, "buffer_line_height", "standard");
        var style = editor(app).style();
        assertThat(style.fontFamily()).hasValue("Menlo");
        assertThat(style.fontWeight()).hasValue(FontWeight.BOLD);
        assertThat(style.lineHeight().getAsDouble()).isCloseTo(1.3, org.assertj.core.data.Offset.offset(1e-6));
    }

    @Example
    void theWheelWithCommandZoomsOnlyWhenAsked() {
        var app = app();
        int size = app.state().prefs().codeSize();
        var b = view(app).box().bounds();
        app.holdCommand().scroll(b.x() + 200, b.y() + 100, -10).release().settle();
        assertThat(app.state().prefs().codeSize()).isEqualTo(size);
        set(app, "mouse_wheel_zoom", "true");
        app.holdCommand().scroll(b.x() + 200, b.y() + 100, -10).release().settle();
        assertThat(app.state().prefs().codeSize()).isEqualTo(size + 1);
    }

    @Example
    void selectionHighlightAndBracketColoursFollowTheSettings() {
        var app = app();
        app.key("down").key("down").key("end").key("shift-alt-left").settle(); // a word that is elsewhere too
        app.send(new Settings.Set("selection_highlight", "false")).settle();
        assertThat(editor(app).marks()).isEmpty();
        assertThat(editor(app).highlighter()).isNotInstanceOf(Rainbow.class);
        set(app, "colorize_brackets", "true");
        assertThat(editor(app).highlighter()).isInstanceOf(Rainbow.class);
    }

    @Example
    void enterFollowsTheTypingSettings() {
        var app = app();
        app.key("mod-down").key("up").key("end").key("enter").type("x").settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).contains("// one\n// x");
        set(app, "extend_comment_on_newline", "false");
        set(app, "auto_indent", "none");
        set(app, "use_auto_surround", "false");
        var o = options(app);
        assertThat(o.extendComments()).isFalse();
        assertThat(o.autoIndent()).isEqualTo(EditorOptions.AutoIndent.NONE);
        assertThat(o.surround()).isFalse();
        set(app, "auto_indent_on_paste", "false");
        assertThat(options(app).indentPaste()).isFalse();
    }

    @Example
    void markdownListsContinueAndMayOpenAsAPreview() {
        var app = app();
        app.send(new Pad.Open(root.resolve("notes.md"), true)).settle();
        assertThat(editor(app).lists()).isTrue();
        set(app, "extend_list_on_newline", "false");
        assertThat(editor(app).lists()).isFalse();
        set(app, "markdown_preview.open_markdown_files_in_preview", "true");
        app.send(new Pad.Close(app.state().active())).settle();
        app.send(new Pad.Open(root.resolve("notes.md"), true)).settle();
        assertThat(app.state().tab().orElseThrow()).isInstanceOf(Pad.Preview.class);
    }

    @Example
    void newFilesAndSavesFollowTheLineEndingSetting() throws IOException {
        var app = app();
        set(app, "line_ending", "prefer_crlf");
        app.send(new Pad.NewDoc()).settle();
        assertThat(app.state().doc().orElseThrow().eol()).isEqualTo(Disk.Eol.CRLF);
        set(app, "line_ending", "enforce_crlf");
        app.send(new Pad.Open(root.resolve("Main.java"), false)).settle();
        app.type("x").key("mod-s").settle();
        assertThat(Files.readString(root.resolve("Main.java"))).contains("\r\n");
    }
}
